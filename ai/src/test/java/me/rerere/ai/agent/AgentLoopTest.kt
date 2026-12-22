package me.rerere.ai.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.toolBatchIdOrNull
import me.rerere.ai.ui.toolStepIndexOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class AgentLoopTest {
    private val model = Model(modelId = "test-model")
    private val provider = FakeProvider()
    private val hooks = RecordingHooks(model)

    private fun request(
        messages: List<UIMessage> = listOf(UIMessage.user("hi")),
        tools: List<Tool> = emptyList(),
        stream: Boolean = true,
        maxSteps: Int = 256,
        retry: RetryPolicy = RetryPolicy.NONE,
        maxToolOutputChars: Int = DEFAULT_MAX_TOOL_OUTPUT_CHARS,
        maxToolBatchOutputChars: Int = DEFAULT_MAX_TOOL_BATCH_OUTPUT_CHARS,
        maxToolOutputNonTextParts: Int = DEFAULT_MAX_TOOL_OUTPUT_NON_TEXT_PARTS,
        maxToolOutputNonTextBytes: Long = DEFAULT_MAX_TOOL_OUTPUT_NON_TEXT_BYTES,
        maxToolCallsPerStep: Int = DEFAULT_MAX_TOOL_CALLS_PER_STEP,
        maxToolCallsPerTurn: Int = DEFAULT_MAX_TOOL_CALLS_PER_TURN,
        exposedTools: List<Tool>? = null,
        resolveToolCall: (suspend (String, JsonElement) -> AgentToolCallResolution?)? = null,
    ) = AgentRequest(
        provider = provider,
        providerSetting = ProviderSetting.OpenAI(),
        messages = messages,
        tools = tools,
        stream = stream,
        maxSteps = maxSteps,
        retry = retry,
        maxToolOutputChars = maxToolOutputChars,
        maxToolBatchOutputChars = maxToolBatchOutputChars,
        maxToolOutputNonTextParts = maxToolOutputNonTextParts,
        maxToolOutputNonTextBytes = maxToolOutputNonTextBytes,
        maxToolCallsPerStep = maxToolCallsPerStep,
        maxToolCallsPerTurn = maxToolCallsPerTurn,
        exposedTools = exposedTools,
        resolveToolCall = resolveToolCall,
    )

    private suspend fun runToEnd(
        request: AgentRequest = request(),
        hooks: AgentHooks = this.hooks,
    ) = runAgent(request, hooks).toList()

    // 模拟会改内容的输出转换：给这一步新增的文本加后缀，之前步骤的文本不能被重复处理，也不能漏掉
    private val suffixHooks = object : AgentHooks by hooks {
        override suspend fun finishStep(message: UIMessage, newPartsFrom: Int) = message.copy(
            parts = message.parts.mapIndexed { index, part ->
                if (index >= newPartsFrom && part is UIMessagePart.Text) part.copy(text = part.text + "!") else part
            }
        )
    }

    @Test
    fun `reply without tool calls completes after one request`() = runTest {
        provider.stream {
            text("hello")
            finish()
        }

        val events = runToEnd()

        val finished = events.finished()
        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertEquals(listOf("hello"), finished.message.texts())
        assertEquals(MessageRole.ASSISTANT, finished.message.role)
        assertEquals(model.id, finished.message.modelId)
        assertNotNull(finished.message.finishedAt)
        assertEquals(1, provider.requests.size)
        // 第一步还没有内容的助手消息不能发给模型
        assertEquals(listOf(MessageRole.USER), hooks.prepared.single().map { it.role })
        assertEquals(setOf(finished.message.id), events.messageIds())
    }

    @Test
    fun `tool results go back to the model inside the same assistant message`() = runTest {
        val received = mutableListOf<JsonElement>()
        val search = tool("search") { args ->
            received += args
            listOf(UIMessagePart.Text("result"))
        }
        provider.stream {
            toolCall("call-1", "search", """{"q":"kotlin"}""")
            finish()
        }
        provider.stream {
            text("answer")
            finish()
        }

        val finished = runToEnd(request(tools = listOf(search))).finished()

        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertEquals("kotlin", received.single().jsonObject["q"]?.jsonPrimitive?.content)
        assertEquals("result", finished.message.tool("call-1").outputText())
        assertEquals(listOf("answer"), finished.message.texts())
        // 第二步发给模型的是带工具结果的同一条助手消息，工具声明来自 AgentRequest
        val second = provider.requests[1]
        assertEquals(finished.message.id, second.messages.last().id)
        assertTrue(second.messages.last().tool("call-1").isExecuted)
        assertEquals(listOf("search"), second.params.tools.map { it.name })
        // 第二步新生成的 part 从工具调用之后开始
        assertEquals(listOf(0, 1), hooks.newPartsFrom)
    }

    @Test
    fun model_sees_exposed_tools_while_complete_registry_executes_wrapped_calls() = runTest {
        var executed = 0
        val real = tool("real_tool") {
            executed++
            listOf(UIMessagePart.Text("real result"))
        }
        val wrapper = tool("invoke_tool") { arguments -> real.execute(arguments) }
        provider.stream {
            toolCall("wrapped-call", "invoke_tool", "{}"); finish()
        }
        provider.stream {
            text("done"); finish()
        }

        val finished = runToEnd(
            request(
                tools = listOf(real, wrapper),
                exposedTools = listOf(wrapper),
            )
        ).finished()

        assertEquals(1, executed)
        assertEquals("real result", finished.message.tool("wrapped-call").outputText())
        assertEquals(listOf("invoke_tool"), provider.requests.first().params.tools.map { it.name })
        assertEquals(listOf("invoke_tool"), provider.requests.last().params.tools.map { it.name })
    }

    @Test
    fun wrapped_approval_uses_real_tool_and_resumes_the_same_call() = runTest {
        var executed = 0
        val real = tool("sensitive_tool", needsApproval = true) {
            executed++
            ok()
        }
        val wrapper = tool("invoke_tool") { arguments -> real.execute(arguments) }
        val resolver: suspend (String, JsonElement) -> AgentToolCallResolution? = { name, arguments ->
            if (name == "invoke_tool") AgentToolCallResolution(real, arguments) else null
        }
        provider.stream {
            toolCall("wrapped-call", "invoke_tool", "{}"); finish()
        }

        val first = runToEnd(
            request(
                tools = listOf(real, wrapper),
                exposedTools = listOf(wrapper),
                resolveToolCall = resolver,
            )
        ).finished()

        assertEquals(AgentFinishReason.AwaitingApproval(setOf("wrapped-call")), first.reason)
        assertEquals(ToolApprovalState.Pending, first.message.tool("wrapped-call").approvalState)
        assertEquals(0, executed)

        provider.stream { text("done"); finish() }
        val resumed = runToEnd(
            request(
                messages = listOf(
                    UIMessage.user("hi"),
                    first.message.withApproval("wrapped-call", ToolApprovalState.Approved),
                ),
                tools = listOf(real, wrapper),
                exposedTools = listOf(wrapper),
                resolveToolCall = resolver,
            )
        ).finished()

        assertEquals(AgentFinishReason.Completed, resumed.reason)
        assertEquals(1, executed)
        assertEquals("ok", resumed.message.tool("wrapped-call").outputText())
    }

    @Test
    fun `tools from each model step carry separate batch metadata`() = runTest {
        val search = tool("search") { ok() }
        provider.stream {
            toolCall("call-1", "search")
            finish()
        }
        provider.stream {
            toolCall("call-2", "search")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val finished = runToEnd(request(tools = listOf(search))).finished()
        val tools = finished.message.getTools()

        assertEquals(2, tools.size)
        assertNotNull(tools[0].toolBatchIdOrNull())
        assertNotNull(tools[1].toolBatchIdOrNull())
        assertNotEquals(tools[0].toolBatchIdOrNull(), tools[1].toolBatchIdOrNull())
        assertEquals(1, tools[0].toolStepIndexOrNull())
        assertEquals(2, tools[1].toolStepIndexOrNull())
    }

    @Test
    fun `tool calls beyond per-step budget are refused and paired with error results`() = runTest {
        var executed = 0
        val search = tool("search") {
            executed++
            ok()
        }
        provider.stream {
            toolCall("call-1", "search")
            toolCall("call-2", "search")
            toolCall("call-3", "search")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val finished = runToEnd(
            request(tools = listOf(search), maxToolCallsPerStep = 2)
        ).finished()
        val tools = finished.message.getTools()

        assertEquals(2, executed)
        assertEquals(3, tools.size)
        assertTrue(tools.all { it.isExecuted })
        assertEquals("ok", tools[0].outputText())
        assertEquals("ok", tools[1].outputText())
        assertTrue(tools[2].outputText().contains("per-step limit 2"))
    }

    @Test
    fun `tool calls beyond per-turn budget are refused across steps`() = runTest {
        var executed = 0
        val search = tool("search") {
            executed++
            ok()
        }
        provider.stream {
            toolCall("call-1", "search")
            toolCall("call-2", "search")
            finish()
        }
        provider.stream {
            toolCall("call-3", "search")
            toolCall("call-4", "search")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val finished = runToEnd(
            request(tools = listOf(search), maxToolCallsPerStep = 10, maxToolCallsPerTurn = 3)
        ).finished()
        val tools = finished.message.getTools()

        assertEquals(3, executed)
        assertEquals(4, tools.size)
        assertTrue(tools.all { it.isExecuted })
        assertTrue(tools.last().outputText().contains("per-turn limit 3"))
    }

    @Test
    fun `a tool configured for approval runs with the whole batch`() = runTest {
        val executed = mutableListOf<String>()
        val tools = listOf(
            tool("write", needsApproval = true) {
                executed += "write"
                ok()
            },
            tool("read") {
                executed += "read"
                ok()
            },
        )
        provider.stream {
            toolCall("call-1", "write")
            toolCall("call-2", "read")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val finished = runToEnd(request(tools = tools)).finished()

        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertEquals(listOf("write", "read"), executed)
        assertTrue(finished.message.getTools().all { it.isExecuted })
        assertEquals(2, provider.requests.size)
    }

    @Test
    fun `legacy pending tool calls resume without approval`() = runTest {
        var executed = false
        val write = tool("write", needsApproval = true) {
            executed = true
            ok()
        }
        val user = UIMessage.user("hi")
        val pending = assistant(
            UIMessagePart.Tool("call-1", "write", "{}", approvalState = ToolApprovalState.Pending)
        )
        provider.stream {
            text("done")
            finish()
        }
        val finished = runToEnd(request(messages = listOf(user, pending), tools = listOf(write))).finished()

        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertTrue(executed)
        assertTrue(finished.message.tool("call-1").isExecuted)
        assertTrue(provider.requests.single().messages.last().tool("call-1").isExecuted)
    }

    @Test
    fun `ask user remains an interactive approval`() = runTest {
        val askUser = tool("ask_user", needsApproval = true) { ok() }
        provider.stream {
            toolCall("call-1", "ask_user")
            finish()
        }

        val finished = runToEnd(request(tools = listOf(askUser))).finished()

        assertEquals(AgentFinishReason.AwaitingApproval(setOf("call-1")), finished.reason)
        assertEquals(ToolApprovalState.Pending, finished.message.tool("call-1").approvalState)
        assertTrue(provider.requests.size == 1)
    }

    @Test
    fun `denied and answered tools get outputs without executing`() = runTest {
        val executed = mutableListOf<String>()
        val tools = listOf(
            tool("ask_user", needsApproval = true) {
                executed += "ask_user"
                ok()
            },
            tool("delete", needsApproval = true) {
                executed += "delete"
                ok()
            },
        )
        val message = assistant(
            UIMessagePart.Tool("call-1", "ask_user", "{}", approvalState = ToolApprovalState.Answered("blue")),
            UIMessagePart.Tool("call-2", "delete", "{}", approvalState = ToolApprovalState.Denied("too risky")),
        )
        provider.stream {
            text("ok")
            finish()
        }

        val finished = runToEnd(request(messages = listOf(UIMessage.user("hi"), message), tools = tools)).finished()

        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertEquals("blue", finished.message.tool("call-1").outputText())
        assertTrue(finished.message.tool("call-2").outputText().contains("too risky"))
        assertTrue(executed.isEmpty())
        // 没有真正运行的工具不计时
        assertNull(finished.message.tool("call-1").startedAt)
        assertNull(finished.message.tool("call-2").startedAt)
    }

    @Test
    fun `stopping during tool execution keeps results of tools that already ran`() = runTest {
        val secondStarted = CompletableDeferred<Unit>()
        val tools = listOf(
            tool("first") { listOf(UIMessagePart.Text("first done")) },
            tool("second") {
                secondStarted.complete(Unit)
                awaitCancellation()
            },
        )
        provider.stream {
            toolCall("call-1", "first")
            toolCall("call-2", "second")
            finish()
        }

        val events = mutableListOf<AgentEvent>()
        val job = launch { runAgent(request(tools = tools), hooks).toList(events) }
        secondStarted.await()
        job.cancelAndJoin()

        val last = (events.last() as AgentEvent.MessageUpdated).message
        assertEquals("first done", last.tool("call-1").outputText())
        assertNotNull(last.tool("call-1").startedAt)
        assertNotNull(last.tool("call-1").finishedAt)
        assertFalse(last.tool("call-2").isExecuted)
        // 开始执行时就写入了 startedAt，界面能实时计时
        assertNotNull(last.tool("call-2").startedAt)
        assertNull(last.tool("call-2").finishedAt)
    }

    @Test
    fun `tool failures are reported to the model and the run continues`() = runTest {
        val tools = listOf(tool("broken") { throw IllegalStateException("disk full") })
        provider.stream {
            toolCall("call-1", "broken")
            finish()
        }
        provider.stream {
            text("sorry")
            finish()
        }

        val finished = runToEnd(request(tools = tools)).finished()

        val output = finished.message.tool("call-1").outputText()
        assertTrue(output.contains("IllegalStateException"))
        assertTrue(output.contains("disk full"))
        assertEquals(AgentFinishReason.Completed, finished.reason)
    }

    @Test
    fun `invalid arguments and unknown tools are reported instead of executed`() = runTest {
        var executed = false
        val tools = listOf(tool("search") {
            executed = true
            ok()
        })
        provider.stream {
            toolCall("call-1", "search", "{bad")
            toolCall("call-2", "missing")
            finish()
        }
        provider.stream {
            text("ok")
            finish()
        }

        val message = runToEnd(request(tools = tools)).finished().message

        assertTrue(message.tool("call-1").outputText().contains("Invalid tool arguments JSON for search"))
        assertTrue(message.tool("call-2").outputText().contains("Tool missing not found"))
        assertFalse(executed)
    }

    @Test
    fun `a tool returning nothing still counts as executed and does not run again`() = runTest {
        var runs = 0
        val tools = listOf(tool("silent") {
            runs++
            emptyList()
        })
        provider.stream {
            toolCall("call-1", "silent")
            finish()
        }
        provider.stream {
            toolCall("call-2", "silent")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(request(tools = tools)).finished().message

        assertEquals(2, runs)
        assertTrue(message.getTools().all { it.isExecuted })
    }

    @Test
    fun `pausing after tools ends the run before the next request and a rerun continues`() = runTest {
        val pausing = object : AgentHooks by hooks {
            val asked = mutableListOf<UIMessage>()

            override suspend fun shouldPause(message: UIMessage): Boolean {
                asked += message
                return true
            }
        }
        provider.stream {
            toolCall("call-1", "search")
            finish()
        }

        val paused = runToEnd(request(tools = listOf(tool("search"))), pausing).finished()

        assertEquals(AgentFinishReason.Paused, paused.reason)
        assertTrue(paused.message.tool("call-1").isExecuted)
        assertEquals(1, provider.requests.size)
        assertTrue(pausing.asked.single().tool("call-1").isExecuted)

        // 接着这条消息再运行：工具已经执行完，不会还没请求模型就再次暂停
        provider.stream {
            text("done")
            finish()
        }
        val finished = runToEnd(
            request(messages = listOf(UIMessage.user("hi"), paused.message), tools = listOf(tool("search"))),
            pausing,
        ).finished()

        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertEquals(listOf("done"), finished.message.texts())
        assertEquals(1, pausing.asked.size)
    }

    @Test
    fun `step limit ends the run after the last request's tools are executed`() = runTest {
        provider.stream {
            toolCall("call-1", "search")
            finish()
        }

        val finished = runToEnd(request(tools = listOf(tool("search")), maxSteps = 1)).finished()

        assertEquals(AgentFinishReason.StepLimitReached, finished.reason)
        assertTrue(finished.message.tool("call-1").isExecuted)
        assertEquals(1, provider.requests.size)
    }

    @Test
    fun `finishStep only has to process the parts produced by the current step`() = runTest {
        provider.stream {
            text("checking")
            toolCall("call-1", "search")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(request(tools = listOf(tool("search"))), suffixHooks).finished().message

        assertEquals(listOf("checking!", "done!"), message.texts())
        // 下一步发给模型的是处理后的内容
        assertEquals(listOf("checking!"), provider.requests[1].messages.last().texts())
    }

    @Test
    fun `preview output is only emitted and never merged back into the step`() = runTest {
        val previewHooks = object : AgentHooks by hooks {
            override suspend fun previewStep(message: UIMessage, newPartsFrom: Int) = message.copy(
                parts = message.parts.map { part ->
                    if (part is UIMessagePart.Text) part.copy(text = part.text.uppercase()) else part
                }
            )
        }
        provider.stream {
            emit(StreamChunk.TextStart("text"))
            emit(StreamChunk.TextDelta("text", "hel"))
            emit(StreamChunk.TextDelta("text", "lo"))
            emit(StreamChunk.TextEnd("text"))
            finish()
        }

        val events = runToEnd(hooks = previewHooks)

        val previews = events.filterIsInstance<AgentEvent.MessageUpdated>().dropLast(1).map { it.message.texts() }
        assertTrue(listOf("HEL") in previews)
        assertTrue(listOf("HELLO") in previews)
        // 这一步结束时拿到的是原始内容，预览时的改动不会混进去
        assertEquals(listOf("hello"), events.finished().message.texts())
    }

    @Test
    fun `buffered preview is withheld until finishStep commits the final reply`() = runTest {
        provider.stream {
            emit(StreamChunk.TextStart("text"))
            emit(StreamChunk.TextDelta("text", "draft "))
            emit(StreamChunk.TextDelta("text", "reply"))
            emit(StreamChunk.TextEnd("text"))
            finish()
        }
        val bufferedHooks = object : AgentHooks by hooks {
            override suspend fun prepareStep(messages: List<UIMessage>): StepRequest =
                hooks.prepareStep(messages).copy(bufferPreview = true)

            override suspend fun previewStep(message: UIMessage, newPartsFrom: Int): UIMessage =
                error("buffered step must not emit intermediate previews")

            override suspend fun finishStep(message: UIMessage, newPartsFrom: Int): UIMessage =
                message.copy(
                    parts = message.parts.mapIndexed { index, part ->
                        if (index >= newPartsFrom && part is UIMessagePart.Text) {
                            part.copy(text = "final reply")
                        } else {
                            part
                        }
                    },
                )
        }

        val events = runToEnd(hooks = bufferedHooks)
        val updates = events.filterIsInstance<AgentEvent.MessageUpdated>()

        assertEquals(1, updates.size)
        assertEquals(listOf("final reply"), updates.single().message.texts())
        assertEquals(listOf("final reply"), events.finished().message.texts())
    }

    @Test
    fun `usage accumulates across steps while context tokens follow the last request`() = runTest {
        provider.stream {
            toolCall("call-1", "search")
            usage(100, 10)
            finish()
        }
        provider.stream {
            text("answer")
            usage(150, 20)
            finish()
        }

        val message = runToEnd(request(tools = listOf(tool("search")))).finished().message

        assertEquals(250, message.usage?.promptTokens)
        assertEquals(30, message.usage?.completionTokens)
        assertEquals(TokenUsage(promptTokens = 150, completionTokens = 20, totalTokens = 170), message.lastUsage)
        assertEquals(2, message.stepCount)
        assertNotNull(message.generationTimeMs)
    }

    @Test
    fun `stream retry starts the step over and keeps the message id`() = runTest {
        provider.stream {
            text("partial")
            throw IOException("connection reset")
        }
        provider.stream {
            text("full")
            finish()
        }

        val events = runToEnd(request(retry = RetryPolicy.NETWORK))

        val retrying = events.filterIsInstance<AgentEvent.Retrying>().single()
        assertEquals(1, retrying.attempt.retry)
        assertEquals(3, retrying.attempt.maxRetries)
        val finished = events.finished()
        assertEquals(listOf("full"), finished.message.texts())
        assertEquals(setOf(finished.message.id), events.messageIds())
        assertEquals(2, provider.requests.size)
    }

    @Test
    fun `failures in the collector are not retried as network errors`() = runTest {
        provider.stream {
            text("hello")
            finish()
        }

        val error = runCatching {
            runAgent(request(retry = RetryPolicy.NETWORK), hooks).collect { event ->
                if (event is AgentEvent.MessageUpdated) throw IOException("ui failed")
            }
        }.exceptionOrNull()

        assertTrue(error is IOException)
        assertEquals("ui failed", error?.message)
        assertEquals(1, provider.requests.size)
    }

    @Test
    fun `errors other than network failures are not retried`() = runTest {
        provider.stream { throw IllegalArgumentException("bad request") }

        val error = runCatching { runToEnd(request(retry = RetryPolicy.NETWORK)) }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertEquals(1, provider.requests.size)
    }

    @Test
    fun `non-streaming steps merge into the same message`() = runTest {
        provider.result(
            assistant(UIMessagePart.Text("let me search"), UIMessagePart.Tool("call-1", "search", "{}")),
            usage = TokenUsage(promptTokens = 10, completionTokens = 2),
        )
        provider.result(
            UIMessage.assistant("answer"),
            usage = TokenUsage(promptTokens = 20, completionTokens = 3),
        )

        val events = runToEnd(request(tools = listOf(tool("search")), stream = false))

        val finished = events.finished()
        val message = finished.message
        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertTrue(message.tool("call-1").isExecuted)
        assertEquals(listOf("let me search", "answer"), message.texts())
        assertEquals(30, message.usage?.promptTokens)
        assertEquals(TokenUsage(promptTokens = 20, completionTokens = 3), message.lastUsage)
        assertEquals(setOf(message.id), events.messageIds())
    }

    @Test
    fun `non-streaming text after a step that ended with text is still transformed`() = runTest {
        provider.result(assistant(UIMessagePart.Tool("call-1", "search", "{}"), UIMessagePart.Text("before")))
        provider.result(UIMessage.assistant("after"))

        val message = runToEnd(request(tools = listOf(tool("search")), stream = false), suffixHooks)
            .finished().message

        assertEquals(listOf("before!", "after!"), message.texts())
    }

    @Test
    fun `pending parts start a new turn and go out with the first request`() = runTest {
        val noticeHooks = PendingHooks(hooks, listOf(notice("a")))
        provider.stream {
            text("seen")
            finish()
        }

        val events = runToEnd(hooks = noticeHooks)

        val message = events.finished().message
        assertEquals(notice("a"), message.parts.first())
        assertEquals(listOf("seen"), message.texts())
        assertEquals(model.id, message.modelId)
        assertEquals(notice("a"), provider.requests.single().messages.last().parts.single())
        // 追加的 part 不算这一步生成的
        assertEquals(listOf(1), hooks.newPartsFrom)
        assertEquals(setOf(message.id), events.messageIds())
    }

    @Test
    fun `pending parts are appended after executed tools`() = runTest {
        val noticeHooks = PendingHooks(hooks, emptyList(), listOf(notice("a")))
        provider.stream {
            toolCall("call-1", "search")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(request(tools = listOf(tool("search"))), noticeHooks).finished().message

        assertEquals(
            listOf(UIMessagePart.Tool::class, UIMessagePart.Notice::class, UIMessagePart.Text::class),
            message.parts.map { it::class },
        )
        assertEquals(notice("a"), provider.requests[1].messages.last().parts.last())
    }

    @Test
    fun `a message ending with a notice is answered as a new turn`() = runTest {
        val noticeHooks = PendingHooks(hooks, listOf(notice("b")))
        provider.stream {
            text("handled")
            finish()
        }

        val message = runToEnd(
            request(messages = listOf(UIMessage.user("hi"), assistant(notice("a")))),
            noticeHooks,
        ).finished().message

        assertEquals(listOf(notice("a"), notice("b")), message.parts.take(2))
        assertEquals(listOf("handled"), message.texts())
        assertEquals(model.id, message.modelId)
    }

    @Test
    fun `continuing a reply does not ask for pending parts`() = runTest {
        val noticeHooks = PendingHooks(hooks, listOf(notice("a")))
        provider.stream {
            text(" more", id = "more")
            finish()
        }

        val message = runToEnd(
            request(messages = listOf(UIMessage.user("hi"), assistant(UIMessagePart.Text("partial")))),
            noticeHooks,
        ).finished().message

        assertEquals(0, noticeHooks.calls)
        assertTrue(message.parts.none { it is UIMessagePart.Notice })
    }

    @Test
    fun finishOnlyStreamIsEmptyResponseFailure() = runTest {
        provider.stream { finish() }

        val events = mutableListOf<AgentEvent>()
        val error = runCatching { runAgent(request(), hooks).onEach { events += it }.toList() }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertTrue(error?.message?.contains("Empty model response") == true)
        assertTrue(events.none { it is AgentEvent.MessageUpdated })
    }

    @Test
    fun emptyEventStreamIsEmptyResponseFailure() = runTest {
        provider.stream { }

        val events = mutableListOf<AgentEvent>()
        val error = runCatching { runAgent(request(), hooks).onEach { events += it }.toList() }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertTrue(error?.message?.contains("Empty model response") == true)
        assertTrue(events.none { it is AgentEvent.MessageUpdated })
    }

    @Test
    fun completedServerToolOnlyIsVisibleContent() = runTest {
        provider.stream {
            emit(StreamChunk.ServerToolStart("st-1", "web_search"))
            emit(StreamChunk.ServerToolEnd("st-1", status = ServerToolStatus.COMPLETED))
            finish()
        }

        val finished = runToEnd().finished()

        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertTrue(finished.message.parts.any { it is UIMessagePart.ServerTool })
    }

    @Test
    fun inProgressServerToolOnlyIsEmptyResponseFailure() = runTest {
        provider.stream {
            emit(StreamChunk.ServerToolStart("st-1", "web_search"))
            finish()
        }

        val error = runCatching { runToEnd() }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
    }

    @Test
    fun `stream retry reuses the prepared step and commits only the successful reply`() = runTest {
        provider.stream {
            text("partial")
            throw IOException("connection reset")
        }
        provider.stream {
            text("final")
            finish()
        }

        val events = runToEnd(request(retry = RetryPolicy.NETWORK))
        val finished = events.finished()

        assertEquals(listOf("final"), finished.message.texts())
        assertEquals(1, hooks.prepared.size)
        assertEquals(2, provider.requests.size)
        assertEquals(provider.requests[0].messages, provider.requests[1].messages)
    }

    @Test
    fun `retrying a later step does not duplicate earlier tool calls or results`() = runTest {
        val search = tool("search") { listOf(UIMessagePart.Text("result")) }
        provider.stream {
            toolCall("call-1", "search")
            finish()
        }
        provider.stream {
            text("partial")
            throw IOException("connection reset")
        }
        provider.stream {
            text("answer")
            finish()
        }

        val finished = runToEnd(request(tools = listOf(search), retry = RetryPolicy.NETWORK)).finished()

        assertEquals(1, finished.message.getTools().size)
        assertEquals("call-1", finished.message.tool("call-1").toolCallId)
        assertEquals("result", finished.message.tool("call-1").outputText())
        assertEquals(listOf("answer"), finished.message.texts())
        assertEquals(2, hooks.prepared.size)
        assertEquals(3, provider.requests.size)
        assertEquals(1, provider.requests.last().messages.last().getTools().size)
    }

    @Test
    fun `tool declarations keep the request order on every step`() = runTest {
        val tools = listOf(tool("zeta"), tool("alpha"), tool("middle"))
        provider.stream {
            toolCall("call-1", "zeta")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        runToEnd(request(tools = tools)).finished()

        assertEquals(2, provider.requests.size)
        provider.requests.forEach { request ->
            assertEquals(listOf("zeta", "alpha", "middle"), request.params.tools.map { it.name })
        }
    }

    @Test
    fun `oversized tool text is truncated with a notice while images are preserved`() = runTest {
        val big = tool("big") {
            listOf(
                UIMessagePart.Text("a".repeat(200)),
                UIMessagePart.Image("file:///image.png"),
                UIMessagePart.Text("b".repeat(200)),
            )
        }
        provider.stream {
            toolCall("call-1", "big")
            finish()
        }
        provider.stream {
            text("ok")
            finish()
        }

        val finished = runToEnd(
            request(tools = listOf(big), maxToolOutputChars = 50, maxToolBatchOutputChars = 10_000)
        ).finished()
        val output = finished.message.tool("call-1").output

        assertTrue(output.any { it is UIMessagePart.Image && it.url == "file:///image.png" })
        val text = output.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
        assertTrue(text.startsWith("a".repeat(50)))
        assertFalse(text.contains("b".repeat(10)))
        assertTrue(text.contains("Tool output truncated"))
        assertTrue(text.contains("of 400 text characters"))
    }

    @Test
    fun `tool batch budget carries across tool calls in model order`() = runTest {
        val executed = mutableListOf<String>()
        val tools = listOf(
            tool("first") {
                executed += "first"
                listOf(UIMessagePart.Text("x".repeat(80)))
            },
            tool("second") {
                executed += "second"
                listOf(UIMessagePart.Text("y".repeat(80)))
            },
        )
        provider.stream {
            toolCall("call-1", "first")
            toolCall("call-2", "second")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(
            request(tools = tools, maxToolOutputChars = 100, maxToolBatchOutputChars = 100)
        ).finished().message

        assertEquals(listOf("first", "second"), executed)
        assertTrue(message.tool("call-1").outputText().startsWith("x".repeat(80)))
        assertFalse(message.tool("call-1").outputText().contains("Tool output truncated"))
        val second = message.tool("call-2").outputText()
        assertTrue(second.startsWith("y".repeat(20)))
        assertFalse(second.contains("y".repeat(21)))
        assertTrue(second.contains("limited by remaining per-step tool output budget"))
        assertEquals(
            listOf("call-1", "call-2"),
            provider.requests.last().messages.last().getTools().map { it.toolCallId },
        )
    }

    @Test
    fun `non-text tool output count budget carries across the batch`() = runTest {
        val first = tool("first") {
            (0 until 3).map { UIMessagePart.Image("file:///first-$it.png") }
        }
        val second = tool("second") {
            (0 until 3).map { UIMessagePart.Image("file:///second-$it.png") }
        }
        provider.stream {
            toolCall("call-1", "first")
            toolCall("call-2", "second")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(
            request(
                tools = listOf(first, second),
                maxToolOutputNonTextParts = 4,
                maxToolOutputNonTextBytes = 1024 * 1024,
            )
        ).finished().message

        val firstImages = message.tool("call-1").output.filterIsInstance<UIMessagePart.Image>()
        val secondImages = message.tool("call-2").output.filterIsInstance<UIMessagePart.Image>()
        assertEquals(3, firstImages.size)
        assertEquals(listOf("file:///second-0.png"), secondImages.map { it.url })
        val notice = message.tool("call-2").outputText()
        assertTrue(notice.contains("omitted 2 media/file attachment(s)"))
        assertTrue(notice.contains("output budget"))
    }

    @Test
    fun `non-text tool output byte budget omits oversized media`() = runTest {
        val payload = "data:image/png;base64," + "A".repeat(80)
        val images = tool("images") {
            (0 until 4).map { UIMessagePart.Image(payload) }
        }
        provider.stream {
            toolCall("call-1", "images")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(
            request(
                tools = listOf(images),
                maxToolOutputNonTextParts = 10,
                maxToolOutputNonTextBytes = payload.length.toLong() * 2L,
            )
        ).finished().message

        val output = message.tool("call-1").output
        assertEquals(2, output.count { it is UIMessagePart.Image })
        val notice = output.filterIsInstance<UIMessagePart.Text>().single().text
        assertTrue(notice.contains("omitted 2 media/file attachment(s)"))
        assertTrue(notice.contains("estimated ${payload.length * 2} bytes"))
    }

    @Test
    fun `omitted transient tool media files are deleted`() = runTest {
        val first = Files.createTempFile("agent-media-1-", ".png").toFile().apply { writeBytes(ByteArray(16)) }
        val second = Files.createTempFile("agent-media-2-", ".png").toFile().apply { writeBytes(ByteArray(16)) }
        val third = Files.createTempFile("agent-media-3-", ".png").toFile().apply { writeBytes(ByteArray(16)) }
        val retained = Files.createTempFile("agent-media-4-", ".png").toFile().apply { writeBytes(ByteArray(16)) }
        try {
            val images = tool("images") {
                listOf(
                    transientImage(first),
                    transientImage(second),
                    transientImage(third),
                    UIMessagePart.Image(retained.toURI().toString()),
                )
            }
            provider.stream {
                toolCall("call-1", "images")
                finish()
            }
            provider.stream {
                text("done")
                finish()
            }

            val message = runToEnd(
                request(tools = listOf(images), maxToolOutputNonTextParts = 1)
            ).finished().message

            val output = message.tool("call-1").output
            assertEquals(1, output.count { it is UIMessagePart.Image })
            assertTrue(first.exists())
            assertFalse(second.exists())
            assertFalse(third.exists())
            assertTrue(retained.exists())
        } finally {
            first.delete()
            second.delete()
            third.delete()
            retained.delete()
        }
    }

    @Test
    fun `blank tool output is normalized to a placeholder`() = runTest {
        val silent = tool("silent") { listOf(UIMessagePart.Text("   \n")) }
        provider.stream {
            toolCall("call-1", "silent")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(request(tools = listOf(silent))).finished().message

        assertEquals("(no output)", message.tool("call-1").outputText())
    }

    @Test
    fun `failed tool does not break the model order of the batch`() = runTest {
        val executed = mutableListOf<String>()
        val tools = listOf(
            tool("a") { executed += "a"; listOf(UIMessagePart.Text("A")) },
            tool("b") { executed += "b"; throw IllegalStateException("boom") },
            tool("c") { executed += "c"; listOf(UIMessagePart.Text("C")) },
        )
        provider.stream {
            toolCall("call-1", "a")
            toolCall("call-2", "b")
            toolCall("call-3", "c")
            finish()
        }
        provider.stream {
            text("done")
            finish()
        }

        val message = runToEnd(request(tools = tools)).finished().message

        assertEquals(listOf("a", "b", "c"), executed)
        assertEquals("A", message.tool("call-1").outputText())
        assertTrue(message.tool("call-2").outputText().contains("boom"))
        assertEquals("C", message.tool("call-3").outputText())
        assertEquals(
            listOf("call-1", "call-2", "call-3"),
            provider.requests.last().messages.last().getTools().map { it.toolCallId },
        )
    }

    @Test
    fun `cancellation during streaming preserves the delivered prefix`() = runTest {
        val streaming = CompletableDeferred<Unit>()
        provider.stream {
            emit(StreamChunk.TextStart("text"))
            emit(StreamChunk.TextDelta("text", "partial"))
            emit(StreamChunk.TextEnd("text"))
            streaming.complete(Unit)
            awaitCancellation()
        }
        val events = mutableListOf<AgentEvent>()
        val job = launch { runAgent(request(), hooks).toList(events) }
        streaming.await()
        job.cancelAndJoin()

        val last = events.filterIsInstance<AgentEvent.MessageUpdated>().lastOrNull()
        assertEquals(listOf("partial"), last?.message?.texts())
        assertNull(last?.message?.finishedAt)
        assertTrue(events.none { it is AgentEvent.Finished })
    }
}

/** 按调用顺序依次返回预设的响应，并记录每次请求 */
private class FakeProvider : Provider<ProviderSetting> {
    data class Request(val messages: List<UIMessage>, val params: TextGenerationParams)

    val requests = mutableListOf<Request>()
    private val streams = ArrayDeque<suspend FlowCollector<StreamChunk>.() -> Unit>()
    private val results = ArrayDeque<TextGenerationResult>()

    fun stream(block: suspend FlowCollector<StreamChunk>.() -> Unit) {
        streams += block
    }

    fun result(message: UIMessage, usage: TokenUsage? = null) {
        results += TextGenerationResult(id = "result", model = "test-model", message = message, usage = usage)
    }

    override suspend fun listModels(providerSetting: ProviderSetting): List<Model> = emptyList()

    override suspend fun generateText(
        providerSetting: ProviderSetting,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult {
        requests += Request(messages, params)
        return results.removeFirst()
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> {
        requests += Request(messages, params)
        val block = streams.removeFirst()
        return flow { block() }
    }
}

private class RecordingHooks(private val model: Model) : AgentHooks {
    val prepared = mutableListOf<List<UIMessage>>()
    val newPartsFrom = mutableListOf<Int>()

    override suspend fun prepareStep(messages: List<UIMessage>): StepRequest {
        prepared += messages
        return StepRequest(messages, TextGenerationParams(model = model))
    }

    override suspend fun finishStep(message: UIMessage, newPartsFrom: Int): UIMessage {
        this.newPartsFrom += newPartsFrom
        return message
    }
}

/** 依次返回预设的 pending parts，用完后返回空 */
private class PendingHooks(
    delegate: AgentHooks,
    vararg batches: List<UIMessagePart>,
) : AgentHooks by delegate {
    private val batches = ArrayDeque(batches.toList())
    var calls = 0

    override suspend fun pendingParts(): List<UIMessagePart> {
        calls++
        return batches.removeFirstOrNull().orEmpty()
    }
}

private fun notice(name: String) = UIMessagePart.Notice(title = name, text = "<notice>$name</notice>")

private suspend fun FlowCollector<StreamChunk>.text(text: String, id: String = "text") {
    emit(StreamChunk.TextStart(id))
    emit(StreamChunk.TextDelta(id, text))
    emit(StreamChunk.TextEnd(id))
}

private suspend fun FlowCollector<StreamChunk>.toolCall(id: String, name: String, input: String = "{}") {
    emit(StreamChunk.ToolCallStart(id, name))
    emit(StreamChunk.ToolCallDelta(id, inputDelta = input))
    emit(StreamChunk.ToolCallEnd(id))
}

private suspend fun FlowCollector<StreamChunk>.usage(prompt: Int, completion: Int) {
    emit(StreamChunk.Usage(TokenUsage(promptTokens = prompt, completionTokens = completion)))
}

private suspend fun FlowCollector<StreamChunk>.finish() {
    emit(StreamChunk.Finish(finishReason = "stop"))
}

private fun tool(
    name: String,
    needsApproval: Boolean = false,
    execute: suspend (JsonElement) -> List<UIMessagePart> = { ok() },
) = Tool(name = name, description = name, needsApproval = { needsApproval }, execute = execute)

private fun ok() = listOf(UIMessagePart.Text("ok"))

private fun transientImage(file: File) = UIMessagePart.Image(
    url = file.toURI().toString(),
    metadata = buildJsonObject { put(TOOL_MEDIA_TRANSIENT_METADATA, true) },
)

private fun assistant(vararg parts: UIMessagePart) = UIMessage(role = MessageRole.ASSISTANT, parts = parts.toList())

private fun UIMessage.tool(id: String) = getTools().single { it.toolCallId == id }

private fun UIMessage.texts() = parts.filterIsInstance<UIMessagePart.Text>().map { it.text }

private fun UIMessage.withApproval(id: String, state: ToolApprovalState) = copy(
    parts = parts.map { part ->
        if (part is UIMessagePart.Tool && part.toolCallId == id) part.copy(approvalState = state) else part
    }
)

private fun UIMessagePart.Tool.outputText() =
    output.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }

private fun List<AgentEvent>.finished() = last() as AgentEvent.Finished

private fun List<AgentEvent>.messageIds() =
    filterIsInstance<AgentEvent.MessageUpdated>().map { it.message.id }.toSet()
