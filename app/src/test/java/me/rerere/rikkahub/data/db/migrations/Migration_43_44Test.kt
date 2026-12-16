package me.rerere.rikkahub.data.db.migrations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Migration_43_44Test {
    @Test
    fun existingTitlesArePreservedAndBlankDraftsRemainEligibleForAutomaticTitles() {
        assertEquals(2, MIGRATION_43_44_STATEMENTS.size)
        assertTrue(MIGRATION_43_44_STATEMENTS[0].contains("DEFAULT 1"))
        assertTrue(MIGRATION_43_44_STATEMENTS[1].contains("WHERE trim(title) = ''"))
    }
}
