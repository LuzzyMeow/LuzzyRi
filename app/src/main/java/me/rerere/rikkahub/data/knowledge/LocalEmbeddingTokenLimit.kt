package me.rerere.rikkahub.data.knowledge

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 本地 llama.cpp 嵌入模型的分块 token 收敛（对齐 Cherry Studio 的实现）。
 *
 * ## 为什么需要这一层
 *
 * `KnowledgeChunker` 的 `chunkSize` 是**估算 token 预算**，而本地嵌入模型真正受限的是
 * llama.cpp 的 `n_ctx`（`LlamaCppEmbeddingParams.nCtx` 默认 2048，见
 * `ai/.../llamacpp/LlamaCppBridge.kt`）。原生层 `llama_inference.cpp` 在
 * `tokenize 数 > llama_n_ctx` 时抛 `CONTEXT_OVERFLOW`。两者一旦不一致，分块就会在嵌入阶段
 * 整条失败——PDF 正文密度高、几乎没有可切分的空行，最容易被撞上。
 *
 * Cherry Studio 的做法不是「发送前按字符截断」，而是**在索引前用本地嵌入模型专用 token 上限
 * 对分块做二次收敛**：
 * - `src/main/ai/localModel/capabilities/embedding/limits.ts`：
 *   `LOCAL_EMBEDDING_MAX_INPUT_TOKENS = 1024`、`LOCAL_EMBEDDING_MAX_OVERLAP_TOKENS = 200`
 * - `src/main/features/knowledge/pipeline/indexing/localEmbeddingTokenLimit.ts`：
 *   `maxTokens = min(base.chunkSize, LOCAL_EMBEDDING_MAX_INPUT_TOKENS)`、
 *   `overlapTokens = min(base.chunkOverlap, LOCAL_EMBEDDING_MAX_OVERLAP_TOKENS, maxTokens - 1)`
 * - `src/main/features/knowledge/pipeline/indexing/tokenLimit.ts`：超限块按优先级边界二次切分，
 *   `BOUNDARY_MIN_RATIO = 0.5`，找不到靠后的边界才硬切。
 *
 * 这里移植同一套语义，但计数用的是 LuzzyRi 自己的 [KnowledgeTokenizer.estimateTokens]
 * （没有可用的真实 tokenizer，见该对象的精度说明），因此额外留 [LOCAL_EMBEDDING_BUDGET_SAFETY]
 * 的安全余量。
 */
object LocalEmbeddingTokenLimit {

    /**
     * 本地嵌入模型单条输入的目标 token 上限，与 Cherry 的
     * `LOCAL_EMBEDDING_MAX_INPUT_TOKENS` 一致。
     */
    const val LOCAL_EMBEDDING_MAX_INPUT_TOKENS: Int = 1024

    /**
     * 本地嵌入模型相邻块重叠的目标 token 上限，与 Cherry 的
     * `LOCAL_EMBEDDING_MAX_OVERLAP_TOKENS` 一致。
     */
    const val LOCAL_EMBEDDING_MAX_OVERLAP_TOKENS: Int = 200

    /**
     * 估算误差的安全余量：收敛目标 = `LOCAL_EMBEDDING_MAX_INPUT_TOKENS * 0.9 = 921`。
     *
     * [KnowledgeTokenizer.estimateTokens] 按 `ceil(CJK 1.0 + 其他 0.25)` 计价，对中文略偏保守
     * （真实 Qwen3 BPE 常见 0.6–1.0 token/汉字），对英文/数字/符号密集文本会低估到约 2 倍
     * （真实约 2 字符/token）。按 921 估算 token 收敛后，即使按 2 倍低估放大，单条真实 token
     * 仍在 1842 以内，相对 `n_ctx = 2048` 还有约 200 token 余量给 BOS/EOS 与 `heading + "\n"`
     * 前缀。**残余风险**：极端符号串（每字符 1 token，低估 4 倍）仍可能越界，这类输入由
     * `embedding_context_overflow` 错误码兜底（见 [KnowledgeErrorCode.EMBEDDING_CONTEXT_OVERFLOW]）。
     */
    const val LOCAL_EMBEDDING_BUDGET_SAFETY: Double = 0.9

    /** 二次切分的边界优先级，顺序与 Cherry 的 `PREFERRED_BOUNDARIES` 完全一致。 */
    val PREFERRED_BOUNDARIES: List<String> = listOf(
        "\n\n", "\n", "。", "！", "？", ". ", "! ", "? ", "；", "; ", "，", ", ", " ",
    )

