package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.db.entity.TrpgSaveEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryRevisionEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnEntity
import me.rerere.rikkahub.data.trpg.domain.CanonicalJson
import me.rerere.rikkahub.data.trpg.domain.CheckRequestV1
import me.rerere.rikkahub.data.trpg.domain.ProjectionV1
import me.rerere.rikkahub.data.trpg.domain.RollReceiptV1
import me.rerere.rikkahub.data.trpg.domain.SaveStateV1
import me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1
import me.rerere.rikkahub.data.trpg.domain.TrpgCheckRules
import me.rerere.rikkahub.data.trpg.rules.ReducerResult
import me.rerere.rikkahub.data.trpg.rules.TrpgWorldReducer as DomainWorldReducer
import me.rerere.rikkahub.data.trpg.repository.TrpgRuntimeRepository
import java.security.SecureRandom
import java.nio.charset.StandardCharsets

private val trpgDomainJson = Json {
    ignoreUnknownKeys = false
    isLenient = false
    encodeDefaults = true
    explicitNulls = true
}

private data class TrpgDomainContext(
    val save: TrpgSaveEntity,
    val state: SaveStateV1,
    val projection: ProjectionV1,
    val story: StoryDefinitionV1,
)

private suspend fun loadTrpgDomainContext(
    repository: TrpgRuntimeRepository,
    save: TrpgSaveEntity,
): TrpgDomainContext {
    val row = repository.getStoryRevision(save.storyCardId, save.storyRevision)
        ?: throw TrpgRuntimeException("STORY_REVISION_NOT_FOUND")
    return loadTrpgDomainContext(save, row)
}

private fun loadTrpgDomainContext(
    save: TrpgSaveEntity,
    row: TrpgStoryRevisionEntity,
): TrpgDomainContext {
    val story = runCatching { trpgDomainJson.decodeFromString<StoryDefinitionV1>(row.definitionJson) }
        .getOrElse { throw TrpgRuntimeException("STORY_DEFINITION_INVALID") }
    val canonicalDefinition = runCatching { CanonicalJson.encode(story) }
        .getOrElse { throw TrpgRuntimeException("STORY_DEFINITION_INVALID") }
    val definitionHash = TrpgJson.sha256(canonicalDefinition.toByteArray(StandardCharsets.UTF_8))
    if (!definitionHash.contentEquals(row.definitionHash)) throw TrpgRuntimeException("STORY_HASH_MISMATCH")
    if (story.storyCardId != save.storyCardId ||
        story.rulesetId != row.rulesetId ||
        story.rulesetVersion != row.rulesetVersion ||
        story.formulaVersion != row.formulaVersion
    ) {
        throw TrpgRuntimeException("STORY_VERSION_MISMATCH")
    }
    runCatching { story.requireValid() }.getOrElse { throw TrpgRuntimeException("STORY_DEFINITION_INVALID") }
    val state = decodeDomainValue<SaveStateV1>(save.stateJson, "STATE_INVALID")
    val projection = decodeDomainValue<ProjectionV1>(save.activeProjectionJson, "PROJECTION_INVALID")
    runCatching { state.requireValid(); projection.requireValid() }
        .getOrElse { throw TrpgRuntimeException("STATE_INVALID") }
    if (projection.storyCardId != save.storyCardId ||
        projection.storyRevision != save.storyRevision ||
        projection.pcId != save.pcId ||
        projection.pcRevision != save.pcRevision
    ) {
        throw TrpgRuntimeException("PROJECTION_MISMATCH")
    }
    return TrpgDomainContext(save, state, projection, story)
}

private inline fun <reified T> decodeDomainValue(value: String, code: String): T =
    runCatching { trpgDomainJson.decodeFromString<T>(value) }
        .getOrElse { throw TrpgRuntimeException(code) }

