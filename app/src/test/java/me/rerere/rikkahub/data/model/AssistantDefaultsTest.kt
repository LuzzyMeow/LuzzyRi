package me.rerere.rikkahub.data.model

import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantDefaultsTest {
    @Test
    fun rpCardDefaultsEnableRpToolsAndAllRpHubPresetsWithoutRemovedTools() {
        assertTrue(Assistant().useAssistantAvatar)

        val assistant = Assistant(
            localTools = listOf(LocalToolOption.TimeInfo, LocalToolOption.RpEnhanced),
            quickMessageIds = setOf(kotlin.uuid.Uuid.random()),
            enabledSkills = setOf("skill-a"),
        ).withRpCardDefaults()

        assertTrue(LocalToolOption.TimeInfo in assistant.localTools)
        assertTrue(LocalToolOption.RpGrep in assistant.localTools)
        assertTrue(LocalToolOption.RpRandom in assistant.localTools)
        assertFalse(LocalToolOption.RpEnhanced in assistant.localTools)
        assertEquals(LuzzyRpPresets.allIds, assistant.modeInjectionIds)
        assertTrue(assistant.quickMessageIds.isEmpty())
        assertTrue(assistant.enabledSkills.isEmpty())
        assertEquals(1, assistant.rpToolsDefaultVersion)
        assertEquals(RP_HUB_PRESET_VERSION, assistant.luzzyPresetVersion)
        assertTrue(assistant.enableWebSearch)
        assertFalse(assistant.useGlobalMemory)
    }

    @Test
    fun refreshingExistingCardDropsRemovedRpEnhancedAndKeepsManualPresetChoice() {
        val migrated = Assistant(localTools = listOf(LocalToolOption.RpEnhanced))
            .withRpCardDefaults(clearUserFeatures = false)
        assertFalse(LocalToolOption.RpEnhanced in migrated.localTools)
        assertEquals(LuzzyRpPresets.allIds, migrated.modeInjectionIds)

        val manuallyDisabled = Assistant(
            memoryMode = AssistantMemoryMode.RP,
            localTools = listOf(LocalToolOption.TimeInfo),
            modeInjectionIds = LuzzyRpPresets.allIds - LuzzyRpPresets.core0Id,
            luzzyPresetVersion = RP_HUB_PRESET_VERSION,
        ).withRpCardDefaults(clearUserFeatures = false)
        assertFalse(LuzzyRpPresets.core0Id in manuallyDisabled.modeInjectionIds)
        assertEquals(LuzzyRpPresets.allIds - LuzzyRpPresets.core0Id, manuallyDisabled.modeInjectionIds)
        assertTrue(LocalToolOption.TimeInfo in manuallyDisabled.localTools)
    }

    @Test
    fun refreshingExistingCardPreservesUserWebSearchChoice() {
        val assistant = Assistant(enableWebSearch = false)
            .withRpCardDefaults(clearUserFeatures = false)

        assertFalse(assistant.enableWebSearch)
    }
}
