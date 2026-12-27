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

class FakeTrpgRuntimeRepository : TrpgRuntimeRepository {
    var save: TrpgSaveEntity? = null
    var storyRevision: TrpgStoryRevisionEntity? = null
    val drafts = linkedMapOf<Int, TrpgDraftEntity>()
    val turns = linkedMapOf<String, TrpgTurnEntity>()
    val steps = linkedMapOf<Pair<String, Int>, TrpgTurnStepEntity>()
    val tools = linkedMapOf<String, TrpgToolExecutionEntity>()
    var beforeCheckSettlement: ((String) -> Unit)? = null
    var beforeCommit: (() -> Unit)? = null
    val attempts = linkedMapOf<Triple<String, Int, Int>, TrpgProviderAttemptEntity>()
    val commits = linkedMapOf<Pair<String, Int>, TrpgCommitEntity>()
    val snapshots = linkedMapOf<Pair<String, Int>, TrpgStateSnapshotEntity>()
    var forkCounter = 0

    fun installSave(
        saveId: String = "save-1",
        stateJson: String = """{"loc":"start","playNo":0}""",
        storyCardId: String = "story-1",
        storyRev: Int = 1,
        memoryEpoch: Int = 0,
        memoryMinSeq: Int = 1,
    ): TrpgSaveEntity {
        val canonicalState = TrpgJson.canonicalize(stateJson)
        val stateHash = TrpgDigests.stateHash(canonicalState)
        val projection = TrpgJson.canonicalize("""{"pcId":"pc-1"}""")
        val created = TrpgSaveEntity(
            saveId = saveId,
            storyCardId = storyCardId,
            storyRevision = storyRev,
            pcId = "pc-1",
            pcRevision = 1,
            rootLineageId = saveId,
            originPlayNo = 0,
            initialProjectionJson = projection,
            activeProjectionJson = projection,
            stateJson = canonicalState,
            stateHash = stateHash,
            headSeq = 0,
            memoryEpoch = memoryEpoch,
            memoryMinSeq = memoryMinSeq,
            difficulty = "STANDARD",
            status = "ACTIVE",
            createdAt = 1,
            updatedAt = 1,
        )
        save = created
        storyRevision = TrpgStoryRevisionEntity(
            storyCardId = storyCardId,
            revision = storyRev,
            definitionJson = "{}",
            definitionHash = ByteArray(32) { 1 },
            rulesetId = "d20-v1",
            rulesetVersion = 1,
            formulaVersion = "d20-v1.1",
            assetsHash = ByteArray(32),
            validationReportJson = "{}",
            status = "PUBLISHED",
            createdAt = 1,
        )
        drafts.clear()
        turns.clear()
        steps.clear()
        tools.clear()
        attempts.clear()
        commits.clear()
        snapshots.clear()
        commits[saveId to 0] = TrpgCommitEntity(
            saveId = saveId,
            sequence = 0,
            kind = "BASE",
            operationId = "base:$saveId",
            afterHash = stateHash.copyOf(),
            formulaVersion = "d20-v1.1",
            rulesetVersion = 1,
            createdAt = 1,
        )
        snapshots[saveId to 0] = TrpgStateSnapshotEntity(
            saveId = saveId,
            sequence = 0,
            stateJson = canonicalState,
            stateHash = stateHash.copyOf(),
            checkpointKind = "BASE",
            schemaVersion = 1,
            createdAt = 1,
        )
        return created
    }

    override suspend fun getSave(saveId: String): TrpgSaveEntity? = save?.takeIf { it.saveId == saveId }

    override suspend fun getLatestDraft(saveId: String): TrpgDraftEntity? =
        drafts.values.filter { it.saveId == saveId }.maxByOrNull { it.draftRevision }

    override suspend fun getStoryRevision(storyCardId: String, revision: Int): TrpgStoryRevisionEntity? =
        storyRevision?.takeIf { it.storyCardId == storyCardId && it.revision == revision }

    override suspend fun getTurn(turnId: String): TrpgTurnEntity? = turns[turnId]

    override suspend fun getTurnByAction(saveId: String, actionId: String): TrpgTurnEntity? =
        turns.values.firstOrNull { it.saveId == saveId && it.actionId == actionId }

