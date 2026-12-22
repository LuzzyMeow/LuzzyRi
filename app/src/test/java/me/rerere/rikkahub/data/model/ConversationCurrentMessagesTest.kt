package me.rerere.rikkahub.data.model

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.uuid.Uuid

class ConversationCurrentMessagesTest {
    private val first = UIMessage.user("first")
    private val answer = UIMessage.assistant("answer")
    private val followUp = UIMessage.user("follow up")

    @Test
    fun `repeated reads reuse the same currentMessages list`() {
        val conversation = Conversation.ofId(
            id = Uuid.random(),
            messages = listOf(first.toMessageNode(), answer.toMessageNode()),
        )

        val initial = conversation.currentMessages
        assertSame(initial, conversation.currentMessages)
        assertEquals(listOf("first", "answer"), initial.map { it.toText() })
    }

    @Test
    fun `content update produces a new cached list while the old conversation stays unchanged`() {
        val node = answer.toMessageNode()
        val conversation = Conversation.ofId(Uuid.random(), messages = listOf(first.toMessageNode(), node))
        val originalMessages = conversation.currentMessages

        val updated = conversation.upsertMessage(
            node.id,
            answer.copy(parts = listOf(UIMessagePart.Text("updated answer"))),
        )

        val updatedMessages = updated.currentMessages
        assertNotSame(originalMessages, updatedMessages)
        assertEquals("updated answer", updatedMessages.last().toText())
        assertSame(updatedMessages, updated.currentMessages)
        assertEquals("answer", conversation.currentMessages.last().toText())
        assertSame(originalMessages, conversation.currentMessages)
    }

    @Test
    fun `branch switch and copy recompute currentMessages`() {
        val branchA = UIMessage.assistant("branch A")
        val branchB = UIMessage.assistant("branch B")
        val branchNode = MessageNode(messages = listOf(branchA, branchB), selectIndex = 0)
        val conversation = Conversation.ofId(Uuid.random(), messages = listOf(first.toMessageNode(), branchNode))

        val before = conversation.currentMessages
        assertEquals("branch A", before.last().toText())

        val switched = conversation.selectBranch(branchNode.id, 1)
        val afterSwitch = switched.currentMessages
        assertNotSame(before, afterSwitch)
        assertEquals("branch B", afterSwitch.last().toText())
        assertSame(afterSwitch, switched.currentMessages)

        val copied = conversation.copy(title = "new title")
        val copiedMessages = copied.currentMessages
        assertNotSame(conversation.currentMessages, copiedMessages)
        assertEquals(listOf("first", "branch A"), copiedMessages.map { it.toText() })
    }

    @Test
    fun `cache does not participate in equality or serialization`() {
        val conversation = Conversation.ofId(
            id = Uuid.random(),
            messages = listOf(first.toMessageNode(), answer.toMessageNode()),
        )
        val withoutCache = conversation.copy()

        // Warm the cache and ensure the transient field is not serialized.
        assertEquals(listOf("first", "answer"), conversation.currentMessages.map { it.toText() })
        assertEquals(withoutCache, conversation)

        val encoded = JsonInstant.encodeToString(Conversation.serializer(), conversation)
        assertFalse(encoded.contains("currentMessagesCache"))

        val decoded = JsonInstant.decodeFromString(Conversation.serializer(), encoded)
        assertEquals(conversation, decoded)
        assertEquals(listOf("first", "answer"), decoded.currentMessages.map { it.toText() })
        assertSame(decoded.currentMessages, decoded.currentMessages)

        val updated = decoded.copy(messageNodes = decoded.messageNodes + followUp.toMessageNode())
        assertEquals("follow up", updated.currentMessages.last().toText())
        assertEquals(2, decoded.currentMessages.size)
    }
}
