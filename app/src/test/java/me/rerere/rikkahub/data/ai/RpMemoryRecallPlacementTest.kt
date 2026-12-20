package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class RpMemoryRecallPlacementTest {
    @Test
    fun `recall target skips synthetic reminders and context checkpoints`() {
        val messages = listOf(
            UIMessage.user("real input"),
            UIMessage.assistant("reply"),
            UIMessage(role = MessageRole.USER, parts = UIMessage.user("summary").parts, isContextCheckpoint = true),
            UIMessage.user("<workspace_cwd>cwd</workspace_cwd>").copy(isSynthetic = true),
        )

        assertEquals(0, findEnhancedRecallTargetIndex(messages))
    }
}