    override suspend fun getActiveTurn(saveId: String): TrpgTurnEntity? =
        turns.values.firstOrNull { it.saveId == saveId && it.activeSlot == 1 }

    override suspend fun getSteps(turnId: String): List<TrpgTurnStepEntity> =
        steps.values.filter { it.turnId == turnId }.sortedBy { it.stepNumber }

    override suspend fun getToolExecutions(turnId: String, stepNumber: Int): List<TrpgToolExecutionEntity> =
        tools.values.filter { it.turnId == turnId && it.stepNumber == stepNumber }.sortedBy { it.ordinal }

    override suspend fun getToolExecution(callKey: String): TrpgToolExecutionEntity? = tools[callKey]

    override suspend fun getProviderAttempts(scopeId: String, stepNumber: Int): List<TrpgProviderAttemptEntity> =
        attempts.values.filter { it.scopeId == scopeId && it.stepNumber == stepNumber }
            .sortedBy { it.physicalNumber }

    override suspend fun getAttemptSummary(scopeId: String): TrpgAttemptSummary {
        val rows = attempts.values.filter { it.scopeId == scopeId }
        return TrpgAttemptSummary(rows.size, rows.sumOf { it.reservedUnits })
    }

    override suspend fun getCommit(saveId: String, sequence: Int): TrpgCommitEntity? = commits[saveId to sequence]

    override suspend fun getRecentCommits(saveId: String, limit: Int): List<TrpgCommitEntity> =
        commits.values.filter { it.saveId == saveId }.sortedByDescending { it.sequence }.take(limit)

    override suspend fun getCommitByTurn(saveId: String, turnId: String): TrpgCommitEntity? =
        commits.values.firstOrNull { it.saveId == saveId && it.turnId == turnId }

    override suspend fun getSnapshot(saveId: String, sequence: Int): TrpgStateSnapshotEntity? =
        snapshots[saveId to sequence]

