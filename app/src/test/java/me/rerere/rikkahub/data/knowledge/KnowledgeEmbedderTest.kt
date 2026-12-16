package me.rerere.rikkahub.data.knowledge

import kotlinx.coroutines.test.runTest
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.model.quantizeEmbedding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.sqrt

/**
 * [KnowledgeEmbedder] 的行为，对齐 `docs/knowledge-base-design.md` §6.1：
 * 批 8、批内失败整批重试 1 次、条数与维度校验、量化失败只丢该条。
 *
 * 用 [KnowledgeEmbeddingRequester] 假实现替代真实 Provider，所以这里不需要 Android Context。
 */
class KnowledgeEmbedderTest {

    private val resolved = ResolvedEmbeddingModel(
        providerSetting = ProviderSetting.OpenAI(name = "test-provider"),
        model = Model(modelId = "test-embedding", displayName = "test-embedding", type = ModelType.EMBEDDING),
    )

    // ------------------------------------------------------------------ 假 requester

    /** 记录每次请求的输入，按 [responder] 产出向量。 */
    private class RecordingRequester(
        private val responder: (callIndex: Int, inputs: List<String>) -> List<List<Float>>,
    ) : KnowledgeEmbeddingRequester {
        val calls = ArrayList<List<String>>()

        override suspend fun requestEmbeddings(
            resolved: ResolvedEmbeddingModel,
            inputs: List<String>,
        ): List<List<Float>> {
            calls += inputs
            return responder(calls.size - 1, inputs)
        }
    }

    /** 生成一个长度固定、方向稳定的单位向量（按 [seed] 旋转，保证不同输入分数不同）。 */
    private fun vectorOf(dimensions: Int, seed: Float): List<Float> {
        val raw = List(dimensions) { index -> 1f + (index % 3) * 0.1f + seed }
        val norm = sqrt(raw.sumOf { (it * it).toDouble() }).toFloat()
        return raw.map { it / norm }
    }

    // ------------------------------------------------------------------ 批 8

    @Test
    fun `embed splits inputs into batches of eight`() = runTest {
        val requester = RecordingRequester { _, inputs -> inputs.mapIndexed { i, _ -> vectorOf(4, i * 0.01f) } }
        val embedder = KnowledgeEmbedder(requester)
        val inputs = List(20) { "chunk-$it" }

        val result = embedder.embed(resolved, inputs, expectedDimensions = 0)

        // 20 条 → 8 / 8 / 4 三批。
        assertEquals(3, requester.calls.size)
        assertEquals(8, requester.calls[0].size)
        assertEquals(8, requester.calls[1].size)
        assertEquals(4, requester.calls[2].size)
        assertEquals(20, result.size)
        // chunkIndex 指向原始 inputs 的下标，不是批内下标。
        assertEquals((0 until 20).toList(), result.map { it.chunkIndex })
    }

    @Test
    fun `embed keeps batch order when a single batch is requested`() = runTest {
        val requester = RecordingRequester { _, inputs -> inputs.map { vectorOf(8, 0.5f) } }
        val embedder = KnowledgeEmbedder(requester)

        val result = embedder.embed(resolved, List(8) { "x$it" }, expectedDimensions = 8)

        assertEquals(1, requester.calls.size)
        assertEquals(8, result.size)
        assertTrue(result.all { it.dimensions == 8 })
    }

    @Test
    fun `embed of empty input returns empty without calling the provider`() = runTest {
        val requester = RecordingRequester { _, _ -> throw AssertionError("should not be called") }
        val embedder = KnowledgeEmbedder(requester)

        assertEquals(emptyList<KnowledgeEmbedder.Embedded>(), embedder.embed(resolved, emptyList(), 0))
        assertTrue(requester.calls.isEmpty())
    }

    // ------------------------------------------------------------------ 维度校验

    @Test
    fun `dimension mismatch throws EMBEDDING_DIMENSION_MISMATCH`() = runTest {
        // 返回 3 维，但库里是 4 维。
        val requester = RecordingRequester { _, inputs -> inputs.map { listOf(1f, 0f, 0f) } }
        val embedder = KnowledgeEmbedder(requester)

        val error = assertThrowsEmbeddingError {
            embedder.embed(resolved, listOf("a", "b"), expectedDimensions = 4)
        }

        assertEquals(KnowledgeErrorCode.EMBEDDING_DIMENSION_MISMATCH, error.code)
        assertTrue(error.message.contains("3"))
        assertTrue(error.message.contains("4"))
    }

    @Test
    fun `zero expected dimensions skips the dimension check`() = runTest {
        val requester = RecordingRequester { _, inputs -> inputs.map { listOf(1f, 0f, 0f) } }
        val embedder = KnowledgeEmbedder(requester)

        val result = embedder.embed(resolved, listOf("a"), expectedDimensions = 0)

        assertEquals(1, result.size)
        assertEquals(3, result.single().dimensions)
    }

