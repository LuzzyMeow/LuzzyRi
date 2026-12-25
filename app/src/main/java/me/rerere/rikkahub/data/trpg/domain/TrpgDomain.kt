package me.rerere.rikkahub.data.trpg.domain

import kotlinx.serialization.Serializable

object TrpgRules {
    const val RULESET_ID = "d20-v1"
    const val RULESET_VERSION = 1
    const val FORMULA_VERSION = "d20-v1.1"
    const val MAX_STATE_BYTES = 65_536
    const val MAX_STATUSES = 16
    const val MAX_STACKS = 64
    const val MAX_STACK_QUANTITY = 99
    const val MAX_EQUIP_SLOTS = 4
    const val MAX_EVENTS = 512
    const val MAX_CHAPTERS = 128
    const val MAX_ACTIVE_CHAPTERS = 1
    const val UNITS_PER_GP = 4
    const val REWARD_CAP_FAMILY = 120
    const val REWARD_CAP_STORY = 24
    const val REWARD_CAP_SINGLE = 12
    const val LEVEL_CAP = 5
}

val IdPattern = Regex("^[a-z0-9][a-z0-9_-]{0,31}$")

fun requireId(value: String, label: String = "id") {
    require(IdPattern.matches(value)) { "$label must match ${IdPattern.pattern}" }
}

@Serializable
enum class TrpgAttribute {
    STR, DEX, INT, PER, WIL
}

@Serializable
data class Attributes(
    val STR: Int = 2,
    val DEX: Int = 2,
    val INT: Int = 2,
    val PER: Int = 2,
    val WIL: Int = 2,
) : CanonicalValue {
    init {
        require(values().all { it in 1..5 }) { "attribute must be 1..5" }
    }

    fun get(attribute: TrpgAttribute): Int = when (attribute) {
        TrpgAttribute.STR -> STR
        TrpgAttribute.DEX -> DEX
        TrpgAttribute.INT -> INT
        TrpgAttribute.PER -> PER
        TrpgAttribute.WIL -> WIL
    }

    fun values(): List<Int> = listOf(STR, DEX, INT, PER, WIL)

    fun modifier(attribute: TrpgAttribute): Int = get(attribute) - 3

    override fun canonicalValue(): Any? = mapOf(
        "STR" to STR,
        "DEX" to DEX,
        "INT" to INT,
        "PER" to PER,
        "WIL" to WIL,
    )

    companion object {
        fun fresh(allocate: Map<TrpgAttribute, Int>): Attributes {
            require(allocate.values.all { it >= 0 }) { "allocation must be non-negative" }
            require(allocate.values.sum() == 5) { "new characters must allocate exactly 5 attribute points" }
            val raw = TrpgAttribute.entries.associateWith { 2 + allocate[it].orZero() }
            require(raw.values.all { it in 2..4 }) { "new characters must keep each attribute within 2..4" }
            require(raw.values.sum() == 15) { "new character attribute total must be 15" }
            return Attributes(
                STR = raw.getValue(TrpgAttribute.STR),
                DEX = raw.getValue(TrpgAttribute.DEX),
                INT = raw.getValue(TrpgAttribute.INT),
                PER = raw.getValue(TrpgAttribute.PER),
                WIL = raw.getValue(TrpgAttribute.WIL),
            )
        }
    }
}

private fun Int?.orZero(): Int = this ?: 0

@Serializable
data class PcBuildV1(
    val schemaVersion: Int = 1,
    val professionId: String,
    val attributes: Attributes,
    val skills: Map<String, Int> = emptyMap(),
    val talentId: String,
    val flawId: String,
    val kitId: String,
) : CanonicalValue {
    fun requireValid(registry: TrpgRegistry = TrpgRegistry.standard) {
        require(schemaVersion == 1) { "unsupported PC build schema" }
        requireId(professionId, "professionId")
        requireId(talentId, "talentId")
        requireId(flawId, "flawId")
        requireId(kitId, "kitId")
        val profession = registry.professions[professionId] ?: error("unknown profession")
        require(talentId in profession.talentPool) { "talent is not in profession pool" }
        require(flawId in registry.flaws || flawId in registry.talents) { "unknown flaw" }
        require(flawId != talentId) { "talent and flaw must differ" }
        require(kitId in profession.startingKits) { "kit must belong to profession" }
        require(skills.keys.all { it in registry.skills }) { "unknown skill" }
        require(skills.values.all { it in 0..3 }) { "skill rank must be 0..3" }
        require(profession.allowedSkills.containsAll(skills.keys)) { "profession does not allow this skill" }
        val profile = registry.talents[talentId] ?: error("talent is not registered")
        require(professionId in profile.professions || profile.professions.isEmpty()) { "talent profession mismatch" }
        registry.flaws[flawId]?.let { flaw ->
            require(professionId in flaw.professions || flaw.professions.isEmpty()) { "flaw profession mismatch" }
        }
        require(registry.talents[talentId]?.mutuallyExclusive?.contains(flawId) != true) { "talent/flaw exclusion" }
    }

    override fun canonicalValue(): Any? = mapOf(
        "schemaVersion" to schemaVersion,
        "professionId" to professionId,
        "attributes" to attributes.canonicalValue(),
        "skills" to skills.toSortedMap(),
        "talentId" to talentId,
        "flawId" to flawId,
        "kitId" to kitId,
    )
}

