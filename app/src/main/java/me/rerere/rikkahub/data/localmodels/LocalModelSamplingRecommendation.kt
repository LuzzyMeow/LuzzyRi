package me.rerere.rikkahub.data.localmodels

import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import me.rerere.ai.provider.providers.local.LocalSamplingSettings

/** 推荐采样值的来源；[NONE] 仅用于表达「没有推荐」，正常识别成功时返回前两者之一。 */
enum class LocalSamplingRecommendationSource {
    /** 模型自带的 GGUF 元数据 `general.sampling.*`。 */
    GGUF_METADATA,
    /** 按 `general.architecture` 映射到公开的模型族官方推荐。 */
    MODEL_FAMILY,
    NONE,
}

/**
 * 自动识别出的采样推荐。
 *
 * [familyLabel] 只在 [source] == [LocalSamplingRecommendationSource.MODEL_FAMILY] 时给出，
 * 供 UI 显示例如「已按 Qwen3.5 推荐值自动填入」。
 */
data class LocalModelSamplingRecommendation(
    val settings: LocalSamplingSettings? = null,
    val source: LocalSamplingRecommendationSource = LocalSamplingRecommendationSource.NONE,
    val familyLabel: String? = null,
)

/**
 * 采样推荐解析（纯函数）：
 *
 * 优先级 1：GGUF 自带 `general.sampling.*` → 映射 temp/top_k/top_p/penalty_repeat，
 *           缺的字段保持 null，不与模型族推荐混填；越界/非有限值被 [LocalSamplingSettings.normalized] 丢弃。
 * 优先级 2：按 `general.architecture` 映射模型族推荐；目前只收录有公开依据的 `qwen35`。
 * 优先级 3：没有可用推荐 → 返回 null，UI 维持「留空跟随角色 / 内置默认」。
 *
 * 不映射 `min_p` / `penalty_last_n` / `presence_penalty` 等：设置里没有对应字段，不能假装生效。
 */
fun recommendLocalSampling(metadata: GgufMetadata?): LocalModelSamplingRecommendation? {
    if (metadata == null) return null
    samplingFromGguf(metadata.sampling)?.let { settings ->
        return LocalModelSamplingRecommendation(
            settings = settings,
            source = LocalSamplingRecommendationSource.GGUF_METADATA,
        )
    }
    val architecture = metadata.architecture?.trim()?.lowercase(Locale.ROOT) ?: return null
    return when (architecture) {
        "qwen35" -> QWEN35_TEXT_RECOMMENDATION
        else -> null
    }
}

/**
 * Qwen3.5 官方模型卡 `Best Practices`（https://huggingface.co/Qwen/Qwen3.5-0.8B 的 README）：
 * - Non-thinking mode 文本任务：temperature=1.0, top_p=1.00, top_k=20, min_p=0.0,
 *   presence_penalty=2.0, repetition_penalty=1.0；
 * - Thinking mode 文本任务：temperature=1.0, top_p=0.95, top_k=20, min_p=0.0,
 *   presence_penalty=1.5, repetition_penalty=1.0。
 *
 * 本应用只有 temperature/topP/topK/repeatPenalty/maxTokens，没有 min_p 与 presence_penalty，
 * 因此映射 non-thinking 文本任务的 temperature=1.0、topP=1.0、topK=20、repeatPenalty=1.0。
 * `repeatPenalty=1.0f` 在 [LocalSamplingSettings] / llama.cpp 语义里是「关闭重复惩罚」，
 * 与官方 `repetition_penalty=1.0` 一致。maxTokens 官方无推荐，保持 null。
 */
private val QWEN35_TEXT_RECOMMENDATION = LocalModelSamplingRecommendation(
    settings = LocalSamplingSettings(
        temperature = 1.0f,
        topP = 1.0f,
        topK = 20,
        repeatPenalty = 1.0f,
    ).normalized(),
    source = LocalSamplingRecommendationSource.MODEL_FAMILY,
    familyLabel = "Qwen3.5",
)

private fun samplingFromGguf(sampling: Map<String, Double>): LocalSamplingSettings? {
    if (sampling.isEmpty()) return null
    val mapped = LocalSamplingSettings(
        temperature = sampling["temp"]?.toSamplingFloat(),
        topP = sampling["top_p"]?.toSamplingFloat(),
        topK = sampling["top_k"]?.toWholeInt(),
        repeatPenalty = sampling["penalty_repeat"]?.toSamplingFloat(),
    ).normalized()
    // 只带不支持的键（例如仅有 min_p）或全部越界时视为没有可用元数据，可回落到模型族推荐。
    return mapped.takeIf { it.hasAnyValue }
}

private fun Double.toSamplingFloat(): Float? {
    if (!isFinite()) return null
    return toFloat().takeIf { it.isFinite() }
}

private fun Double.toWholeInt(): Int? {
    if (!isFinite()) return null
    if (this != Math.rint(this)) return null
    if (this < Int.MIN_VALUE.toDouble() || this > Int.MAX_VALUE.toDouble()) return null
    return toInt()
}

/**
 * 读取文件并返回采样推荐；任何读取/解析失败都返回 null。
 * 供后台 IO 线程调用，不阻塞 Compose 重组。
 */
fun loadLocalSamplingRecommendation(file: File): LocalModelSamplingRecommendation? {
    val metadata = GgufMetadataReader.read(file) ?: return null
    return recommendLocalSampling(metadata)
}

/**
 * 进程内推荐缓存：按 entryId + 文件路径 + mtime + 文件长度 命中，模型文件变动（更新/重下）后自动失效。
 *
 * 同一模型详情反复重组、切换宽窄屏或旋转时不必重复解析 25MB 头部；
 * 缓存也保存「无推荐」结果，避免对同一无元数据的模型反复读盘。
 */
object LocalModelSamplingAdvisor {
    private data class CacheEntry(val recommendation: LocalModelSamplingRecommendation?)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    fun recommendCached(entryId: String, file: File): LocalModelSamplingRecommendation? {
        if (!file.isFile) return null
        val modified = file.lastModified()
        val length = file.length()
        val prefix = "$entryId|"
        val key = "$prefix${file.absolutePath}|$modified|$length"
        cache[key]?.let { return it.recommendation }
        val loaded = runCatching { loadLocalSamplingRecommendation(file) }.getOrNull()
        // 同一 entry 的旧 mtime/长度缓存已被新文件取代，顺手移除，避免长期累积。
        cache.keys.filter { it.startsWith(prefix) && it != key }.forEach { cache.remove(it) }
        cache[key] = CacheEntry(loaded)
        return loaded
    }

    internal fun clearCache() {
        cache.clear()
    }
}
