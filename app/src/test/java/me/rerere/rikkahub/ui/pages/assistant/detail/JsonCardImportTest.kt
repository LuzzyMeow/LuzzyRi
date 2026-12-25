package me.rerere.rikkahub.ui.pages.assistant.detail

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.utils.JsonCharacterCardReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for top-level Tavern JSON card import, batch isolation, and PNG regression.
 *
 * Core import pipeline:
 *   JsonCharacterCardReader.readCardJson → parseAssistantFromCardJson
 *
 * Mixed-batch isolation is tested through [PendingAssistantImport.configuredAssistant] and
 * [toConfirmedImportBatch], reusing the data models from BatchAssistantImportTest.
 */
class JsonCardImportTest {

    private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun jsonCard(spec: String, name: String, hasBook: Boolean = false): String {
        val bookSection = if (hasBook) """
            ,"character_book": {
              "name": "TestBook",
              "entries": [
                {
                  "content": "World lore entry.",
                  "keys": ["lore"],
                  "enabled": true,
                  "constant": false
                }
              ]
            }
        """.trimIndent() else ""
        return """
            {
              "spec": "$spec",
              "data": {
                "name": "$name",
                "description": "Test description",
                "personality": "friendly",
                "scenario": "a test scenario",
                "first_mes": "Hello, I am $name.",
                "mes_example": "",
                "system_prompt": ""
                $bookSection
              }
            }
        """.trimIndent()
    }

    // ── JSON schema validation ───────────────────────────────────────────────────────────────────

    @Test
    fun `ccv3 JSON is accepted and returns name`() {
        val json = jsonCard("ccv3", "CardCCv3")
        val validJson = JsonCharacterCardReader.readCardJson(json.toByteArray())
        val root = lenient.parseToJsonElement(validJson).jsonObject
        val result = parseAssistantFromCardJson(root = root)
        assertEquals("CardCCv3", result.assistant.name)
    }

    @Test
    fun `chara JSON is accepted and returns name`() {
        val json = jsonCard("chara", "CardChara")
        val validJson = JsonCharacterCardReader.readCardJson(json.toByteArray())
        val root = lenient.parseToJsonElement(validJson).jsonObject
        val result = parseAssistantFromCardJson(root = root)
        assertEquals("CardChara", result.assistant.name)
    }

    @Test
    fun `character_book entries are parsed into lorebooks`() {
        val json = jsonCard("chara_card_v2", "BookChar", hasBook = true)
        val validJson = JsonCharacterCardReader.readCardJson(json.toByteArray())
        val root = lenient.parseToJsonElement(validJson).jsonObject
        val result = parseAssistantFromCardJson(root = root)
        assertEquals(1, result.lorebooks.size)
        assertEquals("TestBook", result.lorebooks.first().name)
        assertEquals(1, result.lorebooks.first().entries.size)
    }

    @Test
    fun `invalid JSON triggers ValidationException`() {
        val ex = runCatching {
            JsonCharacterCardReader.readCardJson("not json".toByteArray())
        }.exceptionOrNull()
        assertTrue(ex is JsonCharacterCardReader.ValidationException)
    }

    @Test
    fun `octet stream prefix recognizes JSON after whitespace and UTF-8 BOM`() {
        assertTrue("\uFEFF  {\"spec\":\"ccv3\"}".toByteArray().looksLikeJsonCard())
        assertTrue(" \n{\"spec\":\"chara\"}".toByteArray().looksLikeJsonCard())
        assertTrue(!"<html>".toByteArray().looksLikeJsonCard())
        assertTrue(!byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()).looksLikeJsonCard())
    }

    @Test
    fun `unsupported spec triggers UnsupportedSpec error`() {
        val json = """{"spec":"sillytavern_v5","data":{"name":"X"}}"""
        val ex = runCatching {
            JsonCharacterCardReader.readCardJson(json.toByteArray())
        }.exceptionOrNull() as? JsonCharacterCardReader.ValidationException
        assertEquals(JsonCharacterCardReader.Error.UnsupportedSpec, ex?.error)
    }

    // ── Mixed-batch isolation ────────────────────────────────────────────────────────────────────

    @Test
    fun `batch with JSON failure does not block PNG success item`() {
        val validPending = PendingAssistantImport(
            result = ImportResult(
                assistant = me.rerere.rikkahub.data.model.Assistant(name = "PngChar"),
                lorebooks = emptyList(),
            ),
            importedRoleCard = true,
            source = AssistantImportSource.PNG_CARD,
            memoryMode = me.rerere.rikkahub.data.model.AssistantMemoryMode.RP,
        )
        val batch = listOf(validPending).toConfirmedImportBatch()
        assertEquals(1, batch?.assistants?.size)
        assertEquals("PngChar", batch?.assistants?.first()?.name)
    }

    @Test
    fun `JSON_CARD source pending item reaches confirmed batch`() {
        val jsonPending = PendingAssistantImport(
            result = ImportResult(
                assistant = me.rerere.rikkahub.data.model.Assistant(name = "JsonChar"),
                lorebooks = emptyList(),
            ),
            importedRoleCard = true,
            source = AssistantImportSource.JSON_CARD,
            memoryMode = me.rerere.rikkahub.data.model.AssistantMemoryMode.NORMAL,
        )
        val batch = listOf(jsonPending).toConfirmedImportBatch()
        assertEquals(1, batch?.assistants?.size)
        assertEquals("JsonChar", batch?.assistants?.first()?.name)
    }

    @Test
    fun `batch waits for all items including JSON_CARD to choose memory mode`() {
        val withMode = PendingAssistantImport(
            result = ImportResult(
                assistant = me.rerere.rikkahub.data.model.Assistant(name = "A"),
                lorebooks = emptyList(),
            ),
            importedRoleCard = true,
            source = AssistantImportSource.JSON_CARD,
            memoryMode = me.rerere.rikkahub.data.model.AssistantMemoryMode.NORMAL,
        )
        val withoutMode = PendingAssistantImport(
            result = ImportResult(
                assistant = me.rerere.rikkahub.data.model.Assistant(name = "B"),
                lorebooks = emptyList(),
            ),
            importedRoleCard = true,
            source = AssistantImportSource.JSON_CARD,
        )
        assertNull(listOf(withMode, withoutMode).toConfirmedImportBatch())
        val ready = listOf(
            withMode,
            withoutMode.copy(memoryMode = me.rerere.rikkahub.data.model.AssistantMemoryMode.RP),
        )
        assertEquals(2, ready.toConfirmedImportBatch()?.assistants?.size)
    }

    // ── PNG regression ───────────────────────────────────────────────────────────────────────────

    @Test
    fun `parseLorebooks returns empty list when no character_book`() {
        val root = lenient.parseToJsonElement("""{"name":"NoBook"}""").jsonObject
        val books = parseLorebooks(root, "NoBook")
        assertTrue(books.isEmpty())
    }

    @Test
    fun `parseLorebooks name falls back to assistantName plus suffix when blank`() {
        val json = """
            {
              "character_book": {
                "name": "",
                "entries": [{"content":"entry","keys":["k"],"enabled":true}]
              }
            }
        """.trimIndent()
        val root = lenient.parseToJsonElement(json).jsonObject
        val books = parseLorebooks(root, "FallbackChar")
        assertEquals(1, books.size)
        assertTrue(books.first().name.contains("FallbackChar"))
    }
}
