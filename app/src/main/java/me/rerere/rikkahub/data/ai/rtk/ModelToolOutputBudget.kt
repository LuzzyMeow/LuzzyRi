package me.rerere.rikkahub.data.ai.rtk

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.resolveEffectiveToolCall

/** 模型侧工具输出上限；UI/会话历史保留完整结果，只截断发给模型的请求副本。 */
internal const val MODEL_TOOL_OUTPUT_MAX_BYTES: Int = 32 * 1024

internal val MODEL_TOOL_OUTPUT_BUDGET_TOOLS: Set<String> = setOf(
    "search_web",
    "bilibili_video",
    "bilibili_search",
    "bilibili_video_get",
    "bilibili_subtitle_get",
    "bilibili_comments_get",
    "bilibili_danmaku_get",
    "bilibili_dynamic_get",
)

/** 只处理搜索/B站这类保留全量 UI 的工具输出，返回新的消息列表，不改动会话中保存的消息。 */
internal fun List<UIMessage>.capModelToolOutputs(
    maxBytes: Int = MODEL_TOOL_OUTPUT_MAX_BYTES,
): List<UIMessage> {
    var changed = false
    val result = map { message ->
        var messageChanged = false
        val parts = message.parts.map { part ->
            if (part is UIMessagePart.Tool && resolveEffectiveToolCall(part).toolName in MODEL_TOOL_OUTPUT_BUDGET_TOOLS) {
                val capped = capToolOutput(part, maxBytes)
                if (capped !== part) {
                    messageChanged = true
                    capped
                } else {
                    part
                }
            } else {
                part
            }
        }
        if (messageChanged) {
            changed = true
            message.copy(parts = parts)
        } else {
            message
        }
    }
    return if (changed) result else this
}

private fun capToolOutput(tool: UIMessagePart.Tool, maxBytes: Int): UIMessagePart.Tool {
    val texts = tool.output.filterIsInstance<UIMessagePart.Text>()
    if (texts.isEmpty()) return tool
    val totalBytes = texts.sumOf { RtkCompressor.utf8ByteLength(it.text) }
    if (totalBytes <= maxBytes) return tool
    val combined = texts.joinToString("\n") { it.text }
    val marker = "[Tool output truncated for model context: $totalBytes bytes total; " +
        "model budget $maxBytes bytes. The full result remains visible in the conversation UI; " +
        "narrow the query or request a smaller range.]\n\n"
    val markerBytes = RtkCompressor.utf8ByteLength(marker)
    val bodyBudget = (maxBytes - markerBytes).coerceAtLeast(0)
    val body = capUtf8HeadTail(combined, bodyBudget)
    val nonText = tool.output.filter { it !is UIMessagePart.Text }
    return tool.copy(output = listOf(UIMessagePart.Text(marker + body)) + nonText)
}

private fun capUtf8HeadTail(text: String, maxBytes: Int): String {
    val totalBytes = RtkCompressor.utf8ByteLength(text)
    if (totalBytes <= maxBytes) return text
    val note = "\n… [truncated] …\n"
    val noteBytes = RtkCompressor.utf8ByteLength(note)
    val bodyBudget = (maxBytes - noteBytes).coerceAtLeast(0)
    if (bodyBudget <= 0) return ""
    val headBudget = (bodyBudget * 2) / 3
    val tailBudget = bodyBudget - headBudget
    val head = takeUtf8Prefix(text, headBudget)
    val tail = takeUtf8Suffix(text, tailBudget)
    return head + note + tail
}

private fun takeUtf8Prefix(text: String, maxBytes: Int): String {
    if (maxBytes <= 0) return ""
    if (RtkCompressor.utf8ByteLength(text) <= maxBytes) return text
    var bytes = 0
    var index = 0
    while (index < text.length) {
        val codePoint = Character.codePointAt(text, index)
        val length = when {
            codePoint < 0x80 -> 1
            codePoint < 0x800 -> 2
            codePoint < 0x10000 -> 3
            else -> 4
        }
        if (bytes + length > maxBytes) break
        bytes += length
        index += Character.charCount(codePoint)
    }
    return text.substring(0, index)
}

private fun takeUtf8Suffix(text: String, maxBytes: Int): String {
    if (maxBytes <= 0) return ""
    if (RtkCompressor.utf8ByteLength(text) <= maxBytes) return text
    var bytes = 0
    var index = text.length
    while (index > 0) {
        val codePoint = Character.codePointBefore(text, index)
        val length = when {
            codePoint < 0x80 -> 1
            codePoint < 0x800 -> 2
            codePoint < 0x10000 -> 3
            else -> 4
        }
        if (bytes + length > maxBytes) break
        bytes += length
        index -= Character.charCount(codePoint)
    }
    return text.substring(index)
}
