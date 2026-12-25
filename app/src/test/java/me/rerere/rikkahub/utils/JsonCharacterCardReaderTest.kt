package me.rerere.rikkahub.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class JsonCharacterCardReaderTest {

    private fun minimalCard(spec: String, name: String = "TestChar"): String = """
        {
          "spec": "$spec",
          "data": {
            "name": "$name",
            "description": "A test character.",
            "personality": "",
            "scenario": "",
            "first_mes": "Hello!",
            "mes_example": ""
          }
        }
    """.trimIndent()

    @Test
    fun `valid ccv3 spec is accepted`() {
        val json = minimalCard("ccv3")
        val result = JsonCharacterCardReader.readCardJson(json.toByteArray())
        assertNotNull(result)
        assertTrue(result.contains("\"ccv3\""))
    }

    @Test
    fun `valid chara spec is accepted`() {
        val json = minimalCard("chara")
        val result = JsonCharacterCardReader.readCardJson(json.toByteArray())
        assertNotNull(result)
    }

    @Test
    fun `valid chara_card_v2 spec is accepted`() {
        val json = minimalCard("chara_card_v2")
        val result = JsonCharacterCardReader.readCardJson(json.toByteArray())
        assertNotNull(result)
    }

    @Test
    fun `valid chara_card_v3 spec is accepted`() {
        val json = minimalCard("chara_card_v3")
        val result = JsonCharacterCardReader.readCardJson(json.toByteArray())
        assertNotNull(result)
    }

    @Test(expected = JsonCharacterCardReader.ValidationException::class)
    fun `missing spec field throws MissingSpec`() {
        val json = """{"data":{"name":"X"}}"""
        JsonCharacterCardReader.readCardJson(json.toByteArray())
    }

    @Test
    fun `missing spec error is MissingSpec variant`() {
        val json = """{"data":{"name":"X"}}"""
        val ex = runCatching {
            JsonCharacterCardReader.readCardJson(json.toByteArray())
        }.exceptionOrNull() as? JsonCharacterCardReader.ValidationException
        assertEquals(JsonCharacterCardReader.Error.MissingSpec, ex?.error)
    }

    @Test
    fun `unknown spec throws UnsupportedSpec`() {
        val json = """{"spec":"some_unknown_v99","data":{"name":"X"}}"""
        val ex = runCatching {
            JsonCharacterCardReader.readCardJson(json.toByteArray())
        }.exceptionOrNull() as? JsonCharacterCardReader.ValidationException
        assertEquals(JsonCharacterCardReader.Error.UnsupportedSpec, ex?.error)
        assertEquals("some_unknown_v99", ex?.detail)
    }

    @Test
    fun `invalid json throws InvalidJson`() {
        val ex = runCatching {
            JsonCharacterCardReader.readCardJson("not json at all".toByteArray())
        }.exceptionOrNull() as? JsonCharacterCardReader.ValidationException
        assertEquals(JsonCharacterCardReader.Error.InvalidJson, ex?.error)
    }

    @Test
    fun `json array root throws NotObject`() {
        val ex = runCatching {
            JsonCharacterCardReader.readCardJson("[1,2,3]".toByteArray())
        }.exceptionOrNull() as? JsonCharacterCardReader.ValidationException
        assertEquals(JsonCharacterCardReader.Error.NotObject, ex?.error)
    }

    @Test
    fun `oversized input throws TooLarge`() {
        val oversized = ByteArray((JsonCharacterCardReader.MAX_JSON_BYTES + 1).toInt()) { 'x'.code.toByte() }
        val ex = runCatching {
            JsonCharacterCardReader.readCardJson(oversized)
        }.exceptionOrNull() as? JsonCharacterCardReader.ValidationException
        assertEquals(JsonCharacterCardReader.Error.TooLarge, ex?.error)
    }

    @Test
    fun `deeply nested json throws TooDeep`() {
        val nested = buildString {
            repeat(JsonCharacterCardReader.MAX_JSON_DEPTH + 5) { append("""{"a":""") }
            append("1")
            repeat(JsonCharacterCardReader.MAX_JSON_DEPTH + 5) { append("}") }
        }
        val wrapped = """{"spec":"chara","data":$nested}"""
        val ex = runCatching {
            JsonCharacterCardReader.readCardJson(wrapped.toByteArray())
        }.exceptionOrNull() as? JsonCharacterCardReader.ValidationException
        assertEquals(JsonCharacterCardReader.Error.TooDeep, ex?.error)
    }

    @Test
    fun `input stream variant produces same result as byte array`() {
        val json = minimalCard("ccv3", "StreamChar")
        val fromBytes = JsonCharacterCardReader.readCardJson(json.toByteArray())
        val fromStream = JsonCharacterCardReader.readCardJson(json.byteInputStream())
        assertEquals(fromBytes, fromStream)
    }

    @Test
    fun `spec matching is case insensitive`() {
        val json = minimalCard("CCv3")
        val result = JsonCharacterCardReader.readCardJson(json.toByteArray())
        assertNotNull(result)
    }
}