    /** 边界必须落在 `[start, hardEnd]` 的后 50% 才采用，否则硬切（Cherry 的 `BOUNDARY_MIN_RATIO`）。 */
    const val BOUNDARY_MIN_RATIO: Double = 0.5

    /**
     * 一个知识库配置对应的本地嵌入收敛参数。
     *
     * @property maxTokens 收敛目标 token 数（已乘安全余量，至少 1）。
     * @property overlapTokens 相邻块重叠 token 数（`0..maxTokens - 1`）。
     */
    data class Budget(val maxTokens: Int, val overlapTokens: Int)

    /**
     * 由库配置算出收敛参数，对应 Cherry 的
     * `min(base.chunkSize, LOCAL_EMBEDDING_MAX_INPUT_TOKENS)` 与
     * `min(base.chunkOverlap, LOCAL_EMBEDDING_MAX_OVERLAP_TOKENS, maxTokens - 1)`。
     *
     * `chunkSize` / `chunkOverlap` 先按知识库的校验范围收口，非法值不会让这里抛异常。
     */
    fun budgetFor(chunkSize: Int, chunkOverlap: Int): Budget {
        val safeChunkSize = if (chunkSize > 0) chunkSize else KnowledgeChunker.DEFAULT_CHUNK_SIZE
        val safeOverlap = if (chunkOverlap >= 0) chunkOverlap else 0
        val capped = min(safeChunkSize, LOCAL_EMBEDDING_MAX_INPUT_TOKENS)
        val maxTokens = max(1, floor(capped * LOCAL_EMBEDDING_BUDGET_SAFETY).toInt())
        val overlapTokens = min(min(safeOverlap, LOCAL_EMBEDDING_MAX_OVERLAP_TOKENS), maxTokens - 1)
        return Budget(maxTokens = maxTokens, overlapTokens = max(0, overlapTokens))
    }

    /**
     * 不依赖库配置的单条输入兜底上限（已乘安全余量）：`floor(1024 * 0.9) = 921`。
     *
     * 供 [KnowledgeEmbedder] 在发送前按 token 兜底用——它拿不到 `base.chunkSize`，但知道本地
     * 模型一定不能越过这个数。
     */
    fun guardTokens(): Int =
        max(1, floor(LOCAL_EMBEDDING_MAX_INPUT_TOKENS * LOCAL_EMBEDDING_BUDGET_SAFETY).toInt())

    /** Keep a single-memory embedding input within the local model's estimated token budget. */
    fun fitText(text: String, maxTokens: Int = guardTokens()): String {
        if (text.isBlank()) return text
        val budget = max(1, maxTokens)
        if (KnowledgeTokenizer.estimateTokens(text) <= budget) return text
        val end = tokenLimitedEnd(text, 0, text.length, budget)
        val range = trimRange(text, 0, end) ?: return ""
        return text.substring(range.first, range.second)
    }

