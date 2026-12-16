package me.rerere.rikkahub.ui.pages.knowledge

import androidx.compose.ui.text.style.TextDecoration
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.MarkdownInline
import me.rerere.bettertext.markdown.parseMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 双行工具栏新增动作的纯函数单测。
 *
 * 参考图要求 H1/H2/H3、勾选框、表格这些能力。标题是「替换级别」而不是「叠加前缀」，
 * 勾选框是三态（未勾 → 勾上 → 去掉），表格是生成 GFM 骨架；撤销/重做是两条快照栈。
 * 这些都放在纯函数里，便于精确断言。
 */
class MarkdownToolbarTest {

    // ---- 标题级别 ----

    @Test
    fun `光标所在行没有标题标记时级别为 0`() {
        assertEquals(0, markdownHeadingLevelAt("hello", 2))
        assertEquals(0, markdownHeadingLevelAt("", 0))
    }

    @Test
    fun `光标所在行按井号数量给出标题级别`() {
        assertEquals(1, markdownHeadingLevelAt("# title", 0))
        assertEquals(3, markdownHeadingLevelAt("### title", 6))
        assertEquals(0, markdownHeadingLevelAt("a\nplain", 3))
        assertEquals(2, markdownHeadingLevelAt("a\n## 二级", 4))
    }

    @Test
    fun `正文行加一级标题`() {
        val edit = setMarkdownHeadingLevel(text = "hello", selectionStart = 0, selectionEnd = 0, level = 1)
        assertEquals("# hello", edit.text)
        assertEquals(2, edit.selectionStart)
        assertEquals(2, edit.selectionEnd)
    }

    @Test
    fun `已是二级标题改成一级标题是替换不是叠加`() {
        val edit = setMarkdownHeadingLevel(text = "## title", selectionStart = 0, selectionEnd = 0, level = 1)
        assertEquals("# title", edit.text)
        assertEquals(0, edit.selectionStart)
    }

    @Test
    fun `级别 0 去掉标题标记回到正文`() {
        val edit = setMarkdownHeadingLevel(text = "# title", selectionStart = 0, selectionEnd = 0, level = 0)
        assertEquals("title", edit.text)
        assertEquals(0, edit.selectionStart)
    }

    @Test
    fun `选区覆盖多行时每行都带上下同级标题`() {
        val edit = setMarkdownHeadingLevel(text = "a\nb", selectionStart = 0, selectionEnd = 3, level = 2)
        assertEquals("## a\n## b", edit.text)
        assertEquals(3, edit.selectionStart)
        assertEquals(9, edit.selectionEnd)
    }

    // ---- 勾选框 ----

    @Test
    fun `普通行插入未勾选的勾选框`() {
        val edit = toggleMarkdownCheckbox(text = "todo", selectionStart = 0, selectionEnd = 0)
        assertEquals("- [ ] todo", edit.text)
        assertEquals(6, edit.selectionStart)
        assertEquals(6, edit.selectionEnd)
    }

    @Test
    fun `未勾选的勾选框再点一次变成已勾选`() {
        val edit = toggleMarkdownCheckbox(text = "- [ ] todo", selectionStart = 4, selectionEnd = 4)
        assertEquals("- [x] todo", edit.text)
        assertEquals(4, edit.selectionStart)
    }

    @Test
    fun `已勾选的勾选框再点一次去掉整个标记`() {
        val edit = toggleMarkdownCheckbox(text = "- [x] todo", selectionStart = 0, selectionEnd = 0)
        assertEquals("todo", edit.text)
        assertEquals(0, edit.selectionStart)
    }

    @Test
    fun `已有的无序列表项直接升级勾选框`() {
        val edit = toggleMarkdownCheckbox(text = "- todo", selectionStart = 0, selectionEnd = 0)
        assertEquals("- [ ] todo", edit.text)
    }

    // ---- 表格骨架 ----

    @Test
    fun `两列表格生成表头分隔行与空正文行`() {
        assertEquals(
            "| Column 1 | Column 2 |\n| --- | --- |\n|  |  |\n|  |  |",
            markdownTableSkeleton(columns = 2, rows = 2, columnLabel = "Column"),
        )
    }

