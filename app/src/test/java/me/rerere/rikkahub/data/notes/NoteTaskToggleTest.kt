package me.rerere.rikkahub.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoteTaskToggleTest {
    @Test
    fun `toggles requested task and preserves other lines`() {
        val source = "- [ ] first\n- [x] second\n- [ ] third"
        assertEquals("- [x] first\n- [x] second\n- [ ] third", NoteMarkdownParser.toggleTaskCheckbox(source, 0))
        assertEquals("- [ ] first\n- [ ] second\n- [ ] third", NoteMarkdownParser.toggleTaskCheckbox(source, 1))
        assertEquals(3, NoteMarkdownParser.countTaskCheckboxes(source))
    }

    @Test
    fun `ignores task-like lines inside fenced code`() {
        val source = "```md\n- [ ] fake\n```\n- [ ] real"
        assertEquals("- [x] real", NoteMarkdownParser.toggleTaskCheckbox(source, 0)?.substringAfter("```\n"))
        assertEquals(1, NoteMarkdownParser.countTaskCheckboxes(source))
    }

    @Test
    fun `returns null when index is out of range`() {
        assertNull(NoteMarkdownParser.toggleTaskCheckbox("- [ ] only", 2))
    }
}
