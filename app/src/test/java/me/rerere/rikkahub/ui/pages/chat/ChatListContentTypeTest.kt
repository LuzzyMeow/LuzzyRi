package me.rerere.rikkahub.ui.pages.chat

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatListContentTypeTest {
    private fun nodeOf(role: MessageRole, vararg parts: UIMessagePart): MessageNode =
        MessageNode(messages = listOf(UIMessage(role = role, parts = parts.toList())))

    @Test
    fun `text and checkpoint and notice use distinct content types`() {
        assertEquals("user-text", chatNodeContentType(nodeOf(MessageRole.USER, UIMessagePart.Text("hi"))))
        assertEquals("assistant-text", chatNodeContentType(nodeOf(MessageRole.ASSISTANT, UIMessagePart.Text("hi"))))
        assertEquals(
            "checkpoint",
            chatNodeContentType(
                MessageNode(
                    messages = listOf(
                        UIMessage.user("summary").copy(isContextCheckpoint = true)
                    )
                )
            ),
        )
        assertEquals(
            "notice",
            chatNodeContentType(nodeOf(MessageRole.USER, UIMessagePart.Notice("title", "text"))),
        )
        // Assistant notice-only still renders through the standard assistant flow.
        assertEquals(
            "assistant-text",
            chatNodeContentType(nodeOf(MessageRole.ASSISTANT, UIMessagePart.Notice("title", "text"))),
        )
    }

    @Test
    fun `image media and tool parts are separated from text`() {
        assertEquals(
            "assistant-image",
            chatNodeContentType(nodeOf(MessageRole.ASSISTANT, UIMessagePart.Image("file://a.png"))),
        )
        assertEquals(
            "user-image",
            chatNodeContentType(nodeOf(MessageRole.USER, UIMessagePart.Image("file://a.png"))),
        )
        assertEquals(
            "assistant-media",
            chatNodeContentType(
                nodeOf(MessageRole.ASSISTANT, UIMessagePart.Document("file://a.pdf", "a.pdf"))
            ),
        )
        assertEquals(
            "user-media",
            chatNodeContentType(nodeOf(MessageRole.USER, UIMessagePart.Audio("file://a.mp3"))),
        )
        assertEquals(
            "assistant-tool",
            chatNodeContentType(
                nodeOf(MessageRole.ASSISTANT, UIMessagePart.Tool(toolCallId = "t1", toolName = "search", input = "{}"))
            ),
        )
        assertEquals(
            "assistant-tool",
            chatNodeContentType(
                nodeOf(
                    MessageRole.ASSISTANT,
                    UIMessagePart.ServerTool(
                        toolCallId = "s1",
                        toolName = "web_search",
                        status = ServerToolStatus.COMPLETED,
                    ),
                )
            ),
        )
    }

    @Test
    fun `tool parts win over images in the same message`() {
        val node = nodeOf(
            MessageRole.ASSISTANT,
            UIMessagePart.Image("file://a.png"),
            UIMessagePart.Tool(toolCallId = "t1", toolName = "draw_image", input = "{}"),
        )
        assertEquals("assistant-tool", chatNodeContentType(node))
    }

    @Test
    fun `selected branch drives content type and empty nodes stay safe`() {
        val textBranch = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("hello")))
        val toolBranch = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Tool(toolCallId = "t1", toolName = "search", input = "{}")),
        )
        val node = MessageNode(messages = listOf(textBranch, toolBranch), selectIndex = 0)
        assertEquals("assistant-text", chatNodeContentType(node))
        assertEquals("assistant-tool", chatNodeContentType(node.copy(selectIndex = 1)))
        assertEquals("empty", chatNodeContentType(MessageNode(messages = emptyList())))
    }
}
