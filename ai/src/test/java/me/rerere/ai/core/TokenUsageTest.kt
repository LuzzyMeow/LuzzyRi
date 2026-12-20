package me.rerere.ai.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TokenUsageTest {
    @Test
    fun `merge keeps cached tokens when a later stream snapshot omits them`() {
        val start = TokenUsage(promptTokens = 18, completionTokens = 1, cachedTokens = 6, totalTokens = 19)
        val delta = TokenUsage(promptTokens = 0, completionTokens = 4, cachedTokens = 0, totalTokens = 4)

        assertEquals(
            TokenUsage(promptTokens = 18, completionTokens = 4, cachedTokens = 6, totalTokens = 22),
            start.merge(delta),
        )
    }

    @Test
    fun `sum accumulates cached tokens across agent steps`() {
        val step1 = TokenUsage(promptTokens = 100, completionTokens = 10, cachedTokens = 60, totalTokens = 110)
        val step2 = TokenUsage(promptTokens = 150, completionTokens = 12, cachedTokens = 120, totalTokens = 162)

        assertEquals(
            TokenUsage(promptTokens = 250, completionTokens = 22, cachedTokens = 180, totalTokens = 272),
            step1.sum(step2),
        )
    }

    @Test
    fun `merge and sum preserve cache write tokens`() {
        val start = TokenUsage(
            promptTokens = 18,
            completionTokens = 1,
            cachedTokens = 6,
            totalTokens = 19,
            cacheWriteTokens = 2,
        )
        val delta = TokenUsage(promptTokens = 0, completionTokens = 4, totalTokens = 4)

        assertEquals(2, start.merge(delta).cacheWriteTokens)
        assertEquals(5, start.sum(TokenUsage(promptTokens = 10, cacheWriteTokens = 3))!!.cacheWriteTokens)
    }
}
