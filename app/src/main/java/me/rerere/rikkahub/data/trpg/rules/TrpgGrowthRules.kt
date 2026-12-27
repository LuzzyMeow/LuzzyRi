package me.rerere.rikkahub.data.trpg.rules

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.rikkahub.data.trpg.domain.*

@Serializable
enum class LedgerEntryKind { GRANT, ALLOCATE, REFUND, RESPEC_FEE, ADMIN_CORRECTION }

@Serializable
enum class AwardSlot { FIRST, REPLAY_1, ZERO }

@Serializable
data class LedgerEntryV1(
    val pcId: String,
    val seq: Int,
    val opId: String,
    val entryKind: LedgerEntryKind,
    val rulesetFamily: String = TrpgRules.RULESET_ID,
    val formulaVersion: String = TrpgRules.FORMULA_VERSION,
    val currencyDeltaUnits: Int,
    val inputJson: String = "{}",
    val rewardNamespace: String? = null,
    val rewardUnit: String? = null,
    val awardSlot: AwardSlot? = null,
    val sourceSaveId: String? = null,
    val sourcePlaySeq: Int? = null,
    val sourceCommitHash: String? = null,
    val sourceStateHash: String? = null,
    val sourceActionId: String? = null,
    val sourceStoryCardId: String? = null,
    val sourceStoryRevision: Int? = null,
    val allocationJson: String? = null,
    val rootLineageId: String? = null,
)

sealed interface LedgerResult {
    data class Accepted(val entry: LedgerEntryV1) : LedgerResult
    data class Rejected(val code: String, val message: String) : LedgerResult
}

data class PcLedgerStateV1(
    val pcId: String,
    val entries: List<LedgerEntryV1> = emptyList(),
    val headSeq: Int = 0,
    val appliedPcRevision: Int = 1,
) {
    val earnedUnits: Int get() = entries.filter { it.entryKind == LedgerEntryKind.GRANT }.sumOf { it.currencyDeltaUnits }
    val balanceUnits: Int get() = entries.sumOf { it.currencyDeltaUnits }
    val level: Int get() = minOf(TrpgRules.LEVEL_CAP, 1 + earnedUnits / 24)
    val growthSlots: Int get() = ProjectionV1.expectedGrowthSlots(level)
}

data class MechanicsFingerprintV1(
    val publisherId: String,
    val rulesetFamily: String,
    val formulaVersion: String,
    val rewardUnit: String,
    val conditions: Map<String, String> = emptyMap(),
    val amountCapUnits: Int = TrpgRules.REWARD_CAP_SINGLE,
    val capUnits: Int = TrpgRules.REWARD_CAP_FAMILY,
)

object TrpgGrowthRules {
    /** Branches share a lineage. A zero grant never consumes either paying slot. */
    fun nextAwardSlot(state: PcLedgerStateV1, namespace: String, unit: String, lineage: String): AwardSlot {
        val paid = state.entries.filter {
            it.entryKind == LedgerEntryKind.GRANT && it.rewardNamespace == namespace &&
                it.rewardUnit == unit && it.currencyDeltaUnits > 0
        }
        return when {
            paid.none { it.awardSlot == AwardSlot.FIRST } -> AwardSlot.FIRST
            paid.any { it.rootLineageId == lineage || it.awardSlot == AwardSlot.REPLAY_1 } -> AwardSlot.ZERO
            else -> AwardSlot.REPLAY_1
        }
    }

    fun levelFor(earnedUnits: Int): Int =
        TrpgRules.LEVEL_CAP.coerceAtMost(1 + earnedUnits.coerceAtLeast(0) / 24)

    fun capExhausted(earnedUnits: Int): Boolean = earnedUnits >= TrpgRules.REWARD_CAP_FAMILY

