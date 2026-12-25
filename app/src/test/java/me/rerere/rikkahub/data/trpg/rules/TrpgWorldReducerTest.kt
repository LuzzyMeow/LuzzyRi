package me.rerere.rikkahub.data.trpg.rules

import me.rerere.rikkahub.data.trpg.domain.Attributes
import me.rerere.rikkahub.data.trpg.domain.CanonicalJson
import me.rerere.rikkahub.data.trpg.domain.Difficulty
import me.rerere.rikkahub.data.trpg.domain.PcBuildV1
import me.rerere.rikkahub.data.trpg.domain.ProjectionV1
import me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1
import me.rerere.rikkahub.data.trpg.domain.TrpgCheckRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgWorldReducerTest {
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
        assertTrue(options.getValue("leave-harbor").isAvailable)
        assertFalse(options.getValue("use-flare").isAvailable)
    }

    @Test
    fun starterStoryCanAdvanceAcrossChaptersAndReachItsPinnedEnding() {
        val reducer = TrpgWorldReducer(StoryDefinitionV1.starter())
        val projection = projection()
        val initial = reducer.initialState(projection)
        val leaveHarbor = reducer.advance(
            initial,
            baseSeq = 0,
            baseHash = "base-hash",
            projection = projection,
            action = StoryDefinitionV1.starter().actions.getValue("leave-harbor"),
        ) as ReducerResult.Applied
        val lightLighthouse = reducer.advance(
            leaveHarbor.plan.afterState,
            baseSeq = 1,
            baseHash = leaveHarbor.plan.afterHash,
            projection = projection,
            action = StoryDefinitionV1.starter().actions.getValue("use-flare"),
        ) as ReducerResult.Applied

        assertEquals("chapter-lighthouse", lightLighthouse.plan.openedChapter)
        assertEquals("chapter-lighthouse", lightLighthouse.plan.afterState.activeChapterId)
        assertEquals(2, lightLighthouse.plan.afterState.playNo)
        val ending = reducer.advance(
            lightLighthouse.plan.afterState,
            baseSeq = 2,
            baseHash = lightLighthouse.plan.afterHash,
            projection = projection,
            action = StoryDefinitionV1.starter().actions.getValue("return-at-dawn"),
        ) as ReducerResult.Applied

        assertEquals("dawn-return", ending.plan.endingId)
        assertEquals(null, ending.plan.afterState.activeChapterId)
        assertEquals("dawn-return", ending.plan.afterState.terminal?.endingId)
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
