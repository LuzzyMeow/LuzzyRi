package me.rerere.rikkahub.ui.pages.setting

import kotlinx.serialization.json.Json
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.providers.local.LocalSamplingSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自动填入 ≠ 用户自定义：自动值可刷新/在恢复默认后重新识别，但任何手动编辑都必须脱离自动状态。
 */
class LocalSamplingAutoFilledTest {
    private val recommended = LocalSamplingSettings(
        temperature = 1.0f,
        topP = 1.0f,
        topK = 20,
        repeatPenalty = 1.0f,
        autoFilled = true,
    )

    @Test
    fun autoFilledValuesAreNotCustomized() {
        assertTrue(recommended.isAutoFilled)
        assertFalse(recommended.isCustomized)
        assertTrue(recommended.hasAnyValue)
        assertEquals(recommended, recommended.normalized())
        assertTrue(recommended.normalized().isAutoFilled)

        assertFalse(LocalSamplingSettings().isAutoFilled)
        assertFalse(LocalSamplingSettings().isCustomized)
        assertTrue(LocalSamplingSettings(temperature = 1.0f).isCustomized)
        assertFalse(LocalSamplingSettings(temperature = 1.0f).isAutoFilled)
    }

    @Test
    fun manualEditClearsAutoFilledAndKeepsOtherRecommendedValues() {
        val edited = applyLocalSamplingInput(recommended, LocalSamplingField.TEMPERATURE, "0.8")
        assertEquals(
            LocalSamplingSettings(
                temperature = 0.8f,
                topP = 1.0f,
                topK = 20,
                repeatPenalty = 1.0f,
                autoFilled = false,
                autoFillSuppressed = true,
            ),
            edited,
        )
        val editedValue = edited!!
        assertTrue(editedValue.isCustomized)
        assertFalse(editedValue.isAutoFilled)

        val cleared = applyLocalSamplingInput(recommended, LocalSamplingField.TOP_K, "")
        val clearedValue = cleared!!
        assertFalse(clearedValue.autoFilled)
        assertTrue(clearedValue.autoFillSuppressed)
        assertNull(clearedValue.topK)
        assertTrue(clearedValue.isCustomized)

        val invalid = applyLocalSamplingInput(recommended, LocalSamplingField.TOP_K, "abc")
        assertNull(invalid)
    }

    @Test
    fun resetIsEmptyNotAutoFilledAndEligibleForRecognitionAgain() {
        val reset = LocalSamplingSettings()
        assertFalse(reset.isCustomized)
        assertFalse(reset.isAutoFilled)
        assertFalse(reset.hasAnyValue)
    }

    @Test
    fun normalizedDropsAutoFilledFlagWhenAllValuesBecomeInvalid() {
        val allBad = LocalSamplingSettings(temperature = Float.NaN, topK = 0, autoFilled = true).normalized()
        assertFalse(allBad.isAutoFilled)
        assertFalse(allBad.isCustomized)
        assertFalse(allBad.autoFilled)
        assertFalse(allBad.hasAnyValue)

        val partlyBad = LocalSamplingSettings(temperature = 9f, topK = 20, autoFilled = true).normalized()
        assertTrue(partlyBad.isAutoFilled)
        assertNull(partlyBad.temperature)
        assertEquals(20, partlyBad.topK)
    }

    @Test
    fun autoFilledFlagRoundTripsThroughModelSerializationAndDefaultsFalseForLegacyJson() {
        val json = Json { ignoreUnknownKeys = true }
        val model = Model(modelId = "qwen3.5-0.8b-gguf", localSampling = recommended)
        val encoded = json.encodeToString(Model.serializer(), model)
        val decoded = json.decodeFromString(Model.serializer(), encoded)
        assertEquals(recommended, decoded.localSampling)
        assertTrue(decoded.localSampling.isAutoFilled)

        val legacy = """{"modelId":"qwen","localSampling":{"temperature":0.7,"topK":40}}"""
        val fromLegacy = json.decodeFromString(Model.serializer(), legacy)
        assertFalse(fromLegacy.localSampling.autoFilled)
        assertTrue(fromLegacy.localSampling.isCustomized)
        assertFalse(fromLegacy.localSampling.isAutoFilled)
    }
}
