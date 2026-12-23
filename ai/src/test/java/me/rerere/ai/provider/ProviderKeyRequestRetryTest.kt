package me.rerere.ai.provider

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.ai.ui.StreamChunk
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.uuid.Uuid

class ProviderKeyRequestRetryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val providerId = Uuid.parse("3de58b04-7ac6-4f25-8880-2e2638aeb1d6")
    private val firstKey = ProviderKeyEntry(
        id = Uuid.parse("11111111-1111-1111-1111-111111111111"),
        key = "sk-first-secret-ab12",
        protocol = ProviderProtocol.OPENAI_CHAT,
    )
    private val secondKey = ProviderKeyEntry(
        id = Uuid.parse("22222222-2222-2222-2222-222222222222"),
        key = "sk-second-secret-cd34",
        protocol = ProviderProtocol.OPENAI_RESPONSES,
    )

    private data class FakeResponse(val code: Int, val body: String, val contentType: String = "application/json")

    private class RecordingClient(private val respond: (Request) -> FakeResponse) {
        val requests = mutableListOf<Pair<String?, String>>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                synchronized(requests) {
                    requests += request.header("Authorization") to request.url.encodedPath
                }
                val result = respond(request)
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(result.code)
                    .message(if (result.code in 200..299) "OK" else "Provider error")
                    .header("Content-Type", result.contentType)
                    .body(result.body.toResponseBody(result.contentType.toMediaType()))
                    .build()
            }
            .build()
    }

    private fun runtime(
        client: OkHttpClient,
        usageSeed: Map<String, ProviderKeyUsage> = emptyMap(),
    ): ProviderKeyRuntime {
        val file = File(tempFolder.newFolder(), "provider-key-runtime.json")
        if (usageSeed.isNotEmpty()) file.writeText(Json.encodeToString(usageSeed))
        return ProviderKeyRuntime(file, client, acquireTimeoutMs = 250L, acquirePollMs = 10L)
    }

    private fun setting(vararg entries: ProviderKeyEntry) = ProviderSetting.OpenAI(
        id = providerId,
        name = "Test aggregate",
        baseUrl = "https://provider.test/v1",
        responsesPath = "/responses",
        keyEntries = entries.toList(),
    )

    private fun params(modelId: String = "restricted-model", priceConfig: ModelPriceConfig? = null) =
        TextGenerationParams(model = Model(modelId = modelId, priceConfig = priceConfig))

    private fun pricedModelConfig() = ModelPriceConfig(
        tiers = listOf(ModelPriceTier(inputPerMillion = 1.0, outputPerMillion = 2.0)),
    )

    @Test
    fun nonStreamFailureWithoutUsageDoesNotChargeFailedKeyAndSuccessChargesItsKey() = runBlocking {
        val fake = RecordingClient { request ->
            if (request.header("Authorization") == "Bearer " + firstKey.key) {
                permissionFailure()
            } else {
                FakeResponse(
                    code = 200,
                    body = """{"id":"response-1","model":"restricted-model","status":"completed","usage":{"input_tokens":200,"output_tokens":20},"output":[{"type":"message","content":[{"type":"output_text","text":"ok"}]}]}""",
                )
            }
        }
        val keyRuntime = runtime(fake.client)
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = keyRuntime,
        )

        provider.generateText(setting(firstKey, secondKey), emptyList(), params(priceConfig = pricedModelConfig()))

        assertEquals(0, keyRuntime.usageOf(providerId, firstKey.id).requests)
        assertEquals(1, keyRuntime.usageOf(providerId, secondKey.id).requests)
        assertEquals(240, keyRuntime.usageOf(providerId, secondKey.id).spentCnyMicros)
    }

    @Test
    fun streamFailureUsageStaysWithFailedKeyAndSuccessUsageStaysWithRetryKey() = runBlocking {
        val chatEntries = listOf(
            firstKey.copy(protocol = ProviderProtocol.OPENAI_CHAT),
            secondKey.copy(protocol = ProviderProtocol.OPENAI_CHAT),
        )
        val fake = RecordingClient { request ->
            if (request.header("Authorization") == "Bearer " + firstKey.key) {
                FakeResponse(
                    code = 200,
                    contentType = "text/event-stream",
                    body = """data: {"id":"chat-1","model":"restricted-model","choices":[],"usage":{"prompt_tokens":100,"completion_tokens":10}}""" + "\n\n" +
                        """data: {"error":{"type":"permission_error","code":"model_not_found","message":"This model is not available to this API key"}}""" + "\n\n",
                )
            } else {
                FakeResponse(
                    code = 200,
                    contentType = "text/event-stream",
                    body = """data: {"id":"chat-2","model":"restricted-model","choices":[{"index":0,"delta":{"role":"assistant","content":"done"},"finish_reason":null}]}""" + "\n\n" +
                        """data: {"id":"chat-2","model":"restricted-model","choices":[],"usage":{"prompt_tokens":200,"completion_tokens":0}}""" + "\n\n" +
                        """data: {"id":"chat-2","model":"restricted-model","choices":[],"usage":{"prompt_tokens":0,"completion_tokens":20}}""" + "\n\n" +
                        """data: {"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""" + "\n\n" +
                        "data: [DONE]\n\n",
                )
            }
        }
        val keyRuntime = runtime(fake.client)
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = keyRuntime,
        )

        provider.streamText(setting(*chatEntries.toTypedArray()), emptyList(), params(priceConfig = pricedModelConfig())).toList()

        assertEquals(1, keyRuntime.usageOf(providerId, firstKey.id).requests)
        assertEquals(120, keyRuntime.usageOf(providerId, firstKey.id).spentCnyMicros)
        assertEquals(1, keyRuntime.usageOf(providerId, secondKey.id).requests)
        assertEquals(240, keyRuntime.usageOf(providerId, secondKey.id).spentCnyMicros)
    }

    private fun permissionFailure() = FakeResponse(
        code = 403,
        body = """{"error":{"type":"permission_error","code":"model_not_found","message":"This model is not available to this API key"}}""",
    )

    private fun chatSuccess() = FakeResponse(
        code = 200,
        body = """{"id":"chat-1","model":"restricted-model","choices":[{"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}""",
    )

    private fun responsesSuccess() = FakeResponse(
        code = 200,
        body = """{"id":"response-1","model":"restricted-model","status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"ok"}]}]}""",
    )

    @Test
    fun `non-stream request retries through another protocol and remembers the working key for this model`() = runBlocking {
        val fake = RecordingClient { request ->
            when (request.header("Authorization")) {
                "Bearer ${firstKey.key}" -> permissionFailure()
                "Bearer ${secondKey.key}" -> responsesSuccess()
                else -> FakeResponse(401, """{"error":"invalid api key"}""")
            }
        }
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = runtime(fake.client),
        )

        val firstResult = provider.generateText(setting(firstKey, secondKey), emptyList(), params())
        val secondResult = provider.generateText(setting(firstKey, secondKey), emptyList(), params())

        assertEquals("restricted-model", firstResult.model)
        assertEquals("restricted-model", secondResult.model)
        assertEquals(
            listOf(
                "Bearer ${firstKey.key}" to "/v1/chat/completions",
                "Bearer ${secondKey.key}" to "/v1/responses",
                "Bearer ${secondKey.key}" to "/v1/responses",
            ),
            fake.requests,
        )
    }

    @Test
    fun `all keys failing returns provider reason and tries each key once`() = runBlocking {
        val fake = RecordingClient { permissionFailure() }
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = runtime(fake.client),
        )

        val failure = runCatching {
            provider.generateText(setting(firstKey, secondKey), emptyList(), params())
        }.exceptionOrNull()

        assertNotNull(failure)
        assertTrue(failure!!.message.orEmpty().contains("model_not_found"))
        assertTrue(failure.message.orEmpty().contains("2 API key attempt(s)"))
        assertFalse(failure.message.orEmpty().contains(firstKey.key))
        assertFalse(failure.message.orEmpty().contains(secondKey.key))
        assertEquals(2, fake.requests.size)
    }

    @Test
    fun `server error is not retried`() = runBlocking {
        val fake = RecordingClient { FakeResponse(500, """{"error":{"message":"temporary provider failure"}}""") }
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = runtime(fake.client),
        )

        val failure = runCatching {
            provider.generateText(setting(firstKey, secondKey), emptyList(), params())
        }.exceptionOrNull()

        assertTrue(failure?.message.orEmpty().contains("500"))
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun `fast model rotation retries server error with the next key`() = runBlocking {
        val fake = RecordingClient { request ->
            when (request.header("Authorization")) {
                "Bearer ${firstKey.key}" -> FakeResponse(500, """{"error":{"message":"temporary provider failure"}}""")
                "Bearer ${secondKey.key}" -> chatSuccess()
                else -> FakeResponse(401, """{"error":"invalid api key"}""")
            }
        }
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = runtime(fake.client),
        )
        val chatEntries = listOf(
            firstKey.copy(protocol = ProviderProtocol.OPENAI_CHAT),
            secondKey.copy(protocol = ProviderProtocol.OPENAI_CHAT),
        )

        val result = provider.generateText(
            setting(*chatEntries.toTypedArray()),
            emptyList(),
            params().copy(rotateKeysOnFailure = true),
        )

        assertEquals("ok", result.message.toText())
        assertEquals(
            listOf("Bearer ${firstKey.key}", "Bearer ${secondKey.key}"),
            fake.requests.map { it.first },
        )
    }

    @Test
    fun `fast model rotation reports the last safe error after all keys fail`() = runBlocking {
        val fake = RecordingClient { request ->
            if (request.header("Authorization") == "Bearer ${firstKey.key}") {
                FakeResponse(401, """{"error":{"message":"invalid key ${firstKey.key}"}}""")
            } else {
                FakeResponse(503, """{"error":{"message":"provider unavailable"}}""")
            }
        }
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = runtime(fake.client),
        )

        val failure = runCatching {
            provider.generateText(
                setting(
                    firstKey.copy(protocol = ProviderProtocol.OPENAI_CHAT),
                    secondKey.copy(protocol = ProviderProtocol.OPENAI_CHAT),
                ),
                emptyList(),
                params().copy(rotateKeysOnFailure = true),
            )
        }.exceptionOrNull()

        assertNotNull(failure)
        assertTrue(failure!!.message.orEmpty().contains("2 API key attempt(s)"))
        assertTrue(failure.message.orEmpty().contains("provider unavailable"))
        assertFalse(failure.message.orEmpty().contains(firstKey.key))
        assertFalse(failure.message.orEmpty().contains(secondKey.key))
        assertEquals(2, fake.requests.size)
    }

    @Test
    fun `fast model rotation retries streaming server error before any output`() = runBlocking {
        val fake = RecordingClient { request ->
            when (request.header("Authorization")) {
                "Bearer ${firstKey.key}" -> FakeResponse(500, """{"error":{"message":"temporary provider failure"}}""")
                "Bearer ${secondKey.key}" -> FakeResponse(
                    code = 200,
                    contentType = "text/event-stream",
                    body = """data: {"id":"chat-1","model":"restricted-model","choices":[{"index":0,"delta":{"role":"assistant","content":"hello"},"finish_reason":null}]}

data: {"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

data: [DONE]

""",
                )
                else -> FakeResponse(401, """{"error":"invalid api key"}""")
            }
        }
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = runtime(fake.client),
        )
        val chatEntries = listOf(
            firstKey.copy(protocol = ProviderProtocol.OPENAI_CHAT),
            secondKey.copy(protocol = ProviderProtocol.OPENAI_CHAT),
        )

        val chunks = provider.streamText(
            setting(*chatEntries.toTypedArray()),
            emptyList(),
            params().copy(rotateKeysOnFailure = true),
        ).toList()

        assertEquals("hello", chunks.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })
        assertEquals(
            listOf("Bearer ${firstKey.key}", "Bearer ${secondKey.key}"),
            fake.requests.map { it.first },
        )
    }

    @Test
    fun `stream retries before output and emits only the successful key chunks`() = runBlocking {
        val fake = RecordingClient { request ->
            if (request.header("Authorization") == "Bearer ${firstKey.key}") {
                FakeResponse(
                    code = 200,
                    contentType = "text/event-stream",
                    body = "data: " + """{"error":{"type":"permission_error","code":"model_not_found","message":"This model is not available to this API key"}}""" + System.lineSeparator() + System.lineSeparator(),
                )
            } else {
                FakeResponse(
                    code = 200,
                    contentType = "text/event-stream",
                    body = """data: {"id":"chat-1","model":"restricted-model","choices":[{"index":0,"delta":{"role":"assistant","content":"hello"},"finish_reason":null}]}

data: {"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

data: [DONE]

""",
                )
            }
        }
        val chatEntries = listOf(firstKey.copy(protocol = ProviderProtocol.OPENAI_CHAT), secondKey.copy(protocol = ProviderProtocol.OPENAI_CHAT))
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = runtime(fake.client),
        )

        val chunks = provider.streamText(setting(*chatEntries.toTypedArray()), emptyList(), params()).toList()

        assertEquals(listOf("Bearer ${firstKey.key}", "Bearer ${secondKey.key}"), fake.requests.map { it.first })
        assertEquals("hello", chunks.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })
        assertEquals(1, chunks.filterIsInstance<StreamChunk.TextStart>().size)
    }

    @Test
    fun `stream does not retry after any output has reached the caller`() = runBlocking {
        val fake = RecordingClient { request ->
            if (request.header("Authorization") == "Bearer ${firstKey.key}") {
                FakeResponse(
                    code = 200,
                    contentType = "text/event-stream",
                    body = """data: {"choices":[{"index":0,"delta":{"role":"assistant","content":"partial"},"finish_reason":null}]}

data: {"error":{"type":"invalid_api_key","message":"invalid api key"}}

""",
                )
            } else {
                chatSuccess()
            }
        }
        val chatEntries = listOf(firstKey.copy(protocol = ProviderProtocol.OPENAI_CHAT), secondKey.copy(protocol = ProviderProtocol.OPENAI_CHAT))
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = runtime(fake.client),
        )

        val chunks = mutableListOf<StreamChunk>()
        val failure = runCatching {
            provider.streamText(setting(*chatEntries.toTypedArray()), emptyList(), params()).collect { chunks += it }
        }.exceptionOrNull()

        assertNotNull(failure)
        assertEquals(1, fake.requests.size)
        assertEquals("partial", chunks.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })
    }

    @Test
    fun `runtime skips a key at its configured spend limit`() = runBlocking {
        val cappedKey = firstKey.copy(spendLimit = 1.0)
        val fake = RecordingClient { responsesSuccess() }
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = runtime(
                fake.client,
                usageSeed = mapOf(providerId.toString() + "/" + cappedKey.id to ProviderKeyUsage(spentCnyMicros = 1_000_000)),
            ),
        )

        provider.generateText(setting(cappedKey, secondKey), emptyList(), params())

        assertEquals(listOf("Bearer ${secondKey.key}"), fake.requests.map { it.first })
    }

    @Test
    fun disabledKeyIsNotAttempted() = runBlocking {
        val disabled = firstKey.copy(enabled = false)
        val available = secondKey.copy(protocol = ProviderProtocol.OPENAI_CHAT)
        val fake = RecordingClient { chatSuccess() }
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = runtime(fake.client),
        )

        provider.generateText(setting(disabled, available), emptyList(), params())

        assertEquals(listOf("Bearer " + available.key), fake.requests.map { it.first })
    }

    @Test
    fun busyKeyIsSkippedForAnotherAvailableKey() = runBlocking {
        val limited = firstKey.copy(protocol = ProviderProtocol.OPENAI_CHAT, maxConcurrency = 1)
        val available = secondKey.copy(protocol = ProviderProtocol.OPENAI_CHAT)
        val fake = RecordingClient { chatSuccess() }
        val keyRuntime = runtime(fake.client)
        val heldLease = keyRuntime.acquire(providerId, listOf(limited, available))
        val provider = me.rerere.ai.provider.providers.openai.OpenAIProvider(
            client = fake.client,
            keyRuntime = keyRuntime,
        )

        try {
            provider.generateText(setting(limited, available), emptyList(), params())
        } finally {
            heldLease.close()
        }

        assertEquals(listOf("Bearer " + available.key), fake.requests.map { it.first })
    }

    @Test
    fun changedKeyConfigurationClearsItsModelFailureMemory() {
        val keyRuntime = runtime(OkHttpClient())
        keyRuntime.recordModelFailure(providerId, "restricted-model", firstKey)

        assertEquals(
            listOf(secondKey.id),
            keyRuntime.candidatesForModel(providerId, "restricted-model", listOf(firstKey, secondKey)).map { it.id },
        )

        val replacedKey = firstKey.copy(key = "sk-replaced-key")
        assertEquals(
            listOf(firstKey.id, secondKey.id),
            keyRuntime.candidatesForModel(providerId, "restricted-model", listOf(replacedKey, secondKey)).map { it.id },
        )
    }

    @Test
    fun httpFailuresAreRetriedOnlyWhenTheyIdentifyAccessOrModelAvailability() {
        val unauthorized = me.rerere.ai.util.providerHttpFailure(401, "Unauthorized", null)
        val permissionDenied = me.rerere.ai.util.providerHttpFailure(
            403,
            """{"error":{"type":"permission_error","message":"model access denied"}}""",
            null,
        )
        val contentPolicy = me.rerere.ai.util.providerHttpFailure(
            403,
            """{"error":{"code":"content_policy","message":"content rejected by safety policy"}}""",
            null,
        )
        val invalidRequest = me.rerere.ai.util.providerHttpFailure(
            400,
            """{"error":{"type":"invalid_request_error","message":"invalid request format"}}""",
            null,
        )

        assertTrue(ProviderKeyFailureClassifier.shouldRetry(unauthorized))
        assertTrue(ProviderKeyFailureClassifier.shouldRetry(permissionDenied))
        assertFalse(ProviderKeyFailureClassifier.shouldRetry(contentPolicy))
        assertFalse(ProviderKeyFailureClassifier.shouldRetry(invalidRequest))
    }
}
