package me.rerere.rikkahub.utils.update

/**
 * 把 release body 转成可安全放进 Compose Text 的纯文本。
 *
 * 不解析或渲染 HTML；标签会被移除，常见换行标签保留为换行。Compose Text 本身不会执行
 * HTML/脚本，这里额外清理标签是为了不让 `<p>` 之类的字面量出现在更新说明里。
 */
object ReleaseNotesFormatter {
    private val SCRIPT_STYLE = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
    private val BREAK_TAG = Regex("(?i)<br\\s*/?>")
    private val BLOCK_END_TAG =
        Regex("(?i)</(?:p|div|h[1-6]|section|article|blockquote|pre)\\s*>")
    private val LIST_END_TAG = Regex("(?i)</li\\s*>")
    private val LIST_OPEN_TAG = Regex("(?i)<li[^>]*>")
    private val ANY_TAG = Regex("(?is)<[^>]+>")
    private val NUMERIC_ENTITY = Regex("&#(\\d{1,7});")
    private val HEX_ENTITY = Regex("&#[xX]([0-9a-fA-F]{1,6});")

    data class Preview(val text: String, val truncated: Boolean)

    fun toPlainText(raw: String): String {
        if (raw.isBlank()) return ""
        var text = raw
        text = SCRIPT_STYLE.replace(text, "")
        text = BREAK_TAG.replace(text, "\n")
        text = BLOCK_END_TAG.replace(text, "\n\n")
        text = LIST_END_TAG.replace(text, "\n")
        text = LIST_OPEN_TAG.replace(text, "• ")
        text = ANY_TAG.replace(text, "")
        text = decodeEntities(text)
        text = text.replace("\r\n", "\n").replace('\r', '\n')
        text = text.replace(Regex("[ \t]+\n"), "\n")
        text = text.replace(Regex("\n[ \t]+"), "\n")
        text = text.replace(Regex("\n{3,}"), "\n\n")
        return text.trim()
    }

    fun preview(text: String, maxLines: Int = 8, maxChars: Int = 600): Preview {
        if (text.isEmpty()) return Preview("", false)
        val lines = text.lines()
        val truncatedByLines = lines.size > maxLines
        val truncatedByChars = text.length > maxChars
        if (!truncatedByLines && !truncatedByChars) return Preview(text, false)
        val limited = lines.take(maxLines).joinToString("\n").take(maxChars).trimEnd()
        return Preview("$limited\n…", true)
    }

    private fun decodeEntities(text: String): String {
        var result = text
        result = result.replace("&nbsp;", " ")
        result = result.replace("&lt;", "<")
        result = result.replace("&gt;", ">")
        result = result.replace("&quot;", "\"")
        result = result.replace("&apos;", "'")
        result = result.replace("&amp;", "&")
        result = NUMERIC_ENTITY.replace(result) { match ->
            decodeCodePoint(match.groupValues[1].toIntOrNull(), match.value)
        }
        result = HEX_ENTITY.replace(result) { match ->
            decodeCodePoint(match.groupValues[1].toIntOrNull(16), match.value)
        }
        return result
    }

    private fun decodeCodePoint(codePoint: Int?, fallback: String): String {
        if (codePoint == null || codePoint !in 0..0x10FFFF) return fallback
        return runCatching { String(Character.toChars(codePoint)) }.getOrDefault(fallback)
    }
}
