package me.rerere.rikkahub.ui.pages.note

import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.parseMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AntheiaNoteCalloutTest {
    @Test
    fun `callout markers survive parser and keep their kind`() {
        val markdown = """
            > [!NOTE]
            > 这是一个 Note 提示块。
        """.trimIndent()

        val protected = protectAntheiaCallouts(markdown)
        val document = parseMarkdown(protected)
        val quote = document.blocks.single() as MarkdownBlock.Quote
        val (kind, children) = detectAntheiaCallout(quote.children)!!

        assertEquals(NoteCalloutKind.NOTE, kind)
        val paragraph = children.single() as MarkdownBlock.Paragraph
        val text = paragraph.content.joinToString("") { inlinePlainText(it) }
        assertEquals("这是一个 Note 提示块。", text)
    }

    @Test
    fun `callout preprocessing ignores fenced code`() {
        val markdown = """
            ```markdown
            > [!WARNING]
            > example
            ```

            > [!TIP]
            > real callout
        """.trimIndent()

        val protected = protectAntheiaCallouts(markdown)
        assertTrue(protected.contains("> [!WARNING]"))
        assertTrue(protected.contains("> real callout"))
        assertTrue(protected != markdown)

        val blocks = parseMarkdown(protected).blocks
        val quote = blocks.filterIsInstance<MarkdownBlock.Quote>().single()
        val (kind, _) = detectAntheiaCallout(quote.children)!!
        assertEquals(NoteCalloutKind.TIP, kind)
    }

    @Test
    fun `antheia table drops only trailing fully blank columns`() {
        val parsed = parseMarkdown("| 书名 | 作者 | 进度 |\n| --- | --- | --- |\n| 三体 | 刘慈欣 | 读完 |")
        val table = parsed.blocks.single() as MarkdownBlock.Table
        assertEquals(3, antheiaTableColumnCount(table))

        val p = parseMarkdown("| A | B | C |\n| --- | --- | --- |\n| 1 | 2 |  |")
        val t = p.blocks.single() as MarkdownBlock.Table
        // 只有表头有 C 时 C 是数据列，不能裁掉。
        assertEquals(
            maxOf(t.header.size, t.rows.maxOfOrNull { it.size } ?: 0),
            antheiaTableColumnCount(t),
        )
    }
}
