package me.rerere.rikkahub.data.notes

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NoteRevisionStoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `revisions persist across stores and load in newest first order`() = runBlocking {
        val root = temporary.newFolder()
        val store = NoteRevisionStore(root)
        val older = NoteRevision(
            id = NoteRevisionStore.newRevisionId(100L),
            noteId = "note-id",
            title = "Old title",
            markdown = "# Old",
            tags = listOf("draft"),
            savedAt = 90L,
            recordedAt = 100L,
        )
        val newer = older.copy(
            id = NoteRevisionStore.newRevisionId(200L),
            title = "New title",
            markdown = "# New\nbody",
            savedAt = 190L,
            recordedAt = 200L,
        )
        store.append(older)
        store.append(newer)

        val reopened = NoteRevisionStore(root)
        val summaries = reopened.listSummaries("note-id")
        assertEquals(listOf("New title", "Old title"), summaries.map { it.title })
        assertEquals("Old title", reopened.load("note-id", older.id)?.title)
        assertNull(reopened.load("other-note", older.id))

        reopened.deleteAll("note-id")
        assertTrue(reopened.listSummaries("note-id").isEmpty())
    }
}
