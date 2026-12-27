package me.rerere.rikkahub.data.trpg.rules

import me.rerere.rikkahub.data.trpg.domain.ChapterOutcome
import me.rerere.rikkahub.data.trpg.domain.Difficulty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgGrowthRulesTest {
    @Test
    fun onlyPositiveAwardsConsumeSlotsForThisUnitAndLineage() {
        val first = source().copy(
            rewardNamespace = "harbor", rewardUnit = "chapter2", currencyDeltaUnits = 8,
            awardSlot = AwardSlot.FIRST,
        )
        val other = first.copy(rewardUnit = "chapter1", rootLineageId = "save-2")
        val zero = first.copy(currencyDeltaUnits = 0, awardSlot = AwardSlot.ZERO, rootLineageId = "save-2")
        val ledger = PcLedgerStateV1("pc-1", listOf(other, zero))
        fun slot(state: PcLedgerStateV1, lineage: String) =
            TrpgGrowthRules.nextAwardSlot(state, "harbor", "chapter2", lineage)
        assertEquals(AwardSlot.FIRST, slot(ledger, "save-2"))
        val paid = ledger.copy(entries = ledger.entries + first)
        assertEquals(AwardSlot.ZERO, slot(paid, "save-1"))
        assertEquals(AwardSlot.REPLAY_1, slot(paid, "save-2"))
        val replay = first.copy(rootLineageId = "save-2", awardSlot = AwardSlot.REPLAY_1, currencyDeltaUnits = 2)
        assertEquals(AwardSlot.ZERO, slot(paid.copy(entries = paid.entries + replay), "save-3"))
    }

    private fun source(slot: AwardSlot = AwardSlot.ZERO) = LedgerEntryV1(
        pcId = "pc-1",
        seq = 0,
        opId = "",
        entryKind = LedgerEntryKind.GRANT,
        currencyDeltaUnits = 0,
        sourceSaveId = "save-1",
        sourcePlaySeq = 1,
        sourceCommitHash = "a".repeat(64),
        sourceStateHash = "a".repeat(64),
        sourceActionId = "commit:play",
        sourceStoryCardId = "story-1",
        sourceStoryRevision = 1,
        rootLineageId = "save-1",
    )

    @Test
    fun levelRewardAppliesDifficultyOutcomeSlotAndCaps() {
        val full = TrpgGrowthRules.levelRewardUnits(
            baseUnits = 8,
            difficulty = Difficulty.STANDARD,
            endingOutcome = ChapterOutcome.COMPLETED,
            slot = AwardSlot.FIRST,
            familyRemaining = 120,
            tierRemaining = 24,
        )
        assertEquals(8, full)
        val hardReplay = TrpgGrowthRules.levelRewardUnits(
            baseUnits = 8,
            difficulty = Difficulty.HARD,
            endingOutcome = ChapterOutcome.PARTIAL,
            slot = AwardSlot.REPLAY_1,
            familyRemaining = 120,
            tierRemaining = 24,
        )
        assertEquals(1, hardReplay)
        val capped = TrpgGrowthRules.levelRewardUnits(
            baseUnits = 8,
            difficulty = Difficulty.HARD,
            endingOutcome = ChapterOutcome.COMPLETED,
            slot = AwardSlot.FIRST,
            familyRemaining = 3,
            tierRemaining = 24,
        )
        assertEquals(3, capped)
    }

    @Test
    fun grantAllowsSameRewardUnitInDifferentSlotsButRejectsDuplicateSlot() {
        val state = PcLedgerStateV1(pcId = "pc-1")
        val first = TrpgGrowthRules.grant(
            state = state,
            opId = "grant_first",
            namespace = "rw-test",
            rewardUnit = "unit-a",
            slot = AwardSlot.FIRST,
            awardedUnits = 4,
            source = source(),
        )
        assertTrue(first is LedgerResult.Accepted)
        val afterFirst = state.copy(entries = listOf((first as LedgerResult.Accepted).entry), headSeq = 1)
        val duplicateSlot = TrpgGrowthRules.grant(
            state = afterFirst,
            opId = "grant_other_unit_first",
            namespace = "rw-test",
            rewardUnit = "unit-b",
            slot = AwardSlot.FIRST,
            awardedUnits = 4,
            source = source(),
        )
        assertTrue(duplicateSlot is LedgerResult.Accepted)
        val afterOtherUnit = afterFirst.copy(
            entries = afterFirst.entries + (duplicateSlot as LedgerResult.Accepted).entry,
            headSeq = 2,
        )
        val duplicateSameUnit = TrpgGrowthRules.grant(
            state = afterOtherUnit,
            opId = "grant_unit_a_first_again",
            namespace = "rw-test",
            rewardUnit = "unit-a",
            slot = AwardSlot.FIRST,
            awardedUnits = 4,
            source = source(),
        )
        assertTrue(duplicateSameUnit is LedgerResult.Rejected)
        val replay = TrpgGrowthRules.grant(
            state = afterOtherUnit,
            opId = "grant_replay",
            namespace = "rw-test",
            rewardUnit = "unit-a",
            slot = AwardSlot.REPLAY_1,
            awardedUnits = 1,
            source = source().copy(rootLineageId = "save-2"),
        )
        assertTrue(replay is LedgerResult.Accepted)
    }

    @Test
    fun respecThenUpgradeThenRespecAgainAllowsSecondRespecAndExcludesRefundedAllocations() {
        val state = PcLedgerStateV1(pcId = "pc-1")
        val firstGrant = TrpgGrowthRules.grant(
            state = state,
            opId = "grant_first",
            namespace = "rw-test",
            rewardUnit = "unit-a",
            slot = AwardSlot.FIRST,
            awardedUnits = 12,
            source = source(),
        ) as LedgerResult.Accepted
        val s1 = state.copy(entries = listOf(firstGrant.entry), headSeq = 1)
        val alloc1 = TrpgGrowthRules.allocate(s1, "alloc_one", """{"attribute":"WIL"}""", costGp = 1) as LedgerResult.Accepted
        val s2 = s1.copy(entries = s1.entries + alloc1.entry, headSeq = 2)
        val refunds1 = TrpgGrowthRules.respec(
            state = s2,
            batchOpId = "respec_one",
            operations = listOf(TrpgGrowthRules.RespecOperation("alloc_one", 4)),
            itemCount = 1,
            inSafePoint = true,
            hasActiveTurn = false,
        )!!
        val s3 = s2.copy(entries = s2.entries + refunds1, headSeq = refunds1.last().seq)
        assertEquals(emptyList<String>(), TrpgGrowthRules.remainingAllocationOpIds(s3.entries))
        val alloc2 = TrpgGrowthRules.allocate(s3, "alloc_two", """{"attribute":"STR"}""", costGp = 1) as LedgerResult.Accepted
        val s4 = s3.copy(entries = s3.entries + alloc2.entry, headSeq = alloc2.entry.seq)
        assertEquals(listOf("alloc_two"), TrpgGrowthRules.remainingAllocationOpIds(s4.entries))
        val refunds2 = TrpgGrowthRules.respec(
            state = s4,
            batchOpId = "respec_two",
            operations = listOf(TrpgGrowthRules.RespecOperation("alloc_two", 4)),
            itemCount = 1,
            inSafePoint = true,
            hasActiveTurn = false,
        )
        assertTrue(refunds2 != null)
        assertEquals(setOf("alloc_one", "alloc_two"), TrpgGrowthRules.refundedAllocationOpIds(s4.entries + refunds2!!))
    }
}
