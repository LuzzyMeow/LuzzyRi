package me.rerere.rikkahub.data.trpg.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteStatement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.TrpgStorageDao
import me.rerere.rikkahub.data.db.entity.TrpgCommitEntity
import me.rerere.rikkahub.data.db.entity.TrpgDraftEntity
import me.rerere.rikkahub.data.db.entity.TrpgProviderAttemptEntity
import me.rerere.rikkahub.data.db.entity.TrpgSaveEntity
import me.rerere.rikkahub.data.db.entity.TrpgStateSnapshotEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryRevisionEntity
import me.rerere.rikkahub.data.db.entity.TrpgToolExecutionEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnStepEntity
import me.rerere.rikkahub.data.trpg.runtime.TrpgDigests
import me.rerere.rikkahub.data.trpg.runtime.TrpgJson
import me.rerere.rikkahub.data.trpg.runtime.TrpgMemoryFence
import me.rerere.rikkahub.data.trpg.runtime.TrpgRecoverySnapshot
import me.rerere.rikkahub.data.trpg.runtime.TrpgRequestManifestV1
import me.rerere.rikkahub.data.trpg.runtime.TrpgRuntimeException
import me.rerere.rikkahub.data.trpg.runtime.TrpgRuntimeLimits
import me.rerere.rikkahub.data.trpg.runtime.TrpgSealedStepEnvelopeV1
import me.rerere.rikkahub.data.trpg.runtime.TrpgToolSchema
import me.rerere.rikkahub.data.trpg.runtime.TrpgTurnLease
import me.rerere.rikkahub.data.trpg.runtime.TrpgValidatedToolCall
import me.rerere.rikkahub.data.trpg.runtime.toHex
import java.nio.charset.StandardCharsets
import java.text.Normalizer

