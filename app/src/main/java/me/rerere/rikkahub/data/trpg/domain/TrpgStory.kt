package me.rerere.rikkahub.data.trpg.domain

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement

@Serializable
data class ConditionV1(
    val flag: String? = null,
    val flagEquals: Boolean = true,
    val minHp: Int? = null,
    val maxHp: Int? = null,
    val minSan: Int? = null,
    val maxSan: Int? = null,
    val hasItem: String? = null,
    val hasClue: String? = null,
    val activeStatus: String? = null,
    val locationId: String? = null,
    val all: List<ConditionV1> = emptyList(),
    val any: List<ConditionV1> = emptyList(),
) {
    fun matches(state: SaveStateV1): Boolean {
        if (flag != null && (state.flags[flag] ?: false) != flagEquals) return false
        if (minHp != null && state.hp < minHp) return false
        if (maxHp != null && state.hp > maxHp) return false
        if (minSan != null && state.san < minSan) return false
        if (maxSan != null && state.san > maxSan) return false
        if (hasItem != null && state.inventory.none { it.templateId == hasItem && it.quantity > 0 }) return false
        if (hasClue != null && state.clues.none { it.clueId == hasClue && it.status == ClueStatus.REVEALED }) return false
        if (activeStatus != null && state.statuses.none { it.effectDefId == activeStatus }) return false
        if (locationId != null && state.locationId != locationId) return false
        if (all.any { !it.matches(state) }) return false
        if (any.isNotEmpty() && any.none { it.matches(state) }) return false
        return true
    }
}

@Serializable
enum class TypedEffectOp {
    RESOURCE_DELTA, FLAG_SET, NPC_REL, ITEM_ADD, ITEM_USE, EQUIP, UNEQUIP,
    MOVE, QUEST_SET, CLUE_REVEAL, STATUS_ADD, STATUS_REMOVE, CHAPTER_SIGNAL
}

@Serializable
enum class ResourceKind { HP, MP, SAN }

@Serializable
data class TypedEffectV1(
    val op: TypedEffectOp,
    val resource: ResourceKind? = null,
    val delta: Int? = null,
    val flagId: String? = null,
    val flagValue: Boolean? = null,
    val npcId: String? = null,
    val relationDelta: Int? = null,
    val itemTemplateId: String? = null,
    val quantity: Int? = null,
    val instanceId: String? = null,
    val slot: String? = null,
    val locationId: String? = null,
    val questId: String? = null,
    val questStatus: QuestStatus? = null,
    val clueId: String? = null,
    val targetId: String? = null,
    val effectDefId: String? = null,
    val duration: Int? = null,
    val source: String? = null,
    val chapterId: String? = null,
    val chapterSignal: ChapterOutcome? = null,
) {
    fun requireValid() {
        when (op) {
            TypedEffectOp.RESOURCE_DELTA -> {
                require(resource != null && delta != null) { "RESOURCE_DELTA needs resource and delta" }
                val range = when (resource) {
                    ResourceKind.HP -> -12..12
                    ResourceKind.MP -> -6..6
                    ResourceKind.SAN -> -15..15
                }
                require(delta in range) { "RESOURCE_DELTA out of range" }
            }
            TypedEffectOp.FLAG_SET -> {
                requireId(flagId ?: error("FLAG_SET needs flagId"), "flagId")
                require(flagValue != null) { "FLAG_SET needs flagValue" }
            }
            TypedEffectOp.NPC_REL -> {
                requireId(npcId ?: error("NPC_REL needs npcId"), "npcId")
                require((relationDelta ?: 0) in -10..10) { "NPC_REL delta out of range" }
            }
            TypedEffectOp.ITEM_ADD -> {
                requireId(itemTemplateId ?: error("ITEM_ADD needs itemTemplateId"), "itemTemplateId")
                require((quantity ?: 1) in 1..99) { "ITEM_ADD quantity out of range" }
            }
            TypedEffectOp.ITEM_USE -> {
                requireId(itemTemplateId ?: error("ITEM_USE needs itemTemplateId"), "itemTemplateId")
                require((quantity ?: 1) in 1..99) { "ITEM_USE quantity out of range" }
            }
            TypedEffectOp.EQUIP -> {
                requireId(instanceId ?: error("EQUIP needs instanceId"), "instanceId")
                require(slot != null && slot.length in 1..32) { "EQUIP slot invalid" }
            }
            TypedEffectOp.UNEQUIP -> requireId(instanceId ?: error("UNEQUIP needs instanceId"), "instanceId")
            TypedEffectOp.MOVE -> requireId(locationId ?: error("MOVE needs locationId"), "locationId")
            TypedEffectOp.QUEST_SET -> {
                requireId(questId ?: error("QUEST_SET needs questId"), "questId")
                require(questStatus != null) { "QUEST_SET needs status" }
            }
            TypedEffectOp.CLUE_REVEAL -> requireId(clueId ?: error("CLUE_REVEAL needs clueId"), "clueId")
            TypedEffectOp.STATUS_ADD -> {
                requireId(targetId ?: error("STATUS_ADD needs targetId"), "targetId")
                requireId(effectDefId ?: error("STATUS_ADD needs effectDefId"), "effectDefId")
                require((duration ?: 0) in 1..8) { "STATUS_ADD duration must be 1..8" }
            }
            TypedEffectOp.STATUS_REMOVE -> {
                requireId(targetId ?: error("STATUS_REMOVE needs targetId"), "targetId")
                requireId(effectDefId ?: error("STATUS_REMOVE needs effectDefId"), "effectDefId")
            }
            TypedEffectOp.CHAPTER_SIGNAL -> {
                requireId(chapterId ?: error("CHAPTER_SIGNAL needs chapterId"), "chapterId")
                require(chapterSignal != null) { "CHAPTER_SIGNAL needs outcome" }
            }
        }
    }
}

