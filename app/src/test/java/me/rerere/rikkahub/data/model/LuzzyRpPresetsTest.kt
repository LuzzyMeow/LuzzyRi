package me.rerere.rikkahub.data.model

import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuzzyRpPresetsTest {
    @Test
    fun `mirrors all eighteen RP-Hub presets plus dynamic COT verbatim`() {
        val byId = LuzzyRpPresets.all.associateBy { it.id }

        assertEquals(19, LuzzyRpPresets.all.size)
        assertEquals(
            listOf(
                "破限",
                "破限预注入 · User 1",
                "破限预注入 · AI 1",
                "破限预注入 · User 2",
                "破限预注入 · AI 2",
                "防抢话",
                "防重复",
                "时间戳",
                "文风（抗八股）",
                "NSFW增强",
                "活人感",
                "剧情面板",
                "人格内核",
                "去User中心化",
                "防神化",
                "第三人称",
                "第二人称",
                "禁止规则",
                "COT",
            ),
            LuzzyRpPresets.all.map { it.name },
        )
        assertEquals("4ba6ff411988", byId.getValue(LuzzyRpPresets.core0Id).content.sha256())
        assertEquals("cdf82090cf50", byId.getValue(LuzzyRpPresets.core1Id).content.sha256())
        assertEquals("a44831c558c9", byId.getValue(LuzzyRpPresets.core2Id).content.sha256())
        assertEquals("a410709de3ef", byId.getValue(LuzzyRpPresets.core3Id).content.sha256())
        assertEquals("7847115ff0bb", byId.getValue(LuzzyRpPresets.core4Id).content.sha256())
        assertEquals("5b563378dcdf", byId.getValue(LuzzyRpPresets.antiRobberyId).content.sha256())
        assertEquals("f201e3185f26", byId.getValue(LuzzyRpPresets.antiRepeatId).content.sha256())
        assertEquals("b07a5c1b95d9", byId.getValue(LuzzyRpPresets.timestampId).content.sha256())
        assertEquals("b079a9e0f6dc", byId.getValue(LuzzyRpPresets.writingStyleId).content.sha256())
        assertEquals("3f41b7a8bf7d", byId.getValue(LuzzyRpPresets.nsfwId).content.sha256())
        assertEquals("7f5cacb011e6", byId.getValue(LuzzyRpPresets.lifelikeId).content.sha256())
        assertEquals("e985c1f7508e", byId.getValue(LuzzyRpPresets.storyPanelsId).content.sha256())
        assertEquals("1ec5b0470a95", byId.getValue(LuzzyRpPresets.personalityCoreId).content.sha256())
        assertEquals("a56fbaebd725", byId.getValue(LuzzyRpPresets.deUserCentricId).content.sha256())
        assertEquals("eedbd397e89a", byId.getValue(LuzzyRpPresets.antiDeificationId).content.sha256())
        assertEquals("82370002ad80", byId.getValue(LuzzyRpPresets.thirdId).content.sha256())
        assertEquals("367ede173584", byId.getValue(LuzzyRpPresets.secondId).content.sha256())
        assertEquals("70e9a5d2e833", byId.getValue(LuzzyRpPresets.prohibitedId).content.sha256())
        assertEquals("089b6a75a9ea", byId.getValue(LuzzyRpPresets.cotId).content.sha256())
        assertEquals(19, LuzzyRpPresets.allIds.size)
        assertEquals(17, LuzzyPresetRules.visible(LuzzyRpPresets.all).size)
    }

    @Test
    fun `dynamic COT variants match RP-Hub output hashes`() {
        val default = LuzzyRpPresets.buildCotPresetContent()
        val memory = LuzzyRpPresets.buildCotPresetContent(memoryEnabled = true)
        val thinking = LuzzyRpPresets.buildCotPresetContent(useThinkingOpening = true, memoryEnabled = true)
        val prefill = LuzzyRpPresets.buildCotPresetContent(
            prefillPhase = 1,
            prefillEnabled = true,
            prefillBaseContent = "基础内容",
        )

        assertEquals(721, default.length)
        assertEquals("089b6a75a9ea", default.sha256())
        assertEquals(884, memory.length)
        assertEquals("6a94b618a67e", memory.sha256())
        assertEquals(898, thinking.length)
        assertEquals("1a0c2ef86c38", thinking.sha256())
        assertEquals(325, prefill.length)
        assertEquals("ee59daaee36c", prefill.sha256())
    }

    @Test
    fun perspectiveIsExclusive() {
        val byId = LuzzyRpPresets.all.associateBy { it.id }

        assertTrue(byId.getValue(LuzzyRpPresets.core0Id).enabled)
        assertTrue(byId.getValue(LuzzyRpPresets.secondId).enabled)
        assertFalse(byId.getValue(LuzzyRpPresets.thirdId).enabled)

        val third = LuzzyRpPresets.applyPerspective(
            LuzzyRpPresets.all,
            NarrativePerspective.THIRD_PERSON,
        ).associateBy { it.id }
        assertFalse(third.getValue(LuzzyRpPresets.secondId).enabled)
        assertTrue(third.getValue(LuzzyRpPresets.thirdId).enabled)
        assertEquals(17, LuzzyPresetRules.visible(LuzzyRpPresets.all).size)
    }

    private fun String.sha256(): String =
        MessageDigest.getInstance("SHA-256")
            .digest(toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            .take(12)
}
