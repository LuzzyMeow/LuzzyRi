package me.rerere.rikkahub.data.trpg.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgTurnParsingTest {
    @Test
    fun committedPublicTurnParserReadsNestedPublicResultAndEnvelope() {
        val raw = """
            {
              "schemaVersion": 1,
              "kind": "committed-public-turn",
              "publicResult": {
                "actionText": "调查灯下桌面",
                "degree": "SUCCESS",
                "roll": {"rawFace": 12, "total": 16, "dc": 14},
                "publicFacts": ["桌面有潮汐暗号"],
                "changes": [{"resource": "SAN", "before": 6, "after": 5}],
                "openedChapter": "chapter-2",
                "closedChapter": null,
                "endingId": null
              },
              "narration": {"body": "你在灯下发现一行潮汐暗号。"}
            }
        """.trimIndent()
        val parsed = TrpgCommittedTurnJsonParser.parse(raw)
        assertEquals("调查灯下桌面", parsed.actionText)
        assertEquals("你在灯下发现一行潮汐暗号。", parsed.narration)
        assertEquals(listOf("桌面有潮汐暗号"), parsed.facts)
        assertEquals("d20=12 总值=16 DC=14", parsed.rollSummary)
        assertEquals(listOf("SAN 6 → 5"), parsed.changes)
        assertEquals("chapter-2", parsed.openedChapter)
        assertTrue(parsed.closedChapter == null)
    }

    @Test
    fun committedPublicTurnParserIgnoresNullEnvelopeFields() {
        val raw = """
            {
              "schemaVersion": 1,
              "kind": "committed-public-turn",
              "publicResult": {
                "actionText": null,
                "degree": null,
                "roll": null,
                "publicFacts": [null, "事实"],
                "changes": [null, {"resource": "SAN", "before": 6, "after": null}],
                "openedChapter": null,
                "closedChapter": null,
                "endingId": null
              },
              "narration": {"body": null}
            }
        """.trimIndent()
        val parsed = TrpgCommittedTurnJsonParser.parse(raw)
        assertEquals("", parsed.actionText)
        assertEquals("", parsed.narration)
        assertEquals(listOf("事实"), parsed.facts)
        assertTrue(parsed.rollSummary == null)
        assertEquals(listOf("SAN 6"), parsed.changes)
        assertTrue(parsed.openedChapter == null)
        assertTrue(parsed.endingId == null)
    }
}
