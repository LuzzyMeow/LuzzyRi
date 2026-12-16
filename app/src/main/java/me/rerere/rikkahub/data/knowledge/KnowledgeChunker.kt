package me.rerere.rikkahub.data.knowledge

import kotlin.math.ceil

/**
 * 一个待落库的 chunk 草稿（尚未分配 id / generation / 向量）。
 *
 * [startOffset] / [endOffset] 是**规整后原文**中的字符偏移（UTF-16 code unit，与 Kotlin `String` 索引一致），
 * 满足 `sourceText.substring(startOffset, endOffset) == text`。
 */
data class KnowledgeChunkDraft(
    val ordinal: Int,
    val text: String,
    val tokenEstimate: Int,
    val startOffset: Int,
    val endOffset: Int,
    val heading: String? = null,
)

/**
 * 字符预算式的 token 估算（§5.2）。
 *
 * LuzzyRi 没有可用的 tokenizer：本地 llama.cpp 的 tokenizer 走 JNI、代价高且与远端模型不一致。
 * 因此用 `ceil(中文字符数 * 1.0 + 其他字符数 / 4.0)` 近似。
 *
 * 精度 `UNVERIFIED`：对中文偏保守、对英文偏宽松。因此 `chunk_size` 的语义是「约 N tokens（估算）」，
 * 且 `token_estimate` **只用于统计与 UI 展示，不参与召回决策**。
 */
object KnowledgeTokenizer {

    /** 该字符是否按 1 token 计价（CJK 汉字、CJK 标点与全角形式）。 */
    fun isCjk(ch: Char): Boolean {
        val code = ch.code
        return when {
            // CJK 部首补充、康熙部首
            code in 0x2E80..0x2EFF -> true
            // CJK 符号和标点（。、「」等）
            code in 0x3000..0x303F -> true
            // 平假名 / 片假名
            code in 0x3040..0x30FF -> true
            // CJK 统一表意文字扩展 A
            code in 0x3400..0x4DBF -> true
            // CJK 统一表意文字
            code in 0x4E00..0x9FFF -> true
            // CJK 兼容表意文字
            code in 0xF900..0xFAFF -> true
            // 全角 ASCII / 全角标点
            code in 0xFF00..0xFFEF -> true
            else -> false
        }
    }

    /** 单字符的估算 token 成本：CJK 记 1.0，其余记 0.25（即 4 字符 1 token）。 */
    fun costOf(ch: Char): Double = if (isCjk(ch)) 1.0 else 0.25

    /** `ceil(中文字符数 * 1.0 + 其他字符数 / 4.0)`；空串返回 0。 */
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var total = 0.0
        for (ch in text) total += costOf(ch)
        return ceil(total).toInt()
    }
}

/**
 * 智能分段器（§5.2），默认值对齐 Cherry Studio 的 splitter（1024 tokens / overlap 200 / structured / `\n\n`）。
 *
 * 不做 parent-child chunking（Astra 报告确认 Cherry 也没有），靠 `heading` + `startOffset` 回溯定位。
 */
class KnowledgeChunker {

