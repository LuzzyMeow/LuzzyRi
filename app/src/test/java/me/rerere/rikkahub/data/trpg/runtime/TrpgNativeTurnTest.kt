package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.provider.trpg.TrpgRouteSnapshotV1
import me.rerere.rikkahub.data.trpg.domain.ActionIntentV1
import me.rerere.rikkahub.data.trpg.domain.Attributes
import me.rerere.rikkahub.data.trpg.domain.CanonicalJson
import me.rerere.rikkahub.data.trpg.domain.ChapterDefV1
import me.rerere.rikkahub.data.trpg.domain.Difficulty
import me.rerere.rikkahub.data.trpg.domain.EndingDefV1
import me.rerere.rikkahub.data.trpg.domain.PcBuildV1
import me.rerere.rikkahub.data.trpg.domain.ProjectionV1
import me.rerere.rikkahub.data.trpg.domain.SaveStateV1
import me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1
import me.rerere.rikkahub.data.trpg.domain.TypedEffectOp
import me.rerere.rikkahub.data.trpg.domain.TypedEffectV1
import me.rerere.rikkahub.data.trpg.repository.FakeTrpgRuntimeRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgCommittedTurnJsonParser
import me.rerere.rikkahub.data.trpg.repository.TrpgCreateSaveCommand
import me.rerere.rikkahub.data.trpg.repository.TrpgSubmitTurnCommand
import me.rerere.rikkahub.data.trpg.rules.TrpgWorldReducer as StoryReducer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

/** Drive the production turn service, tool host, reducer and transcript parser without network or Room. */
class TrpgNativeTurnTest {
    private class Game(val story: StoryDefinitionV1 = StoryDefinitionV1.starter(), val nativeDie: Boolean = false) {
        val repository = FakeTrpgRuntimeRepository()
        val generator = FakeTrpgChatGenerator()
        val rules = StoryReducer(story)
        val faces = ArrayDeque<Int>()
        private val dice = object : SecureRandom() {
            override fun nextInt(bound: Int): Int {
                check(bound == 20)
                return faces.removeFirst() - 1
            }
        }
        private val route = TrpgResolvedRoute(
            TrpgRouteSnapshotV1(
                providerId = "fixture", endpoint = "https://example.invalid/v1/chat/completions",
                apiModelId = "fixture", allowedKeyIds = listOf("fixture"), contextWindow = 16_384, verifiedAt = 1,
            ),
            mapOf("fixture" to "unused"),
        )
        private var serial = 0
        fun service() = TrpgTurnService(
            repository, generator, TrpgNativeToolHost(repository, if (nativeDie) null else dice), TrpgNativeWorldReducer(repository),
        )
        val save get() = requireNotNull(repository.save)
        val state get() = Json.decodeFromString<SaveStateV1>(save.stateJson)
        fun options() = rules.availableOptions(state).filter { it.isAvailable }

        suspend fun start() {
            val pc = ProjectionV1.fromBuild(
                build = PcBuildV1(
                    professionId = "scholar", attributes = Attributes(STR = 3, DEX = 3, INT = 4, PER = 3, WIL = 2),
                    skills = mapOf("lore" to 1, "medicine" to 1, "persuasion" to 1),
                    talentId = "keen_eyes", flawId = "reckless", kitId = "scholar_kit",
                ),
                pcId = "pc-1", pcRevision = 1, ledgerWatermark = 0, level = 1, storyCardId = story.storyCardId,
                storyRevision = 1, difficulty = Difficulty.STANDARD,
            )
            service().createSave(
                TrpgCreateSaveCommand(
                    "save-1", story.storyCardId, 1, pc.pcId, 1, pc.difficulty.name,
                    CanonicalJson.encode(pc), CanonicalJson.encode(rules.initialState(pc)), 1L,
                ),
            )
            repository.storyRevision = requireNotNull(repository.storyRevision).copy(
                definitionJson = CanonicalJson.encode(story),
                definitionHash = CanonicalJson.sha256Bytes(story),
                rulesetId = story.rulesetId, rulesetVersion = story.rulesetVersion, formulaVersion = story.formulaVersion,
            )
        }

