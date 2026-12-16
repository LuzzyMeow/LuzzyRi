package me.rerere.rikkahub.data.knowledge

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * token 估算（§5.2）：`ceil(中文字符数 * 1.0 + 其他字符数 / 4.0)`。
 */
class KnowledgeTokenizerTest {

    @Test
    fun `empty string is zero tokens`() {
        assertEquals(0, KnowledgeTokenizer.estimateTokens(""))
    }

    @Test
    fun `pure chinese counts one token per character`() {
        assertEquals(5, KnowledgeTokenizer.estimateTokens("知识库分段"))
        assertEquals(1, KnowledgeTokenizer.estimateTokens("字"))
        // 中文标点也按 CJK 计价
        assertEquals(3, KnowledgeTokenizer.estimateTokens("你好。"))
    }

    @Test
    fun `pure english counts four characters per token`() {
        // 4 字符 → 1 token
        assertEquals(1, KnowledgeTokenizer.estimateTokens("abcd"))
        // 5 字符 → ceil(1.25) = 2
        assertEquals(2, KnowledgeTokenizer.estimateTokens("abcde"))
        // 8 字符 → 2
        assertEquals(2, KnowledgeTokenizer.estimateTokens("abcdefgh"))
        // 空格同样是「其他字符」，按 1/4 计价
        assertEquals(2, KnowledgeTokenizer.estimateTokens("ab cd e"))
    }

    @Test
    fun `mixed text sums both budgets`() {
        // 4 中文 = 4.0，4 英文 = 1.0 → 5
        assertEquals(5, KnowledgeTokenizer.estimateTokens("知识库分abcd"))
        // 2 中文 = 2.0，4 英文 = 1.0 → 3
        assertEquals(3, KnowledgeTokenizer.estimateTokens("知识abcd"))
    }

    @Test
    fun `estimate is monotonic and rounds up`() {
        val short = KnowledgeTokenizer.estimateTokens("a")
        val longer = KnowledgeTokenizer.estimateTokens("aaaaaaaa")
        assertEquals(1, short)
        assertEquals(2, longer)
        assertEquals(true, longer >= short)
    }

    @Test
    fun `isCjk covers chinese japanese and fullwidth`() {
        assertEquals(true, KnowledgeTokenizer.isCjk('中'))
        assertEquals(true, KnowledgeTokenizer.isCjk('。'))
        assertEquals(true, KnowledgeTokenizer.isCjk('あ'))
        assertEquals(true, KnowledgeTokenizer.isCjk('ア'))
        assertEquals(true, KnowledgeTokenizer.isCjk('Ａ'))
        assertEquals(false, KnowledgeTokenizer.isCjk('a'))
        assertEquals(false, KnowledgeTokenizer.isCjk('1'))
        assertEquals(false, KnowledgeTokenizer.isCjk(' '))
    }
}