class TrpgNativeToolHost(
    private val repository: TrpgRuntimeRepository,
    private val random: SecureRandom = SecureRandom(),
) : TrpgToolHost {
    override suspend fun read(
        call: TrpgValidatedToolCall.Read,
        context: TrpgToolCallContext,
    ): TrpgToolResult {
        val state = decodeDomainValue<SaveStateV1>(context.publicStateJson, "STATE_INVALID")
        val save = repository.getSave(context.saveId) ?: return failed("SAVE_NOT_FOUND")
        val domain = loadTrpgDomainContext(repository, save)
        if (save.headSeq != context.baseSeq || TrpgDigests.stateHash(save.stateJson).toHex() != context.baseHashHex) {
            return failed("STATE_DRIFT")
        }
        val value = when (call.section) {
            "SCENE" -> mapOf(
                "locationId" to state.locationId,
                "locationName" to domain.story.locations[state.locationId].orEmpty(),
                "activeChapterId" to state.activeChapterId,
                "chapterTitle" to domain.story.chapters.firstOrNull { it.chapterId == state.activeChapterId }?.title,
                "publicLore" to domain.story.publicLore,
                "state" to TrpgPublicStateView.project(context.publicStateJson),
            )
            "AVAILABLE_ACTIONS" -> mapOf(
                "actions" to DomainWorldReducer(domain.story).availableOptions(state)
                    .filter { it.isAvailable }
                    .map { option -> mapOf("optionId" to option.optionId, "actionId" to option.actionId, "label" to option.label, "needsCheck" to option.needsCheck) },
            )
            "PENDING_CHECKS" -> mapOf(
                "checks" to domain.story.actions.values
                    .filter { action -> action.fromLocationId == null || action.fromLocationId == state.locationId }
                    .mapNotNull { action -> action.checkDef?.let { mapOf("actionId" to action.actionId, "checkDefId" to it.checkDefId) } },
            )
            else -> return failed("SECTION_UNAVAILABLE")
        }
        return TrpgToolResult(true, mapOf("section" to call.section, "data" to value))
    }

    override suspend fun propose(
        call: TrpgValidatedToolCall.Propose,
        context: TrpgToolCallContext,
    ): TrpgToolResult {
        val save = repository.getSave(context.saveId) ?: return failed("SAVE_NOT_FOUND")
        val domain = loadTrpgDomainContext(repository, save)
        val options = DomainWorldReducer(domain.story).availableOptions(domain.state)
        val option = options.firstOrNull {
            it.isAvailable && (it.optionId == call.optionRef || it.actionId == call.optionRef)
        } ?: return failed("OPTION_UNAVAILABLE")
        return TrpgToolResult(
            true,
            mapOf(
                "optionRef" to option.optionId,
                "actionId" to option.actionId,
                "needsCheck" to option.needsCheck,
            ),
        )
    }

    override suspend fun check(
        call: TrpgValidatedToolCall.Check,
        context: TrpgToolCallContext,
    ): TrpgToolResult {
        val save = repository.getSave(context.saveId) ?: return failed("SAVE_NOT_FOUND")
        val domain = loadTrpgDomainContext(repository, save)
        val action = domain.story.actions.values.firstOrNull { it.checkDef?.checkDefId == call.checkDefId }
            ?: return failed("CHECK_UNAVAILABLE")
        val checkDef = action.checkDef ?: return failed("CHECK_UNAVAILABLE")
        if (checkDef.targetId != call.targetId && call.targetId != null) return failed("TARGET_MISMATCH")
        if (action.fromLocationId != null && action.fromLocationId != domain.state.locationId) {
            return failed("CHECK_UNAVAILABLE")
        }
        val receipt = try {
            TrpgCheckRules.resolve(
                request = CheckRequestV1(
                    checkDef = checkDef,
                    attributes = domain.projection.attributes,
                    skillRanks = domain.projection.skillRanks,
                    storyRankCap = domain.projection.storyRankCap,
                ),
                rawFace = random.nextInt(20) + 1,
                checkRef = TrpgToolSchema.checkRef(context.turnId, call.checkDefId),
            )
        } catch (_: IllegalArgumentException) {
            return failed("CHECK_INVALID")
        }
        return TrpgToolResult(
            true,
            mapOf(
                "requestedCheckRef" to call.checkRef,
                "checkRef" to receipt.checkRef,
                "checkDefId" to call.checkDefId,
                "receipt" to receipt.canonicalValue(),
            ),
        )
    }

    private fun failed(code: String): TrpgToolResult =
        TrpgToolResult(false, mapOf("code" to code, "retryable" to false))
}