        suspend fun submit(id: String): String {
            val option = options().singleOrNull { it.optionId == id }
            val action = option?.let { story.actions.getValue(it.actionId) }
                ?: story.actions.values.single { (it.optionId ?: it.actionId) == id }
            return service().submitAction(
                TrpgSubmitActionRequest(
                    saveId = save.saveId, actionId = "intent-${++serial}", actionText = action.text ?: id,
                    selectionJson = option?.selectionJson(), route = route,
                ),
            ).turn.turnId
        }

        suspend fun legacyDraft(text: String): String {
            val id = "old-${++serial}"
            val digest = TrpgDigests.intentDigest(save.saveId, id, save.headSeq, save.stateHash.toHex(), text, null)
            return repository.submitTurn(
                TrpgSubmitTurnCommand(
                    save.saveId, "turn-$id", id, text, null, digest, save.headSeq, save.stateHash,
                    TrpgDigests.routeHash(TrpgRouteResolver.canonicalRouteJson(route.snapshot)), 1L,
                ),
            ).turn.turnId
        }

        fun propose(turnId: String, id: String, checkId: String? = null) {
            generator.enqueue(
                scriptedResponse(
                    finishReason = "tool_calls",
                    toolCalls = buildList {
                        add(scriptedToolCall(name = "trpg_propose", argumentsJson = """{"optionRef":"$id"}"""))
                        if (checkId != null) {
                            val ref = TrpgToolSchema.checkRef(turnId, checkId)
                            add(scriptedToolCall(
                                id = "roll", slot = 1, name = "trpg_check",
                                argumentsJson = """{"checkDefId":"$checkId","checkRef":"$ref"}""",
                            ))
                        }
                    },
                ),
            )
        }

        fun finish() {
            generator.enqueue(scriptedResponse(responseId = "plan-stop"))
            generator.enqueue(scriptedResponse(responseId = "narrate", text = "远处传来潮声。"))
        }

        suspend fun runTurn(turn: String): TrpgTurnOutcome = service().runTurn(
            TrpgRunTurnRequest(save.saveId, turn, route, "runner-${++serial}"),
        )

        suspend fun play(id: String): TrpgTurnOutcome.Committed {
            val option = options().single { it.optionId == id }
            val turn = submit(id)
            propose(turn, id, story.actions.getValue(option.actionId).checkDef?.checkDefId)
            finish()
            val outcome = runTurn(turn)
            assertTrue((outcome as? TrpgTurnOutcome.Failed)?.errorCode, outcome is TrpgTurnOutcome.Committed)
            val committed = outcome as TrpgTurnOutcome.Committed
            val result = TrpgJson.parse(committed.publicTurnJson).jsonObject.getValue("publicResult").jsonObject
            assertEquals(option.actionId, result.getValue("actionId").jsonPrimitive.content)
            assertEquals(option.optionId, result.getValue("optionId").jsonPrimitive.content)
            assertEquals(committed.stateHashHex, result.getValue("afterHash").jsonPrimitive.content)
            assertEquals(save.headSeq, committed.commitSequence)
            return committed
        }
    }

    @Test
    fun newSaveFailedCheckRetryExploreTransitionVictoryAndTerminalLock() = runTest {
        val game = Game()
        game.start()
        game.faces.addAll(listOf(1, 20))
        val failed = game.play("read-letter")
        val view = TrpgCommittedTurnJsonParser.parse(failed.publicTurnJson)
        assertTrue(view.rollSummary.orEmpty().contains("d20=1 "))
        assertTrue(view.facts.any { "未生效" in it })
        assertTrue(game.state.clues.isEmpty())
        assertTrue(game.state.eventOutcomes.isEmpty())
        assertFalse(game.options().any { it.actionId == "leave-harbor" })
        game.play("read-letter")
        assertEquals("cipher-note", game.state.clues.single().clueId)
        assertEquals(true, game.state.flags["clue-understood"])
        assertFalse(game.options().any { it.actionId == "leave-harbor" || it.actionId == "read-letter" })
        game.play("walk-alley")
        assertEquals("archive", game.state.locationId)
        game.play("return-harbor")
        game.play("leave-harbor")
        assertEquals("lighthouse", game.state.locationId)
        assertEquals("OPTION_UNAVAILABLE", runCatching { game.submit("return-at-dawn") }.runtimeCode())
        val before = game.state.hp
        val light = TrpgCommittedTurnJsonParser.parse(game.play("use-flare").publicTurnJson)
        assertEquals(before - 2, game.state.hp)
        assertEquals("chapter-arrival", light.closedChapter)
        assertEquals("chapter-lighthouse", light.openedChapter)
        assertNull(light.endingId)
        assertEquals("OPTION_UNAVAILABLE", runCatching { game.submit("use-flare") }.runtimeCode())
        val ending = game.play("return-at-dawn")
        assertEquals("dawn-return", game.state.terminal?.endingId)
        assertEquals("dawn-return", TrpgCommittedTurnJsonParser.parse(ending.publicTurnJson).endingId)
        assertTrue(game.generator.preparedBodies.last().decodeToString().contains("RecentCommittedTurns"))
        assertTrue(game.options().isEmpty())
        assertEquals("STORY_ENDED", runCatching { game.submit("rest") }.runtimeCode())
        assertEquals(ending.publicTurnJson, (game.runTurn(ending.turnId) as TrpgTurnOutcome.Committed).publicTurnJson)
        assertEquals(7, game.save.headSeq)
        assertEquals(7, game.repository.drafts.size)
        assertEquals(7, game.repository.commits.values.count { it.kind == "PLAY" })
    }

