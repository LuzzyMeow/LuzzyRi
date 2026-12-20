package me.rerere.rikkahub.service

import me.rerere.rikkahub.data.datastore.ChatSendMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSendModeTest {
    @Test
    fun `only interject mode cancels active generating turn`() {
        assertTrue(
            shouldInterjectChatSend(
                sendMode = ChatSendMode.INTERJECT,
                answer = true,
                isGenerating = true,
                activity = SessionActivity.Generating,
            )
        )
        assertFalse(
            shouldInterjectChatSend(
                sendMode = ChatSendMode.QUEUE,
                answer = true,
                isGenerating = true,
                activity = SessionActivity.Generating,
            )
        )
    }

    @Test
    fun `no-answer items and non-generating sessions always queue`() {
        assertFalse(
            shouldInterjectChatSend(
                sendMode = ChatSendMode.INTERJECT,
                answer = false,
                isGenerating = true,
                activity = SessionActivity.Generating,
            )
        )
        assertFalse(
            shouldInterjectChatSend(
                sendMode = ChatSendMode.INTERJECT,
                answer = true,
                isGenerating = false,
                activity = null,
            )
        )
        assertFalse(
            shouldInterjectChatSend(
                sendMode = ChatSendMode.INTERJECT,
                answer = true,
                isGenerating = true,
                activity = SessionActivity.Compressing,
            )
        )
    }
}
