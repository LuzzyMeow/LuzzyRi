package me.rerere.rikkahub.ui.components.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class FilesPickerEntryCountTest {
    @Test
    fun `only rendered entries are counted after workspace and cwd entries were removed`() {
        assertEquals(1, filesPickerEntryCount(false, false, false))
        assertEquals(2, filesPickerEntryCount(true, false, false))
        assertEquals(2, filesPickerEntryCount(false, true, false))
        assertEquals(2, filesPickerEntryCount(false, false, true))
        assertEquals(4, filesPickerEntryCount(true, true, true))
        assertEquals(2, filesPickerEntryCount(false, false, false, showReplyTruncationProtection = true))
        assertEquals(5, filesPickerEntryCount(true, true, true, showReplyTruncationProtection = true))
    }
}
