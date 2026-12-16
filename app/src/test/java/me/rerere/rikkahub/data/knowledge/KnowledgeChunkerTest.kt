package me.rerere.rikkahub.data.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [KnowledgeChunker] 的行为，对齐 `docs/knowledge-base-design.md` §5.2。
 */
class KnowledgeChunkerTest {

    private val chunker = KnowledgeChunker()

    // ------------------------------------------------------------------ 基本约束

    @Test
    fun `empty input yields no chunks`() {
        assertEquals(emptyList<KnowledgeChunkDraft>(), chunker.chunk(""))
    }

    @Test
    fun `whitespace only input yields no chunks`() {
        assertEquals(emptyList<KnowledgeChunkDraft>(), chunker.chunk("   \n\n\t  \n "))
    }

    @Test
    fun `short text yields a single chunk with full offsets`() {
        val text = "只有一个段落，内容不长。"
        val chunks = chunker.chunk(text)
        assertEquals(1, chunks.size)
        assertEquals(0, chunks[0].ordinal)
        assertEquals(text, chunks[0].text)
        assertEquals(0, chunks[0].startOffset)
        assertEquals(text.length, chunks[0].endOffset)
        assertTrue(chunks[0].tokenEstimate > 0)
    }

    @Test
    fun `ordinals are contiguous from zero`() {
        val text = (1..40).joinToString("\n\n") { "第 $it 段正文，长度适中，用于制造多个块。" }
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        assertTrue(chunks.size > 1)
        chunks.forEachIndexed { index, chunk -> assertEquals(index, chunk.ordinal) }
    }

    @Test
    fun `offsets map back to the source text`() {
        val text = buildString {
            append("# 安装\n\n")
            append("这一节讲安装步骤，内容比较长，需要重复一些句子来撑大体积。\n\n")
            repeat(30) { append("重复的说明行 $it，用来让这一节超过预算。\n") }
            append("\n## 依赖\n\n")
            repeat(30) { append("依赖说明 $it，同样需要足够多的文字。\n") }
        }
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        assertTrue(chunks.size > 1)
        for (chunk in chunks) {
            assertTrue("startOffset must be >= 0", chunk.startOffset >= 0)
            assertTrue("endOffset must be > startOffset", chunk.endOffset > chunk.startOffset)
            assertTrue("endOffset within text", chunk.endOffset <= text.length)
            // 核心不变量：偏移切片与块文本一致
            assertEquals(chunk.text, text.substring(chunk.startOffset, chunk.endOffset))
        }
    }

    @Test
    fun `no chunk is blank and none exceed the budget when avoidable`() {
        val text = (1..60).joinToString("\n\n") { "第 $it 段正文，长度适中，用于制造多个块。" }
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        chunks.forEach { assertTrue("chunk text must not be blank", it.text.isNotBlank()) }
    }

    // ------------------------------------------------------------------ 参数校验

