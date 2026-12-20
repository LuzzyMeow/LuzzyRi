package me.rerere.rikkahub.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteMarkdownBlocksTest {
    @Test
    fun `blocks preserve source offsets and mixed document order`() {
        val markdown = "# 标题\n\n第一段\n第二行\n\n| A | B |\n| --- | --- |\n| 1 | 2 |\n\n```kotlin\nval x = 1\n```\n\n- 项一\n- 项二"
        val blocks = splitNoteMarkdownBlocks(markdown)
        assertEquals(
            listOf(
                NoteMarkdownBlockKind.HEADING,
                NoteMarkdownBlockKind.PARAGRAPH,
                NoteMarkdownBlockKind.TABLE,
                NoteMarkdownBlockKind.CODE,
                NoteMarkdownBlockKind.LIST,
            ),
            blocks.map { it.kind },
        )
        blocks.forEach { block ->
            assertEquals(block.text, markdown.substring(block.start, block.end))
        }
        assertTrue(markdown.substring(blocks[0].start, blocks[1].start).contains("\n\n"))
    }

    @Test
    fun `frontmatter and math blocks stay intact`() {
        val markdown = "---\ntags:\n  - demo\n---\n\n$$\na+b\n$$\n\n正文"
        val blocks = splitNoteMarkdownBlocks(markdown)
        assertEquals(
            listOf(
                NoteMarkdownBlockKind.FRONTMATTER,
                NoteMarkdownBlockKind.MATH,
                NoteMarkdownBlockKind.PARAGRAPH,
            ),
            blocks.map { it.kind },
        )
        assertEquals("正文", blocks.last().text)
    }

    @Test
    fun `active block kind follows edited source`() {
        assertEquals(NoteMarkdownBlockKind.HEADING, noteMarkdownBlockKind("# 新标题"))
        assertEquals(NoteMarkdownBlockKind.CODE, noteMarkdownBlockKind("```\ncode\n```"))
        assertEquals(NoteMarkdownBlockKind.TABLE, noteMarkdownBlockKind("| A | B |\n| --- | --- |"))
    }
}
