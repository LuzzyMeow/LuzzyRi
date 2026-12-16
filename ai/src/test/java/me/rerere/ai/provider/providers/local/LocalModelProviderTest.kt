package me.rerere.ai.provider.providers.local

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import me.rerere.ai.local.llamacpp.FinishReason
import me.rerere.ai.local.llamacpp.JniLlamaCppEngine
import me.rerere.ai.local.llamacpp.LlamaCppBridge
import me.rerere.ai.local.llamacpp.LlamaCppEngine
import me.rerere.ai.local.llamacpp.LlamaCppError
import me.rerere.ai.local.llamacpp.LlamaCppEvent
import me.rerere.ai.local.llamacpp.LlamaCppNativeFinish
import me.rerere.ai.local.llamacpp.LlamaCppNativeParams
import me.rerere.ai.local.llamacpp.LlamaCppEmbeddingRequest
import me.rerere.ai.local.llamacpp.LlamaCppEmbeddingResult
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ToolChoiceMode
import me.rerere.ai.local.llamacpp.LlamaCppRequest
import me.rerere.ai.local.llamacpp.toNativeParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providerName
import me.rerere.ai.provider.supportsBuiltInSearch
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.HttpException
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class LocalModelProviderTest {
    private val setting = ProviderSetting.OpenAI(backend = ProviderBackend.LOCAL_LLAMA_CPP)
    private val params = TextGenerationParams(Model(modelId = "qwen"))
    private val installed = InstalledLocalModel("qwen", "Qwen", "/models/qwen.gguf")
    private val resolver = object : InstalledLocalModelResolver {
        override suspend fun listInstalled() = listOf(installed)
        override suspend fun resolve(modelId: String): InstalledLocalModel {
            if (modelId != installed.id) throw LocalModelProviderException(LocalModelProviderError.NOT_INSTALLED, "missing")
            return installed
        }
    }

    @Test
    fun installedEmbeddingModelIsListedAndRoutesToEngine() = runBlocking {
        val embedding = InstalledLocalModel("qwen-embedding", "Qwen Embedding", "/models/embedding.gguf", type = ModelType.EMBEDDING)
        val embeddingResolver = object : InstalledLocalModelResolver {
            override suspend fun listInstalled() = listOf(embedding)
            override suspend fun resolve(modelId: String) = embedding
        }
        var requested: LlamaCppEmbeddingRequest? = null
        val provider = LocalModelProvider(embeddingResolver, object : LlamaCppEngine {
            override fun generate(request: LlamaCppRequest): Flow<LlamaCppEvent> = flowOf()
            override suspend fun embed(request: LlamaCppEmbeddingRequest): LlamaCppEmbeddingResult {
                requested = request
                return LlamaCppEmbeddingResult(floatArrayOf(0.6f, 0.8f), 2, me.rerere.ai.local.llamacpp.LlamaCppPoolingType.MEAN)
            }
        })
        val listed = provider.listModels(setting).single()
        assertEquals(ModelType.EMBEDDING, listed.type)
        val result = provider.generateEmbedding(setting, EmbeddingGenerationParams(listed, listOf("中文")))
        assertEquals(listOf(0.6f, 0.8f), result.embeddings.single())
        assertEquals("/models/embedding.gguf", requested!!.modelPath)
        assertEquals("中文", requested!!.text)
    }

    @Test
    fun installedModelsHaveStableIdsAndTextCapabilities() = runBlocking {
        val provider = LocalModelProvider(resolver, engine { flowOf() })
        val first = provider.listModels(setting).single()
        assertEquals(first, provider.listModels(setting).single())
        assertEquals("qwen", first.modelId)
        assertEquals(4096, first.contextLength)
        assertTrue(first.abilities.isEmpty())
        assertTrue(first.tools.isEmpty())
    }

    @Test
    fun unavailableModelsFailBeforeCallingEngine() = runBlocking {
        for (code in listOf(LocalModelProviderError.NOT_INSTALLED, LocalModelProviderError.UNVERIFIED)) {
            val unavailable = object : InstalledLocalModelResolver {
                override suspend fun listInstalled() = emptyList<InstalledLocalModel>()
                override suspend fun resolve(modelId: String): InstalledLocalModel = throw LocalModelProviderException(code, "not ready")
            }
            val provider = LocalModelProvider(unavailable, engine { throw AssertionError("engine invoked") })
            assertTrue(provider.listModels(setting).isEmpty())
            assertEquals(code, failure { provider.streamText(setting, listOf(UIMessage.user("hi")), params).toList() }.code)
            assertEquals(code, failure {
                provider.generateEmbedding(setting, EmbeddingGenerationParams(params.model, listOf("中文")))
            }.code)
        }
    }

    @Test
    fun mapsSystemHistoryAndSamplingWithoutFlatteningRoles() = runBlocking {
        var request: LlamaCppRequest? = null
        val provider = LocalModelProvider(resolver, engine {
            request = it
            flowOf(LlamaCppEvent.Finished(FinishReason.END_OF_TEXT, 0))
        })
        val messages = listOf(UIMessage.system("system"), UIMessage.user("first"), UIMessage.assistant("answer"), UIMessage.user("next"))
        provider.streamText(setting, messages, params.copy(temperature = 0.3f, topP = 0.7f, maxTokens = 12)).toList()
        assertEquals(listOf("system", "user", "assistant", "user"), request!!.chatMessages.map { it.role })
        assertEquals(listOf("system", "first", "answer", "next"), request!!.chatMessages.map { it.content })
        assertEquals("/models/qwen.gguf", request!!.modelPath)
        assertEquals(0.3f, request!!.temperature, 0f)
        assertEquals(0.7f, request!!.topP, 0f)
        assertEquals(12, request!!.maxTokens)
        assertTrue(request!!.applyChatTemplate)
        assertEquals(request!!.chatMessages, request!!.toNativeParams().chatMessages)
    }

    @Test
    fun modelLevelSamplingWinsOverRequestAndReachesNativeParams() = runBlocking {
        var request: LlamaCppRequest? = null
        val provider = LocalModelProvider(resolver, engine {
            request = it
            flowOf(LlamaCppEvent.Finished(FinishReason.END_OF_TEXT, 0))
        })
        // 模型页（本地模型详情）里保存的采样参数：优先级高于角色设置（请求级）。
        val model = Model(
            modelId = "qwen",
            localSampling = LocalSamplingSettings(
                temperature = 0.3f,
                topP = 0.6f,
                topK = 12,
                repeatPenalty = 1.15f,
                maxTokens = 77,
            ),
        )
        val requestParams = TextGenerationParams(
            model = model,
            temperature = 0.9f,
            topP = 0.9f,
            maxTokens = 500,
        )
        provider.streamText(setting, listOf(UIMessage.user("hi")), requestParams).toList()

        val sent = request!!
        assertEquals(0.3f, sent.temperature, 0f)
        assertEquals(0.6f, sent.topP, 0f)
        assertEquals(12, sent.topK)
        assertEquals(1.15f, sent.repeatPenalty, 0f)
        assertEquals(77, sent.maxTokens)

        // 透传到 native 契约：topK / repeatPenalty 也必须出现在 LlamaCppNativeParams 里。
        val native = sent.toNativeParams()
        assertEquals(0.3f, native.temperature, 0f)
        assertEquals(0.6f, native.topP, 0f)
        assertEquals(12, native.topK)
        assertEquals(1.15f, native.repeatPenalty, 0f)
        assertEquals(77, native.nPredict)
    }

    @Test
    fun unsetModelSamplingKeepsExistingDefaultsAndRequestValues() = runBlocking {
        var request: LlamaCppRequest? = null
        val provider = LocalModelProvider(resolver, engine {
            request = it
            flowOf(LlamaCppEvent.Finished(FinishReason.END_OF_TEXT, 0))
        })
        // 没有 localSampling、请求里也没有采样参数：必须与改动前完全一致的默认值。
        provider.streamText(setting, listOf(UIMessage.user("hi")), params).toList()
        val sent = request!!
        assertEquals(LlamaCppRequest.DEFAULT_TEMPERATURE, sent.temperature, 0f)
        assertEquals(LlamaCppRequest.DEFAULT_TOP_P, sent.topP, 0f)
        assertEquals(LlamaCppRequest.DEFAULT_TOP_K, sent.topK)
        assertEquals(1f, sent.repeatPenalty, 0f)
        assertEquals(LlamaCppRequest.DEFAULT_MAX_TOKENS, sent.maxTokens)
        assertEquals(1f, sent.toNativeParams().repeatPenalty, 0f)
    }

    @Test
    fun unsetModelFieldsFallBackToRequestThenDefaults() = runBlocking {
        var request: LlamaCppRequest? = null
        val provider = LocalModelProvider(resolver, engine {
            request = it
            flowOf(LlamaCppEvent.Finished(FinishReason.END_OF_TEXT, 0))
        })
        // 只调了 temperature：其余字段仍取请求级（topP）或默认值（topK / repeatPenalty）。
        val model = Model(modelId = "qwen", localSampling = LocalSamplingSettings(temperature = 0.2f))
        provider.streamText(
            setting,
            listOf(UIMessage.user("hi")),
            params.copy(model = model, temperature = 0.9f, topP = 0.8f, maxTokens = 33),
        ).toList()
        val sent = request!!
        assertEquals(0.2f, sent.temperature, 0f)
        assertEquals(0.8f, sent.topP, 0f)
        assertEquals(LlamaCppRequest.DEFAULT_TOP_K, sent.topK)
        assertEquals(1f, sent.repeatPenalty, 0f)
        assertEquals(33, sent.maxTokens)
    }

    @Test
    fun outOfRangeModelSamplingIsDroppedBeforeItReachesNative() = runBlocking {
        var request: LlamaCppRequest? = null
        val provider = LocalModelProvider(resolver, engine {
            request = it
            flowOf(LlamaCppEvent.Finished(FinishReason.END_OF_TEXT, 0))
        })
        val model = Model(
            modelId = "qwen",
            localSampling = LocalSamplingSettings(temperature = 9f, topK = 0, repeatPenalty = 7f, maxTokens = -3),
        )
        provider.streamText(setting, listOf(UIMessage.user("hi")), params.copy(model = model)).toList()
        val sent = request!!
        assertEquals(LlamaCppRequest.DEFAULT_TEMPERATURE, sent.temperature, 0f)
        assertEquals(LlamaCppRequest.DEFAULT_TOP_K, sent.topK)
        assertEquals(1f, sent.repeatPenalty, 0f)
        assertEquals(LlamaCppRequest.DEFAULT_MAX_TOKENS, sent.maxTokens)
    }

    @Test
    fun streamsTokensInOrderWithOneStartEndAndFinish() = runBlocking {
        val provider = LocalModelProvider(resolver, engine {
            flowOf(LlamaCppEvent.Token("你"), LlamaCppEvent.Token("好"), LlamaCppEvent.Finished(FinishReason.END_OF_TEXT, 2))
        })
        val chunks = provider.streamText(setting, listOf(UIMessage.user("hi")), params).toList()
        assertTrue(chunks.first() is StreamChunk.TextStart)
        assertEquals(listOf("你", "好"), chunks.filterIsInstance<StreamChunk.TextDelta>().map { it.text })
        val id = (chunks.first() as StreamChunk.TextStart).id
        assertTrue(chunks.filterIsInstance<StreamChunk.TextDelta>().all { it.id == id })
        assertEquals(StreamChunk.TextEnd(id), chunks[chunks.lastIndex - 1])
        assertEquals("stop", (chunks.last() as StreamChunk.Finish).finishReason)
        assertEquals("qwen", (chunks.last() as StreamChunk.Finish).model)
    }

    @Test
    fun finishReasonsAndNonStreamingResultMatchProviderContract() = runBlocking {
        for (reason in FinishReason.entries) {
            val provider = LocalModelProvider(resolver, engine {
                flowOf(LlamaCppEvent.Token("reply"), LlamaCppEvent.Finished(reason, 1))
            })
            val result = provider.generateText(setting, listOf(UIMessage.user("hi")), params)
            assertEquals("reply", result.message.toText())
            assertEquals(if (reason == FinishReason.MAX_TOKENS) "length" else "stop", result.finishReason)
        }
    }

    @Test
    fun cancellationPropagatesToJniBridgeAndReleasesHandle() = runBlocking {
        val waiting = CompletableDeferred<Unit>()
        var cancelled = 0
        var closed = 0
        val bridge = object : LlamaCppBridge {
            override suspend fun open(params: LlamaCppNativeParams) = 1L
            override suspend fun nextToken(handle: Long): String? {
                waiting.complete(Unit)
                awaitCancellation()
            }
            override suspend fun finish(handle: Long) = LlamaCppNativeFinish(0, 0)
            override fun cancel(handle: Long) { cancelled++ }
            override fun close(handle: Long) { closed++ }
        }
        val provider = LocalModelProvider(resolver, JniLlamaCppEngine(bridge))
        val job = launch { provider.streamText(setting, listOf(UIMessage.user("hi")), params).collect() }
        waiting.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(1, cancelled)
        assertEquals(1, closed)
    }

    @Test
    fun nativeErrorsRetainCategoryCauseAndProviderExceptionType() = runBlocking {
        val cases = listOf(
            LlamaCppError.ModelLoad("load") to LocalModelProviderError.MODEL_LOAD,
            LlamaCppError.ContextOverflow("ctx") to LocalModelProviderError.CONTEXT_OVERFLOW,
            LlamaCppError.InvalidRequest("request") to LocalModelProviderError.INVALID_REQUEST,
            LlamaCppError.Unavailable("unavailable") to LocalModelProviderError.UNAVAILABLE,
            LlamaCppError.Protocol("protocol") to LocalModelProviderError.PROTOCOL,
            LlamaCppError.Backend("backend") to LocalModelProviderError.BACKEND,
        )
        for ((cause, code) in cases) {
            val provider = LocalModelProvider(resolver, engine { flowOf(LlamaCppEvent.Failed(cause)) })
            val error = failure { provider.streamText(setting, listOf(UIMessage.user("hi")), params).toList() }
            assertEquals(code, error.code)
            assertSame(cause, error.cause)
            assertTrue(error is HttpException)
        }
    }

    @Test
    fun concurrentRequestsForSameModelKeepIndependentStreams() = runBlocking {
        val entered = AtomicInteger()
        val bothEntered = CompletableDeferred<Unit>()
        val provider = LocalModelProvider(resolver, engine { request ->
            flow {
                if (entered.incrementAndGet() == 2) bothEntered.complete(Unit)
                bothEntered.await()
                emit(LlamaCppEvent.Token(request.chatMessages.single().content))
                emit(LlamaCppEvent.Finished(FinishReason.END_OF_TEXT, 1))
            }
        })
        val results = listOf("one", "two").map { text ->
            async { provider.generateText(setting, listOf(UIMessage.user(text)), params) }
        }.awaitAll()
        assertEquals(listOf("one", "two"), results.map { it.message.toText() })
        assertNotEquals(results[0].id, results[1].id)
    }

    @Test
    fun oldSettingsDefaultToRemoteAndLocalSettingsRoundTrip() {
        val old = Json.decodeFromString<ProviderSetting>("""{"type":"openai","apiKey":"key"}""") as ProviderSetting.OpenAI
        assertEquals(ProviderBackend.REMOTE, old.backend)
        assertEquals("key", old.apiKey)
        val restored = Json.decodeFromString<ProviderSetting>(Json.encodeToString<ProviderSetting>(setting)) as ProviderSetting.OpenAI
        assertEquals(ProviderBackend.LOCAL_LLAMA_CPP, restored.backend)
        assertEquals("local", restored.backend.providerName())
        assertEquals("openai", old.backend.providerName())
        assertFalse(restored.supportsBuiltInSearch)
    }

    @Test
    fun streamWithoutTerminalEventFailsExplicitly() = runBlocking {
        val provider = LocalModelProvider(resolver, engine { flowOf(LlamaCppEvent.Token("partial")) })
        assertEquals(LocalModelProviderError.PROTOCOL, failure {
            provider.streamText(setting, listOf(UIMessage.user("hi")), params).toList()
        }.code)
    }

    @Test
    fun toolsWithAutoChoiceAreIgnoredAndOnlyPlainTextIsSent() = runBlocking {
        var request: LlamaCppRequest? = null
        val provider = LocalModelProvider(resolver, engine {
            request = it
            flowOf(LlamaCppEvent.Token("ok"), LlamaCppEvent.Finished(FinishReason.END_OF_TEXT, 1))
        })
        // app 侧 ChatToolFactory 每次都会挂默认工具，AUTO 下必须忽略而不是报错
        val chunks = provider.streamText(
            setting,
            listOf(UIMessage.system("sys"), UIMessage.user("hi")),
            params.copy(tools = listOf(todoTool(), presentFileTool())),
        ).toList()
        assertEquals("ok", chunks.filterIsInstance<StreamChunk.TextDelta>().single().text)
        val sent = request!!
        assertEquals(listOf("system", "user"), sent.chatMessages.map { it.role })
        assertEquals(listOf("sys", "hi"), sent.chatMessages.map { it.content })
        // 只发纯文本对话，不携带任何工具定义字段
        assertEquals(sent.chatMessages, sent.toNativeParams().chatMessages)
    }

    @Test
    fun toolHistoryIsStrippedAndTextOrderIsKept() = runBlocking {
        var request: LlamaCppRequest? = null
        val provider = LocalModelProvider(resolver, engine {
            request = it
            flowOf(LlamaCppEvent.Finished(FinishReason.END_OF_TEXT, 0))
        })
        val messages = listOf(
            UIMessage.system("sys"),
            UIMessage.user("question"),
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    UIMessagePart.Text("calling"),
                    UIMessagePart.Tool(
                        toolCallId = "call-1",
                        toolName = "todo_add",
                        input = """{"text":"x"}""",
                        output = listOf(UIMessagePart.Text("tool output")),
                    ),
                    UIMessagePart.Text("done"),
                ),
            ),
            // 纯工具结果消息整条丢弃
            UIMessage(
                role = MessageRole.TOOL,
                parts = listOf(
                    UIMessagePart.Tool(
                        toolCallId = "call-1",
                        toolName = "todo_add",
                        input = "{}",
                        output = listOf(UIMessagePart.Text("result")),
                    ),
                ),
            ),
            // 图片附件被丢弃，只剩空投影 → 整条丢弃
            UIMessage(
                role = MessageRole.USER,
                parts = listOf(UIMessagePart.Image(url = "file:///image.png")),
            ),
            // Reasoning / Notice 丢弃，正文保留
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    UIMessagePart.Reasoning(reasoning = "thinking"),
                    UIMessagePart.Notice(title = "title", text = "notice"),
                    UIMessagePart.Text("final"),
                ),
            ),
            UIMessage.user("follow up"),
        )
        provider.streamText(setting, messages, params).toList()
        val sent = request!!
        assertEquals(listOf("system", "user", "assistant", "assistant", "user"), sent.chatMessages.map { it.role })
        // 顺序保持，工具/图片/Reasoning/Notice 不产生多余换行或空行
        assertEquals(listOf("sys", "question", "calling\ndone", "final", "follow up"), sent.chatMessages.map { it.content })
    }

    @Test
    fun requiredToolChoiceFailsExplicitly() = runBlocking {
        val provider = LocalModelProvider(resolver, engine { throw AssertionError("engine invoked") })
        val error = failure {
            provider.streamText(
                setting,
                listOf(UIMessage.user("hi")),
                params.copy(tools = listOf(todoTool()), toolChoice = ToolChoiceMode.REQUIRED),
            ).toList()
        }
        assertEquals(LocalModelProviderError.INVALID_REQUEST, error.code)
        assertTrue(error.message!!.contains("does not support forced tool calls"))
    }

    @Test
    fun builtInModelToolsFailSoUsersDoNotAssumeNetworkAccess() = runBlocking {
        val provider = LocalModelProvider(resolver, engine { throw AssertionError("engine invoked") })
        val error = failure {
            provider.streamText(
                setting,
                listOf(UIMessage.user("hi")),
                params.copy(model = Model(modelId = "qwen", tools = setOf(BuiltInTools.Search))),
            ).toList()
        }
        assertEquals(LocalModelProviderError.INVALID_REQUEST, error.code)
        assertTrue(error.message!!.contains("built-in tools"))
        assertTrue(error.message!!.contains("search"))
    }

    @Test
    fun historyWithoutAnyTextFailsExplicitly() = runBlocking {
        val provider = LocalModelProvider(resolver, engine { throw AssertionError("engine invoked") })
        val attachmentsOnly = listOf(
            UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Image(url = "file:///a.png"))),
            UIMessage(
                role = MessageRole.TOOL,
                parts = listOf(
                    UIMessagePart.Tool(
                        toolCallId = "c",
                        toolName = "t",
                        input = "{}",
                        output = listOf(UIMessagePart.Text("r")),
                    ),
                ),
            ),
            UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Reasoning(reasoning = "think"))),
        )
        val error = failure { provider.streamText(setting, attachmentsOnly, params).toList() }
        assertEquals(LocalModelProviderError.INVALID_REQUEST, error.code)
        assertTrue(error.message!!.contains("text content"))
    }

    @Test
    fun generateTextSharesTheSamePlainTextProjection() = runBlocking {
        val provider = LocalModelProvider(resolver, engine { request ->
            flowOf(LlamaCppEvent.Token(request.chatMessages.last().content), LlamaCppEvent.Finished(FinishReason.END_OF_TEXT, 1))
        })
        val messages = listOf(
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    UIMessagePart.Tool(toolCallId = "c", toolName = "t", input = "{}"),
                    UIMessagePart.Text("hello"),
                ),
            ),
            UIMessage.user("again"),
        )
        val result = provider.generateText(setting, messages, params.copy(tools = listOf(todoTool())))
        assertEquals("again", result.message.toText())
        assertEquals("stop", result.finishReason)
    }

    private fun todoTool() = Tool(name = "todo_add", description = "add todo", execute = { emptyList() })

    private fun presentFileTool() = Tool(name = "present_file", description = "present file", execute = { emptyList() })

    private fun engine(generate: (LlamaCppRequest) -> Flow<LlamaCppEvent>) = object : LlamaCppEngine {
        override fun generate(request: LlamaCppRequest) = generate.invoke(request)
    }

    private suspend fun failure(block: suspend () -> Unit): LocalModelProviderException {
        try { block() } catch (error: LocalModelProviderException) { return error }
        throw AssertionError("Expected local provider failure")
    }
}
