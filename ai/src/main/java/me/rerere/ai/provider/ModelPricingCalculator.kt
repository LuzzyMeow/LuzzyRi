package me.rerere.ai.provider

import me.rerere.ai.core.TokenUsage
import java.math.BigDecimal
import java.math.RoundingMode

object ModelPricingCalculator {
    private val maxPricePerMillion = 1_000_000.0
    private const val MAX_MULTIPLIER = 1_000.0
    private const val MAX_TTL_MINUTES = 525_600

    fun normalize(config: ModelPriceConfig): ModelPriceConfig {
        require(config.currency.equals("CNY", ignoreCase = true)) { "Only CNY pricing is supported" }
        require(config.multiplier.isFinite() && config.multiplier > 0.0 && config.multiplier <= MAX_MULTIPLIER) {
            "Invalid price multiplier"
        }
        val cacheWriteTtls = config.cacheWriteTtlsMinutes.map(::requireValidTtl).distinct()
        config.fallbackCacheWriteTtlMinutes?.let(::requireValidTtl)

        val tiers = config.tiers
            .filter { it.maxInputTokens == null || it.maxInputTokens > 0 }
            .map { tier ->
                tier.copy(
                    inputPerMillion = normalizePrice(tier.inputPerMillion),
                    outputPerMillion = normalizePrice(tier.outputPerMillion),
                    cacheReadPerMillion = normalizePrice(tier.cacheReadPerMillion),
                    cacheWritePrices = tier.cacheWritePrices
                        .map { price ->
                            requireValidTtl(price.ttlMinutes)
                            price.copy(pricePerMillion = requireNotNull(normalizePrice(price.pricePerMillion)))
                        }
                        .distinctBy { it.ttlMinutes },
                )
            }
            .sortedWith(compareBy<ModelPriceTier> { it.maxInputTokens == null }.thenBy { it.maxInputTokens ?: 0 })
            .distinctBy { it.maxInputTokens }

        return config.copy(
            currency = "CNY",
            cacheWriteTtlsMinutes = cacheWriteTtls,
            tiers = tiers,
        )
    }

