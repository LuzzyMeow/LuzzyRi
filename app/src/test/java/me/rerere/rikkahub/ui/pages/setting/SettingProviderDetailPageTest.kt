package me.rerere.rikkahub.ui.pages.setting

import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingProviderDetailPageTest {
    @Test
    fun `audio is selectable only for protocols with native audio input`() {
        assertEquals(true, Modality.AUDIO in selectableModelInputModalities(ProviderSetting.OpenAI()))
        assertEquals(false, Modality.AUDIO in selectableModelInputModalities(ProviderSetting.Claude()))
        assertEquals(listOf(Modality.TEXT, Modality.IMAGE), selectableModelOutputModalities)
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