@Serializable
data class ActionGateV1(
    val chapterId: String? = null,
    val condition: ConditionV1? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ActionIntentV1(
    val schemaVersion: Int = 1,
    val actionId: String,
    val optionId: String? = null,
    val text: String? = null,
    val costPlay: Int = 1,
    val effects: List<TypedEffectV1> = emptyList(),
    val fromLocationId: String? = null,
    val toLocationId: String? = null,
    val checkDef: CheckDefV1? = null,
    // Published v1 definitions predate gates. Even with encodeDefaults, omit a missing gate.
    @EncodeDefault(EncodeDefault.Mode.NEVER) val gate: ActionGateV1? = null,
) {
    init {
        require(schemaVersion == 1) { "unsupported action schema" }
        requireId(actionId, "actionId")
        require(costPlay in 0..4) { "action cost out of range" }
        require(effects.size <= 32) { "too many effects in action" }
        require((text?.toByteArray(Charsets.UTF_8)?.size ?: 0) <= 4096) { "action text exceeds 4 KiB" }
        effects.forEach { it.requireValid() }
    }
}

@Serializable
enum class EventScope { MAIN, SIDE }
@Serializable
enum class EventTrigger { ACTION, ENTER, TIME }

@Serializable
data class EventDefV1(
    val eventId: String,
    val scope: EventScope = EventScope.SIDE,
    val trigger: EventTrigger = EventTrigger.ACTION,
    val priority: Int = 0,
    val condition: ConditionV1 = ConditionV1(),
    val effects: List<TypedEffectV1> = emptyList(),
    val expiryEffects: List<TypedEffectV1> = emptyList(),
    val dueMinuteOr0: Int = 0,
    val deadlineMinute: Int? = null,
) {
    init {
        requireId(eventId, "eventId")
        require(trigger != EventTrigger.TIME) { "D30-B: TIME events are disabled" }
        require(deadlineMinute == null) { "D30-B: deadlines are disabled" }
        require(effects.size <= 32 && expiryEffects.size <= 32) { "event effect cap 32" }
        val actionEffects = effects + expiryEffects
        require(actionEffects.all { effect ->
            effect.op != TypedEffectOp.RESOURCE_DELTA || effect.delta == null || effect.delta <= 12
        })
    }
}

@Serializable
data class ChapterDefV1(
    val chapterId: String,
    val title: String = "",
    val releaseNodeId: String = "start",
    val rewardUnit: String? = null,
    val budgetGp: Int = 0,
    val requiredSignals: Set<ChapterOutcome> = setOf(ChapterOutcome.COMPLETED, ChapterOutcome.PARTIAL),
    val completionConditions: List<ConditionV1> = emptyList(),
    val failConditions: List<ConditionV1> = emptyList(),
    val successors: List<String> = emptyList(),
) {
    init {
        requireId(chapterId, "chapterId")
        require(budgetGp in 0..1000) { "chapter budget out of range" }
        require(releaseNodeId.length <= 64) { "release node invalid" }
        rewardUnit?.let { requireId(it, "rewardUnit") }
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class EndingDefV1(
    val endingId: String,
    val priority: Int = 0,
    val condition: ConditionV1 = ConditionV1(),
    val rewardUnit: String? = null,
    val outcome: ChapterOutcome = ChapterOutcome.COMPLETED,
    val isVictory: Boolean = true,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val chapterId: String? = null,
) {
    init { requireId(endingId, "endingId"); rewardUnit?.let { requireId(it, "rewardUnit") } }
}

@Serializable
data class StoryDefinitionV1(
    val schemaVersion: Int = 1,
    val rulesetId: String = TrpgRules.RULESET_ID,
    val rulesetVersion: Int = TrpgRules.RULESET_VERSION,
    val formulaVersion: String = TrpgRules.FORMULA_VERSION,
    val storyCardId: String,
    val title: String,
    val opening: String,
    val publicLore: List<String> = emptyList(),
    val initialChapterId: String,
    val initialLocationId: String,
    val locations: Map<String, String> = emptyMap(),
    val chapters: List<ChapterDefV1> = emptyList(),
    val events: List<EventDefV1> = emptyList(),
    val endings: List<EndingDefV1> = emptyList(),
    val actions: Map<String, ActionIntentV1> = emptyMap(),
    val items: Map<String, String> = emptyMap(),
    val statusDefs: Map<String, String> = emptyMap(),
    val credits: String = "",
) : CanonicalValue {
    fun requireValid(forPlayback: Boolean = false) {
        require(schemaVersion == 1) { "unsupported story schema" }
        require(rulesetId == TrpgRules.RULESET_ID && rulesetVersion == TrpgRules.RULESET_VERSION) { "unsupported story ruleset" }
        require(formulaVersion == TrpgRules.FORMULA_VERSION) { "unsupported story formula" }
        requireId(storyCardId, "storyCardId")
        require(title.length in 1..128) { "story title must be 1..128 chars" }
        require(opening.toByteArray(Charsets.UTF_8).size <= 4096) { "opening exceeds 4 KiB" }
        require(initialLocationId.isNotBlank()) { "initial location is required" }
        requireId(initialLocationId, "initialLocationId")
        require(initialLocationId in locations) { "initial location is missing" }
        require(locations.keys.all(IdPattern::matches)) { "invalid location id" }
        require(chapters.isNotEmpty()) { "story needs at least one chapter" }
        require(chapters.map { it.chapterId }.toSet().size == chapters.size) { "duplicate chapter id" }
        require(chapters.any { it.chapterId == initialChapterId }) { "initial chapter is missing" }
        require(events.size <= TrpgRules.MAX_EVENTS) { "too many events" }
        require(events.map { it.eventId }.toSet().size == events.size) { "duplicate event id" }
        require(endings.map { it.endingId }.toSet().size == endings.size) { "duplicate ending id" }
        require(endings.all { ending -> ending.chapterId == null || chapters.any { it.chapterId == ending.chapterId } }) {
            "ending references an unknown chapter"
        }
        require(actions.all { (id, action) -> id == action.actionId }) { "action registry key mismatch" }
        // 212 validated explicit IDs only. Never rewrite a pinned revision to backfill them.
        val optionIds = if (forPlayback) actions.values.mapNotNull { it.optionId }
        else actions.values.map { it.optionId ?: it.actionId }
        require(optionIds.distinct().size == optionIds.size) { "duplicate option id" }
        require(actions.values.all { action ->
            action.gate?.chapterId == null || chapters.any { it.chapterId == action.gate.chapterId }
        }) { "action references an unknown chapter" }
        require(actions.values.all { action ->
            (action.fromLocationId == null || action.fromLocationId in locations) &&
                (action.toLocationId == null || action.toLocationId in locations)
        }) { "action references an unknown location" }
        require(chapters.all { chapter -> chapter.releaseNodeId in locations }) { "chapter release location is missing" }
        require(actions.values.flatMap { it.effects }.all { effect ->
            effect.itemTemplateId == null || effect.itemTemplateId in items
        }) { "action references an unknown item" }
        require((actions.values.flatMap { it.effects } + events.flatMap { it.effects + it.expiryEffects }).all { effect ->
            effect.effectDefId == null || effect.effectDefId in statusDefs
        }) { "effect references an unknown status definition" }
        require((actions.values.flatMap { it.effects } + events.flatMap { it.effects + it.expiryEffects }).all { effect ->
            effect.chapterId == null || chapters.any { it.chapterId == effect.chapterId }
        }) { "effect references an unknown chapter" }
        require(chapters.flatMap { it.successors }.all { next -> chapters.any { it.chapterId == next } }) {
            "successor points to an unknown chapter"
        }
        fun reachable(start: String): Set<String> {
            val seen = mutableSetOf<String>()
            val stack = mutableListOf(start)
            while (stack.isNotEmpty()) {
                val current = stack.removeLast()
                if (!seen.add(current)) continue
                chapters.firstOrNull { it.chapterId == current }?.successors?.forEach { stack += it }
            }
            return seen
        }
        val reachableBefore = reachable(initialChapterId)
        val graphHasCycle = chapters.any { chapter ->
            reachable(chapter.chapterId).any { other ->
                // Old published cards could contain a self-edge. The reducer skips finished
                // chapters, so retaining one during playback cannot replay a closed chapter.
                (!forPlayback || other != chapter.chapterId) &&
                    chapters.firstOrNull { it.chapterId == other }?.successors?.contains(chapter.chapterId) == true
            }
        }
        require(!graphHasCycle) { "story chapters must not cycle back to a previous chapter" }
        chapters.forEach { chapter ->
            val terminalTarget = chapter.successors.isEmpty() && endings.none { ending ->
                ending.isVictory || ending.outcome == ChapterOutcome.FAILED
            }
            require(!terminalTarget) { "chapter has no successor or ending" }
        }
        require(reachableBefore.isNotEmpty())
        require(CanonicalJson.bytes(canonicalValue()).size <= 1024 * 1024) { "story definition exceeds 1 MiB" }
        require(title.toByteArray(Charsets.UTF_8).size <= 128 * 4) { "title too large" }
    }

    override fun canonicalValue(): Any? = storyCanonicalJson.encodeToJsonElement(this).toCanonicalValue()

    // Older copies of the template (including renamed drafts) lack gate metadata.
    // Match the actual mechanics, never a card ID. Keep the revision and pinned actions intact.
    internal fun actionGates(): Map<String, ActionGateV1?> {
        if (actions.values.none { it.gate != null }) {
            val template = starter()
            if (initialChapterId == template.initialChapterId && initialLocationId == template.initialLocationId &&
                chapters == template.chapters && events == template.events && endings == template.endings &&
                actions == template.actions.mapValues { it.value.copy(gate = null) }
            ) {
                return template.actions.mapValues { it.value.gate }
            }
        }
        return actions.mapValues { it.value.gate }
    }

    private fun JsonElement.toCanonicalValue(): Any? = when (this) {
        JsonNull -> null
        is JsonObject -> entries.associate { (key, value) -> key to value.toCanonicalValue() }
        is JsonArray -> map { it.toCanonicalValue() }
        is JsonPrimitive -> when {
            isString -> content
            content == "true" -> true
            content == "false" -> false
            else -> content.toLongOrNull() ?: error("Unsupported canonical story number")
        }
    }

    companion object {
        fun starter(): StoryDefinitionV1 = StoryDefinitionV1(
            storyCardId = "luzzy-starter",
            title = "雾港来信",
            opening = "雾从港口漫上石阶，一封没有署名的信压在旧灯下。你决定先读信，还是先走进巷子？",
            publicLore = listOf(
                "雾港的夜潮会淹没低处的码头，旧灯塔是唯一不会熄灯的地方。",
                "本地人相信：未署名的来信，往往来自还没说出口的告别。",
            ),
            initialChapterId = "chapter-arrival",
            initialLocationId = "harbor",
            locations = mapOf(
                "harbor" to "旧港码头",
                "archive" to "潮汐档案馆",
                "lighthouse" to "北堤灯塔",
            ),
            chapters = listOf(
                ChapterDefV1(
                    chapterId = "chapter-arrival",
                    title = "第一章 · 雾港来信",
                    releaseNodeId = "harbor",
                    rewardUnit = "arrival-victory",
                    budgetGp = 4,
                    completionConditions = listOf(ConditionV1(flag = "lighthouse-lit")),
                    successors = listOf("chapter-lighthouse"),
                ),
                ChapterDefV1(
                    chapterId = "chapter-lighthouse",
                    title = "第二章 · 灯塔之下",
                    releaseNodeId = "lighthouse",
                    rewardUnit = "lighthouse-victory",
                    budgetGp = 6,
                    completionConditions = listOf(ConditionV1(flag = "dawn-returned")),
                    successors = emptyList(),
                ),
            ),
            events = listOf(
                EventDefV1(
                    eventId = "tide-note",
                    scope = EventScope.MAIN,
                    trigger = EventTrigger.ACTION,
                    priority = 10,
                    condition = ConditionV1(hasClue = "cipher-note"),
                    effects = listOf(
                        TypedEffectV1(op = TypedEffectOp.FLAG_SET, flagId = "clue-understood", flagValue = true),
                    ),
                ),
            ),
            endings = listOf(
                EndingDefV1(endingId = "dawn-return", priority = 20, condition = ConditionV1(flag = "dawn-returned"), isVictory = true),
                EndingDefV1(
                    endingId = "lost-fog",
                    priority = 10,
                    condition = ConditionV1(any = listOf(ConditionV1(maxHp = 0), ConditionV1(maxSan = 0))),
                    outcome = ChapterOutcome.FAILED,
                    isVictory = false,
                ),
            ),
            actions = mapOf(
                "read-letter" to ActionIntentV1(
                    actionId = "read-letter",
                    optionId = "read-letter",
                    text = "读信",
                    gate = ActionGateV1("chapter-arrival", ConditionV1(flag = "clue-understood", flagEquals = false)),
                    checkDef = CheckDefV1(
                        checkDefId = "read-letter-check",
                        attribute = TrpgAttribute.INT,
                        skillId = "lore",
                        difficulty = Difficulty.EASY,
                    ),
                    effects = listOf(
                        TypedEffectV1(op = TypedEffectOp.CLUE_REVEAL, clueId = "cipher-note"),
                    ),
                ),
                "walk-alley" to ActionIntentV1(
                    actionId = "walk-alley",
                    optionId = "walk-alley",
                    text = "走进巷子",
                    gate = ActionGateV1("chapter-arrival"),
                    fromLocationId = "harbor",
                    effects = listOf(
                        TypedEffectV1(op = TypedEffectOp.FLAG_SET, flagId = "alley-entered", flagValue = true),
                        TypedEffectV1(op = TypedEffectOp.MOVE, locationId = "archive"),
                    ),
                    toLocationId = "archive",
                ),
                "return-harbor" to ActionIntentV1(
                    actionId = "return-harbor",
                    optionId = "return-harbor",
                    text = "返回旧港",
                    gate = ActionGateV1("chapter-arrival"),
                    fromLocationId = "archive",
                    toLocationId = "harbor",
                    effects = listOf(TypedEffectV1(op = TypedEffectOp.MOVE, locationId = "harbor")),
                ),
                "rest" to ActionIntentV1(
                    actionId = "rest",
                    optionId = "rest",
                    text = "整理思绪",
                    costPlay = 1,
                ),
                "leave-harbor" to ActionIntentV1(
                    actionId = "leave-harbor",
                    optionId = "leave-harbor",
                    text = "前往灯塔",
                    gate = ActionGateV1(
                        chapterId = "chapter-arrival",
                        condition = ConditionV1(
                            flag = "alley-entered",
                            hasClue = "cipher-note",
                            all = listOf(ConditionV1(flag = "clue-understood")),
                        ),
                    ),
                    fromLocationId = "harbor",
                    toLocationId = "lighthouse",
                    effects = listOf(TypedEffectV1(op = TypedEffectOp.MOVE, locationId = "lighthouse")),
                ),
                "use-flare" to ActionIntentV1(
                    actionId = "use-flare",
                    optionId = "use-flare",
                    text = "点燃旧灯",
                    gate = ActionGateV1("chapter-arrival"),
                    fromLocationId = "lighthouse",
                    toLocationId = "lighthouse",
                    effects = listOf(
                        TypedEffectV1(op = TypedEffectOp.RESOURCE_DELTA, resource = ResourceKind.HP, delta = -2),
                        TypedEffectV1(op = TypedEffectOp.FLAG_SET, flagId = "lighthouse-lit", flagValue = true),
                    ),
                ),
                "return-at-dawn" to ActionIntentV1(
                    actionId = "return-at-dawn",
                    optionId = "return-at-dawn",
                    text = "等到黎明",
                    gate = ActionGateV1("chapter-lighthouse"),
                    fromLocationId = "lighthouse",
                    effects = listOf(TypedEffectV1(op = TypedEffectOp.FLAG_SET, flagId = "dawn-returned", flagValue = true)),
                ),
            ),
            items = mapOf(
                "letter-knife" to "拆信刀",
                "harbor-map" to "雾港旧地图",
                "ember-flare" to "旧灯芯",
                "tea" to "热茶",
            ),
            statusDefs = mapOf(
                "blessed" to "微光庇护",
                "weary" to "疲惫",
            ),
            credits = "LuzzyRi 原创示例剧本",
        )

        private val storyCanonicalJson = Json {
            encodeDefaults = true
            explicitNulls = true
            classDiscriminator = "type"
        }
    }
}
