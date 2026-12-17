package me.rerere.rikkahub.utils

import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatUtilTest {
    @Test
    fun `chat attachments preserve media kinds and keep other files as documents`() {
        assertEquals(
            UIMessagePart.Image("file:///photo.jpg"),
            chatAttachmentPart("file:///photo.jpg", "photo.jpg", "image/jpeg"),
        )
        assertEquals(
            UIMessagePart.Video("file:///clip.mp4"),
            chatAttachmentPart("file:///clip.mp4", "clip.mp4", "video/mp4"),
        )
        assertEquals(
            UIMessagePart.Audio("file:///voice.m4a"),
            chatAttachmentPart("file:///voice.m4a", "voice.m4a", "audio/mp4"),
        )
        assertEquals(
            UIMessagePart.Document(
                url = "file:///report.pdf",
                fileName = "report.pdf",
                mime = "application/pdf",
            ),
            chatAttachmentPart("file:///report.pdf", "report.pdf", "application/pdf"),
        )
    }

    @Test
    fun `allows agc camera configs as text documents`() {
        assertTrue(isAllowedFileType("camera-config.agc", "application/octet-stream"))
        assertTrue(isAllowedFileType("CAMERA-CONFIG.AGC", "application/octet-stream"))
    }

    @Test
    fun `still rejects unknown binary file types`() {
        assertFalse(isAllowedFileType("archive.unknown", "application/octet-stream"))
    }
}
