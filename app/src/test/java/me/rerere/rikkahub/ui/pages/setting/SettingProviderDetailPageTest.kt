package me.rerere.rikkahub.ui.pages.setting

import kotlinx.serialization.json.Json
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderKeyEntry
import me.rerere.ai.provider.ProviderProtocol
import me.rerere.ai.provider.ProviderSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingProviderDetailPageTest {
    @Test
    fun `input modalities always include audio while output modalities exclude it`() {
        val providers = listOf(
            ProviderSetting.OpenAI(),
            ProviderSetting.OpenAI(backend = ProviderBackend.LOCAL_LLAMA_CPP),
            ProviderSetting.OpenAI(
                keyEntries = listOf(
                    ProviderKeyEntry(
                        key = "sk-ant-only",
                        protocol = ProviderProtocol.ANTHROPIC,
                        enabled = true,
                    ),
                    ProviderKeyEntry(
                        key = "sk-disabled-chat",
                        protocol = ProviderProtocol.OPENAI_CHAT,
                        enabled = false,
                    ),
                ),
            ),
            ProviderSetting.Claude(),
            ProviderSetting.Google(),
            ProviderSetting.ChatGPT(),
            ProviderSetting.Grok(),
        )
        providers.forEach { provider ->
            assertEquals(
                listOf(Modality.TEXT, Modality.IMAGE, Modality.AUDIO),
                selectableModelInputModalities(provider),
            )
        }
        assertEquals(listOf(Modality.TEXT, Modality.IMAGE), selectableModelOutputModalities)
        assertFalse(Modality.AUDIO in selectableModelOutputModalities)
    }

    @Test
    fun `toggling input audio keeps audio in model input modalities`() {
        val enabled = toggleModelInputModality(listOf(Modality.TEXT), Modality.AUDIO, true)
        assertEquals(listOf(Modality.TEXT, Modality.AUDIO), enabled)

        val model = Model(modelId = "claude-custom", inputModalities = enabled)
        assertEquals(listOf(Modality.TEXT, Modality.AUDIO), model.inputModalities)
        val decoded = Json.decodeFromString<Model>(Json.encodeToString(model))
        assertEquals(listOf(Modality.TEXT, Modality.AUDIO), decoded.inputModalities)

        assertEquals(
            listOf(Modality.TEXT, Modality.IMAGE, Modality.AUDIO),
            toggleModelInputModality(listOf(Modality.TEXT, Modality.AUDIO), Modality.IMAGE, true),
        )
        assertEquals(
            listOf(Modality.TEXT),
            toggleModelInputModality(listOf(Modality.TEXT, Modality.AUDIO), Modality.AUDIO, false),
        )
    }

    @Test
    fun `toggling output modalities never adds audio`() {
        assertTrue(Modality.IMAGE in toggleModelOutputModality(listOf(Modality.TEXT), Modality.IMAGE, true))
        assertEquals(
            listOf(Modality.TEXT),
            toggleModelOutputModality(listOf(Modality.TEXT), Modality.AUDIO, true),
        )
        assertEquals(
            listOf(Modality.TEXT),
            toggleModelOutputModality(listOf(Modality.TEXT, Modality.AUDIO), Modality.IMAGE, false),
        )
    }

    @Test
    fun `custom model compaction threshold accepts positive integer tokens only`() {
        assertEquals(272_000, parsePositiveCompactionThreshold("272000"))
        assertEquals(null, parsePositiveCompactionThreshold(""))
        assertEquals(null, parsePositiveCompactionThreshold("0"))
        assertEquals(null, parsePositiveCompactionThreshold("-1"))
        assertEquals(null, parsePositiveCompactionThreshold("999999999999999999999"))
    }

    @Test
    fun `pricing editor is shown for chat and embedding models only`() {
        assertEquals(true, Model(type = ModelType.CHAT).showsModelPricingSettings())
        assertEquals(true, Model(type = ModelType.EMBEDDING).showsModelPricingSettings())
        assertEquals(false, Model(type = ModelType.IMAGE).showsModelPricingSettings())
    }
}