    fun calculate(config: ModelPriceConfig?, usage: TokenUsage): ModelPricingResult {
        if (config == null) return ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.NOT_CONFIGURED)
        if (!config.enabled) return ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.DISABLED)

        val normalized = runCatching { normalize(config) }.getOrElse {
            val reason = if (!config.currency.equals("CNY", ignoreCase = true)) {
                ModelPricingResult.UnpricedReason.UNSUPPORTED_CURRENCY
            } else {
                ModelPricingResult.UnpricedReason.INVALID_CONFIG
            }
            return ModelPricingResult.Unpriced(reason)
        }
        if (normalized.tiers.isEmpty()) return ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.NO_TIERS)

        val hasConfiguredPrice = normalized.tiers.any { tier ->
            tier.inputPerMillion != null ||
                tier.outputPerMillion != null ||
                tier.cacheReadPerMillion != null ||
                tier.cacheWritePrices.isNotEmpty()
        }
        if (!hasConfiguredPrice) return ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.NO_PRICES)

        val inputTokens = usage.promptTokens.toLong().coerceAtLeast(0)
        val selectedIndex = normalized.tiers.indexOfFirst { tier ->
            tier.maxInputTokens == null || inputTokens <= tier.maxInputTokens.toLong()
        }.takeIf { it >= 0 } ?: normalized.tiers.lastIndex
        val tier = normalized.tiers[selectedIndex]
        val cachedTokens = usage.cachedTokens.toLong().coerceAtLeast(0)
        val cacheWriteTokens = usage.cacheWriteTokens.toLong().coerceAtLeast(0)
        val uncachedInputTokens = (inputTokens - cachedTokens - cacheWriteTokens).coerceAtLeast(0)
        val completionTokens = usage.completionTokens.toLong().coerceAtLeast(0)
        val multiplier = BigDecimal.valueOf(normalized.multiplier)
        var totalMicroCny = BigDecimal.ZERO

        fun add(tokens: Long, pricePerMillion: Double?): Boolean {
            if (tokens == 0L) return true
            if (pricePerMillion == null) return false
            totalMicroCny = totalMicroCny.add(
                BigDecimal.valueOf(tokens)
                    .multiply(BigDecimal.valueOf(pricePerMillion))
                    .multiply(multiplier),
            )
            return true
        }

        if (!add(uncachedInputTokens, tier.inputPerMillion) ||
            !add(completionTokens, tier.outputPerMillion) ||
            !add(cachedTokens, tier.cacheReadPerMillion)
        ) {
            return ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.MISSING_PRICE)
        }

        var estimated = false
        if (cacheWriteTokens > 0) {
            var remainingTokens = cacheWriteTokens
            for ((ttlMinutes, bucketTokens) in usage.cacheWriteTtlTokens.toSortedMap()) {
                val tokens = bucketTokens.toLong().coerceAtLeast(0).coerceAtMost(remainingTokens)
                if (tokens == 0L) continue
                val resolved = resolveCacheWritePrice(tier, normalized, ttlMinutes)
                    ?: return ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.UNKNOWN_CACHE_WRITE_TTL)
                if (!add(tokens, resolved.pricePerMillion)) {
                    return ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.UNKNOWN_CACHE_WRITE_TTL)
                }
                estimated = estimated || resolved.estimated
                remainingTokens -= tokens
                if (remainingTokens == 0L) break
            }

            if (remainingTokens > 0) {
                val resolved = resolveCacheWritePrice(tier, normalized, ttlMinutes = null)
                    ?: return ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.UNKNOWN_CACHE_WRITE_TTL)
                if (!add(remainingTokens, resolved.pricePerMillion)) {
                    return ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.UNKNOWN_CACHE_WRITE_TTL)
                }
                estimated = estimated || resolved.estimated
            }
        }

        val rounded = try {
            totalMicroCny.setScale(0, RoundingMode.HALF_UP).longValueExact()
        } catch (_: ArithmeticException) {
            return ModelPricingResult.Unpriced(ModelPricingResult.UnpricedReason.AMOUNT_OVERFLOW)
        }
        return ModelPricingResult.Priced(rounded, estimated, selectedIndex)
    }

    private fun normalizePrice(price: Double?): Double? {
        if (price == null) return null
        require(price.isFinite() && price >= 0.0 && price <= maxPricePerMillion) { "Invalid model price" }
        require(BigDecimal.valueOf(price).stripTrailingZeros().scale() <= 6) { "Model price supports at most six decimals" }
        return price
    }

    private fun requireValidTtl(ttlMinutes: Int): Int {
        require(ttlMinutes in 1..MAX_TTL_MINUTES) { "Invalid cache write TTL" }
        return ttlMinutes
    }

    private fun resolveCacheWritePrice(
        tier: ModelPriceTier,
        config: ModelPriceConfig,
        ttlMinutes: Int?,
    ): ResolvedCacheWritePrice? {
        if (ttlMinutes != null) {
            tier.cacheWritePrices.firstOrNull { it.ttlMinutes == ttlMinutes }?.let {
                return ResolvedCacheWritePrice(it.pricePerMillion, estimated = false)
            }
        }

        config.fallbackCacheWriteTtlMinutes?.let { fallbackTtl ->
            tier.cacheWritePrices.firstOrNull { it.ttlMinutes == fallbackTtl }?.let {
                return ResolvedCacheWritePrice(it.pricePerMillion, estimated = true)
            }
        }

        return tier.cacheWritePrices.singleOrNull()?.let {
            ResolvedCacheWritePrice(it.pricePerMillion, estimated = true)
        }
    }

    private data class ResolvedCacheWritePrice(val pricePerMillion: Double, val estimated: Boolean)
}

sealed interface ModelPricingResult {
    data class Priced(
        val microCny: Long,
        val estimated: Boolean,
        val tierIndex: Int,
    ) : ModelPricingResult

    data class Unpriced(val reason: UnpricedReason) : ModelPricingResult

    enum class UnpricedReason {
        NOT_CONFIGURED,
        DISABLED,
        UNSUPPORTED_CURRENCY,
        INVALID_CONFIG,
        NO_TIERS,
        NO_PRICES,
        MISSING_PRICE,
        UNKNOWN_CACHE_WRITE_TTL,
        AMOUNT_OVERFLOW,
    }
}
