package me.rerere.rikkahub.ui.pages.setting.components

import me.rerere.ai.provider.ModelCacheWritePrice
import me.rerere.ai.provider.ModelPriceConfig
import me.rerere.ai.provider.ModelPriceTier
import java.math.BigDecimal

internal const val MODEL_PRICING_STANDARD_INPUT_LIMIT = 200_000
internal const val MODEL_PRICING_NEXT_TIER_STEP = 200_000
internal const val MODEL_PRICING_MAX_MULTIPLIER = 1_000.0
internal const val MODEL_PRICING_MAX_PRICE_PER_MILLION = 1_000_000.0
internal const val MODEL_PRICING_MAX_DECIMALS = 6
internal const val MODEL_PRICING_MAX_TTL_MINUTES = 525_600

private val SuggestedCacheWriteTtls = listOf(5, 60, 120, 1440, 10_080, 43_200)

internal data class PricingTtlDraft(
    val key: Long,
    val minutes: String,
)

internal data class PricingTierDraft(
    val key: Long,
    val maxInputTokens: String,
    val inputPrice: String,
    val outputPrice: String,
    val cacheReadPrice: String,
    val cacheWritePrices: Map<Long, String>,
)

internal data class ModelPricingDraft(
    val enabled: Boolean,
    val multiplier: String,
    val fallbackTtl: String,
    val ttlColumns: List<PricingTtlDraft>,
    val tiers: List<PricingTierDraft>,
    val nextKey: Long,
)

internal enum class PriceInputError {
    NOT_A_NUMBER,
    NEGATIVE,
    TOO_MANY_DECIMALS,
    OUT_OF_RANGE,
}

internal sealed interface PriceInputResult {
    data object Blank : PriceInputResult
    data class Value(val amount: Double) : PriceInputResult
    data class Invalid(val error: PriceInputError) : PriceInputResult
}

internal enum class MultiplierInputError {
    BLANK,
    NOT_A_NUMBER,
    MUST_BE_POSITIVE,
    OUT_OF_RANGE,
}

internal sealed interface MultiplierInputResult {
    data class Valid(val value: Double) : MultiplierInputResult
    data class Invalid(val error: MultiplierInputError) : MultiplierInputResult
}

internal enum class TtlInputError {
    BLANK,
    NOT_AN_INTEGER,
    MUST_BE_POSITIVE,
    OUT_OF_RANGE,
    DUPLICATE,
}

internal sealed interface TtlInputResult {
    data class Valid(val minutes: Int) : TtlInputResult
    data class Invalid(val error: TtlInputError) : TtlInputResult
}

internal enum class TierLimitError {
    REQUIRED,
    NOT_AN_INTEGER,
    MUST_BE_POSITIVE,
    OUT_OF_RANGE,
    MUST_INCREASE,
}

internal sealed interface TierLimitInputResult {
    data object Blank : TierLimitInputResult
    data class Valid(val tokens: Int) : TierLimitInputResult
    data class Invalid(val error: TierLimitError) : TierLimitInputResult
}

internal enum class PricingTierLabelKind {
    STANDARD,
    LONG_CONTEXT,
    NUMBERED,
}

internal data class PricingTierErrors(
    val maxInputTokens: TierLimitError? = null,
    val inputPrice: PriceInputError? = null,
    val outputPrice: PriceInputError? = null,
    val cacheReadPrice: PriceInputError? = null,
    val cacheWritePrices: Map<Long, PriceInputError> = emptyMap(),
) {
    val hasErrors: Boolean
        get() = maxInputTokens != null ||
            inputPrice != null ||
            outputPrice != null ||
            cacheReadPrice != null ||
            cacheWritePrices.isNotEmpty()
}

internal data class ModelPricingErrors(
    val multiplier: MultiplierInputError? = null,
    val fallbackTtl: TtlInputError? = null,
    val ttlColumns: Map<Long, TtlInputError> = emptyMap(),
    val tiers: List<PricingTierErrors> = emptyList(),
) {
    val hasErrors: Boolean
        get() = multiplier != null ||
            fallbackTtl != null ||
            ttlColumns.isNotEmpty() ||
            tiers.any { it.hasErrors }
}

