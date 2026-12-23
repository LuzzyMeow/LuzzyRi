package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.LuzzyPresetRules
import me.rerere.rikkahub.data.model.LuzzyRpPresets
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.RP_HUB_PRESET_VERSION
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class CotPresetRemovalTest {
    private val oldCotId = Uuid.parse("10000000-0000-4000-8000-000000000030")

    @Test
    fun `first launch replaces all old presets with the complete RP-Hub set`() {
        val oldCot = PromptInjection.ModeInjection(
            id = oldCotId,
            name = "COT",
            content = "旧版思维链",
        )
        val legacyNamed = PromptInjection.ModeInjection(
            id = Uuid.random(),
            name = " Thinking Chain 思维链 ",
            content = "旧版",
        )
        val custom = PromptInjection.ModeInjection(
            id = Uuid.random(),
            name = "Custom Remove On Reset",
            content = "旧自定义",
        )
        val assistantId = Uuid.random()
        val settings = Settings(
            assistantId = assistantId,
            modeInjections = listOf(oldCot, legacyNamed, custom),
            assistants = listOf(
                Assistant(
                    id = assistantId,
                    name = "旧 RP 角色",
                    memoryMode = me.rerere.rikkahub.data.model.AssistantMemoryMode.RP,
                    modeInjectionIds = setOf(oldCot.id, legacyNamed.id, custom.id),
                )
            ),
        )

        val normalized = settings.normalized(phoneUseSupported = false)

        assertEquals(LuzzyRpPresets.all.map { it.id }, normalized.modeInjections.map { it.id })
        assertTrue(normalized.modeInjections.any { it.id == LuzzyRpPresets.cotId })
        assertTrue(normalized.modeInjections.none { LuzzyPresetRules.isRemoved(it) })
        val assistant = normalized.assistants.first { it.id == assistantId }
        assertEquals(LuzzyRpPresets.allIds, assistant.modeInjectionIds)
        assertEquals(RP_HUB_PRESET_VERSION, normalized.rpPresetVersion)
        assertEquals(RP_HUB_PRESET_VERSION, assistant.luzzyPresetVersion)
    }

    @Test
    fun `after migration old COT is still rejected while custom presets are preserved`() {
        val oldCot = PromptInjection.ModeInjection(
            id = oldCotId,
            name = "COT Learning Mode",
            content = "旧版",
        )
        val custom = PromptInjection.ModeInjection(
            id = Uuid.random(),
            name = "Custom Keep",
            content = "保留",
        )
        val normalized = Settings(
            rpPresetVersion = RP_HUB_PRESET_VERSION,
            modeInjections = listOf(oldCot, custom),
        ).normalized(phoneUseSupported = false)

        assertFalse(normalized.modeInjections.any { it.id == oldCotId })
        assertTrue(normalized.modeInjections.any { it.id == custom.id })
        assertTrue(normalized.modeInjections.any { it.id == LuzzyRpPresets.cotId })
        assertTrue(normalized.modeInjections.none { LuzzyPresetRules.isRemoved(it) })
    }

    @Test
    fun `later normalization keeps the full RP-Hub binding and manual disable`() {
        val first = Settings(
            assistants = listOf(
                Assistant(
                    id = Uuid.random(),
                    name = "RP",
                    memoryMode = me.rerere.rikkahub.data.model.AssistantMemoryMode.RP,
                )
            )
        ).normalized(phoneUseSupported = false)
        val rp = first.assistants.single()
        assertEquals(LuzzyRpPresets.allIds, rp.modeInjectionIds)

        val manuallyDisabled = first.copy(
            assistants = first.assistants.map {
                it.copy(modeInjectionIds = it.modeInjectionIds - LuzzyRpPresets.core0Id)
            }
        ).normalized(phoneUseSupported = false)

        val after = manuallyDisabled.assistants.single()
        assertEquals(LuzzyRpPresets.allIds - LuzzyRpPresets.core0Id, after.modeInjectionIds)
        assertTrue(LuzzyRpPresets.core1Id in after.modeInjectionIds)
    }
}
