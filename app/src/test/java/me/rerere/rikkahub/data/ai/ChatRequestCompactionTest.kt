package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.compaction.CompactionEstimator
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRequestCompactionTest {
    private fun messagesWithLargeToolOutput(outputChars: Int = 6_000): List<UIMessage> {
        val tool = UIMessagePart.Tool(
            toolCallId = "call-1",
            toolName = "workspace_shell",
            input = "{}",
            output = listOf(UIMessagePart.Text("x".repeat(outputChars))),
        )
        return buildList {
            repeat(40) { index ->
                add(
                    if (index == 0) UIMessage(role = MessageRole.ASSISTANT, parts = listOf(tool))
                    else UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("message $index")))
                )
            }
        }
    }

    private fun model(contextLength: Int, thresholdTokens: Int? = null) = Model(
        contextLength = contextLength,
        compactionThresholdTokens = thresholdTokens,
    )

    private fun settings(
        thresholdTokens: Int? = null,
        legacyRatio: Float = 0.8f,
        enableAutoCompress: Boolean = true,
    ) = Settings(
        enableAutoCompress = enableAutoCompress,
        compactionThresholdTokens = thresholdTokens,
        autoCompressThreshold = legacyRatio,
    )

    private fun apply(
        messages: List<UIMessage>,
        memoryMode: AssistantMemoryMode,
        model: Model,
        settings: Settings,
    ): List<UIMessage> = applyWeaveCompaction(
        messages = messages,
        memoryMode = memoryMode,
        model = model,
        settings = settings,
        stats = null,
    )

    private fun assertMasked(result: List<UIMessage>) {
        val text = (result.first().parts.single() as UIMessagePart.Tool)
            .output.filterIsInstance<UIMessagePart.Text>().single().text
        assertTrue(text.contains("[weave-mask"))
    }

    @Test
    fun `roleplay memory keeps the rp hub context untouched`() {
        val messages = messagesWithLargeToolOutput()

        val result = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.RP,
            model = model(contextLength = 2_048, thresholdTokens = 1),
            settings = settings(thresholdTokens = 1, legacyRatio = 0.5f),
        )

        assertSame(messages, result)
    }

    @Test
    fun `normal memory masks old tool output on a small window`() {
        val messages = messagesWithLargeToolOutput()

        val result = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 2_048),
            settings = settings(),
        )

        assertMasked(result)
    }

    @Test
    fun `normal memory skips masking below the 200k default threshold`() {
        val messages = messagesWithLargeToolOutput()

        val result = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 200_000),
            settings = settings(),
        )

        assertSame(messages, result)
    }

    @Test
    fun `normal memory masks old tool output when a global custom threshold is reached`() {
        val messages = messagesWithLargeToolOutput()

        val result = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 200_000),
            settings = settings(thresholdTokens = 1_000),
        )

        assertMasked(result)
    }

    @Test
    fun `normal memory weave does not depend on enableAutoCompress`() {
        val messages = messagesWithLargeToolOutput()

        val result = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 2_048),
            settings = settings(enableAutoCompress = false),
        )

        assertMasked(result)
    }

    @Test
    fun `normal memory clamps custom thresholds to the window hard limit`() {
        val smallWindow = messagesWithLargeToolOutput()
        val clampedOnSmallWindow = apply(
            messages = smallWindow,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 2_048, thresholdTokens = 100_000),
            settings = settings(),
        )
        assertMasked(clampedOnSmallWindow)

        val largeMessages = messagesWithLargeToolOutput(outputChars = 32_000)
        val clampedOnEightK = apply(
            messages = largeMessages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 8_000, thresholdTokens = 999_999),
            settings = settings(),
        )
        assertMasked(clampedOnEightK)
    }

    @Test
    fun `normal memory resolves non-positive context length with the 200k fallback`() {
        val messages = messagesWithLargeToolOutput()

        val compacted = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 0, thresholdTokens = 1_000),
            settings = settings(),
        )
        assertMasked(compacted)

        val skipped = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = -500, thresholdTokens = 200_000),
            settings = settings(),
        )
        assertSame(messages, skipped)
    }

    @Test
    fun `normal memory applies model threshold before global threshold`() {
        val messages = messagesWithLargeToolOutput(outputChars = 24_000)
        val used = CompactionEstimator.estimateMessages(messages).toInt()
        val lowThreshold = used - 500
        val highThreshold = used + 500

        val modelWinsSkip = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 8_000, thresholdTokens = highThreshold),
            settings = settings(thresholdTokens = lowThreshold, legacyRatio = 0.7f),
        )
        assertSame(messages, modelWinsSkip)

        val modelWinsCompact = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 8_000, thresholdTokens = lowThreshold),
            settings = settings(thresholdTokens = highThreshold, legacyRatio = 0.7f),
        )
        assertMasked(modelWinsCompact)
    }

    @Test
    fun `normal memory applies global threshold before legacy ratio`() {
        val messages = messagesWithLargeToolOutput(outputChars = 24_000)
        val used = CompactionEstimator.estimateMessages(messages).toInt()

        val globalWins = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 8_000),
            settings = settings(thresholdTokens = used + 500, legacyRatio = 0.7f),
        )
        assertSame(messages, globalWins)

        val legacyFallback = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 8_000),
            settings = settings(thresholdTokens = null, legacyRatio = 0.7f),
        )
        assertMasked(legacyFallback)
    }

    @Test
    fun `normal memory applies legacy ratio before default ratio`() {
        val messages = messagesWithLargeToolOutput(outputChars = 24_000)

        val defaultSkips = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 8_000),
            settings = settings(legacyRatio = 0.8f),
        )
        assertSame(messages, defaultSkips)

        val legacyCompacts = apply(
            messages = messages,
            memoryMode = AssistantMemoryMode.NORMAL,
            model = model(contextLength = 8_000),
            settings = settings(legacyRatio = 0.7f),
        )
        assertMasked(legacyCompacts)
    }
}