internal fun parsePriceInput(raw: String): PriceInputResult {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return PriceInputResult.Blank
    if (trimmed.startsWith("-")) return PriceInputResult.Invalid(PriceInputError.NEGATIVE)
    val decimal = trimmed.toBigDecimalOrNull()
        ?: return PriceInputResult.Invalid(PriceInputError.NOT_A_NUMBER)
    if (decimal.signum() < 0) return PriceInputResult.Invalid(PriceInputError.NEGATIVE)
    if (decimal > BigDecimal.valueOf(MODEL_PRICING_MAX_PRICE_PER_MILLION)) {
        return PriceInputResult.Invalid(PriceInputError.OUT_OF_RANGE)
    }
    if (decimal.stripTrailingZeros().scale() > MODEL_PRICING_MAX_DECIMALS) {
        return PriceInputResult.Invalid(PriceInputError.TOO_MANY_DECIMALS)
    }
    val amount = decimal.toDouble()
    if (!amount.isFinite()) return PriceInputResult.Invalid(PriceInputError.OUT_OF_RANGE)
    return PriceInputResult.Value(amount)
}

internal fun parseMultiplierInput(raw: String): MultiplierInputResult {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return MultiplierInputResult.Invalid(MultiplierInputError.BLANK)
    val numericText = if (trimmed.length > 1 && (trimmed.endsWith("x") || trimmed.endsWith("X"))) {
        trimmed.dropLast(1).trim()
    } else {
        trimmed
    }
    if (numericText.isEmpty()) return MultiplierInputResult.Invalid(MultiplierInputError.NOT_A_NUMBER)
    val decimal = numericText.toBigDecimalOrNull()
        ?: return MultiplierInputResult.Invalid(MultiplierInputError.NOT_A_NUMBER)
    if (decimal.signum() <= 0) {
        return MultiplierInputResult.Invalid(MultiplierInputError.MUST_BE_POSITIVE)
    }
    if (decimal > BigDecimal.valueOf(MODEL_PRICING_MAX_MULTIPLIER)) {
        return MultiplierInputResult.Invalid(MultiplierInputError.OUT_OF_RANGE)
    }
    val value = decimal.toDouble()
    if (!value.isFinite() || value <= 0.0) {
        return MultiplierInputResult.Invalid(MultiplierInputError.OUT_OF_RANGE)
    }
    return MultiplierInputResult.Valid(value)
}

internal fun parseTtlMinutes(raw: String): TtlInputResult {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return TtlInputResult.Invalid(TtlInputError.BLANK)
    val digits = if (trimmed.startsWith("+") || trimmed.startsWith("-")) trimmed.drop(1) else trimmed
    if (digits.isEmpty() || !digits.all(Char::isDigit)) {
        return TtlInputResult.Invalid(TtlInputError.NOT_AN_INTEGER)
    }
    val value = trimmed.toLongOrNull() ?: return TtlInputResult.Invalid(TtlInputError.OUT_OF_RANGE)
    if (value <= 0L) return TtlInputResult.Invalid(TtlInputError.MUST_BE_POSITIVE)
    if (value > MODEL_PRICING_MAX_TTL_MINUTES) {
        return TtlInputResult.Invalid(TtlInputError.OUT_OF_RANGE)
    }
    return TtlInputResult.Valid(value.toInt())
}

internal fun parseTierLimitInput(raw: String, required: Boolean): TierLimitInputResult {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
        return if (required) {
            TierLimitInputResult.Invalid(TierLimitError.REQUIRED)
        } else {
            TierLimitInputResult.Blank
        }
    }
    val digits = if (trimmed.startsWith("+") || trimmed.startsWith("-")) trimmed.drop(1) else trimmed
    if (digits.isEmpty() || !digits.all(Char::isDigit)) {
        return TierLimitInputResult.Invalid(TierLimitError.NOT_AN_INTEGER)
    }
    val value = trimmed.toLongOrNull() ?: return TierLimitInputResult.Invalid(TierLimitError.OUT_OF_RANGE)
    if (value <= 0L) return TierLimitInputResult.Invalid(TierLimitError.MUST_BE_POSITIVE)
    if (value > Int.MAX_VALUE.toLong()) return TierLimitInputResult.Invalid(TierLimitError.OUT_OF_RANGE)
    return TierLimitInputResult.Valid(value.toInt())
}

internal fun formatPriceValue(value: Double?): String {
    if (value == null) return ""
    if (!value.isFinite()) return value.toString()
    if (value == 0.0) return "0"
    return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
}

