package me.rerere.rikkahub.data.trpg.domain

import kotlinx.serialization.Serializable

@Serializable
data class InventoryStack(
    val templateId: String,
    val quantity: Int,
) : CanonicalValue {
    init {
        requireId(templateId, "templateId")
        require(quantity in 1..TrpgRules.MAX_STACK_QUANTITY) { "stack quantity must be 1..99" }
    }

    override fun canonicalValue(): Any? = mapOf("templateId" to templateId, "quantity" to quantity)
}

@Serializable
data class EquipmentInstance(
    val instanceId: String,
    val templateId: String,
    val slot: String,
    val equipped: Boolean = true,
) : CanonicalValue {
    init {
        requireId(instanceId, "instanceId")
        requireId(templateId, "templateId")
        require(slot.isNotBlank() && slot.length <= 32) { "slot invalid" }
    }

    override fun canonicalValue(): Any? = mapOf(
        "instanceId" to instanceId,
        "templateId" to templateId,
        "slot" to slot,
        "equipped" to equipped,
    )
}

@Serializable
data class ActiveStatus(
    val targetId: String,
    val effectDefId: String,
    val appliedOnPlayNo: Int,
    val expireAfterPlayNo: Int,
    val source: String? = null,
) : CanonicalValue {
    init {
        requireId(targetId, "targetId")
        requireId(effectDefId, "effectDefId")
        require(appliedOnPlayNo >= 0) { "applied play is invalid" }
        val duration = expireAfterPlayNo - appliedOnPlayNo
        require(duration in 1..8) { "status duration must be 1..8" }
    }

    fun activeForCheckOn(playNo: Int): Boolean = playNo > appliedOnPlayNo && playNo <= expireAfterPlayNo
    fun expiresAfterCheckOn(playNo: Int): Boolean = playNo == expireAfterPlayNo

    override fun canonicalValue(): Any? = mapOf(
        "targetId" to targetId,
        "effectDefId" to effectDefId,
        "appliedOnPlayNo" to appliedOnPlayNo,
        "expireAfterPlayNo" to expireAfterPlayNo,
        "source" to source,
    )
}

@Serializable
enum class QuestStatus { HIDDEN, ACTIVE, COMPLETED, FAILED }

@Serializable
enum class ClueStatus { HIDDEN, REVEALED }

@Serializable
enum class ChapterStatus { LOCKED, ACTIVE, COMPLETED, PARTIAL, FAILED }

@Serializable
data class QuestState(
    val questId: String,
    val status: QuestStatus,
    val progress: Int = 0,
) : CanonicalValue {
    init { requireId(questId, "questId"); require(progress >= 0) }
    override fun canonicalValue(): Any? = mapOf("questId" to questId, "status" to status.name, "progress" to progress)
}

@Serializable
data class ClueState(val clueId: String, val status: ClueStatus) : CanonicalValue {
    init { requireId(clueId, "clueId") }
    override fun canonicalValue(): Any? = mapOf("clueId" to clueId, "status" to status.name)
}

@Serializable
data class NpcState(
    val npcId: String,
    val locationId: String,
    val relation: Int,
    val known: Boolean,
) : CanonicalValue {
    init { requireId(npcId, "npcId"); requireId(locationId, "locationId") }
    override fun canonicalValue(): Any? = mapOf(
        "npcId" to npcId, "locationId" to locationId, "relation" to relation, "known" to known,
    )
}

@Serializable
enum class EventOutcome { UNSEEN, TRIGGERED, APPLIED, EXPIRED }

@Serializable
enum class ChapterOutcome { LOCKED, ACTIVE, COMPLETED, PARTIAL, FAILED }

