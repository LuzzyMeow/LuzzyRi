package me.rerere.rikkahub.data.trpg

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.trpg.*
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.trpg.domain.*
import me.rerere.rikkahub.data.trpg.repository.RoomTrpgRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgContentRepository
import me.rerere.rikkahub.data.trpg.rules.LedgerEntryKind
import me.rerere.rikkahub.data.trpg.runtime.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom

/** Real Room database, native tools and turn service. Only the external model and dice are scripted. */
@RunWith(AndroidJUnit4::class)
class TrpgCampaignTest {
    @Test
    fun publishPlayBranchFinishAndRespec() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "campaign-instrumentation"
        context.deleteDatabase(name)
        val db = AppDatabaseFactory.create(context, name)
        try {
            val repo = RoomTrpgRepository(db)
            val content = TrpgContentRepository(db, repo)
            val generator = ScriptedNarrator()
            val dice = object : SecureRandom() { override fun nextInt(bound: Int) = bound - 1 }
            val service = TrpgTurnService(repo, generator, TrpgNativeToolHost(repo, dice), TrpgNativeWorldReducer(repo))
            val game = TrpgGameCoordinator(repo, content, service)
            val story = StoryDefinitionV1.starter()
            val card = content.createStoryDraft("雾港回归", story)
            content.saveStoryDefinition(card, story.copy(storyCardId = card, title = "雾港回归"), publish = true)
            val pc = content.createPc(
                "旅人", "scholar", Attributes(3, 3, 4, 3, 2),
                mapOf("lore" to 1, "medicine" to 1, "persuasion" to 1),
                "keen_eyes", "reckless", "scholar_kit",
            )
            val save = content.createSave(card, pc, Difficulty.STANDARD)
            val route = TrpgResolvedRoute(
                TrpgRouteSnapshotV1(
                    providerId = "fixture", apiModelId = "narrator", contextWindow = 32768,
                    endpoint = "https://example.invalid/v1/chat/completions",
                    allowedKeyIds = listOf("fixture"), verifiedAt = 1,
                ),
                mapOf("fixture" to "fixture"),
            )
            suspend fun play(id: String, target: String = save, expectRollback: Boolean = false) {
                val action = story.actions.getValue(id)
                val submitted = service.submitAction(
                    TrpgSubmitActionRequest(
                        saveId = target, actionId = "test-$id", actionText = requireNotNull(action.text),
                        selectionJson = """{"optionId":"$id","actionId":"$id"}""", route = route,
                    )
                )
                val turnId = submitted.turn.turnId
                generator.plan(id, action.checkDef?.checkDefId, turnId)
                val outcome = service.runTurn(TrpgRunTurnRequest(target, turnId, route, "runner"))
                if (expectRollback) assertTrue(outcome is TrpgTurnOutcome.Failed)
                else assertTrue("turn $id returned $outcome", outcome is TrpgTurnOutcome.Committed)
            }
            play("read-letter")
            game.addMemoryNote(save, "灯塔旁的信")
            assertEquals(1, content.getMemory(save).size)
            val branch = game.forkSave(save)
            assertEquals(save, content.getSave(branch)?.parentSaveId)
            assertTrue(content.getMemory(branch).isEmpty())
            play("walk-alley", branch)
            game.addMemoryNote(branch, "分支独立手记")
            assertEquals(listOf("灯塔旁的信"), repo.getMemorySummaries(save, 8))
            content.clearMemory(save)
            assertTrue(content.getMemory(save).isEmpty())
            assertEquals(listOf("分支独立手记"), repo.getMemorySummaries(branch, 8))
            play("walk-alley")
            play("return-harbor")
            play("leave-harbor")
            val rollback = game.forkSave(save)
            db.openHelper.writableDatabase.execSQL(
                "CREATE TEMP TRIGGER test_rollback BEFORE INSERT ON trpg_pc_ledger BEGIN SELECT RAISE(ABORT, 'test rollback'); END"
            )
            try {
                play("use-flare", rollback, expectRollback = true)
                assertEquals(0, repo.getSave(rollback)?.headSeq)
                assertNull(db.trpgStorageDao().getCommit(rollback, 1))
                assertEquals(0, content.getPcLedger(pc).earnedUnits)
            } finally {
                db.openHelper.writableDatabase.execSQL("DROP TRIGGER test_rollback")
            }
            play("use-flare")
            assertEquals(12, content.getPcLedger(pc).earnedUnits)
            play("return-at-dawn")
            val finalSave = requireNotNull(repo.getSave(save))
            assertEquals(6, finalSave.headSeq)
            assertTrue(finalSave.stateJson.contains("dawn-return"))
            val ledger = content.getPcLedger(pc)
            assertEquals(24, ledger.earnedUnits)
            assertEquals(listOf(5, 6), db.trpgStorageDao().rewardCommitSequences(save))
            content.reconcileRewards(save)
            assertEquals(ledger.headSeq, content.getPcLedger(pc).headSeq)
            for (id in listOf("return-harbor", "leave-harbor", "use-flare", "return-at-dawn")) play(id, branch)
            assertEquals(24, content.getPcLedger(pc).earnedUnits)
            assertTrue(requireNotNull(repo.getSave(branch)).stateJson.contains("dawn-return"))
            content.deleteSave(branch)
            assertNull(content.getSave(branch))
            content.allocateGrowth(pc, attribute = TrpgAttribute.STR)
            val allocation = content.getPcLedger(pc).entries.single { it.entryKind == LedgerEntryKind.ALLOCATE }
            content.respecPc(pc, listOf(allocation.opId))
            assertEquals(3, content.getPc(pc)?.pc?.headRevision)
            assertEquals(finalSave.activeProjectionJson, repo.getSave(save)?.activeProjectionJson)
            content.setPcArchived(pc, true)
            assertNotNull(content.getSave(save))
            assertEquals(0, db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { it.count })
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private class ScriptedNarrator : TrpgChatGenerator {
        private val queue = ArrayDeque<TrpgStrictResponseV1>()

        fun plan(id: String, check: String?, turn: String) {
            val calls = buildList {
                add(TrpgStrictToolCallV1(
                    slot = 0, id = "propose", name = "trpg_propose", argumentsJson = """{"optionRef":"$id"}""",
                ))
                if (check != null) {
                    val ref = TrpgToolSchema.checkRef(turn, check)
                    add(TrpgStrictToolCallV1(
                        slot = 1, id = "check", name = "trpg_check",
                        argumentsJson = """{"checkRef":"$ref","checkDefId":"$check"}""",
                    ))
                }
            }
            queue.addLast(reply("plan", calls))
            queue.addLast(reply("summary"))
            queue.addLast(reply("narration"))
        }

        private fun reply(id: String, calls: List<TrpgStrictToolCallV1> = emptyList()) = TrpgStrictResponseV1(
            responseId = id, finishReason = if (calls.isEmpty()) "stop" else "tool_calls",
            text = if (calls.isEmpty()) "远处传来潮声。" else "", toolCalls = calls,
            usage = TrpgTokenUsageV1(80, 20, 100), terminalSeen = true,
        )

        override fun prepare(
            route: TrpgRouteSnapshotV1, messages: List<TrpgWireMessageV1>,
            tools: List<TrpgToolDefinitionV1>, maxOutputTokens: Int,
        ) = TrpgChatPort.prepareChatV1(route, messages, tools, maxOutputTokens)

        override suspend fun dispatchOnce(
            prepared: TrpgPreparedRequestV1, keyId: String, apiKey: String,
        ): TrpgStrictResponseV1 = queue.removeFirst()
    }
}
