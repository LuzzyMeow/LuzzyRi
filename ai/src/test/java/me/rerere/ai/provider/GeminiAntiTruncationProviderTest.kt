package me.rerere.ai.provider

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiAntiTruncationProviderTest {
    @Test
    fun `adaptParams appends output_reply and forces it when no real tools exist`() {
        val provider = GeminiAntiTruncationProvider(FakeProvider(emptyList()))
        val model = Model(modelId = "gemini-2.5-flash")

        val noTools = provider.adaptParams(TextGenerationParams(model = model))
        assertEquals(listOf(OutputReplyTool.NAME), noTools.tools.map { it.name })
        assertEquals(OutputReplyTool.NAME, noTools.forcedToolName)
        assertTrue(ModelAbility.TOOL in noTools.model.abilities)
        val schema = Json.encodeToJsonElement(OutputReplyTool.tool.parameters()!!).jsonObject
        assertEquals(false, schema["additionalProperties"]!!.jsonPrimitive.boolean)
        assertEquals(
            listOf("content"),
            schema["required"]!!.jsonArray.map { it.jsonPrimitive.content },
        )

        val realTool = Tool(
            name = "search_web",
            description = "search",
            execute = { emptyList() },
        )
        val withTools = provider.adaptParams(
            TextGenerationParams(model = model, tools = listOf(realTool))
        )
        assertEquals(listOf("search_web", OutputReplyTool.NAME), withTools.tools.map { it.name })
        assertNull(withTools.forcedToolName)
        assertEquals(ToolChoiceMode.REQUIRED, withTools.toolChoice)
    }

    @Test
    fun `streams hidden output_reply arguments as visible text chunks`() = runBlocking {
        val delegate = FakeProvider(
            listOf(
                StreamChunk.ToolCallStart("call-1", OutputReplyTool.NAME),
                StreamChunk.ToolCallDelta("call-1", inputDelta = "{\"content\":\"你"),
                StreamChunk.ToolCallDelta("call-1", inputDelta = "好\\n"),
                StreamChunk.ToolCallDelta("call-1", inputDelta = "世界\"}"),
                StreamChunk.ToolCallEnd("call-1"),
                StreamChunk.Finish(finishReason = "stop"),
            )
        )
        val wrapper = GeminiAntiTruncationProvider(delegate)

        val chunks = wrapper.streamText(
            ProviderSetting.OpenAI(),
            listOf(UIMessage.user("hello")),
            TextGenerationParams(model = Model(modelId = "gemini-2.5-flash")),
        ).toList()

        assertEquals("你好\n世界", chunks.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })
        assertEquals(1, chunks.filterIsInstance<StreamChunk.TextStart>().size)
        assertEquals(1, chunks.filterIsInstance<StreamChunk.TextEnd>().size)
        assertTrue(chunks.none { it is StreamChunk.ToolCallStart || it is StreamChunk.ToolCallDelta })
        assertEquals(OutputReplyTool.NAME, delegate.capturedParams!!.forcedToolName)
        assertEquals("stop", chunks.filterIsInstance<StreamChunk.Finish>().single().finishReason)
    }

    @Test
    fun `tolerates truncated JSON and split unicode escapes`() = runBlocking {
        val split = FakeProvider(
            listOf(
                StreamChunk.ToolCallStart("call-1", OutputReplyTool.NAME),
                StreamChunk.ToolCallDelta("call-1", inputDelta = "{\"content\":\"A\\uD83D"),
                StreamChunk.ToolCallDelta("call-1", inputDelta = "\\uDE00"),
                StreamChunk.ToolCallEnd("call-1"),
                StreamChunk.Finish(finishReason = "stop"),
            )
        )
        val splitChunks = GeminiAntiTruncationProvider(split).streamText(
            ProviderSetting.OpenAI(),
            emptyList(),
            TextGenerationParams(model = Model(modelId = "gemini-2.5-flash")),
        ).toList()
        assertEquals("A😀", splitChunks.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })

        val truncated = FakeProvider(
            listOf(
                StreamChunk.ToolCallStart("call-1", OutputReplyTool.NAME),
                StreamChunk.ToolCallDelta("call-1", inputDelta = "{\"content\":\"截断正文"),
                StreamChunk.ToolCallEnd("call-1"),
                StreamChunk.Finish(finishReason = "length"),
            )
        )
        val truncatedChunks = GeminiAntiTruncationProvider(truncated).streamText(
            ProviderSetting.OpenAI(),
            emptyList(),
            TextGenerationParams(model = Model(modelId = "gemini-2.5-flash")),
        ).toList()
        assertEquals("截断正文", truncatedChunks.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })
    }

    @Test
    fun `retries empty responses up to three attempts`() = runBlocking {
        val delegate = FakeProvider(listOf(StreamChunk.Finish()))
        val wrapper = GeminiAntiTruncationProvider(delegate)

        val failure = runCatching {
            wrapper.streamText(
                ProviderSetting.OpenAI(),
                emptyList(),
                TextGenerationParams(model = Model(modelId = "gemini-2.5-flash")),
            ).toList()
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertTrue(failure!!.message.orEmpty().contains("抗截断"))
        assertEquals(3, delegate.calls)

        val emptyReply = FakeProvider(
            listOf(
                StreamChunk.ToolCallStart("reply", OutputReplyTool.NAME),
                StreamChunk.ToolCallDelta("reply", inputDelta = """{"content":""}"""),
                StreamChunk.ToolCallEnd("reply"),
                StreamChunk.Finish(),
            )
        )
        val emptyReplyFailure = runCatching {
            GeminiAntiTruncationProvider(emptyReply).streamText(
                ProviderSetting.OpenAI(),
                emptyList(),
                TextGenerationParams(model = Model(modelId = "gemini-2.5-flash")),
            ).toList()
        }.exceptionOrNull()
        assertTrue(emptyReplyFailure is IllegalStateException)
        assertTrue(emptyReplyFailure!!.message.orEmpty().contains("抗截断"))
        assertEquals(3, emptyReply.calls)

        val emptyGeneratedReply = FakeProvider(emptyList()).apply {
            generated = TextGenerationResult(
                id = "empty-reply",
                model = "gemini-2.5-flash",
                message = UIMessage(
                    role = MessageRole.ASSISTANT,
                    parts = listOf(
                        UIMessagePart.Tool(
                            toolCallId = "empty-reply-call",
                            toolName = OutputReplyTool.NAME,
                            input = """{"content":""}""",
                        )
                    ),
                ),
            )
        }
        val emptyGeneratedFailure = runCatching {
            GeminiAntiTruncationProvider(emptyGeneratedReply).generateText(
                ProviderSetting.OpenAI(),
                emptyList(),
                TextGenerationParams(model = Model(modelId = "gemini-2.5-flash")),
            )
        }.exceptionOrNull()
        assertTrue(emptyGeneratedFailure is IllegalStateException)
        assertTrue(emptyGeneratedFailure!!.message.orEmpty().contains("抗截断"))
        assertEquals(3, emptyGeneratedReply.calls)
    }

    @Test
    fun `plain text fallback and real tool chunks remain visible`() = runBlocking {
        val plain = FakeProvider(
            listOf(
                StreamChunk.TextStart("t"),
                StreamChunk.TextDelta("t", "普通正文"),
                StreamChunk.TextEnd("t"),
                StreamChunk.Finish(finishReason = "stop"),
            )
        )
        val plainChunks = GeminiAntiTruncationProvider(plain).streamText(
            ProviderSetting.OpenAI(),
            emptyList(),
            TextGenerationParams(model = Model(modelId = "gemini-2.5-flash")),
        ).toList()
        assertEquals("普通正文", plainChunks.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text })

        val realTool = FakeProvider(
            listOf(
                StreamChunk.ToolCallStart("tool-1", "output_"),
                StreamChunk.ToolCallDelta("tool-1", toolNameDelta = "format", inputDelta = "{}"),
                StreamChunk.ToolCallEnd("tool-1"),
                StreamChunk.Finish(finishReason = "tool_calls"),
            )
        )
        val toolChunks = GeminiAntiTruncationProvider(realTool).streamText(
            ProviderSetting.OpenAI(),
            emptyList(),
            TextGenerationParams(model = Model(modelId = "gemini-2.5-flash")),
        ).toList()
        assertEquals(1, toolChunks.filterIsInstance<StreamChunk.ToolCallStart>().size)
        assertEquals("output_", toolChunks.filterIsInstance<StreamChunk.ToolCallStart>().single().toolName)
        assertEquals("format", toolChunks.filterIsInstance<StreamChunk.ToolCallDelta>().single().toolNameDelta)
        assertEquals(1, toolChunks.filterIsInstance<StreamChunk.ToolCallEnd>().size)
    }

    @Test
    fun `mixed output_reply and real tool calls are rejected`() = runBlocking {
        val delegate = FakeProvider(
            listOf(
                StreamChunk.ToolCallStart("reply", OutputReplyTool.NAME),
                StreamChunk.ToolCallDelta("reply", inputDelta = "{\"content\":\"hi\"}"),
                StreamChunk.ToolCallStart("tool", "search_web"),
                StreamChunk.ToolCallDelta("tool", inputDelta = "{}"),
                StreamChunk.ToolCallEnd("reply"),
                StreamChunk.ToolCallEnd("tool"),
                StreamChunk.Finish(),
            )
        )
        val failure = runCatching {
            GeminiAntiTruncationProvider(delegate).streamText(
                ProviderSetting.OpenAI(),
                emptyList(),
                TextGenerationParams(model = Model(modelId = "gemini-2.5-flash")),
            ).toList()
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertTrue(failure!!.message.orEmpty().contains("混用"))
    }

    @Test
    fun `generateText unwraps output_reply tool call into text`() = runBlocking {
        val delegate = FakeProvider(emptyList())
        delegate.generated = TextGenerationResult(
            id = "r1",
            model = "gemini-2.5-flash",
            message = UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    UIMessagePart.Tool(
                        toolCallId = "call-1",
                        toolName = OutputReplyTool.NAME,
                        input = "{\"content\":\"非流式回复\"}",
                    )
                ),
            ),
        )

        val result = GeminiAntiTruncationProvider(delegate).generateText(
            ProviderSetting.OpenAI(),
            emptyList(),
            TextGenerationParams(model = Model(modelId = "gemini-2.5-flash")),
        )

        assertEquals("非流式回复", result.message.toText())
        assertFalse(result.message.parts.any { it is UIMessagePart.Tool })
        assertEquals(1, delegate.calls)
    }

    private class FakeProvider(
        private val chunks: List<StreamChunk>,
    ) : Provider<ProviderSetting.OpenAI> {
        var calls = 0
        var capturedParams: TextGenerationParams? = null
        var generated: TextGenerationResult? = null

        override suspend fun listModels(providerSetting: ProviderSetting.OpenAI): List<Model> = emptyList()

        override suspend fun generateText(
            providerSetting: ProviderSetting.OpenAI,
            messages: List<UIMessage>,
            params: TextGenerationParams,
        ): TextGenerationResult {
            calls++
            capturedParams = params
            return generated ?: TextGenerationResult(
                id = "r",
                model = params.model.modelId,
                message = UIMessage(role = MessageRole.ASSISTANT, parts = emptyList()),
            )
        }

        override suspend fun streamText(
            providerSetting: ProviderSetting.OpenAI,
            messages: List<UIMessage>,
            params: TextGenerationParams,
        ): Flow<StreamChunk> = flow {
            calls++
            capturedParams = params
            chunks.forEach { emit(it) }
        }
    }
}
