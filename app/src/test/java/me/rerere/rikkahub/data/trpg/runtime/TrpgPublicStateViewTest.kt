package me.rerere.rikkahub.data.trpg.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgPublicStateViewTest {
    @Test
    fun modelProjectionOmitsHiddenWorldFactsAndIncludesVisibleState() {
        val projected = TrpgPublicStateView.project(
            """{
                "schemaVersion":1,
                "playNo":7,
                "locationId":"harbor",
                "hp":12,
                "inventory":[{"templateId":"lamp","quantity":1}],
                "quests":[{"questId":"public_task","status":"ACTIVE"},{"questId":"secret_task","status":"HIDDEN"}],
                "clues":[{"clueId":"found_note","status":"REVEALED"},{"clueId":"secret_note","status":"HIDDEN"}],
                "npcs":[{"npcId":"known_dockhand","known":true},{"npcId":"unknown_contact","known":false}],
                "statuses":[{"targetId":"pc","effectDefId":"inspired"},{"targetId":"hidden_contact","effectDefId":"secret_curse"},{"targetId":"known_dockhand","effectDefId":"watched"}],
                "flags":{"secret_door_open":true},
                "eventOutcomes":[{"eventId":"hidden_event","outcome":"TRIGGERED"}],
                "chapterOutcomes":[{"chapterId":"active","outcome":"ACTIVE"},{"chapterId":"locked","outcome":"LOCKED"}],
                "privateNote":"never send"
            }""".trimIndent()
        )

        assertTrue(projected.contains("harbor"))
        assertTrue(projected.contains("public_task"))
        assertTrue(projected.contains("found_note"))
        assertTrue(projected.contains("known_dockhand"))
        assertTrue(projected.contains("inspired"))
        assertTrue(projected.contains("watched"))
        assertTrue(projected.contains("active"))
        assertFalse(projected.contains("secret_task"))
        assertFalse(projected.contains("secret_note"))
        assertFalse(projected.contains("unknown_contact"))
        assertFalse(projected.contains("secret_door_open"))
        assertFalse(projected.contains("hidden_event"))
        assertFalse(projected.contains("locked"))
        assertFalse(projected.contains("privateNote"))
        assertFalse(projected.contains("hidden_contact"))
        assertFalse(projected.contains("secret_curse"))
    }
}