    @Test
    fun `三列网格只生成表头分隔行时没有多余换行`() {
        assertEquals(
            "| Column 1 | Column 2 | Column 3 |\n| --- | --- | --- |",
            markdownTableSkeleton(columns = 3, rows = 0, columnLabel = "Column"),
        )
    }

    // ---- 下划线（行内 HTML span）----
    //
    // 预览由 bettertext 解析行内 HTML：`span` + `style="text-decoration:underline"`
    // 会走 MarkdownCssKt.parseSpanStyle → parseTextDecoration 得到 TextDecoration.Underline。
    // 这里断言的是写进正文的文本，以及再点一次能干净还原。

    private val underlineOpen = "<span style=\"text-decoration:underline\">"
    private val underlineClose = "</span>"

    @Test
    fun `选中的文字包上下划线 span 并选中正文`() {
        val edit = toggleMarkdownUnderline(
            text = "hello world",
            selectionStart = 6,
            selectionEnd = 11,
            placeholder = "underline",
        )
        assertEquals("hello $underlineOpen" + "world$underlineClose", edit.text)
        // 选区落在被包裹的正文上，方便直接打字覆盖或再点一次取消
        assertEquals(edit.text.indexOf("world"), edit.selectionStart)
        assertEquals(edit.text.indexOf("world") + "world".length, edit.selectionEnd)
    }

    @Test
    fun `选区为空时插入占位文字并选中占位`() {
        val edit = toggleMarkdownUnderline(
            text = "",
            selectionStart = 0,
            selectionEnd = 0,
            placeholder = "underline",
        )
        assertEquals(underlineOpen + "underline" + underlineClose, edit.text)
        assertEquals(underlineOpen.length, edit.selectionStart)
        assertEquals(underlineOpen.length + "underline".length, edit.selectionEnd)
    }

    @Test
    fun `只选中正文时再点一次取消下划线`() {
        val wrapped = "hello " + underlineOpen + "world" + underlineClose
        val bodyStart = wrapped.indexOf("world")
        val edit = toggleMarkdownUnderline(
            text = wrapped,
            selectionStart = bodyStart,
            selectionEnd = bodyStart + "world".length,
            placeholder = "underline",
        )
        assertEquals("hello world", edit.text)
        assertEquals(6, edit.selectionStart)
        assertEquals(11, edit.selectionEnd)
    }

    @Test
    fun `选区覆盖整对 span 时也能取消下划线`() {
        val wrapped = underlineOpen + "world" + underlineClose
        val edit = toggleMarkdownUnderline(
            text = wrapped,
            selectionStart = 0,
            selectionEnd = wrapped.length,
            placeholder = "underline",
        )
        assertEquals("world", edit.text)
        assertEquals(0, edit.selectionStart)
        assertEquals(5, edit.selectionEnd)
    }

    @Test
    fun `手改过的 text-decoration-line 与大小写同样识别为已有下划线`() {
        val wrapped = "<SPAN style=\"TEXT-DECORATION-LINE: underline\">world</SPAN>"
        val edit = toggleMarkdownUnderline(
            text = wrapped,
            selectionStart = 0,
            selectionEnd = wrapped.length,
            placeholder = "underline",
        )
        assertEquals("world", edit.text)
    }

    @Test
    fun `非下划线的 span 不会被误当成下划线取消`() {
        val colored = "<span style=\"color:red\">world</span>"
        val edit = toggleMarkdownUnderline(
            text = colored,
            selectionStart = 0,
            selectionEnd = colored.length,
            placeholder = "underline",
        )
        // 已有 span 不是下划线 → 视为「没有下划线」，在外面再包一层
        assertEquals(underlineOpen + colored + underlineClose, edit.text)
    }

