package me.rerere.rikkahub.data.groups

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class GroupChatProjectionTest {
    @Test
    fun `other member speech becomes synthetic user reference while own history stays assistant`() {
        val alice = Assistant(name = "Alice")
        val bob = Assistant(name = "Bob")
        val conversation = Conversation(
            assistantId = Uuid.random(),
            messageNodes = listOf(
                MessageNode.of(UIMessage.user("hello everyone")),
                MessageNode.of(
                    UIMessage(
                        role = MessageRole.ASSISTANT,
                        parts = listOf(UIMessagePart.Text("hello from Alice")),
                        authorAssistantId = alice.id,
                        authorName = "Alice",
                    )
                ),
                MessageNode.of(
                    UIMessage(
                        role = MessageRole.ASSISTANT,
                        parts = listOf(UIMessagePart.Text("hello from Bob")),
                        authorAssistantId = bob.id,
                        authorName = "Bob",
                    )
                ),
            ),
        )

        val projected = buildGroupMemberConversation(conversation, bob)
        val messages = projected.currentMessages

        assertEquals(MessageRole.USER, messages[0].role)
        assertFalse(messages[0].isSynthetic)
        assertEquals(MessageRole.USER, messages[1].role)
        assertTrue(messages[1].isSynthetic)
        assertEquals(alice.id, messages[1].authorAssistantId)
        assertEquals("[From role: Alice]\nhello from Alice", messages[1].toText())
        assertEquals(MessageRole.ASSISTANT, messages[2].role)
        assertEquals("hello from Bob", messages[2].toText())
        assertEquals(bob.id, projected.assistantId)
    }
}
