package me.rerere.rikkahub.ui.components.message.streaming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuminaRevealTest {

    @Test
    fun advancesOneGraphemeAtConfiguredSpeed() {
        val controller = LuminaRevealController()
        controller.updateText("abcdef", streaming = true)

        controller.advance(1.0 / 30.0)
        assertEquals("a", controller.revealedText)
        assertEquals(1, controller.revealedCount)

        controller.advance(2.0 / 30.0)
        assertEquals("abc", controller.revealedText)
        assertEquals(3, controller.revealedCount)

        controller.advance(10.0 / 30.0)
        assertEquals("abcdef", controller.revealedText)
        assertTrue(controller.isCaughtUp)
        assertFalse(controller.pendingCount > 0)
    }

    @Test
    fun catchUpJumpsWhenBacklogExceedsMaxDelay() {
        val controller = LuminaRevealController()
        val limit = controller.catchUpLimitChars
        // 30 字/秒 × 0.8 秒 = 24 字
        assertEquals(24, limit)

        // 积压未超过上限时仍按字速推进
        controller.updateText("a".repeat(limit), streaming = true)
        controller.advance(1.0 / 30.0)
        assertEquals(1, controller.revealedCount)

        // 积压超过 0.8 秒对应字数时直接跳到边界，避免越落越远
        val longText = "a".repeat(limit + 1)
        val catchUpController = LuminaRevealController()
        catchUpController.updateText(longText, streaming = true)
        catchUpController.advance(1.0 / 30.0)
        assertEquals(longText, catchUpController.revealedText)
        assertTrue(catchUpController.isCaughtUp)
        assertEquals(0, catchUpController.pendingCount)
    }

    @Test
    fun revealRateIsSynchronousAndConstant() {
        // 文本长度取 24（= catchUpLimitChars），确保全程不触发积压跳跃，只考察匀速推进
        val controller = LuminaRevealController()
        controller.updateText("字".repeat(24), streaming = true)

        // 0.4 秒 → 12 字（30 字/秒），逐帧同步推进，无异步追赶队列
        repeat(12) { controller.advance(1.0 / 30.0) }
        assertEquals(12, controller.revealedCount)

        // 再 0.4 秒（累计 0.8 秒）→ 24 字，正好追上全部文本
        repeat(12) { controller.advance(1.0 / 30.0) }
        assertEquals(24, controller.revealedCount)
        assertEquals("字".repeat(24), controller.revealedText)
        assertTrue(controller.isCaughtUp)

        // 小数余量跨帧保留：0.05 秒（1.5 字）先显示 1 字，余 0.5 字带入下一帧
        val fractional = LuminaRevealController()
        fractional.updateText("字".repeat(24), streaming = true)
        fractional.advance(0.05)
        assertEquals(1, fractional.revealedCount)
        fractional.advance(0.05)
        assertEquals(3, fractional.revealedCount)
    }

    @Test
    fun presetKeysFallBackToSoft() {
        assertEquals(LuminaStreamingPreset.SOFT, LuminaStreamingPreset.fromKey("soft"))
        assertEquals(LuminaStreamingPreset.SOFT, LuminaStreamingPreset.fromKey("SOFT"))
        assertEquals(LuminaStreamingPreset.SOFT, LuminaStreamingPreset.fromKey("flow"))
        assertEquals(LuminaStreamingPreset.SOFT, LuminaStreamingPreset.fromKey("vivid"))
        assertEquals(LuminaStreamingPreset.SOFT, LuminaStreamingPreset.fromKey(null))
        assertEquals(LuminaStreamingPreset.SOFT, LuminaStreamingPreset.fromKey("unknown"))
        assertEquals(1, LuminaStreamingPreset.entries.size)
        assertEquals(LuminaStreamingPreset.SOFT, LuminaStreamingPreset.DEFAULT)
    }

    @Test
    fun nonStreamingRevealsImmediately() {
        val controller = LuminaRevealController()
        controller.updateText("立即显示全文", streaming = false)

        assertEquals("立即显示全文", controller.revealedText)
        assertTrue(controller.isCaughtUp)
        assertEquals(6, controller.revealedCount)
        assertFalse(controller.isStreaming)

        controller.advance(1.0)
        assertEquals("立即显示全文", controller.revealedText)
    }

    @Test
    fun animatedGlyphCountIsCappedAt240() {
        val controller = LuminaRevealController()
        val text = "字".repeat(500)
        controller.updateText(text, streaming = true)
        // 积压超过追赶上限，直接跳到全部显示
        controller.advance(0.001)

        assertEquals(500, controller.revealedCount)
        assertEquals(240, controller.maxAnimatedChars)
        assertEquals(240, controller.animatedGlyphCount)
        assertEquals(260, controller.animatedStartIndex)
        assertEquals(260, controller.charOffsetAt(controller.animatedStartIndex))
    }

    @Test
    fun graphemeSplitKeepsChineseAndEmojiCombinationsIntact() {
        val text = "你👍🏽👨‍👩‍👧‍👦好🇨🇳1️⃣e\u0301"
        val expected = listOf("你", "👍🏽", "👨‍👩‍👧‍👦", "好", "🇨🇳", "1️⃣", "e\u0301")

        assertEquals(expected, LuminaRevealController.splitGraphemes(text))

        val controller = LuminaRevealController()
        controller.updateText(text, streaming = true)
        controller.advance(1.0 / 30.0)
        assertEquals("你", controller.revealedText)
        controller.advance(1.0 / 30.0)
        assertEquals("你👍🏽", controller.revealedText)
        controller.advance(1.0 / 30.0)
        assertEquals("你👍🏽👨‍👩‍👧‍👦", controller.revealedText)
    }

    @Test
    fun appendedTextContinuesFromPreviousReveal() {
        val controller = LuminaRevealController()
        controller.updateText("ab", streaming = true)
        controller.advance(2.0 / 30.0)
        assertEquals("ab", controller.revealedText)

        controller.updateText("abcde", streaming = true)
        assertEquals(2, controller.revealedCount)
        controller.advance(1.0 / 30.0)
        assertEquals("abc", controller.revealedText)
    }
}
