package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.trpg.repository.TrpgContentRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgRuntimeRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgSaveSummary
import me.rerere.rikkahub.data.trpg.rules.TrpgWorldReducer as DomainWorldReducer
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid

data class TrpgGameUiState(
    val saveId: String? = null,
    val save: TrpgSaveSummary? = null,
    val options: List<me.rerere.rikkahub.data.trpg.rules.PublicOption> = emptyList(),
    val turns: List<me.rerere.rikkahub.data.trpg.repository.TrpgCommittedTurnView> = emptyList(),
    val phase: String = "Loading",
    val generating: Boolean = false,
    val errorCode: String? = null,
    val lastNarration: String? = null,
    val lastRollSummary: String? = null,
    val pendingActionLabel: String? = null,
    val isTerminal: Boolean = false,
    val activeTurnId: String? = null,
    val activeTurnPhase: String? = null,
    val hasOlderTurns: Boolean = false,
    val loadingOlderTurns: Boolean = false,
)

data class TrpgModelCandidate(
    val id: String,
    val label: String,
    val providerLabel: String,
)

/**
 * Coordinates one TRPG save's play loop: route resolution, turn submission, authoritative world
 * reduction, commit, reward ledger and visible transcript. No ChatService/AgentLoop is involved.
 */
class TrpgGameCoordinator(
    private val runtimeRepository: TrpgRuntimeRepository,
    private val contentRepository: TrpgContentRepository,
    private val turnService: TrpgTurnService,
) {
    private val _states = MutableStateFlow<Map<String, TrpgGameUiState>>(emptyMap())
    val states: StateFlow<Map<String, TrpgGameUiState>> = _states.asStateFlow()
    private val runnerIds = ConcurrentHashMap<String, String>()
    private val runTokens = ConcurrentHashMap<String, Long>()
    private val tokenSeq = java.util.concurrent.atomic.AtomicLong(0L)

    fun stateOf(saveId: String): TrpgGameUiState =
        _states.value[saveId] ?: TrpgGameUiState(saveId = saveId)

    private fun update(saveId: String, transform: (TrpgGameUiState) -> TrpgGameUiState) {
        _states.value = _states.value + (saveId to transform(stateOf(saveId)))
    }

    private fun nextRunToken(saveId: String): Long {
        val token = tokenSeq.incrementAndGet()
        runTokens[saveId] = token
        return token
    }

    private fun isCurrentRun(saveId: String, token: Long): Boolean = runTokens[saveId] == token

    suspend fun refresh(saveId: String): TrpgSaveSummary? {
        val summary = contentRepository.getSave(saveId)
        if (summary == null) {
            update(saveId) { it.copy(saveId = saveId, phase = "Error", errorCode = "SAVE_NOT_FOUND") }
            return null
        }
        runCatching { contentRepository.reconcileRewards(saveId) }
        val definition = summary.definition
        val state = runCatching { decodeState(summary.save.stateJson) }.getOrNull()
        val options = if (definition != null && state != null) {
            runCatching { DomainWorldReducer(definition).availableOptions(state) }
                .getOrDefault(emptyList()).filter { it.isAvailable }
        } else emptyList()
        val turns = contentRepository.listCommittedTurns(saveId)
        val hasOlder = turns.isNotEmpty() && contentRepository.hasOlderPlayTurns(saveId, turns.first().sequence)
        val activeTurn = runtimeRepository.getActiveTurn(saveId)
        update(saveId) {
            it.copy(
                saveId = saveId,
                save = summary,
                options = options,
                turns = turns,
                phase = if (state?.terminal != null) "Committed" else "Ready",
                errorCode = null,
                generating = false,
                isTerminal = state?.terminal != null,
                activeTurnId = activeTurn?.turnId,
                activeTurnPhase = activeTurn?.phase,
                hasOlderTurns = hasOlder,
            )
        }
        return summary
    }

    suspend fun loadOlderTurns(saveId: String) {
        if (stateOf(saveId).loadingOlderTurns) return
        val current = stateOf(saveId).turns
        val oldestSeq = current.firstOrNull()?.sequence ?: return
        update(saveId) { it.copy(loadingOlderTurns = true) }
        try {
            if (!contentRepository.hasOlderPlayTurns(saveId, oldestSeq)) {
                update(saveId) { it.copy(hasOlderTurns = false, loadingOlderTurns = false) }
                return
            }
            val older = contentRepository.listCommittedTurns(saveId, 200, beforeSeq = oldestSeq)
            val olderHasMore = older.isNotEmpty() && contentRepository.hasOlderPlayTurns(saveId, older.first().sequence)
            update(saveId) {
                it.copy(
                    turns = (older + it.turns).distinctBy { turn -> turn.sequence },
                    hasOlderTurns = olderHasMore,
                    loadingOlderTurns = false,
                )
            }
        } catch (e: Throwable) {
            update(saveId) { it.copy(loadingOlderTurns = false) }
            throw e
        }
    }

    suspend fun resumeOrRecover(saveId: String): TrpgRecoverySnapshot {
        val snapshot = turnService.recoverInterrupted(saveId)
        refresh(saveId)
        return snapshot
    }

    suspend fun submitChoice(
        saveId: String,
        optionId: String,
        settings: Settings,
        selectedModelId: String? = null,
        customText: String? = null,
    ): TrpgTurnOutcome {
        val summary = contentRepository.getSave(saveId)
            ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        val definition = summary.definition ?: throw TrpgRuntimeException("STORY_DEFINITION_INVALID")
        val options = DomainWorldReducer(definition).availableOptions(decodeState(summary.save.stateJson))
        val option = options.singleOrNull { it.isAvailable && it.optionId == optionId }
            ?: throw TrpgRuntimeException("OPTION_UNAVAILABLE")
        if (!customText.isNullOrBlank() && options.matchPlayerInput(customText) != option) {
            throw TrpgRuntimeException("OPTION_UNAVAILABLE")
        }
        val route = resolveRoute(settings, selectedModelId)
        val label = customText?.takeIf { it.isNotBlank() } ?: option.label
        // Each user submission is a fresh intent. Reusing the story's option id here would
        // collide with a previous terminal turn for that same option and replay its old error.
        val submissionActionId = "ui_" + Uuid.random().toString().take(24)
        val runToken = nextRunToken(saveId)
        update(saveId) {
            it.copy(
                phase = "Generating",
                generating = true,
                pendingActionLabel = label,
                errorCode = null,
                lastNarration = null,
                lastRollSummary = null,
            )
        }
        return try {
            val submitted = turnService.submitAction(
                TrpgSubmitActionRequest(
                    saveId = saveId,
                    actionId = submissionActionId,
                    actionText = label,
                    selectionJson = option.selectionJson(),
                    route = route,
                )
            )
            val outcome = turnService.runTurn(
                TrpgRunTurnRequest(
                    saveId = saveId,
                    turnId = submitted.turn.turnId,
                    route = route,
                    runnerId = runnerIds.getOrPut(saveId) { "trpg-ui-" + Uuid.random().toString() },
                )
            )
            if (isCurrentRun(saveId, runToken)) handleOutcome(saveId, outcome, runToken) else outcome
        } catch (e: CancellationException) {
            throw e
        } catch (throwable: Throwable) {
            if (isCurrentRun(saveId, runToken)) {
                refresh(saveId)
                val code = (throwable as? TrpgRuntimeException)?.code ?: "RUNTIME_ERROR"
                update(saveId) { it.copy(phase = "Error", generating = false, errorCode = code) }
            }
            throw throwable
        }
    }

    suspend fun continueActiveTurn(
        saveId: String,
        settings: Settings,
        selectedModelId: String? = null,
    ): TrpgTurnOutcome {
        val active = runtimeRepository.getActiveTurn(saveId)
            ?: throw TrpgRuntimeException("NO_ACTIVE_TURN")
        val route = resolveRoute(settings, selectedModelId)
        val draftText = runtimeRepository.getLatestDraft(saveId)?.text
        val runToken = nextRunToken(saveId)
        update(saveId) {
            it.copy(
                phase = "Generating",
                generating = true,
                errorCode = null,
                pendingActionLabel = draftText,
            )
        }
        return try {
            val outcome = turnService.runTurn(
                TrpgRunTurnRequest(
                    saveId = saveId,
                    turnId = active.turnId,
                    route = route,
                    runnerId = runnerIds.getOrPut(saveId) { "trpg-ui-" + Uuid.random().toString() },
                )
            )
            if (isCurrentRun(saveId, runToken)) handleOutcome(saveId, outcome, runToken) else outcome
        } catch (e: CancellationException) {
            throw e
        } catch (throwable: Throwable) {
            if (isCurrentRun(saveId, runToken)) {
                refresh(saveId)
                val code = (throwable as? TrpgRuntimeException)?.code ?: "RUNTIME_ERROR"
                update(saveId) { it.copy(phase = "Error", generating = false, errorCode = code) }
            }
            throw throwable
        }
    }

    private suspend fun handleOutcome(saveId: String, outcome: TrpgTurnOutcome, runToken: Long): TrpgTurnOutcome {
        if (!isCurrentRun(saveId, runToken)) return outcome
        if (outcome is TrpgTurnOutcome.Committed) {
            runCatching { contentRepository.reconcileRewards(saveId) }
            refresh(saveId)
            if (!isCurrentRun(saveId, runToken)) return outcome
            update(saveId) {
                it.copy(
                    phase = "Committed",
                    generating = false,
                    lastNarration = outcome.narration.body,
                    lastRollSummary = extractRollSummary(outcome.publicTurnJson),
                    errorCode = null,
                    pendingActionLabel = null,
                )
            }
        } else if (outcome is TrpgTurnOutcome.Failed) {
            refresh(saveId)
            if (!isCurrentRun(saveId, runToken)) return outcome
            update(saveId) {
                it.copy(phase = "Error", generating = false, errorCode = outcome.errorCode)
            }
        }
        return outcome
    }

    suspend fun cancelTurn(saveId: String) {
        nextRunToken(saveId)
        val turn = runtimeRepository.getActiveTurn(saveId)
        if (turn != null) turnService.cancelTurn(saveId, turn.turnId)
        refresh(saveId)
        update(saveId) {
            it.copy(phase = "Ready", generating = false, errorCode = null, pendingActionLabel = null)
        }
    }

    suspend fun forkSave(saveId: String): String {
        val save = runtimeRepository.getSave(saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        val newId = "save-" + Uuid.random().toString().take(8)
        val opId = "fork:" + Uuid.random().toString()
        val inputHash = TrpgDigests.forkInputHash(saveId, save.headSeq, opId)
        turnService.forkSave(
            me.rerere.rikkahub.data.trpg.repository.TrpgForkSaveCommand(
                parentSaveId = saveId,
                newSaveId = newId,
                forkFromSeq = save.headSeq,
                forkOpId = opId,
                forkInputHash = inputHash,
                now = System.currentTimeMillis(),
            )
        )
        refresh(newId)
        return newId
    }

    suspend fun addMemoryNote(saveId: String, text: String) {
        val save = runtimeRepository.getSave(saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        contentRepository.addMemory(saveId, save.headSeq, text)
    }

    private fun resolveRoute(settings: Settings, selectedModelId: String?): TrpgResolvedRoute {
        val explicit = selectedModelId?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { Uuid.parse(raw) }.getOrNull()
        }
        val modelId = explicit ?: findDefaultChatModelId(settings)
        if (modelId == null) throw TrpgRuntimeException("MODEL_UNAVAILABLE")
        return TrpgRouteResolver.resolve(settings, modelId, System.currentTimeMillis())
    }

    private fun findDefaultChatModelId(settings: Settings): Uuid? {
        return settings.providers.flatMap { provider ->
            provider.models.filter { it.type == me.rerere.ai.provider.ModelType.CHAT }.map { it.id }
        }.firstOrNull { it == settings.chatModelId }
            ?: settings.providers.firstNotNullOfOrNull { provider ->
                provider.takeIf { it.enabled }?.models?.firstOrNull { it.type == me.rerere.ai.provider.ModelType.CHAT }?.id
            }
    }

    private fun extractRollSummary(publicTurnJson: String): String? {
        val root = runCatching { TrpgJson.parse(publicTurnJson) as? JsonObject }.getOrNull() ?: return null
        val publicResult = root["publicResult"] as? JsonObject ?: return null
        fun text(obj: JsonObject, key: String): String? {
            val value = obj[key] ?: return null
            if (value is kotlinx.serialization.json.JsonNull) return null
            return (value as? JsonPrimitive)?.content
        }
        val degree = text(publicResult, "degree")
        val roll = publicResult["roll"] as? JsonObject ?: return degree
        val face = text(roll, "rawFace")
        val total = text(roll, "total")
        val dc = text(roll, "dc")
        return buildString {
            if (degree != null) append(degree)
            if (face != null && total != null && dc != null) {
                append(" · d20=").append(face).append(" 总值=").append(total).append(" DC=").append(dc)
            }
        }.takeIf { it.isNotBlank() }
    }

    private fun decodeState(json: String): me.rerere.rikkahub.data.trpg.domain.SaveStateV1 =
        kotlinx.serialization.json.Json {
            ignoreUnknownKeys = false
            isLenient = false
            encodeDefaults = true
            explicitNulls = true
        }.decodeFromString(me.rerere.rikkahub.data.trpg.domain.SaveStateV1.serializer(), json)
}
