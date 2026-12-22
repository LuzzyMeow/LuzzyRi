package me.rerere.ai.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.sum
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.finishReasoning
import me.rerere.ai.ui.toolStepIndexOrNull
import me.rerere.ai.ui.withToolBatchMetadata
import me.rerere.ai.util.ProviderPerfTrace
import me.rerere.ai.util.json
import java.io.File
import java.net.URI
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

// 输出为空的工具会被当成没执行过，之后每一步都会再执行一次，所以换成占位文本
private const val EMPTY_TOOL_OUTPUT = "(no output)"

private class StreamChunkHandlingException(override val cause: Throwable) : RuntimeException(cause)

internal class AgentLoop(
    private val request: AgentRequest,
    private val hooks: AgentHooks,
    private val events: FlowCollector<AgentEvent>,
) {
    private val history: List<UIMessage>

    // 本轮的助手消息；新的一轮在第一次请求模型时才创建
    private var message: UIMessage?
    private var totalToolCalls = 0

    init {
        val last = request.messages.lastOrNull()
        if (last?.role == MessageRole.ASSISTANT) {
            history = request.messages.dropLast(1)
            message = last
        } else {
            history = request.messages
            message = null
        }
    }

    suspend fun run() {
        var steps = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val current = message
            var toolsExecuted = false
            if (current != null && current.getTools().any { !it.isExecuted }) {
                val pending = requestApprovals(current)
                if (pending.isNotEmpty()) return finish(AgentFinishReason.AwaitingApproval(pending))
                executeTools()
                toolsExecuted = true
            } else if (current != null && steps > 0) {
                val continued = hooks.continueAfterStep(current)
                    ?: return finish(AgentFinishReason.Completed)
                update(continued)
            }
            if (steps == request.maxSteps) return finish(AgentFinishReason.StepLimitReached)
            // 只在刚执行完工具时问：接着一条已经执行完的消息继续时不问，否则暂停之后再运行又会立刻暂停
            if (toolsExecuted && hooks.shouldPause(checkNotNull(message))) return finish(AgentFinishReason.Paused)
            generateStep()
            steps++
        }
    }

    // 直接已启用工具沿用自动批准；ask_user 和动态包装的真实工具保留所需审批状态。
    private suspend fun requestApprovals(current: UIMessage): Set<String> {
        val updated = current.copy(
            parts = current.parts.map { part ->
                if (part !is UIMessagePart.Tool || part.isExecuted) return@map part

                val input = part.inputAsJson()
                val resolved = request.resolveToolCall?.invoke(part.toolName, input)
                val definition = resolved?.tool ?: findTool(part.toolName)
                val arguments = resolved?.arguments ?: input
                val wrappedCallNeedsApproval = resolved != null &&
                    definition?.needsApproval?.invoke(arguments) == true
                val askUserNeedsApproval = part.toolName == "ask_user" &&
                    definition?.needsApproval?.invoke(arguments) == true

                when {
                    part.toolName != "ask_user" && part.approvalState == ToolApprovalState.Pending &&
                        !wrappedCallNeedsApproval -> part.copy(approvalState = ToolApprovalState.Approved)

                    part.approvalState == ToolApprovalState.Auto &&
                        (wrappedCallNeedsApproval || askUserNeedsApproval) ->
                        part.copy(approvalState = ToolApprovalState.Pending)

                    else -> part
                }
            }
        )
        if (updated != current) update(updated)
        return updated.getTools().filter { it.isPending }.mapTo(LinkedHashSet()) { it.toolCallId }
    }

    private suspend fun generateStep() {
        appendPendingParts()
        val current = message
        val preparationStartedAt = if (ProviderPerfTrace.isEnabled) ProviderPerfTrace.nowNanos() else null
        val step = hooks.prepareStep(if (current == null) history else history + current)
        preparationStartedAt?.let { startedAt ->
            ProviderPerfTrace.record(
                name = "agent.request.prepare",
                startedAtNanos = startedAt,
                counters = mapOf(
                    "message_count" to step.messages.size.toLong(),
                    "tool_count" to step.params.tools.size.toLong(),
                ),
                labels = mapOf("model" to ProviderPerfTrace.safeLabel(step.params.model.modelId)),
            )
        }
        val params = step.params.copy(
            tools = if (step.allowTools) (request.exposedTools ?: request.tools) else emptyList()
        )
        // 只带着追加内容创建的消息还没有模型 id
        val base = current?.let { it.copy(modelId = it.modelId ?: params.model.id) } ?: UIMessage(
            role = MessageRole.ASSISTANT,
            parts = emptyList(),
            modelId = params.model.id,
        )
        var generated = if (request.stream) {
            stream(
                step.messages,
                params,
                base,
                bufferPreview = step.bufferPreview,
                requestPreparedAtNanos = preparationStartedAt,
            )
        } else {
            generate(step.messages, params, base, bufferPreview = step.bufferPreview)
        }
        val newPartsFrom = base.parts.size
        if (request.stream && step.retryEmptyStreamWithoutStreaming &&
            !generated.hasVisibleOrToolContent(newPartsFrom, includeReasoning = !step.requireVisibleReply)
        ) {
            generated = generate(step.messages, params, base, bufferPreview = step.bufferPreview)
        }
        if (!step.allowTools) {
            generated = generated.copy(parts = generated.parts.take(newPartsFrom) +
                generated.parts.drop(newPartsFrom).filterNot { it is UIMessagePart.Tool })
        }
        if (!generated.hasVisibleOrToolContent(newPartsFrom, includeReasoning = !step.requireVisibleReply)) {
            // 成功 HTTP 却没有任何文本/思考/工具调用（例如只收到 Finish 的空流）不能静默当完成
            throw IllegalStateException("Empty model response: no visible content or tool call in this step")
        }
        update(
            hooks.finishStep(generated, newPartsFrom = newPartsFrom)
                .tagNewToolBatch(newPartsFrom)
                .copy(finishedAt = now())
        )
    }

    // 续写普通回复时最后一个 part 不是执行完的工具或通知，这时追加会把续写变成新的一轮
    private suspend fun appendPendingParts() {
        val current = message
        if (current != null && !current.parts.lastOrNull().isModelsTurn()) return
        val parts = hooks.pendingParts()
        if (parts.isEmpty()) return
        val base = current ?: UIMessage(role = MessageRole.ASSISTANT, parts = emptyList())
        update(base.copy(parts = base.parts + parts))
    }

    private suspend fun stream(
        messages: List<UIMessage>,
        params: TextGenerationParams,
        base: UIMessage,
        bufferPreview: Boolean,
        requestPreparedAtNanos: Long?,
    ): UIMessage {
        // 多轮工具调用共用同一条助手消息，消息上已有的 usage 和耗时来自之前的步骤。
        // 本步从清空的统计开始（merge 只适合同一次请求内的快照），再与之前的步骤累加。
        val stepStart = base.copy(usage = null, generationTimeMs = null)
        return try {
            var attemptNumber = 0
            withRetry(request.retry, onRetry = { events.emit(AgentEvent.Retrying(it)) }) {
                attemptNumber++
                // 每次重试都从本步开始时的消息重新合并，不会把重试的响应接在已经展示的半截回复后面；
                // 各次尝试共用同一个消息 id，调用方直接覆盖即可。
                val handler = StreamChunkHandler(params.model)
                var attempt = stepStart
                var firstChunk: TimeMark? = null
                val providerStartedAt = if (ProviderPerfTrace.isEnabled) ProviderPerfTrace.nowNanos() else 0L
                request.provider.streamText(request.providerSetting, messages, params).collect { chunk ->
                    try {
                        val mark = firstChunk ?: TimeSource.Monotonic.markNow().also {
                            firstChunk = it
                            if (ProviderPerfTrace.isEnabled) {
                                val labels = mapOf(
                                    "provider" to ProviderPerfTrace.safeLabel(request.provider::class.simpleName ?: "provider"),
                                    "model" to ProviderPerfTrace.safeLabel(params.model.modelId),
                                )
                                ProviderPerfTrace.record(
                                    name = "agent.provider.call_to_first_chunk",
                                    startedAtNanos = providerStartedAt,
                                    counters = mapOf("attempt" to attemptNumber.toLong()),
                                    labels = labels,
                                )
                                requestPreparedAtNanos?.let { preparedAt ->
                                    ProviderPerfTrace.record(
                                        name = "agent.request_prepare_to_first_chunk",
                                        startedAtNanos = preparedAt,
                                        counters = mapOf("attempt" to attemptNumber.toLong()),
                                        labels = labels,
                                    )
                                }
                            }
                        }
                        attempt = handler.handle(listOf(attempt), chunk).single()
                        // 空响应的 Finish 不能先把空助手消息预览给会话（否则报错后仍留下空气泡）
                        if (!bufferPreview && attempt.hasVisibleOrToolContent(base.parts.size)) {
                            preview(attempt.withStepStats(base, mark.elapsedNow()), newPartsFrom = base.parts.size)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        // 合并失败或下游处理失败都不是网络故障，不能重放模型请求
                        throw StreamChunkHandlingException(e)
                    }
                }
                attempt.withStepStats(base, firstChunk?.elapsedNow() ?: Duration.ZERO)
            }
        } catch (e: StreamChunkHandlingException) {
            throw e.cause
        }
    }

    private suspend fun generate(
        messages: List<UIMessage>,
        params: TextGenerationParams,
        base: UIMessage,
        bufferPreview: Boolean,
    ): UIMessage {
        // 非流式拿不到首 token 时间，只能统计最后一次尝试的整个请求耗时
        var requestMark = TimeSource.Monotonic.markNow()
        val result = withRetry(request.retry, onRetry = { events.emit(AgentEvent.Retrying(it)) }) {
            requestMark = TimeSource.Monotonic.markNow()
            request.provider.generateText(request.providerSetting, messages, params)
        }
        val requestTime = requestMark.elapsedNow()
        // 和流式一样只追加 part，不并进之前步骤的文本或推理里，否则 newPartsFrom 之后就不全是这一步的内容了。
        // 一次请求只有一份 usage；没有返回时保持为空，累加时沿用之前步骤的统计
        val generated = base.copy(
            parts = base.parts + result.message.parts,
            annotations = result.message.annotations.ifEmpty { base.annotations },
            modelId = params.model.id,
            usage = result.usage,
        ).finishReasoning().withStepStats(base, requestTime)
        if (!bufferPreview && generated.hasVisibleOrToolContent(base.parts.size)) {
            preview(generated, newPartsFrom = base.parts.size)
        }
        return generated
    }

    // 按调用顺序逐个执行，每执行完一个就更新一次，中途取消时已经执行的结果不会丢
    private suspend fun executeTools() {
        val tools = checkNotNull(message).getTools().filter { !it.isExecuted }
        var remainingBatchChars = request.maxToolBatchOutputChars
        val nonTextBudget = NonTextBudget(
            partsLeft = request.maxToolOutputNonTextParts,
            bytesLeft = request.maxToolOutputNonTextBytes,
        )
        var stepToolCalls = 0
        for (tool in tools) {
            currentCoroutineContext().ensureActive()
            val nextStepCall = stepToolCalls + 1
            val nextTurnCall = totalToolCalls + 1
            if (nextStepCall > request.maxToolCallsPerStep || nextTurnCall > request.maxToolCallsPerTurn) {
                val limit = if (nextStepCall > request.maxToolCallsPerStep) {
                    "per-step limit ${request.maxToolCallsPerStep}"
                } else {
                    "per-turn limit ${request.maxToolCallsPerTurn}"
                }
                updateTool(tool.toolCallId) {
                    it.copy(
                        output = errorOutput(
                            "Tool call budget exceeded ($limit); this call was not executed."
                        ),
                        finishedAt = it.finishedAt,
                    )
                }
                continue
            }
            stepToolCalls = nextStepCall
            totalToolCalls = nextTurnCall
            // 只给真正运行的工具计时；开始时先写一次，界面才能在执行中实时显示耗时
            val runs = tool.approvalState == ToolApprovalState.Auto || tool.approvalState == ToolApprovalState.Approved
            if (runs) updateTool(tool.toolCallId) { it.copy(startedAt = Clock.System.now(), finishedAt = null) }
            val maxChars = minOf(request.maxToolOutputChars, remainingBatchChars)
            val output = boundToolOutput(
                output = execute(tool),
                maxTextChars = maxChars,
                nonTextBudget = nonTextBudget,
                batchLimited = remainingBatchChars < request.maxToolOutputChars,
            )
            remainingBatchChars = (remainingBatchChars - output.textChars).coerceAtLeast(0)
            // 先写回结果再清理临时文件：update 在 emit 前已经更新内存消息，
            // 即使随后因取消在 emit 处退出，工具结果也不会丢或重复执行。
            updateTool(tool.toolCallId) {
                it.copy(output = output.parts, finishedAt = if (runs) Clock.System.now() else it.finishedAt)
            }
            cleanupOmittedTransientMedia(output.omittedTransientMediaUrls, request.discardToolMedia)
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun updateTool(toolCallId: String, transform: (UIMessagePart.Tool) -> UIMessagePart.Tool) {
        val current = checkNotNull(message)
        update(
            current.copy(
                parts = current.parts.map { part ->
                    if (part is UIMessagePart.Tool && part.toolCallId == toolCallId) transform(part) else part
                }
            )
        )
    }

    private suspend fun execute(tool: UIMessagePart.Tool): List<UIMessagePart> =
        when (val state = tool.approvalState) {
            is ToolApprovalState.Denied -> errorOutput(
                "Tool execution denied by user. Reason: ${state.reason.ifBlank { "No reason provided" }}"
            )

            is ToolApprovalState.Answered -> listOf(UIMessagePart.Text(state.answer))
            ToolApprovalState.Auto, ToolApprovalState.Approved -> runTool(tool)
            ToolApprovalState.Pending -> error("Tool ${tool.toolCallId} is still waiting for approval")
        }

    private suspend fun runTool(tool: UIMessagePart.Tool): List<UIMessagePart> = try {
        val definition = findTool(tool.toolName) ?: error("Tool ${tool.toolName} not found")
        val args = runCatching { json.parseToJsonElement(tool.input.ifBlank { "{}" }) }
            .getOrElse { error("Invalid tool arguments JSON for ${tool.toolName}: ${it.message}") }
        definition.execute(args)
    } catch (e: CancellationException) {
        // 取消必须向上传播，否则停止生成会被误报为工具执行错误
        throw e
    } catch (e: Throwable) {
        errorOutput("[${e.javaClass.name}] ${e.message}\n${e.stackTraceToString()}")
    }

    private fun findTool(name: String) = request.tools.find { it.name == name }

    private suspend fun update(updated: UIMessage) {
        message = updated
        events.emit(AgentEvent.MessageUpdated(updated))
    }

    // 生成中途的内容只发给调用方，这一步结束前循环内部一直基于原始内容合并
    private suspend fun preview(generating: UIMessage, newPartsFrom: Int) {
        events.emit(AgentEvent.MessageUpdated(hooks.previewStep(generating, newPartsFrom)))
    }

    private suspend fun finish(reason: AgentFinishReason) {
        events.emit(AgentEvent.Finished(checkNotNull(message), reason))
    }
}

private fun UIMessage.tagNewToolBatch(newPartsFrom: Int): UIMessage {
    val newTools = parts.drop(newPartsFrom).filterIsInstance<UIMessagePart.Tool>()
    if (newTools.isEmpty()) return this
    val nextStep = (parts.take(newPartsFrom)
        .filterIsInstance<UIMessagePart.Tool>()
        .mapNotNull { it.toolStepIndexOrNull() }
        .maxOrNull() ?: 0) + 1
    val batchId = "$id:$nextStep"
    var changed = false
    val updatedParts = parts.mapIndexed { index, part ->
        if (index >= newPartsFrom && part is UIMessagePart.Tool) {
            changed = true
            part.withToolBatchMetadata(batchId = batchId, stepIndex = nextStep)
        } else {
            part
        }
    }
    return if (changed) copy(parts = updatedParts) else this
}

private fun UIMessagePart?.isModelsTurn() =
    (this is UIMessagePart.Tool && isExecuted) || this is UIMessagePart.Notice

private fun UIMessage.hasVisibleOrToolContent(fromIndex: Int, includeReasoning: Boolean = true): Boolean {
    val newParts = parts.drop(fromIndex)
    val visible = newParts.any { part ->
        when (part) {
            is UIMessagePart.Text -> part.text.isNotBlank()
            is UIMessagePart.Reasoning -> includeReasoning && part.reasoning.isNotBlank()
            is UIMessagePart.Image, is UIMessagePart.Video, is UIMessagePart.Audio, is UIMessagePart.Document -> true
            else -> false
        }
    }
    return visible ||
        newParts.any { it is UIMessagePart.Tool } ||
        newParts.any { it is UIMessagePart.ServerTool && it.isFinished }
}

private fun errorOutput(error: String): List<UIMessagePart> =
    listOf(UIMessagePart.Text(buildJsonObject { put("error", error) }.toString()))

private data class BoundedToolOutput(
    val parts: List<UIMessagePart>,
    val textChars: Int,
    val omittedTransientMediaUrls: List<String> = emptyList(),
)

private data class NonTextBudget(
    var partsLeft: Int,
    var bytesLeft: Long,
)

/**
 * 工具输出进入模型历史前的硬预算：文本按前缀截断，图片/文件等非文本结果按数量和估算字节数限制，
 * 超出部分以显式说明替代。非文本结果同样受批内共享预算约束，避免工具返回大量图片绕过文本上限。
 * 归一化也会把空输出或全空白文本替换为占位结果，避免工具被误判为没执行过或让供应商收到空工具消息。
 */
private fun boundToolOutput(
    output: List<UIMessagePart>,
    maxTextChars: Int,
    nonTextBudget: NonTextBudget,
    batchLimited: Boolean = false,
): BoundedToolOutput {
    if (output.isEmpty() || output.all { it is UIMessagePart.Text && it.text.isBlank() }) {
        return BoundedToolOutput(listOf(UIMessagePart.Text(EMPTY_TOOL_OUTPUT)), textChars = 0)
    }
    val totalTextChars = output.sumOf { (it as? UIMessagePart.Text)?.text?.length ?: 0 }
    val mediaParts = output.filter { it.isToolMediaPart() }
    val totalMediaBytes = mediaParts.sumOf { it.estimatedMediaBytes() }
    if (totalTextChars <= maxTextChars &&
        mediaParts.size <= nonTextBudget.partsLeft &&
        totalMediaBytes <= nonTextBudget.bytesLeft
    ) {
        nonTextBudget.partsLeft -= mediaParts.size
        nonTextBudget.bytesLeft -= totalMediaBytes
        return BoundedToolOutput(output, totalTextChars)
    }
    val kept = ArrayList<UIMessagePart>(output.size + 1)
    var used = 0
    var keptMedia = 0
    var keptMediaBytes = 0L
    var omittedMedia = 0
    var omittedMediaBytes = 0L
    val omittedTransientMediaUrls = mutableListOf<String>()
    for (part in output) {
        if (part is UIMessagePart.Text) {
            if (used >= maxTextChars) continue
            val take = minOf(part.text.length, maxTextChars - used)
            if (take > 0) {
                kept += if (take == part.text.length) part else part.copy(text = part.text.substring(0, take))
                used += take
            }
        } else if (part.isToolMediaPart()) {
            val bytes = part.estimatedMediaBytes()
            if (keptMedia < nonTextBudget.partsLeft && keptMediaBytes + bytes <= nonTextBudget.bytesLeft) {
                kept += part
                keptMedia++
                keptMediaBytes += bytes
            } else {
                omittedMedia++
                omittedMediaBytes += bytes
                if (part.isTransientToolMedia()) {
                    part.toolMediaUrl()?.let(omittedTransientMediaUrls::add)
                }
            }
        } else {
            kept += part
        }
    }
    nonTextBudget.partsLeft = (nonTextBudget.partsLeft - keptMedia).coerceAtLeast(0)
    nonTextBudget.bytesLeft = (nonTextBudget.bytesLeft - keptMediaBytes).coerceAtLeast(0)
    if (totalTextChars > maxTextChars) {
        val budgetNote = when {
            maxTextChars <= 0 -> " (per-step tool output budget exhausted)"
            batchLimited -> " (limited by remaining per-step tool output budget)"
            else -> ""
        }
        kept += UIMessagePart.Text(
            "[Tool output truncated: showing $used of $totalTextChars text characters$budgetNote. " +
                "Use narrower arguments or read a smaller range instead of repeating the same call.]"
        )
    }
    if (omittedMedia > 0) {
        kept += UIMessagePart.Text(
            "[Tool output truncated: omitted $omittedMedia media/file attachment(s) " +
                "(estimated $omittedMediaBytes bytes) to keep this step within the output budget.]"
        )
    }
    return BoundedToolOutput(kept, used, omittedTransientMediaUrls)
}

private fun UIMessagePart.isToolMediaPart(): Boolean =
    this is UIMessagePart.Image || this is UIMessagePart.Video ||
        this is UIMessagePart.Audio || this is UIMessagePart.Document

private fun UIMessagePart.estimatedMediaBytes(): Long {
    val url = when (this) {
        is UIMessagePart.Image -> url
        is UIMessagePart.Video -> url
        is UIMessagePart.Audio -> url
        is UIMessagePart.Document -> url
        else -> return 0L
    }
    return when {
        url.startsWith("data:") -> url.length.toLong()
        url.startsWith("file:") -> runCatching {
            val uri = URI(url)
            if (uri.scheme == "file") File(uri).takeIf { it.isFile }?.length() ?: 0L else 0L
        }.getOrDefault(0L)
        url.startsWith("/") -> runCatching { File(url).takeIf { it.isFile }?.length() ?: 0L }.getOrDefault(0L)
        // 远程与 content URI 不把字节写入上下文，但后续仍可能被下载/编码；给一个保守占位，
        // 让字节预算不能被大量外部图片完全绕过。
        url.startsWith("content:") -> 8L * 1024 * 1024
        url.startsWith("http://") || url.startsWith("https://") -> 1L * 1024 * 1024
        else -> 0L
    }
}

private fun UIMessagePart.isTransientToolMedia(): Boolean {
    val value = metadata?.get(TOOL_MEDIA_TRANSIENT_METADATA)?.jsonPrimitive?.booleanOrNull
    return value == true
}

private fun UIMessagePart.toolMediaUrl(): String? = when (this) {
    is UIMessagePart.Image -> url
    is UIMessagePart.Video -> url
    is UIMessagePart.Audio -> url
    is UIMessagePart.Document -> url
    else -> null
}

private suspend fun cleanupOmittedTransientMedia(
    urls: List<String>,
    discardToolMedia: ((List<String>) -> Unit)?,
) {
    if (urls.isEmpty()) return
    if (discardToolMedia != null) {
        discardToolMedia(urls)
        return
    }
    withContext(Dispatchers.IO) {
        urls.forEach { url ->
            runCatching {
                val uri = URI(url)
                if (uri.scheme == "file") File(uri).delete()
            }
        }
    }
}

// 把本步的 usage 和生成耗时累加到之前步骤的统计上；接收者只带本步的 usage
private fun UIMessage.withStepStats(stepBase: UIMessage, stepTime: Duration): UIMessage = copy(
    usage = stepBase.usage.sum(usage),
    generationTimeMs = (stepBase.generationTimeMs ?: 0L) + stepTime.inWholeMilliseconds,
    // 上下文占用只看最后一次请求，usage 是多步累计值；本步没返回 usage 时沿用之前步骤的
    lastUsage = usage ?: stepBase.lastUsage,
    stepCount = (stepBase.stepCount ?: 0) + 1,
)

private fun now() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
