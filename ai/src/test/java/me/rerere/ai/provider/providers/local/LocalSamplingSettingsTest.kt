package me.rerere.ai.provider.providers.local

import kotlinx.serialization.json.Json
import me.rerere.ai.provider.Model
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSamplingSettingsTest {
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
