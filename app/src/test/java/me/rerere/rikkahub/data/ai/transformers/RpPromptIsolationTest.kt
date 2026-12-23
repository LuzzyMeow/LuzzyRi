package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.LuzzyRpPresets
import me.rerere.rikkahub.data.model.RpMemorySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RpPromptIsolationTest {
    @Test
    fun `RP-Hub prefill injections keep user assistant alternation`() {
        val byId = LuzzyRpPresets.all.associateBy { it.id }
        val assistant = Assistant(
            modeInjectionIds = setOf(
                LuzzyRpPresets.core1Id,
                LuzzyRpPresets.core2Id,
                LuzzyRpPresets.core3Id,
                LuzzyRpPresets.core4Id,
            ),
        )
        val messages = listOf(
            UIMessage.system("基础角色卡"),
            UIMessage.user("本轮输入"),
        )

        val result = transformMessages(
            messages = messages,
            assistant = assistant,
            modeInjections = LuzzyRpPresets.all,
            lorebooks = emptyList(),
        )

        val prefills = result.filter { it.isSynthetic && it.role != MessageRole.SYSTEM }
        assertEquals(
            listOf(MessageRole.USER, MessageRole.ASSISTANT, MessageRole.USER, MessageRole.ASSISTANT),
            prefills.map { it.role },
        )
        assertEquals(byId.getValue(LuzzyRpPresets.core1Id).content, prefills[0].toText())
        assertEquals(byId.getValue(LuzzyRpPresets.core2Id).content, prefills[1].toText())
        assertEquals(byId.getValue(LuzzyRpPresets.core3Id).content, prefills[2].toText())
        assertEquals(byId.getValue(LuzzyRpPresets.core4Id).content, prefills[3].toText())
        assertEquals(MessageRole.USER, result.last().role)
        assertEquals("本轮输入", result.last().toText())
    }

    @Test
    fun `disabled RP-Hub presets stay out even when bound to the assistant`() {
        val assistant = Assistant(modeInjectionIds = LuzzyRpPresets.allIds)
        val messages = listOf(UIMessage.system("system"))

        val result = transformMessages(
            messages = messages,
            assistant = assistant,
            modeInjections = LuzzyRpPresets.all,
            lorebooks = emptyList(),
        )

        val text = result.first().toText()
        assertTrue(text.contains("Roleplay Mode"))
        assertTrue(!text.contains(me.rerere.rikkahub.data.model.LuzzyRpPresets
            .all.first { it.id == LuzzyRpPresets.thirdId }.content))
    }

    @Test
    fun `anti truncation temporarily disables COT and prefill analysis tags`() {
        val assistant = Assistant(
            memoryMode = AssistantMemoryMode.RP,
            modeInjectionIds = LuzzyRpPresets.allIds,
        )
        val settings = Settings(
            rpMemory = RpMemorySettings(enabled = true),
            modeInjections = LuzzyRpPresets.all,
        )

        val normal = buildRuntimeModeInjections(
            modeInjections = LuzzyRpPresets.all,
            assistant = assistant,
            settings = settings,
            modelId = "gemini-2.5-flash",
            antiTruncationEnabled = false,
            messages = emptyList(),
        )
        assertTrue(normal.any { it.id == LuzzyRpPresets.cotId && it.content.contains("<cot>") })
        assertTrue(normal.first { it.id == LuzzyRpPresets.core2Id }.content.contains("<cot>"))

        val antiTruncation = buildRuntimeModeInjections(
            modeInjections = LuzzyRpPresets.all,
            assistant = assistant,
            settings = settings,
            modelId = "gemini-2.5-flash",
            antiTruncationEnabled = true,
            messages = emptyList(),
        )
        assertTrue(antiTruncation.none { it.id == LuzzyRpPresets.cotId })
        assertTrue(!antiTruncation.first { it.id == LuzzyRpPresets.core2Id }.content.contains("<cot>"))
        assertTrue(!antiTruncation.first { it.id == LuzzyRpPresets.core4Id }.content.contains("<cot>"))
    }
}
