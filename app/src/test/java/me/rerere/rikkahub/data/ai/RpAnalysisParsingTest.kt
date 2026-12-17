package me.rerere.rikkahub.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RpAnalysisParsingTest {
    @Test
    fun `extract preserves all fourteen numbered fields and real newlines`() {
        val raw = (1..14).joinToString("\n") { number ->
            "$number. 字段$number：这是第${number}项内容"
        }

        val result = extractRpAnalysisFields(raw, strict = true)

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

        val result = extractRpAnalysisFields(raw, strict = true)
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

        val result = extractRpAnalysisFields(raw, strict = true)

        assertEquals((1..13).toSet(), rpReviewFieldNumbers(result))
        assertEquals(13, rpReviewFieldNumbers(result).size)
    }

    @Test
    fun `streaming preview keeps unnumbered text until fields appear`() {
        val partial = "正在分析当前轮次"

        assertEquals(partial, extractRpAnalysisFields(partial, strict = false))
        assertEquals("", extractRpAnalysisFields(partial, strict = true))
    }
}
