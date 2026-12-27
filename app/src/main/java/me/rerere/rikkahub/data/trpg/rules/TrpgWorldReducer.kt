package me.rerere.rikkahub.data.trpg.rules

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.trpg.domain.*

@Serializable
data class ResolvedActionV1(
    val actionId: String,
    val optionId: String? = null,
    val text: String = "",
    val checkReceipt: RollReceiptV1? = null,
) {
    val checkSucceeded: Boolean? get() = when (checkReceipt?.degree) {
        CheckDegree.CRITICAL_SUCCESS, CheckDegree.EXCEPTIONAL_SUCCESS, CheckDegree.SUCCESS -> true
        CheckDegree.FAILURE, CheckDegree.MAJOR_FAILURE, CheckDegree.CRITICAL_FAILURE -> false
        null -> null
    }
}

@Serializable
data class PublicResourceChange(
    val resource: ResourceKind,
    val before: Int,
    val after: Int,
)

@Serializable
data class PublicStateView(
    val saveId: String,
    val playNo: Int,
    val locationId: String,
    val activeChapterId: String?,
    val hp: Int,
    val mp: Int,
    val san: Int,
    val maxHp: Int,
    val maxMp: Int,
    val maxSan: Int,
    val attributes: Attributes,
    val skillRanks: Map<String, Int>,
    val inventory: List<InventoryStack>,
    val equipment: List<EquipmentInstance>,
    val quests: List<QuestState>,
    val clues: List<ClueState>,
    val npcs: List<NpcState>,
    val flags: Map<String, Boolean>,
    val statuses: List<ActiveStatus>,
    val chapterStatus: Map<String, ChapterOutcome>,
    val endingId: String?,
    val options: List<PublicOption>,
)

@Serializable
data class PublicOption(
    val optionId: String,
    val actionId: String,
    val label: String,
    val needsCheck: Boolean,
    val isAvailable: Boolean,
)

@Serializable
data class AwardCandidateV1(
    val rewardUnit: String,
    val baseUnits: Int,
    val outcome: ChapterOutcome,
    val sourceChapterId: String? = null,
)

@Serializable
data class WorldPlanV1(
    val baseSeq: Int,
    val baseHash: String,
    val playNo: Int,
    val resolvedAction: ResolvedActionV1,
    val before: SaveStateV1,
    val afterState: SaveStateV1,
    val afterHash: String,
    val changes: List<PublicResourceChange>,
    val triggeredEvents: List<String>,
    val closedChapter: String?,
    val openedChapter: String?,
    val endingId: String?,
    val awardCandidates: List<AwardCandidateV1>,
    val publicFacts: List<String>,
    val statePatch: Map<String, Int> = emptyMap(),
)

@Serializable
data class PublicResultV1(
    val saveId: String,
    val playNo: Int,
    val actionId: String,
    val actionText: String,
    val degree: CheckDegree?,
    val roll: RollReceiptV1?,
    val changes: List<PublicResourceChange>,
    val triggeredEvents: List<String>,
    val closedChapter: String?,
    val openedChapter: String?,
    val endingId: String?,
    val publicFacts: List<String>,
    val afterHash: String,
    val awardCandidates: List<AwardCandidateV1>,
)

