package me.rerere.ai.provider.providers.local

import kotlinx.serialization.json.Json
import me.rerere.ai.provider.Model
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 模型级采样参数的归一化与序列化兼容性。
 *
 * 关键不变量：**默认构造不改变任何既有行为**——所有字段为 null，表示「跟随角色设置 / 内置默认」。
 */
class LocalSamplingSettingsTest {
    @Test
    fun defaultsAreAllUnsetSoExistingBehaviourIsUnchanged() {
        val defaults = LocalSamplingSettings()
        assertNull(defaults.temperature)
        assertNull(defaults.topP)
        assertNull(defaults.topK)
        assertNull(defaults.repeatPenalty)
        assertNull(defaults.maxTokens)
        assertFalse(defaults.isCustomized)
        assertTrue(LocalSamplingSettings(temperature = 0.7f).isCustomized)
    }

    @Test
    fun normalizedKeepsValidValues() {
        val valid = LocalSamplingSettings(
            temperature = 0.7f,
            topP = 0.9f,
            topK = 40,
            repeatPenalty = 1.1f,
            maxTokens = 2048,
        )
        assertEquals(valid, valid.normalized())
    }

    @Test
    fun normalizedDropsOutOfRangeAndNonFiniteValuesBackToUnset() {
        val bad = LocalSamplingSettings(
            temperature = Float.NaN,
            topP = 1.5f,
            topK = 0,
            repeatPenalty = 3f,
            maxTokens = 0,
        )
        val normalized = bad.normalized()
        assertNull(normalized.temperature)
        assertNull(normalized.topP)
        assertNull(normalized.topK)
        assertNull(normalized.repeatPenalty)
        assertNull(normalized.maxTokens)
    }

    @Test
    fun normalizedAcceptsRangeBoundaries() {
        val edges = LocalSamplingSettings(
            temperature = 2f,
            topP = 0f,
            topK = 256,
            repeatPenalty = 0.5f,
            maxTokens = 32_768,
        )
        assertEquals(edges, edges.normalized())
    }

    @Test
    fun modelSerializationRoundTripsSamplingAndKeepsOldJsonReadable() {
        val json = Json { ignoreUnknownKeys = true }
        val model = Model(
            modelId = "qwen",
            localSampling = LocalSamplingSettings(temperature = 0.6f, topK = 24, repeatPenalty = 1.1f),
        )
        val encoded = json.encodeToString(Model.serializer(), model)
        assertTrue(encoded.contains("\"localSampling\""))
        val decoded = json.decodeFromString(Model.serializer(), encoded)
        assertEquals(model.localSampling, decoded.localSampling)

        // 旧设置里没有 localSampling 字段：必须能读出来并回落到「全部未设置」。
        val legacy = """{"modelId":"qwen","displayName":"Qwen"}"""
        val fromLegacy = json.decodeFromString(Model.serializer(), legacy)
        assertEquals(LocalSamplingSettings(), fromLegacy.localSampling)
    }
}
