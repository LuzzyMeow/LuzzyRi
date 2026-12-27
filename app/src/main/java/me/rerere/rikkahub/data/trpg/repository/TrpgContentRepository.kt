package me.rerere.rikkahub.data.trpg.repository

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.TrpgMemoryEntity
import me.rerere.rikkahub.data.db.entity.TrpgPcEntity
import me.rerere.rikkahub.data.db.entity.TrpgPcLedgerEntity
import me.rerere.rikkahub.data.db.entity.TrpgPcRevisionEntity
import me.rerere.rikkahub.data.db.entity.TrpgSaveEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryCardEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryRevisionEntity
import me.rerere.rikkahub.data.trpg.domain.Attributes
import me.rerere.rikkahub.data.trpg.domain.CanonicalJson
import me.rerere.rikkahub.data.trpg.domain.ChapterOutcome
import me.rerere.rikkahub.data.trpg.domain.Difficulty
import me.rerere.rikkahub.data.trpg.domain.PcBuildV1
import me.rerere.rikkahub.data.trpg.domain.ProjectionV1
import me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1
import me.rerere.rikkahub.data.trpg.domain.TrpgAttribute
import me.rerere.rikkahub.data.trpg.domain.TrpgCheckRules
import me.rerere.rikkahub.data.trpg.domain.TrpgRegistry
import me.rerere.rikkahub.data.trpg.rules.LedgerEntryKind
import me.rerere.rikkahub.data.trpg.rules.LedgerEntryV1
import me.rerere.rikkahub.data.trpg.rules.LedgerResult
import me.rerere.rikkahub.data.trpg.rules.MechanicsFingerprintV1
import me.rerere.rikkahub.data.trpg.rules.PcLedgerStateV1
import me.rerere.rikkahub.data.trpg.rules.TrpgGrowthRules
import me.rerere.rikkahub.data.trpg.rules.TrpgWorldReducer
import me.rerere.rikkahub.data.trpg.runtime.TrpgJson
import me.rerere.rikkahub.data.trpg.runtime.TrpgRuntimeException
import me.rerere.rikkahub.data.trpg.runtime.toHex
import java.nio.charset.StandardCharsets
import kotlin.math.floor
import kotlin.uuid.Uuid

data class TrpgStorySummary(
    val card: TrpgStoryCardEntity,
    val revision: TrpgStoryRevisionEntity?,
    val definition: StoryDefinitionV1?,
    val saveCount: Int,
)

data class TrpgPcSummary(
    val pc: TrpgPcEntity,
    val build: PcBuildV1?,
    val earnedUnits: Int,
    val balanceUnits: Int,
    val level: Int,
    val saveCount: Int,
)

data class TrpgSaveSummary(
    val save: TrpgSaveEntity,
    val storyTitle: String,
    val storyRevision: TrpgStoryRevisionEntity?,
    val definition: StoryDefinitionV1?,
    val projection: ProjectionV1?,
    val pcName: String,
    val difficulty: Difficulty,
    val parentSaveId: String?,
)

data class TrpgPublicResultView(
    val actionText: String,
    val narration: String,
    val facts: List<String>,
    val rollSummary: String?,
    val changes: List<String>,
    val openedChapter: String?,
    val closedChapter: String?,
    val endingId: String?,
)

data class TrpgCommittedTurnView(
    val sequence: Int,
    val turnId: String?,
    val createdAt: Long,
    val result: TrpgPublicResultView,
)

data class TrpgGrowthAllocation(
    val attribute: TrpgAttribute? = null,
    val skillId: String? = null,
)