@Serializable
data class EventOutcomeState(
    val eventId: String,
    val outcome: EventOutcome,
    val sourcePlaySeq: Int? = null,
) : CanonicalValue {
    init {
        requireId(eventId, "eventId")
        require(sourcePlaySeq == null || sourcePlaySeq >= 0)
        require(outcome == EventOutcome.UNSEEN || sourcePlaySeq != null) { "non-UNSEEN event needs source play" }
    }
    override fun canonicalValue(): Any? =
        mapOf("eventId" to eventId, "outcome" to outcome.name, "sourcePlaySeq" to sourcePlaySeq)
}

@Serializable
data class ChapterOutcomeState(
    val chapterId: String,
    val outcome: ChapterOutcome,
    val sourcePlaySeq: Int,
) : CanonicalValue {
    init { requireId(chapterId, "chapterId"); require(sourcePlaySeq >= 0) }
    override fun canonicalValue(): Any? =
        mapOf("chapterId" to chapterId, "outcome" to outcome.name, "sourcePlaySeq" to sourcePlaySeq)
}

@Serializable
data class TerminalState(
    val endingId: String,
    val sourcePlaySeq: Int,
) : CanonicalValue {
    init { requireId(endingId, "endingId"); require(sourcePlaySeq >= 0) }
    override fun canonicalValue(): Any? = mapOf("endingId" to endingId, "sourcePlaySeq" to sourcePlaySeq)
}

