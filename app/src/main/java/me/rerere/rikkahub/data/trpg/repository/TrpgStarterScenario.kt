package me.rerere.rikkahub.data.trpg.repository

import androidx.room.withTransaction
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.TrpgPcEntity
import me.rerere.rikkahub.data.db.entity.TrpgPcRevisionEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryCardEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryRevisionEntity
import me.rerere.rikkahub.data.trpg.domain.Attributes
import me.rerere.rikkahub.data.trpg.domain.CanonicalJson
import me.rerere.rikkahub.data.trpg.domain.Difficulty
import me.rerere.rikkahub.data.trpg.domain.PcBuildV1
import me.rerere.rikkahub.data.trpg.domain.ProjectionV1
import me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1
import me.rerere.rikkahub.data.trpg.domain.TrpgCheckRules
import me.rerere.rikkahub.data.trpg.runtime.TrpgJson
import me.rerere.rikkahub.data.trpg.runtime.TrpgRuntimeException
import me.rerere.rikkahub.data.trpg.rules.TrpgWorldReducer
import java.nio.charset.StandardCharsets

class TrpgStarterScenarioInstaller(
    private val database: AppDatabase,
    private val repository: TrpgRuntimeRepository,
) {
    suspend fun ensureStarterSave(now: Long = System.currentTimeMillis()): String = database.withTransaction {
        val dao = database.trpgStorageDao()
        val story = StoryDefinitionV1.starter()
        val definitionJson = CanonicalJson.encode(story)
        val definitionHash = TrpgJson.sha256(definitionJson.toByteArray(StandardCharsets.UTF_8))
        val existingCard = dao.getStoryCard(story.storyCardId)
        if (existingCard == null) {
            dao.insertStoryCard(
                TrpgStoryCardEntity(
                    storyCardId = story.storyCardId,
                    title = story.title,
                    rewardNamespace = "rw-luzzy-local-starter-v1",
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            dao.insertStoryRevision(
                TrpgStoryRevisionEntity(
                    storyCardId = story.storyCardId,
                    revision = 1,
                    definitionJson = definitionJson,
                    definitionHash = definitionHash,
                    rulesetId = story.rulesetId,
                    rulesetVersion = story.rulesetVersion,
                    formulaVersion = story.formulaVersion,
                    assetsHash = TrpgJson.sha256("[]".toByteArray(StandardCharsets.UTF_8)),
                    validationReportJson = "{\"valid\":true,\"source\":\"builtin\"}",
                    status = "DRAFT",
                    createdAt = now,
                ),
            )
            check(dao.updateStoryRevisionStatus(story.storyCardId, 1, "PUBLISHED") == 1)
            check(dao.publishStoryCard(story.storyCardId, 1, "PUBLISHED", now) == 1)
        } else {
            val revisions = dao.getStoryRevisions(story.storyCardId)
            if (revisions.isEmpty()) throw TrpgRuntimeException("STARTER_STORY_CONFLICT")
            val published = revisions.filter { it.status == "PUBLISHED" }
            if (published.isEmpty()) {
                val fallback = revisions.firstOrNull { it.revision == 1 } ?: revisions.maxByOrNull { it.revision }!!
                check(dao.updateStoryRevisionStatus(story.storyCardId, fallback.revision, "PUBLISHED") == 1)
                check(dao.publishStoryCard(story.storyCardId, fallback.revision, "PUBLISHED", now) == 1)
            } else if (existingCard.status != "PUBLISHED" || existingCard.currentRevision == null) {
                val latestPublished = published.maxByOrNull { it.revision }!!
                check(dao.publishStoryCard(story.storyCardId, latestPublished.revision, "PUBLISHED", now) == 1)
            }
        }

        val pcId = "luzzy-starter-pc"
        val build = PcBuildV1(
            professionId = "scholar",
            attributes = Attributes(STR = 3, DEX = 3, INT = 4, PER = 3, WIL = 2),
            skills = mapOf("lore" to 1, "medicine" to 1, "persuasion" to 1),
            talentId = "keen_eyes",
            flawId = "reckless",
            kitId = "scholar_kit",
        )
        build.requireValid()
        if (dao.getPc(pcId) == null) {
            dao.insertPc(
                TrpgPcEntity(
                    pcId = pcId,
                    name = "雾港旅人",
                    professionId = build.professionId,
                    headRevision = 1,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            val buildJson = CanonicalJson.encode(build)
            dao.insertPcRevision(
                TrpgPcRevisionEntity(
                    pcId = pcId,
                    revision = 1,
                    buildJson = buildJson,
                    buildHash = TrpgJson.sha256(buildJson.toByteArray(StandardCharsets.UTF_8)),
                    source = "CREATE",
                    rulesetFamily = story.rulesetId,
                    formulaVersion = story.formulaVersion,
                    createdAt = now,
                ),
            )
        }

        val saveId = "luzzy-starter-save"
        if (repository.getSave(saveId) != null) return@withTransaction saveId
        val projection = ProjectionV1.fromBuild(
            build = build,
            pcId = pcId,
            pcRevision = 1,
            ledgerWatermark = 0,
            level = 1,
            storyCardId = story.storyCardId,
            storyRevision = 1,
            difficulty = Difficulty.STANDARD,
            storyRankCap = TrpgCheckRules.rankCapForLevel(1),
        )
        val initialState = TrpgWorldReducer(story).initialState(projection)
        repository.createSave(
            TrpgCreateSaveCommand(
                saveId = saveId,
                storyCardId = story.storyCardId,
                storyRevision = 1,
                pcId = pcId,
                pcRevision = 1,
                difficulty = Difficulty.STANDARD.name,
                initialProjectionJson = CanonicalJson.encode(projection),
                initialStateJson = CanonicalJson.encode(initialState),
                now = now,
            ),
        )
        saveId
    }
}