    /**
     * 把 [text] 切成若干 [KnowledgeChunkDraft]。
     *
     * @param chunkSize token 预算（估算值），必须在 [MIN_CHUNK_SIZE]..[MAX_CHUNK_SIZE]。
     * @param chunkOverlap 相邻块重叠的 token 数，必须 `>= 0` 且 `< chunkSize`。
     * @param strategy [STRATEGY_STRUCTURED] 或 [STRATEGY_DELIMITER]。
     * @param separator 仅 [STRATEGY_DELIMITER] 使用。
     */
    fun chunk(
        text: String,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
        chunkOverlap: Int = DEFAULT_CHUNK_OVERLAP,
        strategy: String = STRATEGY_STRUCTURED,
        separator: String = DEFAULT_SEPARATOR,
    ): List<KnowledgeChunkDraft> {
        require(chunkSize in MIN_CHUNK_SIZE..MAX_CHUNK_SIZE) {
            "chunkSize must be in $MIN_CHUNK_SIZE..$MAX_CHUNK_SIZE, was $chunkSize"
        }
        require(chunkOverlap >= 0 && chunkOverlap < chunkSize) {
            "chunkOverlap must be in 0..${chunkSize - 1}, was $chunkOverlap"
        }
        require(strategy == STRATEGY_STRUCTURED || strategy == STRATEGY_DELIMITER) {
            "strategy must be '$STRATEGY_STRUCTURED' or '$STRATEGY_DELIMITER', was '$strategy'"
        }
        require(separator.isNotEmpty()) { "separator must not be empty" }

        if (text.isBlank()) return emptyList()

        val headings = scanHeadings(text)
        val rawBlocks = if (strategy == STRATEGY_DELIMITER) {
            splitAtString(text, 0, text.length, separator)
        } else {
            structuralBlocks(text)
        }

        // 超长块先用回退链炸开，再统一打包，避免尾部碎块被丢成独立 chunk。
        val blocks = mutableListOf<Block>()
        for (raw in rawBlocks) {
            val tokens = KnowledgeTokenizer.estimateTokens(text.substring(raw.start, raw.end))
            if (tokens > chunkSize && !raw.isFence) {
                var first = true
                for (piece in splitOversize(text, raw.start, raw.end, 0, chunkSize)) {
                    if (piece.first < piece.second) {
                        blocks += Block(
                            start = piece.first,
                            end = piece.second,
                            isFence = false,
                            tokens = -1,
                            // 首片保留原块的边界语义，后续片是同一节的续块。
                            isBoundary = first && raw.isBoundary,
                        )
                        first = false
                    }
                }
            } else {
                blocks += Block(raw.start, raw.end, raw.isFence, tokens, raw.isBoundary)
            }
        }

        // 贪心打包：累积到预算为止；单个超预算块（代码围栏）单独成块。
        val packed = mutableListOf<IntRange>()
        var accStart = -1
        var accEnd = -1
        var accTokens = 0
        for (block in blocks) {
            val tokens = if (block.tokens >= 0) {
                block.tokens
            } else {
                KnowledgeTokenizer.estimateTokens(text.substring(block.start, block.end))
            }
            // 结构边界（Markdown 标题 / 分隔线）不让块跨过：先结掉已累积的内容。
            if (block.isBoundary && accStart >= 0) {
                packed += accStart until accEnd
                accStart = -1
                accTokens = 0
            }
            if (tokens > chunkSize) {
                if (accStart >= 0) {
                    packed += accStart until accEnd
                    accStart = -1
                    accTokens = 0
                }
                packed += block.start until block.end
                continue
            }
            if (accStart < 0) {
                accStart = block.start
                accEnd = block.end
                accTokens = tokens
            } else if (accTokens + tokens <= chunkSize) {
                accEnd = block.end
                accTokens += tokens
            } else {
                packed += accStart until accEnd
                accStart = block.start
                accEnd = block.end
                accTokens = tokens
            }
        }
        if (accStart >= 0) packed += accStart until accEnd

        return emitDrafts(text, packed, headings, chunkOverlap)
    }

    // ------------------------------------------------------------------ 输出

    private fun emitDrafts(
        text: String,
        ranges: List<IntRange>,
        headings: List<HeadingMark>,
        chunkOverlap: Int,
    ): List<KnowledgeChunkDraft> {
        val drafts = mutableListOf<KnowledgeChunkDraft>()
        var prevStart = -1
        for (range in ranges) {
            var start = range.first
            val end = range.last + 1
            if (start >= end) continue

            if (drafts.isNotEmpty() && chunkOverlap > 0) {
                val back = overlapBackChars(text, start, chunkOverlap)
                // 重叠不得让 startOffset 倒退到上一块起点之前。
                start = maxOf(start - back, maxOf(prevStart, 0))
            }

            var sliceStart = start
            var sliceEnd = end
            while (sliceStart < sliceEnd && text[sliceStart].isWhitespace()) sliceStart++
            while (sliceEnd > sliceStart && text[sliceEnd - 1].isWhitespace()) sliceEnd--
            if (sliceStart >= sliceEnd) continue

            val chunkText = text.substring(sliceStart, sliceEnd)
            drafts += KnowledgeChunkDraft(
                ordinal = drafts.size,
                text = chunkText,
                tokenEstimate = KnowledgeTokenizer.estimateTokens(chunkText),
                startOffset = sliceStart,
                endOffset = sliceEnd,
                heading = headingAt(headings, sliceStart),
            )
            prevStart = sliceStart
        }
        return drafts
    }

    /** 从 [start] 往前回溯，累计到约 [tokens] 个 token 对应的字符数。 */
    private fun overlapBackChars(text: String, start: Int, tokens: Int): Int {
        var cost = 0.0
        var index = start
        while (index > 0 && cost < tokens) {
            index--
            cost += KnowledgeTokenizer.costOf(text[index])
        }
        return start - index
    }

    // ------------------------------------------------------------------ 结构块

    /**
     * @property isFence 代码围栏块，内部永不切分。
     * @property tokens 预算内块缓存好的估算值；`-1` 表示尚未计算。
     * @property isBoundary 结构边界（Markdown 标题 / 分隔线），打包时不得与前文合并。
     */
    private data class Block(
        val start: Int,
        val end: Int,
        val isFence: Boolean,
        val tokens: Int,
        val isBoundary: Boolean = false,
    )

