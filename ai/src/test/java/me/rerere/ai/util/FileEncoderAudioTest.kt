package me.rerere.ai.util

import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Base64

class FileEncoderAudioTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `audio extensions map to real mime types and protocol formats`() {
        assertEquals("audio/wav" to "wav", audioMimeAndFormat("WAV"))
        assertEquals("audio/mpeg" to "mp3", audioMimeAndFormat("mp3"))
        assertEquals("audio/mp4" to "mp4", audioMimeAndFormat("m4a"))
        assertEquals("audio/ogg" to "ogg", audioMimeAndFormat("opus"))
        assertEquals("audio/webm" to "webm", audioMimeAndFormat("webm"))
        assertEquals("audio/aac" to "aac", audioMimeAndFormat("aac"))
    }

    @Test
    fun `audio encoder returns base64 mime and format`() {
        val bytes = byteArrayOf(0, 1, 2, 3, 4, 5)
        val file = temporaryFolder.newFile("sample.wav").apply { writeBytes(bytes) }
        val encoded = UIMessagePart.Audio(audioFileUri(file))
            .encodeBase64(withPrefix = false).getOrThrow()

        assertEquals("audio/wav", encoded.mimeType)
        assertEquals("wav", encoded.format)
        assertTrue(Base64.getDecoder().decode(encoded.base64).contentEquals(bytes))
        assertTrue(
            UIMessagePart.Audio(audioFileUri(file))
                .encodeBase64().getOrThrow().base64.startsWith("data:audio/wav;base64,")
        )
    }

    @Test
    fun `audio encoder rejects unknown content schemes formats and oversize files`() {
        val unknown = temporaryFolder.newFile("sample.bin").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val unknownResult = UIMessagePart.Audio(audioFileUri(unknown))
            .encodeBase64()
        assertTrue(unknownResult.isFailure)

        assertTrue(UIMessagePart.Audio("content://audio/1").encodeBase64().isFailure)
        val pcm = temporaryFolder.newFile("raw.pcm").apply { writeBytes(byteArrayOf(1)) }
        assertTrue(UIMessagePart.Audio(audioFileUri(pcm))
            .encodeBase64().isFailure)

        val tooLarge = temporaryFolder.newFile("large.wav").apply {
            java.io.RandomAccessFile(this, "rw").use { it.setLength(32L * 1024 * 1024 + 1) }
        }
        val error = UIMessagePart.Audio(audioFileUri(tooLarge))
            .encodeBase64().exceptionOrNull()
        assertFalse(error?.message.isNullOrBlank())
    }

    private fun audioFileUri(file: java.io.File): String {
        val path = file.absolutePath.replace('\\', '/')
        return if (path.startsWith("/")) "file://$path" else "file:///$path"
    }
}
