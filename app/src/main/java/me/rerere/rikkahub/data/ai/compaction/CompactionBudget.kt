package me.rerere.rikkahub.data.ai.compaction

import kotlin.math.max
import kotlin.math.min

data class CompactionBudget(
    val window: Int,
    val headroom: Int,
    val threshold: Int,
    val hardLimit: Int,
    val retainTokens: Int,
)

object CompactionBudgetCalculator {
    const val DEFAULT_CONTEXT_WINDOW = 200_000

    fun effectiveWindow(contextLength: Int): Int =
        if (contextLength > 0) contextLength else DEFAULT_CONTEXT_WINDOW

    fun compute(contextLength: Int, thresholdOverrideTokens: Int? = null): CompactionBudget {
        val window = effectiveWindow(contextLength)
        val headroom = headroomFor(window)
        val hardLimit = (window - headroom).coerceAtLeast(1)
        val threshold = thresholdOverrideTokens
            ?.takeIf { it > 0 }
            ?.coerceAtMost(hardLimit)
            ?: defaultThreshold(window, hardLimit)
        val retain = max(
            NativeCompactionDefaults.MIN_RETAIN_TOKENS,
            (window * NativeCompactionDefaults.RETAIN_RATIO).toInt(),
        )
        return CompactionBudget(
            window = window,
            headroom = headroom,
            threshold = threshold,
            hardLimit = hardLimit,
            retainTokens = retain,
        )
    }

    internal fun headroomFor(window: Int): Int = min(
        NativeCompactionDefaults.HEADROOM_TOKENS,
        max(NativeCompactionDefaults.MIN_HEADROOM_TOKENS, (window * 0.15).toInt()),
    )

    internal fun defaultThreshold(window: Int, hardLimit: Int): Int =
        min((window * NativeCompactionDefaults.THRESHOLD_RATIO).toInt(), hardLimit)
            .coerceAtLeast(1)

    fun shouldCompact(usedTokens: Int, budget: CompactionBudget): Boolean =
        usedTokens >= budget.threshold

    fun needsSnip(usedTokens: Int, budget: CompactionBudget): Boolean =
        usedTokens >= budget.hardLimit
}
