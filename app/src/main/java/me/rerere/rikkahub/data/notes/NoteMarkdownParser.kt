package me.rerere.rikkahub.data.notes

import java.util.Locale

data class NoteLinkReference(
    val targetTitle: String,
    val targetHeading: String? = null,
    val targetId: String? = null,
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

    private fun stripCode(markdown: String): String {
        return markdown
            .replace(fenceRegex, "")
            .replace(inlineCodeRegex, "")
    }
}