    private data class Line(val start: Int, val contentEnd: Int, val nextStart: Int, val content: String)

    private fun lines(text: String): Sequence<Line> = sequence {
        var index = 0
        while (index <= text.length) {
            val newline = text.indexOf('\n', index)
            if (newline < 0) {
                if (index < text.length) {
                    yield(Line(index, text.length, text.length, text.substring(index)))
                }
                return@sequence
            }
            yield(Line(index, newline, newline + 1, text.substring(index, newline)))
            index = newline + 1
        }
    }

    /**
     * structured 策略的结构块：Markdown 标题 → 代码围栏 → 分隔线 → 空行（段落边界）。
     *
     * 围栏块整体不切分（`isFence = true`），超长时在围栏结束后切。
     */
    private fun structuralBlocks(text: String): List<Block> {
        val blocks = mutableListOf<Block>()
        var currentStart = -1
        var currentEnd = -1
        var currentBoundary = false
        var fenceMarker: String? = null
        var fenceStart = -1

        fun flushCurrent() {
            if (currentStart >= 0 && currentEnd > currentStart) {
                blocks += Block(
                    start = currentStart,
                    end = currentEnd,
                    isFence = false,
                    tokens = -1,
                    isBoundary = currentBoundary,
                )
            }
            currentStart = -1
            currentEnd = -1
            currentBoundary = false
        }

        for (line in lines(text)) {
            val trimmed = line.content.trim()
            val openFence = fenceMarker
            if (openFence != null) {
                // 围栏内部：只找闭合行，其余一律不切分。
                if (trimmed.startsWith(openFence)) {
                    blocks += Block(
                        start = fenceStart,
                        end = line.nextStart,
                        isFence = true,
                        tokens = -1,
                        isBoundary = false,
                    )
                    fenceMarker = null
                    fenceStart = -1
                }
                continue
            }

            val fence = fenceOpening(trimmed)
            if (fence != null) {
                flushCurrent()
                fenceMarker = fence
                fenceStart = line.start
                continue
            }

            if (trimmed.isEmpty()) {
                // 空行是段落边界，本身不入块。
                flushCurrent()
                continue
            }

            if (HEADING_LINE.matches(trimmed)) {
                flushCurrent()
                currentStart = line.start
                currentEnd = line.nextStart
                currentBoundary = true
                continue
            }

            if (HORIZONTAL_RULE.matches(trimmed)) {
                flushCurrent()
                currentStart = line.start
                currentEnd = line.nextStart
                currentBoundary = true
                continue
            }

            if (currentStart < 0) currentStart = line.start
            currentEnd = line.nextStart
        }

        // 未闭合的围栏：整个尾部按围栏块处理（不切分）。
        if (fenceMarker != null && fenceStart >= 0) {
            blocks += Block(
                start = fenceStart,
                end = text.length,
                isFence = true,
                tokens = -1,
                isBoundary = false,
            )
        }
        flushCurrent()
        return blocks.sortedBy { it.start }
    }

    private fun fenceOpening(trimmedLine: String): String? {
        if (trimmedLine.startsWith("```")) return "```"
        if (trimmedLine.startsWith("~~~")) return "~~~"
        return null
    }

    // ------------------------------------------------------------------ 回退边界链

    /**
     * 把超长区间按回退边界链切开（§5.2）：
     * 换行 → 中文 `。？！` → 英文 `.?!` → 空格 → 硬切。
     */
    private fun splitOversize(
        text: String,
        start: Int,
        end: Int,
        level: Int,
        chunkSize: Int,
    ): List<Pair<Int, Int>> {
        if (start >= end) return emptyList()
        if (KnowledgeTokenizer.estimateTokens(text.substring(start, end)) <= chunkSize) {
            return listOf(start to end)
        }
        if (level >= FALLBACK_SEPARATORS.size) {
            return hardCut(text, start, end, chunkSize)
        }

        val parts = splitAtChars(text, start, end, FALLBACK_SEPARATORS[level])
        if (parts.size <= 1) return splitOversize(text, start, end, level + 1, chunkSize)

        val result = mutableListOf<Pair<Int, Int>>()
        var accStart = -1
        var accEnd = -1
        var accTokens = 0
        for (part in parts) {
            if (part.first >= part.second) continue
            val tokens = KnowledgeTokenizer.estimateTokens(text.substring(part.first, part.second))
            if (tokens > chunkSize) {
                if (accStart >= 0) {
                    result += accStart to accEnd
                    accStart = -1
                    accTokens = 0
                }
                result += splitOversize(text, part.first, part.second, level + 1, chunkSize)
                continue
            }
            if (accStart < 0) {
                accStart = part.first
                accEnd = part.second
                accTokens = tokens
            } else if (accTokens + tokens <= chunkSize) {
                accEnd = part.second
                accTokens += tokens
            } else {
                result += accStart to accEnd
                accStart = part.first
                accEnd = part.second
                accTokens = tokens
            }
        }
        if (accStart >= 0) result += accStart to accEnd
        return result
    }

