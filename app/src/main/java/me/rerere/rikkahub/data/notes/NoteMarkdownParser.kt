package me.rerere.rikkahub.data.notes

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

data class NoteLinkReference(
    val targetTitle: String,
    val targetHeading: String? = null,
    val targetId: String? = null,
)

data class NoteLocalAssetReplacement(
    val uri: String,
    val mime: String? = null,
)

data class NoteWikiCompletionContext(
    val start: Int,
    val end: Int,
    val query: String,
)

data class NoteTextEdit(
    val text: String,
    val cursor: Int,
)

/**
 * Pure Markdown helpers for the local note workspace. They intentionally understand only the
 * Obsidian-style subset needed by the offline workflow: #tags, frontmatter tags and [[wiki links]].
 */
object NoteMarkdownParser {
    private val wikiLinkRegex = Regex("""\[\[([^\[\]|#]+)(?:#([^\[\]|]+))?(?:\|[^\[\]]+)?]]""")
    private val internalLinkRegex = Regex("""\[[^\[\]]*]\(luzzi-note://([^)\s]+)\)""")
    private val inlineTagRegex = Regex("""(?:^|[\s(])#([\p{L}\p{N}_][\p{L}\p{N}_/-]*)""")
    private val headingLineRegex = Regex("""^\s{0,3}#{1,6}\s+""")
    private val frontmatterRegex = Regex("""\A---\s*\n(.*?)\n---(?:\s*\n|\z)""", RegexOption.DOT_MATCHES_ALL)
    private val fenceRegex = Regex("""(?m)^\s*(```|~~~)[^\n]*\n.*?^\s*\1\s*$""", RegexOption.DOT_MATCHES_ALL)
    private val inlineCodeRegex = Regex("""`[^`\n]*`""")
    private val markdownLinkRegex = Regex("""!?\[([^\]]*)]\([^)]*\)""")
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val emphasisRegex = Regex("""[*_~`>#]""")

    fun normalizeTag(raw: String): String? {
        val value = raw.trim().removePrefix("#").trim().trim('/').lowercase(Locale.ROOT)
        if (value.isEmpty() || value.length > 64) return null
        if (value.any { it.isWhitespace() || it == '[' || it == ']' || it == '|' || it == ',' }) {
            return null
        }
        return value
    }

    fun parseTagInput(input: String): List<String> {
        return input.split(',', '，', '\n')
            .mapNotNull(::normalizeTag)
            .distinct()
            .sorted()
    }

    /**
     * 翻转正文中第 [taskOrdinal] 个任务列表项的勾选状态（从 0 开始）。
     * 只处理代码围栏外的任务框，保持其它字符和换行不变；找不到时返回 null。
     */
    fun toggleTaskCheckbox(markdown: String, taskOrdinal: Int): String? {
        if (taskOrdinal < 0) return null
        val taskRegex = Regex("""^(\s*(?:[-*+]|\d+\.)\s+\[)([ xX])(\].*)$""")
        val lines = markdown.split('\n')
        var fenceChar: Char? = null
        var fenceLength = 0
        var seen = 0
        var changed = false
        val output = lines.map { rawLine ->
            val line = rawLine.trimEnd('\r')
            val carriage = if (rawLine.endsWith('\r')) "\r" else ""
            val fence = leadingFenceRun(line)
            if (fenceChar == null) {
                if (fence != null) {
                    fenceChar = fence.first
                    fenceLength = fence.second
                    return@map rawLine
                }
            } else {
                if (isClosingFence(line, fenceChar, fenceLength)) {
                    fenceChar = null
                    fenceLength = 0
                }
                return@map rawLine
            }
            val match = taskRegex.matchEntire(line)
            if (match == null) {
                rawLine
            } else if (seen++ == taskOrdinal) {
                changed = true
                val next = if (match.groupValues[2] == " ") "x" else " "
                "${match.groupValues[1]}$next${match.groupValues[3]}$carriage"
            } else {
                rawLine
            }
        }
        return if (changed) output.joinToString("\n") else null
    }

