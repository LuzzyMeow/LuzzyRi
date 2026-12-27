package me.rerere.ai.provider.trpg

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgChatPortTest {
    private fun route(
        endpoint: String = "https://api.example.com/v1/chat/completions",
        allowedKeyIds: List<String> = listOf("key-1"),
    ) = TrpgRouteSnapshotV1(
        providerId = "provider-1",
        endpoint = endpoint,
        apiModelId = "model-1",
        allowedKeyIds = allowedKeyIds,
        contextWindow = 32_000,
        verifiedAt = 1,
    )

    private fun call(
        id: String = "call-1",
        slot: Int = 0,
        name: String = "trpg_check",
        args: String = """{"checkRef":"check-1","checkDefId":"d"}""",
    ) = TrpgStrictToolCallV1(slot, id, name, args)

    private fun sse(payload: JsonObject): String = "data: $payload"

    private fun toolCallPayload(
        finishReason: String? = "tool_calls",
        arguments: String = """{"checkRef":"c1"}""",
    ): JsonObject = buildJsonObject {
        put("id", "r1")
        put("choices", buildJsonArray {
            add(buildJsonObject {
                put("index", 0)
                put("delta", buildJsonObject {
                    put("tool_calls", buildJsonArray {
                        add(buildJsonObject {
                            put("index", 0)
                            put("id", "c1")
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", "trpg_check")
                                put("arguments", arguments)
                            })
                        })
                    })
                })
                if (finishReason == null) put("finish_reason", JsonPrimitive(null as String?))
                else put("finish_reason", finishReason)
            })
        })
    }

    @Test
    fun `prepared body is deterministic and contains tool pairing`() {
        val tools = listOf(
            TrpgToolDefinitionV1(
                "trpg_read",
                "read public state",
                buildJsonObject { put("type", "object") },
            )
        )
        val messages = listOf(
            TrpgWireMessageV1.System("rules"),
            TrpgWireMessageV1.User("look around"),
            TrpgWireMessageV1.Assistant(toolCalls = listOf(TrpgWireToolCallV1("c1", "trpg_read", """{"saveId":"s1"}"""))),
            TrpgWireMessageV1.Tool("c1", "trpg_read", """{"ok":true}"""),
        )
        val first = TrpgChatPort.prepareChatV1(route(), messages, tools)
        val second = TrpgChatPort.prepareChatV1(route(), messages, tools)
        assertTrue(first.bodyBytes().contentEquals(second.bodyBytes()))
        val body = Json.parseToJsonElement(first.bodyBytes().decodeToString()).jsonObject
        assertEquals("true", body.getValue("stream").toString())
        assertEquals("model-1", body.getValue("model").toString().trim('"'))
        assertEquals(1, body.getValue("tools").toString().split("\"name\"", ignoreCase = false).size - 1)
    }

    @Test
    fun `rejects non-remote endpoints redirect and oversized body`() {
        val unsafe = listOf(
            "http://api.example.com/v1/chat",
            "https://user:pass@api.example.com/v1/chat",
            "https://api.example.com/v1/chat?key=secret",
            "https://api.example.com/v1/chat#x",
            "https://api.example.com/",
        )
        unsafe.forEach { endpoint ->
            val error = runCatching { route(endpoint = endpoint).requireValid() }.exceptionOrNull()
            assertTrue("$endpoint: $error", error != null)
        }
        val huge = "x".repeat(70_000)
        val failure = runCatching {
            TrpgChatPort.prepareChatV1(route(), listOf(TrpgWireMessageV1.User(huge)))
        }.exceptionOrNull()
        assertEquals("REQUEST_BODY_LIMIT", (failure as? TrpgSingleRequestException)?.code)
    }

    @Test
    fun `rejects unpaired tool result and over three slots`() {
        val unpaired = runCatching {
            TrpgChatPort.prepareChatV1(
                route(),
                listOf(TrpgWireMessageV1.Tool("c1", "trpg_read", "{}")),
                listOf(TrpgToolDefinitionV1("trpg_read", "d", buildJsonObject {})),
            )
        }.exceptionOrNull() as? TrpgSingleRequestException
        assertEquals("TOOL_PAIRING_INVALID", unpaired?.code)
        val fourTools = (1..4).map { TrpgToolDefinitionV1("t$it", "d", buildJsonObject {}) }
        val tooMany = runCatching {
            TrpgChatPort.prepareChatV1(route(), listOf(TrpgWireMessageV1.User("x")), fourTools)
        }.exceptionOrNull() as? TrpgSingleRequestException
        assertEquals("TOOL_SCHEMA_INVALID", tooMany?.code)
    }

    @Test
    fun `sse parser seals only unique finish plus done and returns complete tool args`() {
        val parser = StrictChatSseParser()
        parser.processLine("""data: {"id":"r1","choices":[{"index":0,"delta":{"content":"hi"},"finish_reason":null}]}""")
        parser.processLine("")
        parser.processLine("data: [DONE]")
        parser.processLine("")
        assertEquals(true, parser.terminalReached)
        val error = runCatching { parser.finish() }.exceptionOrNull() as? TrpgSingleRequestException
        assertEquals("EOF_WITHOUT_TERMINAL", error?.code)

        val complete = StrictChatSseParser()
        complete.processLine(sse(toolCallPayload()))
        complete.processLine("")
        complete.processLine("data: [DONE]")
        complete.processLine("")
        val response = complete.finish()
        assertEquals("c1", response.toolCalls.single().id)
        assertEquals("""{"checkRef":"c1"}""", response.toolCalls.single().argumentsJson)
        assertTrue(response.terminalSeen)
    }

    @Test
    fun `sse parser accepts null usage in intermediate chat chunks`() {
        val parser = StrictChatSseParser()
        parser.processLine(
            """data: {"id":"r1","choices":[{"index":0,"delta":{"role":"assistant","content":"你好"},"finish_reason":null}],"usage":null}"""
        )
        parser.processLine("")
        parser.processLine(
            """data: {"id":"r1","choices":[{"index":0,"delta":{"content":"。"},"finish_reason":null}],"usage":null}"""
        )
        parser.processLine("")
        parser.processLine(
            """data: {"id":"r1","choices":[{"index":0,"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":120,"completion_tokens":8,"total_tokens":128}}"""
        )
        parser.processLine("")
        parser.processLine("data: [DONE]")
        parser.processLine("")
        val response = parser.finish()
        assertEquals("你好。", response.text)
        assertEquals(120, response.usage?.promptTokens)
        assertEquals(8, response.usage?.completionTokens)
        assertEquals(128, response.usage?.totalTokens)
    }

    @Test
    fun `sse parser still rejects non-object non-null usage`() {
        val parser = StrictChatSseParser()
        val error = runCatching {
            parser.processLine(
                """data: {"id":"r1","choices":[{"index":0,"delta":{"content":"x"},"finish_reason":null}],"usage":"bad"}"""
            )
            parser.processLine("")
        }.exceptionOrNull() as? TrpgSingleRequestException
        assertEquals("USAGE_INVALID", error?.code)
    }

    @Test
    fun `sse parser tolerates null or blank tool name in follow-up argument chunks`() {
        val parser = StrictChatSseParser()
        parser.processLine(
            """data: {"id":"r1","choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"trpg_check","arguments":"{\"checkRef\":"}}]},"finish_reason":null}]}"""
        )
        parser.processLine("")
        parser.processLine(
            """data: {"id":"r1","choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":null,"arguments":"\"c1\"}"}}]},"finish_reason":null}]}"""
        )
        parser.processLine("")
        parser.processLine(
            """data: {"id":"r1","choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":""}}]},"finish_reason":"tool_calls"}]}"""
        )
        parser.processLine("")
        parser.processLine("data: [DONE]")
        parser.processLine("")
        val response = parser.finish()
        val call = response.toolCalls.single()
        assertEquals("trpg_check", call.name)
        assertEquals("""{"checkRef":"c1"}""", call.argumentsJson)
    }

    @Test
    fun `sse parser rejects eof duplicated finish reason and data after done`() {
        val incomplete = StrictChatSseParser()
        incomplete.processLine("""data: {"id":"r1","choices":[{"index":0,"delta":{"content":"hi"},"finish_reason":null}]}""")
        incomplete.processLine("")
        incomplete.processLine("data: [DONE]")
        incomplete.processLine("")
        assertEquals(
            "EOF_WITHOUT_TERMINAL",
            (runCatching { incomplete.finish() }.exceptionOrNull() as TrpgSingleRequestException).code,
        )

        val duplicate = StrictChatSseParser()
        duplicate.processLine("""data: {"id":"r1","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""")
        duplicate.processLine("")
        assertEquals(
            "DUPLICATE_FINISH_REASON",
            runCatching {
                duplicate.processLine("""data: {"id":"r1","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""")
                duplicate.processLine("")
            }.exceptionOrNull().let { (it as TrpgSingleRequestException).code },
        )

        val trailing = StrictChatSseParser()
        trailing.processLine("data: [DONE]")
        trailing.processLine("")
        assertEquals(
            "DATA_AFTER_TERMINAL",
            runCatching {
                trailing.processLine("""data: {"id":"r1","choices":[]}""")
            }.exceptionOrNull()?.let { (it as TrpgSingleRequestException).code } ?: "NO_ERROR",
        )
    }

    @Test
    fun `rejects key outside allowlist`() {
        val prepared = TrpgChatPort.prepareChatV1(route(), listOf(TrpgWireMessageV1.User("hi")))
        val error = runBlocking {
            runCatching {
                TrpgChatPort.executeChatOnce(okhttp3.OkHttpClient(), prepared, "not-allowed", "secret")
            }.exceptionOrNull() as? TrpgSingleRequestException
        }
        assertEquals("KEY_NOT_ALLOWED", error?.code)
    }
}
