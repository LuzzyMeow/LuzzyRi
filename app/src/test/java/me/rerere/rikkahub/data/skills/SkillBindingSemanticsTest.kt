package me.rerere.rikkahub.data.skills

import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillBindingSemanticsTest {
    @Test
    fun `binding enables by default and disabling keeps the binding`() {
        val bound = Assistant(name = "role").withNormalizedSkillBinding("alpha", bound = true)
        assertEquals(setOf("alpha"), bound.boundSkills)
        assertEquals(setOf("alpha"), bound.enabledSkills)
        assertTrue(bound.hasSkillBinding("alpha"))
        assertTrue(bound.isSkillEnabled("alpha"))

        val disabled = bound.withNormalizedSkillEnabled("alpha", enabled = false)
        assertEquals(setOf("alpha"), disabled.boundSkills)
        assertTrue(disabled.enabledSkills.isEmpty())
        assertTrue(disabled.hasSkillBinding("alpha"))
        assertFalse(disabled.isSkillEnabled("alpha"))

        val reenabled = disabled.withNormalizedSkillEnabled("alpha", enabled = true)
        assertEquals(setOf("alpha"), reenabled.boundSkills)
        assertEquals(setOf("alpha"), reenabled.enabledSkills)
    }

    @Test
    fun `unbinding removes both bound and enabled entries`() {
        val disabled = Assistant(
            name = "role",
            boundSkills = setOf("alpha", "beta"),
            enabledSkills = setOf("alpha"),
        )
        val unbound = disabled.withNormalizedSkillBinding("alpha", bound = false)
        assertEquals(setOf("beta"), unbound.boundSkills)
        assertTrue(unbound.enabledSkills.isEmpty())
        assertFalse(unbound.hasSkillBinding("alpha"))

        val unboundPaused = disabled.withNormalizedSkillBinding("beta", bound = false)
        assertEquals(setOf("alpha"), unboundPaused.boundSkills)
        assertEquals(setOf("alpha"), unboundPaused.enabledSkills)
    }

    @Test
    fun `normalization falls back to legacy enabled set and drops unbound enabled entries`() {
        val legacy = Assistant(name = "legacy", enabledSkills = setOf("alpha"))
        val (bound, enabled) = legacy.normalizedSkillBindingSets()
        assertEquals(setOf("alpha"), bound)
        assertEquals(setOf("alpha"), enabled)
        assertTrue(legacy.hasSkillBinding("alpha"))

        val inconsistent = Assistant(
            name = "role",
            boundSkills = setOf("paused"),
            enabledSkills = setOf("paused", "stale"),
        )
        val (normalizedBound, normalizedEnabled) = inconsistent.normalizedSkillBindingSets()
        assertEquals(setOf("paused"), normalizedBound)
        assertEquals(setOf("paused"), normalizedEnabled)
    }

    @Test
    fun `enabling an unbound skill does not create a binding and keeps bound disabled intact`() {
        val paused = Assistant(
            name = "role",
            boundSkills = setOf("paused"),
            enabledSkills = emptySet(),
        )
        val untouched = paused.withNormalizedSkillEnabled("other", enabled = true)
        assertEquals(setOf("paused"), untouched.boundSkills)
        assertTrue(untouched.enabledSkills.isEmpty())
    }

    @Test
    fun `pruning missing skills removes orphans but keeps bound disabled skills`() {
        val assistant = Assistant(
            name = "role",
            boundSkills = setOf("paused", "missing-bound"),
            enabledSkills = setOf("missing-enabled"),
        )
        val pruned = assistant.pruneMissingSkillBindings(setOf("paused"))
        assertEquals(setOf("paused"), pruned.boundSkills)
        assertTrue(pruned.enabledSkills.isEmpty())
        assertTrue(pruned.hasSkillBinding("paused"))
        assertFalse(pruned.hasSkillBinding("missing-bound"))

        val unchanged = pruned.pruneMissingSkillBindings(setOf("paused"))
        assertTrue(unchanged === pruned)
    }
}