    /** 在任何分隔符都不足时按 token 预算硬切，绝不切开代理对。 */
    private fun hardCut(text: String, start: Int, end: Int, chunkSize: Int): List<Pair<Int, Int>> {
        val result = mutableListOf<Pair<Int, Int>>()
        var cursor = start
        while (cursor < end) {
            var cost = 0.0
            var index = cursor
            while (index < end) {
                val next = KnowledgeTokenizer.costOf(text[index])
                if (cost + next > chunkSize && index > cursor) break
                cost += next
                index++
            }
            if (index == cursor) index = cursor + 1
            // 不切开代理对
            if (index < end && Character.isLowSurrogate(text[index]) && index - 1 > cursor) index--
            result += cursor to index
            cursor = index
        }
        return result
    }

    private fun splitAtChars(text: String, start: Int, end: Int, chars: String): List<Pair<Int, Int>> {
        val parts = mutableListOf<Pair<Int, Int>>()
        var partStart = start
        var index = start
        while (index < end) {
            if (chars.indexOf(text[index]) >= 0) {
                parts += partStart to (index + 1)
                partStart = index + 1
            }
            index++
        }
        if (partStart < end) parts += partStart to end
        return parts
    }

    private fun splitAtString(text: String, start: Int, end: Int, separator: String): List<Block> {
        val parts = mutableListOf<Block>()
        var partStart = start
        var index = start
        while (index < end) {
            if (text.startsWith(separator, index)) {
                parts += Block(partStart, index + separator.length, isFence = false, tokens = -1)
                partStart = index + separator.length
                index += separator.length
            } else {
                index++
            }
        }
        if (partStart < end) parts += Block(partStart, end, isFence = false, tokens = -1)
        return parts
    }

    // ------------------------------------------------------------------ 标题路径

    private data class HeadingMark(val offset: Int, val level: Int, val path: String)

    /**
     * 扫描标题行并累积标题路径（§5.2：`H2 安装 > H3 依赖`）。
     *
     * 只保留层级递减的祖先：遇到同级或更高级标题时弹出，因此路径始终是当前标题的真实祖先链。
     * 代码围栏内的 `#` 行不算标题。
     */
    private fun scanHeadings(text: String): List<HeadingMark> {
        val marks = mutableListOf<HeadingMark>()
        val stack = mutableListOf<Pair<Int, String>>()
        var fenceMarker: String? = null

        for (line in lines(text)) {
            val trimmed = line.content.trim()
            val openFence = fenceMarker
            if (openFence != null) {
                if (trimmed.startsWith(openFence)) fenceMarker = null
                continue
            }
            val fence = fenceOpening(trimmed)
            if (fence != null) {
                fenceMarker = fence
                continue
            }
            val match = HEADING_LINE.matchEntire(trimmed) ?: continue
            val level = match.groupValues[1].length
            val title = match.groupValues[2].trim()
            while (stack.isNotEmpty() && stack.last().first >= level) stack.removeAt(stack.lastIndex)
            stack += level to title
            marks += HeadingMark(
                offset = line.start,
                level = level,
                path = stack.joinToString(" > ") { (lvl, t) -> "H$lvl $t" },
            )
        }
        return marks
    }

    private fun headingAt(headings: List<HeadingMark>, offset: Int): String? {
        var low = 0
        var high = headings.size - 1
        var found: String? = null
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (headings[mid].offset <= offset) {
                found = headings[mid].path
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return found
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 1024
        const val DEFAULT_CHUNK_OVERLAP = 200
        const val DEFAULT_SEPARATOR = "\n\n"
        const val STRATEGY_STRUCTURED = "structured"
        const val STRATEGY_DELIMITER = "delimiter"

        const val MIN_CHUNK_SIZE = 128
        const val MAX_CHUNK_SIZE = 8192

        private val HEADING_LINE = Regex("""^(#{1,6})\s+(.*)$""")
        private val HORIZONTAL_RULE = Regex("""^(?:-{3,}|\*{3,}|_{3,})$""")

        /** 回退边界链（§5.2 第 5 条）：换行 → 中文 `。？！` → 英文 `.?!` → 空格。 */
        private val FALLBACK_SEPARATORS = listOf("\n", "。？！", ".?!", " ")
    }
}
