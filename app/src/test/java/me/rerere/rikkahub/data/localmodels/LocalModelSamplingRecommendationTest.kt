package me.rerere.rikkahub.data.localmodels

import me.rerere.ai.provider.providers.local.LocalSamplingSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 采样推荐解析单测：GGUF general.sampling.* 优先，其次模型族官方推荐，否则 null。
 */
class LocalModelSamplingRecommendationTest {

    @Test
    fun qwen35WithoutSamplingUsesOfficialFamilyRecommendation() {
        val raw = recommendLocalSampling(metadata("qwen35"))
        assertNotNull(raw)
        val recommendation = raw!!
        assertEquals(LocalSamplingRecommendationSource.MODEL_FAMILY, recommendation.source)
        assertEquals("Qwen3.5", recommendation.familyLabel)
        val rawSettings = recommendation.settings
        assertNotNull(rawSettings)
        val settings = rawSettings!!
        assertEquals(1.0f, settings.temperature)
        assertEquals(1.0f, settings.topP)
        assertEquals(20, settings.topK)
        assertEquals(1.0f, settings.repeatPenalty)
        assertNull(settings.maxTokens)
        // 官方推荐必须落在 LocalSamplingSettings.normalized() 合法范围内，且原样保留。
        assertEquals(settings, settings.normalized())
        assertTrue(settings.normalized() == settings)
        assertEquals(1.0f, settings.normalized().repeatPenalty)
    }

    @Test
    fun qwen3AndUnknownArchitecturesHaveNoRecommendation() {
        assertNull(recommendLocalSampling(null))
        assertNull(recommendLocalSampling(GgufMetadata(version = 3)))
        assertNull(recommendLocalSampling(metadata("qwen3")))
        assertNull(recommendLocalSampling(metadata("qwen2")))
        assertNull(recommendLocalSampling(metadata("llama")))
        assertNull(recommendLocalSampling(metadata(null)))
    }

    @Test
    fun architectureMatchingIsCaseAndWhitespaceInsensitive() {
        val recommendation = recommendLocalSampling(metadata("  Qwen35 "))
        assertEquals(LocalSamplingRecommendationSource.MODEL_FAMILY, recommendation?.source)
        assertEquals(20, recommendation?.settings?.topK)
    }

    @Test
    fun ggufMetadataTakesPriorityOverFamilyRecommendation() {
        val raw = recommendLocalSampling(
            metadata(
                "qwen35",
                "temp" to 0.7f.toDouble(),
                "top_p" to 0.8f.toDouble(),
                "top_k" to 30.0,
                "penalty_repeat" to 1.1f.toDouble(),
                "min_p" to 0.05,
                "penalty_last_n" to 64.0,
            )
        )
        assertNotNull(raw)
        val recommendation = raw!!
        assertEquals(LocalSamplingRecommendationSource.GGUF_METADATA, recommendation.source)
        assertNull(recommendation.familyLabel)
        assertEquals(
            LocalSamplingSettings(
                temperature = 0.7f,
                topP = 0.8f,
                topK = 30,
                repeatPenalty = 1.1f,
            ),
            recommendation.settings,
        )
        assertNull(recommendation.settings?.maxTokens)
    }

    @Test
    fun partialGgufMetadataOnlyFillsPresentFieldsAndDoesNotMixFamilyValues() {
        val raw = recommendLocalSampling(
            metadata("qwen35", "top_k" to 20.0)
        )
        assertNotNull(raw)
        val recommendation = raw!!
        assertEquals(LocalSamplingRecommendationSource.GGUF_METADATA, recommendation.source)
        assertEquals(LocalSamplingSettings(topK = 20), recommendation.settings)
        assertNull(recommendation.settings?.temperature)
        assertNull(recommendation.settings?.topP)
        assertNull(recommendation.settings?.repeatPenalty)

        val onlyTemp = recommendLocalSampling(metadata("qwen3", "temp" to 0.5f.toDouble()))
        assertEquals(LocalSamplingRecommendationSource.GGUF_METADATA, onlyTemp?.source)
        assertEquals(LocalSamplingSettings(temperature = 0.5f), onlyTemp?.settings)
    }

    @Test
    fun invalidGgufValuesAreDroppedAndUnusableValuesFallBackToFamily() {
        // 只有越界值：映射后没有任何可用字段 → 等同于没有 GGUF 推荐，可回落到族推荐。
        val badOnly = recommendLocalSampling(
            metadata(
                "qwen35",
                "temp" to 9.0,
                "top_p" to 1.5,
                "top_k" to 0.0,
                "penalty_repeat" to 7.0,
            )
        )
        assertEquals(LocalSamplingRecommendationSource.MODEL_FAMILY, badOnly?.source)
        assertEquals(20, badOnly?.settings?.topK)
        assertNull(recommendLocalSampling(metadata("qwen3", "temp" to 9.0, "top_p" to -1.0)))

        // 部分越界：只保留合法字段，整体来源仍是 GGUF 元数据，不补族推荐值。
        val partial = recommendLocalSampling(metadata("qwen35", "temp" to 9.0, "top_k" to 20.0))
        assertEquals(LocalSamplingRecommendationSource.GGUF_METADATA, partial?.source)
        assertEquals(LocalSamplingSettings(topK = 20), partial?.settings)

        // top_k 必须是合法范围内的整数。
        assertNull(recommendLocalSampling(metadata("qwen3", "top_k" to 20.5)))
        assertNull(recommendLocalSampling(metadata("qwen3", "top_k" to 257.0)))
        assertNull(recommendLocalSampling(metadata("qwen3", "temp" to Double.NaN)))
        assertNull(recommendLocalSampling(metadata("qwen3", "top_p" to Double.POSITIVE_INFINITY)))
    }

    @Test
    fun unsupportedSamplingKeysOnlyFallBackToFamilyRecommendation() {
        // 真实 Qwen3.5 GGUF 没有任何 general.sampling.*；即使有也只支持映射的四项。
        val recommendation = recommendLocalSampling(
            metadata("qwen35", "min_p" to 0.0, "penalty_last_n" to 64.0)
        )
        assertEquals(LocalSamplingRecommendationSource.MODEL_FAMILY, recommendation?.source)
        assertEquals(1.0f, recommendation?.settings?.temperature)
        assertEquals(1.0f, recommendation?.settings?.topP)
        assertEquals(20, recommendation?.settings?.topK)
        assertEquals(1.0f, recommendation?.settings?.repeatPenalty)
        assertFalse(recommendation!!.settings!!.autoFilled)
    }

    private fun metadata(architecture: String?, vararg sampling: Pair<String, Double>): GgufMetadata {
        val scalars = LinkedHashMap<String, GgufScalar>()
        if (architecture != null) scalars["general.architecture"] = GgufScalar.Text(architecture)
        sampling.forEach { (key, value) -> scalars["general.sampling.$key"] = GgufScalar.Number(value) }
        return GgufMetadata(version = 3, scalars = scalars)
    }
}
