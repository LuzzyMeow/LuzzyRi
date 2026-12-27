package me.rerere.rikkahub.data.trpg.runtime

import me.rerere.rikkahub.data.trpg.domain.CheckRequestV1
import me.rerere.rikkahub.data.trpg.domain.CheckDefV1
import me.rerere.rikkahub.data.trpg.domain.Difficulty
import me.rerere.rikkahub.data.trpg.domain.IdPattern
import me.rerere.rikkahub.data.trpg.domain.TrpgAttribute
import me.rerere.rikkahub.data.trpg.domain.TrpgCheckRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgToolSchemaTest {
    @Test
    fun `equivalent argument order normalizes to one callKey`() {
        val first = TrpgToolSchema.validate(
            TrpgValidatedToolCall.TOOL_CHECK,
            """{"targetId":"target-1","checkRef":"check-1","checkDefId":"def-1"}""",
        )
        val second = TrpgToolSchema.validate(
            TrpgValidatedToolCall.TOOL_CHECK,
            """{"checkDefId":"def-1","targetId":"target-1","checkRef":"check-1"}""",
        )
        assertEquals(first.canonicalArgsJson, second.canonicalArgsJson)
        assertEquals(
            TrpgToolSchema.callKey("turn-1", 0, 0, first),
            TrpgToolSchema.callKey("turn-1", 0, 0, second),
        )
    }

    @Test
    fun `changing ordinal step turn or args changes callKey`() {
        val check = TrpgToolSchema.validate(
            TrpgValidatedToolCall.TOOL_CHECK,
            """{"checkRef":"check-1","checkDefId":"def-1"}""",
        )
        val base = TrpgToolSchema.callKey("turn-1", 0, 0, check)
        assertNotEquals(base, TrpgToolSchema.callKey("turn-1", 1, 0, check))
        assertNotEquals(base, TrpgToolSchema.callKey("turn-1", 0, 1, check))
        assertNotEquals(base, TrpgToolSchema.callKey("turn-2", 0, 0, check))
        val different = TrpgToolSchema.validate(
            TrpgValidatedToolCall.TOOL_CHECK,
            """{"checkRef":"check-2","checkDefId":"def-1"}""",
        )
        assertNotEquals(base, TrpgToolSchema.callKey("turn-1", 0, 0, different))
    }

    @Test
    fun `read and propose schemas reject extra properties and bad enums`() {
        val extra = runCatching {
            TrpgToolSchema.validate(
                TrpgValidatedToolCall.TOOL_READ,
                """{"section":"SCENE","effect":"hp+1"}""",
            )
        }.exceptionOrNull() as? TrpgRuntimeException
        assertEquals("INVALID_ARGS", extra?.code)

        val badEnum = runCatching {
            TrpgToolSchema.validate(
                TrpgValidatedToolCall.TOOL_READ,
                """{"section":"HIDDEN"}""",
            )
        }.exceptionOrNull() as? TrpgRuntimeException
        assertEquals("INVALID_ARGS", badEnum?.code)

        val propose = TrpgToolSchema.validate(
            TrpgValidatedToolCall.TOOL_PROPOSE,
            """{"optionRef":"opt-1"}""",
        ) as TrpgValidatedToolCall.Propose
        assertEquals("""{"optionRef":"opt-1","text":null}""", propose.canonicalArgsJson)
    }

    @Test
    fun `unknown tool and oversized arguments are rejected`() {
        val unknown = runCatching {
            TrpgToolSchema.validate("trpg_commit", """{}""")
        }.exceptionOrNull() as? TrpgRuntimeException
        assertEquals("UNKNOWN_TOOL", unknown?.code)

        val oversized = runCatching {
            TrpgToolSchema.validate(
                TrpgValidatedToolCall.TOOL_PROPOSE,
                """{"optionRef":"opt-1","text":"${"x".repeat(2_100)}"}""",
            )
        }.exceptionOrNull() as? TrpgRuntimeException
        assertTrue(oversized?.code == "INVALID_ARGS")
    }

    @Test
    fun `checkRef fits the domain id pattern and resolves a roll`() {
        val checkDef = CheckDefV1(
            checkDefId = "read-letter-check",
            attribute = TrpgAttribute.INT,
            skillId = "lore",
            difficulty = Difficulty.EASY,
        )
        val checkRef = TrpgToolSchema.checkRef("turn-" + "a".repeat(48), checkDef.checkDefId)
        assertTrue("checkRef must match IdPattern but was $checkRef", IdPattern.matches(checkRef))
        val receipt = TrpgCheckRules.resolve(
            CheckRequestV1(
                checkDef = checkDef,
                attributes = me.rerere.rikkahub.data.trpg.domain.Attributes(STR = 3, DEX = 3, INT = 4, PER = 3, WIL = 2),
                skillRanks = mapOf("lore" to 1),
                storyRankCap = 1,
            ),
            rawFace = 12,
            checkRef = checkRef,
        )
        assertEquals(checkRef, receipt.checkRef)
    }
}
