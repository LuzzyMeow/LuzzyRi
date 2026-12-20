package me.rerere.rikkahub.data.notes

internal enum class NoteMarkdownBlockKind {
    FRONTMATTER,
    HEADING,
    PARAGRAPH,
    LIST,
    QUOTE,
    CODE,
    TABLE,
    MATH,
    HTML,
    DETAILS,
    DIVIDER,
}

internal data class NoteMarkdownBlock(
    val start: Int,
    val end: Int,
    val text: String,
    val kind: NoteMarkdownBlockKind,
)

private data class SourceLine(
    val start: Int,
    val end: Int,
    val text: String,
)

private val AtxHeading = Regex("""^ {0,3}#{1,6}(?:[ \t]|$)""")
private val SetextUnderline = Regex("""^ {0,3}(?:=+|-+)[ \t]*$""")
private val ListMarker = Regex("""^ {0,3}(?:[-+*]|\d+[.)])[ \t]+""")
private val DividerLine = Regex("""^ {0,3}(?:(?:\*[ \t]*){3,}|(?:-[ \t]*){3,}|(?:_[ \t]*){3,})$""")
private val TableDelimiter = Regex("""^ {0,3}\|?[ \t]*:?-{1,}:?[ \t]*(?:\|[ \t]*:?-{1,}:?[ \t]*)+\|?[ \t]*$""")

/**
 * 把 Markdown 源码拆成顶层块并保留原始区间，供块级所见即所得编辑使用。
 * 列表只承担“确定当前编辑块边界”的职责，不替代 BetterText 的正式解析。
 */
internal fun splitNoteMarkdownBlocks(markdown: String): List<NoteMarkdownBlock> {
    if (markdown.isBlank()) return emptyList()
    val lines = sourceLines(markdown)
    if (lines.isEmpty()) return emptyList()
    val blocks = ArrayList<NoteMarkdownBlock>()

    fun add(startLine: Int, endLine: Int, kind: NoteMarkdownBlockKind) {
        val start = lines[startLine].start
        val end = lines[endLine].end
        if (end > start) {
            blocks += NoteMarkdownBlock(
                start = start,
                end = end,
                text = markdown.substring(start, end),
                kind = kind,
            )
        }
    }

    var index = 0
    if (lines.first().text.trim() == "---") {
        var close = 1
        while (close < lines.size && lines[close].text.trim() != "---") close += 1
        if (close < lines.size) {
            add(0, close, NoteMarkdownBlockKind.FRONTMATTER)
            index = close + 1
        }
    }

    while (index < lines.size) {
        val line = lines[index]
        if (line.text.isBlank()) {
            index += 1
            continue
        }

        val fence = openingFence(line.text)
        if (fence != null) {
            var end = index + 1
            while (end < lines.size && !closingFence(lines[end].text, fence.first, fence.second)) {
                end += 1
            }
            val last = if (end < lines.size) end else lines.lastIndex
            add(index, last, NoteMarkdownBlockKind.CODE)
            index = last + 1
            continue
        }

        val trimmed = line.text.trimStart()
        if (trimmed.startsWith("$$")) {
            var end = index
            if (!(trimmed.length > 2 && trimmed.endsWith("$$"))) {
                end = index + 1
                while (end < lines.size && !lines[end].text.trimEnd().endsWith("$$")) end += 1
                if (end >= lines.size) end = lines.lastIndex
            }
            add(index, end, NoteMarkdownBlockKind.MATH)
            index = end + 1
            continue
        }

        if (trimmed.startsWith("<details", ignoreCase = true)) {
            var end = index + 1
            while (end < lines.size && !lines[end].text.contains("</details>", ignoreCase = true)) {
                end += 1
            }
            val last = if (end < lines.size) end else lines.lastIndex
            add(index, last, NoteMarkdownBlockKind.DETAILS)
            index = last + 1
            continue
        }

        if (trimmed.startsWith("<") && !trimmed.startsWith("<http", ignoreCase = true)) {
            var end = index + 1
            while (end < lines.size && lines[end].text.isNotBlank()) end += 1
            add(index, end - 1, NoteMarkdownBlockKind.HTML)
            index = end
            continue
        }

        if (AtxHeading.containsMatchIn(line.text)) {
            add(index, index, NoteMarkdownBlockKind.HEADING)
            index += 1
            continue
        }

        if (index + 1 < lines.size &&
            line.text.isNotBlank() &&
            !isBlockStarter(lines, index) &&
            SetextUnderline.matches(lines[index + 1].text)
        ) {
            add(index, index + 1, NoteMarkdownBlockKind.HEADING)
            index += 2
            continue
        }

        if (DividerLine.matches(line.text)) {
            add(index, index, NoteMarkdownBlockKind.DIVIDER)
            index += 1
            continue
        }

        if (isTableStart(lines, index)) {
            var end = index + 2
            while (end < lines.size && lines[end].text.isNotBlank() && lines[end].text.contains('|')) {
                end += 1
            }
            add(index, end - 1, NoteMarkdownBlockKind.TABLE)
            index = end
            continue
        }

        if (line.text.trimStart().startsWith(">")) {
            var end = index
            var cursor = index + 1
            while (cursor < lines.size) {
                if (lines[cursor].text.trimStart().startsWith(">")) {
                    end = cursor
                    cursor += 1
                } else if (lines[cursor].text.isBlank() &&
                    cursor + 1 < lines.size &&
                    lines[cursor + 1].text.trimStart().startsWith(">")
                ) {
                    cursor += 1
                } else {
                    break
                }
            }
            add(index, end, NoteMarkdownBlockKind.QUOTE)
            index = end + 1
            continue
        }

        if (ListMarker.containsMatchIn(line.text)) {
            var end = index
            var cursor = index + 1
            while (cursor < lines.size) {
                val current = lines[cursor].text
                if (current.isBlank()) {
                    var next = cursor + 1
                    while (next < lines.size && lines[next].text.isBlank()) next += 1
                    if (next < lines.size &&
                        (ListMarker.containsMatchIn(lines[next].text) ||
                            lines[next].text.takeWhile { it == ' ' }.length >= 2)
                    ) {
                        cursor = next
                        continue
                    }
                    break
                }
                if (isStructuralBlockStart(lines, cursor)) break
                end = cursor
                cursor += 1
            }
            add(index, end, NoteMarkdownBlockKind.LIST)
            index = end + 1
            continue
        }

        var end = index
        var cursor = index + 1
        while (cursor < lines.size) {
            if (lines[cursor].text.isBlank()) break
            if (isStructuralBlockStart(lines, cursor)) break
            if (cursor + 1 < lines.size &&
                lines[cursor].text.isNotBlank() &&
                SetextUnderline.matches(lines[cursor + 1].text)
            ) {
                break
            }
            end = cursor
            cursor += 1
        }
        add(index, end, NoteMarkdownBlockKind.PARAGRAPH)
        index = end + 1
    }
    return blocks
}

