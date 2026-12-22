package me.rerere.rikkahub.data.ai.compaction

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.rtk.RtkCompressor
import me.rerere.rikkahub.data.model.MessageNode
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CompactionCoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `budget uses weave ratios`() {
        val budget = CompactionBudgetCalculator.compute(200_000)
        assertEquals(160_000, budget.threshold)
        assertEquals(32_000, budget.retainTokens)
        assertTrue(CompactionBudgetCalculator.shouldCompact(160_000, budget))
    }

    @Test
    fun `budget uses threshold override and keeps hard limit and retain tokens`() {
        val budget = CompactionBudgetCalculator.compute(200_000, thresholdOverrideTokens = 120_000)

        assertEquals(200_000, budget.window)
        assertEquals(30_000, budget.headroom)
        assertEquals(120_000, budget.threshold)
        assertEquals(170_000, budget.hardLimit)
        assertEquals(32_000, budget.retainTokens)
        assertFalse(CompactionBudgetCalculator.shouldCompact(119_999, budget))
        assertTrue(CompactionBudgetCalculator.shouldCompact(120_000, budget))
        assertFalse(CompactionBudgetCalculator.needsSnip(169_999, budget))
        assertTrue(CompactionBudgetCalculator.needsSnip(170_000, budget))
    }

    @Test
    fun `budget clamps threshold override to the hard limit`() {
        val over = CompactionBudgetCalculator.compute(200_000, thresholdOverrideTokens = 999_999)
        assertEquals(170_000, over.threshold)
        assertTrue(CompactionBudgetCalculator.shouldCompact(170_000, over))
        assertTrue(CompactionBudgetCalculator.needsSnip(170_000, over))

        val smallWindow = CompactionBudgetCalculator.compute(100_000, thresholdOverrideTokens = 500_000)
        assertEquals(85_000, smallWindow.hardLimit)
        assertEquals(85_000, smallWindow.threshold)
    }

    @Test
    fun `budget ignores non-positive threshold overrides`() {
        val expected = CompactionBudgetCalculator.compute(200_000)

        assertEquals(expected, CompactionBudgetCalculator.compute(200_000, thresholdOverrideTokens = 0))
        assertEquals(expected, CompactionBudgetCalculator.compute(200_000, thresholdOverrideTokens = -1))
    }

    @Test
    fun `budget falls back to the default window for non-positive context lengths`() {
        val expected = CompactionBudgetCalculator.compute(200_000)

        assertEquals(expected, CompactionBudgetCalculator.compute(0))
        assertEquals(expected, CompactionBudgetCalculator.compute(-500))

        val overridden = CompactionBudgetCalculator.compute(0, thresholdOverrideTokens = 100_000)
        assertEquals(200_000, overridden.window)
        assertEquals(100_000, overridden.threshold)
        assertEquals(170_000, overridden.hardLimit)
        assertEquals(32_000, overridden.retainTokens)
    }

    @Test
    fun `budget remains safe for tiny windows and overrides`() {
        val tiny = CompactionBudgetCalculator.compute(1)
        assertEquals(1, tiny.window)
        assertEquals(1, tiny.threshold)
        assertEquals(1, tiny.hardLimit)
        assertEquals(8_192, tiny.retainTokens)

        val small = CompactionBudgetCalculator.compute(2_048, thresholdOverrideTokens = 50_000)
        assertEquals(1_024, small.hardLimit)
        assertEquals(1_024, small.threshold)
        assertEquals(8_192, small.retainTokens)
        assertTrue(CompactionBudgetCalculator.shouldCompact(1_024, small))
        assertTrue(CompactionBudgetCalculator.needsSnip(1_024, small))
    }

    @Test
    fun `mask replaces old large tool output`() {
        val big = "x".repeat(6_000)
        val tool = UIMessagePart.Tool(
            toolCallId = "call-1",
            toolName = "workspace_shell",
            input = "{}",
            output = listOf(UIMessagePart.Text(big)),
        )
        val messages = buildList {
            repeat(40) { index ->
                add(
                    if (index == 0) UIMessage(role = MessageRole.ASSISTANT, parts = listOf(tool))
                    else UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("message $index")))
                )
            }
        }
        val result = CompactionMasker.mask(messages)
        assertTrue(result.maskedCount > 0)
        val text = (result.messages.first().parts.single() as UIMessagePart.Tool)
            .output.filterIsInstance<UIMessagePart.Text>().single().text
        assertTrue(text.contains("[weave-mask"))
        assertTrue(text.length < big.length)
    }

    @Test
    fun `audit catches polarity loss`() {
        val source = listOf("必须保留 3 个文件，禁止删除旧日志")
        val summary = """
            ## 1. 用户的核心请求与意图
            - 保留 3 个文件
            ## 2. 关键技术概念
            （无）
            ## 3. 涉及的文件与代码
            （无）
            ## 4. 错误与修复
            （无）
            ## 5. 问题解决过程
            （无）
            ## 6. 全部用户消息
            [由引擎填充]
            ## 7. 待办任务
            （无）
            ## 8. 已完成的工作
            （无）
            ## 9. 继续工作所需的上下文
            （无）
        """.trimIndent()
        val result = CompactionAudit.audit(CompactionProfile.NORMAL, source, summary)
        assertFalse(result.ok)
        assertTrue(result.issues.any { it.startsWith("polarity") })
    }

    @Test
    fun `estimator counts reasoning and tool parameters`() {
        val reasoning = "想".repeat(400)
        val input = "x".repeat(400)
        val tool = UIMessagePart.Tool(
            toolCallId = "call-1",
            toolName = "workspace_shell",
            input = input,
            output = listOf(UIMessagePart.Text("y".repeat(400))),
        )
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Reasoning(reasoning = reasoning), tool),
        )

        val estimated = CompactionEstimator.estimateMessages(listOf(message))

        assertTrue(estimated >= RtkCompressor.estimateTokens(reasoning) + RtkCompressor.estimateTokens(input))
    }

    @Test
    fun `snip counts tool output when measuring context pressure and savings`() {
        val tool = UIMessagePart.Tool(
            toolCallId = "call-1",
            toolName = "workspace_shell",
            input = "{}",
            output = listOf(UIMessagePart.Text("x".repeat(30_000))),
        )
        val messages = listOf(
            UIMessage.user("start"),
            UIMessage(role = MessageRole.ASSISTANT, parts = listOf(tool)),
            UIMessage.user("z".repeat(40_000)),
            UIMessage.user("two"),
            UIMessage.user("three"),
        )

        val result = CompactionSnip.snip(messages)

        assertTrue(result.applied)
        assertTrue(result.savedTokens > NativeCompactionDefaults.SNIP_MIN_SAVINGS_TOKENS)
        val text = (result.messages[1].parts.single() as UIMessagePart.Tool)
            .output.filterIsInstance<UIMessagePart.Text>().single().text
        assertTrue(text.contains("[weave-snip"))
    }

    @Test
    fun `compaction stats do not double count repeated mask entries`() {
        val store = CompactionStatsStore(tempFolder.newFile("compaction-stats.json"))
        val first = MaskedTextEntry("message-1:call-1:0", savedChars = 100, savedTokens = 25.0)
        val second = MaskedTextEntry("message-2:call-2:0", savedChars = 60, savedTokens = 15.0)

        store.recordMask(listOf(first))
        store.recordMask(listOf(first))
        store.recordMask(listOf(first, second))

        val snapshot = store.stats.value
        assertEquals(2, snapshot.maskCount)
        assertEquals(160L, snapshot.maskSavedChars)
    }

    @Test
    fun `context overflow detection follows the cause chain`() {
        val error = RuntimeException(
            "request failed",
            IOException("This model's maximum context length is 65536 tokens"),
        )

        assertTrue(error.isContextOverflowError())
        assertTrue(
            RuntimeException("""{"error":{"code":"context_length_exceeded","message":"too long"}}""")
                .isContextOverflowError()
        )
        assertFalse(RuntimeException("invalid tool arguments").isContextOverflowError())
    }

    @Test
    fun `audit accepts a complete checkpoint`() {
        val source = listOf("请保留 3 个文件，不要删除旧日志")
        val summary = """
            ## 1. 用户的核心请求与意图
            保留 3 个文件，不要删除旧日志。
            ## 2. 关键技术概念
            （无）
            ## 3. 涉及的文件与代码
            （无）
            ## 4. 错误与修复
            （无）
            ## 5. 问题解决过程
            （无）
            ## 6. 全部用户消息
            [由引擎填充]
            ## 7. 待办任务
            （无）
            ## 8. 已完成的工作
            （无）
            ## 9. 继续工作所需的上下文
            （无）
        """.trimIndent()
        val result = CompactionAudit.audit(CompactionProfile.NORMAL, source, summary)
        assertTrue(result.issues.joinToString(), result.ok)
    }

    @Test
    fun `audit ignores english words that merely contain markers`() {
        val source = listOf("The user posted a picture of a sunset today")
        val summary = WeaveSummaryPrompt.requiredHeadings(CompactionProfile.NORMAL, true)
            .joinToString("\n") { "$it\n（无）" }

        val result = CompactionAudit.audit(CompactionProfile.NORMAL, source, summary)

        assertTrue(result.issues.joinToString(), result.ok)
    }

    @Test
    fun `prompt has nine headings and engine fills section six`() {
        val prompt = WeaveSummaryPrompt.build(CompactionProfile.NORMAL, "", "zh-CN")
        assertTrue(prompt.contains("## 1."))
        assertTrue(prompt.contains("## 9."))
        val materialized = WeaveSummaryPrompt.materializeUserSection(
            """
            ## 5. 问题解决过程
            （无）
            ## 6. 全部用户消息
            [由引擎填充]
            ## 7. 待办任务
            （无）
            """.trimIndent(),
            listOf("原始用户消息"),
        )
        assertTrue(materialized.contains("原始用户消息"))
    }

    @Test
    fun `archive round trips nodes`() {
        val archive = CompactionArchive(tempFolder.newFolder("compaction"))
        val nodes = listOf(
            MessageNode(messages = listOf(UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("hello\nworld")))))
        )
        val entry = archive.write("conv-1", "checkpoint-1", 0, 0, nodes)
        assertTrue(entry != null)
        val read = archive.read("conv-1", "checkpoint-1")
        assertEquals(1, read?.size)
        assertTrue(archive.lineText("conv-1", "checkpoint-1", "world")?.contains("world") == true)
    }

    @Test
    fun `deleting a checkpoint removes it from manifest and leaves other archives`() {
        val archive = CompactionArchive(tempFolder.newFolder("compaction-delete"))
        val node = MessageNode(messages = listOf(UIMessage.user("archive")))
        archive.write("conv", "one", 0, 0, listOf(node))
        archive.write("conv", "two", 1, 1, listOf(node))

        archive.delete("conv", "one")

        assertEquals(listOf("two"), archive.list("conv").map { it.checkpointId })
        assertEquals(null, archive.read("conv", "one"))
        assertEquals(1, archive.read("conv", "two")?.size)
    }

    @Test
    fun `deleting the last checkpoint removes the conversation archive directory`() {
        val root = tempFolder.newFolder("compaction-last-delete")
        val archive = CompactionArchive(root)
        archive.write("conv", "one", 0, 0, listOf(MessageNode(messages = listOf(UIMessage.user("archive")))))

        archive.delete("conv", "one")

        assertEquals(false, java.io.File(root, "conv").exists())
    }

    @Test
    fun `archive read rejects checkpoint ids outside the conversation manifest`() {
        val archive = CompactionArchive(tempFolder.newFolder("compaction-isolation"))
        val nodes = listOf(
            MessageNode(messages = listOf(UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("private")))))
        )
        archive.write("conv-2", "checkpoint-2", 0, 0, nodes)

        assertEquals(null, archive.read("conv-1", "../conv-2/checkpoint-2"))
    }

    @Test
    fun `archive exposes tool output text`() {
        val archive = CompactionArchive(tempFolder.newFolder("compaction-tool"))
        val tool = UIMessagePart.Tool(
            toolCallId = "call-1",
            toolName = "workspace_shell",
            input = "{}",
            output = listOf(UIMessagePart.Text("build failed: boom")),
        )
        val nodes = listOf(
            MessageNode(messages = listOf(UIMessage(role = MessageRole.ASSISTANT, parts = listOf(tool))))
        )

        assertTrue(archive.write("conv-2", "checkpoint-2", 0, 0, nodes) != null)
        assertTrue(archive.lineText("conv-2", "checkpoint-2", "boom")?.contains("boom") == true)
    }
}
