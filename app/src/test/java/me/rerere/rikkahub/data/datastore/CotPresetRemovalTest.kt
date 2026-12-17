package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.LuzzyExtraPresets
import me.rerere.rikkahub.data.model.LuzzyPresetRules
import me.rerere.rikkahub.data.model.PromptInjection
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class CotPresetRemovalTest {
    private val oldCotId = Uuid.parse("10000000-0000-4000-8000-000000000030")

    @Test
    fun `old COT preset is removed for existing users and unbound from assistants`() {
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
            name = "Custom Keep",
            content = "保留",
        )
        val assistantId = Uuid.random()
        val settings = Settings(
            assistantId = assistantId,
            modeInjections = listOf(oldCot, legacyNamed, custom),
            assistants = listOf(
                Assistant(
                    id = assistantId,
                    name = "旧角色",
                    modeInjectionIds = setOf(oldCot.id, legacyNamed.id, custom.id),
                )
            ),
        )

        val normalized = settings.normalized(phoneUseSupported = false)

        assertTrue(normalized.modeInjections.none { it.id == oldCotId })
        assertTrue(normalized.modeInjections.none { it.id == legacyNamed.id })
        assertTrue(normalized.modeInjections.none { it.name.equals("cot", ignoreCase = true) })
        assertTrue(normalized.modeInjections.none { LuzzyPresetRules.isRemoved(it) })
        val assistant = normalized.assistants.first { it.id == assistantId }
        assertFalse(oldCotId in assistant.modeInjectionIds)
        assertFalse(legacyNamed.id in assistant.modeInjectionIds)
        assertTrue(custom.id in assistant.modeInjectionIds)
        assertTrue(normalized.modeInjections.any { it.id == custom.id })
        assertTrue(normalized.modeInjections.any { it.id == LuzzyExtraPresets.luzzyId })
    }

    @Test
    fun `built in preset merge never reintroduces COT`() {
        val oldCot = PromptInjection.ModeInjection(
            id = oldCotId,
            name = "COT Learning Mode",
            content = "旧版",
        )
        val merged = LuzzyExtraPresets.merge(listOf(oldCot))
        assertTrue(merged.none { it.id == oldCotId || it.name.equals("cot", ignoreCase = true) })
    }
}
