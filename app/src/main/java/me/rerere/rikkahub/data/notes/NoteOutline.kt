package me.rerere.rikkahub.data.notes

data class NoteOutlineHeading(
    val level: Int,
    val title: String,
    val offset: Int,
    val line: Int,
)

data class NotePreviewSection(
    val heading: NoteOutlineHeading?,
    val headingIndex: Int?,
    val markdown: String,
)

/**
 * Extracts ATX and Setext headings outside frontmatter, fenced code and inline code. Offsets stay
 * relative to the original Markdown so the editor can move its cursor directly to a heading.
 */
fun extractNoteOutline(markdown: String): List<NoteOutlineHeading> {
    if (markdown.isBlank()) return emptyList()
    val masked = NoteMarkdownParser.maskFrontmatter(markdown)
    val lines = masked.split('\n')
    val lineOffsets = IntArray(lines.size)
    var runningOffset = 0
    for (index in lines.indices) {
        lineOffsets[index] = runningOffset
        runningOffset += lines[index].length + 1
    }

    val headings = ArrayList<NoteOutlineHeading>()
    var fenceChar: Char? = null
    var fenceLength = 0
    var index = 0
    while (index < lines.size) {
        val raw = lines[index].trimEnd('\r')
        val fence = leadingFenceRun(raw)
        if (fenceChar == null) {
            if (fence != null) {
                fenceChar = fence.first
                fenceLength = fence.second
                index += 1
                continue
            }
            val atx = atxHeadingRegex.matchEntire(raw)
            if (atx != null) {
                val title = atx.groupValues[2]
                    .replace(Regex("""[ \t]+#+[ \t]*$"""), "")
                    .trim()
                if (title.isNotEmpty()) {
                    headings += NoteOutlineHeading(
                        level = atx.groupValues[1].length,
                        title = title,
                        offset = lineOffsets[index],
                        line = index + 1,
                    )
                }
                index += 1
                continue
            }
            if (index + 1 < lines.size && raw.isNotBlank() && !isBlockStarter(raw)) {
                val underline = setextUnderlineRegex.matchEntire(lines[index + 1].trimEnd('\r'))
                if (underline != null) {
                    val title = raw.trim()
                    if (title.isNotEmpty()) {
                        headings += NoteOutlineHeading(
                            level = if (underline.groupValues[1].startsWith("=")) 1 else 2,
                            title = title,
                            offset = lineOffsets[index],
                            line = index + 1,
                        )
                    }
                    index += 2
                    continue
                }
            }
        } else if (isClosingFence(raw, fenceChar, fenceLength)) {
            fenceChar = null
            fenceLength = 0
        }
        index += 1
    }
    return headings
}

/**
 * Splits preview content at headings while preserving source order. Frontmatter is masked with
 * whitespace so it does not render as document text and all heading offsets remain unchanged.
 */
fun buildNotePreviewSections(markdown: String): List<NotePreviewSection> {
    if (markdown.isBlank()) return emptyList()
    val masked = NoteMarkdownParser.maskFrontmatter(markdown)
    val headings = extractNoteOutline(markdown)
    if (headings.isEmpty()) {
        return listOf(NotePreviewSection(heading = null, headingIndex = null, markdown = masked))
    }
    val sections = ArrayList<NotePreviewSection>(headings.size + 1)
    val firstOffset = headings.first().offset
    if (firstOffset > 0 && masked.substring(0, firstOffset).isNotBlank()) {
        sections += NotePreviewSection(
            heading = null,
            headingIndex = null,
            markdown = masked.substring(0, firstOffset).trimEnd(),
        )
    }
    headings.forEachIndexed { headingIndex, heading ->
        val end = headings.getOrNull(headingIndex + 1)?.offset ?: masked.length
        if (heading.offset < end) {
            sections += NotePreviewSection(
                heading = heading,
                headingIndex = headingIndex,
                markdown = masked.substring(heading.offset, end).trimEnd(),
            )
        }
    }
    return sections
}

private val atxHeadingRegex = Regex("""^ {0,3}(#{1,6})(?:[ \t]+(.*?)|[ \t]*)$""")
private val setextUnderlineRegex = Regex("""^ {0,3}(=+|-+)[ \t]*$""")

private fun leadingFenceRun(line: String): Pair<Char, Int>? {
    var spaces = 0
    while (spaces < line.length && spaces < 3 && line[spaces] == ' ') spaces += 1
    if (spaces >= line.length) return null
    val char = line[spaces]
    if (char != '`' && char != '~') return null
    var end = spaces
    while (end < line.length && line[end] == char) end += 1
    val length = end - spaces
    if (length < 3) return null
    if (char == '`' && line.substring(end).contains('`')) return null
    return char to length
}

private fun isClosingFence(line: String, char: Char, minimumLength: Int): Boolean {
    var spaces = 0
    while (spaces < line.length && spaces < 3 && line[spaces] == ' ') spaces += 1
    var end = spaces
    while (end < line.length && line[end] == char) end += 1
    if (end - spaces < minimumLength) return false
    return line.substring(end).isBlank()
}

private fun isBlockStarter(line: String): Boolean {
    val trimmed = line.trimStart()
    if (trimmed.startsWith(">") || trimmed.startsWith("|") || trimmed.startsWith("<")) return true
    if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")) return true
    if (trimmed.startsWith(":::")) return true
    return Regex("""^\d+[.)]\s""").containsMatchIn(trimmed)
}