@Serializable
data class SaveStateV1(
    val schemaVersion: Int = 1,
    val rulesetId: String = TrpgRules.RULESET_ID,
    val rulesetVersion: Int = TrpgRules.RULESET_VERSION,
    val playNo: Int = 0,
    val locationId: String = "start",
    val activeChapterId: String? = null,
    val hp: Int,
    val mp: Int,
    val san: Int,
    val inventory: List<InventoryStack> = emptyList(),
    val equipment: List<EquipmentInstance> = emptyList(),
    val quests: List<QuestState> = emptyList(),
    val clues: List<ClueState> = emptyList(),
    val npcs: List<NpcState> = emptyList(),
    val flags: Map<String, Boolean> = emptyMap(),
    val statuses: List<ActiveStatus> = emptyList(),
    val eventOutcomes: List<EventOutcomeState> = emptyList(),
    val chapterOutcomes: List<ChapterOutcomeState> = emptyList(),
    val nextInstanceNo: Int = 1,
    val terminal: TerminalState? = null,
) : CanonicalValue {
    fun requireValid() {
        require(schemaVersion == 1) { "unsupported state schema" }
        require(rulesetId == TrpgRules.RULESET_ID && rulesetVersion == TrpgRules.RULESET_VERSION) {
            "unsupported ruleset version"
        }
        require(playNo >= 0) { "playNo must be non-negative" }
        require(hp >= 0 && mp >= 0 && san >= 0) { "resources cannot be negative" }
        require(hp <= 64 && mp <= 32 && san <= 128) { "resource exceeds hard cap" }
        require(inventory.size <= TrpgRules.MAX_STACKS) { "STATE_LIMIT: inventory stacks exceed 64" }
        require(inventory.map { it.templateId }.toSet().size == inventory.size) { "duplicate inventory stack" }
        require(equipment.size <= TrpgRules.MAX_STACKS) { "STATE_LIMIT: equipment exceeds 64" }
        require(equipment.count { it.equipped } <= TrpgRules.MAX_EQUIP_SLOTS) { "too many equipped items" }
        require(equipment.map { it.instanceId }.toSet().size == equipment.size) { "duplicate equipment instance" }
        require(equipment.map { it.instanceId }.all { IdPattern.matches(it) }) { "equipment instance id invalid" }
        require(statuses.size <= TrpgRules.MAX_STATUSES) { "STATUS_CAPACITY: at most 16 active statuses" }
        require(statuses.map { it.targetId to it.effectDefId }.toSet().size == statuses.size) {
            "status key (targetId,effectDefId) must be unique"
        }
        require(quests.size <= 128) { "STATE_LIMIT: quests exceed 128" }
        require(quests.map { it.questId }.toSet().size == quests.size) { "duplicate quest id" }
        require(clues.size <= 256) { "STATE_LIMIT: clues exceed 256" }
        require(clues.map { it.clueId }.toSet().size == clues.size) { "duplicate clue id" }
        require(npcs.size <= 128) { "STATE_LIMIT: NPCs exceed 128" }
        require(npcs.map { it.npcId }.toSet().size == npcs.size) { "duplicate npc id" }
        require(flags.size <= 256 && flags.keys.all { IdPattern.matches(it) }) { "STATE_LIMIT: flags" }
        require(eventOutcomes.size <= TrpgRules.MAX_EVENTS) { "STATE_LIMIT: event outcomes exceed 512" }
        require(eventOutcomes.map { it.eventId }.toSet().size == eventOutcomes.size) { "duplicate event outcome" }
        require(eventOutcomes.none { it.sourcePlaySeq != null && it.sourcePlaySeq !in 0..playNo }) {
            "event source play out of range"
        }
        require(chapterOutcomes.size <= TrpgRules.MAX_CHAPTERS) { "STATE_LIMIT: chapters exceed 128" }
        require(chapterOutcomes.map { it.chapterId }.toSet().size == chapterOutcomes.size) { "duplicate chapter outcome" }
        require(chapterOutcomes.all { it.sourcePlaySeq <= playNo }) { "chapter source play out of range" }
        require(terminal == null || terminal.sourcePlaySeq in 0..playNo) { "terminal source play out of range" }
        require(nextInstanceNo >= 1) { "nextInstanceNo invalid" }
        require(flags.keys.all { IdPattern.matches(it) }) { "flag id invalid" }
        require(inventory.map { it.templateId }.toSet().size == inventory.size) { "duplicate inventory stack" }
        val bytes = CanonicalJson.bytes(canonicalValue())
        require(bytes.size <= TrpgRules.MAX_STATE_BYTES) { "STATE_LIMIT: canonical state exceeds 65536 bytes" }
    }

    override fun canonicalValue(): Any? = mapOf(
        "schemaVersion" to schemaVersion,
        "rulesetId" to rulesetId,
        "rulesetVersion" to rulesetVersion,
        "playNo" to playNo,
        "locationId" to locationId,
        "activeChapterId" to activeChapterId,
        "hp" to hp,
        "mp" to mp,
        "san" to san,
        "inventory" to inventory.map { it.canonicalValue() },
        "equipment" to equipment.map { it.canonicalValue() },
        "quests" to quests.map { it.canonicalValue() },
        "clues" to clues.map { it.canonicalValue() },
        "npcs" to npcs.map { it.canonicalValue() },
        "flags" to flags.toSortedMap(),
        "statuses" to statuses.map { it.canonicalValue() },
        "eventOutcomes" to eventOutcomes.sortedBy { it.eventId }.map { it.canonicalValue() },
        "chapterOutcomes" to chapterOutcomes.sortedBy { it.chapterId }.map { it.canonicalValue() },
        "nextInstanceNo" to nextInstanceNo,
        "terminal" to terminal?.canonicalValue(),
    )
}

