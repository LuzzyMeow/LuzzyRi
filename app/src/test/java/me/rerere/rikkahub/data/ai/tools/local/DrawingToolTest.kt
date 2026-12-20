package me.rerere.rikkahub.data.ai.tools.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
