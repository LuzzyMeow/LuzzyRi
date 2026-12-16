package me.rerere.rikkahub.data.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本地嵌入 token 收敛（[LocalEmbeddingTokenLimit]）的行为。
 *
 * 对齐 Cherry Studio 的实现：
 * - `limits.ts` 的 `LOCAL_EMBEDDING_MAX_INPUT_TOKENS = 1024` / `LOCAL_EMBEDDING_MAX_OVERLAP_TOKENS = 200`
 * - `localEmbeddingTokenLimit.ts` 的 `min(base.chunkSize, 1024)` / `min(base.chunkOverlap, 200, maxTokens - 1)`
 * - `tokenLimit.ts` 的边界优先级与 `BOUNDARY_MIN_RATIO = 0.5`
 */
class LocalEmbeddingTokenLimitTest {

    private val chunker = KnowledgeChunker()

    // ------------------------------------------------------------------ 常量

    @Test
    fun `limits match Cherry Studio constants`() {
        assertEquals(1024, LocalEmbeddingTokenLimit.LOCAL_EMBEDDING_MAX_INPUT_TOKENS)
        assertEquals(200, LocalEmbeddingTokenLimit.LOCAL_EMBEDDING_MAX_OVERLAP_TOKENS)
        assertEquals(0.5, LocalEmbeddingTokenLimit.BOUNDARY_MIN_RATIO, 0.0)
    }

    @Test
    fun `boundary priority matches Cherry order`() {
        assertEquals(
            listOf("\n\n", "\n", "。", "！", "？", ". ", "! ", "? ", "；", "; ", "，", ", ", " "),
            LocalEmbeddingTokenLimit.PREFERRED_BOUNDARIES,
        )
    }

    // ------------------------------------------------------------------ 预算收敛

    @Test
    fun `budget caps at the local embedding limit and applies the safety margin`() {
        // 库默认 1024 → min(1024, 1024) = 1024，再乘 0.9 → 921
        assertEquals(921, LocalEmbeddingTokenLimit.budgetFor(1024, 200).maxTokens)
        // 更小的库配置不被放大
        assertEquals(115, LocalEmbeddingTokenLimit.budgetFor(128, 64).maxTokens)
        // 更大的库配置被压到上限
        assertEquals(921, LocalEmbeddingTokenLimit.budgetFor(8192, 200).maxTokens)
    }

    @Test
    fun `overlap is capped by the constant and by maxTokens minus one`() {
        // 正常情况：min(200, 200, 920) = 200
        assertEquals(200, LocalEmbeddingTokenLimit.budgetFor(1024, 200).overlapTokens)
        // 库 overlap 更小则保留库值
        assertEquals(64, LocalEmbeddingTokenLimit.budgetFor(1024, 64).overlapTokens)
        // 库 overlap 超上限被压到 200
        assertEquals(200, LocalEmbeddingTokenLimit.budgetFor(8192, 500).overlapTokens)
        // 极小预算下 overlap 不得 >= maxTokens
        val tiny = LocalEmbeddingTokenLimit.budgetFor(128, 1000)
        assertTrue(tiny.overlapTokens < tiny.maxTokens)
    }

    @Test
    fun `budget tolerates invalid configuration`() {
        val budget = LocalEmbeddingTokenLimit.budgetFor(chunkSize = 0, chunkOverlap = -5)
        assertTrue(budget.maxTokens > 0)
        assertEquals(0, budget.overlapTokens)
    }

    @Test
    fun `guard tokens equal the default budget`() {
        assertEquals(LocalEmbeddingTokenLimit.budgetFor(1024, 200).maxTokens, LocalEmbeddingTokenLimit.guardTokens())
        assertEquals(921, LocalEmbeddingTokenLimit.guardTokens())
    }

    // ------------------------------------------------------------------ 二次收敛