internal fun formatMultiplierValue(value: Double): String {
    if (!value.isFinite()) return value.toString()
    if (value == 0.0) return "0.0"
    val plain = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
    return if ('.' in plain) plain else "$plain.0"
}

internal fun formatTtlMinutes(minutes: Int): String =
    if (minutes > 0 && minutes % 60 == 0) "${minutes / 60}H" else "${minutes}M"

internal fun formatTtlColumn(raw: String): String =
    (parseTtlMinutes(raw) as? TtlInputResult.Valid)?.minutes?.let(::formatTtlMinutes)
        ?: raw.trim().ifEmpty { "—" }

internal fun pricingTierLabelKind(index: Int, tiers: List<PricingTierDraft>): PricingTierLabelKind = when {
    index == 0 -> PricingTierLabelKind.STANDARD
    index == tiers.lastIndex && tiers.getOrNull(index)?.maxInputTokens?.isBlank() == true ->
        PricingTierLabelKind.LONG_CONTEXT

    else -> PricingTierLabelKind.NUMBERED
}

internal fun defaultModelPricingDraft(enabled: Boolean = true): ModelPricingDraft {
    val ttl30 = PricingTtlDraft(key = 1L, minutes = "30")
    val ttl720 = PricingTtlDraft(key = 2L, minutes = "720")
    val ttlKeys = listOf(ttl30.key, ttl720.key)
    return ModelPricingDraft(
        enabled = enabled,
        multiplier = formatMultiplierValue(1.0),
        fallbackTtl = "30",
        ttlColumns = listOf(ttl30, ttl720),
        tiers = listOf(
            PricingTierDraft(
                key = 3L,
                maxInputTokens = MODEL_PRICING_STANDARD_INPUT_LIMIT.toString(),
                inputPrice = "",
                outputPrice = "",
                cacheReadPrice = "",
                cacheWritePrices = ttlKeys.associateWith { "" },
            ),
            PricingTierDraft(
                key = 4L,
                maxInputTokens = "",
                inputPrice = "",
                outputPrice = "",
                cacheReadPrice = "",
                cacheWritePrices = ttlKeys.associateWith { "" },
            ),
        ),
        nextKey = 5L,
    )
}

internal fun ModelPriceConfig.toPricingDraft(): ModelPricingDraft {
    var nextKey = 1L
    fun allocateKey(): Long = nextKey++

    val ttlValues = LinkedHashSet<Int>()
    cacheWriteTtlsMinutes.forEach { ttlValues += it }
    tiers.forEach { tier -> tier.cacheWritePrices.forEach { ttlValues += it.ttlMinutes } }
    val ttlColumns = ttlValues.map { minutes -> PricingTtlDraft(allocateKey(), minutes.toString()) }

    val tierDrafts = tiers.map { tier ->
        val cacheWriteByTtl = LinkedHashMap<Int, Double>()
        tier.cacheWritePrices.forEach { cacheWriteByTtl.putIfAbsent(it.ttlMinutes, it.pricePerMillion) }
        val cacheWritePrices = ttlColumns.associate { column ->
            column.key to formatPriceValue(
                column.minutes.toIntOrNull()?.let(cacheWriteByTtl::get)
            )
        }
        PricingTierDraft(
            key = allocateKey(),
            maxInputTokens = tier.maxInputTokens?.toString().orEmpty(),
            inputPrice = formatPriceValue(tier.inputPerMillion),
            outputPrice = formatPriceValue(tier.outputPerMillion),
            cacheReadPrice = formatPriceValue(tier.cacheReadPerMillion),
            cacheWritePrices = cacheWritePrices,
        )
    }

    return ModelPricingDraft(
        enabled = enabled,
        multiplier = formatMultiplierValue(multiplier),
        fallbackTtl = fallbackCacheWriteTtlMinutes?.toString().orEmpty(),
        ttlColumns = ttlColumns,
        tiers = tierDrafts,
        nextKey = nextKey,
    )
}

