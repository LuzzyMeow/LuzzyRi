package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.provider.trpg.TrpgPreparedRequestV1
import me.rerere.ai.provider.trpg.TrpgSingleRequestException
import me.rerere.ai.provider.trpg.TrpgStrictResponseV1
import me.rerere.ai.provider.trpg.TrpgToolDefinitionV1
import me.rerere.ai.provider.trpg.TrpgWireMessageV1
import me.rerere.ai.provider.trpg.TrpgWireToolCallV1
import me.rerere.rikkahub.data.db.entity.TrpgCommitEntity
import me.rerere.rikkahub.data.db.entity.TrpgSaveEntity
import me.rerere.rikkahub.data.db.entity.TrpgToolExecutionEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnStepEntity
import me.rerere.rikkahub.data.trpg.repository.TrpgCreateSaveCommand
import me.rerere.rikkahub.data.trpg.repository.TrpgForkSaveCommand
import me.rerere.rikkahub.data.trpg.repository.TrpgRuntimeRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgSubmitTurnCommand
import me.rerere.rikkahub.data.trpg.repository.TrpgSubmitTurnResult
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

private class TrpgRetryableFailure(val providerCode: String) : RuntimeException(providerCode)

class TrpgTurnService(
    private val repository: TrpgRuntimeRepository,
    private val generator: TrpgChatGenerator,
    private val toolHost: TrpgToolHost,
    private val reducer: TrpgWorldReducer,
    private val leaseRegistry: TrpgLeaseRegistry = InMemoryTrpgLeaseRegistry(),
    private val narrationBinder: TrpgNarrationBinder = TrpgNarrationBinder(),
    private val time: TrpgTimeSource = SystemTrpgTimeSource,
) {
    suspend fun submitAction(request: TrpgSubmitActionRequest): TrpgSubmitTurnResult {
        val route = request.route.requireValid()
        val save = repository.getSave(request.saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        val text = Normalizer.normalize(request.actionText, Normalizer.Form.NFC)
        if (text.isBlank() ||
            text.toByteArray(StandardCharsets.UTF_8).size > TrpgRuntimeLimits.MAX_ACTION_TEXT_BYTES
        ) {
            throw TrpgRuntimeException("DRAFT_INVALID")
        }
        val selection = request.selectionJson
            ?.takeIf(String::isNotBlank)
            ?.let { TrpgJson.canonicalize(it) }
        val digest = TrpgDigests.intentDigest(
            saveId = request.saveId,
            actionId = request.actionId,
            observedHeadSeq = save.headSeq,
            baseHashHex = save.stateHash.toHex(),
            text = text,
            selectionJson = selection,
        )
        val command = TrpgSubmitTurnCommand(
            saveId = request.saveId,
            turnId = request.turnId?.takeIf(String::isNotBlank) ?: Uuid.random().toString(),
            actionId = request.actionId,
            actionText = text,
            selectionJson = selection,
            draftDigest = digest,
            baseSeq = save.headSeq,
            baseHash = save.stateHash.copyOf(),
            routeHash = TrpgDigests.routeHash(TrpgRouteResolver.canonicalRouteJson(route.snapshot)),
            now = time.nowEpochMs(),
        )
        return repository.submitTurn(command)
    }

    suspend fun runTurn(request: TrpgRunTurnRequest): TrpgTurnOutcome {
        val initial = repository.getTurn(request.turnId) ?: throw TrpgRuntimeException("TURN_NOT_FOUND")
        if (initial.saveId != request.saveId) throw TrpgRuntimeException("TURN_NOT_FOUND")
        if (initial.phase == "COMMITTED") return committedOutcome(initial)
        if (initial.phase in TERMINAL_PHASES) {
            return TrpgTurnOutcome.Failed(
                saveId = initial.saveId,
                turnId = initial.turnId,
                phase = initial.phase,
                errorCode = initial.terminalCode ?: initial.phase,
                sealedStepCount = sealedStepCount(initial.turnId),
            )
        }
        val routeValid = runCatching { request.route.requireValid() }.isSuccess
        val claimed = try {
            repository.claimLease(
                saveId = request.saveId,
                turnId = request.turnId,
                expectedEpoch = initial.runEpoch,
                runnerId = request.runnerId,
                now = time.nowEpochMs(),
            )
        } catch (e: TrpgRuntimeException) {
            val current = runCatching { repository.getTurn(request.turnId) }.getOrNull()
            return TrpgTurnOutcome.Failed(
                saveId = request.saveId,
                turnId = request.turnId,
                phase = current?.phase ?: initial.phase,
                errorCode = e.code,
                sealedStepCount = sealedStepCount(request.turnId),
            )
        }
        val lease = leaseRegistry.claim(request.saveId, request.turnId, claimed.runEpoch, request.runnerId)
            ?: return TrpgTurnOutcome.Failed(
                saveId = request.saveId,
                turnId = request.turnId,
                phase = claimed.phase,
                errorCode = "LEASE_LOST",
                sealedStepCount = sealedStepCount(request.turnId),
            )
        try {
            if (!routeValid || request.route.routeHashHex != claimed.routeHash.toHex()) {
                return failTurn(lease, "ROUTE_DRIFT", "ROUTE_DRIFT")
            }
            return runWithLease(lease, request.route)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { cleanupCancelled(lease) }
            throw e
        } catch (e: TrpgRetryableFailure) {
            return failTurn(lease, "RETRYABLE_FAILED", e.providerCode)
        } catch (e: TrpgRuntimeException) {
            if (e.code == "LEASE_LOST") return leaseLostOutcome(lease)
            return failTurn(lease, phaseForCode(e.code), e.code)
        } catch (_: Throwable) {
            return failTurn(lease, "FAILED_PROTOCOL", "RUNTIME_ERROR")
        } finally {
            leaseRegistry.release(lease)
        }
    }

    suspend fun recoverInterrupted(saveId: String): TrpgRecoverySnapshot {
        val snapshot = repository.recoverActiveTurn(saveId, time.nowEpochMs())
        snapshot.activeTurn?.let { leaseRegistry.revoke(it.turnId) }
        return snapshot
    }

    suspend fun cancelTurn(
        saveId: String,
        turnId: String,
        errorCode: String = "USER_CANCELLED",
    ): TrpgTurnEntity? {
        val result = repository.cancelTurn(saveId, turnId, time.nowEpochMs(), errorCode)
        leaseRegistry.revoke(turnId)
        return result
    }

    suspend fun createSave(command: TrpgCreateSaveCommand): TrpgSaveEntity =
        repository.createSave(command)

    suspend fun forkSave(command: TrpgForkSaveCommand): TrpgSaveEntity =
        repository.forkSave(command)

    suspend fun clearMemory(saveId: String): TrpgMemoryFence = repository.clearMemory(saveId)

    private suspend fun runWithLease(
        lease: TrpgTurnLease,
        route: TrpgResolvedRoute,
    ): TrpgTurnOutcome {
        var reservationOverrun = false
        while (true) {
            leaseRegistry.requireAlive(lease)
            if (!repository.isEpochCurrent(lease.turnId, lease.runEpoch)) {
                throw TrpgRuntimeException("LEASE_LOST")
            }
            val turn = repository.getTurn(lease.turnId) ?: throw TrpgRuntimeException("TURN_NOT_FOUND")
            if (turn.phase == "COMMITTED") return committedOutcome(turn)
            if (turn.phase in TERMINAL_PHASES) {
                return TrpgTurnOutcome.Failed(
                    saveId = turn.saveId,
                    turnId = turn.turnId,
                    phase = turn.phase,
                    errorCode = turn.terminalCode ?: turn.phase,
                    sealedStepCount = sealedStepCount(turn.turnId),
                )
            }
            val save = repository.getSave(lease.saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
            val draft = repository.getLatestDraft(lease.saveId)
                ?: throw TrpgRuntimeException("DRAFT_NOT_FOUND")
            val actionText = Normalizer.normalize(draft.text, Normalizer.Form.NFC)
            val selectionJson = draft.selectionJson
            val steps = repository.getSteps(lease.turnId)
            val receipts = executeSealedTools(lease, save, turn, actionText, steps)
            val sealedPlanning = steps
                .filter { it.status == "SEALED" && stepPurpose(it) == TrpgRequestManifestV1.PURPOSE_PLAN }
                .sortedBy { it.stepNumber }
            val sealedNarration = steps
                .filter { it.status == "SEALED" && stepPurpose(it) == TrpgRequestManifestV1.PURPOSE_NARRATE }
                .sortedBy { it.stepNumber }
            val planningFinished = sealedPlanning.isNotEmpty() && (
                sealedPlanning.any { step -> decodeEnvelope(step).toolCalls.isEmpty() } ||
                    sealedPlanning.size >= TrpgRuntimeLimits.MAX_PLANNING_STEPS
                )
            if (!planningFinished) {
                if (reservationOverrun) throw TrpgRuntimeException("RESERVATION_EXCEEDED")
                if (turn.phase != "GENERATING") {
                    repository.transitionTurn(lease, "GENERATING", null, null, time.nowEpochMs())
                }
                val stepNumber = nextStepNumber(steps)
                if (stepNumber >= TrpgRuntimeLimits.MAX_STEPS_PER_TURN) {
                    throw TrpgRuntimeException("STATE_LIMIT")
                }
                val result = runModelStep(
                    lease = lease,
                    route = route,
                    save = save,
                    turn = turn,
                    existingSteps = steps,
                    receipts = receipts,
                    stepNumber = stepNumber,
                    purpose = TrpgRequestManifestV1.PURPOSE_PLAN,
                    actionText = actionText,
                    selectionJson = selectionJson,
                    publicResultJson = null,
                    maxOutputTokens = TrpgRuntimeLimits.PLANNING_OUTPUT_TOKENS,
                    availableOptionsJson = planningOptionsJson(save, turn.turnId),
                )
                if (result.usageOverrun) reservationOverrun = true
                continue
            }
            val plan = buildPlan(save, turn, steps, receipts, actionText, selectionJson)
            if (sealedNarration.isEmpty()) {
                if (!reservationOverrun) {
                    if (turn.phase != "PLAN_READY") {
                        repository.transitionTurn(lease, "PLAN_READY", null, null, time.nowEpochMs())
                    }
                    repository.transitionTurn(lease, "NARRATING", null, null, time.nowEpochMs())
                    val stepNumber = nextStepNumber(steps)
                    if (stepNumber >= TrpgRuntimeLimits.MAX_STEPS_PER_TURN) {
                        throw TrpgRuntimeException("STATE_LIMIT")
                    }
                    val result = runModelStep(
                        lease = lease,
                        route = route,
                        save = save,
                        turn = turn,
                        existingSteps = steps,
                        receipts = receipts,
                        stepNumber = stepNumber,
                        purpose = TrpgRequestManifestV1.PURPOSE_NARRATE,
                        actionText = actionText,
                        selectionJson = selectionJson,
                        publicResultJson = plan.canonicalPublicResultJson,
                        maxOutputTokens = TrpgRuntimeLimits.NARRATION_OUTPUT_TOKENS,
                    )
                    if (result.usageOverrun) reservationOverrun = true
                    continue
                }
            }
            val candidateText = sealedNarration.lastOrNull()?.let { decodeEnvelope(it).text }
            val narration = narrationBinder.bind(
                candidateProse = candidateText,
                canonicalPublicResultJson = plan.canonicalPublicResultJson,
                actionText = actionText,
                fallbackTemplate = reducer.fallbackNarrationTemplate(plan.plan),
            )
            val publicResultElement = TrpgJson.parse(plan.canonicalPublicResultJson)
            val publicResultDigestHex = TrpgDigests.publicResultDigest(plan.canonicalPublicResultJson).toHex()
            val narrationDigestHex = TrpgDigests.narrationDigest(narration.canonicalJson()).toHex()
            val committedPublicTurn = TrpgCommittedPublicTurnV1(
                schemaVersion = TrpgCommittedPublicTurnV1.SCHEMA_VERSION,
                kind = TrpgCommittedPublicTurnV1.KIND,
                publicResult = publicResultElement,
                publicResultDigestHex = publicResultDigestHex,
                narration = narration,
                narrationDigestHex = narrationDigestHex,
            )
            val publicTurnJson = committedPublicTurn.canonicalJson()
            if (turn.phase != "READY") {
                repository.transitionTurn(
                    lease = lease,
                    newPhase = "READY",
                    terminalCode = null,
                    committedSeq = null,
                    now = time.nowEpochMs(),
                )
            }
            val commit = repository.commitReadyTurn(
                lease = lease,
                saveId = lease.saveId,
                turnId = lease.turnId,
                newStateJson = plan.canonicalStateJson,
                patchJson = plan.canonicalPatchJson,
                publicResultJson = publicTurnJson,
                now = time.nowEpochMs(),
            )
            return TrpgTurnOutcome.Committed(
                saveId = lease.saveId,
                turnId = lease.turnId,
                commitSequence = commit.sequence,
                stateHashHex = commit.afterHash.toHex(),
                publicTurnJson = publicTurnJson,
                narration = narration,
            )
        }
    }

    private suspend fun runModelStep(
        lease: TrpgTurnLease,
        route: TrpgResolvedRoute,
        save: TrpgSaveEntity,
        turn: TrpgTurnEntity,
        existingSteps: List<TrpgTurnStepEntity>,
        receipts: List<TrpgToolReceiptView>,
        stepNumber: Int,
        purpose: String,
        actionText: String,
        selectionJson: String?,
        publicResultJson: String?,
        maxOutputTokens: Int,
        availableOptionsJson: String? = null,
    ): StepExecutionResult {
        val story = repository.getStoryRevision(save.storyCardId, save.storyRevision)
            ?: throw TrpgRuntimeException("STORY_REVISION_NOT_FOUND")
        val tools: List<TrpgToolDefinitionV1> =
            if (purpose == TrpgRequestManifestV1.PURPOSE_PLAN) TrpgToolSchema.definitions else emptyList()
        val messages = buildMessages(
            purpose = purpose,
            actionText = actionText,
            stateJson = TrpgPublicStateView.project(save.stateJson),
            publicResultJson = publicResultJson,
            existingSteps = existingSteps,
            receipts = receipts,
            recentCommits = repository.getRecentCommits(save.saveId, 6)
                .filter { it.kind == "PLAY" && it.sequence <= save.headSeq }
                .sortedBy { it.sequence },
            memorySummaries = repository.getMemorySummaries(save.saveId, 8),
            availableOptionsJson = availableOptionsJson,
        )
        val reasoningReserve = if (purpose == TrpgRequestManifestV1.PURPOSE_NARRATE) {
            TrpgRuntimeLimits.REASONING_RESERVE_TOKENS
        } else {
            0
        }
        val prepared = try {
            generator.prepare(route.snapshot, messages, tools, maxOutputTokens)
        } catch (e: TrpgSingleRequestException) {
            throw TrpgRuntimeException(e.code)
        } catch (e: TrpgRuntimeException) {
            throw e
        } catch (_: Throwable) {
            throw TrpgRuntimeException("REQUEST_PREPARE_FAILED")
        }
        TrpgAttemptEstimator.requireFits(
            route = route.snapshot,
            prepared = prepared,
            messageCount = messages.size,
            maxOutputTokens = maxOutputTokens,
            reasoningReserveTokens = reasoningReserve,
        )
        val reservedUnits = TrpgAttemptEstimator.reservationUnits(
            prepared = prepared,
            messageCount = messages.size,
            maxOutputTokens = maxOutputTokens,
            reasoningReserveTokens = reasoningReserve,
        )
        if (reservedUnits > TrpgRuntimeLimits.MAX_TOKEN_UNITS_PER_TURN) {
            throw TrpgRuntimeException("TURN_TOKEN_BUDGET")
        }
        val bodyBytes = prepared.bodyBytes()
        val bodyHash = TrpgJson.sha256(bodyBytes)
        val manifest = TrpgRequestManifestV1(
            schemaVersion = TrpgRequestManifestV1.SCHEMA_VERSION,
            kind = TrpgRequestManifestV1.KIND,
            turnId = turn.turnId,
            stepNumber = stepNumber,
            purpose = purpose,
            actionId = turn.actionId,
            actionDigestHex = turn.draftDigest.toHex(),
            baseSeq = turn.baseSeq,
            baseHashHex = turn.baseHash.toHex(),
            storyCardId = save.storyCardId,
            storyRevision = save.storyRevision,
            storyDefinitionHashHex = story.definitionHash.toHex(),
            pcId = save.pcId,
            pcRevision = save.pcRevision,
            projectionHashHex = TrpgJson.sha256Hex(TrpgJson.canonicalBytes(save.activeProjectionJson)),
            messageDigests = messages.map { TrpgJson.sha256Hex(TrpgJson.canonicalBytes(wireMessageCanonicalJson(it))) },
            toolResultDigests = receipts.mapNotNull { it.resultDigestHex },
            memoryEpoch = save.memoryEpoch,
            routeHashHex = route.routeHashHex,
            providerId = route.snapshot.providerId,
            apiModelId = route.snapshot.apiModelId,
            protocolVersion = route.snapshot.protocolVersion,
            builderVersion = route.snapshot.builderVersion,
            serializerVersion = route.snapshot.serializerVersion,
            maxOutputTokens = maxOutputTokens,
            temperaturePermille = route.snapshot.temperature?.let { (it * 1000.0).roundToInt() },
            topPPermille = route.snapshot.topP?.let { (it * 1000.0).roundToInt() },
            wireBytesHashHex = bodyHash.toHex(),
            messageCount = messages.size,
            toolNames = tools.map { it.name },
        )
        val manifestJson = manifest.canonicalJson()
        val manifestHash = manifest.manifestHash()
        val now = time.nowEpochMs()
        repository.insertPreparedStep(
            lease = lease,
            step = TrpgTurnStepEntity(
                turnId = turn.turnId,
                stepNumber = stepNumber,
                requestManifest = manifestJson,
                manifestHash = manifestHash,
                wireBody = bodyBytes,
                bodyHash = bodyHash,
                payloadRedacted = false,
                status = "PREPARED",
                createdAt = now,
            ),
        )
        val scopeId = "TURN:${turn.turnId}"
        val routeHashBytes = TrpgDigests.routeHash(TrpgRouteResolver.canonicalRouteJson(route.snapshot))
        var lastRetryableCode: String? = null
        while (true) {
            leaseRegistry.requireAlive(lease)
            if (!repository.isEpochCurrent(lease.turnId, lease.runEpoch)) {
                throw TrpgRuntimeException("LEASE_LOST")
            }
            val stepAttempts = repository.getProviderAttempts(scopeId, stepNumber)
            if (stepAttempts.size >= TrpgRuntimeLimits.MAX_PHYSICAL_ATTEMPTS_PER_STEP) {
                markStepFailedBestEffort(lease, turn.turnId, stepNumber)
                throw TrpgRetryableFailure(lastRetryableCode ?: "STEP_ATTEMPT_LIMIT_REACHED")
            }
            val summary = repository.getAttemptSummary(scopeId)
            if (summary.attemptCount >= TrpgRuntimeLimits.MAX_PHYSICAL_ATTEMPTS_PER_TURN) {
                markStepFailedBestEffort(lease, turn.turnId, stepNumber)
                throw TrpgRetryableFailure(lastRetryableCode ?: "ATTEMPT_LIMIT_REACHED")
            }
            if (summary.reservedUnits + reservedUnits > TrpgRuntimeLimits.MAX_TOKEN_UNITS_PER_TURN) {
                markStepFailedBestEffort(lease, turn.turnId, stepNumber)
                throw TrpgRetryableFailure(lastRetryableCode ?: "TURN_TOKEN_BUDGET")
            }
            val keyId = route.keyIdForAttempt(summary.attemptCount)
            val apiKey = route.apiKeyFor(keyId)
            val attempt = try {
                repository.reserveAttempt(
                    lease = lease,
                    stepNumber = stepNumber,
                    providerId = route.snapshot.providerId,
                    keyId = keyId,
                    routeHash = routeHashBytes,
                    reservedUnits = reservedUnits,
                    inputDigest = bodyHash,
                    now = time.nowEpochMs(),
                )
            } catch (e: TrpgRuntimeException) {
                if (e.code in setOf(
                        "ATTEMPT_LIMIT_REACHED",
                        "STEP_ATTEMPT_LIMIT_REACHED",
                        "TURN_TOKEN_BUDGET",
                        "ATTEMPT_RESERVE_CONFLICT",
                    )
                ) {
                    markStepFailedBestEffort(lease, turn.turnId, stepNumber)
                    throw TrpgRetryableFailure(e.code)
                }
                throw e
            }
            repository.markAttemptDispatched(lease, attempt, time.nowEpochMs())
            leaseRegistry.requireAlive(lease)
            if (!repository.isEpochCurrent(lease.turnId, lease.runEpoch)) {
                throw TrpgRuntimeException("LEASE_LOST")
            }
            val dispatch = try {
                dispatchWithHeartbeat(lease, prepared, keyId, apiKey)
            } catch (e: TrpgSingleRequestException) {
                settleUnknownBestEffort(lease, attempt, e.code)
                if (!e.eventSeen && isRetryableProviderCode(e.code)) {
                    lastRetryableCode = e.code
                    continue
                }
                markStepFailedBestEffort(lease, turn.turnId, stepNumber)
                if (e.eventSeen) throw TrpgRetryableFailure("UNKNOWN_AFTER_STREAM")
                throw TrpgRuntimeException(e.code)
            } catch (e: TrpgRuntimeException) {
                if (e.code == "LEASE_LOST") throw e
                settleUnknownBestEffort(lease, attempt, e.code)
                if (isRetryableProviderCode(e.code)) {
                    lastRetryableCode = e.code
                    continue
                }
                markStepFailedBestEffort(lease, turn.turnId, stepNumber)
                throw e
            }
            if (dispatch.leaseLost) throw TrpgRuntimeException("LEASE_LOST")
            if (!repository.isEpochCurrent(lease.turnId, lease.runEpoch)) {
                throw TrpgRuntimeException("LEASE_LOST")
            }
            val validation = validateResponse(dispatch.response, purpose, turn.turnId, stepNumber)
            if (validation is ResponseValidation.Invalid) {
                settleUnknownBestEffort(lease, attempt, validation.code)
                markStepFailedBestEffort(lease, turn.turnId, stepNumber)
                throw TrpgRuntimeException(validation.code)
            }
            val envelope = (validation as ResponseValidation.Valid).envelope
            val envelopeJson = envelope.canonicalJson()
            val envelopeHash = envelope.envelopeHash()
            val usage = envelope.usage
            if (usage != null) {
                repository.settleAttempt(
                    lease = lease,
                    attempt = attempt,
                    state = "SETTLED",
                    usageStatus = "REPORTED",
                    settledUnits = usage.totalTokens.toLong(),
                    outputDigest = envelopeHash,
                    errorCode = null,
                    now = time.nowEpochMs(),
                )
            } else {
                repository.settleAttempt(
                    lease = lease,
                    attempt = attempt,
                    state = "UNKNOWN",
                    usageStatus = "UNKNOWN",
                    settledUnits = null,
                    outputDigest = envelopeHash,
                    errorCode = "UNKNOWN_USAGE",
                    now = time.nowEpochMs(),
                )
            }
            val sealedStep = repository.sealStep(
                lease = lease,
                turnId = turn.turnId,
                stepNumber = stepNumber,
                envelopeJson = envelopeJson,
                envelopeHash = envelopeHash,
                finishReason = envelope.finishReason,
                sealedAt = time.nowEpochMs(),
            )
            return StepExecutionResult(
                sealedStep = sealedStep,
                envelope = envelope,
                usageOverrun = usage != null && usage.totalTokens.toLong() > reservedUnits,
            )
        }
    }

    private suspend fun executeSealedTools(
        lease: TrpgTurnLease,
        save: TrpgSaveEntity,
        turn: TrpgTurnEntity,
        actionText: String,
        steps: List<TrpgTurnStepEntity>,
    ): List<TrpgToolReceiptView> {
        val planningSteps = steps
            .filter { it.status == "SEALED" && stepPurpose(it) == TrpgRequestManifestV1.PURPOSE_PLAN }
            .sortedBy { it.stepNumber }
        data class CallSpec(
            val stepNumber: Int,
            val ordinal: Int,
            val callKey: String,
            val call: TrpgValidatedToolCall,
        )
        val specs = mutableListOf<CallSpec>()
        for (step in planningSteps) {
            val envelope = decodeEnvelope(step)
            envelope.toolCalls.sortedBy { it.slot }.forEachIndexed { ordinal, rawCall ->
                val validated = try {
                    TrpgToolSchema.validate(rawCall.name, rawCall.argumentsJson)
                } catch (_: TrpgRuntimeException) {
                    throw TrpgRuntimeException("FAILED_RULE")
                }
                val callKey = TrpgToolSchema.callKey(turn.turnId, step.stepNumber, ordinal, validated)
                specs += CallSpec(step.stepNumber, ordinal, callKey, validated)
            }
        }
        val existingByCallKey = mutableMapOf<String, TrpgToolExecutionEntity>()
        for (step in planningSteps) {
            repository.getToolExecutions(turn.turnId, step.stepNumber).forEach { existingByCallKey[it.callKey] = it }
        }
        val allSpecByKey = specs.associateBy { it.callKey }
        for (spec in specs) {
            val existing = existingByCallKey[spec.callKey]
            if (existing != null &&
                (existing.turnId != turn.turnId ||
                    existing.toolName != spec.call.toolName ||
                    existing.validatedArgs != spec.call.canonicalArgsJson)
            ) {
                throw TrpgRuntimeException("CALL_CONFLICT")
            }
        }
        val distinctCallKeys = (existingByCallKey.keys + specs.map { it.callKey }).distinct()
        for (step in planningSteps) {
            val envelope = decodeEnvelope(step)
            envelope.toolCalls.sortedBy { it.slot }.forEachIndexed { ordinal, rawCall ->
                val validated = try {
                    TrpgToolSchema.validate(rawCall.name, rawCall.argumentsJson)
                } catch (_: TrpgRuntimeException) {
                    throw TrpgRuntimeException("FAILED_RULE")
                }
                if (validated is TrpgValidatedToolCall.Check &&
                    validated.checkRef != TrpgToolSchema.checkRef(turn.turnId, validated.checkDefId)
                ) {
                    throw TrpgRuntimeException("CHECK_REF_INVALID")
                }
            }
        }
        if (distinctCallKeys.size > TrpgRuntimeLimits.MAX_TOOL_SLOTS_PER_TURN) {
            throw TrpgRuntimeException("TOOL_LIMIT_REACHED")
        }
        val allCallIdentity = linkedMapOf<String, Pair<String, String>>()
        existingByCallKey.values.forEach { allCallIdentity[it.callKey] = it.toolName to it.validatedArgs }
        specs.forEach { allCallIdentity[it.callKey] = it.call.toolName to it.call.canonicalArgsJson }
        val checkRefs = mutableSetOf<String>()
        val checkDefs = mutableSetOf<String>()
        var proposeCount = 0
        for ((toolName, args) in allCallIdentity.values) {
            val validated = try {
                TrpgToolSchema.validate(toolName, args)
            } catch (_: TrpgRuntimeException) {
                throw TrpgRuntimeException("FAILED_RULE")
            }
            when (validated) {
                is TrpgValidatedToolCall.Check -> {
                    val serverCheckRef = TrpgToolSchema.checkRef(turn.turnId, validated.checkDefId)
                    if (!checkRefs.add(serverCheckRef) || !checkDefs.add(validated.checkDefId)) {
                        throw TrpgRuntimeException("CALL_CONFLICT")
                    }
                }
                is TrpgValidatedToolCall.Propose -> proposeCount += 1
                is TrpgValidatedToolCall.Read -> Unit
            }
        }
        if (checkRefs.size > TrpgRuntimeLimits.MAX_CHECKS_PER_TURN) {
            throw TrpgRuntimeException("LIMIT_REACHED")
        }
        if (proposeCount > 1) throw TrpgRuntimeException("LIMIT_REACHED")
        val receipts = mutableListOf<TrpgToolReceiptView>()
        var totalResultBytes = 0
        for (spec in specs) {
            leaseRegistry.requireAlive(lease)
            var execution = repository.getToolExecution(spec.callKey)
            if (execution == null) {
                execution = repository.insertToolPending(
                    lease = lease,
                    turnId = turn.turnId,
                    stepNumber = spec.stepNumber,
                    ordinal = spec.ordinal,
                    callKey = spec.callKey,
                    toolName = spec.call.toolName,
                    validatedArgs = spec.call.canonicalArgsJson,
                    now = time.nowEpochMs(),
                )
            } else {
                if (execution.turnId != turn.turnId ||
                    execution.toolName != spec.call.toolName ||
                    execution.validatedArgs != spec.call.canonicalArgsJson
                ) {
                    throw TrpgRuntimeException("CALL_CONFLICT")
                }
            }
            if (execution.status !in setOf("SUCCEEDED", "FAILED")) {
                execution = repository.markToolRunning(lease, spec.callKey, time.nowEpochMs())
                val context = TrpgToolCallContext(
                    saveId = save.saveId,
                    turnId = turn.turnId,
                    stepNumber = spec.stepNumber,
                    ordinal = spec.ordinal,
                    callKey = spec.callKey,
                    runEpoch = lease.runEpoch,
                    baseSeq = turn.baseSeq,
                    baseHashHex = turn.baseHash.toHex(),
                    actionText = actionText,
                    publicStateJson = save.stateJson,
                )
                val result = try {
                    when (val call = spec.call) {
                        is TrpgValidatedToolCall.Read -> toolHost.read(call, context)
                        is TrpgValidatedToolCall.Propose -> toolHost.propose(call, context)
                        is TrpgValidatedToolCall.Check -> toolHost.check(call, context)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    TrpgToolResult(false, mapOf("code" to "TOOL_FAILED", "retryable" to false))
                }
                var resultJson = result.canonicalJson()
                var status = if (result.ok) "SUCCEEDED" else "FAILED"
                if (resultJson.toByteArray(StandardCharsets.UTF_8).size > TrpgRuntimeLimits.MAX_TOOL_RESULT_BYTES) {
                    resultJson = TrpgJson.encode(mapOf("code" to "RESULT_LIMIT", "retryable" to false))
                    status = "FAILED"
                }
                val digest = TrpgJson.sha256(resultJson.toByteArray(StandardCharsets.UTF_8))
                execution = repository.settleTool(
                    lease = lease,
                    turnId = turn.turnId,
                    stepNumber = spec.stepNumber,
                    ordinal = spec.ordinal,
                    callKey = spec.callKey,
                    status = status,
                    resultJson = resultJson,
                    resultDigest = digest,
                    now = time.nowEpochMs(),
                )
            }
            val receipt = TrpgToolReceiptView(
                stepNumber = spec.stepNumber,
                ordinal = spec.ordinal,
                callKey = spec.callKey,
                toolName = execution.toolName,
                validatedArgsJson = execution.validatedArgs,
                status = execution.status,
                resultJson = execution.resultJson,
                resultDigestHex = execution.resultDigest?.toHex(),
            )
            totalResultBytes += receipt.resultJson?.toByteArray(StandardCharsets.UTF_8)?.size ?: 0
            if (totalResultBytes > TrpgRuntimeLimits.MAX_TOOL_BATCH_RESULT_BYTES) {
                throw TrpgRuntimeException("TOOL_OUTPUT_BATCH_LIMIT")
            }
            receipts += receipt
        }
        // Preserve existing executions that may no longer be referenced by a sealed step's digest.
        for ((key, execution) in existingByCallKey) {
            if (key !in allSpecByKey && receipts.none { it.callKey == key }) {
                receipts += TrpgToolReceiptView(
                    stepNumber = execution.stepNumber,
                    ordinal = execution.ordinal,
                    callKey = execution.callKey,
                    toolName = execution.toolName,
                    validatedArgsJson = execution.validatedArgs,
                    status = execution.status,
                    resultJson = execution.resultJson,
                    resultDigestHex = execution.resultDigest?.toHex(),
                )
            }
        }
        return receipts
    }

    private suspend fun buildPlan(
        save: TrpgSaveEntity,
        turn: TrpgTurnEntity,
        steps: List<TrpgTurnStepEntity>,
        receipts: List<TrpgToolReceiptView>,
        actionText: String,
        selectionJson: String?,
    ): CanonicalPlan {
        val planningSteps = steps
            .filter { it.status == "SEALED" && stepPurpose(it) == TrpgRequestManifestV1.PURPOSE_PLAN }
            .sortedBy { it.stepNumber }
            .map {
                TrpgSealedStepView(
                    stepNumber = it.stepNumber,
                    purpose = TrpgRequestManifestV1.PURPOSE_PLAN,
                    envelope = decodeEnvelope(it),
                )
            }
        val input = TrpgReduceInput(
            save = save,
            turn = turn,
            actionText = actionText,
            selectionJson = selectionJson,
            baseStateJson = save.stateJson,
            baseSeq = turn.baseSeq,
            baseHashHex = turn.baseHash.toHex(),
            planningSteps = planningSteps,
            toolReceipts = receipts,
        )
        val plan = try {
            reducer.reduce(input)
        } catch (e: TrpgRuntimeException) {
            throw e
        } catch (_: Throwable) {
            throw TrpgRuntimeException("FAILED_RULE")
        }
        if (plan.baseSeq != turn.baseSeq || plan.baseHashHex != turn.baseHash.toHex()) {
            throw TrpgRuntimeException("REPLAY_DRIFT")
        }
        val canonicalState = runCatching { TrpgJson.canonicalize(plan.afterStateJson) }
            .getOrElse { throw TrpgRuntimeException("FAILED_RULE") }
        if (canonicalState.toByteArray(StandardCharsets.UTF_8).size > TrpgRuntimeLimits.MAX_STATE_JSON_BYTES) {
            throw TrpgRuntimeException("STATE_LIMIT")
        }
        val publicRaw = runCatching { reducer.publicResult(plan, receipts) }
            .getOrElse { throw TrpgRuntimeException("FAILED_RULE") }
            .ifBlank { plan.publicResultJson }
        if (publicRaw.isBlank()) throw TrpgRuntimeException("FAILED_RULE")
        val canonicalPublic = runCatching { TrpgJson.canonicalize(publicRaw) }
            .getOrElse { throw TrpgRuntimeException("FAILED_RULE") }
        if (canonicalPublic.toByteArray(StandardCharsets.UTF_8).size >
            TrpgRuntimeLimits.MAX_PUBLIC_RESULT_BYTES
        ) {
            throw TrpgRuntimeException("PUBLIC_RESULT_LIMIT")
        }
        val canonicalPatch = plan.statePatchJson
            ?.takeIf(String::isNotBlank)
            ?.let { runCatching { TrpgJson.canonicalize(it) }.getOrElse { throw TrpgRuntimeException("FAILED_RULE") } }
        return CanonicalPlan(
            plan = plan,
            canonicalStateJson = canonicalState,
            canonicalPatchJson = canonicalPatch,
            canonicalPublicResultJson = canonicalPublic,
        )
    }

    private suspend fun planningOptionsJson(save: TrpgSaveEntity, turnId: String): String {
        val story = repository.getStoryRevision(save.storyCardId, save.storyRevision)
            ?: return "[]"
        val json = kotlinx.serialization.json.Json {
            ignoreUnknownKeys = false
            isLenient = false
            encodeDefaults = true
            explicitNulls = true
        }
        val definition = runCatching {
            json.decodeFromString(
                me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1.serializer(),
                story.definitionJson,
            )
        }.getOrNull() ?: return "[]"
        val state = runCatching {
            json.decodeFromString(
                me.rerere.rikkahub.data.trpg.domain.SaveStateV1.serializer(),
                save.stateJson,
            )
        }.getOrNull() ?: return "[]"
        val options = runCatching {
            me.rerere.rikkahub.data.trpg.rules.TrpgWorldReducer(definition)
                .availableOptions(state)
                .filter { it.isAvailable }
        }.getOrDefault(emptyList())
        return TrpgJson.encode(
            options.map { option ->
                mapOf(
                    "optionRef" to option.optionId,
                    "actionId" to option.actionId,
                    "label" to option.label,
                    "needsCheck" to option.needsCheck,
                    "checkDefId" to definition.actions[option.actionId]?.checkDef?.checkDefId,
                    "checkRef" to definition.actions[option.actionId]?.checkDef?.let { check ->
                        TrpgToolSchema.checkRef(turnId, check.checkDefId)
                    },
                )
            }
        )
    }

    private fun buildMessages(
        purpose: String,
        actionText: String,
        stateJson: String,
        publicResultJson: String?,
        existingSteps: List<TrpgTurnStepEntity>,
        receipts: List<TrpgToolReceiptView>,
        recentCommits: List<TrpgCommitEntity> = emptyList(),
        memorySummaries: List<String> = emptyList(),
        availableOptionsJson: String? = null,
    ): List<TrpgWireMessageV1> {
        val messages = mutableListOf<TrpgWireMessageV1>()
        val systemPrompt = if (purpose == TrpgRequestManifestV1.PURPOSE_PLAN) {
            "You are the TRPG planning engine. The local rules engine is authoritative. " +
                "You must call trpg_propose with the exact optionRef from AvailableOptions for the player's action. " +
                "If the chosen option needsCheck=true, also call trpg_check and copy checkDefId and checkRef exactly " +
                "from that AvailableOptions entry; never invent or abbreviate checkRef. " +
                "Never invent effects, deltas, rewards, options or hidden facts. " +
                "Call only the provided tools; after the required tool calls, reply with a short plain-text summary."
        } else {
            "You are the TRPG narrator. The public result is the only source of truth. " +
                "Do not invent or contradict facts. Reply with concise prose only."
        }
        messages += TrpgWireMessageV1.System(systemPrompt)
        val historyBlock = if (recentCommits.isEmpty()) "" else buildString {
            append("RecentCommittedTurns:\n")
            recentCommits.forEach { commit ->
                append("#").append(commit.sequence).append(" ")
                append(commit.publicResultJson ?: "{}")
                append("\n")
            }
        }
        val memoryBlock = if (memorySummaries.isEmpty()) "" else buildString {
            append("SameSaveMemory:\n")
            memorySummaries.forEach { append("- ").append(it).append("\n") }
        }
        val userContent = if (purpose == TrpgRequestManifestV1.PURPOSE_PLAN) {
            "${historyBlock}${memoryBlock}Action:\n$actionText\n\n" +
                "AvailableOptions:\n${availableOptionsJson ?: "[]"}\n\n" +
                "PublicState:\n${TrpgJson.canonicalize(stateJson)}"
        } else {
            "${historyBlock}${memoryBlock}Action:\n$actionText\n\nPublicResult:\n${publicResultJson ?: "{}"}"
        }
        messages += TrpgWireMessageV1.User(userContent)
        if (purpose == TrpgRequestManifestV1.PURPOSE_PLAN) {
            val receiptByCallKey = receipts.associateBy { it.callKey }
            val planningSteps = existingSteps
                .filter { it.status == "SEALED" && stepPurpose(it) == TrpgRequestManifestV1.PURPOSE_PLAN }
                .sortedBy { it.stepNumber }
            for (step in planningSteps) {
                val envelope = decodeEnvelope(step)
                val sortedCalls = envelope.toolCalls.sortedBy { it.slot }
                if (sortedCalls.isEmpty()) continue
                val wireCalls = sortedCalls.mapIndexed { ordinal, call ->
                    val validated = TrpgToolSchema.validate(call.name, call.argumentsJson)
                    val callKey = TrpgToolSchema.callKey(step.turnId, step.stepNumber, ordinal, validated)
                    if (callKey !in receiptByCallKey) throw TrpgRuntimeException("TOOL_RESULT_MISSING")
                    TrpgWireToolCallV1(call.id, call.name, call.argumentsJson)
                }
                messages += TrpgWireMessageV1.Assistant(
                    content = envelope.text.takeIf(String::isNotBlank),
                    toolCalls = wireCalls,
                )
                sortedCalls.forEachIndexed { ordinal, call ->
                    val validated = TrpgToolSchema.validate(call.name, call.argumentsJson)
                    val callKey = TrpgToolSchema.callKey(step.turnId, step.stepNumber, ordinal, validated)
                    val receipt = receiptByCallKey[callKey] ?: throw TrpgRuntimeException("TOOL_RESULT_MISSING")
                    val resultJson = receipt.resultJson ?: throw TrpgRuntimeException("TOOL_RESULT_MISSING")
                    messages += TrpgWireMessageV1.Tool(
                        toolCallId = call.id,
                        name = call.name,
                        content = resultJson,
                    )
                }
            }
        }
        return messages
    }

    private fun validateResponse(
        response: TrpgStrictResponseV1,
        purpose: String,
        turnId: String,
        stepNumber: Int,
    ): ResponseValidation {
        if (!response.terminalSeen) return ResponseValidation.Invalid("EOF_WITHOUT_TERMINAL")
        if (response.responseId.isBlank()) return ResponseValidation.Invalid("SCHEMA_INVALID")
        if (response.finishReason !in setOf("stop", "tool_calls")) {
            return ResponseValidation.Invalid("FINISH_REASON_REJECTED")
        }
        if (response.text.toByteArray(StandardCharsets.UTF_8).size > 32 * 1024) {
            return ResponseValidation.Invalid("RESPONSE_LIMIT")
        }
        if (purpose == TrpgRequestManifestV1.PURPOSE_NARRATE) {
            if (response.toolCalls.isNotEmpty()) {
                return ResponseValidation.Invalid("FINISH_REASON_TOOL_MISMATCH")
            }
            if (response.finishReason != "stop") {
                return ResponseValidation.Invalid("FINISH_REASON_STOP_MISMATCH")
            }
        } else {
            if (response.text.toByteArray(StandardCharsets.UTF_8).size > TrpgRuntimeLimits.MAX_PLANNING_TEXT_BYTES) {
                return ResponseValidation.Invalid("SCHEMA_INVALID")
            }
            if (response.toolCalls.isEmpty() && response.finishReason != "stop") {
                return ResponseValidation.Invalid("FINISH_REASON_STOP_MISMATCH")
            }
            if (response.toolCalls.isNotEmpty() && response.finishReason != "tool_calls") {
                return ResponseValidation.Invalid("FINISH_REASON_TOOL_MISMATCH")
            }
        }
        if (response.toolCalls.size > TrpgRuntimeLimits.MAX_TOOL_SLOTS_PER_STEP) {
            return ResponseValidation.Invalid("TOOL_SLOT_LIMIT")
        }
        val slots = mutableSetOf<Int>()
        val ids = mutableSetOf<String>()
        val sealedCalls = mutableListOf<TrpgSealedToolCallV1>()
        for (call in response.toolCalls) {
            if (call.slot !in 0 until TrpgRuntimeLimits.MAX_TOOL_SLOTS_PER_STEP || !slots.add(call.slot)) {
                return ResponseValidation.Invalid("TOOL_SLOT_LIMIT")
            }
            if (call.id.isBlank() || !ids.add(call.id)) {
                return ResponseValidation.Invalid("SCHEMA_INVALID")
            }
            if (call.name !in TrpgValidatedToolCall.ALLOWED_NAMES) {
                return ResponseValidation.Invalid("UNKNOWN_TOOL")
            }
            val validated = try {
                TrpgToolSchema.validate(call.name, call.argumentsJson)
            } catch (_: TrpgRuntimeException) {
                return ResponseValidation.Invalid("INVALID_ARGS")
            }
            sealedCalls += TrpgSealedToolCallV1(
                slot = call.slot,
                id = call.id,
                name = call.name,
                argumentsJson = validated.canonicalArgsJson,
                argumentsDigestHex = TrpgJson.sha256Hex(
                    validated.canonicalArgsJson.toByteArray(StandardCharsets.UTF_8)
                ),
            )
        }
        val usage = response.usage?.let { value ->
            if (value.promptTokens < 0 ||
                value.completionTokens < 0 ||
                value.totalTokens < 0
            ) {
                return ResponseValidation.Invalid("USAGE_INVALID")
            }
            TrpgSealedUsageV1(
                promptTokens = value.promptTokens,
                completionTokens = value.completionTokens,
                totalTokens = maxOf(
                    value.totalTokens,
                    value.promptTokens + value.completionTokens,
                ),
            )
        }
        val envelope = TrpgSealedStepEnvelopeV1(
            schemaVersion = TrpgSealedStepEnvelopeV1.SCHEMA_VERSION,
            kind = TrpgSealedStepEnvelopeV1.KIND,
            turnId = turnId,
            stepNumber = stepNumber,
            responseId = response.responseId,
            finishReason = response.finishReason,
            text = response.text,
            toolCalls = sealedCalls.sortedBy { it.slot },
            usage = usage,
            terminalSeen = true,
        )
        if (envelope.canonicalJson().toByteArray(StandardCharsets.UTF_8).size >
            TrpgRuntimeLimits.MAX_SEALED_ENVELOPE_BYTES
        ) {
            return ResponseValidation.Invalid("RESPONSE_LIMIT")
        }
        return ResponseValidation.Valid(envelope)
    }

    private suspend fun dispatchWithHeartbeat(
        lease: TrpgTurnLease,
        prepared: TrpgPreparedRequestV1,
        keyId: String,
        apiKey: String,
    ): DispatchOutcome = coroutineScope {
        val leaseLost = AtomicBoolean(false)
        val heartbeat = launch {
            while (isActive) {
                delay(TrpgRuntimeLimits.HEARTBEAT_INTERVAL_MS)
                val alive = leaseRegistry.heartbeat(lease) &&
                    repository.isEpochCurrent(lease.turnId, lease.runEpoch)
                if (!alive) {
                    leaseLost.set(true)
                    break
                }
            }
        }
        try {
            val response = generator.dispatchOnce(prepared, keyId, apiKey)
            DispatchOutcome(response = response, leaseLost = leaseLost.get())
        } finally {
            heartbeat.cancelAndJoin()
        }
    }

    private suspend fun settleUnknownBestEffort(
        lease: TrpgTurnLease,
        attempt: me.rerere.rikkahub.data.db.entity.TrpgProviderAttemptEntity,
        code: String,
    ) {
        runCatching {
            repository.settleAttempt(
                lease = lease,
                attempt = attempt,
                state = "UNKNOWN",
                usageStatus = "UNKNOWN",
                settledUnits = null,
                outputDigest = null,
                errorCode = code,
                now = time.nowEpochMs(),
            )
        }
    }

    private suspend fun markStepFailedBestEffort(
        lease: TrpgTurnLease,
        turnId: String,
        stepNumber: Int,
    ) {
        runCatching { repository.markStepFailed(lease, turnId, stepNumber, time.nowEpochMs()) }
    }

    private suspend fun failTurn(
        lease: TrpgTurnLease,
        phase: String,
        errorCode: String,
    ): TrpgTurnOutcome {
        val current = runCatching { repository.getTurn(lease.turnId) }.getOrNull()
        val sealed = sealedStepCount(lease.turnId)
        if (current == null) {
            return TrpgTurnOutcome.Failed(lease.saveId, lease.turnId, phase, errorCode, sealed)
        }
        if (current.phase == "COMMITTED") return committedOutcome(current)
        if (current.phase in TERMINAL_PHASES) {
            return TrpgTurnOutcome.Failed(
                lease.saveId,
                lease.turnId,
                current.phase,
                current.terminalCode ?: errorCode,
                sealed,
            )
        }
        val transitioned = runCatching {
            repository.transitionTurn(lease, phase, errorCode, null, time.nowEpochMs())
        }
        if (transitioned.isFailure) {
            val latest = runCatching { repository.getTurn(lease.turnId) }.getOrNull()
            return TrpgTurnOutcome.Failed(
                lease.saveId,
                lease.turnId,
                latest?.phase ?: current.phase,
                "LEASE_LOST",
                sealedStepCount(lease.turnId),
            )
        }
        return TrpgTurnOutcome.Failed(lease.saveId, lease.turnId, phase, errorCode, sealed)
    }

    private suspend fun leaseLostOutcome(lease: TrpgTurnLease): TrpgTurnOutcome {
        val current = runCatching { repository.getTurn(lease.turnId) }.getOrNull()
        return TrpgTurnOutcome.Failed(
            saveId = lease.saveId,
            turnId = lease.turnId,
            phase = current?.phase ?: "INTERRUPTED",
            errorCode = "LEASE_LOST",
            sealedStepCount = sealedStepCount(lease.turnId),
        )
    }

    private suspend fun cleanupCancelled(lease: TrpgTurnLease) {
        runCatching { repository.recoverActiveTurn(lease.saveId, time.nowEpochMs()) }
        leaseRegistry.revoke(lease.turnId)
    }

    private suspend fun committedOutcome(turn: TrpgTurnEntity): TrpgTurnOutcome.Committed {
        val commit = repository.getCommitByTurn(turn.saveId, turn.turnId)
            ?: throw TrpgRuntimeException("COMMIT_MISSING")
        val raw = commit.publicResultJson ?: throw TrpgRuntimeException("COMMIT_MISSING")
        val root = TrpgJson.parse(raw) as? JsonObject ?: throw TrpgRuntimeException("COMMIT_MISSING")
        val narrationElement = root["narration"] ?: throw TrpgRuntimeException("COMMIT_MISSING")
        val narration = TrpgNarrationEnvelopeV1.decode(TrpgJson.encode(narrationElement))
        return TrpgTurnOutcome.Committed(
            saveId = turn.saveId,
            turnId = turn.turnId,
            commitSequence = commit.sequence,
            stateHashHex = commit.afterHash.toHex(),
            publicTurnJson = raw,
            narration = narration,
        )
    }

    private suspend fun sealedStepCount(turnId: String): Int =
        runCatching { repository.getSteps(turnId).count { it.status == "SEALED" } }.getOrDefault(0)

    private fun nextStepNumber(steps: List<TrpgTurnStepEntity>): Int =
        (steps.maxOfOrNull { it.stepNumber } ?: -1) + 1

    private fun stepPurpose(step: TrpgTurnStepEntity): String? {
        val manifest = step.requestManifest?.let {
            runCatching { TrpgRequestManifestV1.decode(TrpgJson.canonicalize(it)) }.getOrNull()
        } ?: return null
        return manifest.purpose
    }

    private fun decodeEnvelope(step: TrpgTurnStepEntity): TrpgSealedStepEnvelopeV1 {
        val raw = step.sealedEnvelope ?: throw TrpgRuntimeException("SEALED_ENVELOPE_MISSING")
        return TrpgSealedStepEnvelopeV1.decode(TrpgJson.canonicalize(raw))
    }

    private fun wireMessageCanonicalJson(message: TrpgWireMessageV1): String = when (message) {
        is TrpgWireMessageV1.System -> TrpgJson.encode(
            mapOf("role" to "system", "content" to message.content)
        )
        is TrpgWireMessageV1.User -> TrpgJson.encode(
            mapOf("role" to "user", "content" to message.content)
        )
        is TrpgWireMessageV1.Assistant -> TrpgJson.encode(
            mapOf(
                "role" to "assistant",
                "content" to message.content,
                "toolCalls" to message.toolCalls.map {
                    mapOf("id" to it.id, "name" to it.name, "arguments" to it.arguments)
                },
            )
        )
        is TrpgWireMessageV1.Tool -> TrpgJson.encode(
            mapOf(
                "role" to "tool",
                "toolCallId" to message.toolCallId,
                "name" to message.name,
                "content" to message.content,
            )
        )
    }

    private fun isRetryableProviderCode(code: String): Boolean {
        if (code == "TRANSPORT_FAILED" || code == "HTTP_401" || code == "HTTP_403" || code == "HTTP_429") {
            return true
        }
        val http = code.removePrefix("HTTP_").toIntOrNull() ?: return false
        return code.startsWith("HTTP_") && http in 500..599
    }

    private fun phaseForCode(code: String): String = when {
        code == "STATE_LIMIT" -> "STATE_LIMIT"
        code == "ROUTE_DRIFT" || code.startsWith("ROUTE_") || code == "MODEL_UNAVAILABLE" -> "ROUTE_DRIFT"
        code in setOf(
            "FAILED_RULE",
            "TOOL_LIMIT_REACHED",
            "TOOL_OUTPUT_BATCH_LIMIT",
            "CALL_CONFLICT",
            "REPLAY_DRIFT",
            "LIMIT_REACHED",
        ) -> "FAILED_RULE"
        code in setOf("CONFLICT", "COMMIT_CONFLICT", "IDEMPOTENCY_CONFLICT") -> "CONFLICT"
        code in setOf(
            "ATTEMPT_LIMIT_REACHED",
            "STEP_ATTEMPT_LIMIT_REACHED",
            "TURN_TOKEN_BUDGET",
            "CONTEXT_BUDGET_EXCEEDED",
            "RESERVATION_EXCEEDED",
        ) -> "RETRYABLE_FAILED"
        else -> "FAILED_PROTOCOL"
    }

    private data class StepExecutionResult(
        val sealedStep: TrpgTurnStepEntity,
        val envelope: TrpgSealedStepEnvelopeV1,
        val usageOverrun: Boolean,
    )

    private data class CanonicalPlan(
        val plan: TrpgWorldPlanV1,
        val canonicalStateJson: String,
        val canonicalPatchJson: String?,
        val canonicalPublicResultJson: String,
    )

    private data class DispatchOutcome(
        val response: TrpgStrictResponseV1,
        val leaseLost: Boolean,
    )

    private sealed interface ResponseValidation {
        data class Valid(val envelope: TrpgSealedStepEnvelopeV1) : ResponseValidation
        data class Invalid(val code: String) : ResponseValidation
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
