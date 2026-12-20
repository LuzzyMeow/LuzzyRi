package me.rerere.rikkahub.data.ai.tools

import java.io.File
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.ai.compaction.CompactionArchive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HistoryToolsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `history tool schema is stable and independent of conversation contents`() {
        val archive = CompactionArchive(File(tempFolder.root, "compaction"))
        val conversationId = Uuid.random()
        val tools = createHistoryTools(
            conversationId = conversationId,
            archive = archive,
            searchMessages = { _, _ -> emptyList() },
            findConversation = { null },
        )
        val again = createHistoryTools(
            conversationId = conversationId,
            archive = archive,
            searchMessages = { _, _ -> emptyList() },
            findConversation = { null },
        )

        assertEquals(listOf("history_list", "history_search", "history_read"), tools.map { it.name })
        assertEquals(tools.map { it.name }, again.map { it.name })
        assertEquals(tools.map { it.description }, again.map { it.description })
    }
}
