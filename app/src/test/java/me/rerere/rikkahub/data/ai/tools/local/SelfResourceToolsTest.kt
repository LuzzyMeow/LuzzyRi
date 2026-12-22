package me.rerere.rikkahub.data.ai.tools.local

import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfResourceToolsTest {
    @Test
    fun `requireSkillBound accepts bound disabled skill`() {
        val owner = Assistant(
            name = "role",
            boundSkills = setOf("paused"),
            enabledSkills = emptySet(),
        )
        requireSkillBound(owner, "paused")
    }

    @Test
    fun `requireSkillBound rejects orphan enabled and legacy enabled only entries`() {
        val orphaned = Assistant(
            name = "role",
            boundSkills = setOf("bound"),
            enabledSkills = setOf("bound", "orphan"),
        )
        val orphanError = runCatching { requireSkillBound(orphaned, "orphan") }.exceptionOrNull()
        assertTrue(orphanError is SelfResourceToolException)
        assertEquals("permission_denied", (orphanError as SelfResourceToolException).code)

        val legacy = Assistant(name = "role", enabledSkills = setOf("legacy"))
        val legacyError = runCatching { requireSkillBound(legacy, "legacy") }.exceptionOrNull()
        assertTrue(legacyError is SelfResourceToolException)
        assertEquals("permission_denied", (legacyError as SelfResourceToolException).code)
    }
}