    private fun Result<*>.runtimeCode() = (exceptionOrNull() as? TrpgRuntimeException)?.code

    // v2.6.1 validated only explicitly supplied option IDs. The second "inspect" is implicit.
    private fun legacyInspectStory() = StoryDefinitionV1(
        storyCardId = "two-quays", title = "两处码头", opening = "潮水退去。",
        initialChapterId = "arrival", initialLocationId = "harbor",
        locations = mapOf("harbor" to "旧港", "pier" to "栈桥"),
        chapters = listOf(ChapterDefV1("arrival", releaseNodeId = "harbor")),
        endings = listOf(EndingDefV1("done")),
        actions = mapOf(
            "walk" to ActionIntentV1(
                actionId = "walk", optionId = "inspect", text = "走向栈桥",
                fromLocationId = "harbor", toLocationId = "pier",
                effects = listOf(TypedEffectV1(TypedEffectOp.MOVE, locationId = "pier")),
            ),
            "inspect" to ActionIntentV1(
                actionId = "inspect", text = "检查栈桥", fromLocationId = "pier",
                effects = listOf(TypedEffectV1(TypedEffectOp.FLAG_SET, flagId = "found", flagValue = true)),
            ),
            "rest" to ActionIntentV1(actionId = "rest", text = "停留"),
        ),
    )

    @Test
    fun oldRevisionSelectsOnlyTheLocalInspectAndPreservesItsDefinition() = runTest {
        val story = legacyInspectStory()
        assertEquals("duplicate option id", runCatching { story.requireValid() }.exceptionOrNull()?.message)
        val game = Game(story)
        game.start()
        val revision = requireNotNull(game.repository.storyRevision)
        val originalHash = revision.definitionHash.toHex()
        assertEquals("walk", game.options().matchPlayerInput("inspect")?.actionId)
        game.play("inspect")
        assertEquals("pier", game.state.locationId)
        assertEquals("inspect", game.options().matchPlayerInput("inspect")?.actionId)
        game.play("inspect")
        assertEquals(true, game.state.flags["found"])
        assertEquals(revision.revision, game.save.storyRevision)
        assertEquals(revision.definitionJson, game.repository.storyRevision?.definitionJson)
        assertEquals(originalHash, game.repository.storyRevision?.definitionHash?.toHex())
    }

    @Test
    fun simultaneousLegacyIdCollisionCannotSelectEitherActionOrBlockUnrelatedChoices() = runTest {
        val story = legacyInspectStory()
        val inspect = story.actions.getValue("inspect").copy(fromLocationId = "harbor")
        val game = Game(story.copy(actions = story.actions + ("inspect" to inspect)))
        game.start()
        assertEquals(listOf("rest"), game.options().map { it.actionId })
        val ambiguous = game.legacyDraft("inspect")
        assertEquals("OPTION_UNAVAILABLE", (game.runTurn(ambiguous) as TrpgTurnOutcome.Failed).errorCode)
        assertEquals(0, game.generator.dispatchCalls)
        game.play("rest")
        assertEquals("harbor", game.state.locationId)
        assertTrue(game.state.flags.isEmpty())
    }