sealed interface ReducerResult {
    data class Applied(val plan: WorldPlanV1) : ReducerResult
    data class Rejected(val code: String, val message: String) : ReducerResult
}
class TrpgWorldReducer(
    private val story: StoryDefinitionV1,
    private val registry: TrpgRegistry = TrpgRegistry.standard,
) {
    init {
        story.requireValid(forPlayback = true)
    }

    private val gates = story.actionGates()
    // A legacy implicit ID can overlap an explicit one at a different location.
    private val sharedIds = story.actions.values.groupingBy { it.optionId ?: it.actionId }
        .eachCount().filterValues { it > 1 }.keys

    fun initialState(projection: ProjectionV1): SaveStateV1 {
        val firstChapter = story.chapters.firstOrNull { it.chapterId == story.initialChapterId }
            ?: error("initial chapter missing")
        val state = SaveStateV1(
            hp = projection.maxHp,
            mp = projection.maxMp,
            san = projection.maxSan,
            locationId = story.initialLocationId,
            activeChapterId = story.initialChapterId,
            chapterOutcomes = listOf(
                ChapterOutcomeState(firstChapter.chapterId, ChapterOutcome.ACTIVE, 0),
            ),
            nextInstanceNo = 1,
        )
        state.requireValid()
        return state
    }

    fun availableOptions(state: SaveStateV1): List<PublicOption> {
        if (state.terminal != null) return emptyList()
        return story.actions.values.map { action ->
            PublicOption(
                optionId = action.optionId ?: action.actionId,
                actionId = action.actionId,
                label = action.text ?: action.actionId,
                needsCheck = action.checkDef != null,
                isAvailable = isAvailable(state, action),
            )
        }
    }

    private fun isAvailable(state: SaveStateV1, action: ActionIntentV1): Boolean {
        if (!passesGates(state, action)) return false
        val id = action.optionId ?: action.actionId
        // Use the same ambiguity check for the picker, resumed turns and direct advancement.
        return id !in sharedIds || story.actions.values.none { other ->
            other.actionId != action.actionId && (other.optionId ?: other.actionId) == id &&
                passesGates(state, other)
        }
    }

    private fun passesGates(state: SaveStateV1, action: ActionIntentV1): Boolean {
        if (state.terminal != null || state.locationId !in story.locations) return false
        val chapterId = state.activeChapterId ?: return false
        if (story.chapters.none { it.chapterId == chapterId } ||
            state.chapterOutcomes.singleOrNull { it.outcome == ChapterOutcome.ACTIVE }?.chapterId != chapterId
        ) return false
        val gate = gates[action.actionId]
        if (gate?.chapterId != null && gate.chapterId != chapterId) return false
        if (gate?.condition?.matches(state) == false) return false
        if (action.fromLocationId != null && action.fromLocationId != state.locationId) return false
        if (action.toLocationId != null && !isNeighbor(state.locationId, action.toLocationId)) return false
        var location = state.locationId
        var hasSignal = false
        var matchesChapter = false
        for (effect in action.effects) {
            when (effect.op) {
                TypedEffectOp.CHAPTER_SIGNAL -> {
                    hasSignal = true
                    if (effect.chapterId == chapterId) matchesChapter = true
                }
                TypedEffectOp.MOVE -> {
                    val target = effect.locationId ?: return false
                    if (target !in story.locations || !isNeighbor(location, target)) return false
                    location = target
                }
                else -> Unit
            }
        }
        // applyEffect already ignores signals for other chapters.
        return !hasSignal || matchesChapter
    }

    private fun isNeighbor(from: String, to: String): Boolean {
        if (from == to) return true
        return story.actions.values.any { action ->
            action.toLocationId != null &&
                ((action.fromLocationId == from && action.toLocationId == to) ||
                    (action.fromLocationId == to && action.toLocationId == from))
        }
    }

    fun advance(
        baseState: SaveStateV1,
        baseSeq: Int,
        baseHash: String,
        projection: ProjectionV1,
        action: ActionIntentV1,
        receipts: Map<String, RollReceiptV1> = emptyMap(),
    ): ReducerResult {
        if (baseState.terminal != null) return ReducerResult.Rejected("FAILED_RULE", "STORY_ENDED")
        return runCatching {
            baseState.requireValid()
            projection.requireValid()
            val pinnedAction = story.actions[action.actionId]
                ?: error("FAILED_RULE:UNKNOWN_ACTION")
            if (pinnedAction != action) error("FAILED_RULE:ACTION_NOT_PINNED")
            if (!isAvailable(baseState, pinnedAction)) error("FAILED_RULE:OPTION_UNAVAILABLE")
            val activeChapter = story.chapters.firstOrNull { it.chapterId == baseState.activeChapterId }
                ?: error("FAILED_RULE:UNKNOWN_ACTIVE_CHAPTER")
            if (receipts.keys.any { it != action.checkDef?.checkDefId }) error("FAILED_RULE:CHECK_UNEXPECTED")
            val resolvedCheck = action.checkDef?.let { def ->
                receipts[def.checkDefId] ?: error("FAILED_RULE:CHECK_RECEIPT_MISSING")
            }
            if (action.checkDef != null && resolvedCheck != null) {
                val expected = TrpgCheckRules.resolve(
                    CheckRequestV1(
                        checkDef = action.checkDef,
                        attributes = projection.attributes,
                        skillRanks = projection.skillRanks,
                        storyRankCap = projection.storyRankCap,
                    ),
                    resolvedCheck.rawFace,
                    resolvedCheck.checkRef,
                )
                if (expected != resolvedCheck) {
                    error("FAILED_RULE:ROLL_RECEIPT_DRIFT")
                }
            }

            val resolved = ResolvedActionV1(action.actionId, action.optionId, action.text.orEmpty(), resolvedCheck)
            var state = baseState.copy(playNo = baseState.playNo + action.costPlay)
            val facts = mutableListOf<String>()
            facts += "行动：${action.text ?: action.actionId}"
            if (resolvedCheck != null) {
                val degree = when (resolvedCheck.degree) {
                    CheckDegree.CRITICAL_SUCCESS -> "大成功"
                    CheckDegree.EXCEPTIONAL_SUCCESS -> "卓越成功"
                    CheckDegree.SUCCESS -> "成功"
                    CheckDegree.FAILURE -> "失败"
                    CheckDegree.MAJOR_FAILURE -> "严重失败"
                    CheckDegree.CRITICAL_FAILURE -> "大失败"
                }
                facts += "检定：$degree（d20=${resolvedCheck.rawFace}，总值 ${resolvedCheck.total}，DC ${resolvedCheck.dc}）"
            }
            // Failed attempts still spend the turn. No action effects (including signals) are granted.
            if (resolved.checkSucceeded == false) {
                facts += "检定未通过，本次行动未生效。"
            } else {
                action.effects.forEach { effect ->
                    state = applyEffect(state, effect, projection)
                }
            }
            state = state.copy(
                statuses = state.statuses.filterNot { it.expiresAfterCheckOn(state.playNo) },
            )
            val triggered = processEvents(
                state,
                projection,
                enteredLocation = state.locationId != baseState.locationId,
            )
            state = triggered.first
            triggered.second.forEach { facts += "事件：$it" }

            if (state.hp == 0) {
                state = defeat(state, ChapterOutcome.FAILED)
                facts += "生命归零，旅程在此受挫"
            } else if (state.san == 0) {
                state = defeat(state, ChapterOutcome.FAILED)
                facts += "理智归零，雾吞没了方向"
            } else {
                val mainSignal = state.chapterOutcomes.single { it.chapterId == activeChapter.chapterId }
                    .outcome.takeUnless { it == ChapterOutcome.ACTIVE }
                val conditionSuccess = activeChapter.completionConditions.isNotEmpty() &&
                    activeChapter.completionConditions.all { it.matches(state) }
                val outcome = when {
                    activeChapter.failConditions.any { it.matches(state) } -> ChapterOutcome.FAILED
                    mainSignal == ChapterOutcome.COMPLETED && activeChapter.completionConditions.isNotEmpty() &&
                        !conditionSuccess -> error("FAILED_RULE:CHAPTER_INCOMPLETE")
                    mainSignal != null -> mainSignal
                    conditionSuccess -> ChapterOutcome.COMPLETED
                    else -> null
                }
                if (outcome == ChapterOutcome.FAILED) {
                    state = defeat(state, ChapterOutcome.FAILED)
                } else if (outcome != null) {
                    state = state.copy(
                        chapterOutcomes = state.chapterOutcomes.map {
                            if (it.chapterId == activeChapter.chapterId)
                                it.copy(outcome = outcome, sourcePlaySeq = state.playNo)
                            else it
                        }.sortedBy { it.chapterId },
                    )
                }
            }

            val ending = endingFor(state, activeChapter)
            var closedChapter: String? = null
            var openedChapter: String? = null
            if (ending != null && state.terminal == null) {
                state = state.copy(
                    terminal = TerminalState(ending.endingId, state.playNo),
                    activeChapterId = null,
                    chapterOutcomes = state.chapterOutcomes.map {
                        if (it.chapterId == baseState.activeChapterId && it.outcome == ChapterOutcome.ACTIVE) {
                            it.copy(outcome = ending.outcome, sourcePlaySeq = state.playNo)
                        } else it
                    }.sortedBy { it.chapterId },
                )
                closedChapter = baseState.activeChapterId
                facts += "抵达结局：${ending.endingId}"
            } else if (state.terminal == null) {
                val currentOutcome = state.chapterOutcomes.firstOrNull { it.chapterId == state.activeChapterId }?.outcome
                if (currentOutcome != ChapterOutcome.ACTIVE && currentOutcome != null) {
                    closedChapter = state.activeChapterId
                    val activeDef = story.chapters.firstOrNull { it.chapterId == state.activeChapterId }
                    if (currentOutcome !in activeDef?.requiredSignals.orEmpty()) {
                        error("FAILED_RULE:NO_NEXT_CHAPTER")
                    }
                    val nextChapter = activeDef?.successors?.firstNotNullOfOrNull { nextId ->
                        val def = story.chapters.firstOrNull { it.chapterId == nextId } ?: return@firstNotNullOfOrNull null
                        val existing = state.chapterOutcomes.firstOrNull { it.chapterId == nextId }
                        if (existing?.outcome == ChapterOutcome.LOCKED || existing == null) def else null
                    }
                    if (nextChapter == null) {
                        error("FAILED_RULE:NO_NEXT_CHAPTER")
                    }
                    openedChapter = nextChapter.chapterId
                    state = state.copy(
                        activeChapterId = nextChapter.chapterId,
                        locationId = nextChapter.releaseNodeId,
                        chapterOutcomes = (state.chapterOutcomes.filterNot { it.chapterId == nextChapter.chapterId } +
                            ChapterOutcomeState(nextChapter.chapterId, ChapterOutcome.ACTIVE, state.playNo)).sortedBy { it.chapterId },
                    )
                    facts += "进入章节：${nextChapter.title.ifBlank { nextChapter.chapterId }}"
                }
            }

            state = state.copy(
                hp = state.hp.coerceIn(0, projection.maxHp),
                mp = state.mp.coerceIn(0, projection.maxMp),
                san = state.san.coerceIn(0, projection.maxSan),
            )
            state.requireValid()
            val changes = buildList {
                if (state.hp != baseState.hp) add(PublicResourceChange(ResourceKind.HP, baseState.hp, state.hp))
                if (state.mp != baseState.mp) add(PublicResourceChange(ResourceKind.MP, baseState.mp, state.mp))
                if (state.san != baseState.san) add(PublicResourceChange(ResourceKind.SAN, baseState.san, state.san))
            }
            val plan = WorldPlanV1(
                baseSeq = baseSeq,
                baseHash = baseHash,
                playNo = state.playNo,
                resolvedAction = resolved,
                before = baseState,
                afterState = state,
                afterHash = CanonicalJson.domainHash("LZY/TRPG/STATE/v1", state.canonicalValue()),
                changes = changes,
                triggeredEvents = triggered.second,
                closedChapter = closedChapter,
                openedChapter = openedChapter,
                endingId = state.terminal?.endingId,
                awardCandidates = awardCandidates(state, closedChapter),
                publicFacts = facts,
                statePatch = mapOf(
                    "playNo" to state.playNo,
                    "hp" to state.hp,
                    "mp" to state.mp,
                    "san" to state.san,
                ),
            )
            ReducerResult.Applied(plan)
        }.getOrElse { error ->
            val message = error.message ?: "FAILED_RULE"
            if (message.startsWith("FAILED_RULE")) {
                val code = message.substringBefore(':')
                ReducerResult.Rejected(code, message)
            } else if (message.startsWith("STATE_LIMIT") || message.startsWith("STATUS_CAPACITY")) {
                ReducerResult.Rejected(message.substringBefore(':'), message)
            } else {
                ReducerResult.Rejected("FAILED_RULE", message)
            }
        }
    }

    private fun processEvents(
        initial: SaveStateV1,
        projection: ProjectionV1,
        enteredLocation: Boolean,
    ): Pair<SaveStateV1, List<String>> {
        var state = initial
        val fired = mutableListOf<String>()
        val active = state.activeChapterId
        // Candidates are snapshotted once; newly satisfied or newly entering events run on the next PLAY.
        val candidates = story.events.filter { event ->
            if (event.trigger == EventTrigger.ENTER && !enteredLocation) return@filter false
            if (event.scope == EventScope.MAIN && active == null) return@filter false
            val outcome = state.eventOutcomes.firstOrNull { it.eventId == event.eventId }?.outcome
            if (outcome != null && outcome != EventOutcome.UNSEEN) return@filter false
            event.condition.matches(state)
        }.sortedWith(compareBy<EventDefV1>({ if (it.scope == EventScope.MAIN) 0 else 1 }, { -it.priority }, { it.eventId }))
        for (event in candidates) {
            event.effects.forEach { effect ->
                state = applyEffect(state, effect, projection, isEvent = true)
            }
            fired += event.eventId
            if (fired.size > TrpgRules.MAX_EVENTS) error("STATE_LIMIT")
            val existing = state.eventOutcomes.firstOrNull { it.eventId == event.eventId }
            state = state.copy(
                eventOutcomes = if (existing == null) {
                    (state.eventOutcomes + EventOutcomeState(event.eventId, EventOutcome.APPLIED, state.playNo)).sortedBy { it.eventId }
                } else {
                    state.eventOutcomes.map {
                        if (it.eventId == event.eventId) it.copy(outcome = EventOutcome.APPLIED, sourcePlaySeq = state.playNo) else it
                    }.sortedBy { it.eventId }
                },
            )
        }
        return state to fired
    }

    private fun applyEffect(
        input: SaveStateV1,
        effect: TypedEffectV1,
        projection: ProjectionV1,
        isEvent: Boolean = false,
    ): SaveStateV1 {
        effect.requireValid()
        val maxHp = projection.maxHp
        val maxMp = projection.maxMp
        val maxSan = projection.maxSan
        return when (effect.op) {
            TypedEffectOp.RESOURCE_DELTA -> {
                if (isEvent && effect.delta != null && effect.delta > 12) error("FAILED_RULE")
                when (effect.resource) {
                    ResourceKind.HP -> input.copy(hp = (input.hp + (effect.delta ?: 0)).coerceIn(0, maxHp))
                    ResourceKind.MP -> input.copy(mp = (input.mp + (effect.delta ?: 0)).coerceIn(0, maxMp))
                    ResourceKind.SAN -> input.copy(san = (input.san + (effect.delta ?: 0)).coerceIn(0, maxSan))
                    null -> error("FAILED_RULE")
                }
            }
            TypedEffectOp.FLAG_SET -> input.copy(flags = input.flags + (effect.flagId!! to effect.flagValue!!))
            TypedEffectOp.NPC_REL -> {
                val existing = input.npcs.firstOrNull { it.npcId == effect.npcId }
                if (existing == null) {
                    input.copy(
                        npcs = (input.npcs + NpcState(effect.npcId!!, input.locationId, effect.relationDelta ?: 0, true)).sortedBy { it.npcId },
                    )
                } else {
                    input.copy(npcs = input.npcs.map {
                        if (it.npcId == effect.npcId) it.copy(relation = (it.relation + (effect.relationDelta ?: 0)).coerceIn(-100, 100)) else it
                    }.sortedBy { it.npcId })
                }
            }
            TypedEffectOp.ITEM_ADD -> {
                val existing = input.inventory.firstOrNull { it.templateId == effect.itemTemplateId }
                if (existing == null) {
                    if (input.inventory.size >= TrpgRules.MAX_STACKS) error("STATE_LIMIT")
                    input.copy(
                        inventory = (input.inventory + InventoryStack(effect.itemTemplateId!!, effect.quantity ?: 1)).sortedBy { it.templateId },
                    )
                } else {
                    val total = existing.quantity + (effect.quantity ?: 1)
                    if (total > TrpgRules.MAX_STACK_QUANTITY) error("STATE_LIMIT")
                    input.copy(inventory = input.inventory.map {
                        if (it.templateId == effect.itemTemplateId) it.copy(quantity = total) else it
                    }.sortedBy { it.templateId })
                }
            }
            TypedEffectOp.ITEM_USE -> {
                val existing = input.inventory.firstOrNull { it.templateId == effect.itemTemplateId }
                    ?: error("FAILED_RULE:ITEM_MISSING")
                val quantity = effect.quantity ?: 1
                if (existing.quantity < quantity) error("FAILED_RULE:ITEM_INSUFFICIENT")
                if (existing.quantity == quantity) input.copy(inventory = input.inventory.filterNot { it.templateId == existing.templateId })
                else input.copy(inventory = input.inventory.map {
                    if (it.templateId == existing.templateId) it.copy(quantity = it.quantity - quantity) else it
                })
            }
            TypedEffectOp.EQUIP -> {
                val existing = input.equipment.firstOrNull { it.instanceId == effect.instanceId }
                if (existing == null) {
                    if (input.equipment.count { it.equipped } >= TrpgRules.MAX_EQUIP_SLOTS) error("FAILED_RULE:EQUIP_SLOTS_FULL")
                    input.copy(equipment = input.equipment + EquipmentInstance(effect.instanceId!!, effect.itemTemplateId ?: "unknown", effect.slot!!, true))
                } else {
                    input.copy(equipment = input.equipment.map {
                        if (it.instanceId == effect.instanceId) it.copy(slot = effect.slot!!, equipped = true) else it
                    })
                }
            }
            TypedEffectOp.UNEQUIP -> input.copy(equipment = input.equipment.map {
                if (it.instanceId == effect.instanceId) it.copy(equipped = false) else it
            })
            TypedEffectOp.MOVE -> {
                val targetLocation = effect.locationId!!
                if (targetLocation !in story.locations || !isNeighbor(input.locationId, targetLocation)) {
                    error("FAILED_RULE:LOCATION_NOT_ADJACENT")
                }
                input.copy(locationId = targetLocation)
            }
            TypedEffectOp.QUEST_SET -> {
                val existing = input.quests.firstOrNull { it.questId == effect.questId }
                input.copy(quests = if (existing == null) input.quests + QuestState(effect.questId!!, effect.questStatus!!)
                    else input.quests.map { if (it.questId == effect.questId) it.copy(status = effect.questStatus!!) else it })
            }
            TypedEffectOp.CLUE_REVEAL -> {
                val existing = input.clues.firstOrNull { it.clueId == effect.clueId }
                input.copy(clues = if (existing == null) input.clues + ClueState(effect.clueId!!, ClueStatus.REVEALED)
                    else input.clues.map { if (it.clueId == effect.clueId) it.copy(status = ClueStatus.REVEALED) else it })
            }
            TypedEffectOp.STATUS_ADD -> {
                val n = effect.duration!!
                val keyMatch = input.statuses.firstOrNull { it.targetId == effect.targetId && it.effectDefId == effect.effectDefId }
                if (keyMatch == null) {
                    if (input.statuses.size >= TrpgRules.MAX_STATUSES) error("STATUS_CAPACITY")
                    input.copy(statuses = input.statuses + ActiveStatus(
                        targetId = effect.targetId!!,
                        effectDefId = effect.effectDefId!!,
                        appliedOnPlayNo = input.playNo,
                        expireAfterPlayNo = input.playNo + n,
                        source = effect.source,
                    ))
                } else {
                    input.copy(statuses = input.statuses.map {
                        if (it == keyMatch) it.copy(
                            expireAfterPlayNo = maxOf(it.expireAfterPlayNo, input.playNo + n),
                            source = effect.source,
                        ) else it
                    })
                }
            }
            TypedEffectOp.STATUS_REMOVE -> input.copy(statuses = input.statuses.filterNot {
                it.targetId == effect.targetId && it.effectDefId == effect.effectDefId
            })
            TypedEffectOp.CHAPTER_SIGNAL -> {
                if (effect.chapterId != input.activeChapterId) input
                else input.copy(
                    chapterOutcomes = input.chapterOutcomes.map {
                        if (it.chapterId == effect.chapterId) it.copy(outcome = effect.chapterSignal!!, sourcePlaySeq = input.playNo) else it
                    }.sortedBy { it.chapterId },
                )
            }
        }
    }

    private fun defeat(state: SaveStateV1, outcome: ChapterOutcome): SaveStateV1 {
        return state.copy(
            chapterOutcomes = state.chapterOutcomes.map {
                if (it.chapterId == state.activeChapterId) it.copy(outcome = outcome, sourcePlaySeq = state.playNo) else it
            }.sortedBy { it.chapterId },
        )
    }

    private fun endingFor(state: SaveStateV1, chapter: ChapterDefV1): EndingDefV1? {
        val outcome = state.chapterOutcomes.single { it.chapterId == chapter.chapterId }.outcome
        val failed = outcome == ChapterOutcome.FAILED
        if (!failed && (outcome !in setOf(ChapterOutcome.COMPLETED, ChapterOutcome.PARTIAL) ||
                outcome !in chapter.requiredSignals)
        ) return null
        return story.endings.filter { ending ->
            // Legacy Harbor saves may already carry the dawn flag. Only the ending driven
            // by that gated action is restricted; custom cards may end before their last node.
            val requiredChapter = ending.chapterId ?: gates["return-at-dawn"]?.chapterId?.takeIf {
                ending.endingId == "dawn-return" && ending.condition == ConditionV1(flag = "dawn-returned")
            }
            (requiredChapter == null || requiredChapter == chapter.chapterId) &&
                (!failed || !ending.isVictory) && ending.condition.matches(state)
        }.sortedWith(compareByDescending<EndingDefV1> { it.priority }.thenBy { it.endingId }).firstOrNull()
    }

    private fun awardCandidates(state: SaveStateV1, closedChapter: String?): List<AwardCandidateV1> {
        val result = mutableListOf<AwardCandidateV1>()
        if (closedChapter != null) {
            val chapter = story.chapters.firstOrNull { it.chapterId == closedChapter }
            val outcome = state.chapterOutcomes.firstOrNull { it.chapterId == closedChapter }?.outcome
            if (chapter != null && chapter.rewardUnit != null && outcome != null && outcome != ChapterOutcome.ACTIVE) {
                result += AwardCandidateV1(
                    rewardUnit = chapter.rewardUnit,
                    baseUnits = (chapter.budgetGp * 4).coerceAtMost(TrpgRules.REWARD_CAP_SINGLE),
                    outcome = outcome,
                    sourceChapterId = chapter.chapterId,
                )
            }
        }
        val endingId = state.terminal?.endingId
        if (endingId != null) {
            val ending = story.endings.firstOrNull { it.endingId == endingId }
            if (ending?.rewardUnit != null) {
                result += AwardCandidateV1(
                    rewardUnit = ending.rewardUnit,
                    baseUnits = 4,
                    outcome = ending.outcome,
                )
            }
        }
        return result
    }
}
