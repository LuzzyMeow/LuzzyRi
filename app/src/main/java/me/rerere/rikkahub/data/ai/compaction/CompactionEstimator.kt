package me.rerere.rikkahub.data.ai.compaction

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.rtk.RtkCompressor

object CompactionEstimator {
    fun estimateMessage(message: UIMessage): Double =
        message.parts.sumOf { part ->
            when (part) {
                is UIMessagePart.Text -> RtkCompressor.estimateTokens(part.text)
                is UIMessagePart.Reasoning -> RtkCompressor.estimateTokens(part.reasoning)
                is UIMessagePart.Tool -> {
                    RtkCompressor.estimateTokens(part.toolName) +
                        RtkCompressor.estimateTokens(part.input) +
                        part.output.sumOf { output ->
                            when (output) {
                                is UIMessagePart.Text -> RtkCompressor.estimateTokens(output.text)
                                is UIMessagePart.Reasoning -> RtkCompressor.estimateTokens(output.reasoning)
                                is UIMessagePart.Image -> 256.0
                                is UIMessagePart.Video,
                                is UIMessagePart.Audio,
                                is UIMessagePart.Document -> 80.0
                                else -> 0.0
                            }
                        }
                }
                is UIMessagePart.ServerTool -> {
                    RtkCompressor.estimateTokens(part.toolName) +
                        RtkCompressor.estimateTokens(part.input?.toString().orEmpty()) +
                        RtkCompressor.estimateTokens(part.output?.toString().orEmpty())
                }
                is UIMessagePart.Image -> 256.0
                is UIMessagePart.Video,
                is UIMessagePart.Audio,
                is UIMessagePart.Document -> 80.0
                is UIMessagePart.Notice -> RtkCompressor.estimateTokens(part.text)
                else -> 0.0
            }
        }

    fun estimateMessages(messages: List<UIMessage>): Double =
        messages.sumOf(::estimateMessage)
}
