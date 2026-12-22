package me.rerere.rikkahub.data.sync.importer

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelPriceConfig
import me.rerere.ai.provider.ModelPriceTier
import me.rerere.ai.provider.ProviderSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

class ProviderMergePricingTest {
    @Test
    fun `merging imported providers keeps existing model pricing`() {
        val existingPrice = ModelPriceConfig(
            multiplier = 0.15,
            tiers = listOf(
                ModelPriceTier(maxInputTokens = 200_000, inputPerMillion = 1.2),
                ModelPriceTier(maxInputTokens = null, inputPerMillion = 0.0),
            ),
        )
        val importedPrice = ModelPriceConfig(
            tiers = listOf(ModelPriceTier(maxInputTokens = null, inputPerMillion = 9.9)),
        )
        val existingModel = Model(
            modelId = "model-a",
            displayName = "Local",
            priceConfig = existingPrice,
        )
        val existing = ProviderSetting.OpenAI(
            id = Uuid.random(),
            name = "Provider",
            baseUrl = "https://api.example.com/v1",
            models = listOf(existingModel),
        )
        val imported = ProviderSetting.OpenAI(
            id = Uuid.random(),
            name = "Provider",
            baseUrl = "https://api.example.com/v1/",
            models = listOf(
                Model(
                    modelId = "model-a",
                    displayName = "Remote",
                    priceConfig = importedPrice,
                ),
                Model(modelId = "model-b"),
            ),
        )

        val merged = mergeImportedProviders(listOf(existing), listOf(imported))
            .single() as ProviderSetting.OpenAI

        assertEquals(existing.id, merged.id)
        assertEquals(existingModel, merged.models.single { it.modelId == "model-a" })
        assertEquals(existingPrice, merged.models.single { it.modelId == "model-a" }.priceConfig)
        assertNull(merged.models.single { it.modelId == "model-b" }.priceConfig)
    }
}
