package me.rerere.ai.provider

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.ai.core.TokenUsage
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.uuid.Uuid

class ProviderKeyUsageAttributionTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val providerId = Uuid.parse("3de58b04-7ac6-4f25-8880-2e2638aeb1d6")
    private val keyA = Uuid.parse("11111111-1111-1111-1111-111111111111")
    private val keyB = Uuid.parse("22222222-2222-2222-2222-222222222222")

    private fun runtime(file: File) = ProviderKeyRuntime(file, OkHttpClient())

    private fun price(input: Double? = 1.0) = ModelPriceConfig(
        tiers = listOf(ModelPriceTier(inputPerMillion = input, outputPerMillion = 2.0)),
    )

    @Test
    fun recordsOnlyTheKeyIdPassedForEachAttempt() = runBlocking {
        val runtime = runtime(File(tempFolder.newFolder(), "provider-key-runtime.json"))

        runtime.record(providerId, keyB, TokenUsage(promptTokens = 100, completionTokens = 10), price())

        assertEquals(0, runtime.usageOf(providerId, keyA).requests)
        assertEquals(1, runtime.usageOf(providerId, keyB).requests)
        assertEquals(120, runtime.usageOf(providerId, keyB).spentCnyMicros)
    }

    @Test
    fun missingPriceIncrementsUnpricedRequestsWithoutAddingCny() = runBlocking {
        val runtime = runtime(File(tempFolder.newFolder(), "provider-key-runtime.json"))

        runtime.record(providerId, keyA, TokenUsage(promptTokens = 100), price(input = null))

        val usage = runtime.usageOf(providerId, keyA)
        assertEquals(1, usage.requests)
        assertEquals(0, usage.pricedRequests)
        assertEquals(1, usage.unpricedRequests)
        assertEquals(0, usage.spentCnyMicros)
    }

    @Test
    fun legacySpentUsdJsonDecodesAndKeepsItsOriginalPropertyName() {
        val file = File(tempFolder.newFolder(), "provider-key-runtime.json")
        file.writeText("""{"$providerId/$keyA":{"spentUsd":3.25,"requests":2,"promptTokens":12,"completionTokens":4}}""")
        val runtime = runtime(file)

        val usage = runtime.usageOf(providerId, keyA)
        val encoded = Json.encodeToString(usage)

        assertEquals(3.25, usage.legacySpentUsd, 0.0)
        assertTrue(encoded.contains("\"spentUsd\""))
        assertFalse(encoded.contains("legacySpentUsd"))
    }

    @Test
    fun newLedgerFieldsRoundTripAlongsideLegacyUsd() {
        val original = ProviderKeyUsage(
            legacySpentUsd = 2.5,
            spentCnyMicros = 150,
            requests = 3,
            pricedRequests = 2,
            unpricedRequests = 1,
            promptTokens = 100,
            completionTokens = 20,
            cachedTokens = 30,
            cacheWriteTokens = 10,
        )

        assertEquals(original, Json.decodeFromString<ProviderKeyUsage>(Json.encodeToString(original)))
    }

    @Test
    fun cnyLedgerSurvivesRestartAndReset() = runBlocking {
        val file = File(tempFolder.newFolder(), "provider-key-runtime.json")
        val firstRuntime = runtime(file)
        firstRuntime.record(providerId, keyA, TokenUsage(promptTokens = 100), price())

        val restarted = runtime(file)
        assertEquals(100, restarted.usageOf(providerId, keyA).spentCnyMicros)
        assertEquals(1, restarted.usageOf(providerId, keyA).pricedRequests)

        restarted.reset(providerId, keyA)
        assertEquals(ProviderKeyUsage(), runtime(file).usageOf(providerId, keyA))
    }

    @Test
    fun spendLimitRoundsToMicroCnyAndIgnoresLegacyUsd() = runBlocking {
        val file = File(tempFolder.newFolder(), "provider-key-runtime.json")
        file.writeText(
            Json.encodeToString(
                mapOf(
                    providerId.toString() + "/" + keyA to ProviderKeyUsage(spentCnyMicros = 1),
                    providerId.toString() + "/" + keyB to ProviderKeyUsage(legacySpentUsd = 100.0),
                ),
            ),
        )
        val runtime = runtime(file)
        val roundedLimitKey = ProviderKeyEntry(id = keyA, key = "sk-a", spendLimit = 0.0000005)
        val legacyOnlyKey = ProviderKeyEntry(id = keyB, key = "sk-b", spendLimit = 1.0)

        val failure = runCatching { runtime.acquire(providerId, listOf(roundedLimitKey)) }.exceptionOrNull()
        assertEquals("All API keys reached the configured spend limit", failure?.message)
        assertEquals(legacyOnlyKey.id, runtime.acquire(providerId, listOf(legacyOnlyKey)).also { it.close() }.entry.id)
    }
}
