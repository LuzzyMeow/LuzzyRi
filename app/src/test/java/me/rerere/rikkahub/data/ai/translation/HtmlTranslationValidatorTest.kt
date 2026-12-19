package me.rerere.rikkahub.data.ai.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlTranslationValidatorTest {
    @Test
    fun `passes when tags classes placeholders and units are preserved`() {
        val source = """
            <div class="card" data-id="7">
              <h2 title="Hello">Hello 10 km</h2>
              <style>.card { color: red; }</style>
              <p>{{user}} 50%</p>
            </div>
        """.trimIndent()
        val translated = """
            <div class="card" data-id="7">
              <h2 title="你好">你好 10 km</h2>
              <style>.card { color: red; }</style>
              <p>{{user}} 50%</p>
            </div>
        """.trimIndent()

        val result = TranslationStructureValidator.validate(source, translated)

        assertTrue(result.issues.toString(), result.passed)
    }

    @Test
    fun `fails when an html closing tag is lost`() {
        val source = "<div><span>Hello</span></div>"
        val translated = "<div><span>你好</div>"

        val result = TranslationStructureValidator.validate(source, translated)

        assertFalse(result.passed)
        assertTrue(result.issues.any { it.kind == TranslationStructureIssueKind.TAG_SEQUENCE })
    }

    @Test
    fun `fails when a class is changed`() {
        val source = "<div class=\"card\">Hello</div>"
        val translated = "<div class=\"card translated\">你好</div>"

        val result = TranslationStructureValidator.validate(source, translated)

        assertFalse(result.passed)
        assertTrue(result.issues.any { it.kind == TranslationStructureIssueKind.CLASS_SET })
    }

    @Test
    fun `fails when a placeholder is dropped`() {
        val source = "<p>{{user}} says hello</p>"
        val translated = "<p>你好</p>"

        val result = TranslationStructureValidator.validate(source, translated)

        assertFalse(result.passed)
        assertTrue(result.issues.any { it.kind == TranslationStructureIssueKind.PLACEHOLDER_SET })
    }

    @Test
    fun `fails when a number or unit changes`() {
        val source = "<p>Speed is 10 km.</p>"
        val translated = "<p>速度是 10 miles。</p>"

        val result = TranslationStructureValidator.validate(source, translated)

        assertFalse(result.passed)
        assertTrue(result.issues.any { it.kind == TranslationStructureIssueKind.NUMBER_UNIT_SET })
    }

    @Test
    fun `allows readable attributes to be translated`() {
        val source = """
            <div class="card" id="panel" style="padding: 4px">
              <img src="uiasset://cover.webp" alt="Cover" title="Open">
              <input placeholder="Type here" aria-label="Message">
            </div>
        """.trimIndent()
        val translated = """
            <div class="card" id="panel" style="padding: 4px">
              <img src="uiasset://cover.webp" alt="封面" title="打开">
              <input placeholder="在这里输入" aria-label="消息">
            </div>
        """.trimIndent()

        val result = TranslationStructureValidator.validate(source, translated)

        assertTrue(result.issues.toString(), result.passed)
    }

    @Test
    fun `fails when style or script content changes`() {
        val source = "<style>.card { color: red; }</style><div class=\"card\">Hello</div>"
        val translated = "<style>.card { color: blue; }</style><div class=\"card\">你好</div>"

        val result = TranslationStructureValidator.validate(source, translated)

        assertFalse(result.passed)
        assertTrue(result.issues.any { it.kind == TranslationStructureIssueKind.RAW_BLOCK })
    }

    @Test
    fun `detects html but ignores markdown code and autolinks`() {
        assertTrue(TranslationStructureValidator.isHtmlRich("<div>panel</div>"))
        assertFalse(TranslationStructureValidator.isHtmlRich("```\n<div>code</div>\n```"))
        assertFalse(TranslationStructureValidator.isHtmlRich("See <https://example.com>"))
        assertFalse(TranslationStructureValidator.isHtmlRich("**plain markdown**"))
    }

    @Test
    fun `keeps an incomplete panel valid when the translation preserves it`() {
        val source = "<div>unfinished"
        val translated = "<div>未完成"

        val result = TranslationStructureValidator.validate(source, translated)

        assertTrue(result.issues.toString(), result.passed)
    }

    @Test
    fun `plain text fallback removes markup and scripts`() {
        val text = TranslationStructureValidator.plainTextFromHtml(
            "<div>Hello<script>alert(1)</script><style>.x{}</style> world</div>"
        )

        assertEquals("Hello world", text)
    }

    @Test
    fun `a word after a price is not treated as a unit`() {
        val source = """
            <div class="price-row"><span>USD 12.50</span><span class="badge">IN STOCK</span></div>
        """.trimIndent()
        val translated = """
            <div class="price-row"><span>USD 12.50</span><span class="badge">有库存</span></div>
        """.trimIndent()

        val result = TranslationStructureValidator.validate(source, translated)

        assertTrue(result.issues.toString(), result.passed)
    }
}
