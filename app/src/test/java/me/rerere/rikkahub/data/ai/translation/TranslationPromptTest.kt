package me.rerere.rikkahub.data.ai.translation

import me.rerere.rikkahub.data.ai.prompts.DEFAULT_TRANSLATION_PROMPT
import me.rerere.rikkahub.data.ai.prompts.LEGACY_DEFAULT_TRANSLATION_PROMPT
import me.rerere.rikkahub.data.ai.prompts.TRANSLATION_STRUCTURE_RETRY_PROMPT
import me.rerere.rikkahub.data.ai.prompts.normalizeTranslationPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationPromptTest {
    @Test
    fun `prompt has a version and both placeholders`() {
        assertTrue(TRANSLATION_PROMPT_VERSION >= 2)
        assertEquals("v$TRANSLATION_PROMPT_VERSION", TRANSLATION_PROMPT_VERSION_LABEL)
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("{source_text}"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("{target_lang}"))
    }

    @Test
    fun `prompt contains the structural fidelity rules`() {
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("only natural-language text nodes"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("attribute names"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("class"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("<style>"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("<script>"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("comment"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("URL"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("{{...}}"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("number and unit"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("title, alt, placeholder, aria-label"))
        assertTrue(DEFAULT_TRANSLATION_PROMPT.contains("code fence"))
    }

    @Test
    fun `legacy default is migrated and custom prompt is preserved`() {
        assertEquals(DEFAULT_TRANSLATION_PROMPT, normalizeTranslationPrompt(LEGACY_DEFAULT_TRANSLATION_PROMPT))

        val custom = "Translate {source_text} into {target_lang}, keep my custom tone."
        assertEquals(custom, normalizeTranslationPrompt(custom))
    }

    @Test
    fun `retry prompt carries the issues placeholder`() {
        assertTrue(TRANSLATION_STRUCTURE_RETRY_PROMPT.contains("{issues}"))
        assertTrue(TRANSLATION_STRUCTURE_RETRY_PROMPT.contains("<style>/<script>"))
        assertTrue(TRANSLATION_STRUCTURE_RETRY_PROMPT.contains("{{...}}"))
    }
}
