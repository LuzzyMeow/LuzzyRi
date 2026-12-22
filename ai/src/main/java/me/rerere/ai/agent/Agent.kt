package me.rerere.ai.agent

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonElement
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

/**
 * 一次 agent 运行的输入。
 *
 * [messages] 的最后一条是助手消息时，从它继续：先处理它上面还没执行的工具调用（比如审批之后），
 * 再请求模型；否则新建一条助手消息。一次运行只产出这一条助手消息，其余消息只读，不会被改写。
 */
data class AgentRequest(
    val provider: Provider<ProviderSetting>,
    val providerSetting: ProviderSetting,
    val messages: List<UIMessage>,
    /** Complete execution registry, including tools hidden from the model behind dynamic wrappers. */
    val tools: List<Tool> = emptyList(),
    val stream: Boolean = true,
    /** 最多请求模型的次数 */
    val maxSteps: Int = 256,
    /** 单个模型步骤最多执行的工具调用数；超出部分只返回错误结果，不再执行。 */
    val maxToolCallsPerStep: Int = DEFAULT_MAX_TOOL_CALLS_PER_STEP,
    /** 本次 Agent 运行最多执行的工具调用总数。 */
    val maxToolCallsPerTurn: Int = DEFAULT_MAX_TOOL_CALLS_PER_TURN,
    val retry: RetryPolicy = RetryPolicy.NONE,
    /**
     * 单个工具结果可写入模型历史的文本字符上限。超过后只保留前缀并明确告知模型截断，
     * 非文本结果（图片、文件等）保持完整。与 DSH 的“中间结果有界、外层输出受硬上限约束”一致。
     */
    val maxToolOutputChars: Int = DEFAULT_MAX_TOOL_OUTPUT_CHARS,
    /** 同一批工具调用合计的文本字符上限，避免一次并行/连续工具调用把上下文撑爆。 */
    val maxToolBatchOutputChars: Int = DEFAULT_MAX_TOOL_BATCH_OUTPUT_CHARS,
    /**
     * 同一批工具调用可回注模型的图片/文档等非文本 part 数量上限。
     * 单个工具返回过多图片时只保留前一部分并告知模型，避免绕过文本预算撑爆上下文。
     */
    val maxToolOutputNonTextParts: Int = DEFAULT_MAX_TOOL_OUTPUT_NON_TEXT_PARTS,
    /** 同一批工具调用可回注模型的非文本 part 估算总字节上限（data URL 按字符数计）。 */
    val maxToolOutputNonTextBytes: Long = DEFAULT_MAX_TOOL_OUTPUT_NON_TEXT_BYTES,
    /**
     * 删除被预算裁掉的 transient 本地媒体。应用层传入 FilesManager 清理，
     * 以便同时移除磁盘文件和托管文件记录；为空时退回直接删除本地文件。
     */
    val discardToolMedia: ((List<String>) -> Unit)? = null,
    /** Model-visible tools. Null preserves the legacy behavior and exposes every registered tool. */
    val exposedTools: List<Tool>? = null,
    /** Resolves wrapped calls to the authorized tool and arguments used for approval checks. */
    val resolveToolCall: (suspend (toolName: String, arguments: JsonElement) -> AgentToolCallResolution?)? = null,
)

data class AgentToolCallResolution(
    val tool: Tool,
    val arguments: JsonElement,
)

const val DEFAULT_MAX_TOOL_OUTPUT_CHARS: Int = 512 * 1024
const val DEFAULT_MAX_TOOL_BATCH_OUTPUT_CHARS: Int = 1024 * 1024
const val DEFAULT_MAX_TOOL_OUTPUT_NON_TEXT_PARTS: Int = 16
const val DEFAULT_MAX_TOOL_OUTPUT_NON_TEXT_BYTES: Long = 32L * 1024 * 1024
const val DEFAULT_MAX_TOOL_CALLS_PER_STEP: Int = 32
const val DEFAULT_MAX_TOOL_CALLS_PER_TURN: Int = 128
/** 工具返回的临时媒体文件元数据键：被批预算裁掉时允许 AgentLoop 清理对应本地文件。 */
const val TOOL_MEDIA_TRANSIENT_METADATA: String = "transient"

/** 调用方在循环各个节点上的介入点 */
interface AgentHooks {
    /**
     * 每次请求模型之前调用，返回这一步实际发出的消息和参数，系统提示词、上下文裁剪、输入转换都在这里做。
     *
     * [messages] 是历史加上本轮的助手消息；第一步还没有内容时不包含它。
     * 默认使用 [AgentRequest.exposedTools]（为空时使用完整 [AgentRequest.tools]），
     * 文本专用阶段可通过 [StepRequest.allowTools] 暂停工具调用。
     */
    suspend fun prepareStep(messages: List<UIMessage>): StepRequest