internal fun validateModelPricingDraft(draft: ModelPricingDraft): ModelPricingErrors {
    val multiplierError = (parseMultiplierInput(draft.multiplier) as? MultiplierInputResult.Invalid)?.error
    val fallbackError = if (draft.fallbackTtl.isBlank()) {
        null
    } else {
        (parseTtlMinutes(draft.fallbackTtl) as? TtlInputResult.Invalid)?.error
    }

    val ttlErrors = linkedMapOf<Long, TtlInputError>()
    val seenTtls = hashSetOf<Int>()
    draft.ttlColumns.forEach { column ->
        when (val result = parseTtlMinutes(column.minutes)) {
            is TtlInputResult.Invalid -> ttlErrors[column.key] = result.error
            is TtlInputResult.Valid -> if (!seenTtls.add(result.minutes)) {
                ttlErrors[column.key] = TtlInputError.DUPLICATE
            }
        }
    }

    var previousLimit: Long? = null
    var previousLimitInvalid = false
    val tierErrors = draft.tiers.mapIndexed { index, tier ->
        val requiredLimit = index != draft.tiers.lastIndex
        val limitError = when (val result = parseTierLimitInput(tier.maxInputTokens, requiredLimit)) {
            is TierLimitInputResult.Invalid -> result.error
            is TierLimitInputResult.Valid -> {
                val tokens = result.tokens.toLong()
                val error = if (!previousLimitInvalid && previousLimit != null && tokens <= previousLimit) {
                    TierLimitError.MUST_INCREASE
                } else {
                    null
                }
                if (error == null) previousLimit = tokens
                error
            }

            TierLimitInputResult.Blank -> null
        }
        previousLimitInvalid = limitError != null

        val cacheWriteErrors = draft.ttlColumns.mapNotNull { column ->
            val raw = tier.cacheWritePrices[column.key].orEmpty()
            val error = (parsePriceInput(raw) as? PriceInputResult.Invalid)?.error
            error?.let { column.key to it }
        }.toMap()

        PricingTierErrors(
            maxInputTokens = limitError,
            inputPrice = (parsePriceInput(tier.inputPrice) as? PriceInputResult.Invalid)?.error,
            outputPrice = (parsePriceInput(tier.outputPrice) as? PriceInputResult.Invalid)?.error,
            cacheReadPrice = (parsePriceInput(tier.cacheReadPrice) as? PriceInputResult.Invalid)?.error,
            cacheWritePrices = cacheWriteErrors,
        )
    }

    return ModelPricingErrors(
        multiplier = multiplierError,
        fallbackTtl = fallbackError,
        ttlColumns = ttlErrors,
        tiers = tierErrors,
    )
}

internal fun ModelPricingDraft.toPriceConfig(): ModelPriceConfig? {
    if (validateModelPricingDraft(this).hasErrors) return null

    val ttlValues = ttlColumns.associate { column ->
        column.key to (parseTtlMinutes(column.minutes) as TtlInputResult.Valid).minutes
    }
    val fallbackTtlMinutes = if (fallbackTtl.isBlank()) {
        null
    } else {
        (parseTtlMinutes(fallbackTtl) as TtlInputResult.Valid).minutes
    }
    val parsedMultiplier = (parseMultiplierInput(multiplier) as MultiplierInputResult.Valid).value

    return ModelPriceConfig(
        enabled = enabled,
        currency = "CNY",
        multiplier = parsedMultiplier,
        cacheWriteTtlsMinutes = ttlColumns.map { ttlValues.getValue(it.key) },
        fallbackCacheWriteTtlMinutes = fallbackTtlMinutes,
        tiers = tiers.mapIndexed { index, tier ->
            val limit = parseTierLimitInput(tier.maxInputTokens, required = index != tiers.lastIndex)
            ModelPriceTier(
                maxInputTokens = (limit as? TierLimitInputResult.Valid)?.tokens,
                inputPerMillion = (parsePriceInput(tier.inputPrice) as? PriceInputResult.Value)?.amount,
                outputPerMillion = (parsePriceInput(tier.outputPrice) as? PriceInputResult.Value)?.amount,
                cacheReadPerMillion = (parsePriceInput(tier.cacheReadPrice) as? PriceInputResult.Value)?.amount,
                cacheWritePrices = ttlColumns.mapNotNull { column ->
                    val price = parsePriceInput(tier.cacheWritePrices[column.key].orEmpty())
                    if (price is PriceInputResult.Value) {
                        ModelCacheWritePrice(
                            ttlMinutes = ttlValues.getValue(column.key),
                            pricePerMillion = price.amount,
                        )
                    } else {
                        null
                    }
                },
            )
        },
    )
}

