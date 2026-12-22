package me.rerere.rikkahub.ui.pages.setting.components

import me.rerere.ai.provider.ModelCacheWritePrice
import me.rerere.ai.provider.ModelPriceConfig
import me.rerere.ai.provider.ModelPriceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPricingDraftTest {
    @Test
    fun `default draft creates standard and long context tiers with blank prices`() {
        val draft = defaultModelPricingDraft()

        assertEquals("1.0", draft.multiplier)
        assertEquals("30", draft.fallbackTtl)
        assertEquals(listOf("30", "720"), draft.ttlColumns.map { it.minutes })
        assertEquals(
            listOf(PricingTierLabelKind.STANDARD, PricingTierLabelKind.LONG_CONTEXT),
            draft.tiers.indices.map { pricingTierLabelKind(it, draft.tiers) },
        )
        assertTrue(
            draft.tiers.all { tier ->
                tier.inputPrice.isEmpty() &&
                    tier.outputPrice.isEmpty() &&
                    tier.cacheReadPrice.isEmpty() &&
                    tier.cacheWritePrices.values.all(String::isEmpty)
            }
        )

        val config = draft.toPriceConfig()!!
        assertTrue(config.enabled)
        assertEquals("CNY", config.currency)
        assertEquals(1.0, config.multiplier, 0.0)
        assertEquals(listOf(30, 720), config.cacheWriteTtlsMinutes)
        assertEquals(30, config.fallbackCacheWriteTtlMinutes)
        assertEquals(2, config.tiers.size)
        assertEquals(200_000, config.tiers[0].maxInputTokens)
        assertNull(config.tiers[0].inputPerMillion)
        assertNull(config.tiers[0].outputPerMillion)
        assertNull(config.tiers[0].cacheReadPerMillion)
        assertTrue(config.tiers[0].cacheWritePrices.isEmpty())
        assertFalse(config.hasConfiguredPrice())
        assertNull(config.tiers[1].maxInputTokens)
    }

    @Test
    fun `adding and removing tiers keeps only the last tier unlimited`() {
        val added = defaultModelPricingDraft().addTier()

        assertEquals(listOf("200000", "400000", ""), added.tiers.map { it.maxInputTokens })
        assertEquals(
            listOf(
                PricingTierLabelKind.STANDARD,
                PricingTierLabelKind.NUMBERED,
                PricingTierLabelKind.LONG_CONTEXT,
            ),
            added.tiers.indices.map { pricingTierLabelKind(it, added.tiers) },
        )

        val addedTwice = added.addTier()
        assertEquals(listOf("200000", "400000", "600000", ""), addedTwice.tiers.map { it.maxInputTokens })

        val removedLongContext = added.removeTier(added.tiers.lastIndex)
        assertEquals(2, removedLongContext.tiers.size)
        assertEquals(listOf("200000", ""), removedLongContext.tiers.map { it.maxInputTokens })
        assertEquals(
            listOf(PricingTierLabelKind.STANDARD, PricingTierLabelKind.LONG_CONTEXT),
            removedLongContext.tiers.indices.map { pricingTierLabelKind(it, removedLongContext.tiers) },
        )

        val removedMiddle = added.removeTier(1)
        assertEquals(listOf("200000", ""), removedMiddle.tiers.map { it.maxInputTokens })
        val remainingSingle = removedMiddle.removeTier(0)
        assertEquals(1, remainingSingle.tiers.size)
        assertEquals("", remainingSingle.tiers.single().maxInputTokens)

        val single = defaultModelPricingDraft().removeTier(1)
        assertEquals(1, single.tiers.size)
        assertEquals("", single.tiers.single().maxInputTokens)
        assertEquals(single, single.removeTier(0))
    }

    @Test
    fun `adding and deleting ttl columns updates all tiers`() {
        val initial = defaultModelPricingDraft()
        val withFiveMinutes = initial.addTtlColumn()

        assertEquals(listOf("30", "720", "5"), withFiveMinutes.ttlColumns.map { it.minutes })
        assertEquals(listOf("30M", "12H", "5M"), withFiveMinutes.ttlColumns.map { formatTtlColumn(it.minutes) })
        val fiveKey = withFiveMinutes.ttlColumns.last().key
        assertTrue(withFiveMinutes.tiers.all { fiveKey in it.cacheWritePrices })

        val withOneHour = withFiveMinutes.addTtlColumn()
        assertEquals("60", withOneHour.ttlColumns.last().minutes)
        assertEquals("1H", formatTtlColumn(withOneHour.ttlColumns.last().minutes))
        val oneHourKey = withOneHour.ttlColumns.last().key
        assertTrue(withOneHour.tiers.all { oneHourKey in it.cacheWritePrices })

        val thirtyKey = withFiveMinutes.ttlColumns.first().key
        val removedFallbackColumn = withFiveMinutes.removeTtlColumn(thirtyKey)
        assertEquals(listOf("720", "5"), removedFallbackColumn.ttlColumns.map { it.minutes })
        assertEquals("720", removedFallbackColumn.fallbackTtl)
        assertTrue(removedFallbackColumn.tiers.all { thirtyKey !in it.cacheWritePrices })

        val fallbackKept = withFiveMinutes.copy(fallbackTtl = "720").removeTtlColumn(thirtyKey)
        assertEquals("720", fallbackKept.fallbackTtl)
    }

    @Test
    fun `blank differs from explicit zero price`() {
        val base = defaultModelPricingDraft()
        val ttl30 = base.ttlColumns[0].key
        val ttl720 = base.ttlColumns[1].key
        val firstTier = base.tiers[0].copy(
            inputPrice = "  ",
            outputPrice = "0",
            cacheReadPrice = "",
            cacheWritePrices = mapOf(ttl30 to "0", ttl720 to " "),
        )
        val draft = base.copy(tiers = listOf(firstTier, base.tiers[1]))

        val config = draft.toPriceConfig()!!
        val tier = config.tiers[0]
        assertNull(tier.inputPerMillion)
        assertEquals(0.0, tier.outputPerMillion!!, 0.0)
        assertNull(tier.cacheReadPerMillion)
        assertEquals(1, tier.cacheWritePrices.size)
        assertEquals(30, tier.cacheWritePrices.single().ttlMinutes)
        assertEquals(0.0, tier.cacheWritePrices.single().pricePerMillion, 0.0)
        assertTrue(config.hasConfiguredPrice())
        assertEquals(PriceInputResult.Blank, parsePriceInput("   "))
        assertEquals(PriceInputResult.Value(0.0), parsePriceInput("0"))
    }

    @Test
    fun `invalid price input is rejected without writing config`() {
        assertEquals(
            PriceInputResult.Invalid(PriceInputError.NEGATIVE),
            parsePriceInput("-0.1"),
        )
        assertEquals(
            PriceInputResult.Invalid(PriceInputError.NOT_A_NUMBER),
            parsePriceInput("abc"),
        )
        assertEquals(
            PriceInputResult.Invalid(PriceInputError.NOT_A_NUMBER),
            parsePriceInput("NaN"),
        )
        assertEquals(
            PriceInputResult.Invalid(PriceInputError.NOT_A_NUMBER),
            parsePriceInput("Infinity"),
        )
        assertEquals(
            PriceInputResult.Invalid(PriceInputError.TOO_MANY_DECIMALS),
            parsePriceInput("0.1234567"),
        )
        assertEquals(
            PriceInputResult.Invalid(PriceInputError.OUT_OF_RANGE),
            parsePriceInput("1000000.000001"),
        )
        assertEquals(PriceInputResult.Value(1_000_000.0), parsePriceInput("1000000"))
        assertEquals(PriceInputResult.Value(0.000001), parsePriceInput("0.000001"))

        val base = defaultModelPricingDraft()
        val broken = base.copy(
            tiers = base.tiers.mapIndexed { index, tier ->
                if (index == 0) {
                    tier.copy(inputPrice = "-1", outputPrice = "NaN")
                } else {
                    tier
                }
            }
        )
        val errors = validateModelPricingDraft(broken)
        assertEquals(PriceInputError.NEGATIVE, errors.tiers[0].inputPrice)
        assertEquals(PriceInputError.NOT_A_NUMBER, errors.tiers[0].outputPrice)
        assertTrue(errors.hasErrors)
        assertNull(broken.toPriceConfig())
    }

    @Test
    fun `multiplier parsing accepts decimals and suffix x`() {
        assertEquals(MultiplierInputResult.Valid(0.15), parseMultiplierInput("0.15"))
        assertEquals(MultiplierInputResult.Valid(0.15), parseMultiplierInput("0.15x"))
        assertEquals(MultiplierInputResult.Valid(1.0), parseMultiplierInput("1.0"))
        assertEquals(MultiplierInputResult.Valid(1000.0), parseMultiplierInput("1000"))
        assertEquals(MultiplierInputResult.Invalid(MultiplierInputError.BLANK), parseMultiplierInput(" "))
        assertEquals(MultiplierInputResult.Invalid(MultiplierInputError.NOT_A_NUMBER), parseMultiplierInput("NaN"))
        assertEquals(MultiplierInputResult.Invalid(MultiplierInputError.NOT_A_NUMBER), parseMultiplierInput("Infinity"))
        assertEquals(MultiplierInputResult.Invalid(MultiplierInputError.MUST_BE_POSITIVE), parseMultiplierInput("0"))
        assertEquals(MultiplierInputResult.Invalid(MultiplierInputError.MUST_BE_POSITIVE), parseMultiplierInput("-0.5"))
        assertEquals(MultiplierInputResult.Invalid(MultiplierInputError.OUT_OF_RANGE), parseMultiplierInput("1000.001"))

        val draft = defaultModelPricingDraft().copy(multiplier = "0.15x")
        assertEquals(0.15, draft.toPriceConfig()!!.multiplier, 0.0)
    }

    @Test
    fun `ttl columns reject non integer blank out of range and duplicate values`() {
        assertEquals(TtlInputResult.Valid(5), parseTtlMinutes("5"))
        assertEquals(TtlInputResult.Invalid(TtlInputError.NOT_AN_INTEGER), parseTtlMinutes("1.5"))
        assertEquals(TtlInputResult.Invalid(TtlInputError.MUST_BE_POSITIVE), parseTtlMinutes("0"))
        assertEquals(TtlInputResult.Invalid(TtlInputError.OUT_OF_RANGE), parseTtlMinutes("525601"))
        assertEquals(TtlInputResult.Invalid(TtlInputError.BLANK), parseTtlMinutes(""))

        val base = defaultModelPricingDraft()
        val duplicate = base.copy(
            ttlColumns = base.ttlColumns.mapIndexed { index, column ->
                if (index == 1) column.copy(minutes = "30") else column
            }
        )
        val errors = validateModelPricingDraft(duplicate)
        assertEquals(
            TtlInputError.DUPLICATE,
            errors.ttlColumns[duplicate.ttlColumns[1].key],
        )
        assertNull(duplicate.toPriceConfig())
    }

    @Test
    fun `tier limits require positive ordered values except the final unlimited tier`() {
        val base = defaultModelPricingDraft()
        val blankFirst = base.copy(
            tiers = base.tiers.mapIndexed { index, tier ->
                if (index == 0) tier.copy(maxInputTokens = "") else tier
            }
        )
        assertEquals(
            TierLimitError.REQUIRED,
            validateModelPricingDraft(blankFirst).tiers[0].maxInputTokens,
        )
        assertNull(blankFirst.toPriceConfig())

        val descending = base.copy(
            tiers = base.tiers.mapIndexed { index, tier ->
                if (index == 1) tier.copy(maxInputTokens = "200000") else tier
            }
        )
        assertEquals(
            TierLimitError.MUST_INCREASE,
            validateModelPricingDraft(descending).tiers[1].maxInputTokens,
        )
        assertNull(descending.toPriceConfig())

        assertEquals(
            TierLimitInputResult.Invalid(TierLimitError.NOT_AN_INTEGER),
            parseTierLimitInput("1.5", required = true),
        )
        assertEquals(
            TierLimitInputResult.Invalid(TierLimitError.MUST_BE_POSITIVE),
            parseTierLimitInput("0", required = true),
        )
        assertEquals(
            TierLimitInputResult.Invalid(TierLimitError.OUT_OF_RANGE),
            parseTierLimitInput("999999999999999999999", required = true),
        )
    }

    @Test
    fun `disabled config round trips values and preserves explicit zero`() {
        val config = ModelPriceConfig(
            enabled = false,
            multiplier = 0.15,
            cacheWriteTtlsMinutes = listOf(30, 720, 60),
            fallbackCacheWriteTtlMinutes = 720,
            tiers = listOf(
                ModelPriceTier(
                    maxInputTokens = 200_000,
                    inputPerMillion = 1.2,
                    outputPerMillion = 6.0,
                    cacheReadPerMillion = 0.06,
                    cacheWritePrices = listOf(
                        ModelCacheWritePrice(ttlMinutes = 30, pricePerMillion = 1.5),
                        ModelCacheWritePrice(ttlMinutes = 60, pricePerMillion = 2.0),
                    ),
                ),
                ModelPriceTier(
                    maxInputTokens = null,
                    inputPerMillion = 0.0,
                    outputPerMillion = 0.0,
                ),
            ),
        )

        val draft = config.toPricingDraft()
        assertFalse(draft.enabled)
        assertEquals("0.15", draft.multiplier)
        assertEquals("720", draft.fallbackTtl)
        assertEquals(listOf("30", "720", "60"), draft.ttlColumns.map { it.minutes })
        assertEquals("0", draft.tiers[1].inputPrice)
        assertEquals(config, draft.toPriceConfig())
    }
}
