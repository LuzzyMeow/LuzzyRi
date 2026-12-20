package me.rerere.rikkahub.data.knowledge

import kotlinx.coroutines.CancellationException
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderSetting
import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Lorebook
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** An OpenAI-compatible configuration supplies the text embedding endpoint unless explicitly unsupported. */
internal fun supportsKnowledgeEmbeddings(provider: ProviderSetting): Boolean {
    if (provider is ProviderSetting.Google) {
        return provider.enabled && !provider.vertexAI && provider.apiKey.isNotBlank() &&
            provider.baseUrl.trimEnd('/') == "https://generativelanguage.googleapis.com/v1beta"
    }
    if (provider !is ProviderSetting.OpenAI || !provider.enabled) return false
    if (provider.backend != ProviderBackend.REMOTE) return false
    return when (provider.baseUrl.toHttpUrlOrNull()?.host) {
        null, "api2.ssll.asia", "api.deepseek.com" -> false
        else -> true
    }
}

internal fun supportsKnowledgeModel(provider: ProviderSetting, model: Model): Boolean =
    model.type == ModelType.EMBEDDING && (provider !is ProviderSetting.Google ||
        model.modelId.removePrefix("models/") in setOf("gemini-embedding-001", "gemini-embedding-2"))

/** Prefer multimodal Gemini embedding-2, then Gemini embedding text models, then the first usable model. */
internal fun pickPreferredEmbeddingModel(candidates: List<ResolvedEmbeddingModel>): ResolvedEmbeddingModel? =
    candidates.firstOrNull { it.supportsMedia() }
        ?: candidates.firstOrNull { it.model.modelId.removePrefix("models/").startsWith("gemini-embedding") }
        ?: candidates.firstOrNull()

/**
 * 一个已解析出来的嵌入模型：提供商配置 + 模型本身。
 *
 * OpenAI 兼容请求通过 ProviderManager，Gemini Developer API 由知识库独立接入。
 */