    override suspend fun submitTurn(command: TrpgSubmitTurnCommand): TrpgSubmitTurnResult {
        val currentSave = getSave(command.saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        if (currentSave.status != "ACTIVE") throw TrpgRuntimeException("SAVE_NOT_ACTIVE")
        if (command.draftDigest.size != 32) throw TrpgRuntimeException("DRAFT_DIGEST_INVALID")
        getTurnByAction(command.saveId, command.actionId)?.let { existing ->
            if (existing.draftDigest.contentEquals(command.draftDigest)) {
                return TrpgSubmitTurnResult(existing, created = false)
            }
            throw TrpgRuntimeException("IDEMPOTENCY_CONFLICT")
        }
        if (getActiveTurn(command.saveId) != null) throw TrpgRuntimeException("ACTIVE_TURN_EXISTS")
        if (currentSave.headSeq != command.baseSeq || !currentSave.stateHash.contentEquals(command.baseHash)) {
            throw TrpgRuntimeException("BASE_REVISION_CONFLICT")
        }
        val text = Normalizer.normalize(command.actionText, Normalizer.Form.NFC)
        if (text.toByteArray(StandardCharsets.UTF_8).size > TrpgRuntimeLimits.MAX_ACTION_TEXT_BYTES) {
            throw TrpgRuntimeException("DRAFT_TOO_LARGE")
        }
        val draftRevision = (drafts.values.maxOfOrNull { it.draftRevision } ?: 0) + 1
        drafts[draftRevision] = TrpgDraftEntity(
            saveId = command.saveId,
            draftRevision = draftRevision,
            actionId = command.actionId,
            observedHeadSeq = currentSave.headSeq,
            observedHeadHash = currentSave.stateHash.copyOf(),
            text = text,
            selectionJson = command.selectionJson,
            digest = command.draftDigest.copyOf(),
            state = "EDITING",
            updatedAt = command.now,
        )
        val turn = TrpgTurnEntity(
            turnId = command.turnId,
            saveId = command.saveId,
            actionId = command.actionId,
            draftRevision = draftRevision,
            draftDigest = command.draftDigest.copyOf(),
            baseSeq = currentSave.headSeq,
            baseHash = currentSave.stateHash.copyOf(),
            phase = "OPEN",
            runEpoch = 1,
            routeHash = command.routeHash.copyOf(),
            createdAt = command.now,
            updatedAt = command.now,
        )
        turns[turn.turnId] = turn
        return TrpgSubmitTurnResult(turn, created = true)
    }

    override suspend fun claimLease(
        saveId: String,
        turnId: String,
        expectedEpoch: Int,
        runnerId: String,
        now: Long,
    ): TrpgTurnEntity {
        val turn = turns[turnId] ?: throw TrpgRuntimeException("TURN_NOT_FOUND")
        if (turn.saveId != saveId ||
            turn.runEpoch != expectedEpoch ||
            turn.activeSlot != 1 ||
            turn.phase in TERMINAL_PHASES
        ) {
            throw TrpgRuntimeException("LEASE_LOST")
        }
        val updated = turn.copy(runEpoch = turn.runEpoch + 1, terminalCode = null, updatedAt = now)
        turns[turnId] = updated
        return updated
    }

    override suspend fun isEpochCurrent(turnId: String, runEpoch: Int): Boolean {
        val turn = turns[turnId] ?: return false
        return turn.runEpoch == runEpoch && turn.activeSlot == 1 && turn.phase !in TERMINAL_PHASES
    }

    override suspend fun transitionTurn(
        lease: TrpgTurnLease,
        newPhase: String,
        terminalCode: String?,
        committedSeq: Int?,
        now: Long,
    ): TrpgTurnEntity {
        requireLease(lease)
        if (newPhase == "COMMITTED") throw TrpgRuntimeException("USE_COMMIT_PATH")
        val releasing = newPhase in TERMINAL_PHASES
        val turn = turns.getValue(lease.turnId)
        val updated = turn.copy(
            phase = newPhase,
            terminalCode = terminalCode,
            activeSlot = if (releasing) null else 1,
            committedSeq = null,
            updatedAt = now,
        )
        turns[lease.turnId] = updated
        return updated
    }

    override suspend fun insertPreparedStep(
        lease: TrpgTurnLease,
        step: TrpgTurnStepEntity,
    ): TrpgTurnStepEntity {
        requireLease(lease)
        if (step.turnId != lease.turnId) throw TrpgRuntimeException("STEP_TURN_MISMATCH")
        val manifestJson = step.requestManifest ?: throw TrpgRuntimeException("MANIFEST_MISSING")
        val canonicalManifest = TrpgJson.canonicalize(manifestJson)
        val manifestHash = step.manifestHash ?: throw TrpgRuntimeException("MANIFEST_HASH_MISSING")
        if (!TrpgDigests.manifestHash(canonicalManifest).contentEquals(manifestHash)) {
            throw TrpgRuntimeException("MANIFEST_DIGEST_MISMATCH")
        }
        val body = step.wireBody ?: throw TrpgRuntimeException("WIRE_BODY_MISSING")
        val bodyHash = step.bodyHash ?: throw TrpgRuntimeException("BODY_HASH_MISSING")
        if (!TrpgJson.sha256(body).contentEquals(bodyHash)) throw TrpgRuntimeException("BODY_DIGEST_MISMATCH")
        val manifest = TrpgRequestManifestV1.decode(canonicalManifest)
        if (manifest.wireBytesHashHex != bodyHash.toHex()) throw TrpgRuntimeException("MANIFEST_DIGEST_MISMATCH")
        val inserted = step.copy(
            requestManifest = canonicalManifest,
            manifestHash = manifestHash.copyOf(),
            bodyHash = bodyHash.copyOf(),
        )
        steps[lease.turnId to step.stepNumber] = inserted
        return inserted
    }

    override suspend fun sealStep(
        lease: TrpgTurnLease,
        turnId: String,
        stepNumber: Int,
        envelopeJson: String,
        envelopeHash: ByteArray,
        finishReason: String,
        sealedAt: Long,
    ): TrpgTurnStepEntity {
        requireLease(lease)
        val step = steps[turnId to stepNumber] ?: throw TrpgRuntimeException("STEP_NOT_FOUND")
        if (step.status == "SEALED") return step
        val canonical = TrpgJson.canonicalize(envelopeJson)
        val computed = TrpgDigests.envelopeHash(canonical)
        if (!computed.contentEquals(envelopeHash)) throw TrpgRuntimeException("ENVELOPE_DIGEST_MISMATCH")
        val envelope = TrpgSealedStepEnvelopeV1.decode(canonical)
        if (!envelope.terminalSeen || envelope.finishReason != finishReason) {
            throw TrpgRuntimeException("ENVELOPE_INVALID")
        }
        val updated = step.copy(
            status = "SEALED",
            sealedEnvelope = canonical,
            envelopeHash = computed.copyOf(),
            finishReason = finishReason,
            sealedAt = sealedAt,
        )
        steps[turnId to stepNumber] = updated
        return updated
    }

    override suspend fun markStepFailed(
        lease: TrpgTurnLease,
        turnId: String,
        stepNumber: Int,
        now: Long,
    ) {
        requireLease(lease)
        val step = steps[turnId to stepNumber] ?: return
        if (step.status in setOf("PREPARED", "STREAMING")) {
            steps[turnId to stepNumber] = step.copy(status = "FAILED")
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
    ): TrpgProviderAttemptEntity {
        requireLease(lease)
        val scopeId = "TURN:${lease.turnId}"
        val rows = attempts.values.filter { it.scopeId == scopeId }
        if (rows.size >= TrpgRuntimeLimits.MAX_PHYSICAL_ATTEMPTS_PER_TURN) {
            throw TrpgRuntimeException("ATTEMPT_LIMIT_REACHED")
        }
        if (rows.sumOf { it.reservedUnits } + reservedUnits > TrpgRuntimeLimits.MAX_TOKEN_UNITS_PER_TURN) {
            throw TrpgRuntimeException("TURN_TOKEN_BUDGET")
        }
        val stepRows = rows.filter { it.stepNumber == stepNumber }
        if (stepRows.size >= TrpgRuntimeLimits.MAX_PHYSICAL_ATTEMPTS_PER_STEP) {
            throw TrpgRuntimeException("STEP_ATTEMPT_LIMIT_REACHED")
        }
        val physical = (stepRows.maxOfOrNull { it.physicalNumber } ?: 0) + 1
        val attempt = TrpgProviderAttemptEntity(
            scopeId = scopeId,
            stepNumber = stepNumber,
            physicalNumber = physical,
            runEpoch = lease.runEpoch,
            providerId = providerId,
            keyId = keyId,
            routeHash = routeHash.copyOf(),
            state = "RESERVED",
            usageStatus = "UNKNOWN",
            reservedUnits = reservedUnits,
            inputDigest = inputDigest.copyOf(),
            createdAt = now,
        )
        attempts[Triple(scopeId, stepNumber, physical)] = attempt
        return attempt
    }

    override suspend fun markAttemptDispatched(
        lease: TrpgTurnLease,
        attempt: TrpgProviderAttemptEntity,
        now: Long,
    ): TrpgProviderAttemptEntity {
        requireLease(lease)
        val key = Triple(attempt.scopeId, attempt.stepNumber, attempt.physicalNumber)
        val current = attempts[key] ?: throw TrpgRuntimeException("ATTEMPT_NOT_FOUND")
        if (current.state != "RESERVED") throw TrpgRuntimeException("ATTEMPT_STATE_CONFLICT")
        val updated = current.copy(state = "DISPATCHED", dispatchedAt = now)
        attempts[key] = updated
        return updated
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
    ): TrpgProviderAttemptEntity {
        requireLease(lease)
        val key = Triple(attempt.scopeId, attempt.stepNumber, attempt.physicalNumber)
        val current = attempts[key] ?: throw TrpgRuntimeException("ATTEMPT_NOT_FOUND")
        if (current.state == "SETTLED") {
            if (current.settledUnits == settledUnits && current.usageStatus == usageStatus) return current
            throw TrpgRuntimeException("ATTEMPT_ALREADY_SETTLED")
        }
        if (state == "SETTLED") {
            if (usageStatus !in setOf("REPORTED", "ESTIMATED") || settledUnits == null || settledUnits < 0) {
                throw TrpgRuntimeException("ATTEMPT_USAGE_INVALID")
            }
        } else if (state == "UNKNOWN") {
            if (usageStatus != "UNKNOWN" || settledUnits != null) {
                throw TrpgRuntimeException("ATTEMPT_USAGE_INVALID")
            }
        } else {
            throw TrpgRuntimeException("ATTEMPT_STATE_INVALID")
        }
        val updated = current.copy(
            state = state,
            usageStatus = usageStatus,
            settledUnits = settledUnits,
            outputDigest = outputDigest?.copyOf(),
            errorCode = errorCode,
            settledAt = now,
        )
        attempts[key] = updated
        return updated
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
    ): TrpgToolExecutionEntity {
        requireLease(lease)
        val step = steps[turnId to stepNumber] ?: throw TrpgRuntimeException("STEP_NOT_FOUND")
        if (step.status != "SEALED") throw TrpgRuntimeException("STEP_NOT_SEALED")
        val validated = TrpgToolSchema.validate(toolName, validatedArgs)
        if (TrpgToolSchema.callKey(turnId, stepNumber, ordinal, validated) != callKey) {
            throw TrpgRuntimeException("CALL_KEY_MISMATCH")
        }
        tools[callKey]?.let { existing ->
            if (existing.turnId == turnId &&
                existing.toolName == toolName &&
                existing.validatedArgs == validated.canonicalArgsJson
            ) {
                return existing
            }
            throw TrpgRuntimeException("CALL_CONFLICT")
        }
        val entity = TrpgToolExecutionEntity(
            turnId = turnId,
            stepNumber = stepNumber,
            ordinal = ordinal,
            callKey = callKey,
            toolName = toolName,
            validatedArgs = validated.canonicalArgsJson,
            status = "PENDING",
            createdAt = now,
        )
        tools[callKey] = entity
        return entity
    }

    override suspend fun markToolRunning(
        lease: TrpgTurnLease,
        callKey: String,
        now: Long,
    ): TrpgToolExecutionEntity {
        requireLease(lease)
        val existing = tools[callKey] ?: throw TrpgRuntimeException("TOOL_NOT_FOUND")
        if (existing.status != "PENDING") return existing
        val updated = existing.copy(status = "RUNNING")
        tools[callKey] = updated
        return updated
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
    ): TrpgToolExecutionEntity {
        requireLease(lease)
        val canonical = TrpgJson.canonicalize(resultJson)
        val digest = TrpgJson.sha256(canonical.toByteArray(StandardCharsets.UTF_8))
        if (!digest.contentEquals(resultDigest)) throw TrpgRuntimeException("TOOL_RESULT_DIGEST_MISMATCH")
        val existing = tools[callKey] ?: throw TrpgRuntimeException("TOOL_NOT_FOUND")
        if (existing.toolName == "trpg_check") beforeCheckSettlement?.invoke(canonical)
        if (existing.status in setOf("SUCCEEDED", "FAILED")) {
            if (existing.resultJson == canonical && existing.resultDigest?.contentEquals(digest) == true) {
                return existing
            }
            throw TrpgRuntimeException("CALL_CONFLICT")
        }
        val updated = existing.copy(
            status = status,
            resultJson = canonical,
            resultDigest = digest.copyOf(),
            settledAt = now,
        )
        tools[callKey] = updated
        return updated
    }

    override suspend fun commitReadyTurn(
        lease: TrpgTurnLease,
        saveId: String,
        turnId: String,
        newStateJson: String,
        patchJson: String?,
        publicResultJson: String,
        now: Long,
    ): TrpgCommitEntity {
        requireLease(lease)
        beforeCommit?.invoke()
        val turn = turns[turnId] ?: throw TrpgRuntimeException("TURN_NOT_FOUND")
        if (turn.phase == "COMMITTED") {
            return commits.values.first { it.saveId == saveId && it.turnId == turnId }
        }
        if (turn.phase != "READY") throw TrpgRuntimeException("TURN_NOT_READY")
        val currentSave = getSave(saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        if (currentSave.headSeq != turn.baseSeq || !currentSave.stateHash.contentEquals(turn.baseHash)) {
            throw TrpgRuntimeException("COMMIT_CONFLICT")
        }
        val seq = turn.baseSeq + 1
        commits[saveId to seq]?.let { existing ->
            if (existing.turnId == turnId) return existing
            throw TrpgRuntimeException("COMMIT_CONFLICT")
        }
        val canonicalState = TrpgJson.canonicalize(newStateJson)
        if (canonicalState.toByteArray(StandardCharsets.UTF_8).size > TrpgRuntimeLimits.MAX_STATE_JSON_BYTES) {
            throw TrpgRuntimeException("STATE_LIMIT")
        }
        val stateHash = TrpgDigests.stateHash(canonicalState)
        val canonicalPublic = TrpgJson.canonicalize(publicResultJson)
        val patchDecision = TrpgCommitPolicy.decidePatch(patchJson)
        val storedPatch = patchDecision.canonicalPatch
        val needsSnapshot = TrpgCommitPolicy.shouldSnapshot(seq, patchDecision)
        val story = storyRevision ?: throw TrpgRuntimeException("STORY_REVISION_NOT_FOUND")
        val commit = TrpgCommitEntity(
            saveId = saveId,
            sequence = seq,
            kind = "PLAY",
            operationId = "play:$turnId",
            turnId = turnId,
            baseHash = turn.baseHash.copyOf(),
            afterHash = stateHash.copyOf(),
            patchJson = storedPatch,
            publicResultJson = canonicalPublic,
            formulaVersion = story.formulaVersion,
            rulesetVersion = story.rulesetVersion,
            createdAt = now,
        )
        commits[saveId to seq] = commit
        if (needsSnapshot) {
            snapshots[saveId to seq] = TrpgStateSnapshotEntity(
                saveId = saveId,
                sequence = seq,
                stateJson = canonicalState,
                stateHash = stateHash.copyOf(),
                checkpointKind = "CHECKPOINT",
                schemaVersion = 1,
                createdAt = now,
            )
        }
        save = currentSave.copy(
            stateJson = canonicalState,
            stateHash = stateHash.copyOf(),
            headSeq = seq,
            updatedAt = now,
        )
        turns[turnId] = turn.copy(
            phase = "COMMITTED",
            terminalCode = null,
            committedSeq = seq,
            activeSlot = null,
            updatedAt = now,
        )
        return commit
    }

    override suspend fun recoverActiveTurn(saveId: String, now: Long): TrpgRecoverySnapshot {
        val active = getActiveTurn(saveId) ?: return TrpgRecoverySnapshot(saveId, null, null, emptyList(), 0)
        val scopeId = "TURN:${active.turnId}"
        var unknownCount = 0
        attempts.keys
            .filter { it.first == scopeId }
            .forEach { key ->
                val attempt = attempts.getValue(key)
                if (attempt.state in setOf("RESERVED", "DISPATCHED")) {
                    attempts[key] = attempt.copy(
                        state = "UNKNOWN",
                        usageStatus = "UNKNOWN",
                        settledUnits = null,
                        errorCode = "RECOVERED_UNKNOWN",
                        settledAt = now,
                    )
                    unknownCount += 1
                }
            }
        val failedSteps = mutableListOf<Int>()
        steps.keys
            .filter { it.first == active.turnId }
            .forEach { key ->
                val step = steps.getValue(key)
                if (step.status in setOf("PREPARED", "STREAMING")) {
                    steps[key] = step.copy(status = "FAILED")
                    failedSteps += step.stepNumber
                }
            }
        val updated = if (active.phase in setOf("GENERATING", "TOOLS_PENDING", "NARRATING")) {
            active.copy(
                phase = "INTERRUPTED",
                terminalCode = "RECOVERED_INTERRUPTED",
                updatedAt = now,
            ).also { turns[active.turnId] = it }
        } else {
            active
        }
        return TrpgRecoverySnapshot(
            saveId = saveId,
            activeTurn = updated,
            phase = updated.phase,
            failedStepNumbers = failedSteps.sorted(),
            unknownAttemptCount = unknownCount,
        )
    }

    override suspend fun cancelTurn(
        saveId: String,
        turnId: String,
        now: Long,
        errorCode: String,
    ): TrpgTurnEntity? {
        val turn = turns[turnId] ?: return null
        if (turn.saveId != saveId) throw TrpgRuntimeException("TURN_NOT_FOUND")
        if (turn.phase in TERMINAL_PHASES) return turn
        val updated = turn.copy(
            phase = "CANCELLED",
            terminalCode = errorCode,
            activeSlot = null,
            committedSeq = null,
            runEpoch = turn.runEpoch + 1,
            updatedAt = now,
        )
        turns[turnId] = updated
        return updated
    }

    override suspend fun createSave(command: TrpgCreateSaveCommand): TrpgSaveEntity {
        return installSave(
            saveId = command.saveId,
            stateJson = command.initialStateJson,
            storyCardId = command.storyCardId,
            storyRev = command.storyRevision,
        ).copy(
            difficulty = command.difficulty,
            initialProjectionJson = TrpgJson.canonicalize(command.initialProjectionJson),
            activeProjectionJson = TrpgJson.canonicalize(command.initialProjectionJson),
        ).also { save = it }
    }

    override suspend fun forkSave(command: TrpgForkSaveCommand): TrpgSaveEntity {
        val parent = save?.takeIf { it.saveId == command.parentSaveId }
            ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        if (command.forkFromSeq !in 0..parent.headSeq) throw TrpgRuntimeException("INVALID_FORK_SEQ")
        val commit = commits[parent.saveId to command.forkFromSeq]
            ?: throw TrpgRuntimeException("FORK_COMMIT_MISSING")
        val snapshot = snapshots[parent.saveId to command.forkFromSeq]
        val stateJson = snapshot?.stateJson ?: parent.stateJson
        val stateHash = snapshot?.stateHash ?: parent.stateHash
        if (!commit.afterHash.contentEquals(stateHash)) throw TrpgRuntimeException("FORK_SOURCE_INTEGRITY")
        val child = parent.copy(
            saveId = command.newSaveId,
            rootLineageId = parent.rootLineageId,
            parentSaveId = parent.saveId,
            forkFromSeq = command.forkFromSeq,
            sourceStateHash = stateHash.copyOf(),
            forkOpId = command.forkOpId,
            forkInputHash = command.forkInputHash.copyOf(),
            forkedAt = command.now,
            sourceMemoryEpoch = parent.memoryEpoch,
            sourceMemoryFloor = parent.memoryMinSeq,
            stateJson = TrpgJson.canonicalize(stateJson),
            stateHash = stateHash.copyOf(),
            headSeq = 0,
            memoryEpoch = 0,
            memoryMinSeq = 1,
            createdAt = command.now,
            updatedAt = command.now,
        )
        save = child
        commits[child.saveId to 0] = TrpgCommitEntity(
            saveId = child.saveId,
            sequence = 0,
            kind = "BASE",
            operationId = "base:${child.saveId}",
            afterHash = stateHash.copyOf(),
            formulaVersion = storyRevision?.formulaVersion ?: "d20-v1.1",
            rulesetVersion = storyRevision?.rulesetVersion ?: 1,
            createdAt = command.now,
        )
        snapshots[child.saveId to 0] = TrpgStateSnapshotEntity(
            saveId = child.saveId,
            sequence = 0,
            stateJson = child.stateJson,
            stateHash = stateHash.copyOf(),
            checkpointKind = "BASE",
            schemaVersion = 1,
            createdAt = command.now,
        )
        forkCounter += 1
        return child
    }

    override suspend fun clearMemory(saveId: String): TrpgMemoryFence {
        val current = save?.takeIf { it.saveId == saveId } ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        val updated = current.copy(
            memoryEpoch = current.memoryEpoch + 1,
            memoryMinSeq = maxOf(current.memoryMinSeq, current.headSeq + 1),
        )
        save = updated
        return TrpgMemoryFence(
            saveId = saveId,
            memoryEpoch = updated.memoryEpoch,
            memoryMinSeq = updated.memoryMinSeq,
            clearedRows = 0,
        )
    }

    private fun requireLease(lease: TrpgTurnLease) {
        val turn = turns[lease.turnId] ?: throw TrpgRuntimeException("LEASE_LOST")
        if (turn.saveId != lease.saveId ||
            turn.runEpoch != lease.runEpoch ||
            turn.activeSlot != 1 ||
            turn.phase in TERMINAL_PHASES
        ) {
            throw TrpgRuntimeException("LEASE_LOST")
        }
    }

    companion object {
        private val TERMINAL_PHASES = setOf(
            "COMMITTED",
            "CANCELLED",
            "CONFLICT",
            "FAILED_PROTOCOL",
            "FAILED_RULE",
        )
    }
}