class TrpgNativeWorldReducer(
    private val repository: TrpgRuntimeRepository,
) : TrpgWorldReducer {
    override suspend fun reduce(input: TrpgReduceInput): TrpgWorldPlanV1 {
        if (!TrpgDigests.stateHash(input.baseStateJson).contentEquals(input.turn.baseHash) ||
            input.baseSeq != input.turn.baseSeq ||
            input.save.headSeq != input.turn.baseSeq
        ) {
            throw TrpgRuntimeException("BASE_STATE_MISMATCH")
        }
        val domain = loadTrpgDomainContext(repository, input.save)
        val proposal = input.toolReceipts.singleOrNull { it.toolName == TrpgValidatedToolCall.TOOL_PROPOSE }
            ?: throw TrpgRuntimeException("PROPOSAL_REQUIRED")
        if (proposal.status != "SUCCEEDED") throw TrpgRuntimeException("PROPOSAL_FAILED")
        val proposalPayload = TrpgJson.parse(proposal.resultJson ?: "{}") as? JsonObject
            ?: throw TrpgRuntimeException("PROPOSAL_INVALID")
        val actionId = proposalPayload["actionId"]?.jsonPrimitive?.content
            ?: throw TrpgRuntimeException("PROPOSAL_INVALID")
        val action = domain.story.actions[actionId] ?: throw TrpgRuntimeException("OPTION_UNAVAILABLE")
        val checkResults = input.toolReceipts
            .filter { it.toolName == TrpgValidatedToolCall.TOOL_CHECK }
        val rollReceipts = checkResults
            .map { receipt ->
                if (receipt.status != "SUCCEEDED") throw TrpgRuntimeException("CHECK_FAILED")
                val payload = TrpgJson.parse(receipt.resultJson ?: "{}") as? JsonObject
                    ?: throw TrpgRuntimeException("CHECK_INVALID")
                val checkDefId = payload["checkDefId"]?.jsonPrimitive?.content
                    ?: throw TrpgRuntimeException("CHECK_INVALID")
                if (action.checkDef?.checkDefId != checkDefId) throw TrpgRuntimeException("CHECK_UNEXPECTED")
                if (payload["checkRef"]?.jsonPrimitive?.content != TrpgToolSchema.checkRef(input.turn.turnId, checkDefId)) {
                    throw TrpgRuntimeException("CHECK_REF_INVALID")
                }
                val roll = payload["receipt"] ?: throw TrpgRuntimeException("CHECK_INVALID")
                val decoded = runCatching { trpgDomainJson.decodeFromJsonElement(RollReceiptV1.serializer(), roll) }
                    .getOrElse { throw TrpgRuntimeException("CHECK_INVALID") }
                if (decoded.checkRef != payload["checkRef"]?.jsonPrimitive?.content) throw TrpgRuntimeException("CHECK_REF_INVALID")
                checkDefId to decoded
            }
            .toMap()
        if (checkResults.size != rollReceipts.size) throw TrpgRuntimeException("CALL_CONFLICT")
        if (rollReceipts.size > 1) throw TrpgRuntimeException("CALL_CONFLICT")
        if (action.checkDef != null && action.checkDef.checkDefId !in rollReceipts) {
            throw TrpgRuntimeException("CHECK_REQUIRED")
        }
        val result = DomainWorldReducer(domain.story).advance(
            baseState = domain.state,
            baseSeq = input.baseSeq,
            baseHash = input.baseHashHex,
            projection = domain.projection,
            action = action,
            receipts = rollReceipts,
        )
        val applied = result as? ReducerResult.Applied
            ?: throw TrpgRuntimeException((result as ReducerResult.Rejected).code)
        val plan = applied.plan
        val stateJson = CanonicalJson.encode(plan.afterState)
        val publicResult = CanonicalJson.encode(
            mapOf(
                "schemaVersion" to 1,
                "kind" to "public-result",
                "saveId" to input.save.saveId,
                "playNo" to plan.playNo,
                "actionId" to action.actionId,
                "actionText" to input.actionText,
                "degree" to plan.resolvedAction.checkReceipt?.degree?.name,
                "roll" to plan.resolvedAction.checkReceipt?.canonicalValue(),
                "changes" to plan.changes.map { mapOf("resource" to it.resource.name, "before" to it.before, "after" to it.after) },
                "triggeredEvents" to plan.triggeredEvents,
                "closedChapter" to plan.closedChapter,
                "openedChapter" to plan.openedChapter,
                "endingId" to plan.endingId,
                "publicFacts" to plan.publicFacts,
                "afterHash" to plan.afterHash,
                "awardCandidates" to plan.awardCandidates.map {
                    mapOf("rewardUnit" to it.rewardUnit, "baseUnits" to it.baseUnits, "outcome" to it.outcome.name, "sourceChapterId" to it.sourceChapterId)
                },
            ),
        )
        return TrpgWorldPlanV1(
            baseSeq = plan.baseSeq,
            baseHashHex = plan.baseHash,
            resolvedAction = "${action.actionId}: ${input.actionText}",
            orderedEffects = plan.changes.map { "${it.resource}:${it.before}->${it.after}" } + plan.publicFacts,
            rollRefs = plan.resolvedAction.checkReceipt?.let { listOf(it.checkRef) }.orEmpty(),
            processedEvents = plan.triggeredEvents,
            chapterTransitions = listOfNotNull(plan.closedChapter?.let { "closed:$it" }, plan.openedChapter?.let { "opened:$it" }),
            ending = plan.endingId,
            afterStateJson = stateJson,
            statePatchJson = CanonicalJson.encode(
                mapOf(
                    "schemaVersion" to 1,
                    "kind" to "state-patch",
                    "baseSeq" to plan.baseSeq,
                    "afterHash" to plan.afterHash,
                    "changes" to plan.changes.map { mapOf("resource" to it.resource.name, "before" to it.before, "after" to it.after) },
                    "locationId" to plan.afterState.locationId,
                    "activeChapterId" to plan.afterState.activeChapterId,
                ),
            ),
            publicResultJson = publicResult,
        )
    }

    override fun publicResult(plan: TrpgWorldPlanV1, receipts: List<TrpgToolReceiptView>): String = plan.publicResultJson

    override fun fallbackNarrationTemplate(plan: TrpgWorldPlanV1): TrpgNarrationTemplate =
        TrpgNarrationTemplate("local-fallback-v1", "行动：{{action}}\n\n规则结果：{{facts}}")
}
