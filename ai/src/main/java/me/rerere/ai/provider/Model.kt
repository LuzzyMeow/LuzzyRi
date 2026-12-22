package me.rerere.ai.provider

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.rerere.ai.provider.providers.local.LocalSamplingSettings
import kotlin.uuid.Uuid

@Serializable
data class Model(
    val modelId: String = "",
    val displayName: String = "",
    val id: Uuid = Uuid.random(),
    val type: ModelType = ModelType.CHAT,
    val customHeaders: List<CustomHeader> = emptyList(),
    val customBodies: List<CustomBody> = emptyList(),
    val inputModalities: List<Modality> = listOf(Modality.TEXT),
    val outputModalities: List<Modality> = listOf(Modality.TEXT),
    val abilities: List<ModelAbility> = emptyList(),
    val tools: Set<BuiltInTools> = emptySet(),
    val providerOverwrite: ProviderSetting? = null,
    // 上下文窗口大小(token)
    val contextLength: Int = 1_000_000,
    // 自动压缩绝对 token 阈值；null 表示继承全局设置，优先于旧比例阈值
    val compactionThresholdTokens: Int? = null,
    /** Retained for decoding settings and model snapshots from earlier versions. */
    val localSampling: LocalSamplingSettings = LocalSamplingSettings(),
    val priceConfig: ModelPriceConfig? = null,
)

@Serializable
data class ModelPriceConfig(
    val enabled: Boolean = true,
    val currency: String = "CNY",
    val multiplier: Double = 1.0,
    val cacheWriteTtlsMinutes: List<Int> = listOf(30, 720),
    val fallbackCacheWriteTtlMinutes: Int? = 30,
    val tiers: List<ModelPriceTier> = emptyList(),
)

@Serializable
data class ModelPriceTier(
    val maxInputTokens: Int? = null,
    val inputPerMillion: Double? = null,
    val outputPerMillion: Double? = null,
    val cacheReadPerMillion: Double? = null,
    val cacheWritePrices: List<ModelCacheWritePrice> = emptyList(),
)

@Serializable
data class ModelCacheWritePrice(
    val ttlMinutes: Int,
    val pricePerMillion: Double,
)

/**
 * 按空格分隔的关键词筛选模型：忽略大小写，每个关键词都要命中模型 ID 或显示名称的一部分，
 * 关键词之间不要求顺序。没有关键词时返回原列表。
 */
fun List<Model>.filterByKeywords(query: String): List<Model> {
    val keywords = query.split(" ").filter { it.isNotBlank() }
    if (keywords.isEmpty()) return this
    return filter { model ->
        keywords.all { keyword ->
            model.modelId.contains(keyword, ignoreCase = true) ||
                model.displayName.contains(keyword, ignoreCase = true)
        }
    }
}

@Serializable
enum class ModelType {
    CHAT,
    IMAGE,
    EMBEDDING,
}

@Serializable
enum class Modality {
    TEXT,
    IMAGE,
    AUDIO,
}

@Serializable
enum class ModelAbility {
    TOOL,
    REASONING,
}

// 模型(提供商)提供的内置工具选项
@Serializable
sealed class BuiltInTools {
    // https://ai.google.dev/gemini-api/docs/google-search?hl=zh-cn
    @Serializable
    @SerialName("search")
    data object Search : BuiltInTools()

    // https://ai.google.dev/gemini-api/docs/url-context?hl=zh-cn
    @Serializable
    @SerialName("url_context")
    data object UrlContext : BuiltInTools()

    @Serializable
    @SerialName("image_generation")
    data object ImageGeneration : BuiltInTools()
}

/**
 * 内置工具的稳定序列化顺序。
 *
 * [Model.tools] 是 Set，遍历顺序取决于具体实现；序列化到供应商请求（Claude/Responses/Gemini）
 * 前必须固定，否则同一会话的 tools 前缀可能抖动，破坏提示词缓存。
 */
fun Set<BuiltInTools>.stableOrder(): List<BuiltInTools> = sortedBy { tool ->
    when (tool) {
        BuiltInTools.Search -> 0
        BuiltInTools.UrlContext -> 1
        BuiltInTools.ImageGeneration -> 2
    }
}
