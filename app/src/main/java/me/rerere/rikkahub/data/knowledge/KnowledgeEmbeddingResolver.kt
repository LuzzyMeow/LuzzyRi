package me.rerere.rikkahub.data.knowledge

import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderSetting
import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity

/**
 * 一个已解析出来的嵌入模型：提供商配置 + 模型本身。
 *
 * 只接受 [ProviderSetting.OpenAI]，因为只有 OpenAI 协议（含本地 llama.cpp 后端）实现了
 * `generateEmbedding`，见 `ai/provider/providers/{openai,local}`。
 */
data class ResolvedEmbeddingModel(
    val providerSetting: ProviderSetting.OpenAI,
    val model: Model,
) {
    /** 落 `knowledge_base.embedding_model_id` / `knowledge_embedding.model_id` 的值。 */
    val modelId: String get() = model.id.toString()

    /** 落 `knowledge_base.embedding_provider_id` 的值。 */
    val providerId: String get() = providerSetting.id.toString()

    /**
     * 是否本机 llama.cpp 推理（[ProviderBackend.LOCAL_LLAMA_CPP]）。
     *
     * 本地嵌入受 `n_ctx`（默认 2048 tokens）硬限制，索引前要按
     * [LocalEmbeddingTokenLimit] 做 token 级收敛；远程模型没有这个限制，不做额外切分。
     */
    fun isLocalLlamaCpp(): Boolean = providerSetting.backend == ProviderBackend.LOCAL_LLAMA_CPP
}

/**
 * 嵌入模型自动预选 + 维度探测（`docs/knowledge-base-design.md` §6.2）。
 *
 * 设计文档 §6.2 明确这是 LuzzyRi 相对 Cherry 主动补的能力：Cherry 不会自动预选首个已配置的嵌入模型。
 * 这里只做「选模型 + 探测维度 + 发请求」，不写数据库；把探测结果落库是调用方（索引 Worker）的事。
 */
/**
 * 召回侧需要的两件事：按库解析模型 + 发一次嵌入请求。
 *
 * [KnowledgeEmbeddingResolver] 是唯一的生产实现；抽成接口只是为了让 `KnowledgeRecallTester`
 * 的单测不必构造需要 Android `Context` 的 `ProviderManager` 与 `SettingsStore`。
 */
interface KnowledgeEmbeddingGateway {
    /** 先按库上已配置的模型找回，找不到再自动预选；返回 null 表示当前没有可用嵌入模型。 */
    suspend fun resolveForBase(base: KnowledgeBaseEntity): ResolvedEmbeddingModel?

    /** 一次请求拿回 [inputs] 对应的向量；不切批、不校验。 */
    suspend fun requestEmbeddings(
        resolved: ResolvedEmbeddingModel,
        inputs: List<String>,
    ): List<List<Float>>
}

class KnowledgeEmbeddingResolver(
    private val providerManager: ProviderManager,
    private val settingsStore: SettingsStore,
) : KnowledgeEmbeddingRequester, KnowledgeEmbeddingGateway {
    companion object {
        private const val TAG = "KnowledgeEmbeddingResolver"

        /**
         * 优先用的本地嵌入模型，与 `MemoryFilePage.pickInstalledEmbeddingModel()`、
         * `ProviderConnectionTester.LOCAL_EMBEDDING_MODEL_ID` 保持同一个偏好。
         */
        const val PREFERRED_LOCAL_MODEL_ID = "qwen3-embedding-0.6b-gguf"

        /** 探测维度用的固定输入（§6.2 第 2 步）。 */
        const val PROBE_INPUT = "test"
    }

    /**
     * 先按库上已配置的 `embedding_model_id` 找回那个模型；找不到（模型被删 / 未配置）再自动预选。
     *
     * 返回 null 表示当前没有任何可用的嵌入模型，调用方应把库标成「仅可保存资料」（§6.2 第 3 步）。
     */
    override suspend fun resolveForBase(base: KnowledgeBaseEntity): ResolvedEmbeddingModel? {
        val providers = settingsStore.awaitLoaded().providers
        val configuredId = base.embeddingModelId
        if (configuredId != null) {
            val configured = providers.asSequence()
                .filterIsInstance<ProviderSetting.OpenAI>()
                .filter { it.enabled }
                .mapNotNull { provider ->
                    provider.models
                        .firstOrNull { it.id.toString() == configuredId && it.type == ModelType.EMBEDDING }
                        ?.let { ResolvedEmbeddingModel(provider, it) }
                }
                .firstOrNull()
            if (configured != null) return configured
        }
        return pickEmbeddingModel(providers)
    }

    /**
     * 从 `settings.providers` 里取第一个 enabled 且 `type == ModelType.EMBEDDING` 的模型；
     * 优先匹配本地 [PREFERRED_LOCAL_MODEL_ID]。
     *
     * 模型遍历以 `ProviderSetting` 的实际字段为准（`enabled` / `models`），不做其它猜测。
     */
    suspend fun pickEmbeddingModel(): ResolvedEmbeddingModel? =
        pickEmbeddingModel(settingsStore.awaitLoaded().providers)

    private fun pickEmbeddingModel(providers: List<ProviderSetting>): ResolvedEmbeddingModel? {
        val perProvider = providers.asSequence()
            .filterIsInstance<ProviderSetting.OpenAI>()
            .filter { it.enabled }
            .mapNotNull { provider ->
                val embeddingModels = provider.models.filter { it.type == ModelType.EMBEDDING }
                if (embeddingModels.isEmpty()) return@mapNotNull null
                val preferred = embeddingModels.firstOrNull { it.modelId == PREFERRED_LOCAL_MODEL_ID }
                ResolvedEmbeddingModel(provider, preferred ?: embeddingModels.first())
            }
            .toList()
        // 本地 Qwen3 Embedding 排在任何远程模型前面（§6.2 第 1 步的「优先匹配」）。
        return perProvider.firstOrNull { it.model.modelId == PREFERRED_LOCAL_MODEL_ID }
            ?: perProvider.firstOrNull()
    }

    /**
     * 用 [PROBE_INPUT] 探测维度（§6.2 第 2 步）。失败返回 null，不抛异常。
     */
    suspend fun probeDimensions(resolved: ResolvedEmbeddingModel): Int? = runCatching {
        requestEmbeddings(resolved, listOf(PROBE_INPUT)).firstOrNull()?.size?.takeIf { it > 0 }
    }.onFailure {
        Logging.log(TAG, "探测嵌入维度失败：${it.message}")
    }.getOrNull()

    /**
     * 真正的嵌入调用，范式照 `MemoryFileRecall.requestEmbeddings`（§6.1）。
     *
     * 不做批大小切分、不校验数量与维度——那是 [KnowledgeEmbedder] 的职责。
     */
    override suspend fun requestEmbeddings(
        resolved: ResolvedEmbeddingModel,
        inputs: List<String>,
    ): List<List<Float>> {
        if (inputs.isEmpty()) return emptyList()
        val provider = providerManager.getProviderByType(resolved.providerSetting)
        return provider.generateEmbedding(
            providerSetting = resolved.providerSetting,
            params = EmbeddingGenerationParams(
                model = resolved.model,
                input = inputs,
                customHeaders = resolved.model.customHeaders,
                customBody = resolved.model.customBodies,
            ),
        ).embeddings
    }
}
