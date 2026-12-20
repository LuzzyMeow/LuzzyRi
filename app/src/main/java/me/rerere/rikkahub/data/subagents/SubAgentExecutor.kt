package me.rerere.rikkahub.data.subagents

import kotlinx.coroutines.flow.collect
import me.rerere.ai.core.MessageRole
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.runAgent
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getGlobalChatModel
import me.rerere.rikkahub.data.repository.ConversationRepository
import kotlin.uuid.Uuid

data class SubAgentExecutionRequest(
    val teamId: String,
    val runId: String,
    val conversationId: String = "",
    val assistantId: String = "",
    val parentRunId: String? = null,
    val name: String = "subagent",
    val role: String? = null,
    val prompt: String,
    val contextMode: String,
    val workspaceCwd: String? = null,
    val mailboxBaseline: Set<String>? = null,
    val modelId: String? = null,
    val maxSteps: Int = 64,
    val tokenBudget: Long? = null,
)

data class SubAgentExecutionResult(
    val text: String,
    val diagnostic: String? = null,
    val stopReason: String = RunStatus.COMPLETED,
    val usedTokens: Long? = null,
)

interface SubAgentExecutor {
    suspend fun execute(request: SubAgentExecutionRequest): SubAgentExecutionResult
}

class ProviderSubAgentExecutor(
    private val providerManager: ProviderManager,
    private val settingsStore: SettingsStore,
    private val store: SubAgentStore,
    private val collaboration: SubAgentCollaboration,
    private val conversationRepository: ConversationRepository,
    private val toolRegistry: SubAgentToolRegistry,
    private val workspaceToolsForSubAgent: (suspend (String, Uuid, String) -> List<Tool>)? = null,
) : SubAgentExecutor {
    override suspend fun execute(request: SubAgentExecutionRequest): SubAgentExecutionResult {
        val settings = settingsStore.awaitLoaded()
        val assistant = settings.assistants.firstOrNull { it.id.toString() == request.assistantId }
        val model = request.modelId?.let { requested ->
            settings.providers.asSequence().flatMap { it.models.asSequence() }.firstOrNull {
                (it.modelId == requested || it.id.toString() == requested) &&
                    it.type == me.rerere.ai.provider.ModelType.CHAT
            } ?: error("找不到可用于子代理的聊天模型：$requested")
        } ?: assistant?.chatModelId
            ?.let { settings.findModelById(it) }
            ?.takeIf { it.type == me.rerere.ai.provider.ModelType.CHAT }
            ?: settings.getGlobalChatModel()
            ?: error("没有可用的聊天模型")
        val providerSetting = model.findProvider(settings.providers) ?: error("找不到模型对应的供应商")
        @Suppress("UNCHECKED_CAST")
        val provider = providerManager.getProviderByType(providerSetting) as Provider<ProviderSetting>
        val forkContext = if (request.contextMode == "fork") {
            runCatching { buildForkContext(request.conversationId) }.getOrNull()
        } else {
            null
        }
        val systemPrompt = buildString {
            appendLine("你是 LuzzyRi 主代理派遣的子代理「${request.name}」（run_id=${request.runId}）。")
            appendLine("只处理分配给你的任务，把结论、证据、产物位置和未完成事项写在最终回复中。")
            if (!request.role.isNullOrBlank()) appendLine("角色：${request.role}")
            if (!request.workspaceCwd.isNullOrBlank()) appendLine("工作区目录：${request.workspaceCwd}")
            assistant?.systemPrompt?.trim()?.takeIf { it.isNotEmpty() }?.let { prompt ->
                appendLine("角色系统设定（只读上下文）：")
                appendLine(prompt.take(12_000))
            }
            appendLine("上下文模式：${request.contextMode}。")
            appendLine(
                "你可以使用 team_send_message 与主代理（to=lead）或其他子代理沟通，使用 team_read_messages 读取消息；" +
                    "使用 team_list_tasks、team_get_task、team_create_task、team_update_task 协作共享任务板。" +
                    "认领任务后及时更新状态，完成后填写 result_summary。不得编造文件、工具执行结果或未获得的证据。"
            )
        }.trim()
        val messages = buildList {
            add(UIMessage.system(systemPrompt))
            if (!forkContext.isNullOrBlank()) {
                add(UIMessage.user("以下是主会话的近期上下文（fork 模式，可能被截断）：\n\n$forkContext"))
            }
            add(UIMessage.user(request.prompt))
        }
        val inherited = toolRegistry.get(request.conversationId)
        val conversationUuid = runCatching { Uuid.parse(request.conversationId) }.getOrNull()
        val workspaceToolFactory = workspaceToolsForSubAgent
        val overriddenWorkspace = if (
            conversationUuid != null &&
            !request.workspaceCwd.isNullOrBlank() &&
            workspaceToolFactory != null
        ) {
            runCatching {
                workspaceToolFactory.invoke(request.assistantId, conversationUuid, request.workspaceCwd)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val workspaceToolNames = setOf(
            "workspace_read_file",
            "workspace_write_file",
            "workspace_edit_file",
            "workspace_shell",
            "workspace_shell_output",
            "workspace_shell_kill",
        )
        val tools: List<Tool> = buildSubAgentWorkerTools(request, collaboration, store) +
            if (overriddenWorkspace.isNotEmpty()) {
                inherited.filterNot { it.name in workspaceToolNames } + overriddenWorkspace
            } else {
                inherited
            }
        val deliveredMessages = mutableSetOf<String>()
        val startedAt = System.currentTimeMillis()
        var finished: UIMessage? = null
        var finishReason: AgentFinishReason? = null
        val mailboxBaseline = request.mailboxBaseline ?: emptySet()
        val hooks = object : AgentHooks {
            override suspend fun prepareStep(messages: List<UIMessage>): StepRequest = StepRequest(
                messages = messages,
                params = TextGenerationParams(
                    model = model,
                    maxTokens = request.tokenBudget?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt(),
                    sessionId = "subagent:" + request.runId,
                ),
            )

            override suspend fun pendingParts(): List<UIMessagePart> {
                val incoming = runCatching {
                    collaboration.messageViews(
                        teamId = request.teamId,
                        visibleToRunId = request.runId,
                        unreadOnly = true,
                        limit = 20,
                    )
                }.getOrDefault(emptyList()).filter { message ->
                    // 只投递启动后新到达的团队消息，不依赖 500ms 时间窗；更早的未读消息用 team_read_messages 主动读取。
                    message.id !in deliveredMessages &&
                        message.id !in mailboxBaseline &&
                        message.senderRunId != request.runId
                }
                if (incoming.isEmpty()) return emptyList()
                deliveredMessages += incoming.map { it.id }
                runCatching { collaboration.markMessagesRead(request.teamId, incoming.map { it.id }) }
                return incoming.map { message ->
                    UIMessagePart.Notice(
                        title = "团队消息 · ${message.senderName}",
                        text = message.content,
                    )
                }
            }
        }
        runAgent(
            AgentRequest(
                provider = provider,
                providerSetting = providerSetting,
                messages = messages,
                tools = tools,
                maxSteps = request.maxSteps,
                stream = false,
            ),
            hooks,
        ).collect { event ->
            if (event is AgentEvent.Finished) {
                finished = event.message
                finishReason = event.reason
            }
        }
        val finalMessage = finished ?: error("子代理没有产生最终回复")
        val text = finalMessage.parts.filterIsInstance<UIMessagePart.Text>()
            .joinToString("\n") { it.text.trim() }
            .trim()
        if (text.isEmpty()) error("子代理没有产生最终文本回复")
        val diagnostic = when (finishReason) {
            AgentFinishReason.StepLimitReached -> "step_limit_reached"
            is AgentFinishReason.AwaitingApproval -> "awaiting_approval"
            AgentFinishReason.Paused -> "paused"
            else -> null
        }
        return SubAgentExecutionResult(
            text = text,
            diagnostic = diagnostic,
            stopReason = RunStatus.COMPLETED,
            usedTokens = finalMessage.usage?.totalTokens?.toLong(),
        )
    }

    private suspend fun buildForkContext(conversationId: String): String? {
        val uuid = runCatching { Uuid.parse(conversationId) }.getOrNull() ?: return null
        val conversation = conversationRepository.getConversationById(uuid) ?: return null
        val transcript = conversation.currentMessages
            .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
            .takeLast(24)
            .map { message ->
                val speaker = if (message.role == MessageRole.USER) "用户" else "角色"
                val text = message.parts
                    .filterIsInstance<UIMessagePart.Text>()
                    .joinToString("\n") { it.text.trim() }
                    .trim()
                    .take(1_500)
                if (text.isBlank()) null else "$speaker：$text"
            }
            .filterNotNull()
            .joinToString("\n\n")
        if (transcript.isBlank()) return null
        return transcript.takeLast(12_000)
    }
}