    // ------------------------------------------------------------------ 数量校验

    @Test
    fun `count mismatch throws EMBEDDING_FAILED`() = runTest {
        // 2 条输入只回 1 条向量。
        val requester = RecordingRequester { _, _ -> listOf(listOf(1f, 0f)) }
        val embedder = KnowledgeEmbedder(requester)

        val error = assertThrowsEmbeddingError {
            embedder.embed(resolved, listOf("a", "b"), expectedDimensions = 0)
        }

        assertEquals(KnowledgeErrorCode.EMBEDDING_FAILED, error.code)
        assertTrue(error.message.contains("1"))
        assertTrue(error.message.contains("2"))
    }

    // ------------------------------------------------------------------ 重试

    @Test
    fun `batch failure retries once then succeeds`() = runTest {
        val requester = RecordingRequester { callIndex, inputs ->
            if (callIndex == 0) throw IllegalStateException("boom")
            inputs.map { vectorOf(2, 0.1f) }
        }
        val embedder = KnowledgeEmbedder(requester)

        val result = embedder.embed(resolved, listOf("a", "b"), expectedDimensions = 0)

        assertEquals(2, requester.calls.size)
        assertEquals(2, result.size)
    }

    @Test
    fun `batch failure twice throws EMBEDDING_FAILED`() = runTest {
        val requester = RecordingRequester { _, _ -> throw IllegalStateException("always down") }
        val embedder = KnowledgeEmbedder(requester)

        val error = assertThrowsEmbeddingError {
            embedder.embed(resolved, listOf("a"), expectedDimensions = 0)
        }

        assertEquals(KnowledgeErrorCode.EMBEDDING_FAILED, error.code)
        assertEquals("always down", error.message)
        // 同一批只重试一次：共 2 次调用。
        assertEquals(2, requester.calls.size)
    }

    // ------------------------------------------------------------------ 量化失败

    @Test
    fun `quantize failure drops only the affected item`() = runTest {
        val requester = RecordingRequester { _, inputs ->
            inputs.mapIndexed { index, _ ->
                // 第 2 条含非有限值 → quantizeEmbedding 返回 null。
                if (index == 1) listOf(Float.NaN, 1f) else vectorOf(2, 0.2f)
            }
        }
        val embedder = KnowledgeEmbedder(requester)

        val result = embedder.embed(resolved, listOf("a", "b", "c"), expectedDimensions = 0)

        assertEquals(2, result.size)
        assertEquals(listOf(0, 2), result.map { it.chunkIndex })
    }

    @Test
    fun `all quantize failures throw EMBEDDING_FAILED`() = runTest {
        val requester = RecordingRequester { _, inputs -> inputs.map { listOf(Float.POSITIVE_INFINITY, 0f) } }
        val embedder = KnowledgeEmbedder(requester)

        val error = assertThrowsEmbeddingError {
            embedder.embed(resolved, listOf("a", "b"), expectedDimensions = 0)
        }

        assertEquals(KnowledgeErrorCode.EMBEDDING_FAILED, error.code)
    }

    @Test
    fun `all zero vector is treated as a quantize failure`() = runTest {
        // maxAbs == 0 → quantizeEmbedding 返回 null（无法定标）。
        val requester = RecordingRequester { _, inputs -> inputs.map { listOf(0f, 0f, 0f) } }
        val embedder = KnowledgeEmbedder(requester)

        val error = assertThrowsEmbeddingError {
            embedder.embed(resolved, listOf("a"), expectedDimensions = 0)
        }

        assertEquals(KnowledgeErrorCode.EMBEDDING_FAILED, error.code)
    }

    // ------------------------------------------------------------------ 截断

    @Test
    fun `inputs longer than the character cap are truncated and counted`() = runTest {
        val requester = RecordingRequester { _, inputs -> inputs.map { vectorOf(2, 0.3f) } }
        val embedder = KnowledgeEmbedder(requester)
        val long = "x".repeat(KnowledgeEmbedder.MAX_EMBEDDING_TEXT_CHARS + 500)

        embedder.embed(resolved, listOf(long, "short"), expectedDimensions = 0)

        val sent = requester.calls.single()
        assertEquals(KnowledgeEmbedder.MAX_EMBEDDING_TEXT_CHARS, sent[0].length)
        assertEquals("short", sent[1])
        assertEquals(1, embedder.lastTruncatedInputCount)
    }

    @Test
    fun `truncation counter resets on each embed call`() = runTest {
        val requester = RecordingRequester { _, inputs -> inputs.map { vectorOf(2, 0.4f) } }
        val embedder = KnowledgeEmbedder(requester)
        val long = "y".repeat(KnowledgeEmbedder.MAX_EMBEDDING_TEXT_CHARS + 1)

        embedder.embed(resolved, listOf(long), expectedDimensions = 0)
        assertEquals(1, embedder.lastTruncatedInputCount)

        embedder.embed(resolved, listOf("ok"), expectedDimensions = 0)
        assertEquals(0, embedder.lastTruncatedInputCount)
    }

