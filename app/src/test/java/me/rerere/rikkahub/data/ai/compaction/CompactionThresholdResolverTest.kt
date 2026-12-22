package me.rerere.rikkahub.data.ai.compaction

import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.datastore.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactionThresholdResolverTest {
    private fun model(
        contextLength: Int = 200_000,
        thresholdTokens: Int? = null,
    ) = Model(
        contextLength = contextLength,
        compactionThresholdTokens = thresholdTokens,
    )

    private fun settings(
        thresholdTokens: Int? = null,
        legacyRatio: Float = 0.8f,
    ) = Settings(
        compactionThresholdTokens = thresholdTokens,
        autoCompressThreshold = legacyRatio,
    )

    @Test
    fun `resolution priority is model then global then legacy ratio then default`() {
        val modelFirst = CompactionThresholdResolver.resolve(
            model(thresholdTokens = 60_000),
            settings(thresholdTokens = 90_000, legacyRatio = 0.7f),
        )
        assertEquals(CompactionThresholdSource.MODEL, modelFirst.source)
        assertEquals(60_000, modelFirst.thresholdTokens)
        assertEquals(60_000, modelFirst.budget.threshold)

        val globalSecond = CompactionThresholdResolver.resolve(
            model(),
            settings(thresholdTokens = 90_000, legacyRatio = 0.7f),
        )
        assertEquals(CompactionThresholdSource.GLOBAL, globalSecond.source)
        assertEquals(90_000, globalSecond.thresholdTokens)

        val legacyThird = CompactionThresholdResolver.resolve(
            model(),
            settings(legacyRatio = 0.7f),
        )
        assertEquals(CompactionThresholdSource.LEGACY_RATIO, legacyThird.source)
        assertEquals(140_000, legacyThird.thresholdTokens)
        assertEquals(140_000, legacyThird.budget.threshold)

        val defaultLast = CompactionThresholdResolver.resolve(
            model(),
            settings(legacyRatio = Float.NaN),
        )
        assertEquals(CompactionThresholdSource.DEFAULT, defaultLast.source)
        assertEquals(160_000, defaultLast.thresholdTokens)
        assertEquals(
            160_000,
            CompactionThresholdResolver.resolve(model(), settings(legacyRatio = Float.POSITIVE_INFINITY))
                .thresholdTokens,
        )
    }

    @Test
    fun `non-positive token thresholds are ignored by priority`() {
        val global = CompactionThresholdResolver.resolve(
            model(thresholdTokens = 0),
            settings(thresholdTokens = 88_000, legacyRatio = 0.7f),
        )
        assertEquals(CompactionThresholdSource.GLOBAL, global.source)
        assertEquals(88_000, global.thresholdTokens)

        val legacy = CompactionThresholdResolver.resolve(
            model(thresholdTokens = -10),
            settings(thresholdTokens = -5, legacyRatio = 0.7f),
        )
        assertEquals(CompactionThresholdSource.LEGACY_RATIO, legacy.source)
        assertEquals(140_000, legacy.thresholdTokens)

        val default = CompactionThresholdResolver.resolve(
            model(thresholdTokens = -10),
            settings(thresholdTokens = 0, legacyRatio = -0.5f),
        )
        assertEquals(CompactionThresholdSource.DEFAULT, default.source)
        assertEquals(160_000, default.thresholdTokens)
    }

    @Test
    fun `custom thresholds are clamped to the hard limit and window headroom`() {
        val modelOver = CompactionThresholdResolver.resolve(
            model(contextLength = 200_000, thresholdTokens = 400_000),
            settings(),
        )
        assertEquals(CompactionThresholdSource.MODEL, modelOver.source)
        assertEquals(170_000, modelOver.thresholdTokens)
        assertEquals(170_000, modelOver.budget.hardLimit)
        assertEquals(30_000, modelOver.budget.headroom)
        assertEquals(32_000, modelOver.budget.retainTokens)
        assertEquals(200_000, modelOver.budget.window)
        assertFalse(CompactionBudgetCalculator.shouldCompact(169_999, modelOver.budget))
        assertTrue(CompactionBudgetCalculator.shouldCompact(170_000, modelOver.budget))
        assertTrue(CompactionBudgetCalculator.needsSnip(170_000, modelOver.budget))
        assertFalse(CompactionBudgetCalculator.needsSnip(169_999, modelOver.budget))

        val globalOver = CompactionThresholdResolver.resolve(
            model(contextLength = 100_000),
            settings(thresholdTokens = 300_000, legacyRatio = 0.7f),
        )
        assertEquals(CompactionThresholdSource.GLOBAL, globalOver.source)
        assertEquals(85_000, globalOver.thresholdTokens)
        assertEquals(85_000, globalOver.budget.hardLimit)

        val tiny = CompactionThresholdResolver.resolve(
            model(contextLength = 200_000, thresholdTokens = 1),
            settings(),
        )
        assertEquals(1, tiny.thresholdTokens)
        assertFalse(CompactionBudgetCalculator.shouldCompact(0, tiny.budget))
        assertTrue(CompactionBudgetCalculator.shouldCompact(1, tiny.budget))
        assertFalse(CompactionBudgetCalculator.needsSnip(1, tiny.budget))
        assertTrue(CompactionBudgetCalculator.needsSnip(170_000, tiny.budget))
    }

    @Test
    fun `legacy ratio fallback still works and is clamped`() {
        val legacyModel = model(contextLength = 200_000)
        val legacySettings = settings(legacyRatio = 0.7f)

        assertEquals(
            140_000,
            CompactionThresholdResolver.resolveCompactionBudget(legacyModel, legacySettings).threshold,
        )
        assertEquals(
            140_000,
            CompactionThresholdResolver.resolveThresholdTokens(legacyModel, legacySettings),
        )

        val clamped = CompactionThresholdResolver.resolve(
            model(contextLength = 200_000),
            settings(legacyRatio = 0.95f),
        )
        assertEquals(CompactionThresholdSource.LEGACY_RATIO, clamped.source)
        assertEquals(170_000, clamped.thresholdTokens)
    }

    @Test
    fun `non-positive and tiny context lengths resolve without crashing`() {
        val zero = CompactionThresholdResolver.resolve(
            model(contextLength = 0, thresholdTokens = 100_000),
            settings(),
        )
        assertEquals(200_000, zero.effectiveContextLength)
        assertEquals(200_000, zero.budget.window)
        assertEquals(100_000, zero.thresholdTokens)
        assertEquals(170_000, zero.budget.hardLimit)
        assertEquals(32_000, zero.budget.retainTokens)

        val negative = CompactionThresholdResolver.resolve(
            model(contextLength = -500),
            settings(legacyRatio = 0.7f),
        )
        assertEquals(200_000, negative.budget.window)
        assertEquals(140_000, negative.thresholdTokens)

        val tiny = CompactionThresholdResolver.resolve(
            model(contextLength = 1, thresholdTokens = 4_096),
            settings(),
        )
        assertEquals(1, tiny.budget.window)
        assertEquals(1, tiny.budget.hardLimit)
        assertEquals(1, tiny.thresholdTokens)
        assertEquals(8_192, tiny.budget.retainTokens)

        val small = CompactionThresholdResolver.resolve(
            model(contextLength = 2_048, thresholdTokens = 4_096),
            settings(),
        )
        assertEquals(1_024, small.budget.hardLimit)
        assertEquals(1_024, small.thresholdTokens)
        assertEquals(8_192, small.budget.retainTokens)
    }

    @Test
    fun `token input parses whole numbers and k m suffixes`() {
        assertEquals(272_000, CompactionThresholdInput.parseInput("272000"))
        assertEquals(272_000, CompactionThresholdInput.parseInput("272K"))
        assertEquals(272_000, CompactionThresholdInput.parseInput("272k"))
        assertEquals(272_000, CompactionThresholdInput.parseInput(" 272K "))
        assertEquals(1_000_000, CompactionThresholdInput.parseInput("1M"))
        assertEquals(1_500_000, CompactionThresholdInput.parseInput("1.5m"))
        assertEquals(2_500, CompactionThresholdInput.parseInput("2.5K"))
        assertEquals(128_000, CompactionThresholdInput.parseInput("128K"))
        assertEquals(400_000, CompactionThresholdInput.parseInput("400K"))
    }

    @Test
    fun `token input rejects empty non-positive and malformed values`() {
        val invalid = listOf(
            "",
            "   ",
            "K",
            "M",
            "0",
            "0K",
            "0.0M",
            "-5",
            "abc",
            "1.5",
            "1KK",
            "1e6",
            "272.5.5K",
            "K272",
            "0.0001K",
            "99999999999999",
        )
        invalid.forEach { raw ->
            assertNull(raw, CompactionThresholdInput.parseInput(raw))
        }
    }

    @Test
    fun `token formatting uses compact k m labels`() {
        assertEquals("128K", CompactionThresholdInput.formatTokens(128_000))
        assertEquals("200K", CompactionThresholdInput.formatTokens(200_000))
        assertEquals("272K", CompactionThresholdInput.formatTokens(272_000))
        assertEquals("400K", CompactionThresholdInput.formatTokens(400_000))
        assertEquals("1M", CompactionThresholdInput.formatTokens(1_000_000))
        assertEquals("1.5M", CompactionThresholdInput.formatTokens(1_500_000))
        assertEquals("272.5K", CompactionThresholdInput.formatTokens(272_500))
        assertEquals("512", CompactionThresholdInput.formatTokens(512))
        assertEquals("0", CompactionThresholdInput.formatTokens(0))
    }

    @Test
    fun `token input sanitizer keeps digits and a trailing k m suffix`() {
        assertEquals("272000", CompactionThresholdInput.sanitizeInput("272000"))
        assertEquals("272K", CompactionThresholdInput.sanitizeInput("272k"))
        assertEquals("1.5M", CompactionThresholdInput.sanitizeInput("1.5M"))
        assertEquals("272K", CompactionThresholdInput.sanitizeInput("abc272Kxyz"))
        assertEquals("1.25K", CompactionThresholdInput.sanitizeInput("1.2.5K"))
        assertEquals("", CompactionThresholdInput.sanitizeInput("K"))
        assertEquals("", CompactionThresholdInput.sanitizeInput("abc"))
    }
}
