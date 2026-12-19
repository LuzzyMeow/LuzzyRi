package me.rerere.rikkahub.data.ai.translation

import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationRenderDecisionTest {
    private val failed = TranslationValidationResult(
        passed = false,
        issues = listOf(
            TranslationStructureIssue(
                kind = TranslationStructureIssueKind.TAG_SEQUENCE,
                detail = "missing=</span>",
            )
        ),
    )

    @Test
    fun `html source with failed validation degrades`() {
        val mode = decideTranslationContentMode(
            originalContent = "<div>Hello</div>",
            renderHtmlPanels = true,
            validation = failed,
        )

        assertEquals(TranslationContentMode.DEGRADED, mode)
    }

    @Test
    fun `html source with rendering disabled becomes plain text`() {
        val mode = decideTranslationContentMode(
            originalContent = "<div>Hello</div>",
            renderHtmlPanels = false,
            validation = TranslationValidationResult(passed = true),
        )

        assertEquals(TranslationContentMode.PLAIN_TEXT, mode)
    }

    @Test
    fun `html source stays plain text while validation is pending`() {
        val mode = decideTranslationContentMode(
            originalContent = "<div>Hello</div>",
            renderHtmlPanels = true,
            validation = null,
        )

        assertEquals(TranslationContentMode.PLAIN_TEXT, mode)
    }

    @Test
    fun `pure markdown keeps the original rich text path`() {
        val mode = decideTranslationContentMode(
            originalContent = "**Hello**",
            renderHtmlPanels = true,
            validation = null,
        )

        assertEquals(TranslationContentMode.RICH_TEXT, mode)
        assertEquals(
            TranslationValidationResult(passed = true),
            TranslationStructureValidator.validate("**Hello**", "**你好**"),
        )
    }
}
