package me.rerere.rikkahub.ui.pages.setting

import me.rerere.ai.provider.providers.local.LocalSamplingSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 需求 9 的 UI 输入解析：文本 → `LocalSamplingSettings`。
 *
 * 规则：留空 = 跟随默认（字段置 null）；合法值写入；非法/越界返回 null 且不落盘。
 */
class LocalModelSamplingTest {
    @Test
    fun blankClearsFieldToFollowDefault() {
        val current = LocalSamplingSettings(temperature = 0.7f, topK = 40)
        assertEquals(LocalSamplingSettings(temperature = null, topK = 40, autoFillSuppressed = true), applyLocalSamplingInput(current, LocalSamplingField.TEMPERATURE, ""))
        assertEquals(LocalSamplingSettings(temperature = 0.7f, topK = null, autoFillSuppressed = true), applyLocalSamplingInput(current, LocalSamplingField.TOP_K, "   "))
        assertFalse(isLocalSamplingInputInvalid(LocalSamplingField.TEMPERATURE, " "))
    }

    @Test
    fun validValuesAreWrittenForEveryField() {
        var settings = LocalSamplingSettings()
        settings = applyLocalSamplingInput(settings, LocalSamplingField.TEMPERATURE, "0.7")!!
        settings = applyLocalSamplingInput(settings, LocalSamplingField.TOP_P, "0.9")!!
        settings = applyLocalSamplingInput(settings, LocalSamplingField.TOP_K, "40")!!
        settings = applyLocalSamplingInput(settings, LocalSamplingField.REPEAT_PENALTY, "1.1")!!
        settings = applyLocalSamplingInput(settings, LocalSamplingField.MAX_TOKENS, "2048")!!
        assertEquals(
            LocalSamplingSettings(temperature = 0.7f, topP = 0.9f, topK = 40, repeatPenalty = 1.1f, maxTokens = 2048, autoFillSuppressed = true),
            settings,
        )
        assertTrue(settings.isCustomized)
    }

    @Test
    fun outOfRangeAndGarbageInputsReturnNullAndMarkError() {
        val current = LocalSamplingSettings()
        // temperature 0..2
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.TEMPERATURE, "2.1"))
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.TEMPERATURE, "-0.1"))
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.TEMPERATURE, "abc"))
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.TEMPERATURE, "NaN"))
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.TEMPERATURE, "Infinity"))
        assertTrue(isLocalSamplingInputInvalid(LocalSamplingField.TEMPERATURE, "2.1"))
        // top_p 0..1
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.TOP_P, "1.01"))
        // top_k 1..256
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.TOP_K, "0"))
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.TOP_K, "257"))
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.TOP_K, "1.5"))
        // repeat_penalty 0.5..2
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.REPEAT_PENALTY, "0.4"))
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.REPEAT_PENALTY, "2.1"))
        // max_tokens 1..32768
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.MAX_TOKENS, "0"))
        assertNull(applyLocalSamplingInput(current, LocalSamplingField.MAX_TOKENS, "32769"))
        // 非法输入不会影响其它已设置的字段
        val tuned = LocalSamplingSettings(temperature = 0.5f, topK = 40)
        assertNull(applyLocalSamplingInput(tuned, LocalSamplingField.TOP_K, "oops"))
    }

    @Test
    fun boundaryValuesAreAccepted() {
        val current = LocalSamplingSettings()
        assertEquals(2f, applyLocalSamplingInput(current, LocalSamplingField.TEMPERATURE, "2")!!.temperature)
        assertEquals(0f, applyLocalSamplingInput(current, LocalSamplingField.TEMPERATURE, "0")!!.temperature)
        assertEquals(1f, applyLocalSamplingInput(current, LocalSamplingField.TOP_P, "1")!!.topP)
        assertEquals(256, applyLocalSamplingInput(current, LocalSamplingField.TOP_K, "256")!!.topK)
        assertEquals(0.5f, applyLocalSamplingInput(current, LocalSamplingField.REPEAT_PENALTY, "0.5")!!.repeatPenalty)
        assertEquals(32_768, applyLocalSamplingInput(current, LocalSamplingField.MAX_TOKENS, "32768")!!.maxTokens)
    }
}