    // ------------------------------------------------------------------ 本地嵌入兜底（token，不是字符）

    /** 本机 llama.cpp 后端：受 nCtx=2048 约束，按估算 token 兜底。 */
    private val localResolved = ResolvedEmbeddingModel(
        providerSetting = ProviderSetting.OpenAI(
            name = "local-llama",
            backend = me.rerere.ai.provider.ProviderBackend.LOCAL_LLAMA_CPP,
        ),
        model = Model(modelId = "qwen3-embedding-0.6b-gguf", displayName = "local", type = ModelType.EMBEDDING),
    )

    @Test
    fun `local model input is truncated by token budget not character count`() = runTest {
        val requester = RecordingRequester { _, inputs -> inputs.map { vectorOf(4, 0.2f) } }
        val embedder = KnowledgeEmbedder(requester)
        // 1500 个汉字 = 1500 估算 tokens > 921；旧实现按字符截到 2000 字符不会截断，会撞 CONTEXT_OVERFLOW。
        val long = "文".repeat(1500)

        embedder.embed(localResolved, listOf(long), expectedDimensions = 0)

        val sent = requester.calls.single().single()
        assertTrue(
            "sent tokens ${KnowledgeTokenizer.estimateTokens(sent)} must be <= ${KnowledgeEmbedder.MAX_EMBEDDING_INPUT_TOKENS}",
            KnowledgeTokenizer.estimateTokens(sent) <= KnowledgeEmbedder.MAX_EMBEDDING_INPUT_TOKENS,
        )
        assertEquals(1, embedder.lastTruncatedInputCount)
    }

    @Test
    fun `local model does not apply the legacy character cap to legal long english chunks`() = runTest {
        val requester = RecordingRequester { _, inputs -> inputs.map { vectorOf(4, 0.25f) } }
        val embedder = KnowledgeEmbedder(requester)
        // 2500 个 ASCII 字符 = 625 估算 tokens <= 921：本地预算装得下，不应再被 2000 字符闸截掉。
        val ascii = "x".repeat(2500)

        embedder.embed(localResolved, listOf(ascii), expectedDimensions = 0)

        assertEquals(ascii, requester.calls.single().single())
        assertEquals(0, embedder.lastTruncatedInputCount)
    }

    @Test
    fun `local context overflow maps to a readable error code without retrying`() = runTest {
        val requester = RecordingRequester { _, _ ->
            throw me.rerere.ai.provider.providers.local.LocalModelProviderException(
                me.rerere.ai.provider.providers.local.LocalModelProviderError.CONTEXT_OVERFLOW,
                "Embedding text exceeds context window",
            )
        }
        val embedder = KnowledgeEmbedder(requester)

        val error = assertThrowsEmbeddingError {
            embedder.embed(localResolved, listOf("文"), expectedDimensions = 0)
        }

        assertEquals(KnowledgeErrorCode.EMBEDDING_CONTEXT_OVERFLOW, error.code)
        assertTrue("message must be readable: ${error.message}", error.message.contains("上下文"))
        // 越界是确定性失败，不该重试。
        assertEquals(1, requester.calls.size)
    }

    @Test
    fun `generic failures still retry once and keep EMBEDDING_FAILED`() = runTest {
        val requester = RecordingRequester { _, _ -> throw IllegalStateException("always down") }
        val embedder = KnowledgeEmbedder(requester)

        val error = assertThrowsEmbeddingError {
            embedder.embed(localResolved, listOf("a"), expectedDimensions = 0)
        }

        assertEquals(KnowledgeErrorCode.EMBEDDING_FAILED, error.code)
        assertEquals(2, requester.calls.size)
    }

    // ------------------------------------------------------------------ 量化结果

    @Test
    fun `embed produces quantized vectors that round-trip`() = runTest {
        val expected = vectorOf(6, 0.7f)
        val requester = RecordingRequester { _, _ -> listOf(expected) }
        val embedder = KnowledgeEmbedder(requester)

        val result = embedder.embed(resolved, listOf("only"), expectedDimensions = 6).single()

        val packed = quantizeEmbedding(expected)
        assertNotNull(packed)
        assertEquals(packed!!.first, result.vectorQ)
        assertEquals(packed.second, result.scale, 0.0f)
        assertEquals(6, result.dimensions)
    }

    // ------------------------------------------------------------------ 工具

    private suspend fun assertThrowsEmbeddingError(block: suspend () -> Unit): KnowledgeEmbeddingException {
        try {
            block()
        } catch (e: KnowledgeEmbeddingException) {
            return e
        }
        throw AssertionError("expected KnowledgeEmbeddingException")
    }
}