    @Test
    fun `渲染器把写进去的 span 解析成带下划线的样式`() {
        // 这条锁定的是「预览真的会画下划线」这个前提：工具栏写的是行内 HTML，
        // bettertext 的 parseMarkdown 必须把它变成带 TextDecoration.Underline 的 Styled。
        // 依赖升级若改了 CSS 支持范围，这里会先失败，而不是等到设备上才发现。
        val document = parseMarkdown("前 " + underlineOpen + "下划线" + underlineClose)
        val decorations = collectTextDecorations(document.blocks)
        assertTrue(
            "期望解析出 TextDecoration.Underline，实际：$decorations",
            decorations.any { it == TextDecoration.Underline },
        )
    }

    @Test
    fun `裸文本不会被解析出下划线`() {
        val document = parseMarkdown("普通文本")
        val decorations = collectTextDecorations(document.blocks)
        assertFalse(
            "裸文本不该有下划线，实际：$decorations",
            decorations.any { it == TextDecoration.Underline },
        )
    }

    private fun collectTextDecorations(blocks: List<MarkdownBlock>): List<TextDecoration> {
        val found = mutableListOf<TextDecoration>()
        fun walkInline(inline: MarkdownInline) {
            when (inline) {
                is MarkdownInline.Styled -> {
                    inline.style.textDecoration?.let(found::add)
                    inline.children.forEach(::walkInline)
                }
                is MarkdownInline.Link -> inline.children.forEach(::walkInline)
                else -> Unit
            }
        }
        fun walkBlock(block: MarkdownBlock) {
            when (block) {
                is MarkdownBlock.Paragraph -> block.content.forEach(::walkInline)
                is MarkdownBlock.Heading -> block.content.forEach(::walkInline)
                is MarkdownBlock.ListBlock -> block.items.forEach { item ->
                    item.children.forEach(::walkBlock)
                }
                is MarkdownBlock.Container -> block.children.forEach { walkBlock(it) }
                is MarkdownBlock.Quote -> block.children.forEach { walkBlock(it) }
                else -> Unit
            }
        }
        blocks.forEach(::walkBlock)
        return found
    }

    // ---- 撤销 / 重做 ----

    @Test
    fun `撤销回到上一版正文并把当前版放进重做栈`() {
        val history = MarkdownEditHistory()
        history.record("a")
        history.record("ab")
        assertEquals("ab", history.undo("abc"))
        assertTrue(history.canUndo)
        assertTrue(history.canRedo)
    }

    @Test
    fun `重做回到撤销前的正文`() {
        val history = MarkdownEditHistory()
        history.record("a")
        assertEquals("a", history.undo("ab"))
        assertEquals("ab", history.redo("a"))
        assertFalse(history.canRedo)
    }

    @Test
    fun `没有历史时撤销与重做都返回 null 且按钮不可用`() {
        val history = MarkdownEditHistory()
        assertNull(history.undo("a"))
        assertNull(history.redo("a"))
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
    }

    @Test
    fun `新编辑会清空重做栈`() {
        val history = MarkdownEditHistory()
        history.record("a")
        assertEquals("a", history.undo("ab"))
        assertTrue(history.canRedo)
        history.record("a")
        assertFalse(history.canRedo)
    }

    @Test
    fun `相同正文不重复入栈`() {
        val history = MarkdownEditHistory()
        history.record("same")
        history.record("same")
        assertEquals("same", history.undo("next"))
        assertNull(history.undo("same"))
    }

    @Test
    fun `条数上限之外的旧快照被丢弃`() {
        val history = MarkdownEditHistory(maxEntries = 2)
        history.record("a")
        history.record("b")
        history.record("c")
        assertEquals("c", history.undo("d"))
        assertEquals("b", history.undo("c"))
        assertNull(history.undo("b"))
    }

    @Test
    fun `总字符预算之外的旧快照被丢弃`() {
        val history = MarkdownEditHistory(maxChars = 5)
        history.record("aaa")
        history.record("bbb")
        history.record("ccc")
        assertEquals("ccc", history.undo("ddd"))
        assertNull(history.undo("ccc"))
    }

    @Test
    fun `清空后撤销与重做都不可用`() {
        val history = MarkdownEditHistory()
        history.record("a")
        history.record("ab")
        history.clear()
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertNull(history.undo("abc"))
    }
}