    @Test
    fun `chunks already within budget are untouched`() {
        val text = (1..5).joinToString("\n\n") { "第 $it 段，很短。" }
        val drafts = chunker.chunk(text, chunkSize = 1024, chunkOverlap = 0)
        val refined = LocalEmbeddingTokenLimit.refine(
            drafts = drafts,
            sourceText = text,
            budget = LocalEmbeddingTokenLimit.budgetFor(1024, 0),
        )
        assertEquals(drafts.size, refined.size)
        refined.forEachIndexed { index, draft ->
            assertEquals(drafts[index].text, draft.text)
            assertEquals(drafts[index].startOffset, draft.startOffset)
            assertEquals(drafts[index].endOffset, draft.endOffset)
        }
    }

    @Test
    fun `oversized chunks are split under the token ceiling`() {
        // 用远超 1024 的预算切块，再收敛到 921：模拟库配置 8192 但本地模型只吃 1024 的情形。
        val text = (1..300).joinToString("\n\n") { "第 $it 段正文，用来制造一个非常大的分块。" }
        val drafts = chunker.chunk(text, chunkSize = 8192, chunkOverlap = 0)
        assertTrue("fixture must produce an oversized chunk", drafts.any {
            KnowledgeTokenizer.estimateTokens(it.text) > LocalEmbeddingTokenLimit.guardTokens()
        })

        val budget = LocalEmbeddingTokenLimit.budgetFor(8192, 0)
        val refined = LocalEmbeddingTokenLimit.refine(drafts, text, budget)

        assertTrue(refined.size > drafts.size)
        refined.forEach {
            assertTrue(
                "chunk tokenEstimate ${it.tokenEstimate} must be <= ${budget.maxTokens}",
                it.tokenEstimate <= budget.maxTokens,
            )
            assertEquals(it.text, text.substring(it.startOffset, it.endOffset))
        }
    }

    @Test
    fun `ordinals stay contiguous after refinement`() {
        val text = (1..200).joinToString("") { "第 $it 句内容。" }
        val drafts = chunker.chunk(text, chunkSize = 8192, chunkOverlap = 0)
        val refined = LocalEmbeddingTokenLimit.refine(
            drafts = drafts,
            sourceText = text,
            budget = LocalEmbeddingTokenLimit.budgetFor(8192, 0),
        )
        refined.forEachIndexed { index, draft -> assertEquals(index, draft.ordinal) }
    }

    @Test
    fun `refinement preserves heading`() {
        val body = (1..200).joinToString("") { "第 $it 句正文内容。" }
        val text = "# 安装\n\n$body"
        val drafts = chunker.chunk(text, chunkSize = 8192, chunkOverlap = 0)
        val refined = LocalEmbeddingTokenLimit.refine(
            drafts = drafts,
            sourceText = text,
            budget = LocalEmbeddingTokenLimit.budgetFor(8192, 0),
        )
        assertTrue(refined.size > 1)
        refined.forEach { assertEquals("H1 安装", it.heading) }
    }

    @Test
    fun `overlap tokens are applied between split pieces`() {
        val text = (1..300).joinToString("") { "第 $it 句正文内容。" }
        val drafts = chunker.chunk(text, chunkSize = 8192, chunkOverlap = 0)
        val budget = LocalEmbeddingTokenLimit.budgetFor(8192, 200)
        assertTrue(budget.overlapTokens > 0)
        val refined = LocalEmbeddingTokenLimit.refine(drafts, text, budget)
        assertTrue(refined.size > 1)
        // 有重叠 → 后一块起点早于前一块终点。
        for (i in 1 until refined.size) {
            assertTrue(
                "chunk $i should overlap its predecessor",
                refined[i].startOffset < refined[i - 1].endOffset,
            )
        }
    }

    // ------------------------------------------------------------------ PDF 专项：无换行超长正文

