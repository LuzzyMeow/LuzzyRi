package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.data.db.entity.NoteEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteChatPickerTest {
    private val labels = NoteChatQuoteLabels(
        openNoteLabel = "Open local note",
        noteMissingLabel = "This note no longer exists.",
        untitledLabel = "Untitled note",
        blankNoteLabel = "Empty note",
        truncatedLabel = "Truncated",
    )

    private fun note(
        markdown: String,
        excerpt: String = "short summary",
    ) = NoteEntity(
        id = "note-1",
        title = "My note",
        markdown = markdown,
        excerpt = excerpt,
        createdAt = 0L,
        updatedAt = 0L,
    )

    @Test
    fun `insert mode keeps full body as markdown blockquote`() {
        val result = NoteChatQuoteBuilder.build(
            note = note("line 1\n\nline 2"),
            mode = NoteChatApplyMode.INSERT_TO_INPUT,
            labels = labels,
        )

        assertEquals(
            "> **My note**\n" +
                "> [Open local note](luzzi-note://note/note-1)\n" +
                ">\n" +
                "> line 1\n" +
                ">\n" +
                "> line 2",
            result,
        )
    }

    @Test
    fun `quote mode uses excerpt instead of full body`() {
        val result = NoteChatQuoteBuilder.build(
            note = note(
                markdown = "full body that should stay out of the compact quote",
                excerpt = "short summary",
            ),
            mode = NoteChatApplyMode.QUOTE_TO_CONVERSATION,
            labels = labels,
        )

        assertTrue(result.contains("> short summary"))
        assertFalse(result.contains("> full body"))
        assertTrue(result.contains("luzzi-note://note/note-1"))
    }

    @Test
    fun `long note body is truncated with visible label`() {
        val markdown = buildString {
            repeat(NoteChatQuoteBuilder.MAX_INLINE_BODY_CHARS + 200) {
                append('a')
            }
        }
        val result = NoteChatQuoteBuilder.build(
            note = note(markdown),
            mode = NoteChatApplyMode.INSERT_TO_INPUT,
            labels = labels,
        )

        assertTrue(result.contains("> Truncated"))
        assertTrue(result.length < markdown.length + 200)
    }
}
