package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RpAnalysisParsingTest {
    @Test
    fun `extract preserves all fourteen numbered fields and real newlines`() {
        val raw = (1..14).joinToString("\n") { number ->
            "$number. 字段$number：这是第${number}项内容"
        }

        val result = extractRpAnalysisFields(raw)

        assertEquals(raw, result)
        assertEquals((1..14).toSet(), rpReviewFieldNumbers(result))
        assertFalse(result.contains("\${number}"))
        assertFalse(result.contains("\\n"))
    }

    @Test
    fun `extract normalizes common markdown numbering and ignores surrounding prose`() {
        val raw = buildString {
            appendLine("先分析当前场景。")
            appendLine("**1.** 叙事风格与视角：第一人称")
            appendLine("2) 时间与角色状态变化：夜晚")
            appendLine("- **3.** 关系、边界与双方能动性：保持边界")
            appendLine("4、场景与感官信息：雨声")
            appendLine("5. 姿态、动作与物理连续性：站在门边")
            appendLine("6. 用户明示内容与可能意图：等待回应")
            appendLine("7. 角色可知的外部知识：仅限听到的信息")
            appendLine("8. 相关前文、承诺和角色设定：已承诺保密")
            appendLine("9. 角色性格与合理变化：谨慎")
            appendLine("10. 各角色的信息边界：互不知情")
            appendLine("11. 角色心理如何影响选择：先观察再行动")
            appendLine("12. 回复构成与格式约束：不输出正文")
            appendLine("13. 已存在且未解决的伏笔：未送达的信")
            appendLine("14. 因果、时间、知识、行动和关系一致性：一致")
            appendLine("这里是不应进入分析节点的正文。")
        }

        val result = extractRpAnalysisFields(raw)
        val lines = result.lines()

        assertEquals(14, lines.size)
        assertEquals((1..14).toSet(), rpReviewFieldNumbers(result))
        assertEquals("1. 叙事风格与视角：第一人称", lines.first())
        assertEquals("3. 关系、边界与双方能动性：保持边界", lines[2])
        assertEquals("14. 因果、时间、知识、行动和关系一致性：一致", lines.last())
        assertFalse(result.contains("这里是不应进入分析节点的正文。"))
        assertFalse(result.contains("**"))
    }

    @Test
    fun `incomplete field set does not pass review validation`() {
        val raw = (1..13).joinToString("\n") { number -> "$number. 字段内容$number" }

        val result = extractRpAnalysisFields(raw)

        assertEquals((1..13).toSet(), rpReviewFieldNumbers(result))
        assertEquals(13, rpReviewFieldNumbers(result).size)
    }

    @Test
    fun `unnumbered prose never appears in the RP analysis node`() {
        val partial = "正在分析当前轮次"

        assertEquals("", extractRpAnalysisFields(partial))
        assertEquals(
            "",
            extractRpAnalysisFields("第2日 20:00\n\n他推开门，雨声顺着走廊漫进来。"),
        )
    }

    @Test
    fun `analysis prompt is appended after existing system content and repeated in final user directive`() {
        val messages = listOf(
            UIMessage.system("角色卡和原有系统设置"),
            UIMessage.user("本轮输入"),
        )

        val result = applyRpRequestPrompt(
            messages = messages,
            rpEnhancementPrompt = "只输出十四项 RP 分析",
            rpAnalysisPhase = true,
        )

        val systemText = result.first { it.role == MessageRole.SYSTEM }.toText()
        assertTrue(systemText.startsWith("角色卡和原有系统设置"))
        assertTrue(systemText.endsWith("只输出十四项 RP 分析"))
        assertEquals(messages.size, result.size)
        assertEquals(MessageRole.USER, result.last().role)
        assertTrue(result.last().toText().startsWith("本轮输入"))
        assertTrue(result.last().toText().contains("<rp_analysis_only>"))
        assertTrue(result.last().toText().contains("14 行"))
        assertEquals(14, RP_ENHANCEMENT_FIELDS.size)
    }

    @Test
    fun `analysis token limit raises low values and preserves configured boundaries`() {
        assertEquals(1024, rpAnalysisMaxTokens(128) ?: -1)
        assertEquals(4096, rpAnalysisMaxTokens(4096) ?: -1)
        assertNull(rpAnalysisMaxTokens(null))
    }

    @Test
    fun `final response prompt does not add an analysis only user directive`() {
        val messages = listOf(
            UIMessage.system("角色卡"),
            UIMessage.user("本轮输入"),
        )

        val result = applyRpRequestPrompt(
            messages = messages,
            rpEnhancementPrompt = "生成最终正文",
            rpAnalysisPhase = false,
        )

        assertEquals(messages.size, result.size)
        assertTrue(result.first().toText().endsWith("生成最终正文"))
        assertFalse(result.last().toText().contains("<rp_analysis_only>"))
    }

    @Test
    fun `retry prompt names missing fields and still asks for all fourteen`() {
        val prompt = rpEnhancementRetryRequest(missingFields = listOf(3, 11))

        assertTrue(prompt.contains("3. 关系、边界与双方能动性"))
        assertTrue(prompt.contains("11. 角色心理如何影响选择"))
        assertTrue(prompt.contains("14. 因果、时间、知识、行动和关系一致性"))
        assertTrue(prompt.contains("本步骤只输出以上 14 行"))
    }
}
