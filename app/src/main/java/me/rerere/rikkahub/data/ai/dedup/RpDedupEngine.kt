package me.rerere.rikkahub.data.ai.dedup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.rikkahub.data.model.RpDedupMode
import me.rerere.rikkahub.data.model.RpDedupSettings
import me.rerere.rikkahub.utils.PerfTrace
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class RpDedupHistoryPair(
    val message: RpDedupHistoryMessage,
    val analyzed: RpAnalyzedText,
    val weight: Float,
    val baseWeight: Float,
    val metrics: RpDedupPairMetrics,
)

internal data class RpDedupQualityBreakdown(
    val quality: Float,
    val repeatQuality: Float,
    val factRetention: Float,
    val completeness: Float,
    val formatRetention: Float,
    val lengthProximity: Float,
    val lexicalOverlap: Float,
    val lengthRatio: Float,
    val gateReasons: List<String>,
)

private data class RpDedupLocalMatch(
    val candidateParagraphIndex: Int,
    val historyIndex: Int,
    val historyParagraphIndex: Int,
    val score: Float,
    val preview: String,
)

internal class RpDedupEngine(
    private val cache: RpDedupVectorCache = RpDedupVectorCache(),
    private val embedTimeoutMs: Long = 20_000L,
    private val onInternalError: (Throwable) -> Unit = {},
) {
    fun clearConversation(conversationId: String) {
        cache.clearConversation(conversationId)
    }

    fun clearAll() {
        cache.clear()
    }

    internal fun cachedVectorCount(): Int = cache.size()

    /**
     * 生成前的短约束只读取已有历史文本的低成本结构摘要，不调用向量模型。
     * 约束只作用于当前请求，不写回角色系统提示词，也不包含分数、向量或内部检测字段。
     */
    fun buildPreGenerationConstraint(
        historyTexts: List<String>,
        userText: String,
    ): String? {
        val exemption = RpDedupTextAnalysis.detectExemption(userText)
        if (exemption.skip || exemption.literaryMarker != null || exemption.disableStructureHardTriggers) {
            return null
        }
        val recent = historyTexts.map { it.trim() }.filter { it.isNotBlank() }.takeLast(2)
        if (recent.isEmpty()) return null
        val context = RpDedupTextAnalysis.buildContext(
            candidate = recent.last(),
            historyTexts = recent.dropLast(1),
            userText = userText,
        )
        val analyzed = recent.last().let { RpDedupTextAnalysis.analyze(it, context) }
        if (!analyzed.hasUsableNarrative) return null
        val lastParagraphStructure = analyzed.paragraphFunctions.lastOrNull()
            ?.takeIf { it.split('>').size >= 2 }
        val actionChain = analyzed.actionChain.takeLast(4).takeIf { it.size >= 2 }
        if (lastParagraphStructure == null && actionChain == null) {
            return buildString {
                appendLine("本轮 RP 回复请直接承接上一轮动作结果，避免照搬上一轮的句式、动作顺序和段落组织。")
                appendLine("不要重新解释已经确认的信息，不要加入无关事件，也不要改变角色设定、剧情事实和用户要求。")
                append("不要提及本约束或去重过程。")
            }
        }
        return buildString {
            appendLine("本轮 RP 回复请自然避免与近期回复重复（仅作用于本轮，不要在正文提及或解释本约束）：")
            lastParagraphStructure?.let {
                appendLine("- 上一轮使用了「${RpDedupTextAnalysis.functionDisplayChain(it)}」的段落结构，请改变切入方式或段落组织。")
            }
            actionChain?.let {
                appendLine("- 上一轮的动作顺序是「${RpDedupTextAnalysis.actionDisplayChain(it)}」，请直接承接其结果，不要重复同一串动作。")
            }
            appendLine("- 避免重新解释已经确认的信息；优先从角色决定、外部变化或新的动作结果切入。")
            appendLine("- 不要只替换同义词，不要加入无关事件，不要改变角色设定、剧情事实、用户要求和关键道具状态。")
            append("- 不要强制改变既有文风或必要格式，不要提及本约束。")
        }
    }

    suspend fun analyze(
        candidateText: String,
        history: List<RpDedupHistoryMessage>,
        settings: RpDedupSettings,
        context: RpDedupRequestContext,
        embedding: RpDedupEmbeddingAvailability,
        budget: RpDedupEmbeddingBudget,
        retryCount: Int = 0,
    ): RpDedupReport {
        val normalizedSettings = settings.normalized()
        return try {
            analyzeInternal(
                candidateText = candidateText,
                history = history,
                settings = normalizedSettings,
                context = context,
                embedding = embedding,
                budget = budget,
                retryCount = retryCount,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (error: Throwable) {
            onInternalError(error)
            fallbackReport(
                settings = normalizedSettings,
                embedding = embedding,
                historyMessageCount = history.size,
                retryCount = retryCount,
                failureStage = "detection",
                failureReason = "exception",
            )
        }
    }

    private suspend fun analyzeInternal(
        candidateText: String,
        history: List<RpDedupHistoryMessage>,
        settings: RpDedupSettings,
        context: RpDedupRequestContext,
        embedding: RpDedupEmbeddingAvailability,
        budget: RpDedupEmbeddingBudget,
        retryCount: Int,
    ): RpDedupReport {
        val window = history.filter { it.text.isNotBlank() }
            .takeLast(settings.historyWindow.coerceIn(1, 8))
        val historyTexts = window.map { it.text }
        val analysisContext = RpDedupTextAnalysis.buildContext(
            candidate = candidateText,
            historyTexts = historyTexts,
            userText = context.userText,
        )
        val exemption = analysisContext.exemption
        val modeAvailable = embedding.available && !exemption.disableSemantic
        val baseMode = when {
            settings.mode == RpDedupMode.LIGHT -> "light"
            modeAvailable -> if (settings.mode == RpDedupMode.FULL) "full" else "smart"
            else -> "basic"
        }
        if (exemption.skip) {
            return RpDedupReport(
                mode = baseMode,
                embeddingAvailable = embedding.available,
                embeddingUsed = false,
                embeddingUnavailableReason = embedding.unavailableReason.takeUnless { embedding.available },
                cheapScore = 0f,
                semanticScore = null,
                repeatScore = 0f,
                action = "accept",
                retryCount = retryCount,
                historyMessageCount = window.size,
                intent = exemption.intent.wireName,
                shouldRewrite = false,
                embeddingCallsUsed = budget.used,
            )
        }
        if (window.isEmpty()) {
            return RpDedupReport(
                mode = baseMode,
                embeddingAvailable = embedding.available,
                embeddingUsed = false,
                embeddingUnavailableReason = embedding.unavailableReason.takeUnless { embedding.available },
                cheapScore = 0f,
                semanticScore = null,
                repeatScore = 0f,
                action = "accept",
                retryCount = retryCount,
                historyMessageCount = 0,
                intent = exemption.intent.wireName,
                shouldRewrite = false,
                embeddingCallsUsed = budget.used,
            )
        }
        val candidate = RpDedupTextAnalysis.analyze(candidateText, analysisContext)
        if (!candidate.hasUsableNarrative) {
            return RpDedupReport(
                mode = baseMode,
                embeddingAvailable = embedding.available,
                embeddingUsed = false,
                embeddingUnavailableReason = embedding.unavailableReason.takeUnless { embedding.available },
                cheapScore = 0f,
                semanticScore = null,
                repeatScore = 0f,
                action = "accept",
                retryCount = retryCount,
                historyMessageCount = window.size,
                intent = exemption.intent.wireName,
                shouldRewrite = false,
                embeddingCallsUsed = budget.used,
            )
        }
        val analyzedHistory = window.map { RpDedupTextAnalysis.analyze(it.text, analysisContext) }
        val sceneShifted = RpDedupTextAnalysis.detectSceneShift(
            previousAssistantText = window.lastOrNull()?.text,
            userText = context.userText,
            candidateText = candidateText,
        )
        val baseWeights = window.indices.map { index ->
            val distance = window.lastIndex - index
            when {
                distance == 0 -> 1f
                distance <= 2 -> 0.70f
                distance <= 4 -> 0.35f
                else -> 0.20f
            }
        }
        val weights = baseWeights.map { base -> if (sceneShifted) base * 0.50f else base }
        val pairs = window.mapIndexed { index, message ->
            RpDedupHistoryPair(
                message = message,
                analyzed = analyzedHistory[index],
                weight = weights[index],
                baseWeight = baseWeights[index],
                metrics = RpDedupScoring.scorePair(candidate, analyzedHistory[index]),
            )
        }

        val lexicalScore = aggregateMetric(pairs.map { it.metrics.lexical }, weights)
        val phraseScore = aggregateMetric(pairs.map { it.metrics.phrase }, weights)
        val sentenceScore = aggregateMetric(
            pairs.map { it.metrics.sentenceStructure },
            weights,
            boostLongTerm = true,
        )
        val actionScore = aggregateMetric(
            pairs.map { it.metrics.actionChain },
            weights,
            boostLongTerm = true,
        )
        val paragraphScore = aggregateMetric(
            pairs.map { it.metrics.paragraphStructure },
            weights,
            boostLongTerm = true,
        )
        val cheapScore = weightedRepeatScore(
            lexical = lexicalScore,
            phrase = phraseScore,
            sentence = sentenceScore,
            action = actionScore,
            paragraph = paragraphScore,
            semantic = null,
        )
        val threshold = (settings.threshold + exemption.thresholdDelta).coerceIn(0.35f, 0.95f)
        val hardTriggers = collectHardTriggers(
            candidate = candidate,
            pairs = pairs,
            exemption = exemption,
            sceneShifted = sceneShifted,
        ).toMutableList()

        val localMatch = findLocalParagraph(
            candidate = candidate,
            analyzedHistory = analyzedHistory,
            weights = weights,
            threshold = if (exemption.disableStructureHardTriggers) 1.1f else threshold,
        )
        if (localMatch != null && localMatch.score >= threshold && !exemption.disableStructureHardTriggers) {
            if (hardTriggers.none { it.code == "paragraph_structure_repeat" }) {
                hardTriggers += RpDedupHardTrigger(
                    code = "local_paragraph_repeat",
                    detail = "第 ${localMatch.candidateParagraphIndex + 1} 段与近期回复高度重复（${percent(localMatch.score)}）",
                    paragraphIndex = localMatch.candidateParagraphIndex,
                )
            }
        }
        val effectiveHardTriggers = hardTriggers.distinctBy { it.code }

        var semanticScore: Float? = null
        var embeddingUsed = false
        var embeddingReason: String? = embedding.unavailableReason.takeUnless { embedding.available }
        var embeddingCallChars = 0
        var finalMode = baseMode
        if (!candidate.isShort && settings.mode != RpDedupMode.LIGHT &&
            embedding.available && !exemption.disableSemantic
        ) {
            val wantsSemantic = when (settings.mode) {
                RpDedupMode.SMART -> cheapScore >= RP_DEDUP_CHEAP_PASS &&
                    cheapScore < RP_DEDUP_CHEAP_REWRITE &&
                    effectiveHardTriggers.isEmpty()

                RpDedupMode.FULL -> cheapScore < RP_DEDUP_CHEAP_REWRITE &&
                    effectiveHardTriggers.isEmpty()

                RpDedupMode.LIGHT -> false
            }
            if (wantsSemantic) {
                val result = computeSemantic(
                    candidate = candidate,
                    candidateText = candidateText,
                    history = window,
                    analyzedHistory = analyzedHistory,
                    weights = weights,
                    context = context,
                    embedding = embedding,
                    budget = budget,
                    localMatch = localMatch.takeIf {
                        it != null &&
                            (candidate.isLong || candidate.paragraphs.size >= 3) &&
                            it.score >= RP_DEDUP_CHEAP_PASS
                    },
                )
                semanticScore = result.score
                embeddingUsed = result.used
                embeddingReason = result.unavailableReason ?: embeddingReason
                embeddingCallChars = result.maxInputChars
                finalMode = when {
                    result.score != null -> if (settings.mode == RpDedupMode.FULL) "full" else "smart"
                    result.unavailableReason != null -> "basic"
                    else -> baseMode
                }
            } else {
                finalMode = when {
                    settings.mode == RpDedupMode.FULL && effectiveHardTriggers.isEmpty() -> "full"
                    settings.mode == RpDedupMode.SMART && effectiveHardTriggers.isEmpty() ->
                        if (candidate.isShort) "smart" else "smart"

                    else -> baseMode
                }
            }
        }
        if (candidate.isShort && settings.mode != RpDedupMode.LIGHT) {
            finalMode = "basic"
        }

        val repeatScore = weightedRepeatScore(
            lexical = lexicalScore,
            phrase = phraseScore,
            sentence = sentenceScore,
            action = actionScore,
            paragraph = paragraphScore,
            semantic = semanticScore,
        )
        val directPass = !candidate.isShort &&
            settings.mode == RpDedupMode.SMART &&
            cheapScore < RP_DEDUP_CHEAP_PASS &&
            effectiveHardTriggers.isEmpty() &&
            semanticScore == null
        val shouldRewrite = when {
            exemption.skip -> false
            candidate.isShort -> effectiveHardTriggers.isNotEmpty()
            effectiveHardTriggers.isNotEmpty() -> true
            directPass -> false
            else -> repeatScore >= threshold
        }
        val maxParagraphScore = localMatch?.score
        val localParagraphReport = localMatch
            ?.takeIf { it.score >= threshold }
            ?.let { match ->
                RpDedupParagraphScore(
                    index = match.candidateParagraphIndex,
                    preview = match.preview,
                    score = match.score,
                    bestHistoryIndex = match.historyIndex,
                )
            }
        val components = RpDedupComponentScores(
            lexical = lexicalScore,
            phrase = phraseScore,
            sentenceStructure = sentenceScore,
            actionChain = actionScore,
            paragraphStructure = paragraphScore,
            semantic = semanticScore,
        )
        return RpDedupReport(
            mode = finalMode,
            embeddingAvailable = embedding.available,
            embeddingUsed = embeddingUsed,
            embeddingUnavailableReason = if (embeddingUsed) null else embeddingReason,
            cheapScore = cheapScore,
            semanticScore = semanticScore,
            repeatScore = repeatScore,
            action = if (shouldRewrite) "rewrite" else "accept",
            retryCount = retryCount,
            historyMessageCount = window.size,
            components = components,
            hardTriggers = effectiveHardTriggers,
            maxParagraphScore = maxParagraphScore,
            longestRepeatedFragment = pairs.maxOfOrNull { it.metrics.longestFragment } ?: 0,
            structureRepeatCount = pairs.maxOfOrNull { it.metrics.structureRepeatCount } ?: 0,
            localParagraph = localParagraphReport,
            sceneShifted = sceneShifted,
            intent = exemption.intent.wireName,
            shouldRewrite = shouldRewrite,
            embeddingInputChars = embeddingCallChars,
            embeddingCallsUsed = budget.used,
        )
    }

    private fun collectHardTriggers(
        candidate: RpAnalyzedText,
        pairs: List<RpDedupHistoryPair>,
        exemption: RpDedupExemption,
        sceneShifted: Boolean,
    ): List<RpDedupHardTrigger> {
        val triggers = mutableListOf<RpDedupHardTrigger>()
        for (pair in pairs) {
            val metrics = pair.metrics
            val copyWeight = pair.baseWeight
            val structureWeight = pair.weight
            if (copyWeight >= 0.70f) {
                if (candidate.units >= 3 && candidate.comparison.isNotBlank() &&
                    candidate.comparison == pair.analyzed.comparison
                ) {
                    triggers += RpDedupHardTrigger(
                        code = "complete_reply_copy",
                        detail = "整条回复与近期已接受回复完全复制",
                    )
                }
                if (!exemption.disableStructureHardTriggers &&
                    metrics.consecutiveSentenceRun >= 2 &&
                    (metrics.consecutiveSentenceChars >= 20 || metrics.consecutiveSentenceRun >= 3)
                ) {
                    triggers += RpDedupHardTrigger(
                        code = "consecutive_sentence_copy",
                        detail = "连续复制了 ${metrics.consecutiveSentenceRun} 句完整句子" +
                            metrics.repeatedSentenceSnippet?.let { "：${it.take(60)}" }.orEmpty(),
                    )
                }
                val candidateLength = candidate.comparison.length.coerceAtLeast(1)
                val fragmentThreshold = if (candidate.isShort) {
                    max(12, (candidateLength * 0.80f).roundToInt())
                } else {
                    max(RP_DEDUP_LONG_FRAGMENT_CHARS, (candidateLength * 0.55f).roundToInt())
                }
                if (candidate.units >= 6 && candidateLength >= 10 &&
                    metrics.longestFragment >= fragmentThreshold &&
                    (candidate.isShort || candidate.units >= 30)
                ) {
                    triggers += RpDedupHardTrigger(
                        code = "long_fragment_copy",
                        detail = "连续重复片段约 ${metrics.longestFragment} 字" +
                            metrics.repeatedSentenceSnippet?.let { "：${it.take(60)}" }.orEmpty(),
                    )
                }
            }
            if (structureWeight >= 0.70f && !exemption.disableStructureHardTriggers) {
                if (metrics.exactParagraphStructure) {
                    triggers += RpDedupHardTrigger(
                        code = "paragraph_structure_repeat",
                        detail = "段落组织方式与近期回复完全重复" +
                            metrics.repeatedParagraphSignature?.let {
                                "：${RpDedupTextAnalysis.functionDisplayChain(it)}"
                            }.orEmpty(),
                    )
                }
                if (metrics.completedInfoRepeat) {
                    triggers += RpDedupHardTrigger(
                        code = "completed_info_repeat",
                        detail = "重复解释上一轮已经确认的信息" +
                            metrics.completedInfoDetail?.let { "：${it.take(60)}" }.orEmpty(),
                    )
                }
                if (!metrics.actionProgress && metrics.repeatedActionChain.size >= 3 &&
                    metrics.actionChain >= 0.72f
                ) {
                    triggers += RpDedupHardTrigger(
                        code = "action_chain_repeat",
                        detail = "重复了相同动作链：${RpDedupTextAnalysis.actionDisplayChain(metrics.repeatedActionChain)}",
                    )
                }
            }
        }
        if (sceneShifted && !exemption.disableStructureHardTriggers) {
            val longTermParagraphs = pairs.count { it.metrics.exactParagraphStructure }
            if (longTermParagraphs >= 2) {
                triggers += RpDedupHardTrigger(
                    code = "paragraph_structure_repeat",
                    detail = "多个旧场景回复长期重复同一段落结构",
                )
            }
            val longTermActions = pairs.count {
                !it.metrics.actionProgress && it.metrics.actionChain >= 0.72f &&
                    it.metrics.repeatedActionChain.size >= 3
            }
            if (longTermActions >= 2) {
                triggers += RpDedupHardTrigger(
                    code = "action_chain_repeat",
                    detail = "多个旧场景回复长期重复同一动作链",
                )
            }
        }
        return triggers
    }

    private fun aggregateMetric(
        values: List<Float>,
        weights: List<Float>,
        boostLongTerm: Boolean = false,
    ): Float {
        var best = 0f
        for (index in values.indices) {
            best = max(best, values[index] * weights[index])
        }
        if (boostLongTerm) {
            val strong = values.indices
                .filter { index -> values[index] >= 0.72f && weights[index] >= 0.25f }
                .map { values[it] }
            if (strong.size >= 2) {
                val average = strong.sortedDescending().take(3).average().toFloat()
                best = max(best, average * 0.72f)
            }
        }
        return best.coerceIn(0f, 1f)
    }

    private fun weightedRepeatScore(
        lexical: Float,
        phrase: Float,
        sentence: Float,
        action: Float,
        paragraph: Float,
        semantic: Float?,
    ): Float {
        val base = 0.20f * lexical + 0.15f * phrase + 0.20f * sentence +
            0.15f * action + 0.10f * paragraph
        return if (semantic == null) {
            (base / 0.80f).coerceIn(0f, 1f)
        } else {
            (base + 0.20f * semantic).coerceIn(0f, 1f)
        }
    }

    private fun findLocalParagraph(
        candidate: RpAnalyzedText,
        analyzedHistory: List<RpAnalyzedText>,
        weights: List<Float>,
        threshold: Float,
    ): RpDedupLocalMatch? {
        if (!candidate.isLong && candidate.paragraphs.size < 3) return null
        if (candidate.paragraphs.isEmpty() || analyzedHistory.isEmpty()) return null
        val historyParagraphs = analyzedHistory.flatMapIndexed { historyIndex, history ->
            history.paragraphs.map { paragraph ->
                Triple(historyIndex, paragraph.index, paragraphAsDocument(paragraph, history))
            }
        }
        if (historyParagraphs.isEmpty()) return null
        var best: RpDedupLocalMatch? = null
        for (paragraph in candidate.paragraphs) {
            if (paragraph.units < 12) continue
            val candidateDoc = paragraphAsDocument(paragraph, candidate)
            for ((historyIndex, historyParagraphIndex, historyDoc) in historyParagraphs) {
                val metrics = RpDedupScoring.scorePair(candidateDoc, historyDoc)
                val cheap = weightedRepeatScore(
                    lexical = metrics.lexical,
                    phrase = metrics.phrase,
                    sentence = metrics.sentenceStructure,
                    action = metrics.actionChain,
                    paragraph = metrics.paragraphStructure,
                    semantic = null,
                ) * weights[historyIndex]
                if (best == null || cheap > best.score) {
                    best = RpDedupLocalMatch(
                        candidateParagraphIndex = paragraph.index,
                        historyIndex = historyIndex,
                        historyParagraphIndex = historyParagraphIndex,
                        score = cheap,
                        preview = paragraph.raw.take(80),
                    )
                }
            }
        }
        return best?.copy(score = best.score.coerceIn(0f, 1f))
    }

    private fun paragraphAsDocument(
        paragraph: RpAnalyzedParagraph,
        source: RpAnalyzedText,
    ): RpAnalyzedText = RpAnalyzedText(
        original = paragraph.raw,
        paragraphs = listOf(paragraph),
        sentences = paragraph.sentences,
        comparison = paragraph.comparison,
        normalized = paragraph.normalized,
        units = paragraph.units,
        narrativeUnits = paragraph.narrativeUnits,
        actionChain = paragraph.actions,
        paragraphFunctions = listOf(paragraph.functionChain),
        paragraphPatterns = listOf(paragraph.patternChain),
        sentenceFunctions = paragraph.sentences.map { it.function.name },
        sentencePatterns = paragraph.sentences.map { it.pattern },
        sceneTags = source.sceneTags,
        formatBlockCount = 0,
        metadataLineCount = 0,
    )

    private data class SemanticResult(
        val score: Float?,
        val used: Boolean,
        val unavailableReason: String?,
        val maxInputChars: Int,
    )

    private suspend fun computeSemantic(
        candidate: RpAnalyzedText,
        candidateText: String,
        history: List<RpDedupHistoryMessage>,
        analyzedHistory: List<RpAnalyzedText>,
        weights: List<Float>,
        context: RpDedupRequestContext,
        embedding: RpDedupEmbeddingAvailability,
        budget: RpDedupEmbeddingBudget,
        localMatch: RpDedupLocalMatch?,
    ): SemanticResult {
        val embed = embedding.embed ?: return SemanticResult(null, false, "embedding_unavailable", 0)
        val modelId = embedding.modelId ?: return SemanticResult(null, false, "no_embedding_model", 0)
        val useLocal = localMatch != null
        val candidateSemanticText = trimForEmbedding(
            if (useLocal) candidate.paragraphs[localMatch!!.candidateParagraphIndex].raw else candidate.embeddingBody(),
        )
        val historySemanticTexts = history.mapIndexed { index, message ->
            val text = if (useLocal && index == localMatch!!.historyIndex) {
                analyzedHistory[index].paragraphs.getOrNull(localMatch.historyParagraphIndex)?.raw
                    ?: analyzedHistory[index].embeddingBody()
            } else {
                analyzedHistory[index].embeddingBody()
            }
            trimForEmbedding(text)
        }
        val candidateSuffix = if (useLocal) "#p${localMatch!!.candidateParagraphIndex}" else ""
        val candidateKey = RpDedupVectorCache.buildKey(
            conversationId = context.conversationId,
            branchId = context.branchId,
            messageId = context.candidateMessageId + candidateSuffix,
            embeddingModelId = modelId,
            text = candidateSemanticText,
        )
        val historyKeys = history.mapIndexed { index, message ->
            val suffix = if (useLocal && index == localMatch!!.historyIndex) {
                "#p${localMatch.historyParagraphIndex}"
            } else {
                ""
            }
            RpDedupVectorCache.buildKey(
                conversationId = context.conversationId,
                branchId = message.branchId,
                messageId = message.messageId + suffix,
                embeddingModelId = modelId,
                text = historySemanticTexts[index],
            )
        }
        val cachedCandidate = cache.get(candidateKey)
        val cachedHistory = historyKeys.map { cache.get(it) }
        val missingInputs = LinkedHashMap<String, Int>()
        if (cachedCandidate == null) missingInputs[candidateSemanticText] = 0
        for (index in cachedHistory.indices) {
            if (cachedHistory[index] == null) {
                missingInputs.putIfAbsent(historySemanticTexts[index], 0)
            }
        }
        val maxInputChars = (listOf(candidateSemanticText) + historySemanticTexts)
            .maxOfOrNull { it.length } ?: 0
        var candidateVector = cachedCandidate?.vector
        val historyVectors = cachedHistory.map { it?.vector }.toMutableList()
        var unavailableReason: String? = null
        if (missingInputs.isEmpty()) {
            PerfTrace.record(
                name = "embedding.rp_dedup.query",
                startedAtNanos = PerfTrace.nowNanos(),
                counters = mapOf(
                    "request_count" to 0L,
                    "candidate_count" to history.size.toLong(),
                    "query_cache_hit" to 1L,
                ),
                labels = mapOf("model_id" to modelId),
            )
        }
        if (missingInputs.isNotEmpty()) {
            if (!budget.tryConsume()) {
                unavailableReason = "embedding_call_limit_reached"
            } else {
                val inputs = missingInputs.keys.toList()
                var failure: Throwable? = null
                val providerStartedAt = PerfTrace.nowNanos()
                val vectors = try {
                    withTimeoutOrNull(embedTimeoutMs) { embed(inputs) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failure = e
                    null
                }
                PerfTrace.record(
                    name = "embedding.rp_dedup.query",
                    startedAtNanos = providerStartedAt,
                    counters = mapOf(
                        "request_count" to 1L,
                        "candidate_count" to history.size.toLong(),
                        "input_count" to inputs.size.toLong(),
                        "query_cache_hit" to 0L,
                    ),
                    labels = mapOf("model_id" to modelId),
                    outcome = when {
                        vectors != null -> "success"
                        failure == null -> "timeout"
                        else -> "error"
                    },
                )
                when {
                    vectors == null ->
                        unavailableReason = if (failure == null) "embedding_timeout" else "embedding_failed"
                    vectors.size != inputs.size -> unavailableReason = "embedding_incomplete"
                    vectors.any { it.isEmpty() || it.any { value -> !value.isFinite() } } ->
                        unavailableReason = "embedding_invalid"

                    else -> {
                        val dimensions = vectors.first().size
                        if (vectors.any { it.size != dimensions }) {
                            unavailableReason = "dimension_mismatch"
                            (listOf(candidateKey) + historyKeys).forEach(cache::remove)
                        } else {
                            val byText = inputs.indices.associate { inputs[it] to vectors[it] }
                            if (candidateVector == null) {
                                candidateVector = byText[candidateSemanticText]
                                candidateVector?.let { cache.put(candidateKey, it) }
                            }
                            for (index in historyKeys.indices) {
                                if (historyVectors[index] == null) {
                                    historyVectors[index] = byText[historySemanticTexts[index]]
                                    historyVectors[index]?.let { cache.put(historyKeys[index], it) }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (unavailableReason != null) {
            return SemanticResult(null, false, unavailableReason, maxInputChars)
        }
        val candidateVec = candidateVector ?: return SemanticResult(null, false, "embedding_incomplete", maxInputChars)
        if (historyVectors.any { it == null || it.size != candidateVec.size }) {
            (listOf(candidateKey) + historyKeys).forEach(cache::remove)
            return SemanticResult(null, false, "dimension_mismatch", maxInputChars)
        }
        val scoreStartedAt = PerfTrace.nowNanos()
        var best = 0f
        for (index in historyVectors.indices) {
            val vector = historyVectors[index] ?: continue
            val similarity = cosineSimilarity(candidateVec, vector).coerceIn(0f, 1f)
            best = max(best, similarity * weights[index])
        }
        PerfTrace.record(
            name = "embedding.rp_dedup.score",
            startedAtNanos = scoreStartedAt,
            counters = mapOf("candidate_count" to historyVectors.size.toLong()),
            labels = mapOf("model_id" to modelId),
        )
        return SemanticResult(
            score = best.coerceIn(0f, 1f),
            used = true,
            unavailableReason = null,
            maxInputChars = maxInputChars,
        )
    }

    private fun RpAnalyzedText.embeddingBody(): String =
        paragraphs.joinToString("\n\n") { it.raw }.trim().ifBlank { original.trim() }

    fun buildRewritePrompt(
        candidateText: String,
        history: List<RpDedupHistoryMessage>,
        report: RpDedupReport,
        attempt: Int,
    ): String {
        val problems = mutableListOf<String>()
        for (trigger in report.hardTriggers) {
            problems += trigger.detail
        }
        val components = report.components
        if (problems.isEmpty() && components != null) {
            if (components.lexical >= 0.50f || components.phrase >= 0.50f) {
                problems += "字词、短语或连续片段与近期回复重复较多"
            }
            if (components.sentenceStructure >= 0.50f) {
                problems += "句式结构、句子顺序或叙述功能排列与近期回复相似"
            }
            if (components.actionChain >= 0.50f) {
                problems += "动作链与近期回复重复，缺少新的状态推进"
            }
            if (components.paragraphStructure >= 0.50f) {
                problems += "段落组织方式与近期回复接近"
            }
            components.semantic?.takeIf { it >= 0.55f }?.let {
                problems += "语义内容与近期回复高度相近，虽然字面不同但仍重复表达了相同推进"
            }
        }
        if (problems.isEmpty()) {
            problems += "综合重复度超过阈值，本轮结构与近期回复过于接近"
        }
        val localParagraph = report.localParagraph
        return buildString {
            appendLine("检测到本轮候选回复与当前分支近期已接受回复存在重复，需要重写。")
            appendLine("这是第 ${attempt + 1} 次生成的重写稿。" + if (attempt > 0) "上一版重写仍未通过检测，本轮必须进一步改变结构。" else "")
            appendLine()
            appendLine("主要问题：")
            problems.distinct().take(6).forEach { appendLine("- $it") }
            if (localParagraph != null) {
                appendLine("- 局部高重复位置：第 ${localParagraph.index + 1} 段（${localParagraph.preview.take(80)}）")
            }
            appendLine()
            appendLine("必须保留：")
            appendLine("- 当前场景、已经发生的事件与因果顺序")
            appendLine("- 角色关系、角色立场、性格、说话方式与角色设定")
            appendLine("- 用户刚刚做出的动作、明确要求、禁止事项与指定格式")
            appendLine("- 关键道具、数值、地点与当前状态")
            appendLine()
            appendLine("本次必须改变：")
            if (localParagraph != null) {
                appendLine("- 优先局部修复第 ${localParagraph.index + 1} 段，改变该段的句式或动作描写；仍需输出完整回复正文，其他段落事实保持不变")
            }
            appendLine("- 叙事入口：不要照搬上一轮的起句、环境铺垫和切入方式")
            appendLine("- 段落结构：改变段落顺序或环境/动作/对白/心理解释的组织方式")
            appendLine("- 重复动作的描写方式：直接承接动作结果，或改为角色决定、外部变化切入")
            appendLine("- 已完成信息的处理方式：不要重新解释上一轮已经确认的身份、地点、物品或结论")
            appendLine()
            appendLine("硬性要求：")
            appendLine("- 至少改变一个明确的句子结构、段落结构或动作链特征，不要只替换同义词。")
            appendLine("- 不要为了降低重复而加入无关事件，不要跳题、截断剧情、改变角色立场或编造事实。")
            appendLine("- 遵守角色卡、RP 设定和本轮用户要求；需要保留的格式、状态栏和必要信息继续保留。")
            append("- 只输出重写后的最终 RP 正文；不要输出分析、分数、检测报告、重写说明或本提示内容。")
        }
    }

    fun hasStructuralChange(
        beforeText: String,
        afterText: String,
    ): Boolean {
        if (beforeText.isBlank() || afterText.isBlank()) return false
        val context = RpDedupTextAnalysis.buildContext(afterText, listOf(beforeText), "")
        val before = RpDedupTextAnalysis.analyze(beforeText, context)
        val after = RpDedupTextAnalysis.analyze(afterText, context)
        if (before.paragraphFunctions != after.paragraphFunctions) return true
        if (before.actionChain != after.actionChain) return true
        if (before.sentenceFunctions != after.sentenceFunctions) return true
        if (before.paragraphPatterns != after.paragraphPatterns) return true
        if (before.sentencePatterns != after.sentencePatterns) return true
        return false
    }

    fun candidateQuality(
        candidateText: String,
        originalText: String,
        report: RpDedupReport,
        userText: String = "",
    ): Float = candidateQualityBreakdown(candidateText, originalText, report, userText).quality

    fun candidateQualityBreakdown(
        candidateText: String,
        originalText: String,
        report: RpDedupReport,
        userText: String = "",
    ): RpDedupQualityBreakdown {
        if (candidateText.isBlank()) {
            return RpDedupQualityBreakdown(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, listOf("blank"))
        }
        val analysisContext = RpDedupTextAnalysis.buildContext(candidateText, listOf(originalText), userText)
        val original = RpDedupTextAnalysis.analyze(originalText, analysisContext)
        val candidate = RpDedupTextAnalysis.analyze(candidateText, analysisContext)
        if (!candidate.hasUsableNarrative) {
            return RpDedupQualityBreakdown(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, listOf("no_narrative"))
        }
        val repeatQuality = 1f - report.repeatScore.coerceIn(0f, 1f)
        val lexicalOverlap = RpDedupScoring.lexicalSimilarity(candidate, original)
        val originalCompact = original.comparison
        val candidateCompact = candidate.comparison
        val entities = analysisContext.entities.filter { originalCompact.contains(it) }
        val numberPattern = Regex("\\d+(?:\\.\\d+)?")
        val originalNumbers = numberPattern.findAll(originalText).map { it.value }.toSet()
        val candidateNumbers = numberPattern.findAll(candidateText).map { it.value }.toSet()
        val retainedEvidence = mutableListOf<Pair<Float, Float>>()
        val entityRetention: Float
        if (entities.isNotEmpty()) {
            entityRetention = entities.count { candidateCompact.contains(it) }.toFloat() / entities.size
            retainedEvidence += entityRetention to 0.55f
        } else {
            entityRetention = 1f
        }
        val numberRetention: Float
        if (originalNumbers.isNotEmpty()) {
            numberRetention = originalNumbers.count { it in candidateNumbers }.toFloat() / originalNumbers.size
            retainedEvidence += numberRetention to 0.25f
        } else {
            numberRetention = 1f
        }
        val originalScenes = original.sceneTags
        val sceneRetention: Float? = if (originalScenes.isEmpty()) {
            null
        } else {
            if (candidate.sceneTags.isEmpty()) {
                0.65f
            } else {
                originalScenes.count { it in candidate.sceneTags }.toFloat() / originalScenes.size
            }.also { retainedEvidence += it to 0.30f }
        }
        val factRetention = if (retainedEvidence.isEmpty()) {
            1f
        } else {
            val evidenceWeight = retainedEvidence.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(0.001f)
            (retainedEvidence.sumOf { (value, weight) ->
                (value * weight).toDouble()
            }.toFloat() / evidenceWeight).coerceIn(0f, 1f)
        }
        val lengthRatio = candidate.units.toFloat() / max(1, original.units)
        val lengthProximity = (1f - min(1f, abs(1f - lengthRatio))).coerceIn(0f, 1f)
        val trimmedEnd = candidateText.trimEnd().lastOrNull()
        val endsCleanly = trimmedEnd == null || trimmedEnd in "。！？!?…」』”\"）)】]"
        val completeness = when {
            lengthRatio < 0.30f -> 0.10f
            lengthRatio < 0.50f -> 0.55f
            lengthRatio > 2.4f -> 0.65f
            endsCleanly -> 1f
            else -> 0.80f
        }
        val formatRetention = if (
            original.formatBlockCount == candidate.formatBlockCount &&
            original.metadataLineCount == candidate.metadataLineCount
        ) {
            1f
        } else {
            0.55f
        }
        var quality = 0.45f * repeatQuality +
            0.20f * factRetention +
            0.15f * completeness +
            0.10f * formatRetention +
            0.10f * lengthProximity
        val sceneDisjoint = originalScenes.isNotEmpty() && candidate.sceneTags.isNotEmpty() &&
            originalScenes.intersect(candidate.sceneTags).isEmpty()
        val topicDrift = lexicalOverlap < 0.08f &&
            (entities.isEmpty() || entityRetention < 0.20f) &&
            (sceneRetention == null || sceneRetention < 0.30f)
        val gateReasons = buildList {
            if (originalNumbers.isNotEmpty() && numberRetention < 0.40f) {
                add("numbers_lost=${"%.3f".format(numberRetention)}")
            }
            if (sceneDisjoint) add("scene_disjoint")
            if (topicDrift) add("topic_drift")
            if (lengthRatio !in 0.45f..2.2f) add("length_ratio=${"%.3f".format(lengthRatio)}")
            if (completeness < 0.40f) add("completeness=${"%.3f".format(completeness)}")
        }
        if (gateReasons.isNotEmpty()) {
            quality *= 0.35f
        }
        return RpDedupQualityBreakdown(
            quality = quality.coerceIn(0f, 1f),
            repeatQuality = repeatQuality,
            factRetention = factRetention,
            completeness = completeness,
            formatRetention = formatRetention,
            lengthProximity = lengthProximity,
            lexicalOverlap = lexicalOverlap,
            lengthRatio = lengthRatio,
            gateReasons = gateReasons,
        )
    }

    fun chooseBetterCandidate(
        originalText: String,
        originalReport: RpDedupReport,
        rewriteText: String,
        rewriteReport: RpDedupReport,
        userText: String = "",
    ): String {
        if (rewriteText.isBlank() || !hasStructuralChange(originalText, rewriteText)) return originalText
        if (!rewriteReport.shouldRewrite) return rewriteText
        val originalQuality = candidateQuality(originalText, originalText, originalReport, userText)
        val rewriteQuality = candidateQuality(rewriteText, originalText, rewriteReport, userText)
        return if (rewriteQuality >= originalQuality) rewriteText else originalText
    }

    private fun fallbackReport(
        settings: RpDedupSettings,
        embedding: RpDedupEmbeddingAvailability,
        historyMessageCount: Int,
        retryCount: Int,
        failureStage: String,
        failureReason: String,
    ): RpDedupReport = RpDedupReport(
        mode = if (settings.mode == RpDedupMode.LIGHT) "light" else "basic",
        embeddingAvailable = embedding.available,
        embeddingUsed = false,
        embeddingUnavailableReason = embedding.unavailableReason.takeUnless { embedding.available },
        cheapScore = 0f,
        semanticScore = null,
        repeatScore = 0f,
        action = "fallback_accept",
        retryCount = retryCount,
        historyMessageCount = historyMessageCount,
        failureStage = failureStage,
        failureReason = failureReason,
        shouldRewrite = false,
    )
}

internal fun trimForEmbedding(
    text: String,
    maxChars: Int = RP_DEDUP_EMBEDDING_MAX_CHARS,
): String {
    val trimmed = text.trim()
    if (trimmed.length <= maxChars) return trimmed
    val head = (maxChars * 7) / 10
    val tail = (maxChars - head).coerceAtLeast(0)
    return trimmed.take(head) + trimmed.takeLast(tail)
}

internal fun cosineSimilarity(
    a: List<Float>,
    b: List<Float>,
): Float {
    if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
    var dot = 0.0
    var normA = 0.0
    var normB = 0.0
    for (index in a.indices) {
        val x = a[index].toDouble()
        val y = b[index].toDouble()
        dot += x * y
        normA += x * x
        normB += y * y
    }
    if (normA <= 0.0 || normB <= 0.0) return 0f
    return (dot / (sqrt(normA) * sqrt(normB))).toFloat()
}

private fun percent(value: Float): String = "${(value.coerceIn(0f, 1f) * 100f).roundToInt()}%"
