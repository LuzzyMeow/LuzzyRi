package me.rerere.rikkahub.data.notes

import java.nio.charset.StandardCharsets
import java.util.Base64

const val NOTE_WIKI_PREVIEW_SCHEME = "luzzi-note-wiki://"
private const val NOTE_WIKI_PREVIEW_LINK_PREFIX = "luzzi-note-wiki://note/"

data class NoteWikiClickTarget(
    val title: String,
    val heading: String? = null,
)

/**
 * Converts `[[Title#Heading|Alias]]` into ordinary Markdown links with an internal app scheme so
 * MaterialMarkdown can report link clicks without changing the shared chat Markdown renderer.
 * Fenced and inline code are preserved verbatim.
 */
fun rewriteWikiLinksForPreview(markdown: String): String {
    if ("[[" !in markdown) return markdown
    return NoteMarkdownParser.transformMarkdownOutsideCode(markdown) { chunk ->
        wikiPreviewRegex.replace(chunk) { match ->
            val title = match.groupValues[1].trim()
            if (title.isEmpty()) return@replace match.value
            val heading = match.groupValues[2].trim().takeIf { it.isNotEmpty() }
            val alias = match.groupValues[3].trim()
            val label = alias.ifBlank {
                if (heading == null) title else "$title · $heading"
            }.replace("[", "\\[").replace("]", "\\]")
            "[$label]($NOTE_WIKI_PREVIEW_LINK_PREFIX${encodeWikiTarget(title, heading)})"
        }
    }
}

fun decodeWikiPreviewDestination(url: String): NoteWikiClickTarget? {
    if (!url.startsWith(NOTE_WIKI_PREVIEW_LINK_PREFIX)) return null
    val payload = url.removePrefix(NOTE_WIKI_PREVIEW_LINK_PREFIX).substringBefore('#').trim()
    if (payload.isEmpty()) return null
    return runCatching {
        val decoded = String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8)
        val title = decoded.substringBefore('\n').trim()
        if (title.isEmpty()) return@runCatching null
        val heading = decoded.substringAfter('\n', "").trim().takeIf { it.isNotEmpty() }
        NoteWikiClickTarget(title = title, heading = heading)
    }.getOrNull()
}

private fun encodeWikiTarget(title: String, heading: String?): String {
    val raw = if (heading == null) title else "$title\n$heading"
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(raw.toByteArray(StandardCharsets.UTF_8))
}

private val wikiPreviewRegex =
    Regex("""\[\[([^\[\]|#]+)(?:#([^\[\]|]+))?(?:\|([^\[\]]+))?]]""")