    fun levelRewardUnits(
        baseUnits: Int,
        difficulty: Difficulty,
        endingOutcome: ChapterOutcome,
        slot: AwardSlot,
        familyRemaining: Int,
        tierRemaining: Int,
    ): Int {
        val outcomePct = when (endingOutcome) {
            ChapterOutcome.COMPLETED -> 100
            ChapterOutcome.PARTIAL -> 50
            ChapterOutcome.FAILED -> 0
            else -> 0
        }
        val slotPct = when (slot) {
            AwardSlot.FIRST -> 100
            AwardSlot.REPLAY_1 -> 25
            AwardSlot.ZERO -> 0
        }
        val raw = (baseUnits.coerceIn(0, 48) * difficulty.multiplierPercent * outcomePct) / 10_000.0
        val rounded = kotlin.math.floor(raw + 0.5).toInt().coerceIn(0, TrpgRules.REWARD_CAP_SINGLE)
        return minOf(rounded * slotPct / 100, familyRemaining.coerceAtLeast(0), tierRemaining.coerceAtLeast(0))
    }

    fun mechanicsNamespace(fingerprint: MechanicsFingerprintV1): String {
        val hash = CanonicalJson.sha256(canonicalFingerprint(fingerprint))
        return "rw-" + hash.take(24)
    }

    private fun canonicalFingerprint(fingerprint: MechanicsFingerprintV1): Any = mapOf(
        "publisherId" to fingerprint.publisherId,
        "rulesetFamily" to fingerprint.rulesetFamily,
        "formulaVersion" to fingerprint.formulaVersion,
        "rewardUnit" to fingerprint.rewardUnit,
        "conditions" to fingerprint.conditions.toSortedMap(),
        "amountCapUnits" to fingerprint.amountCapUnits,
        "capUnits" to fingerprint.capUnits,
    )

    fun grant(
        state: PcLedgerStateV1,
        opId: String,
        namespace: String,
        rewardUnit: String,
        slot: AwardSlot,
        awardedUnits: Int,
        source: LedgerEntryV1,
    ): LedgerResult {
        requireId(opId, "opId")
        if (state.entries.any { it.opId == opId }) {
            val existing = state.entries.first { it.opId == opId }
            if (existing.entryKind == LedgerEntryKind.GRANT &&
                existing.rewardNamespace == namespace &&
                existing.rewardUnit == rewardUnit &&
                existing.currencyDeltaUnits == awardedUnits
            ) return LedgerResult.Accepted(existing)
            return LedgerResult.Rejected("IDEMPOTENCY_CONFLICT", "opId reused with different grant payload")
        }
        if (slot != AwardSlot.ZERO) {
            val duplicate = state.entries.any {
                it.entryKind == LedgerEntryKind.GRANT && it.rewardNamespace == namespace &&
                    it.rewardUnit == rewardUnit && it.awardSlot == slot
            }
            if (duplicate) return LedgerResult.Rejected("REWARD_DUPLICATE", "reward slot already granted")
        }
        if (awardedUnits < 0) return LedgerResult.Rejected("FAILED_RULE", "negative grant")
        if (slot == AwardSlot.ZERO && awardedUnits != 0) return LedgerResult.Rejected("FAILED_RULE", "ZERO slot must grant 0")
        if (slot != AwardSlot.ZERO && awardedUnits == 0) return LedgerResult.Rejected("FAILED_RULE", "non-ZERO slot must grant positive units")
        if (state.earnedUnits + awardedUnits > TrpgRules.REWARD_CAP_FAMILY) {
            return LedgerResult.Rejected("FAILED_RULE", "reward exceeds family cap")
        }
        val entry = source.copy(
            pcId = state.pcId,
            seq = state.headSeq + 1,
            opId = opId,
            entryKind = LedgerEntryKind.GRANT,
            currencyDeltaUnits = awardedUnits,
            rewardNamespace = namespace,
            rewardUnit = rewardUnit,
            awardSlot = slot,
            rootLineageId = source.rootLineageId ?: error("grant requires root lineage"),
        )
        return LedgerResult.Accepted(entry)
    }

    fun attributeUpgradeCost(currentValue: Int): Int? = when (currentValue) {
        2, 3 -> 1
        4 -> 2
        else -> null
    }

    fun skillUpgradeCost(currentRank: Int): Int? = when (currentRank) {
        0 -> 1
        1 -> 2
        2 -> 3
        else -> null
    }

