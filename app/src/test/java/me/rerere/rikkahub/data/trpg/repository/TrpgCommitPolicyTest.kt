package me.rerere.rikkahub.data.trpg.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgCommitPolicyTest {
    @Test
    fun `small patches are preserved and checkpointed every 32 commits`() {
        val decision = TrpgCommitPolicy.decidePatch("""{"b":1,"a":2}""")
        assertEquals("""{"a":2,"b":1}""", decision.canonicalPatch)
        assertFalse(decision.overPatchLimit)
        assertFalse(TrpgCommitPolicy.shouldSnapshot(1, decision))
        assertFalse(TrpgCommitPolicy.shouldSnapshot(31, decision))
        assertTrue(TrpgCommitPolicy.shouldSnapshot(32, decision))
    }

    @Test
    fun `patch over eight KiB is replaced by a checkpoint`() {
        val decision = TrpgCommitPolicy.decidePatch("""{"ops":["${"x".repeat(9_000)}"]}""")
        assertNull(decision.canonicalPatch)
        assertTrue(decision.overPatchLimit)
        assertTrue(decision.patchBytes > 8_192)
        assertTrue(TrpgCommitPolicy.shouldSnapshot(1, decision))
    }

    @Test
    fun `missing patch always requires a snapshot`() {
        val decision = TrpgCommitPolicy.decidePatch(null)
        assertNull(decision.canonicalPatch)
        assertFalse(decision.overPatchLimit)
        assertTrue(TrpgCommitPolicy.shouldSnapshot(1, decision))
    }
}
