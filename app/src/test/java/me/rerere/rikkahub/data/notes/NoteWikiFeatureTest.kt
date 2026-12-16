package me.rerere.rikkahub.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteWikiFeatureTest {
    @Test
    fun `wiki links become clickable preview links outside code`() {
        val markdown = """
            [[Daily note]] and [[Project/Alpha#Plan|Alpha plan]]
            `[[inline hidden]]`
            ```
            [[fenced hidden]]
            ```
        """.trimIndent()

        val rendered = rewriteWikiLinksForPreview(markdown)
        val urls = Regex("""luzzi-note-wiki://note/[A-Za-z0-9_-]+""")
            .findAll(rendered)
            .map { it.value }
            .toList()

        assertEquals(2, urls.size)
        val first = decodeWikiPreviewDestination(urls[0])
        val second = decodeWikiPreviewDestination(urls[1])
        assertEquals(NoteWikiClickTarget("Daily note"), first)
        assertEquals(NoteWikiClickTarget("Project/Alpha", "Plan"), second)
        assertTrue(rendered.contains("[Alpha plan]("))
        assertTrue(rendered.contains("[[inline hidden]]"))
        assertTrue(rendered.contains("[[fenced hidden]]"))
    }

    @Test
    fun `wiki completion ignores code and replaces unfinished or closing token`() {
        assertNull(NoteMarkdownParser.wikiCompletionContext("`[[query`", 9))

        val openText = "See [[Dai"
        val openContext = NoteMarkdownParser.wikiCompletionContext(openText, openText.length)
        assertNotNull(openContext)
        val openEdit = NoteMarkdownParser.completeWikiLink(openText, openContext!!, "Daily note")
        assertEquals("See [[Daily note]]", openEdit.text)
        assertEquals(openEdit.text.length, openEdit.cursor)

        val closedText = "[[Dai]] tail"
        val closeContext = NoteMarkdownParser.wikiCompletionContext(closedText, 5)
        assertNotNull(closeContext)
        val closedEdit = NoteMarkdownParser.completeWikiLink(closedText, closeContext!!, "Daily note")
        assertEquals("[[Daily note]] tail", closedEdit.text)
        assertEquals("[[Daily note]]".length, closedEdit.cursor)
    }
}