    /** 统计代码围栏外任务列表项的数量。 */
    fun countTaskCheckboxes(markdown: String): Int {
        val taskRegex = Regex("""^\s*(?:[-*+]|\d+\.)\s+\[[ xX]\]""")
        var fenceChar: Char? = null
        var fenceLength = 0
        var count = 0
        markdown.lineSequence().forEach { rawLine ->
            val line = rawLine.trimEnd('\r')
            val fence = leadingFenceRun(line)
            if (fenceChar == null) {
                if (fence != null) {
                    fenceChar = fence.first
                    fenceLength = fence.second
                    return@forEach
                }
            } else {
                if (isClosingFence(line, fenceChar, fenceLength)) {
                    fenceChar = null
                    fenceLength = 0
                }
                return@forEach
            }
            if (taskRegex.containsMatchIn(line)) count += 1
        }
        return count
    }

    fun extractTags(markdown: String, explicitTags: Collection<String>): List<String> {
        val result = LinkedHashSet<String>()
        explicitTags.forEach { raw -> normalizeTag(raw)?.let(result::add) }

        val frontmatter = frontmatterRegex.find(markdown)?.groupValues?.getOrNull(1)
        if (frontmatter != null) {
            val lines = frontmatter.lines()
            var index = 0
            while (index < lines.size) {
                val line = lines[index]
                if (line.trimStart().startsWith("tags:", ignoreCase = true) ||
                    line.trimStart().startsWith("tag:", ignoreCase = true)
                ) {
                    val inline = line.substringAfter(':').trim().trim('[', ']')
                    inline.split(',', '，', ' ')
                        .mapNotNull(::normalizeTag)
                        .forEach(result::add)
                    index += 1
                    while (index < lines.size) {
                        val child = lines[index]
                        if (!child.trimStart().startsWith("-")) break
                        normalizeTag(child.trimStart().removePrefix("-").trim())?.let(result::add)
                        index += 1
                    }
                    continue
                }
                index += 1
            }
        }

        val withoutCode = stripCode(markdown)
            .replace(frontmatterRegex, "")
        withoutCode.lineSequence().forEach { line ->
            if (headingLineRegex.containsMatchIn(line)) return@forEach
            inlineTagRegex.findAll(line).forEach { match ->
                normalizeTag(match.groupValues[1])?.let(result::add)
            }
        }
        return result.sorted()
    }

    fun extractLinks(markdown: String): List<NoteLinkReference> {
        val withoutCode = stripCode(markdown).replace(frontmatterRegex, "")
        val wikiLinks = wikiLinkRegex.findAll(withoutCode).mapNotNull { match ->
            val title = match.groupValues[1].trim()
            if (title.isEmpty()) return@mapNotNull null
            NoteLinkReference(
                targetTitle = title,
                targetHeading = match.groupValues[2].trim().takeIf { it.isNotEmpty() },
            )
        }
        val internalLinks = internalLinkRegex.findAll(withoutCode).map { match ->
            NoteLinkReference(
                targetTitle = "",
                targetId = match.groupValues[1].trim().takeIf { it.isNotEmpty() },
            )
        }
        return (wikiLinks + internalLinks)
            .distinctBy { Triple(it.targetId, it.targetTitle.lowercase(Locale.ROOT), it.targetHeading) }
            .toList()
    }

