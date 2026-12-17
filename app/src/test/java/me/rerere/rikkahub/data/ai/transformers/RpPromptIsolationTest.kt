package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.LuzzyExtraPresets
import me.rerere.rikkahub.data.model.LuzzyPresetRules
import me.rerere.rikkahub.data.model.LuzzyRpPresets
import me.rerere.rikkahub.data.model.PromptInjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class RpPromptIsolationTest {
    @Test
    fun `RP analysis removes roleplay output presets but keeps custom mode injections`() {
        val customId = Uuid.random()
        val legacyCot = PromptInjection.ModeInjection(
            id = Uuid.parse("10000000-0000-4000-8000-000000000030"),
            name = "COT",
            content = "These checks must remain internal. Output only the in-scene reply.",
        )
        val injections = LuzzyRpPresets.all + LuzzyExtraPresets.all + listOf(
            legacyCot,
            PromptInjection.ModeInjection(
                id = customId,
                name = "自定义世界观",
                content = "补充角色所在城市的世界观设定。",
            ),
        )

        val filtered = modeInjectionsForRpAnalysis(injections)

        assertEquals(listOf(customId), filtered.map { it.id })
        assertTrue(LuzzyExtraPresets.all.none { it.name == "COT" })
        assertTrue(LuzzyPresetRules.isRemoved(legacyCot))
    }

    @Test
    fun `filtered RP presets do not append prose directives to the analysis system prompt`() {
        val allPresets = LuzzyRpPresets.all + LuzzyExtraPresets.all
        val assistant = Assistant(modeInjectionIds = allPresets.mapTo(mutableSetOf()) { it.id })
        val messages = listOf(
            UIMessage.system("基础角色卡"),
            UIMessage.user("本轮输入"),
        )

        val result = transformMessages(
            messages = messages,
            assistant = assistant,
            modeInjections = modeInjectionsForRpAnalysis(allPresets),
            lorebooks = emptyList(),
        )

        assertEquals(messages, result)
    }
}
