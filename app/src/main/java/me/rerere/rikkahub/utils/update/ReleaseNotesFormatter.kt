package me.rerere.rikkahub.utils.update

/**
 * 把 GitHub release body（Markdown + 部分 HTML）整理为可渲染的 Markdown 与图文分段。
 *
 * 更新弹窗与 GitHub Release 图文保持一致：保留 Markdown 标题/列表/表格/代码，把发布页常用的
 * `<h1..6>`、`<p>`、`<img>`、`<ul>/<li>`、`<strong>/<em>/<code>` 转成等价 Markdown，再移除其余
 * HTML 结构并解码实体。代码围栏内容原样保留；脚本/样式/注释与不安全标签被移除。
 */
object ReleaseNotesFormatter {
    sealed interface Segment {
        data class Markdown(val content: String) : Segment
        data class Image(val url: String, val alt: String) : Segment
    }

    private val SCRIPT_STYLE = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
    private val COMMENT = Regex("(?s)<!--.*?-->")
    private val BREAK_TAG = Regex("(?i)<br\\s*/?>")
    private val BLOCK_END_TAG =
        Regex("(?i)</(?:p|div|h[1-6]|section|article|blockquote|pre)\\s*>")
    private val LIST_END_TAG = Regex("(?i)</li\\s*>")
    private val LIST_OPEN_TAG = Regex("(?i)<li[^>]*>")
    private val ANY_TAG = Regex("(?is)<[^>]+>")
    private val HEADING_OPEN = Regex("(?i)<h([1-6])\\b[^>]*>")
    private val HEADING_CLOSE = Regex("(?i)</h[1-6]\\s*>")
    private val IMG_TAG = Regex("(?is)<img\\b[^>]*>")
    private val STRONG_OPEN = Regex("(?i)<(?:strong|b)\\b[^>]*>")
    private val STRONG_CLOSE = Regex("(?i)</(?:strong|b)\\s*>")
    private val EM_OPEN = Regex("(?i)<(?:em|i)\\b[^>]*>")
    private val EM_CLOSE = Regex("(?i)</(?:em|i)\\s*>")
    private val CODE_OPEN = Regex("(?i)<code\\b[^>]*>")
    private val CODE_CLOSE = Regex("(?i)</code\\s*>")
    private val UL_OPEN = Regex("(?i)<(?:ul|ol)\\b[^>]*>")
    private val UL_CLOSE = Regex("(?i)</(?:ul|ol)\\s*>")
    private val TABLE_END = Regex("(?i)</(?:tr|table)\\s*>")
    private val FENCE = Regex("(?ms)^(```|~~~)[^\n]*\n.*?^\\1\\s*$")
    private val PLACEHOLDER = Regex("\u0000CODE(\\d+)\u0000")
    private val IMAGE_LINK = Regex("!\\[([^\\]]*)]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)")
    private val NUMERIC_ENTITY = Regex("&#(\\d{1,7});")
    private val HEX_ENTITY = Regex("&#[xX]([0-9a-fA-F]{1,6});")

    data class Preview(val text: String, val truncated: Boolean)

    fun toMarkdown(raw: String): String {
        if (raw.isBlank()) return ""
        val fences = ArrayList<String>()
        var text = raw.replace("\r\n", "\n").replace('\r', '\n')
        text = FENCE.replace(text) { match ->
            val token = "\u0000CODE${fences.size}\u0000"
            fences += match.value
            token
        }
        text = SCRIPT_STYLE.replace(text, "")
        text = COMMENT.replace(text, "")
        text = IMG_TAG.replace(text) { parseImgTag(it.value) }
        text = HEADING_OPEN.replace(text) { match ->
            "\n\n" + "#".repeat(match.groupValues[1].toInt()) + " "
        }
        text = HEADING_CLOSE.replace(text, "\n\n")
        text = STRONG_OPEN.replace(text, "**")
        text = STRONG_CLOSE.replace(text, "**")
        text = EM_OPEN.replace(text, "*")
        text = EM_CLOSE.replace(text, "*")
        text = CODE_OPEN.replace(text, "`")
        text = CODE_CLOSE.replace(text, "`")
        text = BREAK_TAG.replace(text, "\n")
        text = LIST_OPEN_TAG.replace(text, "- ")
        text = LIST_END_TAG.replace(text, "\n")
        text = UL_OPEN.replace(text, "\n")
        text = UL_CLOSE.replace(text, "\n\n")
        text = BLOCK_END_TAG.replace(text, "\n\n")
        text = TABLE_END.replace(text, "\n\n")
        text = ANY_TAG.replace(text, "")
        text = decodeEntities(text)
        text = PLACEHOLDER.replace(text) { match ->
            fences.getOrElse(match.groupValues[1].toInt()) { "" }
        }
        text = text.replace(Regex("[ \\t]+\\n"), "\n")
        text = text.replace(Regex("\\n[ \\t]+"), "\n")
        text = text.replace(Regex("\\n{3,}"), "\n\n")
        return text.trim().replace("\u0000", "")
    }

    /** 将 Markdown 拆为有序的文字与图片段，图片由更新弹窗通过镜像候选加载。 */
    fun splitSegments(markdown: String): List<Segment> {
        if (markdown.isBlank()) return emptyList()
        val fences = ArrayList<String>()
        val protectedMarkdown = FENCE.replace(markdown) { match ->
            val token = "\u0000CODE${fences.size}\u0000"
            fences += match.value
            token
        }
        val segments = ArrayList<Segment>()
        var cursor = 0
        fun addMarkdown(part: String) {
            val trimmed = PLACEHOLDER.replace(part.trim()) { match ->
                fences.getOrElse(match.groupValues[1].toInt()) { "" }
            }.trim()
            if (trimmed.isNotEmpty()) segments += Segment.Markdown(trimmed)
        }
        for (match in IMAGE_LINK.findAll(protectedMarkdown)) {
            addMarkdown(protectedMarkdown.substring(cursor, match.range.first))
            val alt = decodeEntities(match.groupValues[1]).trim()
            val url = decodeEntities(match.groupValues[2]).trim()
            segments += if (url.isNotBlank()) Segment.Image(url, alt) else Segment.Markdown(alt)
            cursor = match.range.last + 1
        }
        addMarkdown(protectedMarkdown.substring(cursor))
        return segments
    }

    private fun parseImgTag(tag: String): String {
        val src = attr(tag, "src")
        if (src.isNullOrBlank()) return ""
        val alt = attr(tag, "alt").orEmpty()
        return "![$alt]($src)\n\n"
    }

    private fun attr(tag: String, name: String): String? {
        val regex = Regex(
            "(?i)\\b$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))"
        )
        val match = regex.find(tag) ?: return null
        return match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
    }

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
