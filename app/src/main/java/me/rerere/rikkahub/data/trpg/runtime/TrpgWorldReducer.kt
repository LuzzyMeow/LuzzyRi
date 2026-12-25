package me.rerere.rikkahub.data.trpg.runtime


/**
 * Local rules-engine boundary. Implementations must be deterministic for the same persisted
 * base state, action and sealed tool receipts, and must never derive authoritative facts from prose.
 */
interface TrpgWorldReducer {
    suspend fun reduce(input: TrpgReduceInput): TrpgWorldPlanV1
    fun publicResult(plan: TrpgWorldPlanV1, receipts: List<TrpgToolReceiptView>): String
    fun fallbackNarrationTemplate(plan: TrpgWorldPlanV1): TrpgNarrationTemplate
}