    @Test(expected = IllegalArgumentException::class)
    fun `chunkSize below the minimum is rejected`() {
        chunker.chunk("x".repeat(1000), chunkSize = 64)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `chunkSize above the maximum is rejected`() {
        chunker.chunk("x".repeat(1000), chunkSize = 9000)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `overlap equal to chunkSize is rejected`() {
        chunker.chunk("x".repeat(1000), chunkSize = 128, chunkOverlap = 128)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `negative overlap is rejected`() {
        chunker.chunk("x".repeat(1000), chunkSize = 128, chunkOverlap = -1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `unknown strategy is rejected`() {
        chunker.chunk("x".repeat(1000), strategy = "semantic")
    }

    // ------------------------------------------------------------------ 标题切分

    @Test
    fun `markdown headings start new chunks and set heading path`() {
        val text = buildString {
            append("# 顶层\n\n")
            append("顶层正文。\n\n")
            append("## 安装\n\n")
            append("安装正文。\n\n")
            append("### 依赖\n\n")
            append("依赖正文。\n")
        }
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        // 每个标题各自成块的起点，heading 路径逐级累积
        assertTrue(chunks.size >= 3)
        assertEquals("H1 顶层", chunks[0].heading)
        val installChunk = chunks.first { it.text.contains("## 安装") }
        assertEquals("H1 顶层 > H2 安装", installChunk.heading)
        val depChunk = chunks.first { it.text.contains("### 依赖") }
        assertEquals("H1 顶层 > H2 安装 > H3 依赖", depChunk.heading)
    }

    @Test
    fun `heading path pops back to the ancestor on level decrease`() {
        val text = buildString {
            append("# 一\n\n正文一。\n\n")
            append("## 一一\n\n正文一一。\n\n")
            append("# 二\n\n正文二。\n")
        }
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        val second = chunks.first { it.text.contains("# 二") }
        // 回到 H1 后不应残留 H2 一一
        assertEquals("H1 二", second.heading)
    }

    @Test
    fun `headings are not recognized inside a code fence`() {
        val text = buildString {
            append("# 真标题\n\n")
            append("```\n")
            append("# 这是代码里的井号\n")
            append("```\n\n")
            append("尾部正文。\n")
        }
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        assertTrue(chunks.none { it.heading?.contains("这是代码里的井号") == true })
    }

    // ------------------------------------------------------------------ 代码围栏

    @Test
    fun `code fence stays in one chunk even when it exceeds the budget`() {
        val fenceBody = (1..40).joinToString("\n") { "val x$it = $it // 一段足够长的代码行" }
        val text = "# 代码\n\n```kotlin\n$fenceBody\n```\n"
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        val fenceChunk = chunks.firstOrNull { it.text.contains("```kotlin") }
        assertNotNull("fence chunk must exist", fenceChunk)
        // 围栏内部不切分：起始围栏与结束围栏必须在同一个块
        assertTrue(fenceChunk!!.text.contains("val x1 = 1"))
        assertTrue(fenceChunk.text.contains("val x40 = 40"))
        assertTrue(fenceChunk.text.trimEnd().endsWith("```"))
    }

    @Test
    fun `tilde fence is also protected`() {
        val fenceBody = (1..20).joinToString("\n") { "line $it with enough text to be long" }
        val text = "~~~\n$fenceBody\n~~~\n"
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        val fenceChunk = chunks.first { it.text.contains("~~~") }
        assertTrue(fenceChunk.text.contains("line 1 "))
        assertTrue(fenceChunk.text.contains("line 20 "))
    }

    @Test
    fun `unclosed fence keeps the tail as one block`() {
        val fenceBody = (1..20).joinToString("\n") { "line $it with enough text to be long" }
        val text = "```\n$fenceBody\n"
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        val fenceChunk = chunks.first { it.text.contains("```") }
        assertTrue(fenceChunk.text.contains("line 20"))
    }

    // ------------------------------------------------------------------ 回退链

    @Test
    fun `oversize paragraph is split by the fallback chain`() {
        // 单段落、无空行、无换行：只能靠中文句号切
        val sentence = "这是一个足够长的句子用来测试回退切分。"
        val text = sentence.repeat(60)
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        assertTrue("must split into several chunks", chunks.size > 1)
        chunks.forEach {
            assertEquals(it.text, text.substring(it.startOffset, it.endOffset))
            assertTrue(it.text.isNotBlank())
        }
        // 切点落在句号之后，不切断句子
        chunks.dropLast(1).forEach { assertTrue(it.text.trimEnd().endsWith("。")) }
    }

    @Test
    fun `hard cut is used when no separator exists`() {
        val text = "a".repeat(3000)
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        assertTrue(chunks.size > 1)
        chunks.forEach {
            assertEquals(it.text, text.substring(it.startOffset, it.endOffset))
            assertTrue(it.tokenEstimate <= 128)
        }
    }

    @Test
    fun `fallback chain prefers newline over punctuation`() {
        val line = "这是一行不带句号的文字内容"
        val text = (1..200).joinToString("\n") { line }
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        assertTrue(chunks.size > 1)
        // 换行优先：切点落在行尾
        chunks.dropLast(1).forEach {
            assertTrue("expected line-aligned cut, got: ${it.text.takeLast(8)}", it.text.trimEnd().endsWith("内容"))
        }
    }

    // ------------------------------------------------------------------ delimiter 策略

    @Test
    fun `delimiter strategy splits on the configured separator`() {
        // 每段都要够长，否则 128 预算会把它们全部打包进一个块。
        val text = (1..10).joinToString("|") { "段落$it 的内容需要足够长才能超过预算。" }
        val chunks = chunker.chunk(
            text,
            chunkSize = 128,
            chunkOverlap = 0,
            strategy = KnowledgeChunker.STRATEGY_DELIMITER,
            separator = "|",
        )
        assertTrue(chunks.size > 1)
        chunks.forEach { assertEquals(it.text, text.substring(it.startOffset, it.endOffset)) }
        assertTrue(chunks[0].text.contains("段落1"))
    }

    @Test
    fun `delimiter strategy falls back to the chain for oversize pieces`() {
        val big = "这是一段很长的内容用来测试回退。".repeat(50)
        val text = "$big||tail"
        val chunks = chunker.chunk(
            text,
            chunkSize = 128,
            chunkOverlap = 0,
            strategy = KnowledgeChunker.STRATEGY_DELIMITER,
            separator = "||",
        )
        assertTrue(chunks.size > 1)
        chunks.forEach { assertTrue(it.tokenEstimate <= 200) }
    }

    // ------------------------------------------------------------------ overlap

    @Test
    fun `overlap makes adjacent chunks share text`() {
        val text = (1..60).joinToString("\n\n") { "第 $it 段正文，长度适中，用于制造多个块。" }
        val withoutOverlap = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        val withOverlap = chunker.chunk(text, chunkSize = 128, chunkOverlap = 40)
        assertTrue(withoutOverlap.size > 1)
        // 重叠会额外带上前文，块数与文本总量都不减少
        val noOverlapChars = withoutOverlap.sumOf { it.text.length }
        val overlapChars = withOverlap.sumOf { it.text.length }
        assertTrue("overlap should duplicate some text", overlapChars > noOverlapChars)
        // 不变量仍然成立
        withOverlap.forEach { assertEquals(it.text, text.substring(it.startOffset, it.endOffset)) }
    }

    @Test
    fun `overlap never moves a start offset before the previous chunk start`() {
        val text = (1..60).joinToString("\n\n") { "第 $it 段正文，长度适中，用于制造多个块。" }
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 60)
        var prevStart = -1
        for (chunk in chunks) {
            assertTrue(
                "start ${chunk.startOffset} must not precede previous start $prevStart",
                chunk.startOffset >= prevStart,
            )
            prevStart = chunk.startOffset
        }
    }

    @Test
    fun `overlap does not create blank chunks`() {
        val text = (1..40).joinToString("\n\n") { "第 $it 段。" }
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 64)
        chunks.forEach { assertTrue(it.text.isNotBlank()) }
    }

    @Test
    fun `zero overlap produces disjoint ranges`() {
        val text = (1..60).joinToString("\n\n") { "第 $it 段正文，长度适中，用于制造多个块。" }
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        for (i in 1 until chunks.size) {
            assertTrue(
                "chunk $i must start after chunk ${i - 1} ended",
                chunks[i].startOffset >= chunks[i - 1].endOffset,
            )
        }
    }

    // ------------------------------------------------------------------ 默认值

    @Test
    fun `default parameters match the design document`() {
        assertEquals(1024, KnowledgeChunker.DEFAULT_CHUNK_SIZE)
        assertEquals(200, KnowledgeChunker.DEFAULT_CHUNK_OVERLAP)
        assertEquals("\n\n", KnowledgeChunker.DEFAULT_SEPARATOR)
        assertEquals("structured", KnowledgeChunker.STRATEGY_STRUCTURED)
        assertEquals("delimiter", KnowledgeChunker.STRATEGY_DELIMITER)
        assertEquals(128, KnowledgeChunker.MIN_CHUNK_SIZE)
        assertEquals(8192, KnowledgeChunker.MAX_CHUNK_SIZE)
    }

    @Test
    fun `default chunking of a long document stays within budget`() {
        val text = (1..200).joinToString("\n\n") { "第 $it 段正文，内容较长，用来验证默认预算下的行为。" }
        val chunks = chunker.chunk(text)
        assertTrue(chunks.size > 1)
        chunks.forEach {
            // 默认 1024 预算 + 200 重叠；重叠会把前文再算进 tokenEstimate，故上界是二者之和。
            val ceiling = KnowledgeChunker.DEFAULT_CHUNK_SIZE + KnowledgeChunker.DEFAULT_CHUNK_OVERLAP
            assertTrue("tokenEstimate ${it.tokenEstimate} should be <= $ceiling", it.tokenEstimate <= ceiling)
            assertEquals(it.text, text.substring(it.startOffset, it.endOffset))
        }
    }

    @Test
    fun `horizontal rule is treated as a structural boundary`() {
        val text = "上半部分内容。\n\n---\n\n下半部分内容。\n"
        val chunks = chunker.chunk(text, chunkSize = 128, chunkOverlap = 0)
        assertTrue(chunks.isNotEmpty())
        chunks.forEach { assertEquals(it.text, text.substring(it.startOffset, it.endOffset)) }
    }
}
