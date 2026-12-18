package me.rerere.rikkahub.data.ai.dedup

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

internal const val RP_DEDUP_CHEAP_PASS = 0.45f
internal const val RP_DEDUP_CHEAP_REWRITE = 0.82f
internal const val RP_DEDUP_DEFAULT_THRESHOLD = 0.70f
internal const val RP_DEDUP_SHORT_UNITS = 28
internal const val RP_DEDUP_LONG_UNITS = 180
internal const val RP_DEDUP_EMBEDDING_MAX_CHARS = 2400
internal const val RP_DEDUP_LONG_FRAGMENT_CHARS = 32
internal const val RP_DEDUP_REWRITE_MIN_QUALITY = 0.45f

internal enum class RpDedupIntent(val wireName: String) {
    NORMAL_CONTINUATION("normal_continuation"),
    RECAP("recap"),
    QUOTE("quote"),
    REWRITE("rewrite"),
    IMITATE("imitate"),
    FORMAT_OUTPUT("format_output"),
}

internal data class RpDedupExemption(
    val intent: RpDedupIntent = RpDedupIntent.NORMAL_CONTINUATION,
    val skip: Boolean = false,
    val thresholdDelta: Float = 0f,
    val disableStructureHardTriggers: Boolean = false,
    val disableSemantic: Boolean = false,
    val literaryMarker: String? = null,
)

internal data class RpDedupHistoryMessage(
    val messageId: String,
    val branchId: String,
    val text: String,
)

internal data class RpDedupRequestContext(
    val conversationId: String,
    val branchId: String,
    val candidateMessageId: String,
    val userText: String = "",
)

/**
 * 每次执行前由调用方根据最新设置解析的嵌入模型快照。
 *
 * [embed] 只负责一次批量向量请求；调用次数由 [RpDedupEmbeddingBudget] 控制。
 */
internal data class RpDedupEmbeddingAvailability(
    val available: Boolean,
    val modelId: String? = null,
    val modelName: String? = null,
    val unavailableReason: String? = null,
    val embed: (suspend (List<String>) -> List<List<Float>>)? = null,
)

internal class RpDedupEmbeddingBudget(val limit: Int) {
    private var usedCount = 0

    val used: Int
        get() = usedCount

    val remaining: Int
        get() = (limit.coerceAtLeast(0) - usedCount).coerceAtLeast(0)

    @Synchronized
    fun tryConsume(): Boolean {
        if (usedCount >= limit.coerceAtLeast(0)) return false
        usedCount += 1
        return true
    }
}

internal data class RpDedupComponentScores(
    val lexical: Float,
    val phrase: Float,
    val sentenceStructure: Float,
    val actionChain: Float,
    val paragraphStructure: Float,
    val semantic: Float? = null,
)

internal data class RpDedupHardTrigger(
    val code: String,
    val detail: String,
    val paragraphIndex: Int? = null,
)

internal data class RpDedupParagraphScore(
    val index: Int,
    val preview: String,
    val score: Float,
    val bestHistoryIndex: Int? = null,
)

internal data class RpDedupReport(
    val mode: String,
    val embeddingAvailable: Boolean,
    val embeddingUsed: Boolean,
    val embeddingUnavailableReason: String?,
    val cheapScore: Float,
    val semanticScore: Float?,
    val repeatScore: Float,
    val action: String,
    val retryCount: Int,
    val historyMessageCount: Int,
    val failureStage: String? = null,
    val failureReason: String? = null,
    val components: RpDedupComponentScores? = null,
    val hardTriggers: List<RpDedupHardTrigger> = emptyList(),
    val maxParagraphScore: Float? = null,
    val longestRepeatedFragment: Int = 0,
    val structureRepeatCount: Int = 0,
    val localParagraph: RpDedupParagraphScore? = null,
    val sceneShifted: Boolean = false,
    val intent: String = RpDedupIntent.NORMAL_CONTINUATION.wireName,
    val shouldRewrite: Boolean = false,
    val embeddingInputChars: Int = 0,
    val embeddingCallsUsed: Int = 0,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("mode", mode)
        put("embedding_available", embeddingAvailable)
        put("embedding_used", embeddingUsed)
        put(
            "embedding_unavailable_reason",
            embeddingUnavailableReason?.let(::JsonPrimitive) ?: JsonNull,
        )
        put("cheap_score", cheapScore.round3())
        put("semantic_score", semanticScore?.round3()?.let(::JsonPrimitive) ?: JsonNull)
        put("repeat_score", repeatScore.round3())
        put("action", action)
        put("retry_count", retryCount)
        put("history_message_count", historyMessageCount)
        put("failure_stage", failureStage?.let(::JsonPrimitive) ?: JsonNull)
        put("failure_reason", failureReason?.let(::JsonPrimitive) ?: JsonNull)
        put("max_paragraph_score", maxParagraphScore?.round3()?.let(::JsonPrimitive) ?: JsonNull)
        put("longest_repeated_fragment", longestRepeatedFragment)
        put("structure_repeat_count", structureRepeatCount)
        put("scene_shifted", sceneShifted)
        put("intent", intent)
        put("embedding_call_count", embeddingCallsUsed)
        components?.let { scores ->
            put(
                "components",
                buildJsonObject {
                    put("lexical_score", scores.lexical.round3())
                    put("phrase_score", scores.phrase.round3())
                    put("sentence_structure_score", scores.sentenceStructure.round3())
                    put("action_chain_score", scores.actionChain.round3())
                    put("paragraph_structure_score", scores.paragraphStructure.round3())
                    put("semantic_score", scores.semantic?.round3()?.let(::JsonPrimitive) ?: JsonNull)
                },
            )
        }
        if (hardTriggers.isNotEmpty()) {
            put(
                "hard_triggers",
                buildJsonArray {
                    hardTriggers.forEach { trigger ->
                        add(
                            buildJsonObject {
                                put("code", trigger.code)
                                trigger.paragraphIndex?.let { put("paragraph_index", it) }
                            }
                        )
                    }
                },
            )
        }
        localParagraph?.let { paragraph ->
            put(
                "local_paragraph",
                buildJsonObject {
                    put("index", paragraph.index)
                    put("score", paragraph.score.round3())
                },
            )
        }
    }
}

private fun Float.round3(): Float = (this * 1000f).roundToInt() / 1000f