@Serializable
data class ProjectionV1(
    val schemaVersion: Int = 1,
    val pcId: String,
    val pcRevision: Int,
    val ledgerWatermark: Int,
    val storyCardId: String,
    val storyRevision: Int,
    val difficulty: Difficulty,
    val rulesetFamily: String = TrpgRules.RULESET_ID,
    val rulesetId: String = TrpgRules.RULESET_ID,
    val rulesetVersion: Int = TrpgRules.RULESET_VERSION,
    val formulaVersion: String = TrpgRules.FORMULA_VERSION,
    val attributes: Attributes,
    val skillRanks: Map<String, Int>,
    val professionId: String,
    val talentId: String,
    val flawId: String,
    val kitId: String,
    val equipmentModifiers: Map<String, Int> = emptyMap(),
    val talentModifiers: Map<String, Int> = emptyMap(),
    val level: Int = 1,
    val growthSlots: Int = 0,
    val maxHp: Int,
    val maxMp: Int,
    val maxSan: Int,
    val storyRankCap: Int = 1,
) : CanonicalValue {
    fun requireValid() {
        require(schemaVersion == 1) { "unsupported projection schema" }
        require(rulesetId == TrpgRules.RULESET_ID && rulesetVersion == 1) { "unsupported projection ruleset" }
        require(formulaVersion == TrpgRules.FORMULA_VERSION) { "unsupported projection formula" }
        require(level in 1..TrpgRules.LEVEL_CAP) { "level must be 1..5" }
        require(growthSlots == expectedGrowthSlots(level)) { "growth slots must match level" }
        require(maxHp == 6 + 2 * attributes.STR) { "max HP formula mismatch" }
        require(maxMp == 1 + attributes.WIL) { "max MP formula mismatch" }
        require(maxSan == 20 + 5 * attributes.WIL) { "max SAN formula mismatch" }
        require(pcRevision >= 1 && ledgerWatermark >= 0) { "projection watermarks invalid" }
        require(skillRanks.values.all { it in 0..3 }) { "invalid projected skill ranks" }
        require(storyRankCap in 0..3) { "storyRankCap invalid" }
    }
    override fun canonicalValue(): Any? = mapOf(
        "schemaVersion" to schemaVersion,
        "pcId" to pcId,
        "pcRevision" to pcRevision,
        "ledgerWatermark" to ledgerWatermark,
        "storyCardId" to storyCardId,
        "storyRevision" to storyRevision,
        "difficulty" to difficulty.name,
        "rulesetFamily" to rulesetFamily,
        "rulesetId" to rulesetId,
        "rulesetVersion" to rulesetVersion,
        "formulaVersion" to formulaVersion,
        "attributes" to attributes.canonicalValue(),
        "skillRanks" to skillRanks.toSortedMap(),
        "professionId" to professionId,
        "talentId" to talentId,
        "flawId" to flawId,
        "kitId" to kitId,
        "equipmentModifiers" to equipmentModifiers.toSortedMap(),
        "talentModifiers" to talentModifiers.toSortedMap(),
        "level" to level,
        "growthSlots" to growthSlots,
        "maxHp" to maxHp,
        "maxMp" to maxMp,
        "maxSan" to maxSan,
        "storyRankCap" to storyRankCap,
    )

    companion object {
        fun expectedGrowthSlots(level: Int): Int = (if (level >= 3) 1 else 0) + (if (level >= 5) 1 else 0)

        fun fromBuild(
            build: PcBuildV1,
            pcId: String,
            pcRevision: Int,
            ledgerWatermark: Int,
            level: Int,
            storyCardId: String,
            storyRevision: Int,
            difficulty: Difficulty,
            storyRankCap: Int = TrpgCheckRules.rankCapForLevel(level),
        ): ProjectionV1 {
            requireId(pcId, "pcId")
            requireId(storyCardId, "storyCardId")
            build.requireValid()
            val effectiveLevel = level.coerceIn(1, TrpgRules.LEVEL_CAP)
            val ranks = build.skills.mapValues { (_, rank) -> rank.coerceIn(0, storyRankCap) }
            return ProjectionV1(
                pcId = pcId,
                pcRevision = pcRevision,
                ledgerWatermark = ledgerWatermark,
                storyCardId = storyCardId,
                storyRevision = storyRevision,
                difficulty = difficulty,
                attributes = build.attributes,
                skillRanks = ranks,
                professionId = build.professionId,
                talentId = build.talentId,
                flawId = build.flawId,
                kitId = build.kitId,
                level = effectiveLevel,
                growthSlots = expectedGrowthSlots(effectiveLevel),
                maxHp = 6 + 2 * build.attributes.STR,
                maxMp = 1 + build.attributes.WIL,
                maxSan = 20 + 5 * build.attributes.WIL,
                storyRankCap = storyRankCap,
            )
        }
    }
}