internal fun ModelPriceConfig.hasConfiguredPrice(): Boolean = tiers.any { tier ->
    tier.inputPerMillion != null ||
        tier.outputPerMillion != null ||
        tier.cacheReadPerMillion != null ||
        tier.cacheWritePrices.isNotEmpty()
}

internal fun ModelPricingDraft.addTier(): ModelPricingDraft {
    val ttlKeys = ttlColumns.map { it.key }

    fun newTier(key: Long, maxInputTokens: String) = PricingTierDraft(
        key = key,
        maxInputTokens = maxInputTokens,
        inputPrice = "",
        outputPrice = "",
        cacheReadPrice = "",
        cacheWritePrices = ttlKeys.associateWith { "" },
    )

    if (tiers.isEmpty()) {
        return copy(
            tiers = listOf(
                newTier(nextKey, MODEL_PRICING_STANDARD_INPUT_LIMIT.toString()),
                newTier(nextKey + 1L, ""),
            ),
            nextKey = nextKey + 2L,
        )
    }

    val lastTier = tiers.last()
    if (lastTier.maxInputTokens.isBlank()) {
        val previousLimit = tiers.dropLast(1).lastOrNull()
            ?.let { parseTierLimitInput(it.maxInputTokens, required = false) }
            ?.let { (it as? TierLimitInputResult.Valid)?.tokens?.toLong() }
            ?: 0L
        val nextLimit = if (previousLimit > 0L) {
            previousLimit + MODEL_PRICING_NEXT_TIER_STEP.toLong()
        } else {
            MODEL_PRICING_STANDARD_INPUT_LIMIT.toLong()
        }
        val inserted = newTier(nextKey, nextLimit.coerceAtMost(Int.MAX_VALUE.toLong()).toString())
        return copy(
            tiers = tiers.dropLast(1) + inserted + lastTier,
            nextKey = nextKey + 1L,
        )
    }

    return copy(
        tiers = tiers + newTier(nextKey, ""),
        nextKey = nextKey + 1L,
    )
}

internal fun ModelPricingDraft.removeTier(index: Int): ModelPricingDraft {
    if (index !in tiers.indices || tiers.size <= 1) return this
    val removed = tiers[index]
    val remaining = tiers.toMutableList().apply { removeAt(index) }
    if (index == tiers.lastIndex &&
        removed.maxInputTokens.isBlank() &&
        remaining.lastOrNull()?.maxInputTokens?.isNotBlank() == true
    ) {
        remaining[remaining.lastIndex] = remaining.last().copy(maxInputTokens = "")
    }
    return copy(tiers = remaining)
}

internal fun ModelPricingDraft.addTtlColumn(): ModelPricingDraft {
    val used = ttlColumns.mapNotNull { column ->
        (parseTtlMinutes(column.minutes) as? TtlInputResult.Valid)?.minutes
    }.toSet()
    val nextMinutes = SuggestedCacheWriteTtls.firstOrNull { it !in used }
        ?: (1..MODEL_PRICING_MAX_TTL_MINUTES).firstOrNull { it !in used }
        ?: return this
    val key = nextKey
    return copy(
        ttlColumns = ttlColumns + PricingTtlDraft(key = key, minutes = nextMinutes.toString()),
        tiers = tiers.map { tier ->
            tier.copy(cacheWritePrices = tier.cacheWritePrices + (key to ""))
        },
        nextKey = nextKey + 1L,
    )
}

internal fun ModelPricingDraft.removeTtlColumn(key: Long): ModelPricingDraft {
    val removed = ttlColumns.firstOrNull { it.key == key } ?: return this
    val remaining = ttlColumns.filterNot { it.key == key }
    val removedTtl = (parseTtlMinutes(removed.minutes) as? TtlInputResult.Valid)?.minutes
    val fallbackParsed = (parseTtlMinutes(fallbackTtl) as? TtlInputResult.Valid)?.minutes
    val nextFallback = if (removedTtl != null && fallbackParsed == removedTtl) {
        remaining.firstOrNull()?.minutes.orEmpty()
    } else {
        fallbackTtl
    }
    return copy(
        fallbackTtl = nextFallback,
        ttlColumns = remaining,
        tiers = tiers.map { tier ->
            tier.copy(cacheWritePrices = tier.cacheWritePrices - key)
        },
    )
}
