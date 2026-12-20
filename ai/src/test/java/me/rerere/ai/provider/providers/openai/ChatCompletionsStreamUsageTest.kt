package me.rerere.ai.provider.providers.openai

import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.StreamChunk
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatCompletionsStreamUsageTest {
    @Test
    fun `stream usage parses DeepSeek and OpenAI cached token dialects`() {
        val decoder = ChatCompletionsStreamDecoder()
        val deepSeek = decoder.accept(SseEvent(
            data = """{"id":"r1","model":"deepseek-chat","choices":[],"usage":{"prompt_tokens":100,"completion_tokens":5,"total_tokens":105,"prompt_cache_hit_tokens":80,"prompt_cache_miss_tokens":20}}"""
        )).chunks.filterIsInstance<StreamChunk.Usage>().single().usage
        val openAi = decoder.accept(SseEvent(
            data = """{"id":"r2","model":"gpt","choices":[],"usage":{"prompt_tokens":50,"completion_tokens":2,"total_tokens":52,"prompt_tokens_details":{"cached_tokens":30}}}"""
        )).chunks.filterIsInstance<StreamChunk.Usage>().single().usage
        val moonshot = decoder.accept(SseEvent(
            data = """{"id":"r3","model":"kimi","choices":[],"usage":{"prompt_tokens":9,"completion_tokens":1,"total_tokens":10,"cached_tokens":7}}"""
        )).chunks.filterIsInstance<StreamChunk.Usage>().single().usage
        val cacheWrite = decoder.accept(SseEvent(
            data = """{"id":"r4","model":"gpt","choices":[],"usage":{"prompt_tokens":50,"completion_tokens":2,"total_tokens":52,"prompt_tokens_details":{"cached_tokens":30,"cache_write_tokens":5}}}"""
        )).chunks.filterIsInstance<StreamChunk.Usage>().single().usage

        assertEquals(TokenUsage(promptTokens = 100, completionTokens = 5, cachedTokens = 80, totalTokens = 105), deepSeek)
        assertEquals(TokenUsage(promptTokens = 50, completionTokens = 2, cachedTokens = 30, totalTokens = 52), openAi)
        assertEquals(TokenUsage(promptTokens = 9, completionTokens = 1, cachedTokens = 7, totalTokens = 10), moonshot)
        assertEquals(
            TokenUsage(
                promptTokens = 50,
                completionTokens = 2,
                cachedTokens = 30,
                totalTokens = 52,
                cacheWriteTokens = 5,
            ),
            cacheWrite,
        )
    }
}