data class TrpgTalent(
    val id: String,
    val professions: Set<String> = emptySet(),
    val mutuallyExclusive: Set<String> = emptySet(),
)

data class TrpgFlaw(
    val Id: String,
    val professions: Set<String> = emptySet(),
)

data class TrpgProfession(
    val id: String,
    val allowedSkills: Set<String>,
    val talentPool: Set<String>,
    val startingKits: Set<String>,
    val exclusiveTalents: Set<String> = emptySet(),
)

data class TrpgShell(
    val id: String,
    val attributes: Attributes,
    val talentId: String,
    val flawId: String,
    val kitId: String,
)

data class TrpgRegistry(
    val professions: Map<String, TrpgProfession>,
    val skills: Map<String, String>,
    val talents: Map<String, TrpgTalent>,
    val flaws: Map<String, TrpgFlaw>,
    val proficiencies: Map<String, TrpgTalent>,
) {
    companion object {
        val standard: TrpgRegistry = TrpgRegistry(
            professions = mapOf(
                "wanderer" to TrpgProfession(
                    id = "wanderer",
                    allowedSkills = setOf("stealth", "survival", "persuasion"),
                    talentPool = setOf("keen_eyes", "stout_heart"),
                    startingKits = setOf("traveler_kit", "field_kit"),
                ),
                "scholar" to TrpgProfession(
                    id = "scholar",
                    allowedSkills = setOf("lore", "medicine", "persuasion"),
                    talentPool = setOf("keen_eyes", "calm_mind"),
                    startingKits = setOf("scholar_kit", "field_kit"),
                ),
                "warden" to TrpgProfession(
                    id = "warden",
                    allowedSkills = setOf("survival", "medicine", "intimidate"),
                    talentPool = setOf("stout_heart", "calm_mind"),
                    startingKits = setOf("traveler_kit", "scholar_kit"),
                ),
            ),
            skills = mapOf(
                "stealth" to "潜行",
                "survival" to "求生",
                "persuasion" to "交涉",
                "lore" to "博识",
                "medicine" to "医术",
                "intimidate" to "威吓",
            ),
            talents = mapOf(
                "keen_eyes" to TrpgTalent("keen_eyes", mutuallyExclusive = setOf("calm_mind")),
                "stout_heart" to TrpgTalent("stout_heart"),
                "calm_mind" to TrpgTalent("calm_mind"),
            ),
            flaws = mapOf(
                "reckless" to TrpgFlaw("reckless"),
                "sheltered" to TrpgFlaw("sheltered"),
                "hunted" to TrpgFlaw("hunted"),
            ),
            proficiencies = mapOf(
                "keen_eyes" to TrpgTalent("keen_eyes", emptySet(), setOf("calm_mind")),
                "stout_heart" to TrpgTalent("stout_heart"),
                "calm_mind" to TrpgTalent("calm_mind", emptySet(), setOf("keen_eyes")),
            ),
        )

    }
}

@Serializable
enum class Difficulty { EASY, STANDARD, HARD;
    val multiplierPercent: Int get() = when (this) { EASY -> 75; STANDARD -> 100; HARD -> 125 }
}

@Serializable
enum class CheckDegree {
    CRITICAL_SUCCESS, EXCEPTIONAL_SUCCESS, SUCCESS, FAILURE, MAJOR_FAILURE, CRITICAL_FAILURE
}

@Serializable
enum class DefaultDc(val value: Int) {
    VERY_EASY(8), EASY(11), MEDIUM(14), HARD(17)
}

@Serializable
data class ModifierBreakdown(
    val equipment: Int = 0,
    val scene: Int = 0,
    val status: Int = 0,
    val talent: Int = 0,
) : CanonicalValue {
    val clamped: List<Int> get() = listOf(equipment, scene, status, talent).map { it.coerceIn(-2, 2) }
    val capped: Int get() = clamped.sum().coerceIn(-4, 4)

    override fun canonicalValue(): Any? = mapOf(
        "equipment" to equipment,
        "scene" to scene,
        "status" to status,
        "talent" to talent,
    )
}

