package me.rerere.rikkahub.data.knowledge

import me.rerere.common.android.Logging
import me.rerere.ai.provider.providers.local.LocalModelProviderError
import me.rerere.ai.provider.providers.local.LocalModelProviderException
import me.rerere.rikkahub.data.model.quantizeEmbedding

/**
 * 嵌入失败。`code` 只会是 [KnowledgeErrorCode.EMBEDDING_FAILED] 或
 * [KnowledgeErrorCode.EMBEDDING_DIMENSION_MISMATCH]（§6.1 的两种失败语义），以及本地
 * llama.cpp 上下文越界时的 [KnowledgeErrorCode.EMBEDDING_CONTEXT_OVERFLOW]。
 */
class KnowledgeEmbeddingException(
    val code: KnowledgeErrorCode,
    override val message: String,
) : Exception(message) {
    init {
        require(code == KnowledgeErrorCode.EMBEDDING_FAILED ||
            code == KnowledgeErrorCode.EMBEDDING_DIMENSION_MISMATCH ||
            code == KnowledgeErrorCode.EMBEDDING_CONTEXT_OVERFLOW) {
            "KnowledgeEmbeddingException only carries embedding error codes, was ${code.code}"
        }
    }
}

/**
 * 发起一次嵌入请求的可替换接缝。
 *
 * 生产实现是 [KnowledgeEmbeddingResolver]（真正走 `ProviderManager`）。抽成接口是为了让
 * [KnowledgeEmbedder] 的分批 / 校验 / 量化逻辑能在单测里用假实现覆盖，不必构造
 * `ProviderManager` 与 `SettingsStore`（两者都要 Android `Context`）。
 */
fun interface KnowledgeEmbeddingRequester {
    /** 一次请求拿回 [inputs] 对应的向量；不切批、不校验，返回条数可能与 [inputs] 不等。 */
    suspend fun requestEmbeddings(
        resolved: ResolvedEmbeddingModel,
        inputs: List<String>,
    ): List<List<Float>>
}

/**
 * 分块向量化（`docs/knowledge-base-design.md` §6.1）。
 *
 * 职责：分批（8 条一批）→ 校验条数与维度 → Int8 量化 → 产出可直接写 `knowledge_embedding` 的行。
 * 不碰数据库、不写文件；失败以 [KnowledgeEmbeddingException] 表达，由调用方（索引 Worker）落
 * `knowledge_item.error_code`。
 */
