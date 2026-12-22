package me.rerere.rikkahub.data.ai.compaction

import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.datastore.Settings
import kotlin.math.roundToLong

enum class CompactionThresholdSource {
    MODEL,
    GLOBAL,
    LEGACY_RATIO,
    DEFAULT,
}

data class CompactionThresholdResolution(
    val thresholdTokens: Int,
    val source: CompactionThresholdSource,
    val effectiveContextLength: Int,
    val budget: CompactionBudget,
)

/**
 * Resolves the compaction threshold for NORMAL Weave and auto-summary in one place.
 *
 * Priority: model token threshold > global token threshold > legacy ratio > default ratio.
 * The resulting threshold is always clamped to `1..hardLimit` (the window minus headroom).
 * Callers decide whether compaction applies to the current profile/memory mode.
 */
object CompactionThresholdResolver {
    fun resolve(model: Model, settings: Settings): CompactionThresholdResolution = resolve(
        contextLength = model.contextLength,
        modelThresholdTokens = model.compactionThresholdTokens,
        globalThresholdTokens = settings.compactionThresholdTokens,
        legacyRatio = settings.autoCompressThreshold,
    )

    fun resolve(
        contextLength: Int,
        modelThresholdTokens: Int?,
        globalThresholdTokens: Int?,
        legacyRatio: Float,
    ): CompactionThresholdResolution {
        val window = CompactionBudgetCalculator.effectiveWindow(contextLength)
        val modelTokens = modelThresholdTokens?.takeIf { it > 0 }
        val globalTokens = globalThresholdTokens?.takeIf { it > 0 }
        val legacy = legacyRatio.takeIf { it.isFinite() && it > 0f }
        val (source, candidate) = when {
            modelTokens != null -> CompactionThresholdSource.MODEL to modelTokens
            globalTokens != null -> CompactionThresholdSource.GLOBAL to globalTokens
            legacy != null ->
                CompactionThresholdSource.LEGACY_RATIO to (window * legacy).toInt()
            else ->
                CompactionThresholdSource.DEFAULT to
                    (window * NativeCompactionDefaults.THRESHOLD_RATIO).toInt()
        }
        val budget = CompactionBudgetCalculator.compute(
            contextLength = contextLength,
            thresholdOverrideTokens = candidate.coerceAtLeast(1),
        )
        return CompactionThresholdResolution(
            thresholdTokens = budget.threshold,
            source = source,
            effectiveContextLength = window,
            budget = budget,
        )
    }

    fun resolveCompactionBudget(model: Model, settings: Settings): CompactionBudget =
        resolve(model, settings).budget

    fun resolveThresholdTokens(model: Model, settings: Settings): Int =
        resolve(model, settings).thresholdTokens
}

/** Pure input helpers shared by the global and per-model threshold settings UI. */
object CompactionThresholdInput {
    private const val MAX_DIGITS = 12

    fun sanitizeInput(raw: String): String {
        val number = StringBuilder()
        var dotUsed = false
        var suffix: Char? = null
        for (ch in raw.trim()) {
            when {
                ch in '0'..'9' -> if (suffix == null && number.length < MAX_DIGITS) {
                    number.append(ch)
                }
                ch == '.' -> if (suffix == null && !dotUsed && number.isNotEmpty()) {
                    dotUsed = true
                    number.append('.')
                }
                ch == 'k' || ch == 'K' -> if (suffix == null && number.isNotEmpty()) {
                    suffix = 'K'
                }
                ch == 'm' || ch == 'M' -> if (suffix == null && number.isNotEmpty()) {
                    suffix = 'M'
                }
            }
        }
        return number.toString() + (suffix ?: "")
    }

    fun parseInput(raw: String): Int? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val multiplier: Double
        val numberText: String
        when (text.last()) {
            'k', 'K' -> {
                multiplier = 1_000.0
                numberText = text.dropLast(1)
            }
            'm', 'M' -> {
                multiplier = 1_000_000.0
                numberText = text.dropLast(1)
            }
            else -> {
                multiplier = 1.0
                numberText = text
            }
        }
        if (numberText.isEmpty()) return null
        var dotCount = 0
        for (ch in numberText) {
            when {
                ch in '0'..'9' -> Unit
                ch == '.' -> {
                    dotCount++
                    if (dotCount > 1) return null
                }
                else -> return null
            }
        }
        if (multiplier == 1.0 && dotCount > 0) return null
        val value = numberText.toDoubleOrNull() ?: return null
        if (!value.isFinite() || value <= 0.0) return null
        val tokens = value * multiplier
        if (!tokens.isFinite() || tokens > Int.MAX_VALUE) return null
        val rounded = tokens.roundToLong()
        if (rounded <= 0 || rounded > Int.MAX_VALUE) return null
        return rounded.toInt()
    }

    fun formatTokens(tokens: Int): String {
        if (tokens <= 0) return tokens.toString()
        return when {
            tokens >= 999_500 -> formatDecimal(tokens, 1_000_000, "M")
            tokens >= 1_000 -> formatDecimal(tokens, 1_000, "K")
            else -> tokens.toString()
        }
    }

    private fun formatDecimal(tokens: Int, unit: Int, suffix: String): String {
        val tenthsTotal = (tokens * 10L + unit / 2) / unit
        val whole = tenthsTotal / 10
        val tenths = tenthsTotal % 10
        return if (tenths == 0L) "$whole$suffix" else "$whole.$tenths$suffix"
    }
}
