package me.rerere.rikkahub.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteOutlineTest {
    @Test
    fun `outline extracts atx and setext headings with original offsets`() {
        val markdown = """
            ---
            tags: [ignored]
            # not a heading
            ---
            # Title
            intro
            Subheading
            ----------
            ~~~
            # hidden in fence
            ~~~
            `# hidden inline`
        """.trimIndent()

        val outline = extractNoteOutline(markdown)

        assertEquals(listOf("Title", "Subheading"), outline.map { it.title })
        assertEquals(listOf(1, 2), outline.map { it.level })
        assertEquals(markdown.indexOf("# Title"), outline[0].offset)
        assertEquals(markdown.indexOf("Subheading"), outline[1].offset)
    }

    @Test
    fun `preview sections hide frontmatter and keep heading indexes`() {
        val markdown = "---\ntitle: test\n---\n# One\nbody\n## Two\nmore"

        val sections = buildNotePreviewSections(markdown)

        assertEquals(listOf(0, 1), sections.mapNotNull { it.headingIndex })
        assertEquals("One", sections.first().heading?.title)
        assertTrue(sections.first().markdown.startsWith("# One"))
        assertFalse(sections.first().markdown.contains("title: test"))
        assertTrue(sections.last().markdown.contains("## Two"))
    }
}
