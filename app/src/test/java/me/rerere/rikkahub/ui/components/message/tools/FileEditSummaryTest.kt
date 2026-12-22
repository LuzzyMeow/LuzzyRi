package me.rerere.rikkahub.ui.components.message.tools

import me.rerere.ai.ui.DiffMetadata
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.toMetadata
import me.rerere.rikkahub.data.ai.tools.INVOKE_TOOL_TOOL_NAME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileEditSummaryTest {

    private val diff = """
        --- a/notes.md
        +++ b/notes.md
        @@ -1 +1,2 @@
        -old
        +new
        +extra
    """.trimIndent()

    private fun outputPart(metadata: DiffMetadata?): UIMessagePart.Text =
        UIMessagePart.Text(text = "{}", metadata = metadata?.toMetadata())

    private fun toolOf(
        toolName: String,
        path: String,
        metadata: DiffMetadata?,
        executed: Boolean = true,
    ) = UIMessagePart.Tool(
        toolCallId = "$toolName-$path",
        toolName = toolName,
        input = """{"path":"$path"}""",
        output = if (executed) listOf(outputPart(metadata)) else emptyList(),
    )

    @Test
    fun dynamic_workspace_write_is_included_in_file_edit_summary() {
        val wrappedWrite = UIMessagePart.Tool(
            toolCallId = "wrapped-write",
            toolName = INVOKE_TOOL_TOOL_NAME,
            input = """{"name":"workspace_write_file","arguments":"{\"path\":\"/workspace/dynamic.md\"}"}""",
            output = listOf(outputPart(DiffMetadata(diff = diff, beforeContent = null))),
        )

        val entries = buildFileEditEntries(listOf(wrappedWrite))

        assertEquals(listOf("/workspace/dynamic.md"), entries.map { it.path })
        assertTrue(entries.single().undoable)
    }

    @Test
    fun `write of a new file is undoable by deleting`() {
        val entries = buildFileEditEntries(
            listOf(
                toolOf(
                    "workspace_write_file",
                    "/workspace/a.md",
                    DiffMetadata(diff = diff, beforeContent = null),
                )
            )
        )

        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals("/workspace/a.md", entry.path)
        assertFalse(entry.existedBefore)
        assertTrue(entry.undoable)
        assertNull(entry.beforeContent)
        assertEquals(2, entry.additions)
        assertEquals(1, entry.deletions)
    }

    @Test
    fun `edit with before content is undoable by restoring`() {
        val entries = buildFileEditEntries(
            listOf(
                toolOf(
                    "workspace_edit_file",
                    "/workspace/a.md",
                    DiffMetadata(diff = diff, beforeContent = "old\n"),
                )
            )
        )

        val entry = entries.single()
        assertTrue(entry.existedBefore)
        assertTrue(entry.undoable)
        assertEquals("old\n", entry.beforeContent)
    }

    @Test
    fun `legacy edit without before content is not undoable`() {
        val entries = buildFileEditEntries(
            listOf(toolOf("workspace_edit_file", "/workspace/a.md", DiffMetadata(diff = diff)))
        )

        val entry = entries.single()
        assertFalse(entry.undoable)
        assertEquals(2, entry.additions)
    }

    @Test
    fun `write without metadata is not undoable`() {
        val entries = buildFileEditEntries(
            listOf(toolOf("workspace_write_file", "/workspace/a.md", null))
        )

        assertFalse(entries.single().undoable)
        assertEquals(0, entries.single().additions)
    }

    @Test
    fun `repeated edits of one path merge stats and keep the first before content`() {
        val entries = buildFileEditEntries(
            listOf(
                toolOf(
                    "workspace_edit_file",
                    "/workspace/a.md",
                    DiffMetadata(diff = diff, beforeContent = "first\n"),
                ),
                toolOf(
                    "workspace_edit_file",
                    "/workspace/a.md",
                    DiffMetadata(diff = diff, beforeContent = "second\n"),
                ),
            )
        )

        val entry = entries.single()
        assertEquals("first\n", entry.beforeContent)
        assertEquals(4, entry.additions)
        assertEquals(2, entry.deletions)
        assertTrue(entry.undoable)
    }

    @Test
    fun `pending tools are ignored`() {
        val entries = buildFileEditEntries(
            listOf(
                toolOf(
                    "workspace_write_file",
                    "/workspace/a.md",
                    DiffMetadata(diff = diff),
                    executed = false,
                )
            )
        )

        assertTrue(entries.isEmpty())
    }

    @Test
    fun `middle ellipsis keeps head and tail`() {
        val text = "/workspace/some/deeply/nested/folder/notes.md"
        val result = middleEllipsis(text, 20)

        assertEquals(20, result.length)
        assertTrue(result.contains("…"))
        assertTrue(result.startsWith("/workspace"))
        assertTrue(result.endsWith("notes.md"))
    }

    @Test
    fun `middle ellipsis leaves short text untouched`() {
        assertEquals("a.md", middleEllipsis("a.md", 20))
    }
}
