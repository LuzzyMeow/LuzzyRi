package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.model.UiScript
import me.rerere.rikkahub.data.model.UiScriptAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UiScriptManagementToolsTest {
    @Test
    fun `changed fields lists only edited properties`() {
        val before = UiScript(name = "card", revision = 3L, enabled = true)
        val after = before.copy(
            enabled = false,
            backgroundHtml = "<div>new</div>",
            assets = listOf(UiScriptAsset(name = "bg.png", mimeType = "image/png", relativePath = "a/bg.png")),
            revision = 4L,
        )
        assertEquals(listOf("enabled", "background_html", "assets"), changedFields(before, after))
        assertEquals(emptyList<String>(), changedFields(before, before))
    }

    @Test
    fun `resource names reject traversal separators and control characters`() {
        validateResourceName("背景 01.png")
        validateResourceName("a".repeat(128))
        assertThrows(IllegalArgumentException::class.java) { validateResourceName("") }
        assertThrows(IllegalArgumentException::class.java) { validateResourceName("a".repeat(129)) }
        assertThrows(IllegalArgumentException::class.java) { validateResourceName("dir/bg.png") }
        assertThrows(IllegalArgumentException::class.java) { validateResourceName("dir\\bg.png") }
        assertThrows(IllegalArgumentException::class.java) { validateResourceName("bg\u0000.png") }
    }

    @Test
    fun `asset pagination clamps page size and defaults to one page`() {
        assertEquals(20, pageSize(buildJsonObject {}))
        assertEquals(1, pageSize(buildJsonObject { put("page_size", JsonPrimitive(0)) }))
        assertEquals(100, pageSize(buildJsonObject { put("page_size", JsonPrimitive(10_000)) }))
        assertEquals(25, pageSize(buildJsonObject { put("page_size", JsonPrimitive(25)) }))
        assertTrue(changedFields(UiScript(name = "x"), UiScript(name = "y")).contains("name"))
    }
}
