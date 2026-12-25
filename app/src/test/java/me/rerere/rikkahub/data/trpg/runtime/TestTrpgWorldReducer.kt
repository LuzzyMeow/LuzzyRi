package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal class TestTrpgWorldReducer : TrpgWorldReducer {
    override suspend fun reduce(input: TrpgReduceInput): TrpgWorldPlanV1 {
        val root = TrpgJson.parse(input.baseStateJson) as? JsonObject
            ?: throw TrpgRuntimeException("FAILED_RULE")
        val state = root.toMutableMap().apply {
            val playNo = (this["playNo"] as? JsonPrimitive)?.intOrNull ?: 0
            put("playNo", JsonPrimitive(playNo + 1))
        }
        val plan = TrpgWorldPlanV1(
            baseSeq = input.baseSeq,
            baseHashHex = input.baseHashHex,
            resolvedAction = input.actionText,
            orderedEffects = emptyList(),
            rollRefs = input.toolReceipts.filter { it.toolName == TrpgValidatedToolCall.TOOL_CHECK }.map { it.callKey },
            processedEvents = emptyList(),
            chapterTransitions = emptyList(),
            ending = null,
            afterStateJson = TrpgJson.encode(JsonObject(state)),
            statePatchJson = TrpgJson.encode(mapOf("schemaVersion" to 1, "kind" to "test-state-patch")),
            publicResultJson = "",
        )
        return plan.copy(publicResultJson = publicResult(plan, input.toolReceipts))
    }

    override fun publicResult(plan: TrpgWorldPlanV1, receipts: List<TrpgToolReceiptView>): String =
        TrpgJson.encode(
            mapOf(
                "schemaVersion" to 1,
                "kind" to "test-public-result",
                "stateHashHex" to TrpgDigests.stateHash(plan.afterStateJson).toHex(),
                "toolCount" to receipts.size,
            ),
        )

    override fun fallbackNarrationTemplate(plan: TrpgWorldPlanV1): TrpgNarrationTemplate =
        TrpgNarrationTemplate("local-fallback-v1", "{{action}} {{facts}}")
}
