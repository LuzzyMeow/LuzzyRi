package me.rerere.ai.provider.providers.claude

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.StreamChunk
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class ClaudeCacheTtlUsageTest {
    @Test
    fun streamingMessageStartParsesFiveMinuteAndOneHourCacheBuckets() {
        val decoder = ClaudeStreamDecoder()
        val body = """{"type":"message_start","message":{"id":"msg_2","model":"claude-test","usage":{"input_tokens":10,"cache_read_input_tokens":6,"cache_creation_input_tokens":8,"cache_creation":{"ephemeral_5m_input_tokens":5,"ephemeral_1h_input_tokens":3},"output_tokens":1}}}"""

        val usage = decoder.accept(SseEvent(event = "message_start", data = body)).chunks
            .filterIsInstance<StreamChunk.Usage>()
            .single()

        assertEquals(8, usage.usage.cacheWriteTokens)
        assertEquals(mapOf(5 to 5, 60 to 3), usage.usage.cacheWriteTtlTokens)
    }

    @Test
    fun nonStreamingResponseParsesFiveMinuteAndOneHourCacheBuckets() {
        val provider = ClaudeProvider(OkHttpClient())
        val method = ClaudeProvider::class.java.getDeclaredMethod("parseTokenUsage", JsonObject::class.java)
        method.isAccessible = true
        val body = Json.parseToJsonElement(
            """{"usage":{"input_tokens":10,"cache_read_input_tokens":6,"cache_creation_input_tokens":8,"cache_creation":{"ephemeral_5m_input_tokens":5,"ephemeral_1h_input_tokens":3},"output_tokens":4}}"""
        ).jsonObject

        val usage = method.invoke(provider, body) as TokenUsage

        assertEquals(8, usage.cacheWriteTokens)
        assertEquals(mapOf(5 to 5, 60 to 3), usage.cacheWriteTtlTokens)
    }
}
