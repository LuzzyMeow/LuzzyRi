package me.rerere.rikkahub.ui.pages.setting.components

import me.rerere.ai.provider.ProviderKeyUsage
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderKeyUsageDisplayTest {
    @Test
    fun `formats micro cny with four decimals`() {
        assertEquals("¥0.1302", formatCnyMicros(130_200))
        assertEquals("¥0.0000", formatCnyMicros(0))
        assertEquals("¥0.0124", formatCnyMicros(12_350))
        assertEquals("¥0.0123", formatCnyMicros(12_349))
        assertEquals("¥1.0000", formatCnyMicros(1_000_000))
        assertEquals("¥0.0000", formatCnyMicros(-1))
    }

    @Test
    fun `unpriced requests never display zero cny`() {
        val current = providerKeyUsageDisplay(
            ProviderKeyUsage(
                requests = 2,
                pricedRequests = 0,
                unpricedRequests = 2,
                spentCnyMicros = 0,
            ),
            hasSpendLimit = false,
        )
        assertEquals(ProviderKeySpentState.UNPRICED, current.spentState)
        assertNull(current.spentCnyText)
        assertEquals(0L, current.extraUnpricedRequests)

        val legacyCounters = providerKeyUsageDisplay(
            ProviderKeyUsage(requests = 3),
            hasSpendLimit = false,
        )
        assertEquals(ProviderKeySpentState.UNPRICED, legacyCounters.spentState)
        assertNull(legacyCounters.spentCnyText)
    }

    @Test
    fun `mixed priced and unpriced requests show cny and additional count`() {
        val display = providerKeyUsageDisplay(
            ProviderKeyUsage(
                requests = 5,
                pricedRequests = 2,
                unpricedRequests = 3,
                spentCnyMicros = 130_200,
            ),
            hasSpendLimit = false,
        )
        assertEquals(ProviderKeySpentState.PRICED, display.spentState)
        assertEquals("¥0.1302", display.spentCnyText)
        assertEquals(3L, display.extraUnpricedRequests)
        assertNull(display.legacyUsdText)
    }

    @Test
    fun `explicit free priced request displays zero`() {
        val display = providerKeyUsageDisplay(
            ProviderKeyUsage(
                requests = 1,
                pricedRequests = 1,
                unpricedRequests = 0,
                spentCnyMicros = 0,
            ),
            hasSpendLimit = false,
        )
        assertEquals(ProviderKeySpentState.PRICED, display.spentState)
        assertEquals("¥0.0000", display.spentCnyText)
        assertEquals(0L, display.extraUnpricedRequests)
    }

    @Test
    fun `legacy usd stays separate from cny totals`() {
        val mixed = providerKeyUsageDisplay(
            ProviderKeyUsage(
                legacySpentUsd = 3.25,
                spentCnyMicros = 130_200,
                requests = 2,
                pricedRequests = 1,
            ),
            hasSpendLimit = false,
        )
        assertEquals(ProviderKeySpentState.PRICED, mixed.spentState)
        assertEquals("¥0.1302", mixed.spentCnyText)
        assertEquals("$3.2500", mixed.legacyUsdText)

        val legacyOnly = providerKeyUsageDisplay(
            ProviderKeyUsage(legacySpentUsd = 3.25),
            hasSpendLimit = false,
        )
        assertEquals(ProviderKeySpentState.NONE, legacyOnly.spentState)
        assertNull(legacyOnly.spentCnyText)
        assertEquals("$3.2500", legacyOnly.legacyUsdText)

        val limitOnly = providerKeyUsageDisplay(
            ProviderKeyUsage(),
            hasSpendLimit = true,
        )
        assertEquals(ProviderKeySpentState.PRICED, limitOnly.spentState)
        assertEquals("¥0.0000", limitOnly.spentCnyText)
        assertNull(limitOnly.legacyUsdText)
    }

    @Test
    fun `legacy usage json decodes and stays unpriced with separate usd hint`() {
        val usage = JsonInstant.decodeFromString<ProviderKeyUsage>(
            """{"spentUsd":3.25,"requests":2}"""
        )

        assertEquals(3.25, usage.legacySpentUsd, 0.0)
        val display = providerKeyUsageDisplay(usage, hasSpendLimit = false)
        assertEquals(ProviderKeySpentState.UNPRICED, display.spentState)
        assertNull(display.spentCnyText)
        assertEquals("$3.2500", display.legacyUsdText)
    }
}