data class ResolvedEmbeddingModel(
    val providerSetting: ProviderSetting,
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
    fun isLocalLlamaCpp(): Boolean = (providerSetting as? ProviderSetting.OpenAI)?.backend == ProviderBackend.LOCAL_LLAMA_CPP

    fun supportsMedia(): Boolean = providerSetting is ProviderSetting.Google &&
        model.modelId.removePrefix("models/") == "gemini-embedding-2"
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
/** One embedding model the user can pick right now. */
data class AvailableEmbeddingModel(
    val modelId: String,
    val providerId: String,
    val providerName: String,
    val modelName: String,
    val modelKey: String,
    val supportsMedia: Boolean,
) {
    fun label(): String = "$providerName / $modelName".trim()
}

/** Detailed result of resolving a library's embedding binding. */
data class EmbeddingModelResolution(
    val resolved: ResolvedEmbeddingModel?,
    val configuredModelId: String?,
    val configuredModelValid: Boolean,
    val usedFallback: Boolean,
    val message: String?,
    val available: List<AvailableEmbeddingModel>,
) {
    val availableSummary: String
        get() = if (available.isEmpty()) {
            "no embedding model is configured"
        } else {
            available.joinToString("; ") { "${it.modelId} (${it.label()})" }
        }
}

interface KnowledgeEmbeddingGateway {
    /** 已绑定的库必须命中绑定。未绑定的库才进行自动预选。 */
    suspend fun resolveForBase(base: KnowledgeBaseEntity): ResolvedEmbeddingModel?

    /** 世界书合并后的解析入口；生产实现按显式世界书模型或记忆模式解析，不回退 Gemini 首选。 */
    suspend fun resolveForWorldbook(
        book: Lorebook,
        assistant: Assistant? = null,
    ): EmbeddingModelResolution = resolveForBaseDetailed(
        KnowledgeBaseEntity(
            id = book.id.toString(),
            name = book.name,
            embeddingModelId = book.knowledgeEmbeddingModelId?.toString(),
            topK = book.knowledgeTopK,
            threshold = book.knowledgeThreshold,
            createdAt = 0L,
            updatedAt = 0L,
        )
    )

    /**
     * Detailed resolution with fallback diagnostics.
     *
     * Test fakes only need to implement [resolveForBase]; production overrides this with the
     * full validation / fallback behaviour.
     */
    suspend fun resolveForBaseDetailed(base: KnowledgeBaseEntity): EmbeddingModelResolution {
        val resolved = resolveForBase(base)
        val available = if (resolved == null) emptyList() else listOf(
            AvailableEmbeddingModel(
                modelId = resolved.modelId,
                providerId = resolved.providerId,
                providerName = resolved.providerSetting.name,
                modelName = resolved.model.displayName.ifBlank { resolved.model.modelId },
                modelKey = resolved.model.modelId,
                supportsMedia = resolved.supportsMedia(),
            )
        )
        return EmbeddingModelResolution(
            resolved = resolved,
            configuredModelId = base.embeddingModelId,
            configuredModelValid = resolved != null && (base.embeddingModelId == null || base.embeddingModelId == resolved.modelId),
            usedFallback = false,
            message = if (resolved == null) "No usable embedding model is configured." else null,
            available = available,
        )
    }

    /** 一次请求拿回 [inputs] 对应的向量；不切批、不校验。 */
    suspend fun requestEmbeddings(
        resolved: ResolvedEmbeddingModel,
        inputs: List<String>,
    ): List<List<Float>>
}

class KnowledgeEmbeddingResolver(
    private val providerManager: ProviderManager,
    private val settingsStore: SettingsStore,
) : KnowledgeEmbeddingRequester, KnowledgeEmbeddingGateway, KoinComponent {
    private val client: OkHttpClient by inject()
    internal val gemini by lazy { KnowledgeGeminiApi(client) }
    companion object {
        private const val TAG = "KnowledgeEmbeddingResolver"

        /** 探测维度用的固定输入（§6.2 第 2 步）。 */
        const val PROBE_INPUT = "test"
    }

    /**
     * 按保存的供应商与模型 UUID 解析绑定。旧数据没有供应商 UUID 时要求模型 UUID 唯一。
     */
    override suspend fun resolveForBase(base: KnowledgeBaseEntity): ResolvedEmbeddingModel? {
        return resolveForBaseDetailed(base).resolved
    }

    override suspend fun resolveForBaseDetailed(base: KnowledgeBaseEntity): EmbeddingModelResolution {
        val providers = settingsStore.awaitLoaded().providers
        val available = availableEmbeddingModels(providers)
        val configuredId = base.embeddingModelId
        if (configuredId != null) {
            val found = findEmbeddingModel(providers, configuredId, base.embeddingProviderId)
            if (found != null) {
                return EmbeddingModelResolution(
                    resolved = found,
                    configuredModelId = configuredId,
                    configuredModelValid = true,
                    usedFallback = false,
                    message = null,
                    available = available,
                )
            }
            val fallback = pickBestEmbeddingModel(providers, available)
            val message = if (fallback == null) {
                "Configured embedding model $configuredId is no longer valid and no usable embedding model is configured. " +
                    "Available models: ${available.joinToString("; ") { it.modelId }.ifBlank { "none" }}"
            } else {
                "Configured embedding model $configuredId is no longer valid; falling back to " +
                    "${fallback.modelId} (${fallback.providerSetting.name} / ${fallback.model.displayName.ifBlank { fallback.model.modelId }}). " +
                    "Available models: ${available.joinToString("; ") { it.modelId }}"
            }
            Logging.log(TAG, "库 ${base.id} 的嵌入模型 $configuredId 失效：$message")
            return EmbeddingModelResolution(
                resolved = fallback,
                configuredModelId = configuredId,
                configuredModelValid = false,
                usedFallback = fallback != null,
                message = message,
                available = available,
            )
        }
        val fallback = pickBestEmbeddingModel(providers, available)
        return if (fallback == null) {
            EmbeddingModelResolution(
                resolved = null,
                configuredModelId = null,
                configuredModelValid = false,
                usedFallback = false,
                message = "未配置可用的嵌入模型，无法建立索引。Available models: none. " +
                    "请在供应商中启用支持嵌入的模型（例如 gemini-embedding-2）。",
                available = available,
            )
        } else {
            EmbeddingModelResolution(
                resolved = fallback,
                configuredModelId = null,
                configuredModelValid = false,
                usedFallback = true,
                message = "Library has no embedding binding; using ${fallback.modelId} (${fallback.providerSetting.name}).",
                available = available,
            )
        }
    }

    /** All usable embedding models in provider order. */
    suspend fun availableEmbeddingModels(): List<AvailableEmbeddingModel> =
        availableEmbeddingModels(settingsStore.awaitLoaded().providers)

    suspend fun findEmbeddingModel(modelId: String, providerId: String? = null): ResolvedEmbeddingModel? =
        findEmbeddingModel(settingsStore.awaitLoaded().providers, modelId, providerId)

    private fun findEmbeddingModel(
        providers: List<ProviderSetting>, modelId: String, providerId: String?,
    ): ResolvedEmbeddingModel? = findUsableEmbeddingModel(providers, modelId, providerId)

    private fun availableEmbeddingModels(providers: List<ProviderSetting>): List<AvailableEmbeddingModel> =
        listUsableEmbeddingModels(providers)

    /**
     * 自动预选只用文本嵌入。向 Gemini 发送原始文件需要用户显式选择对应模型。
     */
    suspend fun pickEmbeddingModel(): ResolvedEmbeddingModel? =
        pickEmbeddingModel(settingsStore.awaitLoaded().providers)

    private fun pickEmbeddingModel(providers: List<ProviderSetting>): ResolvedEmbeddingModel? {
        return pickBestEmbeddingModel(providers, availableEmbeddingModels(providers))
    }

    /**
     * Prefer a multimodal Gemini embedding model when one is configured, otherwise the first
     * usable embedding model. Google providers are included (not only OpenAI-compatible ones).
     */
    private fun pickBestEmbeddingModel(
        providers: List<ProviderSetting>,
        available: List<AvailableEmbeddingModel>,
    ): ResolvedEmbeddingModel? {
        val candidates = available.mapNotNull { item ->
            findEmbeddingModel(providers, item.modelId, item.providerId)
        }
        val preferred = pickPreferredEmbeddingModel(candidates) ?: return null
        return findEmbeddingModel(providers, preferred.modelId, preferred.providerId)
    }

    /**
     * 用 [PROBE_INPUT] 探测维度（§6.2 第 2 步）。失败返回 null，不抛异常。
     */
    suspend fun probeDimensions(resolved: ResolvedEmbeddingModel): Int? = runCatching {
        requestEmbeddings(resolved, listOf(PROBE_INPUT)).singleOrNull()
            ?.takeIf { it.isNotEmpty() && it.all(Float::isFinite) }?.size
    }.onFailure {
        if (it is CancellationException || it.isNetworkLike()) throw it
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
        if (resolved.providerSetting is ProviderSetting.Google) {
            return gemini.embedText(resolved.providerSetting, resolved.model.modelId, inputs)
        }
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

    /**
     * 世界书合并后的嵌入解析：
     * - 世界书显式选择模型时使用该模型；
     * - 否则跟随记忆设置内启用的嵌入模型（RP 读 `rpMemory.embeddingModelId`，NORMAL 可回退角色模型）；
     * - 不回退 Gemini 首选，也不在未绑定/无效时静默选择其它模型。
     */
    override suspend fun resolveForWorldbook(
        book: Lorebook,
        assistant: Assistant?,
    ): EmbeddingModelResolution {
        val settings = settingsStore.awaitLoaded()
        return resolveWorldbookEmbeddingSelection(
            book = book,
            assistant = assistant,
            settings = settings,
            providers = settings.providers,
        )
    }
}

internal fun findUsableEmbeddingModel(
    providers: List<ProviderSetting>,
    modelId: String,
    providerId: String? = null,
): ResolvedEmbeddingModel? = providers.asSequence()
    .filter { supportsKnowledgeEmbeddings(it) && (providerId == null || it.id.toString() == providerId) }
    .flatMap { provider -> provider.models.asSequence().map { ResolvedEmbeddingModel(provider, it) } }
    .filter { it.modelId == modelId && supportsKnowledgeModel(it.providerSetting, it.model) }
    .singleOrNull()

internal fun listUsableEmbeddingModels(
    providers: List<ProviderSetting>,
): List<AvailableEmbeddingModel> = providers.asSequence()
    .filter(::supportsKnowledgeEmbeddings)
    .flatMap { provider ->
        provider.models.asSequence()
            .filter { supportsKnowledgeModel(provider, it) }
            .map { model ->
                AvailableEmbeddingModel(
                    modelId = model.id.toString(),
                    providerId = provider.id.toString(),
                    providerName = provider.name,
                    modelName = model.displayName.ifBlank { model.modelId },
                    modelKey = model.modelId,
                    supportsMedia = provider is ProviderSetting.Google &&
                        model.modelId.removePrefix("models/") == "gemini-embedding-2",
                )
            }
    }
    .distinctBy { it.modelId }
    .toList()

/**
 * 世界书嵌入模型选择：
 * 1. 世界书显式模型有效时优先；
 * 2. 显式模型已失效时回退到记忆设置的模型（自动提示重建索引）；
 * 3. 未显式选择时跟随记忆设置；
 * 4. 记忆设置没有可用模型时明确报错，不静默猜测其他模型。
 */
internal fun resolveWorldbookEmbeddingSelection(
    book: Lorebook,
    assistant: Assistant?,
    settings: Settings,
    providers: List<ProviderSetting> = settings.providers,
): EmbeddingModelResolution {
    val available = listUsableEmbeddingModels(providers)
    fun invalid(message: String, configuredId: String? = null) =
        EmbeddingModelResolution(
            resolved = null,
            configuredModelId = configuredId ?: book.knowledgeEmbeddingModelId?.toString(),
            configuredModelValid = false,
            usedFallback = false,
            message = message,
            available = available,
        )

    val memoryModelId = resolveWorldbookMemoryEmbeddingModelId(settings, assistant)
    val memoryModel = memoryModelId?.let { id ->
        findUsableEmbeddingModel(providers, id.toString())
    }
    val explicit = book.knowledgeEmbeddingModelId
    if (explicit != null) {
        val found = findUsableEmbeddingModel(providers, explicit.toString())
        if (found != null) {
            return EmbeddingModelResolution(
                resolved = found,
                configuredModelId = found.modelId,
                configuredModelValid = true,
                usedFallback = false,
                message = null,
                available = available,
            )
        }
        if (memoryModel != null) {
            return EmbeddingModelResolution(
                resolved = memoryModel,
                configuredModelId = explicit.toString(),
                configuredModelValid = false,
                usedFallback = true,
                message = "世界书选择的嵌入模型 $explicit 已失效，已回退到记忆设置的嵌入模型 " +
                    "${memoryModel.modelId}（${memoryModel.providerSetting.name} / " +
                    "${memoryModel.model.displayName.ifBlank { memoryModel.model.modelId }}），请重建索引。",
                available = available,
            )
        }
        return invalid(
            "世界书选择的嵌入模型 $explicit 已失效且记忆设置没有可用的嵌入模型；" +
                "请在记忆设置中绑定嵌入模型，或重新为本世界书选择模型。",
            configuredId = explicit.toString(),
        )
    }

    if (memoryModelId == null) {
        return invalid(
            "世界书未选择嵌入模型，且记忆设置没有绑定可用的嵌入模型；请在记忆设置中选择嵌入模型，或为本世界书显式选择模型。",
            configuredId = null,
        )
    }
    val found = memoryModel
        ?: return invalid("记忆设置绑定的嵌入模型 $memoryModelId 已失效或不是可用的 EMBEDDING 模型")
    return EmbeddingModelResolution(
        resolved = found,
        configuredModelId = found.modelId,
        configuredModelValid = true,
        usedFallback = false,
        message = null,
        available = available,
    )
}

/**
 * 世界书默认嵌入模型来源：世界书显式模型之外，必须来自启用的记忆设置。
 * - 优先使用启用状态下已绑定的 `settings.rpMemory.embeddingModelId`，让同一本世界书在
 *   不同角色（含群聊）之间共享稳定的向量空间；
 * - 全局记忆没有启用/未绑定时，NORMAL 角色可回退到 `assistant.memoryEmbeddingModelId`；
 * - RP 角色或无角色上下文在全局记忆不可用时返回 null，不静默改用其它模型。
 */
internal fun resolveWorldbookMemoryEmbeddingModelId(
    settings: me.rerere.rikkahub.data.datastore.Settings,
    assistant: Assistant?,
): kotlin.uuid.Uuid? {
    if (settings.rpMemory.enabled && settings.rpMemory.embeddingModelId != null) {
        return settings.rpMemory.embeddingModelId
    }
    if (assistant != null && assistant.memoryMode == AssistantMemoryMode.NORMAL) {
        return assistant.memoryEmbeddingModelId
    }
    return null
}
