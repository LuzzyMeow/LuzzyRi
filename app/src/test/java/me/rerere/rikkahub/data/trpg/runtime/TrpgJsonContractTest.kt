package me.rerere.rikkahub.data.trpg.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgJsonContractTest {
    @Test
    fun `object keys are ordered by Unicode code point`() {
        val supplementary = "\uD800\uDC00"
        val bmpPrivate = "\uE000"
        val encoded = TrpgJson.encode(mapOf(supplementary to 1, bmpPrivate to 2))
        assertTrue(encoded.indexOf(bmpPrivate) < encoded.indexOf(supplementary))
    }

    @Test
    fun `normalized key collisions and floating values are rejected`() {
        val collision = runCatching {
            TrpgJson.encode(mapOf("e\u0301" to 1, "\u00e9" to 2))
        }.exceptionOrNull() as? TrpgRuntimeException
        assertEquals("CANONICAL_JSON_KEY_COLLISION", collision?.code)

        val floating = runCatching {
            TrpgJson.encode(mapOf("value" to 1.5))
        }.exceptionOrNull() as? TrpgRuntimeException
        assertEquals("CANONICAL_JSON_FLOAT", floating?.code)
    }

    @Test
    fun `explicit nulls are retained and strings are normalized`() {
        val encoded = TrpgJson.encode(mapOf("b" to null, "a" to "e\u0301"))
        assertEquals("""{"a":"é","b":null}""", encoded)
    }
}
