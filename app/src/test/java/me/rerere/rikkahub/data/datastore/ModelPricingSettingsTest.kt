package me.rerere.rikkahub.data.datastore

import androidx.datastore.preferences.core.mutablePreferencesOf
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelCacheWritePrice
import me.rerere.ai.provider.ModelPriceConfig
import me.rerere.ai.provider.ModelPriceTier
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class ModelPricingSettingsTest {
    @Test
    fun `valid price config survives normalization with other model fields`() {
        val priceConfig = validPriceConfig()
        val overwrite = ProviderSetting.OpenAI(name = "Override")
        val priced = Model(
            id = id(1),
            modelId = "priced",
            providerOverwrite = overwrite,
            compactionThresholdTokens = 100_000,
            outputModalities = listOf(Modality.TEXT, Modality.IMAGE),
            inputModalities = listOf(Modality.TEXT, Modality.AUDIO),
            priceConfig = priceConfig,
        )
        val unpriced = Model(id = id(2), modelId = "unpriced")
        val provider = ProviderSetting.OpenAI(
            id = id(3),
            name = "Provider",
            models = listOf(priced, unpriced),
        )

        val normalized = Settings(providers = listOf(provider)).normalized()
        val models = normalized.providers
            .flatMap { it.models }
            .associateBy { it.modelId }

        assertEquals(priceConfig, models.getValue("priced").priceConfig)
        assertEquals(overwrite, models.getValue("priced").providerOverwrite)
        assertEquals(100_000, models.getValue("priced").compactionThresholdTokens)
        assertEquals(listOf(Modality.TEXT, Modality.IMAGE), models.getValue("priced").outputModalities)
        assertEquals(listOf(Modality.TEXT, Modality.AUDIO), models.getValue("priced").inputModalities)
        assertNull(models.getValue("unpriced").priceConfig)
    }

    @Test
    fun `normalization cleans invalid pricing entries while preserving valid ones`() {
        val corrupted = ModelPriceConfig(
            multiplier = 0.15,
            cacheWriteTtlsMinutes = listOf(30, -5, 720, 30, 600_000),
            fallbackCacheWriteTtlMinutes = 30,
            tiers = listOf(
                ModelPriceTier(
                    maxInputTokens = 400_000,
                    inputPerMillion = 1.2,
                    outputPerMillion = Double.NaN,
                    cacheReadPerMillion = -1.0,
                    cacheWritePrices = listOf(
                        ModelCacheWritePrice(30, 1.5),
                        ModelCacheWritePrice(30, 9.9),
                        ModelCacheWritePrice(0, 1.0),
                        ModelCacheWritePrice(720, Double.NaN),
                        ModelCacheWritePrice(60, 2.0),
                    ),
                ),
                ModelPriceTier(maxInputTokens = -1, inputPerMillion = 99.0),
                ModelPriceTier(
                    maxInputTokens = 200_000,
                    inputPerMillion = 0.8,
                    outputPerMillion = 0.0,
                ),
                ModelPriceTier(
                    maxInputTokens = null,
                    inputPerMillion = 0.0,
                    outputPerMillion = 0.0,
                ),
            ),
        )
        val model = Model(modelId = "model", priceConfig = corrupted)
        val provider = ProviderSetting.OpenAI(
            id = id(10),
            models = listOf(model),
        )

        val normalized = Settings(providers = listOf(provider)).normalized()
        val normalizedModel = normalized.providers
            .flatMap { it.models }
            .first { it.modelId == "model" }
        val config = normalizedModel.priceConfig

        assertNotNull(config)
        config!!
        assertEquals("CNY", config.currency)
        assertEquals(0.15, config.multiplier, 0.0)
        assertEquals(listOf(30, 720), config.cacheWriteTtlsMinutes)
        assertEquals(30, config.fallbackCacheWriteTtlMinutes)
        assertEquals(listOf(200_000, 400_000, null), config.tiers.map { it.maxInputTokens })

        val standard = config.tiers[0]
        assertEquals(0.8, standard.inputPerMillion!!, 0.0)
        assertEquals(0.0, standard.outputPerMillion!!, 0.0)

        val split = config.tiers[1]
        assertEquals(1.2, split.inputPerMillion!!, 0.0)
        assertNull(split.outputPerMillion)
        assertNull(split.cacheReadPerMillion)
        val cacheWrite = split.cacheWritePrices.associate { it.ttlMinutes to it.pricePerMillion }
        assertEquals(mapOf(30 to 1.5, 60 to 2.0), cacheWrite)

        val longContext = config.tiers[2]
        assertNull(longContext.maxInputTokens)
        assertEquals(0.0, longContext.inputPerMillion!!, 0.0)
        assertEquals(0.0, longContext.outputPerMillion!!, 0.0)
    }

    @Test
    fun `invalid multiplier or currency clears the whole price config`() {
        val base = validPriceConfig()
        val invalidConfigs = listOf(
            base.copy(multiplier = 0.0),
            base.copy(multiplier = -1.0),
            base.copy(multiplier = Double.NaN),
            base.copy(multiplier = 1_000.001),
            base.copy(currency = "USD"),
        )

        invalidConfigs.forEachIndexed { index, invalid ->
            val model = Model(modelId = "priced-$index", priceConfig = invalid)
            val provider = ProviderSetting.OpenAI(
                id = id(20 + index),
                models = listOf(model),
            )
            val normalized = Settings(providers = listOf(provider)).normalized()
            val normalizedModel = normalized.providers
                .flatMap { it.models }
                .first { it.modelId == model.modelId }
            assertNull(normalizedModel.priceConfig)
        }
    }

    @Test
    fun `settings preferences round trip keeps price config`() {
        val priceConfig = validPriceConfig()
        val settings = Settings(
            providers = listOf(
                ProviderSetting.OpenAI(
                    id = id(30),
                    models = listOf(
                        Model(
                            id = id(31),
                            modelId = "priced",
                            priceConfig = priceConfig,
                        )
                    ),
                )
            )
        )
        val preferences = mutablePreferencesOf().apply { putSettings(settings) }

        val restored = preferences.toSettings()

        assertEquals(
            priceConfig,
            restored.providers
                .flatMap { it.models }
                .first { it.modelId == "priced" }
                .priceConfig,
        )
    }

    @Test
    fun `legacy model json decodes missing price config as null`() {
        val legacy = JsonInstant.decodeFromString<Model>(
            """{"modelId":"legacy-model","displayName":"Legacy","type":"CHAT"}"""
        )

        assertNull(legacy.priceConfig)
    }

    @Test
    fun `price config json round trip keeps explicit zero and ttl columns`() {
        val config = validPriceConfig()
        val encoded = JsonInstant.encodeToString(Model(modelId = "priced", priceConfig = config))

        val decoded = JsonInstant.decodeFromString<Model>(encoded)

        assertEquals(config, decoded.priceConfig)
        assertTrue(encoded.contains("\"priceConfig\""))
        assertTrue(encoded.contains("\"cacheWriteTtlsMinutes\""))
    }

    private fun validPriceConfig() = ModelPriceConfig(
        multiplier = 0.15,
        cacheWriteTtlsMinutes = listOf(30, 720),
        fallbackCacheWriteTtlMinutes = 30,
        tiers = listOf(
            ModelPriceTier(
                maxInputTokens = 200_000,
                inputPerMillion = 1.2,
                outputPerMillion = 6.0,
                cacheReadPerMillion = 0.06,
                cacheWritePrices = listOf(
                    ModelCacheWritePrice(30, 1.5),
                    ModelCacheWritePrice(720, 2.0),
                ),
            ),
            ModelPriceTier(
                maxInputTokens = null,
                inputPerMillion = 0.0,
                outputPerMillion = 0.0,
            ),
        ),
    )
}

private fun id(n: Int) = Uuid.parse("00000000-0000-0000-0000-%012d".format(n))
