package me.rerere.rikkahub.data.ai.dedup

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.findModelById

internal data class RpDedupEmbeddingResolution(
    val available: Boolean,
    val unavailableReason: String? = null,
    val modelId: String? = null,
    val modelName: String? = null,
    val autoSelected: Boolean = false,
    val model: Model? = null,
    val providerSetting: ProviderSetting? = null,
)

/**
 * 每次执行去重前从最新的 RP 记忆设置解析有效嵌入模型。
 *
 * RP回复去重没有独立模型配置：记忆关闭时绝不使用向量；记忆开启但模型缺失、
 * 类型不对或提供商不可用时，调用方收到明确原因并降级到基础检测。
 */
internal fun resolveRpDedupEmbedding(settings: Settings): RpDedupEmbeddingResolution {
    if (!settings.rpMemory.enabled) {
        return RpDedupEmbeddingResolution(
            available = false,
            unavailableReason = "memory_disabled",
        )
    }
    val configuredId = settings.rpMemory.embeddingModelId
    val autoSelected = configuredId == null
    val model = if (configuredId != null) {
        settings.findModelById(configuredId)
            ?: return RpDedupEmbeddingResolution(
                available = false,
                unavailableReason = "embedding_model_missing",
            )
    } else {
        // 与 AGENTS.md 的 RP 记忆约定一致：未手动选择时只读回退到首个可用嵌入模型，
        // 不写回或覆盖用户的记忆设置。
        findFirstAvailableEmbeddingModel(settings)
            ?: return RpDedupEmbeddingResolution(
                available = false,
                unavailableReason = "no_embedding_model",
            )
    }
    if (model.type != ModelType.EMBEDDING) {
        return RpDedupEmbeddingResolution(
            available = false,
            unavailableReason = "model_not_embedding",
        )
    }
    val provider = model.findProvider(settings.providers)
        ?: return RpDedupEmbeddingResolution(
            available = false,
            unavailableReason = "provider_missing",
        )
    return RpDedupEmbeddingResolution(
        available = true,
        modelId = model.id.toString(),
        modelName = model.displayName,
        autoSelected = autoSelected,
        model = model,
        providerSetting = provider,
    )
}

private fun findFirstAvailableEmbeddingModel(settings: Settings): Model? {
    settings.providers.asSequence()
        .filter { it.enabled }
        .flatMap { it.models.asSequence() }
        .firstOrNull { it.type == ModelType.EMBEDDING }
        ?.let { return it }
    return settings.providers.asSequence()
        .flatMap { it.models.asSequence() }
        .firstOrNull { it.type == ModelType.EMBEDDING }
}
