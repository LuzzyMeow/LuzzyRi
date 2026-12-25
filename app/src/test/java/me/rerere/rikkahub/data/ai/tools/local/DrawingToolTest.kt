package me.rerere.rikkahub.data.ai.tools.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.ui.components.message.tools.generatedDrawingPreviewUri
import java.nio.file.Files

class DrawingToolTest {
    @Test
    fun `accepts auto and bounded WIDTHxHEIGHT sizes`() {
        assertTrue(isValidImageSize("auto"))
        assertTrue(isValidImageSize("1024x1024"))
        assertTrue(isValidImageSize("256x4096"))
    }

    @Test
    fun `rejects malformed or out of bounds sizes`() {
        assertFalse(isValidImageSize(""))
        assertFalse(isValidImageSize("auto2"))
        assertFalse(isValidImageSize("1024"))
        assertFalse(isValidImageSize("1024x"))
        assertFalse(isValidImageSize("128x1024"))
        assertFalse(isValidImageSize("1024x8192"))
        assertFalse(isValidImageSize("1024X1024"))
    }

    @Test
    fun `generated images are scoped to their conversation`() {
        val first = drawingOwnerDisplayName("11111111-2222-3333-4444-555555555555", "png")
        val second = drawingOwnerDisplayName("99999999-2222-3333-4444-555555555555", "png")
        assertTrue(isGeneratedImageName(first))
        assertTrue(isGeneratedImageNameForConversation(first, "11111111-2222-3333-4444-555555555555"))
        assertFalse(isGeneratedImageNameForConversation(first, "99999999-2222-3333-4444-555555555555"))
        assertFalse(isGeneratedImageNameForConversation(second, "11111111-2222-3333-4444-555555555555"))
        // 旧版无会话归属的 drawing.png 不再被最新生成图或展示工具视为当前归属。
        assertFalse(isGeneratedImageNameForConversation("drawing.png", "11111111-2222-3333-4444-555555555555"))
    }

    @Test
    fun `renders only successful generated images inside private upload folder`() {
        val root = Files.createTempDirectory("drawing-preview-test").toFile()
        try {
            val image = root.resolve(FileFolders.UPLOAD).resolve("generated.png")
            image.parentFile!!.mkdirs()
            image.writeBytes(byteArrayOf(1, 2, 3))
            val result = buildJsonObject {
                put("status", "ok")
                put("mode", "text_to_image")
                put("mime_type", "image/png")
                put("path", image.toURI().toString())
            }

            assertEquals(image.canonicalFile.toURI().toString(), generatedDrawingPreviewUri(root, result))

            val external = root.resolve("outside.png")
            external.writeBytes(byteArrayOf(1))
            val externalResult = buildJsonObject {
                put("status", "ok")
                put("mode", "text_to_image")
                put("mime_type", "image/png")
                put("path", external.toURI().toString())
            }
            assertNull(generatedDrawingPreviewUri(root, externalResult))

            val mismatchedMime = buildJsonObject {
                put("status", "ok")
                put("mode", "text_to_image")
                put("mime_type", "image/jpeg")
                put("path", image.toURI().toString())
            }
            assertNull(generatedDrawingPreviewUri(root, mismatchedMime))
        } finally {
            root.deleteRecursively()
        }
    }
}
