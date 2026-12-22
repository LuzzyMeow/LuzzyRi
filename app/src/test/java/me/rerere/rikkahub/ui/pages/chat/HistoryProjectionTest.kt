package me.rerere.rikkahub.ui.pages.chat

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.deleteMessage
import me.rerere.rikkahub.data.model.editMessage
import me.rerere.rikkahub.data.model.selectBranch
import me.rerere.rikkahub.data.model.toMessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class HistoryProjectionTest {
    private fun conversationOf(vararg nodes: MessageNode, id: Uuid = Uuid.random()): Conversation =
        Conversation.ofId(id, messages = nodes.toList())

    private fun sampleNodes(count: Int): List<MessageNode> = List(count) { index ->
        if (index % 2 == 0) UIMessage.user("question $index").toMessageNode()
        else UIMessage.assistant("answer $index").toMessageNode()
    }

    private fun referenceMemory(conversation: Conversation): Map<String, UIMessage> =
        conversation.messageNodes.flatMap { it.messages }.associateBy { it.id.toString() }

    private fun referenceVisible(conversation: Conversation, start: Int): List<MessageNode> =
        conversation.messageNodes.drop(start.coerceIn(0, conversation.messageNodes.size))

    private fun assertProjectionMatchesReference(
        projection: HistoryProjection,
        conversation: Conversation,
    ) {
        val expectedVisible = referenceVisible(conversation, projection.visibleStart)
        assertEquals(expectedVisible, projection.visibleNodes)
        assertEquals(expectedVisible, projection.visibleConversation.messageNodes)
        assertEquals(conversation.id, projection.visibleConversation.id)
        assertEquals(conversation.assistantId, projection.visibleConversation.assistantId)
        assertEquals(conversation.title, projection.visibleConversation.title)

        val expectedMemory = referenceMemory(conversation)
        assertEquals(expectedMemory, projection.memoryMessages)
        assertEquals(projection.memoryMessages.toMap(), expectedMemory)
        assertEquals(expectedMemory.size, projection.memoryMessages.size)
        expectedMemory.forEach { (key, value) ->
            assertEquals(value, projection.memoryMessages[key])
            assertTrue(projection.memoryMessages.containsKey(key))
        }
    }

    @Test
    fun `initial projection matches full-history reference for every window start`() {
        val conversation = conversationOf(*sampleNodes(8).toTypedArray())
        listOf(-5, 0, 3, 8, 20).forEach { start ->
            val projection = HistoryProjectionCache().update(conversation, start)
            assertEquals(start.coerceIn(0, 8), projection.visibleStart)
            assertFalse(projection.incremental)
            assertFalse(projection.indexReused)
            assertProjectionMatchesReference(projection, conversation)
        }
    }

    @Test
    fun `same conversation instance and window returns the same cached projection`() {
        val conversation = conversationOf(*sampleNodes(4).toTypedArray())
        val cache = HistoryProjectionCache()
        val first = cache.update(conversation, 0)
        val again = cache.update(conversation, 0)
        assertSame(first, again)
    }

    @Test
    fun `streaming update of last node content reuses index and visible prefix`() {
        val base = conversationOf(*sampleNodes(6).toTypedArray())
        val cache = HistoryProjectionCache()
        val first = cache.update(base, 0)
        val lastNode = base.messageNodes.last()
        val updatedMessage = lastNode.currentMessage.copy(
            parts = listOf(UIMessagePart.Text("streamed reply"))
        )
        val updated = base.upsertMessage(lastNode.id, updatedMessage)

        val second = cache.update(updated, 0)

        assertTrue(second.incremental)
        assertTrue(second.indexReused)
        assertTrue(second.windowReused)
        assertSame(first.index, second.index)
        assertEquals(first.visibleNodes.size, second.visibleNodes.size)
        for (index in 0 until first.visibleNodes.lastIndex) {
            assertSame(first.visibleNodes[index], second.visibleNodes[index])
        }
        assertSame(updated.messageNodes.last(), second.visibleNodes.last())
        assertEquals(
            "streamed reply",
            second.memoryMessages[lastNode.currentMessage.id.toString()]?.toText(),
        )
        assertProjectionMatchesReference(second, updated)
    }

    @Test
    fun `updating a non-selected branch of the last node keeps the shared index`() {
        val firstBranch = UIMessage.assistant("first branch")
        val secondBranch = UIMessage.assistant("second branch")
        val lastNode = MessageNode(messages = listOf(firstBranch, secondBranch), selectIndex = 0)
        val base = conversationOf(*(sampleNodes(3) + lastNode).toTypedArray())
        val cache = HistoryProjectionCache()
        val first = cache.update(base, 0)
        val updated = base.upsertMessage(
            lastNode.id,
            secondBranch.copy(parts = listOf(UIMessagePart.Text("second branch updated"))),
        )

        val second = cache.update(updated, 0)

        assertTrue(second.incremental)
        assertSame(first.index, second.index)
        assertEquals(
            "second branch updated",
            second.memoryMessages[secondBranch.id.toString()]?.toText(),
        )
        assertEquals("first branch", second.visibleConversation.messageNodes.last().currentMessage.toText())
        assertProjectionMatchesReference(second, updated)
    }

    @Test
    fun `metadata-only update reuses memory map and visible window`() {
        val base = conversationOf(*sampleNodes(4).toTypedArray())
        val cache = HistoryProjectionCache()
        val first = cache.update(base, 0)
        val renamed = base.copy(title = "Renamed", customSystemPrompt = "sys")

        val second = cache.update(renamed, 0)

        assertTrue(second.incremental)
        assertTrue(second.indexReused)
        assertTrue(second.windowReused)
        assertSame(first.index, second.index)
        assertSame(first.memoryMessages, second.memoryMessages)
        assertSame(first.visibleNodes, second.visibleNodes)
        assertEquals("Renamed", second.visibleConversation.title)
        assertEquals("sys", second.visibleConversation.customSystemPrompt)
        assertProjectionMatchesReference(second, renamed)
    }

    @Test
    fun `appending a node rebuilds and later streaming on it is incremental again`() {
        val base = conversationOf(*sampleNodes(4).toTypedArray())
        val cache = HistoryProjectionCache()
        cache.update(base, 0)
        val appendedMessage = UIMessage.user("new question")
        val appendedNode = appendedMessage.toMessageNode()
        val appended = base.copy(messageNodes = base.messageNodes + appendedNode)

        val rebuilt = cache.update(appended, 0)
        assertFalse(rebuilt.incremental)
        assertFalse(rebuilt.indexReused)
        assertProjectionMatchesReference(rebuilt, appended)

        val streamed = appended.upsertMessage(
            appendedNode.id,
            appendedMessage.copy(parts = listOf(UIMessagePart.Text("new question updated"))),
        )
        val incremental = cache.update(streamed, 0)
        assertTrue(incremental.incremental)
        assertSame(rebuilt.index, incremental.index)
        assertEquals(
            "new question updated",
            incremental.memoryMessages[appendedMessage.id.toString()]?.toText(),
        )
        assertProjectionMatchesReference(incremental, streamed)
    }

    @Test
    fun `deleting a node rebuilds every lookup`() {
        val base = conversationOf(*sampleNodes(6).toTypedArray())
        val cache = HistoryProjectionCache()
        cache.update(base, 0)
        val deleted = base.deleteMessage(base.messageNodes[2].currentMessage.id)!!

        val rebuilt = cache.update(deleted, 0)

        assertFalse(rebuilt.incremental)
        assertFalse(rebuilt.indexReused)
        assertFalse(rebuilt.windowReused)
        assertProjectionMatchesReference(rebuilt, deleted)
        assertEquals(5, rebuilt.visibleNodes.size)
        assertEquals(5, rebuilt.memoryMessages.size)
    }

    @Test
    fun `editing an earlier message invalidates the shared index`() {
        val base = conversationOf(*sampleNodes(5).toTypedArray())
        val cache = HistoryProjectionCache()
        cache.update(base, 0)
        val edited = base.editMessage(
            base.messageNodes[1].currentMessage.id,
            listOf(UIMessagePart.Text("edited answer")),
        )

        val rebuilt = cache.update(edited, 0)

        assertFalse(rebuilt.incremental)
        assertFalse(rebuilt.indexReused)
        assertProjectionMatchesReference(rebuilt, edited)
        assertEquals("edited answer", rebuilt.visibleNodes[1].currentMessage.toText())
    }

    @Test
    fun `adding a branch to the last node rebuilds and switches active path`() {
        val base = conversationOf(*sampleNodes(3).toTypedArray())
        val cache = HistoryProjectionCache()
        cache.update(base, 0)
        val lastNode = base.messageNodes.last()
        val newBranch = UIMessage.assistant("regenerated answer")
        val updated = base.upsertMessage(lastNode.id, newBranch)

        val rebuilt = cache.update(updated, 0)

        assertFalse(rebuilt.incremental)
        assertFalse(rebuilt.indexReused)
        assertEquals(2, rebuilt.visibleConversation.messageNodes.last().messages.size)
        assertEquals("regenerated answer", rebuilt.visibleConversation.messageNodes.last().currentMessage.toText())
        assertEquals("regenerated answer", updated.currentMessages.last().toText())
        assertProjectionMatchesReference(rebuilt, updated)
    }

    @Test
    fun `branch switch on earlier or last node invalidates the projection`() {
        val firstBranch = UIMessage.user("branch one")
        val secondBranch = UIMessage.user("branch two")
        val branchNode = MessageNode(messages = listOf(firstBranch, secondBranch), selectIndex = 0)
        val lastFirst = UIMessage.assistant("last one")
        val lastSecond = UIMessage.assistant("last two")
        val lastNode = MessageNode(messages = listOf(lastFirst, lastSecond), selectIndex = 0)
        val base = conversationOf(branchNode, lastNode)
        val cache = HistoryProjectionCache()
        cache.update(base, 0)

        val earlierSwitched = base.selectBranch(branchNode.id, 1)
        val earlierProjection = cache.update(earlierSwitched, 0)
        assertFalse(earlierProjection.incremental)
        assertFalse(earlierProjection.indexReused)
        assertEquals("branch two", earlierProjection.visibleNodes[0].currentMessage.toText())
        assertProjectionMatchesReference(earlierProjection, earlierSwitched)

        val lastSwitched = earlierSwitched.selectBranch(lastNode.id, 1)
        val lastProjection = cache.update(lastSwitched, 0)
        assertFalse(lastProjection.incremental)
        assertFalse(lastProjection.indexReused)
        assertEquals("last two", lastProjection.visibleNodes[1].currentMessage.toText())
        assertProjectionMatchesReference(lastProjection, lastSwitched)
    }

    @Test
    fun `node order change, node id change and conversation switch rebuild`() {
        val base = conversationOf(*sampleNodes(4).toTypedArray())
        val cache = HistoryProjectionCache()
        cache.update(base, 0)

        val reorderedNodes = base.messageNodes.toMutableList().also {
            val first = it[0]
            it[0] = it[1]
            it[1] = first
        }
        val reordered = base.copy(messageNodes = reorderedNodes)
        val reorderedProjection = cache.update(reordered, 0)
        assertFalse(reorderedProjection.incremental)
        assertProjectionMatchesReference(reorderedProjection, reordered)

        val restored = cache.update(base, 0)
        assertFalse(restored.incremental)

        val switched = base.copy(id = Uuid.random())
        val switchedProjection = cache.update(switched, 0)
        assertFalse(switchedProjection.incremental)
        assertFalse(switchedProjection.indexReused)
        assertProjectionMatchesReference(switchedProjection, switched)
    }

    @Test
    fun `pagination start change rebuilds only the visible window and keeps the index`() {
        val conversation = conversationOf(*sampleNodes(10).toTypedArray())
        val cache = HistoryProjectionCache()
        val first = cache.update(conversation, 0)
        val second = cache.update(conversation, 6)

        assertTrue(second.incremental)
        assertTrue(second.indexReused)
        assertFalse(second.windowReused)
        assertSame(first.index, second.index)
        assertSame(first.memoryMessages, second.memoryMessages)
        assertEquals(6, second.visibleStart)
        assertEquals(4, second.visibleNodes.size)
        assertProjectionMatchesReference(second, conversation)

        val beyond = cache.update(conversation, 99)
        assertEquals(10, beyond.visibleStart)
        assertTrue(beyond.visibleNodes.isEmpty())
        assertProjectionMatchesReference(beyond, conversation)
    }

    @Test
    fun `empty conversation stays empty then first append rebuilds and streams incrementally`() {
        val base = conversationOf()
        val cache = HistoryProjectionCache()
        val empty = cache.update(base, 0)
        assertTrue(empty.visibleNodes.isEmpty())
        assertTrue(empty.memoryMessages.isEmpty())
        assertProjectionMatchesReference(empty, base)

        val message = UIMessage.user("hello")
        val node = message.toMessageNode()
        val appended = base.copy(messageNodes = listOf(node))
        val rebuilt = cache.update(appended, 0)
        assertFalse(rebuilt.incremental)
        assertProjectionMatchesReference(rebuilt, appended)

        val updated = appended.upsertMessage(
            node.id,
            message.copy(parts = listOf(UIMessagePart.Text("hello again"))),
        )
        val incremental = cache.update(updated, 0)
        assertTrue(incremental.incremental)
        assertSame(rebuilt.index, incremental.index)
        assertProjectionMatchesReference(incremental, updated)
    }

    @Test
    fun `duplicate message ids keep last-node-wins semantics during incremental updates`() {
        val sharedIdMessage = UIMessage.user("shared")
        val duplicate = sharedIdMessage.copy(parts = listOf(UIMessagePart.Text("duplicate in last node")))
        val earlierNode = MessageNode(messages = listOf(sharedIdMessage))
        val lastNode = MessageNode(messages = listOf(duplicate))
        val base = conversationOf(earlierNode, lastNode)
        val cache = HistoryProjectionCache()
        val first = cache.update(base, 0)
        assertProjectionMatchesReference(first, base)
        assertEquals("duplicate in last node", first.memoryMessages[sharedIdMessage.id.toString()]?.toText())

        val updated = base.upsertMessage(
            lastNode.id,
            duplicate.copy(parts = listOf(UIMessagePart.Text("updated last node"))),
        )
        val second = cache.update(updated, 0)
        assertTrue(second.incremental)
        assertEquals("updated last node", second.memoryMessages[sharedIdMessage.id.toString()]?.toText())
        assertProjectionMatchesReference(second, updated)
    }

    @Test
    fun `streaming update while window is empty keeps the window empty and updates lookup`() {
        val base = conversationOf(*sampleNodes(3).toTypedArray())
        val cache = HistoryProjectionCache()
        val first = cache.update(base, 3)
        assertTrue(first.visibleNodes.isEmpty())

        val lastNode = base.messageNodes.last()
        val updated = base.upsertMessage(
            lastNode.id,
            lastNode.currentMessage.copy(parts = listOf(UIMessagePart.Text("hidden stream update"))),
        )
        val second = cache.update(updated, 3)
        assertTrue(second.incremental)
        assertTrue(second.visibleNodes.isEmpty())
        assertEquals(
            "hidden stream update",
            second.memoryMessages[lastNode.currentMessage.id.toString()]?.toText(),
        )
        assertProjectionMatchesReference(second, updated)
    }

    @Test
    fun `branch switch on last node with same message count still invalidates cache`() {
        val base = conversationOf(
            *(listOf(sampleNodes(2)[0]) + MessageNode(
                messages = listOf(
                    UIMessage.assistant("branch a"),
                    UIMessage.assistant("branch b"),
                ),
                selectIndex = 0,
            )).toTypedArray(),
        )
        val cache = HistoryProjectionCache()
        cache.update(base, 0)
        val switched = base.selectBranch(base.messageNodes.last().id, 1)
        val projection = cache.update(switched, 0)
        assertFalse(projection.incremental)
        assertFalse(projection.indexReused)
        assertProjectionMatchesReference(projection, switched)
        assertEquals(MessageRole.ASSISTANT, projection.visibleNodes.last().currentMessage.role)
        assertEquals("branch b", projection.visibleNodes.last().currentMessage.toText())
    }
}
