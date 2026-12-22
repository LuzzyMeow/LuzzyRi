package me.rerere.rikkahub.utils

import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model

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
    fun `accepts unknown binary and archive file types instead of rejecting them`() {
        assertTrue(isAllowedFileType("archive.unknown", "application/octet-stream"))
        assertTrue(isAllowedFileType("photoshop.psd", "image/vnd.adobe.photoshop"))
        assertTrue(isAllowedFileType("data.7z", "application/x-7z-compressed"))
    }

    @Test
    fun `infers real kinds when provider mime is missing octet-stream or wrong text plain`() {
        assertEquals(
            UIMessagePart.Image("file:///photo.jpg"),
            chatAttachmentPart("file:///photo.jpg", "photo.jpg", "application/octet-stream"),
        )
        assertEquals(
            UIMessagePart.Image("file:///photo.jpg"),
            chatAttachmentPart("file:///photo.jpg", "photo.jpg", "text/plain"),
        )
        assertEquals(
            UIMessagePart.Audio("file:///voice.mp3"),
            chatAttachmentPart("file:///voice.mp3", "voice.mp3", "text/plain"),
        )
        assertEquals(
            UIMessagePart.Video("file:///clip.mp4"),
            chatAttachmentPart("file:///clip.mp4", "clip.mp4", ""),
        )
        assertEquals(
            UIMessagePart.Document(
                url = "file:///pack.zip",
                fileName = "pack.zip",
                mime = "application/zip",
            ),
            chatAttachmentPart("file:///pack.zip", "pack.zip", "text/plain"),
        )
    }

    @Test
    fun `unknown binary stays a document while native media follows model capabilities`() {
        assertEquals(
            UIMessagePart.Document(
                url = "file:///blob.unknown",
                fileName = "blob.unknown",
                mime = "application/octet-stream",
            ),
            chatAttachmentPart("file:///blob.unknown", "blob.unknown", "application/octet-stream"),
        )
        assertEquals(
            UIMessagePart.Document("file:///photo.jpg", "photo.jpg", "image/jpeg"),
            chatAttachmentPart("file:///photo.jpg", "photo.jpg", "image/jpeg", nativeImage = false),
        )
        assertEquals(
            UIMessagePart.Document("file:///voice.mp3", "voice.mp3", "audio/mpeg"),
            chatAttachmentPart("file:///voice.mp3", "voice.mp3", "audio/mpeg", nativeAudio = false),
        )
        assertEquals(
            UIMessagePart.Document("file:///clip.mp4", "clip.mp4", "video/mp4"),
            chatAttachmentPart("file:///clip.mp4", "clip.mp4", "video/mp4", nativeVideo = false),
        )
    }

    @Test
    fun `native audio shortcut follows model modalities and video follows protocol`() {
        val audioModel = Model(inputModalities = listOf(Modality.TEXT, Modality.AUDIO))
        val visionOnly = Model(inputModalities = listOf(Modality.TEXT, Modality.IMAGE))
        assertTrue(supportsNativeAudioInput(audioModel.inputModalities))
        assertFalse(supportsNativeAudioInput(visionOnly.inputModalities))
        assertFalse(supportsNativeAudioInput(null))
        assertTrue(supportsNativeVideoInput(visionOnly, isGoogleProtocol = true))
        assertFalse(supportsNativeVideoInput(visionOnly, isGoogleProtocol = false))
    }

    @Test
    fun `mixed multi selection keeps order and classifies each file independently`() {
        val selected = listOf(
            Triple("file:///a/photo.jpg", "photo.jpg", "application/octet-stream"),
            Triple("file:///a/voice.mp3", "voice.mp3", "text/plain"),
            Triple("file:///a/report.pdf", "report.pdf", "application/pdf"),
            Triple("file:///a/pack.zip", "pack.zip", "text/plain"),
            Triple("file:///a/blob.unknown", "blob.unknown", "application/octet-stream"),
        )
        val parts = selected.map { (url, name, mime) -> chatAttachmentPart(url, name, mime, nativeAudio = false) }
        assertEquals(UIMessagePart.Image("file:///a/photo.jpg"), parts[0])
        assertEquals(UIMessagePart.Document("file:///a/voice.mp3", "voice.mp3", "audio/mpeg"), parts[1])
        assertEquals(UIMessagePart.Document("file:///a/report.pdf", "report.pdf", "application/pdf"), parts[2])
        assertEquals(UIMessagePart.Document("file:///a/pack.zip", "pack.zip", "application/zip"), parts[3])
        assertEquals(UIMessagePart.Document("file:///a/blob.unknown", "blob.unknown", "application/octet-stream"), parts[4])
    }
}