    @Test
    fun exploringBeforeReadingDoesNotBypassTheCheckAndANonStarterStoryUsesItsOwnGate() = runTest {
        val template = StoryDefinitionV1.starter()
        val read = template.actions.getValue("read-letter")
        val game = Game(template.copy(
            storyCardId = "renamed",
            actions = template.actions + ("read-letter" to read.copy(optionId = "inspect")),
        ))
        game.start()
        game.play("walk-alley")
        game.play("return-harbor")
        assertEquals("OPTION_UNAVAILABLE", runCatching { game.submit("leave-harbor") }.runtimeCode())
        game.faces.addAll(listOf(8, 9))
        game.play("inspect")
        assertFalse(game.options().any { it.actionId == "leave-harbor" })
        game.play("inspect")
        assertTrue(game.options().any { it.actionId == "leave-harbor" })
        game.play("leave-harbor")
        assertEquals("lighthouse", game.state.locationId)
    }

    @Test
    fun wrongAvailableProposalOrUnrelatedCheckCannotReplaceChoiceOrSpendARoll() = runTest {
        val game = Game()
        game.start()
        val first = game.submit("read-letter")
        val draft = requireNotNull(game.repository.getLatestDraft(game.save.saveId))
        assertEquals(game.options().single { it.optionId == "read-letter" }.selectionJson(), draft.selectionJson)
        game.propose(first, "walk-alley", "read-letter-check")
        assertEquals("PROPOSAL_MISMATCH", (game.runTurn(first) as TrpgTurnOutcome.Failed).errorCode)
        val request = TrpgJson.parse(game.generator.preparedBodies.first().decodeToString()).jsonObject
        val prompt = request.getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(prompt.contains("read-letter-check"))
        assertFalse(prompt.contains("walk-alley"))
        val second = game.submit("walk-alley")
        game.propose(second, "walk-alley", "read-letter-check")
        assertEquals("CHECK_UNEXPECTED", (game.runTurn(second) as TrpgTurnOutcome.Failed).errorCode)
        assertTrue(game.repository.tools.isEmpty())
        val third = game.submit("read-letter")
        game.propose(third, "read-letter")
        game.generator.enqueue(scriptedResponse())
        assertEquals("CHECK_REQUIRED", (game.runTurn(third) as TrpgTurnOutcome.Failed).errorCode)
        assertEquals(0, game.save.headSeq)
        assertNull(game.repository.getActiveTurn(game.save.saveId))
    }

    @Test
    fun interruptionBetweenRollingAndSettlementReplaysTheSameReceipt() = runTest {
        assertEquals((1..20).toSet(), (1..1000).map { persistedD20("turn-$it", "read-letter-check") }.toSet())
        val game = Game(nativeDie = true)
        game.start()
        val turn = game.submit("read-letter")
        game.propose(turn, "read-letter", "read-letter-check")
        game.finish()
        var interrupted: String? = null
        game.repository.beforeCheckSettlement = {
            interrupted = it
            throw CancellationException("before settlement")
        }
        assertTrue(runCatching { game.runTurn(turn) }.exceptionOrNull() is CancellationException)
        assertEquals("RUNNING", game.repository.tools.values.single { it.toolName == "trpg_check" }.status)
        game.repository.beforeCheckSettlement = null
        game.service().recoverInterrupted(game.save.saveId)
        assertTrue(game.runTurn(turn) is TrpgTurnOutcome.Committed)
        assertEquals(requireNotNull(interrupted), game.repository.tools.values.single { it.toolName == "trpg_check" }.resultJson)
    }

    @Test
    fun recoveredNarrationRequiresTheSamePublicVerdict() = runTest {
        for (stale in listOf(null, "0".repeat(64), "current")) {
            val game = Game()
            game.start()
            val turn = game.submit("read-letter")
            game.faces.add(1)
            game.propose(turn, "read-letter", "read-letter-check")
            game.finish()
            game.repository.beforeCommit = { throw CancellationException("before commit") }
            assertTrue(runCatching { game.runTurn(turn) }.exceptionOrNull() is CancellationException)
            game.repository.beforeCommit = null
            game.service().recoverInterrupted(game.save.saveId)
            val last = game.repository.steps.entries.maxBy { it.key.second }
            val manifest = TrpgRequestManifestV1.decode(requireNotNull(last.value.requestManifest))
            assertEquals(TrpgRequestManifestV1.PURPOSE_NARRATE, manifest.purpose)
            if (stale != "current") {
                val changed = manifest.copy(publicResultDigestHex = stale)
                game.repository.steps[last.key] = last.value.copy(requestManifest = changed.canonicalJson())
            }
            val outcome = game.runTurn(turn) as TrpgTurnOutcome.Committed
            assertEquals(stale == "current", outcome.publicTurnJson.contains("远处传来潮声"))
            assertTrue(game.state.clues.isEmpty())
        }
    }

