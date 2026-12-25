package me.rerere.rikkahub.data.trpg.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgDomainRulesTest {
    @Test
    fun canonicalJsonNormalizesStringsAndSortsKeysByCodePoint() {
        assertEquals("{\"a\":\"é\",\"z\":1}", CanonicalJson.encode(mapOf("z" to 1, "a" to "e\u0301")))
    }

    @Test
    fun canonicalJsonRejectsDuplicateKeysAfterNormalizationAndFloatingPoint() {
        assertThrows(IllegalArgumentException::class.java) {
            CanonicalJson.encode(mapOf("é" to 1, "e\u0301" to 2))
        }
        assertThrows(IllegalStateException::class.java) { CanonicalJson.encode(1.25) }
    }

    @Test
    fun domainHashesSeparateIdenticalPayloadsAcrossDomains() {
        assertNotEquals(
            CanonicalJson.domainHash("LZY/TRPG/STATE/v1", mapOf("hp" to 10)),
            CanonicalJson.domainHash("LZY/TRPG/INTENT/v1", mapOf("hp" to 10)),
        )
    }

    @Test
    fun freshAttributesRequireFivePointsAndKeepEachValueWithinTwoToFour() {
        val attributes = Attributes.fresh(mapOf(TrpgAttribute.STR to 2, TrpgAttribute.DEX to 1, TrpgAttribute.INT to 1, TrpgAttribute.WIL to 1))
        assertEquals(15, attributes.values().sum())
        assertEquals(4, attributes.STR)
        assertThrows(IllegalArgumentException::class.java) {
            Attributes.fresh(mapOf(TrpgAttribute.STR to 3, TrpgAttribute.DEX to 1, TrpgAttribute.INT to 1))
        }
    }

    @Test
    fun modifierComponentsClampBeforeAggregateCap() {
        val modifiers = ModifierBreakdown(equipment = 9, scene = 2, status = -9, talent = 2)
        assertEquals(listOf(2, 2, -2, 2), modifiers.clamped)
        assertEquals(4, modifiers.capped)
        assertEquals(-4, ModifierBreakdown(-9, -9, -9, -9).capped)
    }

    @Test
    fun naturalTwentyAndOneOverrideNumericThresholds() {
        assertEquals(CheckDegree.CRITICAL_SUCCESS, TrpgCheckRules.classifyDegree(20, 0, 25))
        assertEquals(CheckDegree.CRITICAL_FAILURE, TrpgCheckRules.classifyDegree(1, 100, 5))
    }

    @Test
    fun degreeThresholdsUseExceptionalAndMajorFailureAtTenPoints() {
        assertEquals(CheckDegree.EXCEPTIONAL_SUCCESS, TrpgCheckRules.classifyDegree(10, 24, 14))
        assertEquals(CheckDegree.SUCCESS, TrpgCheckRules.classifyDegree(10, 23, 14))
        assertEquals(CheckDegree.FAILURE, TrpgCheckRules.classifyDegree(10, 5, 14))
        assertEquals(CheckDegree.MAJOR_FAILURE, TrpgCheckRules.classifyDegree(10, 4, 14))
    }

    @Test
    fun checkResolutionClampsRankAndUsesFrozenCustomDc() {
        val receipt = TrpgCheckRules.resolve(
            request = CheckRequestV1(
                checkDef = CheckDefV1(
                    checkDefId = "dock_gate",
                    attribute = TrpgAttribute.PER,
                    skillId = "lore",
                    dc = 16,
                    customDcSource = "story:harbor-v1",
                ),
                attributes = Attributes(PER = 4),
                skillRanks = mapOf("lore" to 3),
                storyRankCap = 1,
                modifiers = CheckModifierInput(scene = 1),
            ),
            rawFace = 10,
            checkRef = "roll_1",
        )
        assertEquals(16, receipt.dc)
        assertEquals(1, receipt.skillRank)
        assertEquals(13, receipt.total)
        assertEquals(CheckDegree.FAILURE, receipt.degree)
    }

    @Test
    fun levelRankCapsAdvanceAtLevelsThreeAndFive() {
        assertEquals(1, TrpgCheckRules.rankCapForLevel(1))
        assertEquals(1, TrpgCheckRules.rankCapForLevel(2))
        assertEquals(2, TrpgCheckRules.rankCapForLevel(3))
        assertEquals(2, TrpgCheckRules.rankCapForLevel(4))
        assertEquals(3, TrpgCheckRules.rankCapForLevel(5))
    }

    @Test
    fun statusIsActiveFromNextPlayThroughItsExpiryPlay() {
        val status = ActiveStatus("pc", "steady", appliedOnPlayNo = 4, expireAfterPlayNo = 6)
        assertFalse(status.activeForCheckOn(4))
        assertTrue(status.activeForCheckOn(5))
        assertTrue(status.activeForCheckOn(6))
        assertTrue(status.expiresAfterCheckOn(6))
        assertFalse(status.activeForCheckOn(7))
    }

    @Test
    fun stateRejectsMoreThanFourEquippedInstances() {
        val state = SaveStateV1(
            hp = 10,
            mp = 5,
            san = 20,
            equipment = (1..5).map { index -> EquipmentInstance("item_$index", "sword_$index", "slot_$index") },
        )
        assertThrows(IllegalArgumentException::class.java) { state.requireValid() }
    }
}
