package me.rerere.rikkahub.ui.components.message.tools

import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveredFilesCardTest {

    private fun executedTool(
        name: String,
        output: List<UIMessagePart>,
        callId: String = name,
    ) = UIMessagePart.Tool(
        toolCallId = callId,
        toolName = name,
        input = "{}",
        output = output,
    )

    @Test
    fun aggregatesPresentFileDocumentsInOrderWithMetadata() {
        val parts = listOf(
            UIMessagePart.Text("intro"),
            executedTool(
                "present_file",
                listOf(
                    UIMessagePart.Document(
                        url = "file:///upload/apple.png",
                        fileName = "Red Apple Icon.png",
                        mime = "image/png",
                    ),
                    UIMessagePart.Text(
                        """{"status":"ok","fileName":"Red Apple Icon.png","mime":"image/png","sizeBytes":913000,"description":"Generated apple icon"}"""
                    ),
                ),
                callId = "call-1",
            ),
            executedTool(
                "bilibili_subtitle_get",
                listOf(
                    UIMessagePart.Document(
                        url = "file:///upload/demo.srt",
                        fileName = "demo.srt",
                        mime = "application/x-subrip",
                    ),
                ),
                callId = "call-2",
            ),
        )

        val entries = buildDeliveredFileEntries(parts)

        assertEquals(listOf("Red Apple Icon.png", "demo.srt"), entries.map { it.fileName })
        assertEquals("image/png", entries[0].mime)
        assertEquals(913000L, entries[0].sizeBytes)
        assertEquals("Generated apple icon", entries[0].description)
        assertEquals("application/x-subrip", entries[1].mime)
        assertNull(entries[1].description)
    }

    @Test
    fun deduplicatesSameUrlAndKeepsRicherDescription() {
        val parts = listOf(
            executedTool(
                "present_file",
                listOf(
                    UIMessagePart.Document("file:///upload/report.pdf", "report.pdf", "application/pdf"),
                    UIMessagePart.Text("""{"fileName":"report.pdf","sizeBytes":2048}"""),
                ),
                callId = "call-1",
            ),
            executedTool(
                "present_file",
                listOf(
                    UIMessagePart.Document("file:///upload/report.pdf", "report.pdf", "application/pdf"),
                    UIMessagePart.Text("""{"fileName":"report.pdf","sizeBytes":2048,"description":"Final report"}"""),
                ),
                callId = "call-2",
            ),
        )

        val entries = buildDeliveredFileEntries(parts)

        assertEquals(1, entries.size)
        assertEquals("Final report", entries.single().description)
        assertEquals(2048L, entries.single().sizeBytes)
    }

    @Test
    fun fallsBackToDocumentFieldsAndIgnoresPlainTextTools() {
        val parts = listOf(
            executedTool(
                "kb_search",
                listOf(UIMessagePart.Text("""{"status":"ok","fileName":"not-a-delivery.pdf"}""")),
            ),
            executedTool(
                "present_file",
                listOf(UIMessagePart.Document("file:///upload/notes.md", "notes.md", "text/markdown")),
            ),
        )

        val entries = buildDeliveredFileEntries(parts)

        assertEquals(1, entries.size)
        assertEquals("notes.md", entries.single().fileName)
        assertEquals("text/markdown", entries.single().mime)
        assertTrue(entries.single().url.endsWith("notes.md"))
    }
}