    /**
     * 按 token 预算对 [drafts] 做二次收敛。
     *
     * 每个 draft 独立处理：预算内的原样保留，超预算的按 [PREFERRED_BOUNDARIES] 优先级切分并带
     * [Budget.overlapTokens] 的重叠。返回的 draft 满足：
     * - `estimateTokens(text) <= budget.maxTokens`（除非单字符本身就超预算，那只能硬切一个字符）；
     * - `ordinal` 从 0 连续；
     * - `startOffset` / `endOffset` 仍是 [sourceText] 的绝对偏移，且
     *   `sourceText.substring(startOffset, endOffset) == text`；
     * - `heading` 沿用原 draft（收敛只发生在同一个 draft 内部，标题不变）。
     */
    fun refine(
        drafts: List<KnowledgeChunkDraft>,
        sourceText: String,
        budget: Budget,
    ): List<KnowledgeChunkDraft> {
        if (drafts.isEmpty()) return emptyList()
        val maxTokens = max(1, budget.maxTokens)
        val overlapTokens = max(0, min(budget.overlapTokens, maxTokens - 1))
        val refined = ArrayList<KnowledgeChunkDraft>(drafts.size)

        for (draft in drafts) {
            if (KnowledgeTokenizer.estimateTokens(draft.text) <= maxTokens) {
                refined += draft.copy(ordinal = refined.size)
                continue
            }
            var cursor = draft.startOffset
            while (cursor < draft.endOffset) {
                val hardEnd = tokenLimitedEnd(sourceText, cursor, draft.endOffset, maxTokens)
                val range = trimRange(sourceText, cursor, hardEnd)
                if (range != null) {
                    val text = sourceText.substring(range.first, range.second)
                    refined += KnowledgeChunkDraft(
                        ordinal = refined.size,
                        text = text,
                        tokenEstimate = KnowledgeTokenizer.estimateTokens(text),
                        startOffset = range.first,
                        endOffset = range.second,
                        heading = draft.heading,
                    )
                }
                if (hardEnd >= draft.endOffset) break
                val nextCursor = if (range != null && overlapTokens > 0) {
                    overlapStart(sourceText, range.first, range.second, overlapTokens)
                } else {
                    hardEnd
                }
                cursor = if (nextCursor > cursor) nextCursor else hardEnd
            }
        }
        return refined
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 在 `[start, limit)` 里找「估算 token 不超过 [maxTokens]」的最远结束位置，再按边界优先级
     * 回退到语义边界（Cherry `findTokenLimitedEnd` + `findPreferredBoundary`）。
     */
    private fun tokenLimitedEnd(sourceText: String, start: Int, limit: Int, maxTokens: Int): Int {
        val full = trimRange(sourceText, start, limit)
        if (full != null &&
            KnowledgeTokenizer.estimateTokens(sourceText.substring(full.first, full.second)) <= maxTokens
        ) {
            return limit
        }

        var low = start + 1
        // 起点落在代理对中间时往后挪一格，否则二分可能永远返回同一个位置。
        if (clampSurrogate(sourceText, low) == start) low += 1
        var high = limit
        var best = low
        while (low <= high) {
            val mid = (low + high) ushr 1
            val end = clampSurrogate(sourceText, mid)
            val candidate = trimRange(sourceText, start, end)
            val fits = candidate == null ||
                KnowledgeTokenizer.estimateTokens(sourceText.substring(candidate.first, candidate.second)) <= maxTokens
            if (fits) {
                best = end
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return preferredBoundary(sourceText, start, best)
    }

    /** 按 [PREFERRED_BOUNDARIES] 优先级在 `[start + 50%, hardEnd]` 里找最后一个边界。 */
    private fun preferredBoundary(sourceText: String, start: Int, hardEnd: Int): Int {
        if (hardEnd <= start) return hardEnd
        val minEnd = start + max(1, floor((hardEnd - start) * BOUNDARY_MIN_RATIO).toInt())
        for (boundary in PREFERRED_BOUNDARIES) {
            val fromIndex = hardEnd - boundary.length
            if (fromIndex < 0) continue
            val index = sourceText.lastIndexOf(boundary, fromIndex)
            // 与 Cherry 的 `index >= minEnd && index >= start` 等价：minEnd 已 >= start + 1，
            // 且 lastIndexOf 的上界保证 index + boundary.length <= hardEnd。
            if (index >= minEnd) return index + boundary.length
        }
        return hardEnd
    }

    /**
     * 从 [end] 往前找重叠起点：让 `[start', end)` 的估算 token 尽量接近但不超 [overlapTokens]。
     *
     * 二分方向与 Cherry `findOverlapStart` 一致（找最小的 start'）。
     */
    private fun overlapStart(sourceText: String, start: Int, end: Int, overlapTokens: Int): Int {
        var low = start
        var high = end
        var best = end
        while (low <= high) {
            val mid = (low + high) ushr 1
            val overlapBegin = clampSurrogate(sourceText, mid)
            val candidate = trimRange(sourceText, overlapBegin, end)
            val fits = candidate == null ||
                KnowledgeTokenizer.estimateTokens(sourceText.substring(candidate.first, candidate.second)) <= overlapTokens
            if (fits) {
                best = overlapBegin
                high = mid - 1
            } else {
                low = mid + 1
            }
        }
        return best
    }

    /** 去掉首尾空白后的区间；整段都是空白返回 null。 */
    private fun trimRange(sourceText: String, start: Int, end: Int): Pair<Int, Int>? {
        var trimmedStart = start.coerceIn(0, sourceText.length)
        var trimmedEnd = end.coerceIn(trimmedStart, sourceText.length)
        while (trimmedStart < trimmedEnd && sourceText[trimmedStart].isWhitespace()) trimmedStart++
        while (trimmedEnd > trimmedStart && sourceText[trimmedEnd - 1].isWhitespace()) trimmedEnd--
        if (trimmedStart >= trimmedEnd) return null
        return trimmedStart to trimmedEnd
    }

    /** 不把代理对切成两半（与 `KnowledgeChunker.hardCut` 的约束一致）。 */
    private fun clampSurrogate(sourceText: String, index: Int): Int {
        if (index <= 0 || index >= sourceText.length) return index.coerceIn(0, sourceText.length)
        return if (Character.isLowSurrogate(sourceText[index]) && Character.isHighSurrogate(sourceText[index - 1])) {
            index - 1
        } else {
            index
        }
    }
}