class KnowledgeEmbedder(
    private val requester: KnowledgeEmbeddingRequester,
) {
    /**
     * 便捷构造：生产路径直接把 [KnowledgeEmbeddingResolver] 传进来即可
     * （它实现了 [KnowledgeEmbeddingRequester]）。
     */
    constructor(resolver: KnowledgeEmbeddingResolver) : this(requester = resolver)

    companion object {
        private const val TAG = "KnowledgeEmbedder"

        /** §6.1：批大小沿用 `EMBEDDING_BATCH_SIZE = 8` 的实测经验值。 */
        const val EMBEDDING_BATCH_SIZE = 8

        /**
         * 单条输入的字符上限。
         *
         * **不再作为主约束**：字符数与 token 数不是同一个单位，2000 字符的中文正文可达
         * 2000–3000 tokens，会直接撞穿 llama.cpp 的 `n_ctx = 2048`（`CONTEXT_OVERFLOW`）——这正是
         * 「PDF 无法向量化」的根因。真正的收敛在 [LocalEmbeddingTokenLimit] 的索引前二次切分里，
         * 这里只作为**极端字符长度**的兜底（例如一整段无空格的 Base64）。
         */
        const val MAX_EMBEDDING_TEXT_CHARS = 2000

        /**
         * 单条输入的 token 兜底上限：`floor(LOCAL_EMBEDDING_MAX_INPUT_TOKENS * 0.9) = 921`。
         *
         * 与 [LocalEmbeddingTokenLimit.guardTokens] 同一个值，语义是「本地嵌入模型一定吃得下」。
         */
        val MAX_EMBEDDING_INPUT_TOKENS: Int get() = LocalEmbeddingTokenLimit.guardTokens()
    }

    /** 一条成功的向量化结果，字段与 `KnowledgeEmbeddingEntity` 一一对应。 */
    data class Embedded(
        /** 在 `inputs` 里的下标（不是 chunk 的 ordinal）。 */
        val chunkIndex: Int,
        val vectorQ: String,
        val scale: Float,
        val dimensions: Int,
    )

    /**
     * 最近一次 [embed] 里被截断的输入条数（§6.1 的 `truncated` 统计）。
     *
     * 只在索引 Worker 的单线程调用路径上使用，不做并发保护。
     */
    @Volatile
    var lastTruncatedInputCount: Int = 0
        private set

    /**
     * 把 [inputs] 分批向量化。
     *
     * @param inputs 调用方已按 `heading + "\n" + chunk.text` 拼好；本方法再按
     *   [MAX_EMBEDDING_TEXT_CHARS] 与 [MAX_EMBEDDING_INPUT_TOKENS] 兜一次截断。
     * @param expectedDimensions 已知维度；`0` 表示未知，不校验。
     * @return 成功量化的条目，`chunkIndex` 指向 [inputs] 的下标；量化失败（非有限值）的单条被丢弃。
     * @throws KnowledgeEmbeddingException 返回条数不匹配、维度不一致，或全部条目都失败。
     */
    suspend fun embed(
        resolved: ResolvedEmbeddingModel,
        inputs: List<String>,
        expectedDimensions: Int,
    ): List<Embedded> {
        lastTruncatedInputCount = 0
        if (inputs.isEmpty()) return emptyList()

        val prepared = inputs.map { truncate(it, resolved) }
        val results = ArrayList<Embedded>(prepared.size)
        var quantizeFailures = 0

        prepared.withIndex().chunked(EMBEDDING_BATCH_SIZE).forEach { batch ->
            val batchInputs = batch.map { it.value }
            val batchStartIndex = batch.first().index
            val vectors = requestWithRetry(resolved, batchInputs, expectedDimensions)
            batch.forEachIndexed { offset, indexed ->
                val vector = vectors[offset]
                val packed = quantizeEmbedding(vector)
                if (packed == null) {
                    quantizeFailures += 1
                    Logging.log(TAG, "分块 ${batchStartIndex + offset} 的向量含非有限值，跳过")
                    return@forEachIndexed
                }
                results += Embedded(
                    chunkIndex = indexed.index,
                    vectorQ = packed.first,
                    scale = packed.second,
                    dimensions = packed.third,
                )
            }
        }

        // §6.1：全部失败才算失败；单条失败只丢该条，不阻断其它条目。
        if (results.isEmpty()) {
            throw KnowledgeEmbeddingException(
                KnowledgeErrorCode.EMBEDDING_FAILED,
                "全部 ${inputs.size} 条分块向量化失败（$quantizeFailures 条含非有限值）",
            )
        }
        return results
    }

    /**
     * 发送前兜底截断，累加 [lastTruncatedInputCount]。
     *
     * 按模型后端选约束单位——两者不能混用：
     * - **本地 llama.cpp**：只按**估算 token** 兜底（[MAX_EMBEDDING_INPUT_TOKENS] = 921）。它的
     *   `n_ctx` 是硬限制，超了必抛 `CONTEXT_OVERFLOW`。正常情况下索引前的
     *   [LocalEmbeddingTokenLimit] 二次收敛已经保证不会超，这里只是最后一道防线（例如调用方绕过
     *   索引管线直接调 `embed`）。**不再叠加字符闸**：921 估算 token 的英文可达约 3684 字符，
     *   再按 2000 字符裁会把合法的英文块截掉一半。
     * - **远程模型**：沿用 [MAX_EMBEDDING_TEXT_CHARS] 的字符兜底（保持既有行为；远程模型上下文
     *   通常远大于本地，且没有本地 `n_ctx` 这一硬约束）。
     */
    private fun truncate(input: String, resolved: ResolvedEmbeddingModel): String {
        if (resolved.isLocalLlamaCpp()) {
            val guard = MAX_EMBEDDING_INPUT_TOKENS
            if (KnowledgeTokenizer.estimateTokens(input) <= guard) return input
            lastTruncatedInputCount += 1
            return takeTokens(input, guard)
        }
        if (input.length <= MAX_EMBEDDING_TEXT_CHARS) return input
        lastTruncatedInputCount += 1
        return input.take(MAX_EMBEDDING_TEXT_CHARS)
    }

    /**
     * 取前 [tokens] 个估算 token 对应的最长前缀（二分，不切代理对）。
     *
     * 二分保证 `estimateTokens(result) <= tokens`，所以比线性累加更不容易越界。
     */
    private fun takeTokens(text: String, tokens: Int): String {
        var low = 0
        var high = text.length
        var best = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            val end = if (mid > 0 && mid < text.length &&
                Character.isLowSurrogate(text[mid]) && Character.isHighSurrogate(text[mid - 1])
            ) {
                mid - 1
            } else {
                mid
            }
            if (KnowledgeTokenizer.estimateTokens(text.substring(0, end)) <= tokens) {
                best = end
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return text.substring(0, best)
    }

    /**
     * 一批请求，失败整批重试 1 次（§6.1）；两次都失败才抛。
     *
     * 校验放在重试之外：条数 / 维度不符是接口语义错误，重试同一批不会变好，
     * 但重试一次成本很低，所以仍走同一路径。
     *
     * 本地 llama.cpp 的上下文越界**不重试**：同一段文本重发一定还是超，重试只是白等一轮。
     */
    private suspend fun requestWithRetry(
        resolved: ResolvedEmbeddingModel,
        batchInputs: List<String>,
        expectedDimensions: Int,
    ): List<List<Float>> {
        val first = runCatching { requester.requestEmbeddings(resolved, batchInputs) }
        val vectors = first.getOrElse { error ->
            // 上下文越界是确定性失败，重试同一批不会变好，直接映射成可读的错误码。
            contextOverflowMessage(error)?.let { message ->
                throw KnowledgeEmbeddingException(KnowledgeErrorCode.EMBEDDING_CONTEXT_OVERFLOW, message)
            }
            Logging.log(TAG, "嵌入请求失败，重试一次：${error.message}")
            runCatching { requester.requestEmbeddings(resolved, batchInputs) }
                .getOrElse { retryError ->
                    contextOverflowMessage(retryError)?.let { message ->
                        throw KnowledgeEmbeddingException(KnowledgeErrorCode.EMBEDDING_CONTEXT_OVERFLOW, message)
                    }
                    throw KnowledgeEmbeddingException(
                        KnowledgeErrorCode.EMBEDDING_FAILED,
                        retryError.message ?: retryError::class.simpleName.orEmpty(),
                    )
                }
        }

        if (vectors.size != batchInputs.size) {
            throw KnowledgeEmbeddingException(
                KnowledgeErrorCode.EMBEDDING_FAILED,
                "向量接口返回 ${vectors.size} 条，期望 ${batchInputs.size} 条",
            )
        }

        if (expectedDimensions > 0) {
            vectors.forEachIndexed { offset, vector ->
                if (vector.size != expectedDimensions) {
                    throw KnowledgeEmbeddingException(
                        KnowledgeErrorCode.EMBEDDING_DIMENSION_MISMATCH,
                        "第 $offset 条向量维度 ${vector.size}，期望 $expectedDimensions",
                    )
                }
            }
        }
        return vectors
    }

    /**
     * 把「本地模型上下文越界」识别出来，返回给用户看的文案；不是越界返回 null。
     *
     * 依赖链：原生层 `llama_inference.cpp` 抛 `CONTEXT_OVERFLOW` →
     * `LlamaCppError.ContextOverflow` → `LocalModelProviderError.CONTEXT_OVERFLOW`
     * （包在 [LocalModelProviderException] 里）。这里沿 cause 链找，同时兜底匹配原生层文案，
     * 避免中间层包装导致识别失败。
     */
    private fun contextOverflowMessage(error: Throwable): String? {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8) {
            if (current is LocalModelProviderException &&
                current.code == LocalModelProviderError.CONTEXT_OVERFLOW
            ) {
                return "分块超出本地嵌入模型的上下文窗口（n_ctx = 2048 tokens），请减小分段长度后重建索引"
            }
            val message = current.message.orEmpty()
            if (message.contains("CONTEXT_OVERFLOW") || message.contains("exceeds context window")) {
                return "分块超出本地嵌入模型的上下文窗口（n_ctx = 2048 tokens），请减小分段长度后重建索引"
            }
            current = current.cause
            depth += 1
        }
        return null
    }
}