    @Test
    fun `single long line without any newline is split under the ceiling`() {
        // PDF 正文密度高、没有可切分的空行：这是「只有 PDF 失败」的现场特征。
        val text = buildString {
            repeat(3000) { append('文') }
        }
        assertEquals(3000, KnowledgeTokenizer.estimateTokens(text))

        val drafts = chunker.chunk(text, chunkSize = 1024, chunkOverlap = 200)
        val budget = LocalEmbeddingTokenLimit.budgetFor(1024, 200)
        val refined = LocalEmbeddingTokenLimit.refine(drafts, text, budget)

        assertTrue(refined.size >= 3)
        refined.forEach {
            assertTrue(
                "chunk tokenEstimate ${it.tokenEstimate} must be <= ${budget.maxTokens}",
                it.tokenEstimate <= budget.maxTokens,
            )
            assertEquals(it.text, text.substring(it.startOffset, it.endOffset))
        }
        // 覆盖全文：把各块的独立区间拼起来应等于原文（忽略重叠区）。
        assertEquals(0, refined.first().startOffset)
        assertEquals(text.length, refined.last().endOffset)
    }

    @Test
    fun `long line with chinese punctuation prefers sentence boundaries`() {
        val sentence = "这是用来验证边界优先级的句子，长度适中。"
        val text = buildString { repeat(120) { append(sentence) } }
        val drafts = chunker.chunk(text, chunkSize = 1024, chunkOverlap = 0)
        val budget = LocalEmbeddingTokenLimit.budgetFor(1024, 0)
        val refined = LocalEmbeddingTokenLimit.refine(drafts, text, budget)

        assertTrue(refined.size > 1)
        // 除最后一块，其余应在句末标点处收尾（Cherry 的 `。` 优先级高于硬切）。
        refined.dropLast(1).forEach {
            assertTrue(
                "chunk should end at a sentence boundary, was '${it.text.takeLast(3)}'",
                it.text.endsWith("。"),
            )
        }
    }

    @Test
    fun `long line without any boundary falls back to a hard cut`() {
        val text = buildString { repeat(2500) { append('文') } }
        val drafts = chunker.chunk(text, chunkSize = 1024, chunkOverlap = 0)
        val budget = LocalEmbeddingTokenLimit.budgetFor(1024, 0)
        val refined = LocalEmbeddingTokenLimit.refine(drafts, text, budget)

        assertTrue(refined.size > 1)
        refined.forEach {
            assertTrue(it.tokenEstimate <= budget.maxTokens)
            assertEquals(it.text, text.substring(it.startOffset, it.endOffset))
        }
    }

    @Test
    fun `surrogate pairs are never split`() {
        val emoji = "\uD83D\uDE00" // U+1F600，代理对
        val text = buildString { repeat(1200) { append(emoji) } }
        val drafts = chunker.chunk(text, chunkSize = 1024, chunkOverlap = 0)
        val refined = LocalEmbeddingTokenLimit.refine(
            drafts = drafts,
            sourceText = text,
            budget = LocalEmbeddingTokenLimit.budgetFor(1024, 0),
        )
        assertTrue(refined.isNotEmpty())
        refined.forEach { draft ->
            // 文本必须能被还原成原文切片，且不含孤立代理字符。
            assertEquals(draft.text, text.substring(draft.startOffset, draft.endOffset))
            draft.text.forEachIndexed { index, ch ->
                if (Character.isHighSurrogate(ch)) {
                    assertTrue(
                        "high surrogate at $index must be followed by a low surrogate",
                        index + 1 < draft.text.length && Character.isLowSurrogate(draft.text[index + 1]),
                    )
                }
            }
        }
    }

    @Test
    fun `empty draft list stays empty`() {
        assertEquals(
            emptyList<KnowledgeChunkDraft>(),
            LocalEmbeddingTokenLimit.refine(
                drafts = emptyList(),
                sourceText = "",
                budget = LocalEmbeddingTokenLimit.budgetFor(1024, 200),
            ),
        )
    }

    @Test
    fun `whitespace-only pieces produce no chunks`() {
        val text = "内容" + " ".repeat(3000) + "结尾"
        val drafts = chunker.chunk(text, chunkSize = 8192, chunkOverlap = 0)
        val refined = LocalEmbeddingTokenLimit.refine(
            drafts = drafts,
            sourceText = text,
            budget = LocalEmbeddingTokenLimit.budgetFor(8192, 0),
        )
        refined.forEach { assertTrue(it.text.isNotBlank()) }
    }
}
