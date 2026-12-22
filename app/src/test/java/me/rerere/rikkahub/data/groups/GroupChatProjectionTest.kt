package me.rerere.rikkahub.data.groups

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class GroupChatProjectionTest {
    @Test
    fun three_members_receive_same_turn_speech_in_order() {
        val alice = Assistant(name = "Alice")
        val bob = Assistant(name = "Bob")
        val carol = Assistant(name = "Carol")
        val userNode = MessageNode.of(UIMessage.user("hello everyone"))
        val conversation = conversationOf(
            userNode,
            speech(alice, "Alice reply"),
            speech(bob, "Bob reply"),
        )

        val bobContext = buildGroupMemberConversation(conversation, bob, userNode.id, historyRounds = 1)
        val carolContext = buildGroupMemberConversation(conversation, carol, userNode.id, historyRounds = 1)

        assertEquals(
            listOf("hello everyone", "[From role: Alice]\nAlice reply"),
            bobContext.currentMessages.map { it.toText() },
        )
        assertEquals(
            listOf("hello everyone", "[From role: Alice]\nAlice reply", "[From role: Bob]\nBob reply"),
            carolContext.currentMessages.map { it.toText() },
        )
        assertTrue(carolContext.currentMessages[1].isSynthetic)
        assertTrue(carolContext.currentMessages[2].isSynthetic)
    }

    @Test
    fun other_member_projection_keeps_text_only_and_own_history_keeps_complete_parts() {
        val alice = Assistant(name = "Alice")
        val bob = Assistant(name = "Bob")
        val carol = Assistant(name = "Carol")
        val userNode = MessageNode.of(UIMessage.user("question"))
        val aliceParts = listOf(
            UIMessagePart.Text("visible speech"),
            UIMessagePart.Reasoning("private reasoning"),
            UIMessagePart.Tool(
                toolCallId = "call-1",
                toolName = "secret_tool",
                input = "{}",
                output = listOf(UIMessagePart.Text("secret output")),
            ),
            UIMessagePart.ToolResult(
                toolCallId = "call-2",
                toolName = "old_tool",
                content = kotlinx.serialization.json.JsonPrimitive("secret result"),
                arguments = kotlinx.serialization.json.JsonPrimitive("{}"),
            ),
            UIMessagePart.ServerTool(
                toolCallId = "call-3",
                toolName = "remote_tool",
                output = kotlinx.serialization.json.JsonPrimitive("secret remote output"),
                status = ServerToolStatus.COMPLETED,
            ),
            UIMessagePart.Notice(title = "status", text = "notice secret"),
        )
        val aliceNode = speech(alice, "visible speech", aliceParts)
        val toolOnlyNode = speech(
            carol,
            text = "",
            parts = listOf(UIMessagePart.Tool("call-4", "tool_only", "{}")),
        )
        val bobParts = listOf(
            UIMessagePart.Text("Bob own reply"),
            UIMessagePart.Reasoning("Bob private reasoning"),
            UIMessagePart.Tool("call-5", "Bob tool", "{}"),
        )
        val bobNode = speech(bob, "Bob own reply", bobParts)
        val legacyNode = MessageNode.of(UIMessage.assistant("legacy author unknown"))
        val currentUserNode = MessageNode.of(UIMessage.user("next user turn"))
        val conversation = conversationOf(userNode, aliceNode, toolOnlyNode, bobNode, legacyNode, currentUserNode)

        val projected = buildGroupMemberConversation(conversation, bob, currentUserNode.id, historyRounds = 1)

        assertEquals(MessageRole.USER, projected.messageNodes[1].currentMessage.role)
        assertEquals("[From role: Alice]\nvisible speech", projected.messageNodes[1].currentMessage.toText())
        assertFalse(projected.messageNodes.any { it.currentMessage.id == toolOnlyNode.currentMessage.id })
        val own = projected.messageNodes.first { it.currentMessage.id == bobNode.currentMessage.id }.currentMessage
        assertEquals(MessageRole.ASSISTANT, own.role)
        assertEquals(bobParts, own.parts)
        assertEquals(legacyNode.currentMessage, projected.messageNodes[projected.messageNodes.lastIndex - 1].currentMessage)
        val projectedText = projected.currentMessages.joinToString("\n") { it.toText() }
        listOf("private reasoning", "secret output", "secret result", "secret remote output", "notice secret")
            .forEach { assertFalse(projectedText.contains(it)) }
    }

    @Test
    fun history_is_clipped_by_complete_user_rounds_and_keeps_opening_and_current_round() {
        val alice = Assistant(name = "Alice")
        val bob = Assistant(name = "Bob")
        val nodes = mutableListOf(MessageNode.of(UIMessage.assistant("opening context")))
        repeat(25) { index ->
            val number = index + 1
            nodes += MessageNode.of(UIMessage.user("user $number"))
            nodes += speech(alice, "reply $number")
        }
        val currentUser = MessageNode.of(UIMessage.user("current user"))
        nodes += currentUser
        val conversation = conversationOf(*nodes.toTypedArray())

        val oneRound = buildGroupMemberConversation(conversation, bob, currentUser.id, historyRounds = 1)
        val defaultRounds = buildGroupMemberConversation(conversation, bob, currentUser.id)
        val twentyRounds = buildGroupMemberConversation(conversation, bob, currentUser.id, historyRounds = 20)

        assertEquals(
            listOf("opening context", "user 25", "[From role: Alice]\nreply 25", "current user"),
            oneRound.currentMessages.map { it.toText() },
        )
        assertEquals(20, effectiveGroupHistoryRounds(20))
        assertEquals(21, defaultRounds.currentMessages.count { it.role == MessageRole.USER && !it.isSynthetic })
        assertEquals(defaultRounds.currentMessages.map { it.id }, twentyRounds.currentMessages.map { it.id })
        assertTrue(defaultRounds.currentMessages.any { it.toText() == "user 6" })
        assertFalse(defaultRounds.currentMessages.any { it.toText() == "user 5" })
        assertEquals(1, defaultRounds.currentMessages.count { it.id == currentUser.currentMessage.id })
    }

    @Test
    fun regenerate_uses_its_user_round_and_omits_target_and_future() {
        val alice = Assistant(name = "Alice")
        val bob = Assistant(name = "Bob")
        val carol = Assistant(name = "Carol")
        val previousUser = MessageNode.of(UIMessage.user("previous user"))
        val currentUser = MessageNode.of(UIMessage.user("current user"))
        val target = speech(bob, "old target reply")
        val futureUser = MessageNode.of(UIMessage.user("future user"))
        val conversation = conversationOf(
            previousUser,
            speech(alice, "previous reply"),
            currentUser,
            speech(alice, "current Alice reply"),
            target,
            futureUser,
        )

        val projected = buildGroupMemberConversation(conversation, carol, target.id, historyRounds = 1)

        assertEquals(
            listOf(
                "previous user",
                "[From role: Alice]\nprevious reply",
                "current user",
                "[From role: Alice]\ncurrent Alice reply",
            ),
            projected.currentMessages.map { it.toText() },
        )
        assertNull(projected.currentMessages.firstOrNull { it.toText().contains("old target") })
        assertNull(projected.currentMessages.firstOrNull { it.toText() == "future user" })
    }

    @Test
    fun removed_member_author_snapshot_survives_and_projection_is_not_user_input() {
        val removed = Assistant(name = "Former name")
        val current = Assistant(name = "Current")
        val userNode = MessageNode.of(UIMessage.user("real user query"))
        val conversation = conversationOf(userNode, speech(removed, "from removed role"))

        val projected = buildGroupMemberConversation(conversation, current, userNode.id, historyRounds = 1)
        val projection = projected.currentMessages.last()

        assertEquals(removed.id, projection.authorAssistantId)
        assertEquals("Former name", projection.authorName)
        assertTrue(projection.isSynthetic)
        assertEquals(
            "real user query",
            projected.currentMessages.last { it.role == MessageRole.USER && !it.isSynthetic }.toText(),
        )
    }

    private fun speech(
        author: Assistant,
        text: String,
        parts: List<UIMessagePart> = listOf(UIMessagePart.Text(text)),
    ) = MessageNode.of(
        UIMessage(
            role = MessageRole.ASSISTANT,
            parts = parts,
            authorAssistantId = author.id,
            authorName = author.name,
        )
    )

    private fun conversationOf(vararg nodes: MessageNode) = Conversation(
        assistantId = Uuid.random(),
        messageNodes = nodes.toList(),
    )
}
