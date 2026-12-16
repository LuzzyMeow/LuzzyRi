package me.rerere.rikkahub.ui.pages.knowledge

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Markdown 工具栏的文本运算单测。
 *
 * 工具栏是「点一下按钮改一段文字」，选区与光标位置最容易出错：包裹后选区要落在内容上、
 * 再点一次要能撤销、块级插入要补空行。这些都在纯函数里，可精确断言。
 */
class MarkdownEditTest {

    @Test
    fun `有选区时用前后缀包裹并把选区落在内容上`() {
        val edit = wrapMarkdownSelection(
            text = "hello world",
            selectionStart = 6,
            selectionEnd = 11,
            prefix = "**",
            suffix = "**",
            placeholder = "bold",
        )
        assertEquals("hello **world**", edit.text)
        assertEquals(8, edit.selectionStart)
        assertEquals(13, edit.selectionEnd)
    }

    @Test
    fun `无选区时插入占位并选中它`() {
        val edit = wrapMarkdownSelection(
            text = "abc",
            selectionStart = 3,
            selectionEnd = 3,
            prefix = "*",
            suffix = "*",
            placeholder = "italic",
        )
        assertEquals("abc*italic*", edit.text)
        assertEquals(4, edit.selectionStart)
        assertEquals(10, edit.selectionEnd)
        assertEquals("italic", edit.text.substring(edit.selectionStart, edit.selectionEnd))
    }

    @Test
    fun `反向选区按正序处理`() {
        val edit = wrapMarkdownSelection(
            text = "abcdef",
            selectionStart = 4,
            selectionEnd = 2,
            prefix = "`",
            suffix = "`",
            placeholder = "code",
        )
        assertEquals("ab`cd`ef", edit.text)
        assertEquals(3, edit.selectionStart)
        assertEquals(5, edit.selectionEnd)
    }

    @Test
    fun `行首前缀给每一行都加上`() {
        val edit = toggleMarkdownLinePrefix(
            text = "line1\nline2",
            selectionStart = 0,
            selectionEnd = 11,
            prefix = "- ",
        )
        assertEquals("- line1\n- line2", edit.text)
    }

    @Test
    fun `已有同一前缀时再点一次取消`() {
        val edit = toggleMarkdownLinePrefix(
            text = "- line1\n- line2",
            selectionStart = 0,
            selectionEnd = 15,
            prefix = "- ",
        )
        assertEquals("line1\nline2", edit.text)
    }

    @Test
    fun `混合状态按加前缀处理`() {
        val edit = toggleMarkdownLinePrefix(
            text = "- line1\nline2",
            selectionStart = 0,
            selectionEnd = 15,
            prefix = "- ",
        )
        assertEquals("- - line1\n- line2", edit.text)
    }

    @Test
    fun `空行不会被加上前缀`() {
        val edit = toggleMarkdownLinePrefix(
            text = "a\n\nb",
            selectionStart = 0,
            selectionEnd = 4,
            prefix = "> ",
        )
        assertEquals("> a\n\n> b", edit.text)
    }

    @Test
    fun `光标在首行时行首前缀只作用于该行`() {
        val edit = toggleMarkdownLinePrefix(
            text = "a\nb",
            selectionStart = 0,
            selectionEnd = 0,
            prefix = "## ",
        )
        assertEquals("## a\nb", edit.text)
    }

    @Test
    fun `块插入在行中会先补换行`() {
        val edit = insertMarkdownBlock(text = "abc", cursor = 3, block = "---")
        assertEquals("abc\n---\n", edit.text)
        assertEquals(edit.text.length, edit.selectionStart)
    }

    @Test
    fun `块插入在行首不补额外换行`() {
        val edit = insertMarkdownBlock(text = "\nrest", cursor = 0, block = "---")
        assertEquals("---\n\nrest", edit.text)
    }
}