    @Test
    fun interruptionAfterSealedRollReusesItAndRejectsChangedDraftOrReceipt() = runTest {
        for (change in listOf("none", "draft", "receipt")) {
            val game = Game()
            game.start()
            val turn = game.submit("read-letter")
            game.faces.addAll(listOf(1, 20))
            game.propose(turn, "read-letter", "read-letter-check")
            game.generator.enqueueCancellation()
            assertTrue(runCatching { game.runTurn(turn) }.exceptionOrNull() is CancellationException)
            assertEquals(20, game.faces.single())
            assertEquals("INTERRUPTED", game.service().recoverInterrupted(game.save.saveId).phase)
            when (change) {
                "draft" -> {
                    val draft = game.repository.drafts.getValue(1)
                    val other = game.options().single { it.optionId == "walk-alley" }
                    game.repository.drafts[1] = draft.copy(selectionJson = other.selectionJson())
                }
                "receipt" -> {
                    val proposal = game.repository.tools.values.single { it.toolName == "trpg_propose" }
                    val wrong = """{"actionId":"walk-alley","needsCheck":false,"optionRef":"walk-alley"}"""
                    game.repository.tools[proposal.callKey] = proposal.copy(
                        resultJson = wrong, resultDigest = TrpgJson.sha256(wrong.encodeToByteArray()),
                    )
                }
            }
            game.finish()
            val outcome = game.runTurn(turn)
            if (change == "none") {
                assertTrue(outcome is TrpgTurnOutcome.Committed)
                assertEquals(1, game.save.headSeq)
                assertTrue(game.state.clues.isEmpty())
            } else {
                val expected = if (change == "draft") "DRAFT_MISMATCH" else "PROPOSAL_MISMATCH"
                assertEquals(expected, (outcome as TrpgTurnOutcome.Failed).errorCode)
                assertEquals(0, game.save.headSeq)
            }
            assertEquals(20, game.faces.single())
        }
    }

    @Test
    fun oldUnboundDraftCanResumeOnlyTheUniqueLocalMatch() = runTest {
        val template = StoryDefinitionV1.starter()
        val old = template.copy(actions = template.actions.mapValues { it.value.copy(gate = null) })
        val game = Game(old)
        game.start()
        val original = requireNotNull(game.repository.storyRevision)
        val wrong = game.legacyDraft("读信")
        game.propose(wrong, "walk-alley")
        assertEquals("PROPOSAL_MISMATCH", (game.runTurn(wrong) as TrpgTurnOutcome.Failed).errorCode)
        val correct = game.legacyDraft("READ-LETTER")
        game.faces.add(20)
        game.propose(correct, "read-letter", "read-letter-check")
        game.finish()
        assertTrue(game.runTurn(correct) is TrpgTurnOutcome.Committed)
        assertEquals("cipher-note", game.state.clues.single().clueId)
        assertEquals(original, game.repository.storyRevision)
    }

    @Test
    fun duplicateLabelsAreAmbiguousButOptionIdIsDistinctFromActionId() = runTest {
        val base = StoryDefinitionV1.starter()
        val game = Game(base.copy(actions = base.actions + mapOf(
            "walk-alley" to base.actions.getValue("walk-alley").copy(optionId = "rest", text = "行动"),
            "rest" to base.actions.getValue("rest").copy(optionId = "pause", text = "行动"),
        )))
        game.start()
        assertNull(game.options().matchPlayerInput("行动"))
        val old = game.legacyDraft("行动")
        assertEquals("OPTION_UNAVAILABLE", (game.runTurn(old) as TrpgTurnOutcome.Failed).errorCode)
        assertEquals(0, game.generator.dispatchCalls)
        game.play("rest")
        assertEquals("archive", game.state.locationId)
        game.play("pause")
        assertEquals("archive", game.state.locationId)
    }
}
