package me.rerere.ai.provider

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.ai.core.TokenUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPricingCalculatorTest {
    private fun config(
        vararg tiers: ModelPriceTier,
        multiplier: Double = 1.0,
        fallbackTtl: Int? = 30,
    ) = ModelPriceConfig(
        multiplier = multiplier,
        fallbackCacheWriteTtlMinutes = fallbackTtl,
        tiers = tiers.toList(),
    )

    @Test
    fun inputThresholdIsInclusiveAndSelectsFirstMatchingTier() {
        val config = config(
            ModelPriceTier(maxInputTokens = 200_000, inputPerMillion = 1.0),
            ModelPriceTier(inputPerMillion = 2.0),
        )

        assertEquals(
            ModelPricingResult.Priced(200_000, estimated = false, tierIndex = 0),
            ModelPricingCalculator.calculate(config, TokenUsage(promptTokens = 200_000)),
        )
        assertEquals(
            ModelPricingResult.Priced(400_002, estimated = false, tierIndex = 1),
            ModelPricingCalculator.calculate(config, TokenUsage(promptTokens = 200_001)),
        )
    }

    @Test
    fun normalizationSortsTiersAndOverCapInputUsesLastBoundedTier() {
        val unsorted = config(
            ModelPriceTier(maxInputTokens = 400_000, inputPerMillion = 4.0),
            ModelPriceTier(maxInputTokens = 200_000, inputPerMillion = 2.0),
        )

        assertEquals(
            ModelPricingResult.Priced(2_400_012, estimated = false, tierIndex = 1),
            ModelPricingCalculator.calculate(unsorted, TokenUsage(promptTokens = 600_003)),
        )
    }

    @Test
    fun fiveUsageCategoriesCalculateDocumentedMicroCnyExample() {
        val config = config(
            ModelPriceTier(
                inputPerMillion = 1.2,
                outputPerMillion = 6.0,
                cacheReadPerMillion = 0.06,
                cacheWritePrices = listOf(
                    ModelCacheWritePrice(ttlMinutes = 30, pricePerMillion = 1.5),
                    ModelCacheWritePrice(ttlMinutes = 720, pricePerMillion = 2.0),
                ),
            ),
        )
        val usage = TokenUsage(
            promptTokens = 100_000,
            completionTokens = 5_000,
            cachedTokens = 20_000,
            cacheWriteTokens = 10_000,
            cacheWriteTtlTokens = mapOf(30 to 10_000),
        )

        assertEquals(
            ModelPricingResult.Priced(130_200, estimated = false, tierIndex = 0),
            ModelPricingCalculator.calculate(config, usage),
        )
    }

    @Test
    fun explicitZeroIsPricedWhileMissingRequiredPriceIsUnpriced() {
        val free = config(ModelPriceTier(inputPerMillion = 0.0))
        val missing = config(ModelPriceTier(inputPerMillion = null))
        val missingInputPrice = config(ModelPriceTier(inputPerMillion = null, outputPerMillion = 2.0))

        assertEquals(
            ModelPricingResult.Priced(0, estimated = false, tierIndex = 0),
            ModelPricingCalculator.calculate(free, TokenUsage(promptTokens = 1)),
        )
        assertEquals(
            ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.NO_PRICES),
            ModelPricingCalculator.calculate(missing, TokenUsage(promptTokens = 1)),
        )
        assertEquals(
            ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.MISSING_PRICE),
            ModelPricingCalculator.calculate(missingInputPrice, TokenUsage(promptTokens = 1)),
        )
    }

    @Test
    fun multiplierAppliesBeforeHalfUpRounding() {
        val usage = TokenUsage(promptTokens = 10)
        val base = ModelPriceTier(inputPerMillion = 1.0)

        assertEquals(
            ModelPricingResult.Priced(2, estimated = false, tierIndex = 0),
            ModelPricingCalculator.calculate(config(base, multiplier = 0.15), usage),
        )
        assertEquals(
            ModelPricingResult.Priced(10, estimated = false, tierIndex = 0),
            ModelPricingCalculator.calculate(config(base), usage),
        )
    }

    @Test
    fun largeTokenAndPriceProductsUseBigDecimalWithoutOverflow() {
        assertEquals(
            ModelPricingResult.Priced(2_147_483_647_000_000L, estimated = false, tierIndex = 0),
            ModelPricingCalculator.calculate(
                config(ModelPriceTier(inputPerMillion = 1_000_000.0)),
                TokenUsage(promptTokens = Int.MAX_VALUE),
            ),
        )
    }

    @Test
    fun exactCacheWriteTtlPricesAreNotEstimated() {
        val config = config(
            ModelPriceTier(
                cacheWritePrices = listOf(
                    ModelCacheWritePrice(ttlMinutes = 30, pricePerMillion = 2.0),
                    ModelCacheWritePrice(ttlMinutes = 720, pricePerMillion = 4.0),
                ),
            ),
        )

        assertEquals(
            ModelPricingResult.Priced(200, estimated = false, tierIndex = 0),
            ModelPricingCalculator.calculate(
                config,
                TokenUsage(promptTokens = 100, cacheWriteTokens = 100, cacheWriteTtlTokens = mapOf(30 to 100)),
            ),
        )
    }

    @Test
    fun fallbackAndUniqueCacheWriteTtlPricesAreEstimated() {
        val twoPrices = config(
            ModelPriceTier(
                cacheWritePrices = listOf(
                    ModelCacheWritePrice(ttlMinutes = 30, pricePerMillion = 2.0),
                    ModelCacheWritePrice(ttlMinutes = 720, pricePerMillion = 4.0),
                ),
            ),
        )
        val usage = TokenUsage(
            promptTokens = 100,
            cacheWriteTokens = 100,
            cacheWriteTtlTokens = mapOf(5 to 100),
        )
        val onePriceNoFallback = config(
            ModelPriceTier(cacheWritePrices = listOf(ModelCacheWritePrice(ttlMinutes = 60, pricePerMillion = 3.0))),
            fallbackTtl = null,
        )

        assertEquals(
            ModelPricingResult.Priced(200, estimated = true, tierIndex = 0),
            ModelPricingCalculator.calculate(twoPrices, usage),
        )
        assertEquals(
            ModelPricingResult.Priced(300, estimated = true, tierIndex = 0),
            ModelPricingCalculator.calculate(onePriceNoFallback, usage),
        )
    }

    @Test
    fun unknownCacheWriteTtlWithoutFallbackOrUniquePriceIsUnpriced() {
        val config = config(
            ModelPriceTier(
                cacheWritePrices = listOf(
                    ModelCacheWritePrice(ttlMinutes = 30, pricePerMillion = 2.0),
                    ModelCacheWritePrice(ttlMinutes = 720, pricePerMillion = 4.0),
                ),
            ),
            fallbackTtl = null,
        )

        assertEquals(
            ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.UNKNOWN_CACHE_WRITE_TTL),
            ModelPricingCalculator.calculate(config, TokenUsage(promptTokens = 100, cacheWriteTokens = 100)),
        )
    }

    @Test
    fun remainingUnbucketedCacheWriteTokensUseFallbackAndMarkEstimate() {
        val config = config(
            ModelPriceTier(
                cacheWritePrices = listOf(
                    ModelCacheWritePrice(ttlMinutes = 30, pricePerMillion = 2.0),
                    ModelCacheWritePrice(ttlMinutes = 720, pricePerMillion = 4.0),
                ),
            ),
        )

        assertEquals(
            ModelPricingResult.Priced(200, estimated = true, tierIndex = 0),
            ModelPricingCalculator.calculate(
                config,
                TokenUsage(promptTokens = 100, cacheWriteTokens = 100, cacheWriteTtlTokens = mapOf(30 to 60)),
            ),
        )
    }

    @Test
    fun missingConfigDisabledConfigAndUnsupportedCurrencyHaveDistinctStates() {
        assertEquals(
            ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.NOT_CONFIGURED),
            ModelPricingCalculator.calculate(null, TokenUsage(promptTokens = 1)),
        )
        assertEquals(
            ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.DISABLED),
            ModelPricingCalculator.calculate(
                ModelPriceConfig(enabled = false, tiers = listOf(ModelPriceTier(inputPerMillion = 1.0))),
                TokenUsage(promptTokens = 1),
            ),
        )
        assertEquals(
            ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.UNSUPPORTED_CURRENCY),
            ModelPricingCalculator.calculate(
                ModelPriceConfig(currency = "USD", tiers = listOf(ModelPriceTier(inputPerMillion = 1.0))),
                TokenUsage(promptTokens = 1),
            ),
        )
    }

    @Test
    fun invalidPricesAndTtlsAreRejectedByCalculator() {
        val invalidConfigs = listOf(
            config(ModelPriceTier(inputPerMillion = -0.1)),
            config(ModelPriceTier(inputPerMillion = Double.NaN)),
            config(ModelPriceTier(inputPerMillion = Double.POSITIVE_INFINITY)),
            config(ModelPriceTier(inputPerMillion = 1_000_001.0)),
            config(ModelPriceTier(inputPerMillion = 0.0000001)),
            config(ModelPriceTier(cacheWritePrices = listOf(ModelCacheWritePrice(ttlMinutes = 0, pricePerMillion = 1.0)))),
        )

        invalidConfigs.forEach { config ->
            val result = ModelPricingCalculator.calculate(config, TokenUsage(promptTokens = 1, cacheWriteTokens = 1))
            assertTrue(result is ModelPricingResult.Unpriced)
            assertEquals(ModelPricingResult.UnpricedReason.INVALID_CONFIG, (result as ModelPricingResult.Unpriced).reason)
        }
    }

    @Test
    fun cacheWriteBucketsAreCappedAtReportedTotal() {
        val config = config(
            ModelPriceTier(
                cacheWritePrices = listOf(ModelCacheWritePrice(ttlMinutes = 30, pricePerMillion = 2.0)),
            ),
        )

        assertEquals(
            ModelPricingResult.Priced(200, estimated = false, tierIndex = 0),
            ModelPricingCalculator.calculate(
                config,
                TokenUsage(promptTokens = 100, cacheWriteTokens = 100, cacheWriteTtlTokens = mapOf(30 to 200)),
            ),
        )
    }

    @Test
    fun invalidMultiplierValuesAreRejected() {
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, 1_001.0).forEach { multiplier ->
            val result = ModelPricingCalculator.calculate(
                config(ModelPriceTier(inputPerMillion = 1.0), multiplier = multiplier),
                TokenUsage(promptTokens = 1),
            )
            assertTrue(result is ModelPricingResult.Unpriced)
            assertEquals(ModelPricingResult.UnpricedReason.INVALID_CONFIG, (result as ModelPricingResult.Unpriced).reason)
        }
    }

    @Test
    fun oldModelJsonDecodesWithoutPriceConfigAndNewConfigRoundTrips() {
        val json = Json { encodeDefaults = true }
        val oldModel = json.decodeFromString<Model>("""{"modelId":"old-model"}""")
        val model = Model(
            modelId = "priced-model",
            priceConfig = config(ModelPriceTier(inputPerMillion = 0.25)),
        )

        assertEquals(null, oldModel.priceConfig)
        assertEquals(model, json.decodeFromString<Model>(json.encodeToString(model)))
    }
}