    fun excerpt(markdown: String, maxLength: Int = 160): String {
        val plain = stripCode(markdown)
            .replace(frontmatterRegex, "")
            .replace(wikiLinkRegex) { match ->
                match.groupValues[1].substringAfterLast('|').trim()
            }
            .replace(markdownLinkRegex) { match -> match.groupValues[1].trim() }
            .replace(headingLineRegex, "")
            .replace(Regex("""(?m)^\s*(?:[-*+]|\d+\.)\s+"""), "")
            .replace(htmlTagRegex, " ")
            .replace(emphasisRegex, "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (plain.length <= maxLength) return plain
        return plain.take(maxLength).trimEnd() + "…"
    }

    /**
     * Returns the wiki-link completion context at [cursor], or null when the cursor is not inside
     * an unfinished `[[…]]` token. Backtick/tilde code blocks and inline code are ignored.
     */
    fun wikiCompletionContext(text: String, cursor: Int): NoteWikiCompletionContext? {
        val safeCursor = cursor.coerceIn(0, text.length)
        val before = text.substring(0, safeCursor)
        val open = before.lastIndexOf("[[")
        if (open < 0) return null
        if (before.lastIndexOf("]]") > open) return null
        if (isInsideCodeAt(text, open)) return null

        val rawQuery = before.substring(open + 2)
        if (rawQuery.any { it == '\n' || it == '\r' || it == '[' || it == ']' || it == '|' || it == '#' }) {
            return null
        }
        val query = rawQuery.trimStart()
        if (query.length > 80) return null
        val replaceEnd = if (text.startsWith("]]", safeCursor)) safeCursor + 2 else safeCursor
        return NoteWikiCompletionContext(start = open, end = replaceEnd, query = query)
    }

    fun completeWikiLink(
        text: String,
        context: NoteWikiCompletionContext,
        targetTitle: String,
    ): NoteTextEdit {
        val safeTitle = targetTitle
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace("[[", "")
            .replace("]]", "")
            .trim()
        val replacement = "[[$safeTitle]]"
        val start = context.start.coerceIn(0, text.length)
        val end = context.end.coerceIn(start, text.length)
        val next = text.replaceRange(start, end, replacement)
        return NoteTextEdit(text = next, cursor = start + replacement.length)
    }

    /**
     * Finds local Markdown image/file targets (including Obsidian `![[file]]` embeds) relative to
     * [noteDirectory] and rewrites only links whose normalized path is present in [replacements].
     */
    fun rewriteLocalAssetLinks(
        markdown: String,
        noteDirectory: String,
        replacements: Map<String, NoteLocalAssetReplacement>,
    ): String {
        if (replacements.isEmpty()) return markdown
        return transformMarkdownOutsideCode(markdown) { chunk ->
            var rewritten = rewriteObsidianEmbeds(chunk, noteDirectory, replacements)
            rewritten = rewriteStandardLinks(rewritten, noteDirectory, replacements)
            rewritten
        }
    }

    fun findLocalAssetPaths(
        markdown: String,
        noteDirectory: String,
        availablePaths: Set<String>,
    ): List<String> {
        if (availablePaths.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        transformMarkdownOutsideCode(markdown) { chunk ->
            val obsidianEmbed = obsidianEmbedRegex.findAll(chunk)
            obsidianEmbed.forEach { match ->
                val destination = parseLinkDestination(match.groupValues[1]) ?: return@forEach
                val normalized = resolveRelativeAssetPath(noteDirectory, destination.path)
                if (normalized != null && normalized in availablePaths) found += normalized
            }
            val standard = standardLinkRegex.findAll(chunk)
            standard.forEach { match ->
                val destination = parseLinkDestination(match.groupValues[3]) ?: return@forEach
                val normalized = resolveRelativeAssetPath(noteDirectory, destination.path)
                if (normalized != null && normalized in availablePaths) found += normalized
            }
            chunk
        }
        return found.toList()
    }

    internal fun transformMarkdownOutsideCode(
        markdown: String,
        transform: (String) -> String,
    ): String {
        val output = StringBuilder(markdown.length)
        var fenceChar: Char? = null
        var fenceLength = 0
        var lineStart = 0
        while (lineStart < markdown.length) {
            val newline = markdown.indexOf('\n', lineStart)
            val lineEnd = if (newline < 0) markdown.length else newline + 1
            val line = markdown.substring(lineStart, lineEnd)
            val content = line.trimEnd('\n', '\r')
            val fenceRun = leadingFenceRun(content)
            if (fenceChar == null) {
                if (fenceRun != null) {
                    fenceChar = fenceRun.first
                    fenceLength = fenceRun.second
                    output.append(line)
                } else {
                    output.append(transformOutsideInlineCode(content, transform))
                    if (line.length > content.length) {
                        output.append(line.substring(content.length))
                    }
                }
            } else {
                output.append(line)
                if (isClosingFence(content, fenceChar, fenceLength)) {
                    fenceChar = null
                    fenceLength = 0
                }
            }
            lineStart = lineEnd
        }
        return output.toString()
    }

    internal fun maskFrontmatter(markdown: String): String {
        val match = frontmatterRegex.find(markdown) ?: return markdown
        val prefix = match.value.map { char ->
            if (char == '\n' || char == '\r') char else ' '
        }.joinToString("")
        return prefix + markdown.substring(match.range.last + 1)
    }

    private val obsidianEmbedRegex =
        Regex("""!\[\[([^\[\]|#\n]+)(?:#[^\[\]|\n]+)?(?:\|([^\[\]\n]+))?]]""")
    private val standardLinkRegex = Regex("""(!?)\[([^\[\]\n]*)]\(([^)\n]+)\)""")

    private fun rewriteObsidianEmbeds(
        chunk: String,
        noteDirectory: String,
        replacements: Map<String, NoteLocalAssetReplacement>,
    ): String {
        return obsidianEmbedRegex.replace(chunk) { match ->
            val target = match.groupValues[1]
            val destination = parseLinkDestination(target) ?: return@replace match.value
            val normalized = resolveRelativeAssetPath(noteDirectory, destination.path)
                ?: return@replace match.value
            val replacement = replacements[normalized] ?: return@replace match.value
            val alias = match.groupValues[2].trim()
            val label = alias.ifBlank { target.substringAfterLast('/').substringBeforeLast('.') }
            val escapedLabel = label.replace("]", "\\]")
            val prefix = if (replacement.mime?.startsWith("image/", ignoreCase = true) == true) "!" else ""
            "$prefix[$escapedLabel](${replacement.uri})"
        }
    }

    private fun rewriteStandardLinks(
        chunk: String,
        noteDirectory: String,
        replacements: Map<String, NoteLocalAssetReplacement>,
    ): String {
        return standardLinkRegex.replace(chunk) { match ->
            val destination = parseLinkDestination(match.groupValues[3]) ?: return@replace match.value
            val normalized = resolveRelativeAssetPath(noteDirectory, destination.path)
                ?: return@replace match.value
            val replacement = replacements[normalized] ?: return@replace match.value
            val bang = match.groupValues[1]
            val label = match.groupValues[2]
            val fragment = destination.fragment?.let { "#$it" }.orEmpty()
            "$bang[$label](${replacement.uri}$fragment)"
        }
    }

    private data class ParsedDestination(
        val path: String,
        val fragment: String?,
    )

    private fun parseLinkDestination(raw: String): ParsedDestination? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val rawDestination = if (trimmed.startsWith("<")) {
            trimmed.substringAfter('<').substringBefore('>')
        } else {
            trimmed.substringBefore(' ').substringBefore('\t')
        }
        val destination = rawDestination.trim()
        if (destination.isEmpty()) return null
        val beforeFragment = destination.substringBefore('#')
        val fragment = destination.substringAfter('#', "").takeIf { '#' in destination && it.isNotEmpty() }
        val path = beforeFragment.substringBefore('?')
        if (path.isEmpty()) return null
        return ParsedDestination(path = decodePercentPath(path), fragment = fragment)
    }

    private fun resolveRelativeAssetPath(noteDirectory: String, destination: String): String? {
        if (destination.isBlank()) return null
        if (destination.startsWith("/") || destination.startsWith("\\") || destination.startsWith("//")) {
            return null
        }
        if (Regex("""^[A-Za-z][A-Za-z0-9+.-]*:""").containsMatchIn(destination)) return null
        val stack = noteDirectory.replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." }
            .toMutableList()
        destination.replace('\\', '/').split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> {
                    if (stack.isEmpty()) return null
                    stack.removeAt(stack.lastIndex)
                }
                else -> stack += part
            }
        }
        return stack.joinToString("/").takeIf { it.isNotEmpty() }
    }

    private fun decodePercentPath(raw: String): String {
        if ('%' !in raw) return raw
        val output = StringBuilder(raw.length)
        var index = 0
        while (index < raw.length) {
            if (raw[index] == '%' && index + 2 < raw.length) {
                val bytes = ByteArrayOutputStream()
                var cursor = index
                while (cursor + 2 < raw.length && raw[cursor] == '%') {
                    val high = raw[cursor + 1].digitToIntOrNull(16) ?: break
                    val low = raw[cursor + 2].digitToIntOrNull(16) ?: break
                    bytes.write((high shl 4) or low)
                    cursor += 3
                }
                if (bytes.size() > 0) {
                    output.append(String(bytes.toByteArray(), StandardCharsets.UTF_8))
                    index = cursor
                    continue
                }
            }
            output.append(raw[index])
            index += 1
        }
        return output.toString()
    }

    private fun transformOutsideInlineCode(
        line: String,
        transform: (String) -> String,
    ): String {
        val output = StringBuilder(line.length)
        var textStart = 0
        var index = 0
        while (index < line.length) {
            if (line[index] != '`') {
                index += 1
                continue
            }
            var runEnd = index
            while (runEnd < line.length && line[runEnd] == '`') runEnd += 1
            val ticks = runEnd - index
            val close = findExactBacktickRun(line, runEnd, ticks)
            if (close >= 0) {
                if (textStart < index) output.append(transform(line.substring(textStart, index)))
                output.append(line.substring(index, close + ticks))
                index = close + ticks
                textStart = index
            } else {
                index = runEnd
            }
        }
        if (textStart < line.length) output.append(transform(line.substring(textStart)))
        return output.toString()
    }

    private fun findExactBacktickRun(line: String, start: Int, ticks: Int): Int {
        var index = start
        while (index < line.length) {
            if (line[index] != '`') {
                index += 1
                continue
            }
            var end = index
            while (end < line.length && line[end] == '`') end += 1
            if (end - index == ticks) return index
            index = end
        }
        return -1
    }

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
        val length = end - spaces
        if (length < minimumLength) return false
        return line.substring(end).isBlank()
    }

    private fun isInsideCodeAt(text: String, index: Int): Boolean {
        var fenceChar: Char? = null
        var fenceLength = 0
        var cursor = 0
        while (cursor < index) {
            val newline = text.indexOf('\n', cursor)
            val lineEnd = if (newline < 0 || newline > index) index else newline
            val line = text.substring(cursor, lineEnd).trimEnd('\r')
            if (fenceChar == null) {
                val fence = leadingFenceRun(line)
                if (fence != null) {
                    fenceChar = fence.first
                    fenceLength = fence.second
                    if (newline < 0 || newline >= index) return true
                    cursor = newline + 1
                    continue
                }
            } else {
                if (isClosingFence(line, fenceChar, fenceLength)) {
                    fenceChar = null
                    fenceLength = 0
                }
                cursor = if (newline < 0) text.length else newline + 1
                continue
            }
            if (newline < 0 || newline >= index) break
            cursor = newline + 1
        }
        if (fenceChar != null) return true
        val lineStart = text.lastIndexOf('\n', (index - 1).coerceAtLeast(0)).let {
            if (it < 0) 0 else it + 1
        }
        val prefix = text.substring(lineStart, index)
        var inlineOpenTicks = 0
        var pos = 0
        while (pos < prefix.length) {
            if (prefix[pos] != '`') {
                pos += 1
                continue
            }
            var end = pos
            while (end < prefix.length && prefix[end] == '`') end += 1
            val run = end - pos
            if (inlineOpenTicks == 0) {
                inlineOpenTicks = run
            } else if (inlineOpenTicks == run) {
                inlineOpenTicks = 0
            }
            pos = end
        }
        return inlineOpenTicks != 0
    }

    private fun stripCode(markdown: String): String {
        return markdown
            .replace(fenceRegex, "")
            .replace(inlineCodeRegex, "")
    }
}