internal object TrpgCommittedTurnJsonParser {
    fun parse(raw: String): TrpgPublicResultView {
        val root = runCatching { TrpgJson.parse(raw) as? kotlinx.serialization.json.JsonObject }.getOrNull()
            ?: return emptyView()
        val publicResult = root["publicResult"] as? kotlinx.serialization.json.JsonObject ?: root
        fun text(obj: kotlinx.serialization.json.JsonObject, key: String): String? = obj[key]?.let { e ->
            if (e is kotlinx.serialization.json.JsonNull) null
            else (e as? kotlinx.serialization.json.JsonPrimitive)?.content
        }
        val roll = publicResult["roll"] as? kotlinx.serialization.json.JsonObject
        val rollSummary = roll?.let { receipt ->
            val face = text(receipt, "rawFace")
            val total = text(receipt, "total")
            val dc = text(receipt, "dc")
            if (face != null && total != null && dc != null) "d20=$face 总值=$total DC=$dc" else null
        } ?: text(publicResult, "roll") ?: text(publicResult, "degree")
        val narration = (root["narration"] as? kotlinx.serialization.json.JsonObject)
            ?.let { text(it, "body") }
            .orEmpty()
        return TrpgPublicResultView(
            actionText = text(publicResult, "actionText").orEmpty(),
            narration = narration,
            facts = (publicResult["publicFacts"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { element ->
                    if (element is kotlinx.serialization.json.JsonNull) null
                    else (element as? kotlinx.serialization.json.JsonPrimitive)?.content
                }
                .orEmpty(),
            rollSummary = rollSummary ?: text(publicResult, "degree"),
            changes = normalizeChanges(publicResult["changes"] as? kotlinx.serialization.json.JsonArray),
            openedChapter = text(publicResult, "openedChapter"),
            closedChapter = text(publicResult, "closedChapter"),
            endingId = text(publicResult, "endingId"),
        )
    }

    private fun emptyView() = TrpgPublicResultView(
        actionText = "",
        narration = "",
        facts = emptyList(),
        rollSummary = null,
        changes = emptyList(),
        openedChapter = null,
        closedChapter = null,
        endingId = null,
    )

    private fun normalizeChanges(array: kotlinx.serialization.json.JsonArray?): List<String> {
        if (array == null) return emptyList()
        return array.mapNotNull { element ->
            if (element is kotlinx.serialization.json.JsonNull) return@mapNotNull null
            val primitive = element as? kotlinx.serialization.json.JsonPrimitive
            if (primitive != null) return@mapNotNull primitive.content
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            fun field(key: String): String? = obj[key]?.let { value ->
                if (value is kotlinx.serialization.json.JsonNull) null
                else (value as? kotlinx.serialization.json.JsonPrimitive)?.content
            }
            val resource = field("resource")
                ?: return@mapNotNull null
            val before = field("before")
            val after = field("after")
            when {
                before != null && after != null -> "$resource $before → $after"
                before != null -> "$resource $before"
                after != null -> "$resource $after"
                else -> resource
            }
        }
    }
}

/**
 * Content-side TRPG operations: story library, persistent PCs, saves, growth ledger and memory.
 * All authoritative writes are transactional and reuse the domain rules.
 */
class TrpgContentRepository(
    private val database: AppDatabase,
    private val runtimeRepository: TrpgRuntimeRepository,
) {
    private val dao get() = database.trpgStorageDao()
    private val _revision = MutableStateFlow(0L)
    val revision: Flow<Long> = _revision.asStateFlow()

    private fun bumpRevision() {
        _revision.value = _revision.value + 1
    }

    private fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }

    private fun decodeHexOrNull(value: String?): ByteArray? {
        val raw = value?.takeIf { it.length == 64 } ?: return null
        return runCatching {
            ByteArray(32) { index ->
                raw.substring(index * 2, index * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }

    suspend fun ensureStarterScenario(now: Long = System.currentTimeMillis()): String =
        TrpgStarterScenarioInstaller(database, runtimeRepository).ensureStarterSave(now).also { bumpRevision() }

    suspend fun listStories(): List<TrpgStorySummary> {
        val saves = dao.getAllSaves().groupingBy { it.storyCardId }.eachCount()
        return dao.getAllStoryCards().map { card ->
            val latestRevision = dao.getStoryRevisions(card.storyCardId).firstOrNull()
            val revision = latestRevision
                ?: card.currentRevision?.let { dao.getStoryRevision(card.storyCardId, it) }
            TrpgStorySummary(
                card = card,
                revision = revision,
                definition = revision?.let(::decodeStoryOrNull),
                saveCount = saves[card.storyCardId] ?: 0,
            )
        }
    }

    suspend fun listPublishedStories(): List<TrpgStorySummary> {
        val saves = dao.getAllSaves().groupingBy { it.storyCardId }.eachCount()
        return dao.getAllStoryCards().filter { it.status == "PUBLISHED" }.mapNotNull { card ->
            val published = dao.getStoryRevisions(card.storyCardId).firstOrNull { it.status == "PUBLISHED" }
                ?: return@mapNotNull null
            TrpgStorySummary(
                card = card,
                revision = published,
                definition = decodeStoryOrNull(published),
                saveCount = saves[card.storyCardId] ?: 0,
            )
        }
    }

    suspend fun getStory(storyCardId: String): TrpgStorySummary? =
        listStories().firstOrNull { it.card.storyCardId == storyCardId }

    suspend fun getStoryRevisions(storyCardId: String): List<TrpgStoryRevisionEntity> =
        dao.getStoryRevisions(storyCardId)

    suspend fun createStoryDraft(
        title: String,
        template: StoryDefinitionV1? = null,
        now: Long = System.currentTimeMillis(),
    ): String {
        val normalizedTitle = title.trim().take(128)
        if (normalizedTitle.isBlank()) throw TrpgRuntimeException("STORY_TITLE_REQUIRED")
        return database.withTransaction {
            val id = "story-" + Uuid.random().toString().take(8)
            val definition = (template ?: StoryDefinitionV1.starter()).copy(
                storyCardId = id,
                title = normalizedTitle,
            )
            definition.requireValid()
            val definitionJson = CanonicalJson.encode(definition)
            val hash = TrpgJson.sha256(definitionJson.toByteArray(StandardCharsets.UTF_8))
            dao.insertStoryCard(
                TrpgStoryCardEntity(
                    storyCardId = id,
                    title = normalizedTitle,
                    status = "DRAFT",
                    rewardNamespace = TrpgGrowthRules.mechanicsNamespace(
                        MechanicsFingerprintV1(
                            publisherId = "local",
                            rulesetFamily = definition.rulesetId,
                            formulaVersion = definition.formulaVersion,
                            rewardUnit = definition.storyCardId,
                            conditions = mapOf("rulesetVersion" to definition.rulesetVersion.toString()),
                        )
                    ),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            dao.insertStoryRevision(
                TrpgStoryRevisionEntity(
                    storyCardId = id,
                    revision = 1,
                    definitionJson = definitionJson,
                    definitionHash = hash,
                    rulesetId = definition.rulesetId,
                    rulesetVersion = definition.rulesetVersion,
                    formulaVersion = definition.formulaVersion,
                    assetsHash = TrpgJson.sha256("[]".toByteArray(StandardCharsets.UTF_8)),
                    validationReportJson = """{"valid":true,"source":"editor"}""",
                    status = "DRAFT",
                    createdAt = now,
                ),
            )
            bumpRevision()
            id
        }
    }

    suspend fun saveStoryDefinition(
        storyCardId: String,
        definition: StoryDefinitionV1,
        publish: Boolean,
        now: Long = System.currentTimeMillis(),
    ) {
        if (definition.storyCardId != storyCardId) throw TrpgRuntimeException("STORY_ID_MISMATCH")
        definition.requireValid()
        database.withTransaction {
            val card = dao.getStoryCard(storyCardId) ?: throw TrpgRuntimeException("STORY_NOT_FOUND")
            val next = (dao.getLatestStoryRevisionNumber(storyCardId) ?: 0) + 1
            val json = CanonicalJson.encode(definition)
            val hash = TrpgJson.sha256(json.toByteArray(StandardCharsets.UTF_8))
            dao.insertStoryRevision(
                TrpgStoryRevisionEntity(
                    storyCardId = storyCardId,
                    revision = next,
                    definitionJson = json,
                    definitionHash = hash,
                    rulesetId = definition.rulesetId,
                    rulesetVersion = definition.rulesetVersion,
                    formulaVersion = definition.formulaVersion,
                    assetsHash = TrpgJson.sha256("[]".toByteArray(StandardCharsets.UTF_8)),
                    validationReportJson = """{"valid":true,"source":"editor"}""",
                    status = if (publish) "PUBLISHED" else "DRAFT",
                    createdAt = now,
                ),
            )
            if (publish) {
                check(dao.publishStoryCard(storyCardId, next, "PUBLISHED", now) == 1)
            } else {
                val hasPublished = dao.getStoryRevisions(storyCardId).any { it.status == "PUBLISHED" }
                val nextStatus = if (hasPublished || card.status == "PUBLISHED" || card.currentRevision != null) "PUBLISHED" else "DRAFT"
                check(dao.updateStoryCardDraft(storyCardId, definition.title, nextStatus, now) == 1)
            }
            check(card.storyCardId == storyCardId)
            bumpRevision()
        }
    }

    suspend fun deleteStory(storyCardId: String) {
        val card = dao.getStoryCard(storyCardId) ?: throw TrpgRuntimeException("STORY_NOT_FOUND")
        if (dao.getSavesOfStory(storyCardId).isNotEmpty()) throw TrpgRuntimeException("STORY_IN_USE")
        val hasPublishedRevision = dao.getStoryRevisions(storyCardId).any { it.status == "PUBLISHED" }
        if (hasPublishedRevision || card.status == "PUBLISHED") {
            // Published revisions are immutable and cannot be deleted through the card cascade.
            check(dao.updateStoryCardDraft(storyCardId, card.title, "ARCHIVED", System.currentTimeMillis()) == 1)
        } else {
            val removed = dao.deleteUnusedStoryCard(storyCardId)
            if (removed == 0) throw TrpgRuntimeException("STORY_IN_USE")
        }
        bumpRevision()
    }

    suspend fun listPcs(): List<TrpgPcSummary> {
        val saves = dao.getAllSaves().groupingBy { it.pcId }.eachCount()
        return dao.getAllPcs().map { pc ->
            val revision = dao.getPcRevision(pc.pcId, pc.headRevision)
            val ledger = dao.getPcLedger(pc.pcId).map { it.toLedgerEntry() }
            val state = PcLedgerStateV1(pc.pcId, ledger, ledger.lastOrNull()?.seq ?: 0, pc.headRevision)
            TrpgPcSummary(
                pc = pc,
                build = revision?.let { decodeBuildOrNull(it) },
                earnedUnits = state.earnedUnits,
                balanceUnits = state.balanceUnits,
                level = state.level,
                saveCount = saves[pc.pcId] ?: 0,
            )
        }
    }

    suspend fun getPc(pcId: String): TrpgPcSummary? = listPcs().firstOrNull { it.pc.pcId == pcId }

    suspend fun getPcLedger(pcId: String): PcLedgerStateV1 {
        val entries = dao.getPcLedger(pcId).map { it.toLedgerEntry() }
        val pc = dao.getPc(pcId) ?: throw TrpgRuntimeException("PC_NOT_FOUND")
        return PcLedgerStateV1(pcId, entries, entries.lastOrNull()?.seq ?: 0, pc.headRevision)
    }

    suspend fun createPc(
        name: String,
        professionId: String,
        attributes: Attributes,
        skills: Map<String, Int>,
        talentId: String,
        flawId: String,
        kitId: String,
        now: Long = System.currentTimeMillis(),
    ): String {
        val normalized = name.trim().take(64)
        if (normalized.isBlank()) throw TrpgRuntimeException("PC_NAME_REQUIRED")
        val build = PcBuildV1(
            professionId = professionId,
            attributes = attributes,
            skills = skills,
            talentId = talentId,
            flawId = flawId,
            kitId = kitId,
        )
        runCatching { build.requireValid() }.getOrElse { throw TrpgRuntimeException("PC_BUILD_INVALID") }
        return database.withTransaction {
            val pcId = "pc-" + Uuid.random().toString().take(8)
            dao.insertPc(
                TrpgPcEntity(
                    pcId = pcId,
                    name = normalized,
                    professionId = professionId,
                    archived = false,
                    headRevision = 1,
                    ledgerHeadSequence = 0,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            val json = CanonicalJson.encode(build)
            dao.insertPcRevision(
                TrpgPcRevisionEntity(
                    pcId = pcId,
                    revision = 1,
                    buildJson = json,
                    buildHash = TrpgJson.sha256(json.toByteArray(StandardCharsets.UTF_8)),
                    source = "CREATE",
                    rulesetFamily = "d20-v1",
                    formulaVersion = "d20-v1.1",
                    createdAt = now,
                ),
            )
            bumpRevision()
            pcId
        }
    }

    suspend fun setPcArchived(pcId: String, archived: Boolean, now: Long = System.currentTimeMillis()) {
        val pc = dao.getPc(pcId) ?: throw TrpgRuntimeException("PC_NOT_FOUND")
        check(
            dao.updatePcHead(
                pcId = pcId,
                name = pc.name,
                professionId = pc.professionId,
                archived = archived,
                headRevision = pc.headRevision,
                ledgerHeadSequence = pc.ledgerHeadSequence,
                updatedAt = now,
            ) == 1
        )
        bumpRevision()
    }

    suspend fun allocateGrowth(
        pcId: String,
        attribute: TrpgAttribute? = null,
        skillId: String? = null,
        now: Long = System.currentTimeMillis(),
    ) {
        if ((attribute == null) == (skillId == null)) throw TrpgRuntimeException("ALLOCATION_INVALID")
        database.withTransaction {
            val pc = dao.getPc(pcId) ?: throw TrpgRuntimeException("PC_NOT_FOUND")
            val revision = dao.getPcRevision(pcId, pc.headRevision)
                ?: throw TrpgRuntimeException("PC_REVISION_NOT_FOUND")
            val build = decodeBuildOrNull(revision) ?: throw TrpgRuntimeException("PC_BUILD_INVALID")
            val ledger = getPcLedger(pcId)
            val updatedBuild: PcBuildV1
            val costGp: Int
            if (attribute != null) {
                val current = build.attributes.get(attribute)
                val cost = TrpgGrowthRules.attributeUpgradeCost(current)
                    ?: throw TrpgRuntimeException("ATTRIBUTE_MAXED")
                if (current >= 5) throw TrpgRuntimeException("ATTRIBUTE_MAXED")
                val nextValues = build.attributes.values().toMutableList()
                nextValues[TrpgAttribute.entries.indexOf(attribute)] = current + 1
                val nextAttributes = Attributes(
                    STR = nextValues[0],
                    DEX = nextValues[1],
                    INT = nextValues[2],
                    PER = nextValues[3],
                    WIL = nextValues[4],
                )
                updatedBuild = build.copy(attributes = nextAttributes)
                costGp = cost
            } else {
                val id = skillId ?: throw TrpgRuntimeException("SKILL_REQUIRED")
                val current = build.skills[id] ?: 0
                val cost = TrpgGrowthRules.skillUpgradeCost(current)
                    ?: throw TrpgRuntimeException("SKILL_MAXED")
                val profession = TrpgRegistry.standard.professions[build.professionId]
                    ?: throw TrpgRuntimeException("PC_BUILD_INVALID")
                if (id !in profession.allowedSkills) throw TrpgRuntimeException("SKILL_NOT_ALLOWED")
                updatedBuild = build.copy(skills = build.skills + (id to current + 1))
                costGp = cost
            }
            runCatching { updatedBuild.requireValid() }.getOrElse { throw TrpgRuntimeException("PC_BUILD_INVALID") }
            val allocationJson = CanonicalJson.encode(
                mapOf(
                    "attribute" to attribute?.name,
                    "skillId" to skillId,
                    "level" to (ledger.level + 1),
                )
            )
            val accepted = TrpgGrowthRules.allocate(
                state = ledger,
                opId = "alloc_" + Uuid.random().toString().take(24),
                allocationJson = allocationJson,
                costGp = costGp,
            ) as? LedgerResult.Accepted ?: throw TrpgRuntimeException("INSUFFICIENT_GROWTH")
            insertLedger(pcId, accepted.entry, now)
            insertPcRevision(pcId, pc.headRevision + 1, updatedBuild, "EDIT", pc, now)
            bumpRevision()
        }
    }

    suspend fun respecPc(
        pcId: String,
        allocationOpIds: List<String>,
        now: Long = System.currentTimeMillis(),
    ) {
        if (allocationOpIds.isEmpty()) throw TrpgRuntimeException("RESPEC_EMPTY")
        database.withTransaction {
            val pc = dao.getPc(pcId) ?: throw TrpgRuntimeException("PC_NOT_FOUND")
            if (dao.getActiveSavesOfPc(pcId).isNotEmpty()) throw TrpgRuntimeException("RESPEC_TURN_ACTIVE")
            val revision = dao.getPcRevision(pcId, pc.headRevision)
                ?: throw TrpgRuntimeException("PC_REVISION_NOT_FOUND")
            val firstRevision = dao.getPcRevision(pcId, 1)
                ?: throw TrpgRuntimeException("PC_REVISION_NOT_FOUND")
            if (decodeBuildOrNull(revision) == null) throw TrpgRuntimeException("PC_BUILD_INVALID")
            val ledger = getPcLedger(pcId)
            val operations = allocationOpIds.map { opId ->
                val entry = ledger.entries.firstOrNull { it.opId == opId && it.entryKind == LedgerEntryKind.ALLOCATE }
                    ?: throw TrpgRuntimeException("ALLOCATION_NOT_FOUND")
                TrpgGrowthRules.RespecOperation(opId, -entry.currencyDeltaUnits)
            }
            val batchId = "respec_" + Uuid.random().toString().take(20)
            val entries = TrpgGrowthRules.respec(
                state = ledger,
                batchOpId = batchId,
                operations = operations,
                itemCount = operations.size,
                inSafePoint = true,
                hasActiveTurn = false,
            ) ?: throw TrpgRuntimeException("RESPEC_REJECTED")
            val rebuilt = rebuildAfterRespec(pcId, firstRevision, ledger, allocationOpIds)
            entries.forEach { insertLedger(pcId, it, now) }
            insertPcRevision(pcId, pc.headRevision + 1, rebuilt, "RESPEC", pc, now)
            bumpRevision()
        }
    }

    private fun rebuildAfterRespec(
        pcId: String,
        firstRevision: TrpgPcRevisionEntity,
        ledger: PcLedgerStateV1,
        removedAllocationOpIds: List<String>,
    ): PcBuildV1 {
        val removed = TrpgGrowthRules.refundedAllocationOpIds(ledger.entries) + removedAllocationOpIds.toSet()
        val base = decodeBuildOrNull(firstRevision) ?: throw TrpgRuntimeException("PC_BUILD_INVALID")
        var attributes = base.attributes
            ?: throw TrpgRuntimeException("PC_BUILD_INVALID")
        var skills = base.skills.toMutableMap()
        val remaining = ledger.entries
            .filter { it.entryKind == LedgerEntryKind.ALLOCATE && it.opId !in removed }
            .sortedBy { it.seq }
        for (entry in remaining) {
            val obj = runCatching { TrpgJson.parse(entry.allocationJson ?: "{}") as? kotlinx.serialization.json.JsonObject }.getOrNull()
            val attribute = obj?.get("attribute")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            val skillId = obj?.get("skillId")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            if (attribute != null) {
                val attr = TrpgAttribute.entries.firstOrNull { it.name == attribute }
                    ?: throw TrpgRuntimeException("ALLOCATION_INVALID")
                val current = attributes.get(attr)
                if (current >= 5) throw TrpgRuntimeException("RESPEC_REJECTED")
                val next = buildList {
                    add(if (attr == TrpgAttribute.STR) current + 1 else attributes.STR)
                    add(if (attr == TrpgAttribute.DEX) current + 1 else attributes.DEX)
                    add(if (attr == TrpgAttribute.INT) current + 1 else attributes.INT)
                    add(if (attr == TrpgAttribute.PER) current + 1 else attributes.PER)
                    add(if (attr == TrpgAttribute.WIL) current + 1 else attributes.WIL)
                }
                attributes = Attributes(
                    STR = next[0], DEX = next[1], INT = next[2], PER = next[3], WIL = next[4],
                )
            } else if (skillId != null) {
                val current = skills[skillId] ?: 0
                if (current >= 3) throw TrpgRuntimeException("RESPEC_REJECTED")
                skills[skillId] = current + 1
            } else {
                throw TrpgRuntimeException("ALLOCATION_INVALID")
            }
        }
        val result = base.copy(
            attributes = attributes,
            skills = skills,
        )
        runCatching { result.requireValid() }.getOrElse { throw TrpgRuntimeException("RESPEC_REJECTED") }
        return result
    }

    suspend fun listSaves(): List<TrpgSaveSummary> {
        val storyRows = dao.getAllStoryCards().associateBy { it.storyCardId }
        val pcRows = dao.getAllPcs().associateBy { it.pcId }
        val revisionCache = mutableMapOf<Pair<String, Int>, TrpgStoryRevisionEntity?>()
        return dao.getAllSaves().map { save ->
            val key = save.storyCardId to save.storyRevision
            val revision = revisionCache.getOrPut(key) { dao.getStoryRevision(save.storyCardId, save.storyRevision) }
            TrpgSaveSummary(
                save = save,
                storyTitle = storyRows[save.storyCardId]?.title ?: save.storyCardId,
                storyRevision = revision,
                definition = revision?.let(::decodeStoryOrNull),
                projection = runCatching {
                    TrpgJson.parse(save.activeProjectionJson)
                }.getOrNull()?.let { decodeProjectionOrNull(save.activeProjectionJson) },
                pcName = pcRows[save.pcId]?.name ?: save.pcId,
                difficulty = Difficulty.entries.firstOrNull { it.name == save.difficulty } ?: Difficulty.STANDARD,
                parentSaveId = save.parentSaveId,
            )
        }
    }

    suspend fun getSave(saveId: String): TrpgSaveSummary? = listSaves().firstOrNull { it.save.saveId == saveId }

    suspend fun createSave(
        storyCardId: String,
        pcId: String,
        difficulty: Difficulty,
        saveId: String = "save-" + Uuid.random().toString().take(8),
        now: Long = System.currentTimeMillis(),
    ): String {
        val card = dao.getStoryCard(storyCardId) ?: throw TrpgRuntimeException("STORY_NOT_FOUND")
        if (card.status != "PUBLISHED") throw TrpgRuntimeException("STORY_NOT_PUBLISHED")
        val published = dao.getStoryRevisions(storyCardId).firstOrNull { it.status == "PUBLISHED" }
            ?: throw TrpgRuntimeException("STORY_NOT_PUBLISHED")
        val definition = decodeStoryOrNull(published) ?: throw TrpgRuntimeException("STORY_DEFINITION_INVALID")
        val publishedRevision = published.revision
        val pc = dao.getPc(pcId) ?: throw TrpgRuntimeException("PC_NOT_FOUND")
        if (pc.archived) throw TrpgRuntimeException("PC_ARCHIVED")
        val pcRevision = dao.getPcRevision(pcId, pc.headRevision)
            ?: throw TrpgRuntimeException("PC_REVISION_NOT_FOUND")
        val build = decodeBuildOrNull(pcRevision) ?: throw TrpgRuntimeException("PC_BUILD_INVALID")
        val ledger = getPcLedger(pcId)
        val level = ledger.level
        val projection = ProjectionV1.fromBuild(
            build = build,
            pcId = pcId,
            pcRevision = pc.headRevision,
            ledgerWatermark = ledger.headSeq,
            level = level,
            storyCardId = storyCardId,
            storyRevision = publishedRevision,
            difficulty = difficulty,
            storyRankCap = TrpgCheckRules.rankCapForLevel(level),
        )
        val initialState = TrpgWorldReducer(definition).initialState(projection)
        runtimeRepository.createSave(
            TrpgCreateSaveCommand(
                saveId = saveId,
                storyCardId = storyCardId,
                storyRevision = publishedRevision,
                pcId = pcId,
                pcRevision = pc.headRevision,
                difficulty = difficulty.name,
                initialProjectionJson = CanonicalJson.encode(projection),
                initialStateJson = CanonicalJson.encode(initialState),
                now = now,
            )
        )
        bumpRevision()
        return saveId
    }

    suspend fun deleteSave(saveId: String) {
        val save = dao.getSave(saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        if (dao.getActiveTurn(saveId) != null) throw TrpgRuntimeException("SAVE_TURN_ACTIVE")
        if (dao.getSavesOfStory(save.storyCardId).size <= 1) {
            // keep the story card; deleting the save alone is allowed
        }
        if (dao.deleteSave(saveId) == 0) throw TrpgRuntimeException("SAVE_DELETE_FAILED")
        if (save.parentSaveId != null) {
            runCatching { dao.updateSaveStatus(save.parentSaveId, "ACTIVE", System.currentTimeMillis()) }
        }
        bumpRevision()
    }

    suspend fun listCommittedTurns(
        saveId: String,
        limit: Int = 200,
        beforeSeq: Int? = null,
    ): List<TrpgCommittedTurnView> {
        val rows = if (beforeSeq != null) dao.getCommitsBefore(saveId, beforeSeq, limit) else dao.getCommits(saveId, limit)
        return rows.asReversed().mapNotNull { commit ->
            if (commit.kind != "PLAY") return@mapNotNull null
            val raw = commit.publicResultJson ?: return@mapNotNull null
            TrpgCommittedTurnView(
                sequence = commit.sequence,
                turnId = commit.turnId,
                createdAt = commit.createdAt,
                result = TrpgCommittedTurnJsonParser.parse(raw),
            )
        }
    }

    suspend fun hasOlderPlayTurns(saveId: String, beforeSeq: Int): Boolean =
        dao.hasPlayCommitBefore(saveId, beforeSeq)

    suspend fun getMemory(saveId: String): List<TrpgMemoryEntity> = dao.getCurrentMemory(saveId)

    suspend fun clearMemory(saveId: String) {
        runtimeRepository.clearMemory(saveId)
        bumpRevision()
    }

    suspend fun addMemory(saveId: String, sourceSeq: Int?, text: String, now: Long = System.currentTimeMillis()) {
        val save = dao.getSave(saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        val normalized = text.trim().take(2000)
        if (normalized.isBlank()) throw TrpgRuntimeException("MEMORY_EMPTY")
        database.withTransaction {
            val targetSeq = sourceSeq
                ?.takeIf { seq ->
                    seq >= save.memoryMinSeq && dao.getCommit(saveId, seq)?.kind == "PLAY"
                }
                ?: dao.getCommits(saveId, 200).firstOrNull {
                    it.kind == "PLAY" && it.sequence >= save.memoryMinSeq
                }?.sequence
                ?: throw TrpgRuntimeException("MEMORY_NOT_READY")
            val digest = TrpgJson.sha256("$saveId:$targetSeq:$normalized".toByteArray(StandardCharsets.UTF_8))
            val existing = dao.getPlayMemory(saveId, targetSeq)
            if (existing != null) {
                // One memory row per committed PLAY turn; a second note in the same turn replaces it.
                dao.updatePlayMemorySummary(saveId, targetSeq, normalized, now)
            } else {
                dao.insertMemory(
                    TrpgMemoryEntity(
                        saveId = saveId,
                        sourceSequence = targetSeq,
                        sourceKind = "PLAY",
                        memoryEpoch = save.memoryEpoch,
                        sourceDigest = digest,
                        summaryText = normalized,
                        embedding = null,
                        embeddingModelId = null,
                        status = "READY",
                        updatedAt = now,
                    )
                )
            }
        }
        bumpRevision()
    }

    private suspend fun insertLedger(
        pcId: String,
        entry: LedgerEntryV1,
        now: Long,
        sourceCommitHash: ByteArray? = null,
        sourceStateHash: ByteArray? = null,
    ) {
        val row = TrpgPcLedgerEntity(
            pcId = pcId,
            sequence = entry.seq,
            operationId = entry.opId,
            entryKind = entry.entryKind.name,
            rulesetFamily = entry.rulesetFamily,
            formulaVersion = entry.formulaVersion,
            currencyDeltaUnits = entry.currencyDeltaUnits.toLong(),
            inputJson = entry.inputJson,
            rewardNamespace = entry.rewardNamespace,
            rewardUnit = entry.rewardUnit,
            awardSlot = entry.awardSlot?.name,
            sourceSaveId = entry.sourceSaveId,
            sourcePlaySequence = entry.sourcePlaySeq,
            sourceCommitHash = sourceCommitHash,
            sourceStateHash = sourceStateHash,
            sourceActionId = entry.sourceActionId,
            sourceStoryCardId = entry.sourceStoryCardId,
            sourceStoryRevision = entry.sourceStoryRevision,
            allocationJson = entry.allocationJson,
            rootLineageId = entry.rootLineageId,
            createdAt = now,
        )
        dao.insertPcLedgerEntry(row)
        val pc = dao.getPc(pcId) ?: throw TrpgRuntimeException("PC_NOT_FOUND")
        check(
            dao.updatePcHead(
                pcId = pcId,
                name = pc.name,
                professionId = pc.professionId,
                archived = pc.archived,
                headRevision = pc.headRevision,
                ledgerHeadSequence = entry.seq,
                updatedAt = now,
            ) == 1
        )
    }

    private suspend fun insertPcRevision(
        pcId: String,
        revision: Int,
        build: PcBuildV1,
        source: String,
        pc: TrpgPcEntity,
        now: Long,
    ) {
        val json = CanonicalJson.encode(build)
        dao.insertPcRevision(
            TrpgPcRevisionEntity(
                pcId = pcId,
                revision = revision,
                buildJson = json,
                buildHash = TrpgJson.sha256(json.toByteArray(StandardCharsets.UTF_8)),
                source = source,
                rulesetFamily = "d20-v1",
                formulaVersion = "d20-v1.1",
                createdAt = now,
            )
        )
        // insertLedger advances ledger_head_seq first; never write the stale value back.
        val latest = dao.getPc(pcId) ?: pc
        check(
            dao.updatePcHead(
                pcId = pcId,
                name = latest.name,
                professionId = build.professionId,
                archived = latest.archived,
                headRevision = revision,
                ledgerHeadSequence = latest.ledgerHeadSequence,
                updatedAt = now,
            ) == 1
        )
    }

    private fun decodeStoryOrNull(row: TrpgStoryRevisionEntity): StoryDefinitionV1? =
        runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = false; encodeDefaults = true; explicitNulls = true }
                .decodeFromString(StoryDefinitionV1.serializer(), row.definitionJson)
        }.getOrNull()

    private fun decodeBuildOrNull(row: TrpgPcRevisionEntity): PcBuildV1? =
        runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = false; encodeDefaults = true; explicitNulls = true }
                .decodeFromString(PcBuildV1.serializer(), row.buildJson)
        }.getOrNull()

    private fun decodeProjectionOrNull(json: String): ProjectionV1? =
        runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = false; encodeDefaults = true; explicitNulls = true }
                .decodeFromString(ProjectionV1.serializer(), json)
        }.getOrNull()

    private fun TrpgPcLedgerEntity.toLedgerEntry(): LedgerEntryV1 = LedgerEntryV1(
        pcId = pcId,
        seq = sequence,
        opId = operationId,
        entryKind = runCatching { LedgerEntryKind.valueOf(entryKind) }.getOrDefault(LedgerEntryKind.ADMIN_CORRECTION),
        rulesetFamily = rulesetFamily,
        formulaVersion = formulaVersion,
        currencyDeltaUnits = currencyDeltaUnits.toInt(),
        inputJson = inputJson,
        rewardNamespace = rewardNamespace,
        rewardUnit = rewardUnit,
        awardSlot = awardSlot?.let { runCatching { me.rerere.rikkahub.data.trpg.rules.AwardSlot.valueOf(it) }.getOrNull() },
        sourceSaveId = sourceSaveId,
        sourcePlaySeq = sourcePlaySequence,
        sourceCommitHash = sourceCommitHash?.toHex(),
        sourceStateHash = sourceStateHash?.toHex(),
        sourceActionId = sourceActionId,
        sourceStoryCardId = sourceStoryCardId,
        sourceStoryRevision = sourceStoryRevision,
        allocationJson = allocationJson,
        rootLineageId = rootLineageId,
    )

    suspend fun awardForCommit(
        saveId: String,
        sequence: Int,
        publicResultJson: String,
        now: Long,
    ) {
        val save = dao.getSave(saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        val root = TrpgJson.parse(publicResultJson) as? kotlinx.serialization.json.JsonObject ?: return
        val obj = root["publicResult"] as? kotlinx.serialization.json.JsonObject ?: root
        val candidates = obj["awardCandidates"] as? kotlinx.serialization.json.JsonArray ?: return
        if (candidates.isEmpty()) return
        database.withTransaction {
            val pc = dao.getPc(save.pcId) ?: throw TrpgRuntimeException("PC_NOT_FOUND")
            val commit = dao.getCommit(saveId, sequence)
                ?.takeIf { it.kind == "PLAY" }
                ?: throw TrpgRuntimeException("COMMIT_MISSING")
            var ledger = getPcLedger(pc.pcId)
            val story = dao.getStoryCard(save.storyCardId)
            val namespace = story?.rewardNamespace?.takeIf { it.isNotBlank() }
                ?: "rw-" + TrpgJson.sha256Hex(save.storyCardId.toByteArray(StandardCharsets.UTF_8)).take(24)
            for (candidate in candidates) {
                val c = candidate as? kotlinx.serialization.json.JsonObject ?: continue
                fun s(key: String) = (c[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
                fun i(key: String) = s(key)?.toIntOrNull() ?: 0
                val rewardUnit = s("rewardUnit") ?: continue
                val outcome = s("outcome")?.let { runCatching { ChapterOutcome.valueOf(it) }.getOrNull() } ?: continue
                if (outcome != ChapterOutcome.COMPLETED && outcome != ChapterOutcome.PARTIAL) continue
                val baseUnits = i("baseUnits").takeIf { it > 0 } ?: continue
                val opId = "grant_" + TrpgJson.sha256Hex(
                    "$saveId:$sequence:$rewardUnit".toByteArray(StandardCharsets.UTF_8)
                ).take(24)
                if (ledger.entries.any { it.opId == opId }) continue
                val first = ledger.entries.none {
                    it.entryKind == LedgerEntryKind.GRANT && it.rewardNamespace == namespace && it.rewardUnit == rewardUnit
                }
                val replayUsed = ledger.entries.any {
                    it.entryKind == LedgerEntryKind.GRANT && it.rewardNamespace == namespace &&
                        it.rewardUnit == rewardUnit &&
                        it.awardSlot == me.rerere.rikkahub.data.trpg.rules.AwardSlot.REPLAY_1 &&
                        it.rootLineageId != save.rootLineageId
                }
                val slot = when {
                    first -> me.rerere.rikkahub.data.trpg.rules.AwardSlot.FIRST
                    !replayUsed &&
                        ledger.entries.none {
                            it.entryKind == LedgerEntryKind.GRANT &&
                                it.rewardNamespace == namespace &&
                                it.rootLineageId == save.rootLineageId
                        } -> me.rerere.rikkahub.data.trpg.rules.AwardSlot.REPLAY_1
                    else -> me.rerere.rikkahub.data.trpg.rules.AwardSlot.ZERO
                }
                val difficulty = Difficulty.entries.firstOrNull { it.name == save.difficulty } ?: Difficulty.STANDARD
                val tierRemaining = (
                    me.rerere.rikkahub.data.trpg.domain.TrpgRules.REWARD_CAP_STORY -
                        ledger.entries.filter {
                            it.entryKind == LedgerEntryKind.GRANT && it.rewardNamespace == namespace
                        }.sumOf { it.currencyDeltaUnits }
                    ).coerceAtLeast(0)
                val units = TrpgGrowthRules.levelRewardUnits(
                    baseUnits = baseUnits,
                    difficulty = difficulty,
                    endingOutcome = outcome,
                    slot = slot,
                    familyRemaining = (120 - ledger.earnedUnits).coerceAtLeast(0),
                    tierRemaining = tierRemaining,
                )
                val result = TrpgGrowthRules.grant(
                    state = ledger,
                    opId = opId,
                    namespace = namespace,
                    rewardUnit = rewardUnit,
                    slot = if (units > 0) slot else me.rerere.rikkahub.data.trpg.rules.AwardSlot.ZERO,
                    awardedUnits = if (units > 0) units else 0,
                    source = LedgerEntryV1(
                        pcId = pc.pcId,
                        seq = 0,
                        opId = "",
                        entryKind = LedgerEntryKind.GRANT,
                        currencyDeltaUnits = 0,
                        sourceSaveId = saveId,
                        sourcePlaySeq = sequence,
                        sourceCommitHash = commit.afterHash.toHexString(),
                        sourceStateHash = commit.afterHash.toHexString(),
                        sourceActionId = "commit:${commit.operationId}",
                        sourceStoryCardId = save.storyCardId,
                        sourceStoryRevision = save.storyRevision,
                        rootLineageId = save.rootLineageId,
                    ),
                )
                val accepted = result as? LedgerResult.Accepted ?: continue
                insertLedger(
                    pcId = pc.pcId,
                    entry = accepted.entry.copy(sourceActionId = accepted.entry.sourceActionId ?: "commit:${commit.operationId}"),
                    now = now,
                    sourceCommitHash = commit.afterHash.copyOf(),
                    sourceStateHash = commit.afterHash.copyOf(),
                )
                ledger = getPcLedger(pc.pcId)
            }
        }
    }

    /** Idempotently backfills rewards for committed PLAY turns that were not yet reflected in the PC ledger. */
    suspend fun reconcileRewards(saveId: String, now: Long = System.currentTimeMillis()) {
        val save = dao.getSave(saveId) ?: throw TrpgRuntimeException("SAVE_NOT_FOUND")
        if (save.headSeq <= 0) return
        val commits = dao.getCommits(saveId, 1000)
            .filter { it.kind == "PLAY" && it.publicResultJson != null }
            .sortedBy { it.sequence }
        for (commit in commits) {
            awardForCommit(saveId, commit.sequence, commit.publicResultJson ?: continue, now)
        }
    }

}