    fun allocate(
        state: PcLedgerStateV1,
        opId: String,
        allocationJson: String,
        costGp: Int,
    ): LedgerResult {
        requireId(opId, "opId")
        if (state.entries.any { it.opId == opId }) return LedgerResult.Rejected("IDEMPOTENCY_CONFLICT", "duplicate opId")
        if (costGp <= 0) return LedgerResult.Rejected("FAILED_RULE", "allocation cost must be positive")
        val units = costGp * TrpgRules.UNITS_PER_GP
        if (state.balanceUnits < units) return LedgerResult.Rejected("FAILED_RULE", "insufficient growth balance")
        return LedgerResult.Accepted(
            LedgerEntryV1(
                pcId = state.pcId,
                seq = state.headSeq + 1,
                opId = opId,
                entryKind = LedgerEntryKind.ALLOCATE,
                currencyDeltaUnits = -units,
                allocationJson = allocationJson,
                inputJson = CanonicalJson.encode(mapOf("schemaVersion" to 1, "allocation" to allocationJson)),
            ),
        )
    }

    data class RespecOperation(
        val allocationOpId: String,
        val amountUnits: Int,
    )

    fun respec(
        state: PcLedgerStateV1,
        batchOpId: String,
        operations: List<RespecOperation>,
        itemCount: Int,
        feePerItemGp: Int = 1,
        inSafePoint: Boolean,
        hasActiveTurn: Boolean,
    ): List<LedgerEntryV1>? {
        if (!inSafePoint || hasActiveTurn) return null
        if (operations.isEmpty() || operations.any { it.amountUnits <= 0 }) return null
        if (state.entries.any { it.opId == batchOpId }) return null
        val feeUnits = itemCount * feePerItemGp * TrpgRules.UNITS_PER_GP
        val availableRefund = operations.sumOf { op ->
            val allocated = state.entries.firstOrNull { it.opId == op.allocationOpId && it.entryKind == LedgerEntryKind.ALLOCATE }
                ?: return null
            val alreadyRefunded = state.entries
                .filter { it.entryKind == LedgerEntryKind.REFUND && reversedAllocationOpId(it.inputJson) == op.allocationOpId }
                .sumOf { -it.currencyDeltaUnits }
            val remaining = (-allocated.currencyDeltaUnits - alreadyRefunded).coerceAtLeast(0)
            if (op.amountUnits > remaining) return null
            op.amountUnits
        }
        if (availableRefund + state.balanceUnits < feeUnits) return null
        var seq = state.headSeq
        val entries = mutableListOf<LedgerEntryV1>()
        operations.forEachIndexed { index, operation ->
            seq += 1
            entries += LedgerEntryV1(
                pcId = state.pcId,
                seq = seq,
                opId = "${batchOpId}_r$index",
                entryKind = LedgerEntryKind.REFUND,
                currencyDeltaUnits = operation.amountUnits,
                inputJson = CanonicalJson.encode(
                    mapOf("schemaVersion" to 1, "reversesOpId" to operation.allocationOpId),
                ),
            )
        }
        if (feeUnits > 0) {
            seq += 1
            entries += LedgerEntryV1(
                pcId = state.pcId,
                seq = seq,
                opId = "${batchOpId}_fee",
                entryKind = LedgerEntryKind.RESPEC_FEE,
                currencyDeltaUnits = -feeUnits,
                allocationJson = CanonicalJson.encode(
                    mapOf("itemCount" to itemCount, "feePerItemGP" to feePerItemGp),
                ),
                inputJson = CanonicalJson.encode(mapOf("schemaVersion" to 1)),
            )
        }
        return entries
    }

    fun refundedAllocationOpIds(entries: List<LedgerEntryV1>): Set<String> =
        entries.asSequence()
            .filter { it.entryKind == LedgerEntryKind.REFUND }
            .mapNotNull { reversedAllocationOpId(it.inputJson) }
            .toSet()

    fun remainingAllocationOpIds(entries: List<LedgerEntryV1>): List<String> {
        val refunded = refundedAllocationOpIds(entries)
        return entries
            .filter { it.entryKind == LedgerEntryKind.ALLOCATE && it.opId !in refunded }
            .map { it.opId }
    }

    private fun reversedAllocationOpId(inputJson: String): String? {
        val obj = runCatching { Json.parseToJsonElement(inputJson) as? JsonObject }.getOrNull() ?: return null
        return (obj["reversesOpId"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
