package me.rerere.ai.provider.providers.claude

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.UIMessage
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class ClaudeCacheUsageTest {
    @Test
    fun `streaming message_start cache tokens survive message_delta output-only usage`() {
        val decoder = ClaudeStreamDecoder()
        val handler = StreamChunkHandler(Model(modelId = "claude-test"))
        var messages = listOf(UIMessage.assistant(""))

        val start = """{"type":"message_start","message":{"id":"msg_1","model":"claude-test","usage":{"input_tokens":10,"cache_read_input_tokens":6,"cache_creation_input_tokens":2,"output_tokens":1}}}"""
        val delta = """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":4}}"""

        decoder.accept(SseEvent(event = "message_start", data = start)).chunks.forEach { chunk ->
            messages = handler.handle(messages, chunk)
        }
        decoder.accept(SseEvent(event = "message_delta", data = delta)).chunks.forEach { chunk ->
            messages = handler.handle(messages, chunk)
        }

        assertEquals(
            TokenUsage(
                promptTokens = 18,
                completionTokens = 4,
                cachedTokens = 6,
                totalTokens = 22,
                cacheWriteTokens = 2,
            ),
            messages.single().usage,
        )
    }

    @Test
    fun `non streaming usage includes cache read and cache creation in prompt tokens`() {
        val provider = ClaudeProvider(OkHttpClient())
        val method = ClaudeProvider::class.java.getDeclaredMethod("parseTokenUsage", JsonObject::class.java)
        method.isAccessible = true
        val body = Json.parseToJsonElement(
            """{"usage":{"input_tokens":10,"cache_read_input_tokens":6,"cache_creation_input_tokens":2,"output_tokens":4}}"""
        ).jsonObject

        val usage = method.invoke(provider, body) as TokenUsage

        assertEquals(
            TokenUsage(
                promptTokens = 18,
                completionTokens = 4,
                cachedTokens = 6,
                totalTokens = 22,
                cacheWriteTokens = 2,
            ),
            usage,
        )
    }
}
