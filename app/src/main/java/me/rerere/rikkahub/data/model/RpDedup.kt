package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable

const val RP_DEDUP_CAPABILITY_ID = "rp_dedup"
const val RP_DEDUP_TITLE = "RP去重"

@Serializable
enum class RpDedupMode {
    SMART,
    LIGHT,
    FULL,
}

/**
 * RP增强内部的“RP回复去重”配置。
 *
 * 默认关闭，旧版本序列化数据缺少该字段时会得到这份默认值，因此升级不会改变已有角色行为。
 * 向量嵌入模型不在本配置内选择，而是每次执行时读取当前有效的 RP 记忆嵌入模型。
 */
@Serializable
data class RpDedupSettings(
    val enabled: Boolean = false,
    val mode: RpDedupMode = RpDedupMode.SMART,
    val threshold: Float = 0.70f,
    val maxRetries: Int = 1,
    val historyWindow: Int = 4,
    val embeddingCallLimit: Int = 2,
    // 历史字段名保留兼容；当前表示启用生成后检测与重写，正文始终实时流式显示。
    val streamBuffering: Boolean = true,
) {
    fun normalized(): RpDedupSettings = copy(
        threshold = threshold.takeIf { it.isFinite() }?.coerceIn(0.35f, 0.95f) ?: 0.70f,
        maxRetries = maxRetries.coerceIn(0, 2),
        historyWindow = historyWindow.coerceIn(1, 8),
        embeddingCallLimit = embeddingCallLimit.coerceIn(0, 4),
    )
}

/** 折叠状态下的单行摘要，只取“结果：…”首行，不暴露正文或细节。 */
internal fun rpDedupNoticeSummary(text: String): String = text
    .lineSequence()
    .map { it.trim() }
    .firstOrNull { it.isNotBlank() }
    .orEmpty()
    .removePrefix("结果：")
    .trim()
