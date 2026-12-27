package me.rerere.rikkahub.data.trpg.repository

import me.rerere.rikkahub.data.db.entity.TrpgCommitEntity
import me.rerere.rikkahub.data.db.entity.TrpgDraftEntity
import me.rerere.rikkahub.data.db.entity.TrpgProviderAttemptEntity
import me.rerere.rikkahub.data.db.entity.TrpgSaveEntity
import me.rerere.rikkahub.data.db.entity.TrpgStateSnapshotEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryRevisionEntity
import me.rerere.rikkahub.data.db.entity.TrpgToolExecutionEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnStepEntity
import me.rerere.rikkahub.data.trpg.runtime.TrpgMemoryFence
import me.rerere.rikkahub.data.trpg.runtime.TrpgRecoverySnapshot
import me.rerere.rikkahub.data.trpg.runtime.TrpgTurnLease

data class TrpgAttemptSummary(
    val attemptCount: Int,
    val reservedUnits: Long,
)

data class TrpgSubmitTurnCommand(
    val saveId: String,
    val turnId: String,
    val actionId: String,
    val actionText: String,
    val selectionJson: String?,
    val draftDigest: ByteArray,
    val baseSeq: Int,
    val baseHash: ByteArray,
    val routeHash: ByteArray,
    val now: Long,
)

data class TrpgSubmitTurnResult(
    val turn: TrpgTurnEntity,
    val created: Boolean,
)

data class TrpgCreateSaveCommand(
    val saveId: String,
    val storyCardId: String,
    val storyRevision: Int,
    val pcId: String,
    val pcRevision: Int,
    val difficulty: String,
    val initialProjectionJson: String,
    val initialStateJson: String,
    val now: Long,
)

data class TrpgForkSaveCommand(
    val parentSaveId: String,
    val newSaveId: String,
    val forkFromSeq: Int,
    val forkOpId: String,
    val forkInputHash: ByteArray,
    val now: Long,
)

interface TrpgRuntimeRepository {
    suspend fun getSave(saveId: String): TrpgSaveEntity?
    suspend fun getLatestDraft(saveId: String): TrpgDraftEntity?
    suspend fun getStoryRevision(storyCardId: String, revision: Int): TrpgStoryRevisionEntity?
    suspend fun getTurn(turnId: String): TrpgTurnEntity?
    suspend fun getTurnByAction(saveId: String, actionId: String): TrpgTurnEntity?
    suspend fun getActiveTurn(saveId: String): TrpgTurnEntity?
    suspend fun getSteps(turnId: String): List<TrpgTurnStepEntity>
    suspend fun getToolExecutions(turnId: String, stepNumber: Int): List<TrpgToolExecutionEntity>
    suspend fun getToolExecution(callKey: String): TrpgToolExecutionEntity?
    suspend fun getProviderAttempts(scopeId: String, stepNumber: Int): List<TrpgProviderAttemptEntity>
    suspend fun getAttemptSummary(scopeId: String): TrpgAttemptSummary
    suspend fun getCommit(saveId: String, sequence: Int): TrpgCommitEntity?
    suspend fun getCommitByTurn(saveId: String, turnId: String): TrpgCommitEntity?
    suspend fun getRecentCommits(saveId: String, limit: Int): List<TrpgCommitEntity> = emptyList()
    suspend fun getMemorySummaries(saveId: String, limit: Int): List<String> = emptyList()
    suspend fun getSnapshot(saveId: String, sequence: Int): TrpgStateSnapshotEntity?
    suspend fun submitTurn(command: TrpgSubmitTurnCommand): TrpgSubmitTurnResult
    suspend fun claimLease(
        saveId: String,
        turnId: String,
        expectedEpoch: Int,
        runnerId: String,
        now: Long,
    ): TrpgTurnEntity
    suspend fun isEpochCurrent(turnId: String, runEpoch: Int): Boolean
    suspend fun transitionTurn(
        lease: TrpgTurnLease,
        newPhase: String,
        terminalCode: String?,
        committedSeq: Int?,
        now: Long,
    ): TrpgTurnEntity
    suspend fun insertPreparedStep(lease: TrpgTurnLease, step: TrpgTurnStepEntity): TrpgTurnStepEntity
    suspend fun sealStep(
        lease: TrpgTurnLease,
        turnId: String,
        stepNumber: Int,
        envelopeJson: String,
        envelopeHash: ByteArray,
        finishReason: String,
        sealedAt: Long,
    ): TrpgTurnStepEntity
    suspend fun markStepFailed(lease: TrpgTurnLease, turnId: String, stepNumber: Int, now: Long)
    suspend fun reserveAttempt(
        lease: TrpgTurnLease,
        stepNumber: Int,
        providerId: String,
        keyId: String,
        routeHash: ByteArray,
        reservedUnits: Long,
        inputDigest: ByteArray,
        now: Long,
    ): TrpgProviderAttemptEntity
    suspend fun markAttemptDispatched(
        lease: TrpgTurnLease,
        attempt: TrpgProviderAttemptEntity,
        now: Long,
    ): TrpgProviderAttemptEntity
    suspend fun settleAttempt(
        lease: TrpgTurnLease,
        attempt: TrpgProviderAttemptEntity,
        state: String,
        usageStatus: String,
        settledUnits: Long?,
        outputDigest: ByteArray?,
        errorCode: String?,
        now: Long,
    ): TrpgProviderAttemptEntity
    suspend fun insertToolPending(
        lease: TrpgTurnLease,
        turnId: String,
        stepNumber: Int,
        ordinal: Int,
        callKey: String,
        toolName: String,
        validatedArgs: String,
        now: Long,
    ): TrpgToolExecutionEntity
    suspend fun markToolRunning(
        lease: TrpgTurnLease,
        callKey: String,
        now: Long,
    ): TrpgToolExecutionEntity
    suspend fun settleTool(
        lease: TrpgTurnLease,
        turnId: String,
        stepNumber: Int,
        ordinal: Int,
        callKey: String,
        status: String,
        resultJson: String,
        resultDigest: ByteArray,
        now: Long,
    ): TrpgToolExecutionEntity
    suspend fun commitReadyTurn(
        lease: TrpgTurnLease,
        saveId: String,
        turnId: String,
        newStateJson: String,
        patchJson: String?,
        publicResultJson: String,
        now: Long,
    ): TrpgCommitEntity
    suspend fun recoverActiveTurn(saveId: String, now: Long): TrpgRecoverySnapshot
    suspend fun cancelTurn(
        saveId: String,
        turnId: String,
        now: Long,
        errorCode: String,
    ): TrpgTurnEntity?
    suspend fun createSave(command: TrpgCreateSaveCommand): TrpgSaveEntity
    suspend fun forkSave(command: TrpgForkSaveCommand): TrpgSaveEntity
    suspend fun clearMemory(saveId: String): TrpgMemoryFence
}