    /**
     * 生成过程中每次发出更新之前调用，返回值只用于这一次 [AgentEvent.MessageUpdated]，不会写回循环内部。
     * 适合 think 标签这类要边生成边展示、等这一步结束才真正处理的转换；[newPartsFrom] 的含义同 [finishStep]。
     */
    suspend fun previewStep(message: UIMessage, newPartsFrom: Int): UIMessage = message

    /**
     * 每一步生成结束、执行工具之前调用，返回值作为这一步的结果。
     *
     * 下标 [newPartsFrom] 及之后的 part 是这一步新生成的；之前的来自更早的步骤，已经处理过一次。
     */
    suspend fun finishStep(message: UIMessage, newPartsFrom: Int): UIMessage = message

    /**
     * Called after a completed model step with no pending tool calls. Return an updated message to insert an
     * intermediate node and ask the model for another step, or null to finish the turn.
     */
    suspend fun continueAfterStep(message: UIMessage): UIMessage? = null

    /**
     * 请求模型之前、[prepareStep] 之前调用，返回要追加到本轮助手消息末尾的 part，通常是 [UIMessagePart.Notice]。
     *
     * 只在轮到模型回复时调用：新的一轮开始时，一批工具执行完之后，或消息以通知结尾时；续写已有的回复时不调用，
     * 否则追加的内容会变成新的一轮。返回的 part 会立即写回消息，调用方取出后应当不再重复返回。
     */
    suspend fun pendingParts(): List<UIMessagePart> = emptyList()

    /**
     * 一批工具执行完、再次请求模型之前调用，返回 true 时以 [AgentFinishReason.Paused] 结束这次运行。
     *
     * 这时 [message] 上的工具调用都已经有结果，调用方可以在这里改写历史（比如压缩上下文）再开始下一次运行。
     */
    suspend fun shouldPause(message: UIMessage): Boolean = false
}

data class StepRequest(
    val messages: List<UIMessage>,
    val params: TextGenerationParams,
    val retryEmptyStreamWithoutStreaming: Boolean = false,
    val allowTools: Boolean = true,
    val requireVisibleReply: Boolean = false,
    /**
     * 为 true 时，本步生成过程中不发送 [AgentEvent.MessageUpdated] 预览；
     * 调用方可在 [AgentHooks.finishStep] 完成检测、缓冲或重写后，再由循环一次性提交最终消息。
     */
    val bufferPreview: Boolean = false,
)

sealed interface AgentEvent {
    /** 本轮助手消息的最新内容，整次运行 id 不变 */
    data class MessageUpdated(val message: UIMessage) : AgentEvent

    /** 请求失败，即将重试；之后再收到 [MessageUpdated] 说明重试的请求已经返回内容 */
    data class Retrying(val attempt: RetryAttempt) : AgentEvent

    /** 运行结束，总是最后一个事件；出错时直接抛出异常，不会发出这个事件 */
    data class Finished(val message: UIMessage, val reason: AgentFinishReason) : AgentEvent
}

sealed interface AgentFinishReason {
    /** 模型最后一步没有再调用工具 */
    data object Completed : AgentFinishReason

    /** 有工具在等待用户审批；写入审批结果后，用这条消息再运行一次即可继续 */
    data class AwaitingApproval(val toolCallIds: Set<String>) : AgentFinishReason

    /** [AgentHooks.shouldPause] 要求停下：工具都已经执行，模型还没有回复；再运行一次即可继续 */
    data object Paused : AgentFinishReason

    /** 达到 [AgentRequest.maxSteps]，最后一步调用的工具已经执行，但模型还没有回复 */
    data object StepLimitReached : AgentFinishReason
}

/**
 * 运行 agent 循环：请求模型 → 执行工具 → 再请求模型，直到模型不再调用工具、有工具需要审批、调用方要求暂停或达到步数上限。
 *
 * 工具按调用顺序逐个执行，有任意一个需要审批时，同一批的工具都等审批后再一起执行。
 * 返回的 Flow 不切换调度器，Provider 请求和工具执行都在收集方的上下文里运行，需要时由调用方 flowOn。
 * 取消时直接抛出，最后一个 [AgentEvent.MessageUpdated] 就是取消前的状态，已经执行完的工具结果都在里面。
 */
fun runAgent(request: AgentRequest, hooks: AgentHooks): Flow<AgentEvent> = flow {
    require(request.maxSteps > 0) { "maxSteps must be positive" }
    require(request.maxToolCallsPerStep > 0) { "maxToolCallsPerStep must be positive" }
    require(request.maxToolCallsPerTurn > 0) { "maxToolCallsPerTurn must be positive" }
    require(request.maxToolOutputChars > 0) { "maxToolOutputChars must be positive" }
    require(request.maxToolBatchOutputChars > 0) { "maxToolBatchOutputChars must be positive" }
    require(request.maxToolOutputNonTextParts > 0) { "maxToolOutputNonTextParts must be positive" }
    require(request.maxToolOutputNonTextBytes > 0) { "maxToolOutputNonTextBytes must be positive" }
    AgentLoop(request, hooks, this).run()
}
