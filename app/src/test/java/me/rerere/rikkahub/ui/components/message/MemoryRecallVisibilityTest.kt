package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.MEMORY_RECALL_TITLE
import me.rerere.rikkahub.data.model.RP_MEMORY_EMBEDDING_TOOL_NAME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRecallVisibilityTest {
    @Test
    fun `legacy memory recall notice and UI-only embedding tool never render`() {
        val parts = listOf(
            UIMessagePart.Notice(
                title = MEMORY_RECALL_TITLE,
                text = "已召回 2 条记忆",
            ),
            UIMessagePart.Notice(title = "RP增强", text = "旧 RP 增强节点"),
            UIMessagePart.Notice(title = "RP字段", text = "旧 RP 字段节点"),
            UIMessagePart.Notice(title = "RP分析", text = "旧 RP 分析节点"),
            UIMessagePart.Notice(title = "RP去重", text = "旧 RP 去重节点"),
            UIMessagePart.Tool(
                toolCallId = "memory-embedding",
                toolName = RP_MEMORY_EMBEDDING_TOOL_NAME,
                input = "{}",
            ),
            UIMessagePart.Text("正式回复"),
        )

        val blocks = parts.groupMessageParts()

        assertEquals(1, blocks.size)
        val content = blocks.single() as MessagePartBlock.ContentBlock
        assertEquals(6, content.index)
        assertEquals("正式回复", (content.part as UIMessagePart.Text).text)
        assertTrue(parts.groupMessageParts().none { block ->
            block is MessagePartBlock.ThinkingBlock
        })
    }
}
