package me.rerere.ai.core

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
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

    @Test
    fun mergeKeepsCacheWriteTtlBucketsWhenLaterSnapshotOnlyHasOutput() {
        val start = TokenUsage(
            promptTokens = 20,
            cacheWriteTokens = 8,
            cacheWriteTtlTokens = mapOf(5 to 3, 60 to 5),
        )

        assertEquals(
            mapOf(5 to 3, 60 to 5),
            start.merge(TokenUsage(completionTokens = 4)).cacheWriteTtlTokens,
        )
    }

    @Test
    fun mergeUpdatesNonzeroCacheWriteBucketsAndSumAccumulatesThem() {
        val first = TokenUsage(cacheWriteTokens = 5, cacheWriteTtlTokens = mapOf(5 to 2, 60 to 3))
        val latest = TokenUsage(cacheWriteTokens = 7, cacheWriteTtlTokens = mapOf(5 to 4))

        assertEquals(mapOf(5 to 4, 60 to 3), first.merge(latest).cacheWriteTtlTokens)
        assertEquals(
            mapOf(5 to 6, 60 to 3),
            first.sum(TokenUsage(cacheWriteTtlTokens = mapOf(5 to 4)))!!.cacheWriteTtlTokens,
        )
    }

    @Test
    fun oldUsageJsonDefaultsCacheWriteTtlBucketsToEmpty() {
        val usage = Json.decodeFromString<TokenUsage>(
            """{"promptTokens":12,"completionTokens":3,"cachedTokens":4,"totalTokens":15,"cacheWriteTokens":2}""",
        )

        assertEquals(2, usage.cacheWriteTokens)
        assertEquals(emptyMap<Int, Int>(), usage.cacheWriteTtlTokens)
    }
}