@Serializable
data class CheckDefV1(
    val checkDefId: String,
    val attribute: TrpgAttribute,
    val skillId: String? = null,
    val difficulty: Difficulty = Difficulty.STANDARD,
    val dc: Int? = null,
    val customDcSource: String? = null,
    val targetId: String? = null,
) {
    init {
        requireId(checkDefId, "checkDefId")
        require(skillId == null || IdPattern.matches(skillId)) { "skill id invalid" }
        require(targetId == null || IdPattern.matches(targetId)) { "target id invalid" }
        require(dc == null || dc in 5..25) { "custom DC must be 5..25" }
        require(dc == null || customDcSource != null) { "custom DC must be pinned by source" }
    }

    val effectiveDc: Int get() = dc ?: difficulty.let {
        when (it) {
            Difficulty.EASY -> DefaultDc.EASY.value
            Difficulty.STANDARD -> DefaultDc.MEDIUM.value
            Difficulty.HARD -> DefaultDc.HARD.value
        }
    }
}

@Serializable
data class CheckModifierInput(
    val equipment: Int = 0,
    val scene: Int = 0,
    val status: Int = 0,
    val talent: Int = 0,
)

@Serializable
data class RollReceiptV1(
    val checkRef: String,
    val rngPolicyVersion: String = "rng-v1",
    val rulesetVersion: Int = TrpgRules.RULESET_VERSION,
    val formulaVersion: String = TrpgRules.FORMULA_VERSION,
    val rawFace: Int,
    val dc: Int,
    val attribute: TrpgAttribute,
    val attributeValue: Int,
    val skillId: String?,
    val skillRank: Int,
    val modifiers: ModifierBreakdown,
    val cappedMods: Int,
    val total: Int,
    val degree: CheckDegree,
    val targetId: String? = null,
) : CanonicalValue {
    override fun canonicalValue(): Any? = mapOf(
        "checkRef" to checkRef,
        "rngPolicyVersion" to rngPolicyVersion,
        "rulesetVersion" to rulesetVersion,
        "formulaVersion" to formulaVersion,
        "rawFace" to rawFace,
        "dc" to dc,
        "attribute" to attribute.name,
        "attributeValue" to attributeValue,
        "skillId" to skillId,
        "skillRank" to skillRank,
        "modifiers" to modifiers.canonicalValue(),
        "cappedMods" to cappedMods,
        "total" to total,
        "degree" to degree.name,
        "targetId" to targetId,
    )
}

@Serializable
data class CheckRequestV1(
    val checkDef: CheckDefV1,
    val attributes: Attributes,
    val skillRanks: Map<String, Int> = emptyMap(),
    val storyRankCap: Int = 1,
    val modifiers: CheckModifierInput = CheckModifierInput(),
)

object TrpgCheckRules {
    fun classifyDegree(rawFace: Int, total: Int, dc: Int): CheckDegree {
        require(rawFace in 1..20) { "d20 face must be 1..20" }
        require(total in -100..100) { "total out of range" }
        require(dc in 5..25) { "DC must be 5..25" }
        return when {
            rawFace == 20 -> CheckDegree.CRITICAL_SUCCESS
            rawFace == 1 -> CheckDegree.CRITICAL_FAILURE
            total >= dc + 10 -> CheckDegree.EXCEPTIONAL_SUCCESS
            total >= dc -> CheckDegree.SUCCESS
            total <= dc - 10 -> CheckDegree.MAJOR_FAILURE
            else -> CheckDegree.FAILURE
        }
    }

    fun resolve(
        request: CheckRequestV1,
        rawFace: Int,
        checkRef: String,
    ): RollReceiptV1 {
        require(rawFace in 1..20) { "d20 face must be 1..20" }
        requireId(checkRef, "checkRef")
        val def = request.checkDef
        val attr = request.attributes.get(def.attribute)
        val rank = def.skillId?.let { skill ->
            request.skillRanks[skill].orZero().coerceIn(0, request.storyRankCap.coerceIn(0, 3))
        } ?: 0
        val breakdown = ModifierBreakdown(
            equipment = request.modifiers.equipment,
            scene = request.modifiers.scene,
            status = request.modifiers.status,
            talent = request.modifiers.talent,
        )
        val total = rawFace + (attr - 3) + rank + breakdown.capped
        val dc = def.effectiveDc
        return RollReceiptV1(
            checkRef = checkRef,
            rawFace = rawFace,
            dc = dc,
            attribute = def.attribute,
            attributeValue = attr,
            skillId = def.skillId,
            skillRank = rank,
            modifiers = breakdown,
            cappedMods = breakdown.capped,
            total = total,
            degree = classifyDegree(rawFace, total, dc),
            targetId = def.targetId,
        )
    }

    fun rankCapForLevel(level: Int): Int = when (level.coerceIn(1, 5)) {
        1, 2 -> 1
        3, 4 -> 2
        else -> 3
    }
}
