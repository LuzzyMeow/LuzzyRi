package me.rerere.rikkahub.data.trpg.rules

import me.rerere.rikkahub.data.trpg.domain.ActionGateV1
import me.rerere.rikkahub.data.trpg.domain.ActionIntentV1
import me.rerere.rikkahub.data.trpg.domain.Attributes
import me.rerere.rikkahub.data.trpg.domain.ChapterDefV1
import me.rerere.rikkahub.data.trpg.domain.ChapterOutcome
import me.rerere.rikkahub.data.trpg.domain.CheckDegree
import me.rerere.rikkahub.data.trpg.domain.CheckRequestV1
import me.rerere.rikkahub.data.trpg.domain.CanonicalJson
import me.rerere.rikkahub.data.trpg.domain.ConditionV1
import me.rerere.rikkahub.data.trpg.domain.Difficulty
import me.rerere.rikkahub.data.trpg.domain.PcBuildV1
import me.rerere.rikkahub.data.trpg.domain.ProjectionV1
import me.rerere.rikkahub.data.trpg.domain.ResourceKind
import me.rerere.rikkahub.data.trpg.domain.SaveStateV1
import me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1
import me.rerere.rikkahub.data.trpg.domain.TrpgCheckRules
import me.rerere.rikkahub.data.trpg.domain.TypedEffectOp
import me.rerere.rikkahub.data.trpg.domain.TypedEffectV1
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgWorldReducerTest {
    @Test
    fun sharedSignalsApplyOnlyToTheCurrentChapterAndRespectOtherGates() {
        val first = TypedEffectV1(TypedEffectOp.CHAPTER_SIGNAL, chapterId = "a", chapterSignal = ChapterOutcome.COMPLETED)
        val second = first.copy(chapterId = "b", chapterSignal = ChapterOutcome.PARTIAL)
        val shared = ActionIntentV1(
            actionId = "cross", fromLocationId = "harbor", gate = ActionGateV1(condition = ConditionV1(minHp = 2)),
            effects = listOf(second, TypedEffectV1(TypedEffectOp.RESOURCE_DELTA, resource = ResourceKind.HP, delta = -1), first),
        )
        val single = shared.copy(actionId = "once", effects = listOf(first))
        val story = StoryDefinitionV1.starter().copy(
            initialChapterId = "a",
            chapters = listOf(
                ChapterDefV1("a", releaseNodeId = "harbor", successors = listOf("b")),
                ChapterDefV1("b", releaseNodeId = "harbor", successors = listOf("c")),
                ChapterDefV1("c", releaseNodeId = "harbor"),
            ),
            actions = mapOf("cross" to shared, "once" to single),
        )
        val reducer = TrpgWorldReducer(story)
        val pc = projection()
        val start = reducer.initialState(pc)
        fun available(state: SaveStateV1, action: ActionIntentV1) =
            reducer.availableOptions(state).single { it.actionId == action.actionId }.isAvailable
        fun reject(state: SaveStateV1, action: ActionIntentV1) {
            assertFalse(available(state, action))
            val result = reducer.advance(state, state.playNo, "base", pc, action)
            assertEquals("FAILED_RULE:OPTION_UNAVAILABLE", (result as ReducerResult.Rejected).message)
        }
        reject(start.copy(locationId = "archive"), shared)
        reject(start.copy(hp = 1), shared)
        assertTrue(available(start, single))
        assertTrue(available(start, shared))
        val a = (reducer.advance(start, 0, "base", pc, shared) as ReducerResult.Applied).plan
        assertEquals("b", a.openedChapter)
        assertEquals(start.hp - 1, a.afterState.hp)
        assertEquals(ChapterOutcome.COMPLETED, a.afterState.chapterOutcomes.single { it.chapterId == "a" }.outcome)
        assertEquals(ChapterOutcome.ACTIVE, a.afterState.chapterOutcomes.single { it.chapterId == "b" }.outcome)
        reject(a.afterState, single)
        assertTrue(available(a.afterState, shared))
        val b = (reducer.advance(a.afterState, 1, a.afterHash, pc, shared) as ReducerResult.Applied).plan
        assertEquals("c", b.openedChapter)
        assertEquals(ChapterOutcome.PARTIAL, b.afterState.chapterOutcomes.single { it.chapterId == "b" }.outcome)
        assertEquals(a.afterState.chapterOutcomes.single { it.chapterId == "a" }, b.afterState.chapterOutcomes.single { it.chapterId == "a" })
        reject(b.afterState, shared)
    }

    @Test
    fun playbackSkipsLegacySelfEdgesAndAllowsAnExplicitEarlyEnding() {
        val template = StoryDefinitionV1.starter()
        val first = template.chapters.first()
        val legacy = template.copy(chapters = listOf(
            first.copy(successors = listOf(first.chapterId) + first.successors), template.chapters.last(),
        ))
        assertTrue(runCatching { legacy.requireValid() }.isFailure)
        val pc = projection()
        fun light(story: StoryDefinitionV1): WorldPlanV1 {
            val reducer = TrpgWorldReducer(story)
            val state = reducer.initialState(pc).copy(locationId = "lighthouse")
            return (reducer.advance(state, 1, "base", pc, story.actions.getValue("use-flare")) as ReducerResult.Applied).plan
        }
        assertEquals("chapter-lighthouse", light(legacy).openedChapter)
        val early = template.endings.first().copy(endingId = "early", condition = ConditionV1(flag = "lighthouse-lit"))
        assertEquals("early", light(legacy.copy(endings = listOf(early))).endingId)
        assertEquals("chapter-lighthouse", light(legacy.copy(endings = listOf(early.copy(chapterId = "chapter-lighthouse")))).openedChapter)
    }

    @Test
    fun starterDefinitionHashCoversMechanicsRatherThanOnlyCounts() {
        val story = StoryDefinitionV1.starter()
        val changed = story.copy(
            actions = story.actions + ("rest" to story.actions.getValue("rest").copy(text = "等待潮声")),
        )
        assertNotEquals(CanonicalJson.sha256(story), CanonicalJson.sha256(changed))
        story.requireValid()
    }

    @Test
    fun starterKeepsActionsPinnedAndLocationOptionsReachable() {
        val story = StoryDefinitionV1.starter()
        val reducer = TrpgWorldReducer(story)
        val state = reducer.initialState(projection())

        val options = reducer.availableOptions(state).associateBy { it.actionId }

        assertTrue(options.getValue("read-letter").isAvailable)
        assertTrue(options.getValue("walk-alley").isAvailable)
        assertFalse(options.getValue("leave-harbor").isAvailable)
        assertFalse(options.getValue("use-flare").isAvailable)
    }

    @Test
    fun oldPublishedTemplateRetainsHashAndCanFinishFromAnAlreadyReachedLighthouse() {
        val template = StoryDefinitionV1.starter()
        val story = template.copy(actions = template.actions.mapValues { it.value.copy(gate = null) })
        // Captured from the unmodified v2.6.1 domain classes.
        val hash = "0cad2ecd6d4b2946f842caa63a1682f6db63e26e972ea256ed7bc7f10370ca5d"
        assertEquals(hash, CanonicalJson.sha256(story))
        val reducer = TrpgWorldReducer(story)
        val projection = projection()
        val initial = reducer.initialState(projection)
        val oldState = initial.copy(locationId = "lighthouse", playNo = 1, flags = mapOf("dawn-returned" to true))
        assertTrue(reducer.advance(initial, 0, "base", projection, story.actions.getValue("leave-harbor")) is ReducerResult.Rejected)
        assertTrue(reducer.advance(oldState, 1, "base", projection, story.actions.getValue("return-at-dawn")) is ReducerResult.Rejected)
        val lightLighthouse = reducer.advance(
            oldState,
            baseSeq = 1,
            baseHash = "base",
            projection = projection,
            action = story.actions.getValue("use-flare"),
        ) as ReducerResult.Applied

        assertEquals("chapter-lighthouse", lightLighthouse.plan.openedChapter)
        assertEquals("chapter-lighthouse", lightLighthouse.plan.afterState.activeChapterId)
        assertEquals(2, lightLighthouse.plan.afterState.playNo)
        val ending = reducer.advance(
            lightLighthouse.plan.afterState,
            baseSeq = 2,
            baseHash = lightLighthouse.plan.afterHash,
            projection = projection,
            action = story.actions.getValue("return-at-dawn"),
        ) as ReducerResult.Applied

        assertEquals("dawn-return", ending.plan.endingId)
        assertEquals(null, ending.plan.afterState.activeChapterId)
        assertEquals("dawn-return", ending.plan.afterState.terminal?.endingId)
        assertEquals(hash, CanonicalJson.sha256(story))
    }

    @Test
    fun fromLocationAndChapterAreCheckedEvenWhenTargetIsAdjacentAndCardIsRenamed() {
        val story = StoryDefinitionV1.starter().copy(storyCardId = "other")
        val reducer = TrpgWorldReducer(story)
        val pc = projection().copy(storyCardId = story.storyCardId)
        val initial = reducer.initialState(pc)
        val lighthouse = initial.copy(locationId = "lighthouse")
        val second = (reducer.advance(lighthouse, 1, "base", pc, story.actions.getValue("use-flare")) as ReducerResult.Applied)
            .plan.afterState
        for ((state, actionId) in listOf(
            initial to "use-flare", // harbor and lighthouse are adjacent
            initial to "return-harbor", // target equals current location
            lighthouse to "return-at-dawn",
            second to "use-flare",
            second to "read-letter",
            initial.copy(activeChapterId = "chapter-lighthouse") to "rest",
        )) {
            assertFalse(reducer.availableOptions(state).single { it.actionId == actionId }.isAvailable)
            val result = reducer.advance(state, 2, "base", pc, story.actions.getValue(actionId))
            assertEquals("FAILED_RULE:OPTION_UNAVAILABLE", (result as ReducerResult.Rejected).message)
        }
    }

    @Test
    fun everyD20FaceRequiresAnAuthenticReceiptAndOnlySuccessGrantsActionEffects() {
        val template = StoryDefinitionV1.starter()
        val read = template.actions.getValue("read-letter")
        val action = read.copy(effects = read.effects + TypedEffectV1(
            op = TypedEffectOp.CHAPTER_SIGNAL, chapterId = template.initialChapterId, chapterSignal = ChapterOutcome.COMPLETED,
        ))
        val story = template.copy(
            actions = template.actions + (action.actionId to action),
            chapters = template.chapters.map { it.copy(completionConditions = emptyList()) },
        )
        val reducer = TrpgWorldReducer(story)
        val pc = projection()
        val initial = reducer.initialState(pc)
        val def = requireNotNull(action.checkDef)
        val request = CheckRequestV1(def, pc.attributes, pc.skillRanks, pc.storyRankCap)
        assertTrue(reducer.advance(initial, 0, "base", pc, action) is ReducerResult.Rejected)
        for (face in 1..20) {
            val roll = TrpgCheckRules.resolve(request, face, "roll")
            val receipts = mapOf(def.checkDefId to roll)
            val plan = (reducer.advance(initial, 0, "base", pc, action, receipts) as ReducerResult.Applied).plan
            val passed = face == 20 || (face != 1 && roll.total >= roll.dc)
            assertEquals(1, plan.playNo)
            assertEquals(passed, plan.afterState.clues.isNotEmpty())
            assertEquals(passed, plan.triggeredEvents.isNotEmpty())
            assertEquals(passed, plan.openedChapter != null)
            assertEquals(passed, plan.awardCandidates.isNotEmpty())
            val forged = roll.copy(degree = if (passed) CheckDegree.FAILURE else CheckDegree.SUCCESS)
            assertTrue(reducer.advance(initial, 0, "base", pc, action, mapOf(def.checkDefId to forged)) is ReducerResult.Rejected)
            assertTrue(reducer.advance(initial, 0, "base", pc, story.actions.getValue("rest"), receipts) is ReducerResult.Rejected)
        }
    }

    @Test
    fun failedChapterCannotBeConvertedToVictoryByHigherPriorityEnding() {
        val template = StoryDefinitionV1.starter()
        val story = template.copy(
            chapters = template.chapters.map { it.copy(failConditions = listOf(ConditionV1())) },
            endings = template.endings.map { it.copy(condition = ConditionV1()) },
        )
        val reducer = TrpgWorldReducer(story)
        val pc = projection()
        val plan = (reducer.advance(reducer.initialState(pc), 0, "base", pc, story.actions.getValue("rest"))
            as ReducerResult.Applied).plan
        assertEquals("lost-fog", plan.endingId)
        assertEquals(ChapterOutcome.FAILED, plan.afterState.chapterOutcomes.single().outcome)
        assertTrue(reducer.availableOptions(plan.afterState).isEmpty())
    }

    @Test
    fun reducerRejectsCallerModifiedEffectsEvenWhenActionIdIsKnown() {
        val story = StoryDefinitionV1.starter()
        val reducer = TrpgWorldReducer(story)
        val state = reducer.initialState(projection())
        val forged = story.actions.getValue("rest").copy(
            effects = listOf(
                me.rerere.rikkahub.data.trpg.domain.TypedEffectV1(
                    op = me.rerere.rikkahub.data.trpg.domain.TypedEffectOp.RESOURCE_DELTA,
                    resource = me.rerere.rikkahub.data.trpg.domain.ResourceKind.HP,
                    delta = 12,
                ),
            ),
        )

        val result = reducer.advance(state, 0, "base", projection(), forged)

        assertTrue(result is ReducerResult.Rejected)
        assertEquals("FAILED_RULE", (result as ReducerResult.Rejected).code)
    }

    private fun projection(): ProjectionV1 {
        val build = PcBuildV1(
            professionId = "scholar",
            attributes = Attributes(STR = 3, DEX = 3, INT = 3, PER = 3, WIL = 3),
            skills = mapOf("lore" to 1, "medicine" to 1),
            talentId = "keen_eyes",
            flawId = "reckless",
            kitId = "scholar_kit",
        )
        return ProjectionV1.fromBuild(
            build = build,
            pcId = "pc_test",
            pcRevision = 1,
            ledgerWatermark = 0,
            level = 1,
            storyCardId = "luzzy-starter",
            storyRevision = 1,
            difficulty = Difficulty.STANDARD,
            storyRankCap = TrpgCheckRules.rankCapForLevel(1),
        )
    }
}
