package me.rerere.rikkahub.data.model

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Clock
import kotlin.uuid.Uuid

class ConversationToolCallsTest {
    @Test
    fun `messages whose unexecuted tools cannot resume keep finished results and mark interrupted`() {
        val user = UIMessage.user("run it")
        val answered = toolReply(ToolApprovalState.Pending)
        val stale = toolReply(ToolApprovalState.Pending)
        val hit = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool(
                    toolCallId = "done-call",
                    toolName = "workspace_shell",
                    input = "{}",
                    output = listOf(UIMessagePart.Text("""{"stdout":"ok"}""")),
                ),
                stale.getTools().single(),
            ),
        )
        val conversation = Conversation.ofId(Uuid.random()).copy(
            messageNodes = listOf(
                user.toMessageNode(),
                MessageNode(messages = listOf(answered, hit), selectIndex = 1),
            )
        )

        val cleaned = conversation.withoutUnresumableToolCalls()

        assertEquals(listOf(user.id, hit.id), cleaned.currentMessages.map { it.id })
        assertEquals(listOf(answered.id, hit.id), cleaned.messageNodes[1].messages.map { it.id })
        val tools = cleaned.currentMessages.last().getTools()
        assertEquals("""{"stdout":"ok"}""", tools.first().outputText())
        val interrupted = tools.last()
        assertTrue(interrupted.isExecuted)
        assertTrue(interrupted.outputText().contains("interrupted"))
        assertTrue(interrupted.outputText().contains("unknown"))
    }

    @Test
    fun `regenerating a reply that waits for approval keeps it as a branch`() {
        val user = UIMessage.user("run it")
        val earlierStale = toolReply(ToolApprovalState.Pending)
        val pending = toolReply(ToolApprovalState.Pending)
        val conversation = Conversation.ofId(Uuid.random()).copy(
            messageNodes = listOf(earlierStale.toMessageNode(), user.toMessageNode(), pending.toMessageNode())
        )

        // 只处理要发给模型的节点：之前的未完成工具补中断结果，被重新生成的节点保留
        val cleaned = conversation.withoutUnresumableToolCalls(untilNode = 2)

        assertEquals(listOf(earlierStale.id, user.id, pending.id), cleaned.currentMessages.map { it.id })
        assertTrue(cleaned.currentMessages.first().getTools().single().isExecuted)
        assertFalse(cleaned.currentMessages.last().getTools().single().isExecuted)
    }

    @Test
    fun `approved tools and finished replies are kept`() {
        val approved = toolReply(ToolApprovalState.Approved)
        val executed = UIMessage.assistant("done")
        val conversation = Conversation.ofId(Uuid.random()).copy(
            messageNodes = listOf(executed.toMessageNode(), approved.toMessageNode())
        )

        assertTrue(conversation.withoutUnresumableToolCalls() === conversation)
    }

    @Test
    fun `interrupted auto tool keeps node and gets unknown result`() {
        val conversation = Conversation.ofId(Uuid.random()).copy(
            messageNodes = listOf(UIMessage.user("hi").toMessageNode(), toolReply(ToolApprovalState.Auto).toMessageNode())
        )

        val cleaned = conversation.withoutUnresumableToolCalls()
        assertEquals(2, cleaned.messageNodes.size)
        val tool = cleaned.currentMessages.last().getTools().single()
        assertTrue(tool.isExecuted)
        assertTrue(tool.outputText().contains("unknown"))
    }

    @Test
    fun `approved tool that already started is marked interrupted instead of replayed`() {
        val startedTool = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool(
                    toolCallId = "started-call",
                    toolName = "workspace_shell",
                    input = "{}",
                    approvalState = ToolApprovalState.Approved,
                    startedAt = Clock.System.now(),
                )
            ),
        )
        val conversation = Conversation.ofId(Uuid.random()).copy(
            messageNodes = listOf(startedTool.toMessageNode())
        )

        val tool = conversation.withoutUnresumableToolCalls().currentMessages.single().getTools().single()

        assertTrue(tool.isExecuted)
        assertTrue(tool.outputText().contains("interrupted"))
        assertTrue(tool.outputText().contains("Verify external state"))
    }

    @Test
    fun `awaiting approval only looks at the selected branch`() {
        val pending = toolReply(ToolApprovalState.Pending)
        val other = UIMessage.assistant("other branch")
        val selectingPending = Conversation.ofId(Uuid.random()).copy(
            messageNodes = listOf(MessageNode(messages = listOf(other, pending), selectIndex = 1))
        )

        assertTrue(selectingPending.isAwaitingToolApproval)
        assertFalse(
            selectingPending.copy(messageNodes = listOf(selectingPending.messageNodes.single().copy(selectIndex = 0)))
                .isAwaitingToolApproval
        )
    }

    private fun toolReply(approvalState: ToolApprovalState) = UIMessage(
        role = MessageRole.ASSISTANT,
        parts = listOf(
            UIMessagePart.Tool(
                toolCallId = Uuid.random().toString(),
                toolName = "workspace_shell",
                input = "{}",
                approvalState = approvalState,
            )
        ),
    )

    private fun UIMessagePart.Tool.outputText() =
        output.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }
}