internal fun noteMarkdownBlockKind(text: String): NoteMarkdownBlockKind {
    val lines = text.lines().map { it.trimEnd('\r') }
    val firstLine = lines.firstOrNull().orEmpty()
    val trimmed = firstLine.trimStart()
    if (trimmed.isBlank()) return NoteMarkdownBlockKind.PARAGRAPH
    if (openingFence(firstLine) != null) return NoteMarkdownBlockKind.CODE
    if (trimmed.startsWith("$$")) return NoteMarkdownBlockKind.MATH
    if (trimmed.startsWith("<details", ignoreCase = true)) return NoteMarkdownBlockKind.DETAILS
    if (trimmed.startsWith("<") && !trimmed.startsWith("<http", ignoreCase = true)) return NoteMarkdownBlockKind.HTML
    if (AtxHeading.containsMatchIn(firstLine)) return NoteMarkdownBlockKind.HEADING
    if (trimmed.startsWith(">")) return NoteMarkdownBlockKind.QUOTE
    if (ListMarker.containsMatchIn(firstLine)) return NoteMarkdownBlockKind.LIST
    if (DividerLine.matches(firstLine)) return NoteMarkdownBlockKind.DIVIDER
    if (lines.size >= 2 && lines.first().contains('|') && TableDelimiter.matches(lines[1])) {
        return NoteMarkdownBlockKind.TABLE
    }
    if (lines.size >= 2 && SetextUnderline.matches(lines[1])) return NoteMarkdownBlockKind.HEADING
    return NoteMarkdownBlockKind.PARAGRAPH
}

private fun sourceLines(markdown: String): List<SourceLine> {
    val result = ArrayList<SourceLine>()
    var position = 0
    while (position < markdown.length) {
        val newline = markdown.indexOf('\n', position)
        val rawEnd = if (newline < 0) markdown.length else newline
        var contentEnd = rawEnd
        if (contentEnd > position && markdown[contentEnd - 1] == '\r') contentEnd -= 1
        result += SourceLine(
            start = position,
            end = contentEnd,
            text = markdown.substring(position, contentEnd),
        )
        if (newline < 0) break
        position = newline + 1
    }
    return result
}

private fun openingFence(text: String): Pair<Char, Int>? {
    var cursor = 0
    while (cursor < text.length && cursor < 3 && text[cursor] == ' ') cursor += 1
    if (cursor >= text.length) return null
    val char = text[cursor]
    if (char != '`' && char != '~') return null
    var end = cursor
    while (end < text.length && text[end] == char) end += 1
    val length = end - cursor
    if (length < 3) return null
    if (char == '`' && text.substring(end).contains('`')) return null
    return char to length
}

private fun closingFence(text: String, char: Char, minimumLength: Int): Boolean {
    var cursor = 0
    while (cursor < text.length && cursor < 3 && text[cursor] == ' ') cursor += 1
    var end = cursor
    while (end < text.length && text[end] == char) end += 1
    return end - cursor >= minimumLength && text.substring(end).isBlank()
}

private fun isTableStart(lines: List<SourceLine>, index: Int): Boolean {
    if (index + 1 >= lines.size) return false
    if (!lines[index].text.contains('|') || lines[index].text.isBlank()) return false
    if (!TableDelimiter.matches(lines[index + 1].text)) return false
    return true
}

private fun isStructuralBlockStart(lines: List<SourceLine>, index: Int): Boolean {
    val text = lines[index].text
    if (openingFence(text) != null) return true
    if (text.trimStart().startsWith("$$")) return true
    if (text.trimStart().startsWith("<details", ignoreCase = true)) return true
    if (AtxHeading.containsMatchIn(text)) return true
    if (DividerLine.matches(text)) return true
    if (isTableStart(lines, index)) return true
    return false
}

private fun isBlockStarter(lines: List<SourceLine>, index: Int): Boolean {
    val text = lines[index].text
    if (isStructuralBlockStart(lines, index)) return true
    if (text.trimStart().startsWith(">")) return true
    if (ListMarker.containsMatchIn(text)) return true
    if (text.trimStart().startsWith("<")) return true
    return false
}