class RoomTrpgRepository(
    private val database: AppDatabase,
    private val dao: TrpgStorageDao = database.trpgStorageDao(),
) : TrpgRuntimeRepository {
    private val rewards by lazy { TrpgContentRepository(database, this) }
    private val sqlite: SupportSQLiteDatabase
        get() = database.openHelper.writableDatabase

    override suspend fun getSave(saveId: String): TrpgSaveEntity? = dao.getSave(saveId)

    override suspend fun getLatestDraft(saveId: String): TrpgDraftEntity? = dao.getLatestDraft(saveId)

    override suspend fun getStoryRevision(
        storyCardId: String,
        revision: Int,
    ): TrpgStoryRevisionEntity? = dao.getStoryRevision(storyCardId, revision)

    override suspend fun getRecentCommits(saveId: String, limit: Int): List<TrpgCommitEntity> =
        dao.getCommits(saveId, limit.coerceIn(1, 200))

    override suspend fun getMemorySummaries(saveId: String, limit: Int): List<String> =
        dao.getCurrentMemory(saveId)
            .mapNotNull { it.summaryText?.takeIf(String::isNotBlank) }
            .takeLast(limit.coerceIn(1, 32))

    override suspend fun getTurn(turnId: String): TrpgTurnEntity? = dao.getTurn(turnId)

    override suspend fun getTurnByAction(saveId: String, actionId: String): TrpgTurnEntity? {
        val turnId = readSql { db ->
            db.queryString(
                "SELECT turn_id FROM trpg_turn WHERE save_id = ? AND action_id = ? LIMIT 1",
                saveId,
                actionId,
            )
        }
        return turnId?.let { dao.getTurn(it) }
    }

    override suspend fun getActiveTurn(saveId: String): TrpgTurnEntity? = dao.getActiveTurn(saveId)

    override suspend fun getSteps(turnId: String): List<TrpgTurnStepEntity> = dao.getSteps(turnId)

    override suspend fun getToolExecutions(
        turnId: String,
        stepNumber: Int,
    ): List<TrpgToolExecutionEntity> {
        val callKeys = readSql { db ->
            db.queryStrings(
                "SELECT call_key FROM trpg_tool_execution WHERE turn_id = ? AND step_no = ? ORDER BY ordinal",
                turnId,
                stepNumber,
            )
        }
        return callKeys.mapNotNull { dao.getToolExecution(it) }
    }

    override suspend fun getToolExecution(callKey: String): TrpgToolExecutionEntity? =
        dao.getToolExecution(callKey)

    override suspend fun getProviderAttempts(
        scopeId: String,
        stepNumber: Int,
    ): List<TrpgProviderAttemptEntity> = dao.getProviderAttempts(scopeId, stepNumber)

    override suspend fun getAttemptSummary(scopeId: String): TrpgAttemptSummary = readSql { db ->
        val result = db.queryPairLong(
            "SELECT count(*), coalesce(sum(reserved_units), 0) FROM trpg_provider_attempt WHERE scope_id = ?",
            scopeId,
        )
        TrpgAttemptSummary(attemptCount = result.first.toInt(), reservedUnits = result.second)
    }

    override suspend fun getCommit(saveId: String, sequence: Int): TrpgCommitEntity? =
        dao.getCommit(saveId, sequence)

    override suspend fun getCommitByTurn(saveId: String, turnId: String): TrpgCommitEntity? {
        val seq = readSql { db ->
            db.query("SELECT seq FROM trpg_commit WHERE save_id = ? AND turn_id = ? LIMIT 1", arrayOf(saveId, turnId))
                .use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else null }
        }
        return seq?.let { dao.getCommit(saveId, it) }
    }

    override suspend fun getSnapshot(saveId: String, sequence: Int): TrpgStateSnapshotEntity? =
        dao.getSnapshot(saveId, sequence)

    override suspend fun submitTurn(command: TrpgSubmitTurnCommand): TrpgSubmitTurnResult =
        database.withTransaction {
            val save = dao.getSave(command.saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
            if (save.status != "ACTIVE") throw TrpgRuntimeException("SAVE_NOT_ACTIVE")
            if (command.draftDigest.size != 32) throw TrpgRuntimeException("DRAFT_DIGEST_INVALID")
            if (command.baseHash.size != 32 || command.routeHash.size != 32) {
                throw TrpgRuntimeException("TURN_DIGEST_INVALID")
            }
            if (command.actionId.isBlank() || command.turnId.isBlank()) {
                throw TrpgRuntimeException("TURN_ID_INVALID")
            }
            val existing = findTurnByAction(command.saveId, command.actionId)
            if (existing != null) {
                if (existing.draftDigest.contentEquals(command.draftDigest)) {
                    return@withTransaction TrpgSubmitTurnResult(existing, created = false)
                }
                throw TrpgRuntimeException("IDEMPOTENCY_CONFLICT")
            }
            if (dao.getActiveTurn(command.saveId) != null) {
                throw TrpgRuntimeException("ACTIVE_TURN_EXISTS")
            }
            if (save.headSeq != command.baseSeq || !save.stateHash.contentEquals(command.baseHash)) {
                throw TrpgRuntimeException("BASE_REVISION_CONFLICT")
            }
            val normalizedText = Normalizer.normalize(command.actionText, Normalizer.Form.NFC)
            if (normalizedText.toByteArray(StandardCharsets.UTF_8).size > TrpgRuntimeLimits.MAX_ACTION_TEXT_BYTES) {
                throw TrpgRuntimeException("DRAFT_TOO_LARGE")
            }
            val canonicalSelection = command.selectionJson
                ?.takeIf(String::isNotBlank)
                ?.let { TrpgJson.canonicalize(it) }
            val existingDraft = sqlite.query(
                "SELECT draft_rev, observed_head_seq, digest, text FROM trpg_draft WHERE save_id = ? AND action_id = ? LIMIT 1",
                arrayOf(command.saveId, command.actionId),
            ).use { cursor ->
                if (!cursor.moveToFirst()) {
                    null
                } else {
                    ExistingDraft(
                        revision = cursor.getInt(0),
                        observedHeadSeq = cursor.getInt(1),
                        digest = cursor.getBlob(2),
                        text = cursor.getString(3),
                    )
                }
            }
            val draftRevision = if (existingDraft != null) {
                if (!existingDraft.digest.contentEquals(command.draftDigest) ||
                    existingDraft.text != normalizedText
                ) {
                    throw TrpgRuntimeException("IDEMPOTENCY_CONFLICT")
                }
                if (existingDraft.observedHeadSeq != save.headSeq) {
                    throw TrpgRuntimeException("DRAFT_STALE")
                }
                existingDraft.revision
            } else {
                val next = (dao.getLatestDraft(command.saveId)?.draftRevision ?: 0) + 1
                dao.insertDraft(
                    TrpgDraftEntity(
                        saveId = command.saveId,
                        draftRevision = next,
                        actionId = command.actionId,
                        observedHeadSeq = save.headSeq,
                        observedHeadHash = save.stateHash.copyOf(),
                        text = normalizedText,
                        selectionJson = canonicalSelection,
                        digest = command.draftDigest.copyOf(),
                        state = "EDITING",
                        updatedAt = command.now,
                    )
                )
                next
            }
            val turn = TrpgTurnEntity(
                turnId = command.turnId,
                saveId = command.saveId,
                actionId = command.actionId,
                draftRevision = draftRevision,
                draftDigest = command.draftDigest.copyOf(),
                baseSeq = save.headSeq,
                baseHash = save.stateHash.copyOf(),
                phase = "OPEN",
                runEpoch = 1,
                routeHash = command.routeHash.copyOf(),
                terminalCode = null,
                activeSlot = 1,
                committedSeq = null,
                createdAt = command.now,
                updatedAt = command.now,
            )
            try {
                dao.insertTurn(turn)
            } catch (_: SQLiteConstraintException) {
                throw TrpgRuntimeException("TURN_SUBMIT_CONFLICT")
            }
            TrpgSubmitTurnResult(turn, created = true)
        }

    override suspend fun claimLease(
        saveId: String,
        turnId: String,
        expectedEpoch: Int,
        runnerId: String,
        now: Long,
    ): TrpgTurnEntity = database.withTransaction {
        if (runnerId.isBlank()) throw TrpgRuntimeException("RUNNER_ID_INVALID")
        val updated = sqlite.update(
            "UPDATE trpg_turn SET run_epoch = run_epoch + 1, terminal_code = NULL, updated_at = ? " +
                "WHERE turn_id = ? AND save_id = ? AND run_epoch = ? AND active_slot = 1 " +
                "AND phase NOT IN ($TERMINAL_PHASE_SQL)",
            now,
            turnId,
            saveId,
            expectedEpoch,
        )
        if (updated != 1) throw TrpgRuntimeException("LEASE_LOST")
        dao.getTurn(turnId) ?: throw TrpgRuntimeException("TURN_NOT_FOUND")
    }

    override suspend fun isEpochCurrent(turnId: String, runEpoch: Int): Boolean {
        val turn = dao.getTurn(turnId) ?: return false
        return turn.runEpoch == runEpoch &&
            turn.activeSlot == 1 &&
            turn.phase !in TERMINAL_PHASES
    }

    override suspend fun transitionTurn(
        lease: TrpgTurnLease,
        newPhase: String,
        terminalCode: String?,
        committedSeq: Int?,
        now: Long,
    ): TrpgTurnEntity = database.withTransaction {
        requireLeaseInside(lease)
        if (newPhase == "COMMITTED") throw TrpgRuntimeException("USE_COMMIT_PATH")
        val releasing = newPhase in TERMINAL_PHASES
        if (releasing && committedSeq != null) throw TrpgRuntimeException("INVALID_COMMITTED_SEQ")
        val activeSlot: Int? = if (releasing) null else 1
        val updated = sqlite.update(
            "UPDATE trpg_turn SET phase = ?, terminal_code = ?, committed_seq = NULL, active_slot = ?, updated_at = ? " +
                "WHERE turn_id = ? AND save_id = ? AND run_epoch = ? AND active_slot = 1 " +
                "AND phase NOT IN ($TERMINAL_PHASE_SQL)",
            newPhase,
            terminalCode,
            activeSlot,
            now,
            lease.turnId,
            lease.saveId,
            lease.runEpoch,
        )
        if (updated != 1) throw TrpgRuntimeException("LEASE_LOST")
        dao.getTurn(lease.turnId) ?: throw TrpgRuntimeException("TURN_NOT_FOUND")
    }

    override suspend fun insertPreparedStep(
        lease: TrpgTurnLease,
        step: TrpgTurnStepEntity,
    ): TrpgTurnStepEntity = database.withTransaction {
        requireLeaseInside(lease)
        if (step.turnId != lease.turnId) throw TrpgRuntimeException("STEP_TURN_MISMATCH")
        if (step.stepNumber !in 0 until TrpgRuntimeLimits.MAX_STEPS_PER_TURN) {
            throw TrpgRuntimeException("STEP_LIMIT_REACHED")
        }
        if (step.payloadRedacted || step.status != "PREPARED") {
            throw TrpgRuntimeException("STEP_STATUS_INVALID")
        }
        val manifestJson = step.requestManifest ?: throw TrpgRuntimeException("MANIFEST_MISSING")
        val manifestHash = step.manifestHash ?: throw TrpgRuntimeException("MANIFEST_HASH_MISSING")
        val body = step.wireBody ?: throw TrpgRuntimeException("WIRE_BODY_MISSING")
        val bodyHash = step.bodyHash ?: throw TrpgRuntimeException("BODY_HASH_MISSING")
        val canonicalManifest = TrpgJson.canonicalize(manifestJson)
        val computedManifestHash = TrpgDigests.manifestHash(canonicalManifest)
        if (manifestHash.size != 32 || !computedManifestHash.contentEquals(manifestHash)) {
            throw TrpgRuntimeException("MANIFEST_DIGEST_MISMATCH")
        }
        val computedBodyHash = TrpgJson.sha256(body)
        if (bodyHash.size != 32 || !computedBodyHash.contentEquals(bodyHash)) {
            throw TrpgRuntimeException("BODY_DIGEST_MISMATCH")
        }
        val manifest = TrpgRequestManifestV1.decode(canonicalManifest)
        if (manifest.turnId != step.turnId ||
            manifest.stepNumber != step.stepNumber ||
            manifest.wireBytesHashHex != computedBodyHash.toHex()
        ) {
            throw TrpgRuntimeException("MANIFEST_DIGEST_MISMATCH")
        }
        val canonicalStep = step.copy(
            requestManifest = canonicalManifest,
            manifestHash = computedManifestHash,
            bodyHash = computedBodyHash,
        )
        try {
            dao.insertStep(canonicalStep)
        } catch (_: SQLiteConstraintException) {
            throw TrpgRuntimeException("STEP_CONFLICT")
        }
        canonicalStep
    }

    override suspend fun sealStep(
        lease: TrpgTurnLease,
        turnId: String,
        stepNumber: Int,
        envelopeJson: String,
        envelopeHash: ByteArray,
        finishReason: String,
        sealedAt: Long,
    ): TrpgTurnStepEntity = database.withTransaction {
        requireLeaseInside(lease)
        if (turnId != lease.turnId) throw TrpgRuntimeException("TURN_MISMATCH")
        val step = dao.getSteps(turnId).firstOrNull { it.stepNumber == stepNumber }
            ?: throw TrpgRuntimeException("STEP_NOT_FOUND")
        if (step.status == "RESTORE_REDACTED" || step.payloadRedacted) {
            throw TrpgRuntimeException("STEP_REDACTED")
        }
        if (envelopeHash.size != 32) throw TrpgRuntimeException("ENVELOPE_HASH_INVALID")
        val canonicalEnvelope = TrpgJson.canonicalize(envelopeJson)
        val computedEnvelopeHash = TrpgDigests.envelopeHash(canonicalEnvelope)
        if (!computedEnvelopeHash.contentEquals(envelopeHash)) {
            throw TrpgRuntimeException("ENVELOPE_DIGEST_MISMATCH")
        }
        val envelope = TrpgSealedStepEnvelopeV1.decode(canonicalEnvelope)
        if (!envelope.terminalSeen ||
            envelope.turnId != turnId ||
            envelope.stepNumber != stepNumber ||
            envelope.finishReason != finishReason ||
            finishReason !in setOf("stop", "tool_calls")
        ) {
            throw TrpgRuntimeException("ENVELOPE_INVALID")
        }
        if (step.status == "SEALED") {
            val storedHash = step.envelopeHash
            val storedEnvelope = step.sealedEnvelope
            if (storedHash != null && storedEnvelope != null &&
                storedHash.contentEquals(computedEnvelopeHash) &&
                storedEnvelope == canonicalEnvelope
            ) {
                return@withTransaction step
            }
            throw TrpgRuntimeException("SEALED_STEP_IMMUTABLE")
        }
        verifyPreparedStep(step)
        val updated = sqlite.update(
            "UPDATE trpg_turn_step SET status = 'SEALED', sealed_envelope = ?, envelope_hash = ?, " +
                "finish_reason = ?, sealed_at = ? WHERE turn_id = ? AND step_no = ? " +
                "AND status IN ('PREPARED', 'STREAMING', 'FAILED')",
            canonicalEnvelope,
            computedEnvelopeHash,
            finishReason,
            sealedAt,
            turnId,
            stepNumber,
        )
        if (updated != 1) {
            val current = dao.getSteps(turnId).firstOrNull { it.stepNumber == stepNumber }
                ?: throw TrpgRuntimeException("STEP_NOT_FOUND")
            if (current.status == "SEALED" &&
                current.sealedEnvelope == canonicalEnvelope &&
                current.envelopeHash?.contentEquals(computedEnvelopeHash) == true
            ) {
                return@withTransaction current
            }
            throw TrpgRuntimeException("SEALED_STEP_IMMUTABLE")
        }
        dao.getSteps(turnId).firstOrNull { it.stepNumber == stepNumber }
            ?: throw TrpgRuntimeException("STEP_NOT_FOUND")
    }

    override suspend fun markStepFailed(
        lease: TrpgTurnLease,
        turnId: String,
        stepNumber: Int,
        now: Long,
    ) {
        database.withTransaction {
            requireLeaseInside(lease)
            if (turnId != lease.turnId) throw TrpgRuntimeException("TURN_MISMATCH")
            sqlite.update(
                "UPDATE trpg_turn_step SET status = 'FAILED' WHERE turn_id = ? AND step_no = ? " +
                    "AND status IN ('PREPARED', 'STREAMING')",
                turnId,
                stepNumber,
            )
        }
    }

    override suspend fun reserveAttempt(
        lease: TrpgTurnLease,
        stepNumber: Int,
        providerId: String,
        keyId: String,
        routeHash: ByteArray,
        reservedUnits: Long,
        inputDigest: ByteArray,
        now: Long,
    ): TrpgProviderAttemptEntity = database.withTransaction {
        requireLeaseInside(lease)
        if (providerId.isBlank() || keyId.isBlank()) throw TrpgRuntimeException("ROUTE_INVALID")
        if (routeHash.size != 32 || inputDigest.size != 32) {
            throw TrpgRuntimeException("ATTEMPT_DIGEST_INVALID")
        }
        if (reservedUnits < 0 || reservedUnits > TrpgRuntimeLimits.MAX_TOKEN_UNITS_PER_TURN) {
            throw TrpgRuntimeException("TURN_TOKEN_BUDGET")
        }
        val scopeId = turnScope(lease.turnId)
        val summary = sqlite.queryPairLong(
            "SELECT count(*), coalesce(sum(reserved_units), 0) FROM trpg_provider_attempt WHERE scope_id = ?",
            scopeId,
        )
        if (summary.first >= TrpgRuntimeLimits.MAX_PHYSICAL_ATTEMPTS_PER_TURN) {
            throw TrpgRuntimeException("ATTEMPT_LIMIT_REACHED")
        }
        if (summary.second + reservedUnits > TrpgRuntimeLimits.MAX_TOKEN_UNITS_PER_TURN) {
            throw TrpgRuntimeException("TURN_TOKEN_BUDGET")
        }
        val stepAttempts = sqlite.queryLong(
            "SELECT count(*) FROM trpg_provider_attempt WHERE scope_id = ? AND step_no = ?",
            scopeId,
            stepNumber,
        )
        if (stepAttempts >= TrpgRuntimeLimits.MAX_PHYSICAL_ATTEMPTS_PER_STEP) {
            throw TrpgRuntimeException("STEP_ATTEMPT_LIMIT_REACHED")
        }
        val physicalNumber = sqlite.queryLong(
            "SELECT coalesce(max(physical_no), 0) + 1 FROM trpg_provider_attempt WHERE scope_id = ? AND step_no = ?",
            scopeId,
            stepNumber,
        ).toInt()
        val attempt = TrpgProviderAttemptEntity(
            scopeId = scopeId,
            stepNumber = stepNumber,
            physicalNumber = physicalNumber,
            runEpoch = lease.runEpoch,
            providerId = providerId,
            keyId = keyId,
            routeHash = routeHash.copyOf(),
            state = "RESERVED",
            usageStatus = "UNKNOWN",
            reservedUnits = reservedUnits,
            settledUnits = null,
            inputDigest = inputDigest.copyOf(),
            outputDigest = null,
            errorCode = null,
            createdAt = now,
            dispatchedAt = null,
            settledAt = null,
        )
        try {
            dao.insertProviderAttempt(attempt)
        } catch (_: SQLiteConstraintException) {
            throw TrpgRuntimeException("ATTEMPT_RESERVE_CONFLICT")
        }
        attempt
    }

    override suspend fun markAttemptDispatched(
        lease: TrpgTurnLease,
        attempt: TrpgProviderAttemptEntity,
        now: Long,
    ): TrpgProviderAttemptEntity = database.withTransaction {
        requireLeaseInside(lease)
        if (attempt.scopeId != turnScope(lease.turnId) || attempt.runEpoch != lease.runEpoch) {
            throw TrpgRuntimeException("LEASE_LOST")
        }
        val updated = sqlite.update(
            "UPDATE trpg_provider_attempt SET state = 'DISPATCHED', dispatched_at = ? " +
                "WHERE scope_id = ? AND step_no = ? AND physical_no = ? AND run_epoch = ? AND state = 'RESERVED'",
            now,
            attempt.scopeId,
            attempt.stepNumber,
            attempt.physicalNumber,
            lease.runEpoch,
        )
        if (updated != 1) throw TrpgRuntimeException("ATTEMPT_STATE_CONFLICT")
        loadAttempt(attempt.scopeId, attempt.stepNumber, attempt.physicalNumber)
            ?: throw TrpgRuntimeException("ATTEMPT_NOT_FOUND")
    }

    override suspend fun settleAttempt(
        lease: TrpgTurnLease,
        attempt: TrpgProviderAttemptEntity,
        state: String,
        usageStatus: String,
        settledUnits: Long?,
        outputDigest: ByteArray?,
        errorCode: String?,
        now: Long,
    ): TrpgProviderAttemptEntity = database.withTransaction {
        requireLeaseInside(lease)
        if (attempt.scopeId != turnScope(lease.turnId) || attempt.runEpoch != lease.runEpoch) {
            throw TrpgRuntimeException("LEASE_LOST")
        }
        if (state !in setOf("SETTLED", "UNKNOWN")) {
            throw TrpgRuntimeException("ATTEMPT_STATE_INVALID")
        }
        if (outputDigest != null && outputDigest.size != 32) {
            throw TrpgRuntimeException("ATTEMPT_OUTPUT_DIGEST_INVALID")
        }
        if (state == "SETTLED") {
            if (usageStatus !in setOf("REPORTED", "ESTIMATED") || settledUnits == null || settledUnits < 0) {
                throw TrpgRuntimeException("ATTEMPT_USAGE_INVALID")
            }
        } else if (usageStatus != "UNKNOWN" || settledUnits != null) {
            throw TrpgRuntimeException("ATTEMPT_USAGE_INVALID")
        }
        val current = loadAttempt(attempt.scopeId, attempt.stepNumber, attempt.physicalNumber)
            ?: throw TrpgRuntimeException("ATTEMPT_NOT_FOUND")
        if (current.state == "SETTLED") {
            if (current.settledUnits == settledUnits && current.usageStatus == usageStatus) return@withTransaction current
            throw TrpgRuntimeException("ATTEMPT_ALREADY_SETTLED")
        }
        val updated = sqlite.update(
            "UPDATE trpg_provider_attempt SET state = ?, usage_status = ?, settled_units = ?, " +
                "output_digest = ?, error_code = ?, settled_at = ? " +
                "WHERE scope_id = ? AND step_no = ? AND physical_no = ? AND run_epoch = ? " +
                "AND state IN ('RESERVED', 'DISPATCHED')",
            state,
            usageStatus,
            settledUnits,
            outputDigest,
            errorCode,
            now,
            attempt.scopeId,
            attempt.stepNumber,
            attempt.physicalNumber,
            lease.runEpoch,
        )
        if (updated != 1) throw TrpgRuntimeException("ATTEMPT_STATE_CONFLICT")
        loadAttempt(attempt.scopeId, attempt.stepNumber, attempt.physicalNumber)
            ?: throw TrpgRuntimeException("ATTEMPT_NOT_FOUND")
    }

    override suspend fun insertToolPending(
        lease: TrpgTurnLease,
        turnId: String,
        stepNumber: Int,
        ordinal: Int,
        callKey: String,
        toolName: String,
        validatedArgs: String,
        now: Long,
    ): TrpgToolExecutionEntity = database.withTransaction {
        requireLeaseInside(lease)
        if (turnId != lease.turnId) throw TrpgRuntimeException("TURN_MISMATCH")
        if (toolName !in TrpgValidatedToolCall.ALLOWED_NAMES) throw TrpgRuntimeException("UNKNOWN_TOOL")
        if (ordinal < 0) throw TrpgRuntimeException("INVALID_ARGS")
        val step = dao.getSteps(turnId).firstOrNull { it.stepNumber == stepNumber }
            ?: throw TrpgRuntimeException("STEP_NOT_FOUND")
        if (step.status != "SEALED") throw TrpgRuntimeException("STEP_NOT_SEALED")
        val validated = TrpgToolSchema.validate(toolName, validatedArgs)
        val expectedKey = TrpgToolSchema.callKey(turnId, stepNumber, ordinal, validated)
        if (expectedKey != callKey) throw TrpgRuntimeException("CALL_KEY_MISMATCH")
        val canonicalArgs = validated.canonicalArgsJson
        val existing = dao.getToolExecution(callKey)
        if (existing != null) {
            if (existing.toolName == toolName &&
                existing.validatedArgs == canonicalArgs &&
                existing.turnId == turnId &&
                existing.stepNumber == stepNumber &&
                existing.ordinal == ordinal
            ) {
                return@withTransaction existing
            }
            throw TrpgRuntimeException("CALL_CONFLICT")
        }
        val entity = TrpgToolExecutionEntity(
            turnId = turnId,
            stepNumber = stepNumber,
            ordinal = ordinal,
            callKey = callKey,
            toolName = toolName,
            validatedArgs = canonicalArgs,
            checkRef = null,
            resultJson = null,
            resultDigest = null,
            status = "PENDING",
            createdAt = now,
            settledAt = null,
        )
        try {
            dao.insertToolExecution(entity)
        } catch (_: SQLiteConstraintException) {
            val raced = dao.getToolExecution(callKey)
            if (raced != null &&
                raced.toolName == toolName &&
                raced.validatedArgs == canonicalArgs &&
                raced.turnId == turnId &&
                raced.stepNumber == stepNumber &&
                raced.ordinal == ordinal
            ) {
                return@withTransaction raced
            }
            throw TrpgRuntimeException("CALL_CONFLICT")
        }
        entity
    }

    override suspend fun markToolRunning(
        lease: TrpgTurnLease,
        callKey: String,
        now: Long,
    ): TrpgToolExecutionEntity = database.withTransaction {
        requireLeaseInside(lease)
        val existing = dao.getToolExecution(callKey) ?: throw TrpgRuntimeException("TOOL_NOT_FOUND")
        if (existing.turnId != lease.turnId) throw TrpgRuntimeException("TOOL_SCOPE_MISMATCH")
        if (existing.status != "PENDING") return@withTransaction existing
        sqlite.update(
            "UPDATE trpg_tool_execution SET status = 'RUNNING' " +
                "WHERE call_key = ? AND turn_id = ? AND status = 'PENDING'",
            callKey,
            lease.turnId,
        )
        dao.getToolExecution(callKey) ?: throw TrpgRuntimeException("TOOL_NOT_FOUND")
    }

    override suspend fun settleTool(
        lease: TrpgTurnLease,
        turnId: String,
        stepNumber: Int,
        ordinal: Int,
        callKey: String,
        status: String,
        resultJson: String,
        resultDigest: ByteArray,
        now: Long,
    ): TrpgToolExecutionEntity = database.withTransaction {
        requireLeaseInside(lease)
        if (turnId != lease.turnId) throw TrpgRuntimeException("TURN_MISMATCH")
        if (status !in setOf("SUCCEEDED", "FAILED")) throw TrpgRuntimeException("TOOL_STATUS_INVALID")
        val canonicalResult = TrpgJson.canonicalize(resultJson)
        val resultBytes = canonicalResult.toByteArray(StandardCharsets.UTF_8)
        if (resultBytes.size > TrpgRuntimeLimits.MAX_TOOL_RESULT_BYTES) {
            throw TrpgRuntimeException("TOOL_RESULT_LIMIT")
        }
        val digest = TrpgJson.sha256(resultBytes)
        if (resultDigest.size != 32 || !digest.contentEquals(resultDigest)) {
            throw TrpgRuntimeException("TOOL_RESULT_DIGEST_MISMATCH")
        }
        val existing = dao.getToolExecution(callKey) ?: throw TrpgRuntimeException("TOOL_NOT_FOUND")
        if (existing.turnId != turnId || existing.stepNumber != stepNumber || existing.ordinal != ordinal) {
            throw TrpgRuntimeException("TOOL_SCOPE_MISMATCH")
        }
        if (existing.status in setOf("SUCCEEDED", "FAILED")) {
            if (existing.status == status &&
                existing.resultDigest?.contentEquals(digest) == true &&
                existing.resultJson == canonicalResult
            ) {
                return@withTransaction existing
            }
            throw TrpgRuntimeException("CALL_CONFLICT")
        }
        val updated = sqlite.update(
            "UPDATE trpg_tool_execution SET status = ?, result_json = ?, result_digest = ?, settled_at = ? " +
                "WHERE turn_id = ? AND step_no = ? AND ordinal = ? AND call_key = ? " +
                "AND status IN ('PENDING', 'RUNNING')",
            status,
            canonicalResult,
            digest,
            now,
            turnId,
            stepNumber,
            ordinal,
            callKey,
        )
        if (updated != 1) throw TrpgRuntimeException("TOOL_STATE_CONFLICT")
        dao.getToolExecution(callKey) ?: throw TrpgRuntimeException("TOOL_NOT_FOUND")
    }

    override suspend fun commitReadyTurn(
        lease: TrpgTurnLease,
        saveId: String,
        turnId: String,
        newStateJson: String,
        patchJson: String?,
        publicResultJson: String,
        now: Long,
    ): TrpgCommitEntity = database.withTransaction {
        val turn = dao.getTurn(turnId) ?: throw TrpgRuntimeException("TURN_NOT_FOUND")
        if (turn.saveId != saveId || turnId != lease.turnId || lease.saveId != saveId) {
            throw TrpgRuntimeException("TURN_MISMATCH")
        }
        if (turn.phase == "COMMITTED") {
            val seq = sqlite.query(
                "SELECT seq FROM trpg_commit WHERE save_id = ? AND turn_id = ? LIMIT 1",
                arrayOf(saveId, turnId),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else null }
            return@withTransaction seq?.let { dao.getCommit(saveId, it) }
                ?: throw TrpgRuntimeException("COMMIT_MISSING")
        }
        requireLeaseInside(lease)
        if (turn.phase != "READY" || turn.activeSlot != 1) {
            throw TrpgRuntimeException("TURN_NOT_READY")
        }
        val save = dao.getSave(saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        if (save.headSeq != turn.baseSeq || !save.stateHash.contentEquals(turn.baseHash)) {
            throw TrpgRuntimeException("COMMIT_CONFLICT")
        }
        val seq = turn.baseSeq + 1
        val existingCommit = dao.getCommit(saveId, seq)
        if (existingCommit != null) {
            if (existingCommit.turnId == turnId) return@withTransaction existingCommit
            throw TrpgRuntimeException("COMMIT_CONFLICT")
        }
        val canonicalState = TrpgJson.canonicalize(newStateJson)
        val stateBytes = canonicalState.toByteArray(StandardCharsets.UTF_8)
        if (stateBytes.size > TrpgRuntimeLimits.MAX_STATE_JSON_BYTES) {
            throw TrpgRuntimeException("STATE_LIMIT")
        }
        val stateHash = TrpgDigests.stateHash(canonicalState)
        val canonicalPublic = TrpgJson.canonicalize(publicResultJson)
        if (canonicalPublic.toByteArray(StandardCharsets.UTF_8).size >
            TrpgRuntimeLimits.MAX_COMMITTED_PUBLIC_TURN_BYTES
        ) {
            throw TrpgRuntimeException("PUBLIC_RESULT_LIMIT")
        }
        val patchDecision = TrpgCommitPolicy.decidePatch(patchJson)
        val storedPatch = patchDecision.canonicalPatch
        val needsSnapshot = TrpgCommitPolicy.shouldSnapshot(seq, patchDecision)
        val story = dao.getStoryRevision(save.storyCardId, save.storyRevision)
            ?: throw TrpgRuntimeException("STORY_REVISION_NOT_FOUND")
        val commit = TrpgCommitEntity(
            saveId = saveId,
            sequence = seq,
            kind = "PLAY",
            operationId = "play:$turnId",
            turnId = turnId,
            baseHash = turn.baseHash.copyOf(),
            afterHash = stateHash,
            patchJson = storedPatch,
            publicResultJson = canonicalPublic,
            rewardReceiptJson = null,
            formulaVersion = story.formulaVersion.ifBlank { "d20-v1.1" },
            rulesetVersion = story.rulesetVersion.takeIf { it > 0 } ?: 1,
            createdAt = now,
        )
        try {
            dao.insertCommit(commit)
            if (needsSnapshot) {
                dao.insertSnapshot(
                    TrpgStateSnapshotEntity(
                        saveId = saveId,
                        sequence = seq,
                        stateJson = canonicalState,
                        stateHash = stateHash,
                        checkpointKind = "CHECKPOINT",
                        schemaVersion = 1,
                        createdAt = now,
                    )
                )
            }
            val updatedSave = dao.compareAndSetSaveHead(
                saveId = saveId,
                expectedHeadSeq = turn.baseSeq,
                expectedStateHash = turn.baseHash,
                newHeadSeq = seq,
                stateJson = canonicalState,
                stateHash = stateHash,
                updatedAt = now,
            )
            if (updatedSave != 1) throw TrpgRuntimeException("COMMIT_CONFLICT")
            val updatedTurn = sqlite.update(
                "UPDATE trpg_turn SET phase = 'COMMITTED', terminal_code = NULL, committed_seq = ?, " +
                    "active_slot = NULL, updated_at = ? WHERE turn_id = ? AND save_id = ? " +
                    "AND run_epoch = ? AND phase = 'READY' AND active_slot = 1",
                seq,
                now,
                turnId,
                saveId,
                lease.runEpoch,
            )
            if (updatedTurn != 1) throw TrpgRuntimeException("LEASE_LOST")
            // A crash must never leave a committed chapter without its growth ledger entry.
            rewards.awardForCommit(saveId, seq, now)
        } catch (e: TrpgRuntimeException) {
            throw e
        } catch (_: SQLiteConstraintException) {
            throw TrpgRuntimeException("COMMIT_CONFLICT")
        }
        dao.getCommit(saveId, seq) ?: throw TrpgRuntimeException("COMMIT_MISSING")
    }

    override suspend fun recoverActiveTurn(saveId: String, now: Long): TrpgRecoverySnapshot =
        database.withTransaction {
            val active = dao.getActiveTurn(saveId)
                ?: return@withTransaction TrpgRecoverySnapshot(saveId, null, null, emptyList(), 0)
            val scopeId = turnScope(active.turnId)
            val unknownAttempts = sqlite.queryLong(
                "SELECT count(*) FROM trpg_provider_attempt WHERE scope_id = ? " +
                    "AND state IN ('RESERVED', 'DISPATCHED')",
                scopeId,
            ).toInt()
            if (unknownAttempts > 0) {
                sqlite.update(
                    "UPDATE trpg_provider_attempt SET state = 'UNKNOWN', usage_status = 'UNKNOWN', " +
                        "settled_units = NULL, error_code = 'RECOVERED_UNKNOWN', settled_at = ? " +
                        "WHERE scope_id = ? AND state IN ('RESERVED', 'DISPATCHED')",
                    now,
                    scopeId,
                )
            }
            val failedSteps = readLongsInside(
                sqlite,
                "SELECT step_no FROM trpg_turn_step WHERE turn_id = ? AND status IN ('PREPARED', 'STREAMING') ORDER BY step_no",
                active.turnId,
            )
            if (failedSteps.isNotEmpty()) {
                sqlite.update(
                    "UPDATE trpg_turn_step SET status = 'FAILED' WHERE turn_id = ? " +
                        "AND status IN ('PREPARED', 'STREAMING')",
                    active.turnId,
                )
            }
            sqlite.update(
                "UPDATE trpg_turn SET phase = 'INTERRUPTED', terminal_code = 'RECOVERED_INTERRUPTED', updated_at = ? " +
                    "WHERE turn_id = ? AND save_id = ? AND run_epoch = ? AND active_slot = 1 " +
                    "AND phase IN ('GENERATING', 'TOOLS_PENDING', 'NARRATING')",
                now,
                active.turnId,
                saveId,
                active.runEpoch,
            )
            val recovered = dao.getTurn(active.turnId) ?: active
            TrpgRecoverySnapshot(
                saveId = saveId,
                activeTurn = recovered,
                phase = recovered.phase,
                failedStepNumbers = failedSteps,
                unknownAttemptCount = unknownAttempts,
            )
        }

    override suspend fun cancelTurn(
        saveId: String,
        turnId: String,
        now: Long,
        errorCode: String,
    ): TrpgTurnEntity? = database.withTransaction {
        val turn = dao.getTurn(turnId) ?: return@withTransaction null
        if (turn.saveId != saveId) throw TrpgRuntimeException("TURN_NOT_FOUND")
        if (turn.phase in TERMINAL_PHASES) return@withTransaction turn
        val updated = sqlite.update(
            "UPDATE trpg_turn SET phase = 'CANCELLED', terminal_code = ?, active_slot = NULL, " +
                "committed_seq = NULL, run_epoch = run_epoch + 1, updated_at = ? " +
                "WHERE turn_id = ? AND save_id = ? AND active_slot = 1 AND phase NOT IN ($TERMINAL_PHASE_SQL)",
            errorCode,
            now,
            turnId,
            saveId,
        )
        if (updated != 1) throw TrpgRuntimeException("TURN_CANCEL_CONFLICT")
        dao.getTurn(turnId) ?: throw TrpgRuntimeException("TURN_NOT_FOUND")
    }

    override suspend fun createSave(command: TrpgCreateSaveCommand): TrpgSaveEntity = database.withTransaction {
        if (command.saveId.isBlank()) throw TrpgRuntimeException("SAVE_ID_INVALID")
        if (command.difficulty !in setOf("EASY", "STANDARD", "HARD")) {
            throw TrpgRuntimeException("SAVE_DIFFICULTY_INVALID")
        }
        val story = dao.getStoryRevision(command.storyCardId, command.storyRevision)
            ?: throw TrpgRuntimeException("STORY_REVISION_NOT_FOUND")
        dao.getPcRevision(command.pcId, command.pcRevision)
            ?: throw TrpgRuntimeException("PC_REVISION_NOT_FOUND")
        val canonicalState = TrpgJson.canonicalize(command.initialStateJson)
        if (canonicalState.toByteArray(StandardCharsets.UTF_8).size > TrpgRuntimeLimits.MAX_STATE_JSON_BYTES) {
            throw TrpgRuntimeException("STATE_LIMIT")
        }
        val canonicalProjection = TrpgJson.canonicalize(command.initialProjectionJson)
        if (canonicalProjection.toByteArray(StandardCharsets.UTF_8).size >
            TrpgRuntimeLimits.MAX_STATE_JSON_BYTES
        ) {
            throw TrpgRuntimeException("STATE_LIMIT")
        }
        val stateHash = TrpgDigests.stateHash(canonicalState)
        val save = TrpgSaveEntity(
            saveId = command.saveId,
            storyCardId = command.storyCardId,
            storyRevision = command.storyRevision,
            pcId = command.pcId,
            pcRevision = command.pcRevision,
            rootLineageId = command.saveId,
            originPlayNo = 0,
            initialProjectionJson = canonicalProjection,
            activeProjectionJson = canonicalProjection,
            stateJson = canonicalState,
            stateHash = stateHash,
            headSeq = 0,
            memoryEpoch = 0,
            memoryMinSeq = 1,
            difficulty = command.difficulty,
            status = "ACTIVE",
            createdAt = command.now,
            updatedAt = command.now,
        )
        val baseCommit = TrpgCommitEntity(
            saveId = command.saveId,
            sequence = 0,
            kind = "BASE",
            operationId = "base:${command.saveId}",
            turnId = null,
            baseHash = null,
            afterHash = stateHash,
            patchJson = null,
            publicResultJson = null,
            rewardReceiptJson = null,
            formulaVersion = story.formulaVersion.ifBlank { "d20-v1.1" },
            rulesetVersion = story.rulesetVersion.takeIf { it > 0 } ?: 1,
            createdAt = command.now,
        )
        val baseSnapshot = TrpgStateSnapshotEntity(
            saveId = command.saveId,
            sequence = 0,
            stateJson = canonicalState,
            stateHash = stateHash,
            checkpointKind = "BASE",
            schemaVersion = 1,
            createdAt = command.now,
        )
        try {
            dao.insertSaveWithBase(save, baseCommit, baseSnapshot)
        } catch (_: SQLiteConstraintException) {
            throw TrpgRuntimeException("SAVE_CREATE_FAILED")
        }
        save
    }

    override suspend fun forkSave(command: TrpgForkSaveCommand): TrpgSaveEntity = database.withTransaction {
        if (command.newSaveId.isBlank() || command.newSaveId == command.parentSaveId) {
            throw TrpgRuntimeException("SAVE_ID_INVALID")
        }
        if (command.forkOpId.isBlank()) throw TrpgRuntimeException("FORK_OP_INVALID")
        if (command.forkInputHash.size != 32) throw TrpgRuntimeException("FORK_INPUT_HASH_INVALID")
        val parent = dao.getSave(command.parentSaveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        if (command.forkFromSeq !in 0..parent.headSeq) throw TrpgRuntimeException("INVALID_FORK_SEQ")
        val parentCommit = dao.getCommit(parent.saveId, command.forkFromSeq)
            ?: throw TrpgRuntimeException("FORK_COMMIT_MISSING")
        val snapshot = dao.getSnapshot(parent.saveId, command.forkFromSeq)
        val sourceStateJson: String
        val sourceStateHash: ByteArray
        if (snapshot != null) {
            sourceStateJson = snapshot.stateJson
            sourceStateHash = snapshot.stateHash
        } else if (command.forkFromSeq == parent.headSeq) {
            sourceStateJson = parent.stateJson
            sourceStateHash = parent.stateHash
        } else {
            throw TrpgRuntimeException("CHECKPOINT_REQUIRED")
        }
        val canonicalState = TrpgJson.canonicalize(sourceStateJson)
        val computedHash = TrpgDigests.stateHash(canonicalState)
        if (!computedHash.contentEquals(sourceStateHash) ||
            !parentCommit.afterHash.contentEquals(sourceStateHash)
        ) {
            throw TrpgRuntimeException("FORK_SOURCE_INTEGRITY")
        }
        val story = dao.getStoryRevision(parent.storyCardId, parent.storyRevision)
            ?: throw TrpgRuntimeException("STORY_REVISION_NOT_FOUND")
        val playCount = sqlite.queryLong(
            "SELECT count(*) FROM trpg_commit WHERE save_id = ? AND kind = 'PLAY' AND seq <= ?",
            parent.saveId,
            command.forkFromSeq,
        ).toInt().coerceAtLeast(0)
        val child = TrpgSaveEntity(
            saveId = command.newSaveId,
            storyCardId = parent.storyCardId,
            storyRevision = parent.storyRevision,
            pcId = parent.pcId,
            pcRevision = parent.pcRevision,
            rootLineageId = parent.rootLineageId,
            parentSaveId = parent.saveId,
            forkFromSeq = command.forkFromSeq,
            sourceStateHash = sourceStateHash.copyOf(),
            forkOpId = command.forkOpId,
            forkInputHash = command.forkInputHash.copyOf(),
            forkedAt = command.now,
            originPlayNo = playCount,
            sourceMemoryEpoch = parent.memoryEpoch,
            sourceMemoryFloor = parent.memoryMinSeq,
            initialProjectionJson = parent.initialProjectionJson,
            activeProjectionJson = parent.activeProjectionJson,
            stateJson = canonicalState,
            stateHash = sourceStateHash.copyOf(),
            headSeq = 0,
            memoryEpoch = 0,
            memoryMinSeq = 1,
            difficulty = parent.difficulty,
            status = "ACTIVE",
            createdAt = command.now,
            updatedAt = command.now,
        )
        val baseCommit = TrpgCommitEntity(
            saveId = command.newSaveId,
            sequence = 0,
            kind = "BASE",
            operationId = "base:${command.newSaveId}",
            turnId = null,
            baseHash = null,
            afterHash = sourceStateHash.copyOf(),
            patchJson = null,
            publicResultJson = null,
            rewardReceiptJson = null,
            formulaVersion = story.formulaVersion.ifBlank { "d20-v1.1" },
            rulesetVersion = story.rulesetVersion.takeIf { it > 0 } ?: 1,
            createdAt = command.now,
        )
        val baseSnapshot = TrpgStateSnapshotEntity(
            saveId = command.newSaveId,
            sequence = 0,
            stateJson = canonicalState,
            stateHash = sourceStateHash.copyOf(),
            checkpointKind = "BASE",
            schemaVersion = 1,
            createdAt = command.now,
        )
        try {
            dao.insertSaveWithBase(child, baseCommit, baseSnapshot)
        } catch (_: SQLiteConstraintException) {
            throw TrpgRuntimeException("FORK_CONFLICT")
        }
        child
    }

    override suspend fun clearMemory(saveId: String): TrpgMemoryFence {
        dao.getSave(saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        val cleared = dao.clearSaveMemory(saveId)
        val updated = dao.getSave(saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        return TrpgMemoryFence(
            saveId = saveId,
            memoryEpoch = updated.memoryEpoch,
            memoryMinSeq = updated.memoryMinSeq,
            clearedRows = cleared,
        )
    }

    private suspend fun requireLeaseInside(lease: TrpgTurnLease) {
        val turn = dao.getTurn(lease.turnId) ?: throw TrpgRuntimeException("LEASE_LOST")
        if (turn.saveId != lease.saveId ||
            turn.runEpoch != lease.runEpoch ||
            turn.activeSlot != 1 ||
            turn.phase in TERMINAL_PHASES
        ) {
            throw TrpgRuntimeException("LEASE_LOST")
        }
    }

    private fun verifyPreparedStep(step: TrpgTurnStepEntity) {
        if (step.payloadRedacted) throw TrpgRuntimeException("STEP_REDACTED")
        val manifestJson = step.requestManifest ?: throw TrpgRuntimeException("MANIFEST_MISSING")
        val manifestHash = step.manifestHash ?: throw TrpgRuntimeException("MANIFEST_HASH_MISSING")
        val body = step.wireBody ?: throw TrpgRuntimeException("WIRE_BODY_MISSING")
        val bodyHash = step.bodyHash ?: throw TrpgRuntimeException("BODY_HASH_MISSING")
        val canonicalManifest = TrpgJson.canonicalize(manifestJson)
        if (!TrpgDigests.manifestHash(canonicalManifest).contentEquals(manifestHash)) {
            throw TrpgRuntimeException("MANIFEST_DIGEST_MISMATCH")
        }
        val computedBodyHash = TrpgJson.sha256(body)
        if (!computedBodyHash.contentEquals(bodyHash)) throw TrpgRuntimeException("BODY_DIGEST_MISMATCH")
        val manifest = TrpgRequestManifestV1.decode(canonicalManifest)
        if (manifest.wireBytesHashHex != computedBodyHash.toHex() ||
            manifest.turnId != step.turnId ||
            manifest.stepNumber != step.stepNumber
        ) {
            throw TrpgRuntimeException("MANIFEST_DIGEST_MISMATCH")
        }
    }

    private suspend fun findTurnByAction(saveId: String, actionId: String): TrpgTurnEntity? {
        val turnId = sqlite.queryString(
            "SELECT turn_id FROM trpg_turn WHERE save_id = ? AND action_id = ? LIMIT 1",
            saveId,
            actionId,
        )
        return turnId?.let { dao.getTurn(it) }
    }

    private suspend fun loadAttempt(
        scopeId: String,
        stepNumber: Int,
        physicalNumber: Int,
    ): TrpgProviderAttemptEntity? =
        dao.getProviderAttempts(scopeId, stepNumber).firstOrNull { it.physicalNumber == physicalNumber }

    private fun turnScope(turnId: String): String = "TURN:$turnId"

    private suspend fun <T> readSql(block: (SupportSQLiteDatabase) -> T): T =
        withContext(Dispatchers.IO) { block(sqlite) }

    private fun readLongsInside(db: SupportSQLiteDatabase, sql: String, vararg args: Any?): List<Int> =
        db.query(sql, args).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getInt(0))
            }
        }

    private data class ExistingDraft(
        val revision: Int,
        val observedHeadSeq: Int,
        val digest: ByteArray,
        val text: String,
    )

    companion object {
        private val TERMINAL_PHASES = setOf(
            "COMMITTED",
            "CANCELLED",
            "CONFLICT",
            "FAILED_PROTOCOL",
            "FAILED_RULE",
        )
        private const val TERMINAL_PHASE_SQL = "'COMMITTED','CANCELLED','CONFLICT','FAILED_PROTOCOL','FAILED_RULE'"
    }
}

private fun SupportSQLiteDatabase.update(sql: String, vararg args: Any?): Int {
    val statement = compileStatement(sql)
    try {
        bindArgs(statement, args)
        return statement.executeUpdateDelete()
    } finally {
        statement.close()
    }
}

private fun bindArgs(statement: SupportSQLiteStatement, args: Array<out Any?>) {
    args.forEachIndexed { index, value ->
        val position = index + 1
        when (value) {
            null -> statement.bindNull(position)
            is ByteArray -> statement.bindBlob(position, value)
            is String -> statement.bindString(position, value)
            is Int -> statement.bindLong(position, value.toLong())
            is Long -> statement.bindLong(position, value)
            is Boolean -> statement.bindLong(position, if (value) 1L else 0L)
            else -> throw TrpgRuntimeException("SQL_BIND_UNSUPPORTED")
        }
    }
}

private fun SupportSQLiteDatabase.queryString(sql: String, vararg args: Any?): String? =
    query(sql, args).use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null }

private fun SupportSQLiteDatabase.queryLong(sql: String, vararg args: Any?): Long =
    query(sql, args).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }

private fun SupportSQLiteDatabase.queryPairLong(sql: String, vararg args: Any?): Pair<Long, Long> =
    query(sql, args).use { cursor ->
        if (cursor.moveToFirst()) cursor.getLong(0) to cursor.getLong(1) else 0L to 0L
    }

private fun SupportSQLiteDatabase.queryStrings(sql: String, vararg args: Any?): List<String> =
    query(sql, args).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(cursor.getString(0))
        }
    }
