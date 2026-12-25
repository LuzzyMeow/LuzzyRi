package me.rerere.rikkahub.service

import android.app.Application
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.utils.PerfTrace
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.agent.RetryAttempt
import me.rerere.ai.agent.runAgent
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isEmptyInputMessage
import me.rerere.ai.ui.limitContext
import me.rerere.common.android.Logging
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.ChatRequestFactory
import me.rerere.rikkahub.data.ai.ChatTurnContext
import me.rerere.rikkahub.data.ai.ConversationMetaGenerator
import me.rerere.rikkahub.data.ai.TITLE_UNCHANGED
import me.rerere.rikkahub.data.ai.shouldRefreshDynamicTitle
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.ai.RpMemoryManager
import me.rerere.rikkahub.data.ai.TranslationHandler
import me.rerere.rikkahub.data.ai.translation.buildTranslationSourceText
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.ai.compaction.CompactionArchive
import me.rerere.rikkahub.data.ai.compaction.CompactionAudit
import me.rerere.rikkahub.data.ai.compaction.CompactionEstimator
import me.rerere.rikkahub.data.ai.compaction.CompactionProfiles
import me.rerere.rikkahub.data.ai.compaction.CompactionStatsStore
import me.rerere.rikkahub.data.ai.compaction.CompactionThresholdResolver
import me.rerere.rikkahub.data.ai.compaction.WeaveSummaryPrompt
import me.rerere.rikkahub.data.ai.compaction.isContextOverflowError
import me.rerere.rikkahub.data.ai.rtk.RtkCompressor
import me.rerere.rikkahub.data.ai.tools.InvalidMcpServerNamesException
import me.rerere.rikkahub.data.ai.tools.firstRequestExposureForModel
import me.rerere.rikkahub.data.ai.uiscript.UiScriptVariableEngine
import me.rerere.rikkahub.data.ai.uiscript.activeUiScriptsOf
import me.rerere.rikkahub.data.ai.tools.PRESENT_FILE_TOOL_NAME
import me.rerere.rikkahub.data.ai.tools.SHOW_IMAGE_TOOL_NAME
import me.rerere.rikkahub.data.ai.tools.shouldUseExternalWebSearch
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.ChatSendMode
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.chatDraftStore
import me.rerere.rikkahub.data.files.clearChatDraft
import me.rerere.rikkahub.data.files.releasePendingNewConversation
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.model.cancelInterruptedTools
import me.rerere.rikkahub.data.model.deleteMessage
import me.rerere.rikkahub.data.model.editMessage
import me.rerere.rikkahub.data.model.fillModelSnapshots
import me.rerere.rikkahub.data.model.fork
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.getStoredAssistantOf
import me.rerere.rikkahub.data.model.insertContextCheckpoint
import me.rerere.rikkahub.data.model.isAwaitingToolApproval
import me.rerere.rikkahub.data.model.lastContextTokens
import me.rerere.rikkahub.data.model.localFileUrls
import me.rerere.rikkahub.data.model.replaceUserRegexes
import me.rerere.rikkahub.data.model.rpMemoryTurns
import me.rerere.rikkahub.data.model.selectBranch
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.data.model.withAssistantUpdate
import me.rerere.rikkahub.data.model.withNodeFavorite
import me.rerere.rikkahub.data.model.withToolApproval
import me.rerere.rikkahub.data.model.withTranslation
import me.rerere.rikkahub.data.model.withoutConversationFields
import me.rerere.rikkahub.data.model.UiScriptVariableMode
import me.rerere.rikkahub.data.model.withoutUnresumableToolCalls
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.RpMemoryRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.subagents.SubAgentCoordinator
import me.rerere.rikkahub.data.groups.GroupChatExecutor
import me.rerere.rikkahub.data.groups.GroupRunStatus
import me.rerere.rikkahub.data.groups.groupOpeningCandidates
import me.rerere.rikkahub.data.groups.selectGroupOpeningCandidate
import me.rerere.rikkahub.web.BadRequestException
import me.rerere.rikkahub.web.NotFoundException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.uuid.Uuid
import java.util.LinkedHashMap

private const val TAG = "ChatService"

internal suspend fun <T> prepareChatRequestOnDefault(block: suspend () -> T): T =
    withContext(Dispatchers.Default) { block() }

internal const val GROUP_OPENING_REQUIRED_MESSAGE = "新建群聊前必须选择开场角色"

internal class GroupOpeningRequiredException : IllegalStateException(GROUP_OPENING_REQUIRED_MESSAGE)

internal enum class NewConversationOrigin {
    /** User opened a new chat page: groups with opening candidates must pick one first. */
    UserNewChat,

    /** Internal fallback, reset, delete, or cleanup must never require an opening selection. */
    InternalFallback,
}

/**
 * Builds the in-memory conversation used when a new chat page is opened or an internal
 * session fallback is needed. Opening selection is enforced only for [NewConversationOrigin.UserNewChat],
 * so internal delete/reset paths can never be blocked by group opening candidates.
 */
internal fun buildNewConversationDraft(
    conversationId: Uuid,
    settings: Settings,
    pendingOwner: Uuid?,
    allowDeletedPendingOwner: Boolean,
    pendingDraftEmpty: Boolean,
    origin: NewConversationOrigin,
): Conversation {
    val ownerAssistant = pendingOwner
        ?.let { ownerId -> settings.assistants.firstOrNull { it.id == ownerId } }
    val assistant = when {
        ownerAssistant != null -> ownerAssistant
        pendingOwner != null &&
            !allowDeletedPendingOwner &&
            !pendingDraftEmpty ->
            error("分享目标角色已被删除，请重新从外部应用分享")
        else -> settings.getCurrentAssistant()
    }
    if (origin == NewConversationOrigin.UserNewChat &&
        assistant.isGroup &&
        settings.groupOpeningCandidates(assistant).isNotEmpty()
    ) {
        throw GroupOpeningRequiredException()
    }
    return Conversation.ofId(
        id = conversationId,
        assistantId = assistant.id,
        newConversation = true,
    ).updateCurrentMessages(assistant.presetMessages)
}

internal fun buildNewGroupConversationDraft(
    conversationId: Uuid,
    settings: Settings,
    group: Assistant,
    groupOpeningMemberId: Uuid?,
): Conversation {
    val opening = selectGroupOpeningCandidate(
        candidates = settings.groupOpeningCandidates(group),
        selectedMemberId = groupOpeningMemberId,
    )
    return Conversation.ofId(
        id = conversationId,
        assistantId = group.id,
        newConversation = true,
    ).updateCurrentMessages(opening?.messagesWithAuthorSnapshot().orEmpty())
}

internal fun assistantConversationIdsForDeletion(
    persisted: Collection<Uuid>,
    loaded: Collection<Uuid>,
    pending: Collection<Uuid>,
): List<Uuid> = (persisted + loaded + pending).distinct()

// 一轮回复里连续调用工具可以跑很久，每隔这么久把已经执行完的步骤落一次库
private val TurnCheckpointInterval = 30.seconds

internal fun shouldInterjectChatSend(
    sendMode: ChatSendMode,
    answer: Boolean,
    isGenerating: Boolean,
    activity: SessionActivity?,
): Boolean = sendMode == ChatSendMode.INTERJECT &&
    answer &&
    isGenerating &&
    activity == SessionActivity.Generating

data class ChatError(
    val id: Uuid = Uuid.random(),
    val title: String? = null,
    val error: Throwable,
    val conversationId: Uuid? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val solution: ChatErrorSolution? = null,
)

enum class ChatErrorSolution {
    CheckFastModelSettings,
}

class ChatService(
    private val context: Application,
    private val appScope: AppScope,
    private val appEventBus: AppEventBus,
    private val settingsStore: SettingsStore,
    private val conversationRepo: ConversationRepository,
    private val requestFactory: ChatRequestFactory,
    private val memoryConsolidationScheduler: MemoryConsolidationScheduler,
    private val rpMemoryManager: RpMemoryManager,
    private val rpMemoryRepository: RpMemoryRepository,
    private val memoryRepository: MemoryRepository,
    private val translationHandler: TranslationHandler,
    private val metaGenerator: ConversationMetaGenerator,
    val mcpManager: McpManager,
    private val filesManager: FilesManager,
    private val folderRepository: FolderRepository,
    private val backgroundShellManager: BackgroundShellManager,
    private val compactionStats: CompactionStatsStore,
    private val subAgentCoordinator: SubAgentCoordinator,
    private val groupChatExecutor: GroupChatExecutor,
) {
    private val queuedSendStartedAt = LinkedHashMap<Uuid, Long>(256)

    private fun rememberQueuedSendStart(id: Uuid, startedAtNanos: Long) {
        synchronized(queuedSendStartedAt) {
            queuedSendStartedAt[id] = startedAtNanos
            while (queuedSendStartedAt.size > 256) {
                val oldest = queuedSendStartedAt.entries.iterator()
                oldest.next()
                oldest.remove()
            }
        }
    }

    private fun takeQueuedSendStart(id: Uuid): Long? = synchronized(queuedSendStartedAt) {
        queuedSendStartedAt.remove(id)
    }

    init {
        groupChatExecutor.messageAppender = append@{ conversationId, message ->
            // 会话被删除后，迟到的群聊回复绝不能创建会话；先检查数据库和服务端会话状态。
            val exists = conversationRepo.getConversationById(conversationId) != null ||
                sessionManager.get(conversationId)?.takeIf { it.existsInDatabase } != null
            if (!exists || groupChatExecutor.hasActiveRun(conversationId).not()) {
                Log.w(TAG, "group message dropped for missing or inactive conversation $conversationId")
                return@append
            }
            withLoadedSession(conversationId, createIfMissing = false) { session ->
                session.appendMessageNode(
                    MessageNode(messages = listOf(message), selectIndex = 0)
                )
            }
        }
        groupChatExecutor.onRunFinished = finish@{ conversationId ->
            val session = sessionManager.get(conversationId)
            val persisted = conversationRepo.getConversationById(conversationId)
            val live = session?.takeIf { it.isInitialized && it.existsInDatabase }?.state?.value
            val conversation = persisted ?: live
            if (conversation == null) {
                Log.w(TAG, "skip group finish hooks for deleted conversation $conversationId")
                return@finish
            }
            if (conversation != null) {
                val settings = settingsStore.awaitLoaded()
                val assistant = settings.getStoredAssistantOf(conversation)
                if (assistant.memoryMode == AssistantMemoryMode.RP && settings.rpMemory.enabled) {
                    memoryConsolidationScheduler.onTurnFinished(conversation)
                }
                sessionManager.launchWithSession(conversationId) { generateTitle(conversationId) }
                sessionManager.launchWithSession(conversationId) { generateSuggestion(conversationId) }
            }
        }
    }
    fun groupLiveState() = groupChatExecutor.live
    fun stopGroupChat(conversationId: Uuid) = groupChatExecutor.cancel(conversationId)
    fun resumeGroupChat(conversationId: Uuid) {
        val session = sessionManager.getOrCreate(conversationId)
        synchronized(session) {
            if (!session.canStartNextTurn) return
            val job = launchGenerationJob(
                conversationId = conversationId,
                keepAliveInBackground = true,
            ) {
                try {
                    val groupJob = groupChatExecutor.resume(conversationId)
                    try {
                        groupJob.join()
                    } catch (e: CancellationException) {
                        groupChatExecutor.cancel(conversationId)
                        throw e
                    }
                    _generationDoneFlow.emit(conversationId)
                } catch (e: CancellationException) {
                    groupChatExecutor.cancel(conversationId)
                    throw e
                }
            }
            session.setJob(job)
        }
    }
    fun observeGroupRun(conversationId: Uuid) = groupChatExecutor.observeLatestRun(conversationId)

    private val compactionArchive = CompactionArchive(File(context.filesDir, "compaction"))

    /** 一次 agent 运行发给模型的消息，和回复要写进的节点 */
    private class ReplyTarget(val history: List<UIMessage>, val nodeId: Uuid) {
        /** 接着已有的助手消息写时是它的 id，新开回复时为空 */
        val continuedMessageId: Uuid? get() = history.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }?.id
    }

    internal fun replyTargetFor(
        conversation: Conversation,
        regenerateNodeId: Uuid? = null,
    ): Pair<List<UIMessage>, Uuid> = replyTargetOf(conversation, regenerateNodeId)

    private fun nextReplyTarget(
        conversation: Conversation,
        regenerateNodeId: Uuid? = null,
    ): ReplyTarget = replyTargetOf(conversation, regenerateNodeId)
        .let { (history, nodeId) -> ReplyTarget(history, nodeId) }

    private fun Conversation.turnNumberAtMessage(messageId: Uuid): Int? {
        val nodeIndex = messageNodes.indexOfFirst { node ->
            node.messages.any { it.id == messageId }
        }
        if (nodeIndex < 0) return null
        return messageNodes.take(nodeIndex + 1)
            .map { it.currentMessage }
            .rpMemoryTurns()
            .lastOrNull()
            ?.number
    }

    private fun replyTargetOf(
        conversation: Conversation,
        regenerateNodeId: Uuid?,
    ): Pair<List<UIMessage>, Uuid> {
        val nodes = conversation.messageNodes
        var history = if (regenerateNodeId != null) {
            val index = nodes.indexOfFirst { it.id == regenerateNodeId }
            check(index != -1) { "Message node $regenerateNodeId not found" }
            conversation.currentMessages.take(index)
        } else {
            conversation.currentMessages
        }
        val nodeId = when {
            history.lastOrNull()?.role == MessageRole.ASSISTANT -> nodes[history.lastIndex].id
            regenerateNodeId != null -> regenerateNodeId
            else -> Uuid.random()
        }
        return history to nodeId
    }

    /** 一轮生成的结果 */
    private sealed interface TurnResult {
        data class Finished(val reason: AgentFinishReason) : TurnResult

        /** 没能完成：错误已经报告给用户，消息队列也已暂停 */
        data object Failed : TurnResult
    }

    private val conversationStore = object : ConversationStore {
        override suspend fun prepareWrite(): (Conversation) -> Conversation {
            // 会话落库即视为开始，此时把助手的配置固定到会话上
            val settings = settingsStore.awaitLoaded()
            return { it.bindConfig(settings).fillModelSnapshots(settings) }
        }

        override suspend fun write(previous: Conversation?, current: Conversation) {
            if (previous == null && !conversationRepo.existsConversationById(current.id)) {
                conversationRepo.insertConversation(current)
            } else {
                conversationRepo.updateConversation(current)
            }
            if (previous != null && previous.messageNodes !== current.messageNodes) {
                withContext(Dispatchers.IO) { deleteUnreferencedFiles(previous, current) }
                val currentNodeIds = current.messageNodes.mapTo(HashSet()) { it.id }
                val removedNodeIds = previous.messageNodes.map { it.id }.filterNot { it in currentNodeIds }
                if (removedNodeIds.isNotEmpty()) conversationRepo.deleteNodeFavorites(current.id, removedNodeIds)
            }
        }
    }

    private val sessionManager = ConversationSessionManager(
        scope = appScope,
        store = conversationStore,
        createInitialConversation = { id ->
            Conversation.ofId(id, assistantId = settingsStore.settingsFlow.value.getCurrentAssistant().id)
        },
        onGenerationFinished = ::onSessionGenerationFinished,
        onSessionRemoved = memoryConsolidationScheduler::onConversationLeft,
    )

    // 错误状态
    private val _errors = MutableStateFlow<List<ChatError>>(emptyList())
    val errors: StateFlow<List<ChatError>> = _errors.asStateFlow()

    fun addError(
        error: Throwable,
        conversationId: Uuid? = null,
        title: String? = null,
        solution: ChatErrorSolution? = null,
    ) {
        if (error is CancellationException) return
        _errors.update {
            it + ChatError(title = title, error = error, conversationId = conversationId, solution = solution)
        }
    }

    fun dismissError(id: Uuid) {
        _errors.update { list -> list.filter { it.id != id } }
    }

    fun clearAllErrors() {
        _errors.value = emptyList()
    }

    // 生成完成流
    private val _generationDoneFlow = MutableSharedFlow<Uuid>()
    val generationDoneFlow: SharedFlow<Uuid> = _generationDoneFlow.asSharedFlow()
    private val _conversationDeletedFlow = MutableSharedFlow<Uuid>()
    val conversationDeletedFlow: SharedFlow<Uuid> = _conversationDeletedFlow.asSharedFlow()

    fun cleanup() = runCatching { sessionManager.cleanup() }

    init {
        appScope.launch {
            backgroundShellManager.noticeEvents.collect { event ->
                when (event) {
                    is BackgroundShellNoticeEvent.Posted -> postNotice(event.conversationId, event.key, event.notice)
                    is BackgroundShellNoticeEvent.Withdrawn ->
                        sessionManager.get(event.conversationId)?.inbox?.withdraw(event.key)
                }
            }
        }
    }

    private fun onSessionGenerationFinished(session: ConversationSession, cause: Throwable?) {
        // 取消只来自停止（已自行暂停）或删除，这里再暂停会盖掉停止后用户发送时恢复的队列
        if (cause != null && cause !is CancellationException) session.inbox.pause()
        if (session.state.value.isAwaitingToolApproval) {
            session.inbox.failReplyWaiters(context.getString(R.string.chat_page_voice_tool_approval))
        }
        appScope.launch {
            // 先压缩再处理收件箱：压缩任务结束时会再回到这里
            if (cause == null && launchAutoCompressIfNeeded(session) != null) return@launch
            dispatchInbox(session.id)
        }
    }

    // 保留 UI/Web 的入口，生命周期和状态查询统一交给 SessionManager。
    fun addConversationReference(conversationId: Uuid) {
        sessionManager.acquire(conversationId)
    }

    fun removeConversationReference(conversationId: Uuid) {
        sessionManager.release(conversationId)
    }

    fun getConversationFlow(conversationId: Uuid): StateFlow<Conversation> =
        sessionManager.getConversationFlow(conversationId)

    fun getConversationInitializedFlow(conversationId: Uuid): StateFlow<Boolean> =
        sessionManager.getInitializedFlow(conversationId)

    /** 会话的最新内容：已加载的以内存为准，否则读数据库 */
    suspend fun getConversation(conversationId: Uuid): Conversation? =
        sessionManager.get(conversationId)?.takeIf { it.isInitialized }?.state?.value
            ?: conversationRepo.getConversationById(conversationId)

    fun getGenerationJobStateFlow(conversationId: Uuid): Flow<Job?> =
        sessionManager.getGenerationJobStateFlow(conversationId)

    fun getProcessingStatusFlow(conversationId: Uuid): StateFlow<String?> =
        sessionManager.getProcessingStatusFlow(conversationId)

    fun getReplyMessageIdFlow(conversationId: Uuid): StateFlow<Uuid?> =
        sessionManager.getReplyMessageIdFlow(conversationId)

    fun getGenerationStartedAtFlow(conversationId: Uuid): StateFlow<Long?> =
        sessionManager.getGenerationStartedAtFlow(conversationId)

    fun getConversationJobs(): Flow<Map<Uuid, Job?>> = sessionManager.getConversationJobs()

    /** 任务槽里的任务在做什么，槽空着时是 null */
    fun getActivityFlow(conversationId: Uuid): Flow<SessionActivity?> =
        sessionManager.getActivityFlow(conversationId)

    private fun launchGenerationJob(
        conversationId: Uuid,
        keepAliveInBackground: Boolean = true,
        activity: SessionActivity = SessionActivity.Generating,
        block: suspend () -> Unit,
    ): Job {
        if (!keepAliveInBackground) return appScope.launch(start = CoroutineStart.LAZY) { block() }

        return appScope.launch(start = CoroutineStart.LAZY) {
            val generationId = Uuid.random()
            val foregroundStarted = ChatGenerationForegroundService.acquire(
                context = context,
                generationId = generationId,
                conversationId = conversationId,
                activity = activity,
            )
            try {
                block()
            } finally {
                if (foregroundStarted) {
                    ChatGenerationForegroundService.release(context, generationId)
                }
            }
        }
    }

    // ---- 初始化对话 ----

    suspend fun initializeConversation(conversationId: Uuid) {
        withLoadedSession(
            conversationId = conversationId,
            origin = NewConversationOrigin.UserNewChat,
        ) { session ->
            settingsStore.selectAssistant(session.state.value.assistantId)
            val settings = settingsStore.settingsFlow.value
            val current = session.state.value
            val bound = current.bindConfig(settings)
            if (bound.config != current.config) {
                val updated = session.tryUpdate { it.bindConfig(settings) }
                if (updated != null) conversationRepo.updateConversationConfig(updated)
            }
            // 生成中的回复也算“已完成”，此时整理会把半截内容写进记忆
            val assistant = settings.getAssistantOf(bound)
            val memoryEnabled = when (assistant.memoryMode) {
                AssistantMemoryMode.RP -> settings.rpMemory.enabled
                AssistantMemoryMode.NORMAL -> assistant.enableMemory
            }
            if (memoryEnabled && !session.isGenerating) {
                memoryConsolidationScheduler.onConversationOpened(bound)
            }
        }
    }

    private suspend fun ensureInitialized(session: ConversationSession) {
        session.initialize(
            load = { loadConversation(session.id) },
            create = {
                newConversation(
                    conversationId = session.id,
                    origin = NewConversationOrigin.InternalFallback,
                )
            },
        )
    }

    /** 持有会话引用并确保已加载后执行 [block]；[createIfMissing] 为 false 时数据库里没有就抛 NotFoundException */
    private suspend fun <T> withLoadedSession(
        conversationId: Uuid,
        createIfMissing: Boolean = true,
        origin: NewConversationOrigin = NewConversationOrigin.InternalFallback,
        block: suspend (ConversationSession) -> T,
    ): T = sessionManager.withSession(conversationId) { session ->
        session.initialize(
            load = { loadConversation(conversationId) },
            create = {
                if (!createIfMissing) throw NotFoundException("Conversation not found")
                newConversation(conversationId, origin = origin)
            },
        )
        block(session)
    }

    // 新建对话, 并添加预设消息
    private suspend fun newConversation(
        conversationId: Uuid,
        origin: NewConversationOrigin = NewConversationOrigin.InternalFallback,
        allowDeletedPendingOwner: Boolean = false,
    ): Conversation {
        val settings = settingsStore.awaitLoaded()
        val pendingOwner = context.chatDraftStore().pendingNewConversationOwner(conversationId)
        val pendingDraftEmpty = pendingOwner == null ||
            allowDeletedPendingOwner ||
            context.chatDraftStore().read(conversationId).isEmpty
        return buildNewConversationDraft(
            conversationId = conversationId,
            settings = settings,
            pendingOwner = pendingOwner,
            allowDeletedPendingOwner = allowDeletedPendingOwner,
            pendingDraftEmpty = pendingDraftEmpty,
            origin = origin,
        )
    }

    /**
     * Creates and persists a new group conversation with the selected member opening.
     * A group with no member openings accepts null and starts empty.
     */
    suspend fun newGroupConversation(
        conversationId: Uuid,
        groupId: Uuid,
        groupOpeningMemberId: Uuid? = null,
    ): Conversation {
        val settings = settingsStore.awaitLoaded()
        val group = settings.assistants.firstOrNull { it.id == groupId && it.isGroup }
            ?: throw NotFoundException("Group not found")
        val conversation = buildNewGroupConversationDraft(
            conversationId = conversationId,
            settings = settings,
            group = group,
            groupOpeningMemberId = groupOpeningMemberId,
        )
        val prepared = conversationStore.prepareWrite()(conversation)
        conversationRepo.insertConversation(prepared)
        return prepared
    }

    // 引入会话配置之前创建的会话没有固定配置，加载时按助手当前的值补上，之后不再随助手变化。
    private suspend fun loadConversation(conversationId: Uuid): Conversation? {
        val conversation = conversationRepo.getConversationById(conversationId) ?: return null
        // 已固定配置的会话先出内容，不因设置仍在读盘而白屏；设置加载完在 initializeConversation 里补绑定
        if (conversation.config != null && settingsStore.settingsFlow.value.init) {
            return conversation
        }
        // settingsFlow 在启动初期还是占位值，固定配置必须基于真实设置
        val bound = conversation.bindConfig(settingsStore.awaitLoaded())
        if (bound !== conversation) conversationRepo.updateConversationConfig(bound)
        return bound
    }

    /**
     * 加载会话后在最新状态上修改并落库。
     * 删除消息或切换分支也可能解除工具审批阻塞，落库后重新检查队列。
     */
    private suspend fun mutate(conversationId: Uuid, transform: (Conversation) -> Conversation): Conversation =
        withLoadedSession(conversationId) { session ->
            session.update(transform)
            session.flush().also { dispatchInbox(conversationId) }
        }

    // 只删上次落库时引用、这次落库不再引用的文件；只在内存里出现过的文件宁可漏删也不误删
    private fun deleteUnreferencedFiles(previous: Conversation, current: Conversation) {
        val session = sessionManager.get(current.id)
        val queuedFiles = (session?.inbox?.state?.value?.messages.orEmpty() +
            listOfNotNull(session?.submittingMessage))
            .flatMap { it.parts }.localFileUrls().map { it.toUri() }
        val retainedFiles = (current.files + queuedFiles).toSet()
        val deletedFiles = previous.files.filter { it !in retainedFiles }
        if (deletedFiles.isNotEmpty()) {
            filesManager.deleteChatFiles(deletedFiles)
            Log.w(TAG, "deleteUnreferencedFiles: $deletedFiles")
        }
    }

    // ---- 发送消息 ----

    fun getInboxFlow(conversationId: Uuid): StateFlow<InboxState> =
        sessionManager.getInboxFlow(conversationId)

    /** 删除收件箱里的一项：用户输入连同只被它引用的附件一起删，通知直接丢弃 */
    fun removeInboxItem(conversationId: Uuid, itemId: Uuid) {
        (sessionManager.get(conversationId)?.inbox?.remove(itemId) as? QueuedMessage)
            ?.let(::cleanupQueuedAttachments)
        dispatchInbox(conversationId)
    }

    fun beginEditQueuedMessage(conversationId: Uuid, messageId: Uuid): QueuedMessage? =
        sessionManager.get(conversationId)?.inbox?.beginEdit(messageId)

    fun finishEditQueuedMessage(
        conversationId: Uuid,
        messageId: Uuid,
        parts: List<UIMessagePart>? = null
    ) {
        sessionManager.get(conversationId)?.inbox?.finishEdit(messageId, parts)
            ?.let(::cleanupQueuedAttachments)
        dispatchInbox(conversationId)
    }

    private fun cleanupQueuedAttachments(previous: QueuedMessage) {
        val candidates = previous.parts.localFileUrls()
        if (candidates.isEmpty()) return
        appScope.launch {
            try {
                // 未打开的会话及未选中的分支也可能引用同一附件。
                val persistedReferences =
                    candidates.filter { conversationRepo.hasFileReference(it) }.toSet()
                // 数据库查询挂起期间队列可能已推进，删除前重新读取内存引用。
                val currentSessions = sessionManager.snapshot()
                val unusedFiles = unreferencedQueuedAttachmentUrls(
                    previous = previous,
                    conversations = currentSessions.map { it.state.value },
                    pendingMessages = currentSessions.flatMap {
                        it.inbox.state.value.messages + listOfNotNull(it.submittingMessage)
                    },
                ) - persistedReferences
                if (unusedFiles.isNotEmpty()) {
                    filesManager.deleteChatFiles(unusedFiles.map { it.toUri() })
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // 无法确认引用时保留文件，避免误删。
                Log.w(TAG, "Failed to clean queued attachments", e)
            }
        }
    }

    fun resumeInbox(conversationId: Uuid) {
        sessionManager.get(conversationId)?.inbox?.resume()
        dispatchInbox(conversationId)
    }

    fun sendMessage(conversationId: Uuid, content: List<UIMessagePart>, answer: Boolean = true) {
        val enqueueStartedAt = PerfTrace.nowNanos()
        val continueAssistant = content.isEmptyInputMessage()
        if (continueAssistant && !answer) {
            PerfTrace.record(
                name = "chat.send.enqueue",
                startedAtNanos = enqueueStartedAt,
                outcome = "empty",
            )
            return
        }
        val session = sessionManager.getOrCreate(conversationId)
        val sendMode = settingsStore.settingsFlow.value.chatSendMode
        synchronized(session) {
            // 插话发送：把新输入放到队首并取消当前生成。已生成的内容由 runTurn 的 finally 落库，
            // 任务结束回调随后会立刻派发队首消息。
            if (shouldInterjectChatSend(
                    sendMode = sendMode,
                    answer = answer,
                    isGenerating = session.isGenerating,
                    activity = session.activity.value,
                )
            ) {
                session.inbox.resume()
                session.inbox.enqueue(content, answer, continueAssistant = continueAssistant, front = true)
                (session.inbox.state.value.items.firstOrNull() as? QueuedMessage)?.let { queued ->
                    rememberQueuedSendStart(queued.id, enqueueStartedAt)
                }
                session.getJob()?.cancel()
                PerfTrace.record(
                    name = "chat.send.enqueue",
                    startedAtNanos = enqueueStartedAt,
                    counters = mapOf("part_count" to content.size.toLong()),
                    labels = mapOf("answer" to answer.toString()),
                    outcome = "interject",
                )
                return
            }
            // 没有排队的用户输入时，新消息就是用户要继续的意思；等待中的通知跟着这一轮发出
            if (session.inbox.state.value.messages.isEmpty()) session.inbox.resume()
            session.inbox.enqueue(content, answer, continueAssistant = continueAssistant)
            (session.inbox.state.value.items.lastOrNull() as? QueuedMessage)?.let { queued ->
                rememberQueuedSendStart(queued.id, enqueueStartedAt)
            }
            dispatchInbox(conversationId)
            PerfTrace.record(
                name = "chat.send.enqueue",
                startedAtNanos = enqueueStartedAt,
                counters = mapOf("part_count" to content.size.toLong()),
                labels = mapOf("answer" to answer.toString()),
                outcome = "enqueued",
            )
        }
    }

    /** Enqueue immediately; the result belongs to this item even after edits or later turns. */
    fun enqueueVoiceMessage(conversationId: Uuid, text: String): Deferred<String?> {
        val session = sessionManager.getOrCreate(conversationId)
        val enqueueStartedAt = PerfTrace.nowNanos()
        val reply = CompletableDeferred<String?>()
        synchronized(session) {
            check(text.isNotBlank()) { context.getString(R.string.chat_page_voice_empty) }
            check(!session.inbox.state.value.paused || session.inbox.state.value.messages.isEmpty()) {
                context.getString(R.string.chat_page_voice_resume_queue)
            }
            check(!session.state.value.isAwaitingToolApproval) {
                context.getString(R.string.chat_page_voice_tools_before_resume)
            }
            if (session.inbox.state.value.messages.isEmpty()) session.inbox.resume()
            session.inbox.enqueue(listOf(UIMessagePart.Text(text)), reply = reply)
            (session.inbox.state.value.items.lastOrNull() as? QueuedMessage)?.let { queued ->
                rememberQueuedSendStart(queued.id, enqueueStartedAt)
            }
            dispatchInbox(conversationId)
            PerfTrace.record(
                name = "chat.send.enqueue",
                startedAtNanos = enqueueStartedAt,
                counters = mapOf("part_count" to 1L),
                labels = mapOf("answer" to "true"),
                outcome = "enqueued",
            )
        }
        return reply
    }

    /**
     * 放入一条运行时通知，例如后台命令结束。
     * 正在生成时这一轮在下一步请求模型前取走；空闲时主动开一轮，不用等用户再发消息。
     */
    fun postNotice(conversationId: Uuid, key: String, notice: UIMessagePart.Notice) {
        sessionManager.getOrCreate(conversationId).inbox.post(key, notice)
        dispatchInbox(conversationId)
    }

    /** 会话空闲时从收件箱开始下一轮：先发用户输入，只剩通知时单独开一轮 */
    private fun dispatchInbox(conversationId: Uuid): Job? {
        val session = sessionManager.get(conversationId) ?: return null
        synchronized(session) {
            if (!session.canStartNextTurn) return null
            return when (val next = session.inbox.takeNext() ?: return null) {
                is InboxTurn.Message -> {
                    session.submittingMessage = next.message
                    sendQueuedMessage(session, next.message)
                }

                InboxTurn.Notices -> sendQueuedNotices(session)
            }
        }
    }

    private fun sendQueuedMessage(session: ConversationSession, queued: QueuedMessage): Job {
        val conversationId = session.id
        val enqueueStartedAt = takeQueuedSendStart(queued.id) ?: PerfTrace.nowNanos()
        // 新消息开始初始化前就清掉旧回复，初始化失败或任务启动前取消也不能留下旧预览。
        session.replyMessageId.value = null
        val job = launchGenerationJob(
            conversationId = conversationId,
            keepAliveInBackground = queued.answer,
        ) {
            try {
                ensureInitialized(session)
                val latestSettings = settingsStore.awaitLoaded()
                val pendingOwner = context.chatDraftStore().pendingNewConversationOwner(conversationId)
                if (pendingOwner != null && latestSettings.assistants.none { it.id == pendingOwner }) {
                    val draft = context.chatDraftStore().read(conversationId)
                    if (!draft.isEmpty) {
                        error("分享目标角色已被删除，请重新从外部应用分享")
                    }
                    // 空草稿没有附件归属风险；释放失效的 pending 指针，按普通新会话继续。
                    context.releasePendingNewConversation(conversationId)
                    if (latestSettings.assistants.none { it.id == session.state.value.assistantId }) {
                        session.update { it.copy(assistantId = latestSettings.getCurrentAssistant().id) }
                    }
                }
                // 归属校验必须在 flush 之前，避免把已失效的 pending 会话先落库。
                finishInterruptedPendingTools(session)
                val messagePrepareStartedAt = PerfTrace.nowNanos()
                val assistant = latestSettings.getStoredAssistantOf(session.state.value)
                val processedContent = queued.parts.replaceUserRegexes(assistant)

                // 添加消息到列表
                val previousIds = session.state.value.currentMessages.mapTo(HashSet()) { it.id }
                if (queued.continueAssistant && session.state.value.currentMessages.isEmpty()) {
                    queued.reply?.complete(null)
                    return@launchGenerationJob
                }
                // 等待中的通知存成用户消息之前的节点：写进回复的话，重新生成时就丢了。
                // 不回复时留在收件箱，这一轮结束后单独开一轮
                val notices = if (queued.answer) session.inbox.takeNotices() else emptyList()
                session.update {
                    it.copy(
                        messageNodes = it.messageNodes +
                            listOfNotNull(notices.takeIf { n -> n.isNotEmpty() }?.toNoticeNode()) +
                            if (queued.continueAssistant) emptyList() else listOf(
                                UIMessage(
                                    role = MessageRole.USER,
                                    parts = processedContent,
                                ).toMessageNode(),
                            ),
                    )
                }
                PerfTrace.record(
                    name = "chat.sendQueuedMessage.prepare",
                    startedAtNanos = messagePrepareStartedAt,
                    counters = mapOf(
                        "input_part_count" to processedContent.size.toLong(),
                        "history_node_count" to session.state.value.messageNodes.size.toLong(),
                    ),
                )
                val flushStartedAt = PerfTrace.nowNanos()
                try {
                    session.flush()
                } finally {
                    PerfTrace.record(
                        name = "chat.sendQueuedMessage.flush",
                        startedAtNanos = flushStartedAt,
                    )
                }
                context.releasePendingNewConversation(conversationId)
                session.submittingMessage = null

                // 开始补全
                val storedForGroup = latestSettings.getStoredAssistantOf(session.state.value)
                val groupUserNode = session.state.value.messageNodes.lastOrNull()
                val result = if (queued.answer && storedForGroup.isGroup) {
                    if (groupUserNode != null && groupUserNode.currentMessage.role == MessageRole.USER) {
                        val groupJob = groupChatExecutor.start(conversationId, groupUserNode.id)
                        try {
                            groupJob.join()
                        } catch (e: CancellationException) {
                            groupChatExecutor.cancel(conversationId)
                            throw e
                        }
                        appEventBus.emit(
                            AppEvent.ChatGenerationEnded(
                                conversationId = conversationId,
                                senderName = storedForGroup.name,
                                contentPreview = session.state.value.currentMessages.lastOrNull()
                                    ?.toText()?.take(50)?.trim() ?: "",
                            )
                        )
                    }
                    null
                } else {
                    if (queued.answer) runTurn(
                        session,
                        enqueueStartedAtNanos = enqueueStartedAt,
                    ) else null
                }

                queued.reply?.completeWith(runCatching {
                    check(result != TurnResult.Failed) { context.getString(R.string.chat_page_voice_generation_failed) }
                    check((result as? TurnResult.Finished)?.reason !is AgentFinishReason.AwaitingApproval) {
                        context.getString(R.string.chat_page_voice_tool_approval)
                    }
                    session.state.value.currentMessages
                        .filter { it.id !in previousIds && it.role == MessageRole.ASSISTANT }
                        .joinToString("\n") { it.toText() }
                })
                // Voice owns playback, including when its observer has already left the page.
                // The ordinary autoplay collector must not read a late voice reply again.
                if (queued.reply == null) _generationDoneFlow.emit(conversationId)
            } catch (e: Exception) {
                queued.reply?.completeExceptionally(e)
                e.printStackTrace()
                reportFailure(session, e, R.string.error_title_send_message)
            }
        }
        job.invokeOnCompletion { cause ->
            if (cause != null) queued.reply?.completeExceptionally(cause)
            synchronized(session) {
                if (session.submittingMessage?.id == queued.id) session.submittingMessage = null
            }
        }
        session.setJob(job)
        return job
    }

    /** 只有通知在等时开的一轮：通知存成一个 user 节点，模型的回复是它的下一个节点 */
    private fun sendQueuedNotices(session: ConversationSession): Job {
        val conversationId = session.id
        session.replyMessageId.value = null
        val job = launchGenerationJob(conversationId = conversationId) {
            try {
                // 通知来自已经开始过的会话；会话刚被删除时不能重新创建
                session.initialize(
                    load = { loadConversation(conversationId) },
                    create = { throw NotFoundException("Conversation not found") },
                )
                // 加载前不知道是否在等审批；审批后执行完工具，这一轮会自己取走通知
                if (session.state.value.isAwaitingToolApproval) return@launchGenerationJob
                val notices = session.inbox.takeNotices()
                if (notices.isEmpty()) return@launchGenerationJob
                // 存成 user 节点：重新生成和分支都和普通消息一样
                session.update { it.copy(messageNodes = it.messageNodes + notices.toNoticeNode()) }
                session.flush()
                runTurn(session)
                _generationDoneFlow.emit(conversationId)
            } catch (e: NotFoundException) {
                Log.w(TAG, "sendQueuedNotices: conversation $conversationId not found, dropping notices")
                session.inbox.takeNotices()
            } catch (e: Exception) {
                reportFailure(session, e, R.string.error_title_generation)
            }
        }
        session.setJob(job)
        return job
    }

    private fun List<UIMessagePart.Notice>.toNoticeNode() =
        UIMessage(role = MessageRole.USER, parts = this).toMessageNode()

    // 发送、重新生成和审批失败时报告错误并暂停队列，排队的消息等用户处理完再继续
    private fun reportFailure(session: ConversationSession, error: Exception, @StringRes title: Int) {
        if (error is CancellationException) throw error
        session.inbox.pause()
        addError(error, session.id, title = context.getString(title))
    }

    // ---- 重新生成消息 ----

    /** 重新生成用户消息时去掉它之后的节点再回复；重新生成助手消息时在它的节点上新开一个分支 */
    fun regenerateAtMessage(conversationId: Uuid, messageId: Uuid) {
        val session = sessionManager.getOrCreate(conversationId)
        synchronized(session) {
            val previousJob = session.getJob()
            val job = launchGenerationJob(conversationId = conversationId) {
                try {
                    previousJob?.join()
                    session.replyMessageId.value = null
                    ensureInitialized(session)
                    val node = session.state.value.getMessageNodeByMessageId(messageId)
                        ?: return@launchGenerationJob
                    session.state.value.turnNumberAtMessage(messageId)?.let { turn ->
                        rpMemoryManager.deleteFromTurn(conversationId.toString(), turn)
                    }

                    val groupAssistant = settingsStore.awaitLoaded()
                        .getStoredAssistantOf(session.state.value)
                    if (groupAssistant.isGroup) {
                        val anchorNode = if (node.role == MessageRole.USER) {
                            node
                        } else {
                            val index = session.state.value.messageNodes.indexOfFirst { it.id == node.id }
                            if (index <= 0) return@launchGenerationJob
                            session.state.value.messageNodes.take(index)
                                .lastOrNull { candidate ->
                                    candidate.currentMessage.role == MessageRole.USER
                                }
                                ?: return@launchGenerationJob
                        }
                        session.tryUpdate { conversation ->
                            val index = conversation.messageNodes.indexOfFirst { it.id == anchorNode.id }
                            if (index == -1) return@tryUpdate null
                            // 用户消息重新生成：从该用户消息重新开始；助手消息单条重新生成：保留全部节点，只替换目标节点。
                            val regenerated = if (node.currentMessage.role == MessageRole.ASSISTANT) {
                                conversation.messageNodes
                            } else {
                                conversation.messageNodes.take(index + 1)
                            }
                            conversation.copy(messageNodes = regenerated)
                        } ?: return@launchGenerationJob
                        session.flush()
                        val groupJob = if (node.currentMessage.role == MessageRole.USER) {
                            groupChatExecutor.start(conversationId, anchorNode.id)
                        } else {
                            val targetIndex = session.state.value.messageNodes.indexOfFirst { it.id == node.id }
                            val memberId = node.currentMessage.authorAssistantId
                            if (targetIndex >= 0 && memberId != null) {
                                groupChatExecutor.regenerateSingle(conversationId, node.id, memberId)
                            } else {
                                groupChatExecutor.start(conversationId, anchorNode.id)
                            }
                        }
                        try {
                            groupJob.join()
                        } catch (e: CancellationException) {
                            groupChatExecutor.cancel(conversationId)
                            throw e
                        }
                        _generationDoneFlow.emit(conversationId)
                        return@launchGenerationJob
                    }

                    if (node.role == MessageRole.USER) {
                        session.tryUpdate { conversation ->
                            val index = conversation.messageNodes.indexOfFirst { it.id == node.id }
                            // 查找之后这条消息被删掉了
                            if (index == -1) return@tryUpdate null
                            conversation.copy(messageNodes = conversation.messageNodes.take(index + 1))
                        } ?: return@launchGenerationJob
                        session.flush()
                        runTurn(session)
                    } else {
                        runTurn(session, regenerateNodeId = node.id)
                    }

                    _generationDoneFlow.emit(conversationId)
                } catch (e: Exception) {
                    reportFailure(session, e, R.string.error_title_regenerate_message)
                }
            }

            session.setJob(job)
        }
    }

    // ---- 处理工具调用审批 ----

    fun handleToolApproval(
        conversationId: Uuid,
        toolCallId: String,
        approved: Boolean,
        reason: String = "",
        answer: String? = null,
    ) {
        val session = sessionManager.getOrCreate(conversationId)
        synchronized(session) {
            val previousJob = session.getJob()

            val hasOtherPendingTools = session.state.value.currentMessages.any { message ->
                message.getTools().any { it.isPending && it.toolCallId != toolCallId }
            }

            val job = launchGenerationJob(
                conversationId = conversationId,
                keepAliveInBackground = !hasOtherPendingTools,
            ) {
                try {
                    afterPreviousGeneration(previousJob) {
                        ensureInitialized(session)
                        val newApprovalState = when {
                            answer != null -> ToolApprovalState.Answered(answer)
                            approved -> ToolApprovalState.Approved
                            else -> ToolApprovalState.Denied(reason)
                        }

                        val updated = session.tryUpdate { it.withToolApproval(toolCallId, newApprovalState) }
                            ?: return@afterPreviousGeneration
                        session.flush()

                        // Only continue generation when all pending tools are handled
                        if (!updated.isAwaitingToolApproval) {
                            runTurn(session)
                        }

                        _generationDoneFlow.emit(conversationId)
                    }
                } catch (e: Exception) {
                    reportFailure(session, e, R.string.error_title_tool_approval)
                }
            }

            session.setJob(job, cancelPrevious = false)
        }
    }

    // ---- 生成回复 ----

    /**
     * 生成一轮回复：请求模型、执行工具，直到模型不再调用工具、有工具需要审批或达到步数上限。
     *
     * 默认接着当前分支的末尾回复；[regenerateNodeId] 不为空时只发送这个节点之前的消息，回复作为它的新分支。
     * 发送的最后一条是助手消息时从它继续（比如审批之后），回复写回那条消息。
     * 开了自动压缩时，工具执行完发现上下文占用达到阈值就在这里压缩，之后的步骤写进检查点后面新的一条回复。
     * 失败时报告错误、暂停消息队列并返回 [TurnResult.Failed]；取消时直接抛出。
     */
    private suspend fun runTurn(
        session: ConversationSession,
        regenerateNodeId: Uuid? = null,
        enqueueStartedAtNanos: Long? = null,
    ): TurnResult {
        val conversationId = session.id
        val runStartedAt = PerfTrace.nowNanos()
        val firstEventStartedAt = enqueueStartedAtNanos ?: runStartedAt
        var firstPreviewRecorded = false
        var firstTextRecorded = false
        var firstPublishRecorded = false
        // 先清理上一轮状态；确定历史后，仅为真正的续写恢复消息 ID。
        session.replyMessageId.value = null
        // 生成开始前失败时通知只用来取消 Live Update，用不到发送者名称
        var senderName = ""
        try {
            val settings = settingsStore.awaitLoaded()
            // 清掉上一轮的建议；没法继续执行的工具调用发给模型会被拒绝，先去掉。
            // 重新生成时只清理要发给模型的节点，被重新生成的节点保持原样，旧回复留作分支
            val conversation = session.update { latest ->
                val untilNode = regenerateNodeId
                    ?.let { nodeId -> latest.messageNodes.indexOfFirst { it.id == nodeId } }
                    ?.takeIf { it != -1 }
                    ?: latest.messageNodes.size
                latest.copy(chatSuggestions = emptyList()).withoutUnresumableToolCalls(untilNode)
            }

            val (replyHistory, replyNodeId) = replyTargetFor(conversation, regenerateNodeId)
            var target = ReplyTarget(replyHistory, replyNodeId)
            // 接着上一条助手消息写时就是它，否则等第一次输出。要在 createContext 之前换掉，
            // 它会挂起也可能失败，期间或失败后不能还指着上一轮的回复
            session.replyMessageId.value = target.continuedMessageId
            // 中途压缩把检查点插在回复之后；重新生成较早的消息时后面还有别的节点，不压缩
            val canCompress = regenerateNodeId == null || conversation.messageNodes.lastOrNull()?.id == regenerateNodeId

            val createContextStartedAt = PerfTrace.nowNanos()
            val turn = prepareChatRequestOnDefault {
                requestFactory.createContext(settings, conversation)
            }
            PerfTrace.record(
                name = "chat.createContext",
                startedAtNanos = createContextStartedAt,
                counters = mapOf("node_count" to conversation.messageNodes.size.toLong()),
            )
            senderName = if (turn.assistant.useAssistantAvatar) {
                turn.assistant.name.ifEmpty { context.getString(R.string.assistant_page_default_assistant) }
            } else {
                turn.model.displayName
            }
            warnIfToolsUnavailable(turn, conversationId)

            var finishReason: AgentFinishReason? = null
            // 上一段是压缩后新开的；摘要加系统提示词本身就超过阈值时再压也没用，这一轮不再压缩
            var afterCompression = false
            var compressionUseless = false
            var overflowRecovered = false
            var lastCheckpoint = TimeSource.Monotonic.markNow()
            try {
                while (true) {
                    val replyNodeId = target.nodeId
                    val existingReplyTextChars = target.history.lastOrNull()
                        ?.takeIf { it.id == replyNodeId }
                        ?.parts
                        ?.filterIsInstance<UIMessagePart.Text>()
                        ?.sumOf { it.text.length }
                        ?: 0
                    val freshReply = afterCompression
                    val createAgentStartedAt = PerfTrace.nowNanos()
                    val (request, hooks) = prepareChatRequestOnDefault {
                        requestFactory.createAgent(
                            turn = turn,
                            messages = target.history,
                            processingStatus = session.processingStatus,
                            takePendingParts = session.inbox::takeNotices,
                            pauseAfterTools = pause@{ message ->
                                if (!canCompress || compressionUseless) return@pause false
                                if (!CompactionProfiles.weaveEnabled(turn.assistant.memoryMode)) return@pause false
                                // 同一条回复只试一次，压缩失败后接着它写时不再重试
                                if (message.id == session.autoCompressedReplyId) return@pause false
                                // 刚执行完的工具输出还没有进入最后一次请求的 usage，按实际请求消息重新估算并取较大值
                                val history = if (target.history.lastOrNull()?.id == message.id) {
                                    target.history
                                } else {
                                    target.history + message
                                }
                                val estimated = CompactionEstimator.estimateMessages(
                                    history.limitContext(turn.assistant.contextMessageLimit)
                                ).toInt()
                                val usedTokens = maxOf(message.contextTokens() ?: 0, estimated)
                                if (!reachesAutoCompressThreshold(turn.model, usedTokens)) return@pause false
                                if (freshReply && (message.stepCount ?: 0) <= 1) {
                                    compressionUseless = true
                                    return@pause false
                                }
                                true
                            },
                        )
                    }
                    if (firstPreviewRecorded.not() && finishReason == null) {
                        val exposure = firstRequestExposureForModel(
                            model = turn.model,
                            registeredTools = turn.tools,
                            assistantMemoryMode = turn.assistant.memoryMode,
                        )
                        PerfTrace.record(
                            name = "chat.firstRequest.exposure",
                            startedAtNanos = createAgentStartedAt,
                            outcome = "measured",
                            counters = mapOf(
                                "tool_count" to exposure.toolCount.toLong(),
                                "tool_description_chars" to exposure.estimatedToolDescriptionChars,
                                "tool_schema_chars" to exposure.estimatedToolSchemaChars,
                                "tool_definition_chars" to exposure.estimatedToolDefinitionChars,
                            ),
                        )
                    }
                    PerfTrace.record(
                        name = "chat.createAgent",
                        startedAtNanos = createAgentStartedAt,
                        counters = mapOf(
                            "message_count" to target.history.size.toLong(),
                            "tool_count" to request.tools.size.toLong(),
                        ),
                    )
                    finishReason = null
                    try {
                        runAgent(request, hooks).flowOn(Dispatchers.IO).collect { event ->
                            when (event) {
                                is AgentEvent.MessageUpdated -> {
                                    // 生成过程中只有网络重试的提示会留着，收到新内容说明重试已经成功
                                    session.processingStatus.value = null
                                    val displayMessage = event.message
                                    val hasNewText = !firstTextRecorded && if (existingReplyTextChars == 0) {
                                        displayMessage.parts.any { it is UIMessagePart.Text && it.text.isNotBlank() }
                                    } else {
                                        displayMessage.parts.filterIsInstance<UIMessagePart.Text>()
                                            .sumOf { it.text.length } > existingReplyTextChars
                                    }
                                    val publishStartedAt = PerfTrace.nowNanos()
                                    session.update { it.upsertMessage(replyNodeId, displayMessage) }
                                    session.replyMessageId.value = displayMessage.id
                                    if (!firstPreviewRecorded) {
                                        firstPreviewRecorded = true
                                        PerfTrace.record(
                                            name = "chat.preview.publish",
                                            startedAtNanos = publishStartedAt,
                                            counters = mapOf("part_count" to displayMessage.parts.size.toLong()),
                                        )
                                        PerfTrace.record(
                                            name = "chat.first_agent_preview",
                                            startedAtNanos = firstEventStartedAt,
                                            counters = mapOf("part_count" to displayMessage.parts.size.toLong()),
                                        )
                                    }
                                    if (!firstPublishRecorded) {
                                        firstPublishRecorded = true
                                        PerfTrace.record(
                                            name = "chat.first_state_publish",
                                            startedAtNanos = firstEventStartedAt,
                                        )
                                    }
                                    if (hasNewText) {
                                        firstTextRecorded = true
                                        PerfTrace.record(
                                            name = "chat.first_nonempty_text_publish",
                                            startedAtNanos = firstEventStartedAt,
                                            counters = mapOf("text_present" to 1L),
                                        )
                                    }
                                    // 通知等边缘副作用由 ChatNotificationManager 消费；
                                    // tryEmit 不挂起，事件丢失只影响单次通知更新，不能反压生成链
                                    appEventBus.tryEmit(
                                        AppEvent.ChatGenerationUpdate(conversationId, displayMessage, senderName)
                                    )
                                    // 平时等这一轮结束才落库，中途进程崩溃或被杀时整轮的操作都没了 (#2377)。
                                    // 工具执行完是完整的一步，只在这里存，不会把生成到一半的内容写进库
                                    if (displayMessage.endsWithExecutedTool() &&
                                        lastCheckpoint.elapsedNow() >= TurnCheckpointInterval
                                    ) {
                                        lastCheckpoint = TimeSource.Monotonic.markNow()
                                        saveTurnCheckpoint(session)
                                    }
                                }

                                is AgentEvent.Retrying -> {
                                    logRetry(event.attempt)
                                    session.processingStatus.value = retryStatus(event.attempt)
                                }

                                is AgentEvent.Finished -> {
                                    Log.i(TAG, "runTurn: finished (${event.reason})")
                                    finishReason = event.reason
                                }
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (!overflowRecovered &&
                            canCompress &&
                            CompactionProfiles.weaveEnabled(turn.assistant.memoryMode) &&
                            e.isContextOverflowError()
                        ) {
                            overflowRecovered = true
                            Log.w(TAG, "runTurn: context overflow, compacting and retrying once", e)
                            if (recoverFromContextOverflow(session, turn)) {
                                afterCompression = true
                                target = nextReplyTarget(session.state.value, regenerateNodeId = null)
                                session.replyMessageId.value = target.continuedMessageId
                                continue
                            }
                        }
                        throw e
                    }
                    if (finishReason != AgentFinishReason.Paused) break

                    afterCompression = compressMidTurn(session, turn)
                    // 压缩成功：检查点在末尾，新开一条回复；失败：接着刚才那条回复写
                    target = nextReplyTarget(session.state.value, regenerateNodeId = null)
                    session.replyMessageId.value = target.continuedMessageId
                }
            } finally {
                withContext(NonCancellable) {
                    session.processingStatus.value = null
                    // 可能被取消了，或者意外结束，兜底保存
                    val finished = session.finishGeneration()
                    // 生成结束：取消 Live Update 通知，后台时发送完成通知
                    appEventBus.emit(
                        AppEvent.ChatGenerationEnded(
                            conversationId = conversationId,
                            senderName = senderName,
                            contentPreview = finished.currentMessages.lastOrNull()
                                ?.toText()?.take(50)?.trim() ?: "",
                        )
                    )
                }
            }

            val reason = checkNotNull(finishReason)
            // 等待审批时这一轮还没结束，标题、建议和记忆整理等审批之后再做
            if (reason !is AgentFinishReason.AwaitingApproval) {
                runUiScriptVariables(turn, session)
                sessionManager.launchWithSession(conversationId) { generateTitle(conversationId) }
                sessionManager.launchWithSession(conversationId) { generateSuggestion(conversationId) }
                val memoryActive = when (turn.assistant.memoryMode) {
                    AssistantMemoryMode.RP -> turn.settings.rpMemory.enabled
                    AssistantMemoryMode.NORMAL -> turn.assistant.enableMemory
                }
                if (memoryActive) {
                    memoryConsolidationScheduler.onTurnFinished(session.state.value)
                }
            }
            PerfTrace.record(
                name = "chat.runTurn",
                startedAtNanos = runStartedAt,
                labels = mapOf(
                    "result" to "finished",
                    "finish_reason" to (reason::class.simpleName ?: "unknown"),
                ),
            )
            return TurnResult.Finished(reason)
        } catch (e: CancellationException) {
            PerfTrace.record(
                name = "chat.runTurn",
                startedAtNanos = runStartedAt,
                outcome = "cancelled",
            )
            appEventBus.tryEmit(AppEvent.ChatGenerationEnded(conversationId, senderName, null))
            throw e
        } catch (e: InvalidMcpServerNamesException) {
            PerfTrace.record(
                name = "chat.runTurn",
                startedAtNanos = runStartedAt,
                outcome = "failed",
                labels = mapOf("error" to "invalid_mcp_server_names"),
            )
            session.inbox.pause()
            addError(
                error = IllegalStateException(
                    context.getString(R.string.error_mcp_invalid_server_name, e.names.joinToString(", "))
                ),
                conversationId = conversationId,
            )
            return TurnResult.Failed
        } catch (e: Exception) {
            PerfTrace.record(
                name = "chat.runTurn",
                startedAtNanos = runStartedAt,
                outcome = "failed",
                labels = mapOf("error" to (e::class.simpleName ?: "exception")),
            )
            // 兜底取消 Live Update 通知（生成开始前失败时上面的 finally 不会执行）
            appEventBus.tryEmit(AppEvent.ChatGenerationEnded(conversationId, senderName, null))
            session.inbox.pause()
            e.printStackTrace()
            addError(e, conversationId, title = context.getString(R.string.error_title_generation))
            Logging.log(TAG, "runTurn: $e")
            Logging.log(TAG, e.stackTraceToString())
            return TurnResult.Failed
        } catch (e: OutOfMemoryError) {
            PerfTrace.record(
                name = "chat.runTurn",
                startedAtNanos = runStartedAt,
                outcome = "failed",
                labels = mapOf("error" to "out_of_memory"),
            )
            // 组装请求体时一次性分配上百 MB（多张大图的 base64）会 OOM。它不是 Exception，
            // 不接住就只会落到 AppScope 打日志，界面看不到任何错误 (#2365)。
            // 抛出后那块大分配已随栈展开释放，可以继续运行
            appEventBus.tryEmit(AppEvent.ChatGenerationEnded(conversationId, senderName, null))
            session.inbox.pause()
            Log.e(TAG, "runTurn: out of memory", e)
            Logging.log(TAG, "runTurn: $e")
            addError(
                IllegalStateException(
                    "Out of memory while building the request. The conversation likely contains too many " +
                        "or too large images; remove some of them or start a new conversation.",
                    e
                ),
                conversationId,
                title = context.getString(R.string.error_title_generation)
            )
            return TurnResult.Failed
        }
    }

    /**
     * 一轮结束后处理 UI 脚本变量。
     *
     * 主模型模式只在回复末尾的 json 代码块里取值，取到后把代码块从消息里摘掉；
     * 分析模型模式单独发一次请求。两种模式的变量都写进会话变量文件，供 Lua 读取。
     */
    private suspend fun runUiScriptVariables(turn: ChatTurnContext, session: ConversationSession) {
        val settings = turn.settings
        if (!settings.uiScriptSettings.enabled || !settings.uiScriptSettings.variableSystemEnabled) return
        if (settings.activeUiScriptsOf(turn.assistant).isEmpty()) return
        runCatching {
            if (settings.uiScriptSettings.variableMode == UiScriptVariableMode.MAIN_MODEL) {
                val node = session.state.value.messageNodes.lastOrNull() ?: return@runCatching
                val message = node.currentMessage
                if (message.role != MessageRole.ASSISTANT) return@runCatching
                var updates = emptyMap<String, String>()
                val parts = message.parts.map { part ->
                    if (part is UIMessagePart.Text) {
                        val (text, vars) = UiScriptVariableEngine.extractMainModelVariables(part.text)
                        updates = updates + vars
                        part.copy(text = text)
                    } else {
                        part
                    }
                }
                if (updates.isEmpty()) return@runCatching
                session.update { it.upsertMessage(node.id, message.copy(parts = parts)) }
                session.flush()
                UiScriptVariableEngine.persist(context, session.id, updates)
            } else {
                val updates = UiScriptVariableEngine.analyze(
                    settings = settings,
                    assistant = turn.assistant,
                    conversation = session.state.value,
                ) ?: return@runCatching
                UiScriptVariableEngine.persist(context, session.id, updates)
            }
        }.onFailure { Log.w(TAG, "runUiScriptVariables failed", it) }
    }

    // 中途落库只是多一层保险，失败了不影响这一轮继续，结束时还会再存一次
    private suspend fun saveTurnCheckpoint(session: ConversationSession) {
        try {
            session.flush()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save turn checkpoint for ${session.id}", e)
        }
    }

    private fun warnIfToolsUnavailable(turn: ChatTurnContext, conversationId: Uuid) {
        if (shouldWarnToolsUnavailable(turn.model, turn.tools)) {
            addError(
                IllegalStateException(context.getString(R.string.tools_warning)),
                conversationId,
                title = context.getString(R.string.error_title_tool_unavailable)
            )
        }
    }

    private fun logRetry(attempt: RetryAttempt) {
        Log.w(
            TAG,
            "Provider connection failed, retrying in ${attempt.delay} (${attempt.retry}/${attempt.maxRetries})",
            attempt.cause,
        )
    }

    private fun retryStatus(attempt: RetryAttempt): String {
        val reason = when (attempt.cause) {
            is UnknownHostException -> R.string.chat_generation_network_unknown_host
            is SocketTimeoutException -> R.string.chat_generation_network_timeout
            is ConnectException, is NoRouteToHostException -> R.string.chat_generation_network_unreachable
            else -> R.string.chat_generation_network_disconnected
        }
        return context.getString(
            R.string.chat_generation_network_retrying,
            context.getString(reason),
            attempt.retry,
            attempt.maxRetries,
        )
    }

    private suspend fun finishInterruptedPendingTools(session: ConversationSession) {
        val flushStartedAt = PerfTrace.nowNanos()
        try {
            session.tryUpdate { it.cancelInterruptedTools() }
            session.flush()
        } finally {
            PerfTrace.record(
                name = "chat.interrupted_tools.flush",
                startedAtNanos = flushStartedAt,
            )
        }
    }

    // ---- 生成标题 ----

    suspend fun generateTitle(
        conversationId: Uuid,
        force: Boolean = false
    ): Unit = withContext(Dispatchers.IO) {
        withLoadedSession<Unit>(conversationId) { session ->
            val incarnation = session.incarnation
            val conversation = session.state.value
            val titleAtRequest = conversation.title
            val manualFlagAtRequest = conversation.titleManuallyEdited
            if (!force && manualFlagAtRequest) return@withLoadedSession

            val settings = settingsStore.awaitLoaded()
            // 关掉自动生成后只跳过对话结束时的自动调用，手动重新生成照常执行
            if (!force && !settings.enableAutoTitle) return@withLoadedSession

            val isInitialTitle = conversation.title.isBlank()
            val refreshDynamicTitle = !force && shouldRefreshDynamicTitle(conversation)
            if (!force && !isInitialTitle && !refreshDynamicTitle) return@withLoadedSession
            val titleModel = if (refreshDynamicTitle) {
                settings.getChatModelOf(conversation) ?: return@withLoadedSession
            } else {
                null
            }

            runCatching {
                val title = metaGenerator.generateTitle(
                    settings = settings,
                    conversation = conversation,
                    modelOverride = titleModel,
                    unchangedTitle = titleAtRequest.takeIf { refreshDynamicTitle },
                )
                if (title == TITLE_UNCHANGED) return@runCatching
                // 只写标题这一列：这时可能已经在生成下一轮，不能把还没生成完的内容一起落库。
                // 若请求期间用户改名或删除会话，标题来源检查会阻止旧结果写回。
                session.updateMetadata(
                    transform = { current ->
                        if (current.title != titleAtRequest ||
                            current.titleManuallyEdited != manualFlagAtRequest
                        ) {
                            current
                        } else {
                            current.copy(title = title, titleManuallyEdited = false)
                        }
                    },
                    persist = { updated ->
                        if (updated.title == title && !updated.titleManuallyEdited &&
                            (title != titleAtRequest || manualFlagAtRequest)
                        ) {
                            conversationRepo.updateTitle(conversationId, title, manuallyEdited = false)
                        }
                    },
                    expectedIncarnation = incarnation,
                )
            }.onFailure {
                it.printStackTrace()
                addError(
                    error = it,
                    conversationId = conversationId,
                    title = context.getString(R.string.error_title_generate_title),
                    solution = ChatErrorSolution.CheckFastModelSettings,
                )
            }
        }
    }

    // ---- 生成建议 ----

    private suspend fun generateSuggestion(conversationId: Uuid): Unit = withContext(Dispatchers.IO) {
        sessionManager.withSession<Unit>(conversationId) { session ->
            runCatching {
                val settings = settingsStore.awaitLoaded()
                if (!settings.enableSuggestion) return@runCatching

                // 上一轮的建议在这一轮开始时已经清掉了
                ensureInitialized(session)
                val incarnation = session.incarnation
                val suggestions = metaGenerator.generateSuggestions(settings, session.state.value)
                    ?: return@runCatching

                // 只写建议这一列，理由同标题
                session.updateMetadata(
                    transform = { it.copy(chatSuggestions = suggestions) },
                    persist = { conversationRepo.updateChatSuggestions(conversationId, suggestions) },
                    expectedIncarnation = incarnation,
                )
            }.onFailure {
                it.printStackTrace()
            }
        }
    }

    // ---- 压缩对话历史 ----

    /**
     * 开始把上一个检查点之后的消息压缩成摘要检查点，不等它完成。
     *
     * 压缩和生成一样在会话的任务槽里跑：聊天页显示压缩中，切换对话、离开页面都不影响，停止生成可以取消；
     * 失败报告到这个对话的错误里。返回失败只表示没能开始，比如正在生成。
     *
     * [keepRecentMessages] 为 0 时压缩全部消息，请求和上一轮对话前缀一致，缓存命中最好；
     * 大于 0 时最近的这些消息不参与压缩、留在检查点之后，对话已经超出模型上下文、整段发不出去时用来缩小压缩请求。
     */
    suspend fun compressConversation(
        conversationId: Uuid,
        additionalPrompt: String,
        keepRecentMessages: Int = 0,
    ): Result<Unit> = runCatching {
        withLoadedSession(conversationId) { session ->
            val assistant = settingsStore.awaitLoaded().getAssistantOf(session.state.value)
            check(CompactionProfiles.weaveEnabled(assistant.memoryMode)) {
                "RP 记忆模式不使用上下文压缩"
            }
            synchronized(session) {
                // 生成中的回复还没写完，压缩不到它，检查点也不能插到它前面。
                // 等审批时允许压缩：保留区可以把待审批的工具留在检查点之后
                check(session.getJob() == null) { context.getString(R.string.chat_page_compress_blocked_generating) }
                launchCompressionJob(
                    session = session,
                    additionalPrompt = additionalPrompt,
                    keepRecentMessages = keepRecentMessages,
                    clearSuggestions = true,
                ) { result ->
                    // 停止生成取消的不算失败，addError 会忽略
                    result.onFailure { e ->
                        addError(e, session.id, title = context.getString(R.string.error_title_compress_conversation))
                    }
                }
            }
        }
    }

    /**
     * 回复结束后上下文占用达到压缩阈值时开一个任务自动压缩，返回这个任务；不需要压缩时返回 null。
     * 上一轮失败或被停止时队列是暂停的，这时不压缩，等用户恢复队列、下一轮结束后再看。
     */
    private fun launchAutoCompressIfNeeded(session: ConversationSession): Job? {
        synchronized(session) {
            val settings = settingsStore.settingsFlow.value
            if (!settings.enableAutoCompress || !session.isInitialized) return null
            if (!session.canStartNextTurn || session.inbox.state.value.paused) return null
            val conversation = session.state.value
            if (!CompactionProfiles.weaveEnabled(settings.getAssistantOf(conversation).memoryMode)) return null
            val reply = conversation.currentMessages.lastOrNull { it.role == MessageRole.ASSISTANT } ?: return null
            if (reply.id == session.autoCompressedReplyId) return null
            // 已经压缩过的话检查点在回复之后，这里取到的是 null
            val model = settings.getChatModelOf(conversation) ?: return null
            if (!reachesAutoCompressThreshold(model, conversation.lastContextTokens())) return null

            session.autoCompressedReplyId = reply.id
            return launchCompressionJob(
                session = session,
                additionalPrompt = "",
                keepRecentMessages = 0,
                // 建议是这一轮刚生成的，自动压缩不清掉
                clearSuggestions = false,
            ) { result ->
                result.onFailure { e ->
                    Log.w(TAG, "Auto compression failed", e)
                    // 这一轮的回复已经完成，压缩失败不暂停队列；取消时 addError 会忽略
                    addError(e, session.id, title = context.getString(R.string.error_title_auto_compress))
                }
            }
        }
    }

    /**
     * 开一个压缩任务占住任务槽，调用方须持有会话锁并确认槽是空的。
     *
     * 和生成共用任务槽：期间界面显示加载中，新消息照常排队、压缩完再发，停止生成能取消它，
     * 重新生成会取消它，审批会排在它后面。[onResult] 恰好调用一次，取消时收到 CancellationException。
     * 失败只交给 [onResult]，任务本身正常结束，免得被当成生成失败暂停收件箱。
     */
    private fun launchCompressionJob(
        session: ConversationSession,
        additionalPrompt: String,
        keepRecentMessages: Int,
        clearSuggestions: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ): Job {
        // 成功回调之后、任务结束之前被取消的话完成回调还会再报一次取消，只认第一次
        val delivered = AtomicBoolean(false)
        val deliver = { result: Result<Unit> -> if (delivered.compareAndSet(false, true)) onResult(result) }
        val job = launchGenerationJob(conversationId = session.id, activity = SessionActivity.Compressing) {
            session.processingStatus.value = context.getString(R.string.chat_page_compressing)
            try {
                insertCompressionCheckpoint(session, additionalPrompt, keepRecentMessages, clearSuggestions)
                deliver(Result.success(Unit))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                deliver(Result.failure(e))
            } finally {
                session.processingStatus.value = null
            }
        }
        // 包括任务还没进入函数体就被取消的情况
        job.invokeOnCompletion { cause -> if (cause != null) deliver(Result.failure(cause)) }
        session.setJob(job, activity = SessionActivity.Compressing)
        return job
    }

    private fun reachesAutoCompressThreshold(model: Model, contextTokens: Int?): Boolean {
        val settings = settingsStore.settingsFlow.value
        if (!settings.enableAutoCompress || contextTokens == null) return false
        val threshold = CompactionThresholdResolver.resolveThresholdTokens(model, settings)
        return contextTokens >= threshold
    }

    /**
     * 一轮回复的中途压缩上下文：这时回复里的工具都已经执行完，把到它为止的全部消息压成检查点。
     * 在生成任务里直接做，任务槽和前台服务一直占着，停止生成同样能取消。
     *
     * @return 是否压缩成功；失败时报告错误，这一轮照常继续
     */
    private suspend fun compressMidTurn(session: ConversationSession, turn: ChatTurnContext): Boolean {
        val reply = session.state.value.currentMessages.lastOrNull { it.role == MessageRole.ASSISTANT }
        session.autoCompressedReplyId = reply?.id
        // 压缩前把已经生成的内容存下来
        session.finishGeneration()
        session.setActivity(SessionActivity.Compressing)
        session.processingStatus.value = context.getString(R.string.chat_page_compressing)
        return try {
            insertCompressionCheckpoint(
                session = session,
                additionalPrompt = "",
                keepRecentMessages = 0,
                clearSuggestions = false,
                midTurn = true,
                turnOverride = turn,
            )
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Mid-turn compression failed", e)
            addError(e, session.id, title = context.getString(R.string.error_title_auto_compress))
            false
        } finally {
            session.processingStatus.value = null
            // 被取消时任务槽可能已经换成别的任务，不能改它的状态
            if (currentCoroutineContext().isActive) session.setActivity(SessionActivity.Generating)
        }
    }

    private fun recentUserTexts(messages: List<UIMessage>): List<String> {
        val candidates = messages.asSequence()
            .filter { it.role == MessageRole.USER && !it.isContextCheckpoint && !it.isSynthetic }
            .map { message ->
                message.parts.filterIsInstance<UIMessagePart.Text>()
                    .joinToString("\n") { it.text }
                    .trim()
            }
            .filter { it.isNotBlank() }
            .toList()
            .takeLast(32)
        var tokens = 0.0
        val selected = mutableListOf<String>()
        for (text in candidates.asReversed()) {
            val cost = RtkCompressor.estimateTokens(text)
            if (selected.isNotEmpty() && tokens + cost > 4_096) break
            selected += text
            tokens += cost
        }
        return selected.asReversed()
    }

    /**
     * 把上一个检查点之后、最近 [keepRecentMessages] 条之前的消息压缩成摘要检查点。
     * 只在占着任务槽的任务里调用：期间别的生成开始时会先取消它，提交时不用再检查是否在生成。
     */
    private suspend fun insertCompressionCheckpoint(
        session: ConversationSession,
        additionalPrompt: String,
        keepRecentMessages: Int,
        clearSuggestions: Boolean,
        midTurn: Boolean = false,
        turnOverride: ChatTurnContext? = null,
    ) {
        val conversation = session.state.value
        val nodes = conversation.messageNodes
        val checkpointIndex = nodes.indexOfLast { it.currentMessage.isContextCheckpoint }
        // 压缩范围是 (checkpointIndex, endIndex)，之后的节点原样保留
        val endIndex = nodes.size - keepRecentMessages.coerceAtLeast(0)
        // 上一个检查点之后没有可压缩的消息
        if (endIndex <= checkpointIndex + 1) {
            throw IllegalStateException(
                context.getString(
                    if (keepRecentMessages > 0) {
                        R.string.chat_page_compress_not_enough_messages
                    } else {
                        R.string.chat_page_compress_nothing_to_compress
                    }
                )
            )
        }
        // 未完成的工具调用没有结果，请求会被服务端拒绝；压到检查点之前也再不会执行。
        // 保留区里的不发给压缩请求，压缩后照常留在检查点之后，不用检查
        check(nodes.subList(checkpointIndex + 1, endIndex).none { node ->
            node.currentMessage.getTools().any { it.isPending || it.canResumeExecution }
        }) { context.getString(R.string.chat_page_compress_handle_pending_tools) }

        // 必须和对话用同一个模型、同一套请求组装，才能命中提示词缓存
        // 中途压缩/溢出恢复复用当前生成使用的同一份 ChatTurnContext（工具列表、system、sessionId、
        // 记忆召回都相同），压缩摘要请求的前缀才能与上一轮模型请求保持一致。
        val turn = turnOverride ?: requestFactory.createContext(settingsStore.awaitLoaded(), conversation)
        check(CompactionProfiles.weaveEnabled(turn.assistant.memoryMode)) {
            "RP 记忆模式不使用上下文压缩"
        }
        val profile = CompactionProfiles.of(turn.assistant.memoryMode)
        val sourceMessages = conversation.currentMessages.take(endIndex)
        val userTexts = recentUserTexts(sourceMessages)
        val prompt = WeaveSummaryPrompt.build(
            profile = profile,
            additionalPrompt = additionalPrompt,
            locale = Locale.getDefault().toLanguageTag(),
            midTurn = midTurn,
        )
        var summary = requestFactory.generateCompressionSummary(
            turn = turn,
            messages = sourceMessages,
            compressPrompt = prompt,
        )
        var materialized = WeaveSummaryPrompt.materializeUserSection(summary, userTexts, profile)
        var audit = CompactionAudit.audit(profile, userTexts, materialized)
        if (!audit.ok) {
            val feedback = buildString {
                appendLine()
                appendLine("REPAIR REQUEST: 上一次摘要未通过审计（${audit.issues.joinToString()}）。")
                appendLine("请重新输出完整摘要，保留所有有效要求、数字/单位、条件、极性与来源；不要新增原文没有的授权或批准。")
            }
            summary = requestFactory.generateCompressionSummary(
                turn = turn,
                messages = sourceMessages,
                compressPrompt = prompt + feedback,
            )
            materialized = WeaveSummaryPrompt.materializeUserSection(summary, userTexts, profile)
            audit = CompactionAudit.audit(profile, userTexts, materialized)
        }
        if (!audit.ok) {
            throw IllegalStateException("压缩审计未通过：${audit.issues.joinToString()}")
        }
        val archiveId = Uuid.random().toString()
        compactionArchive.write(
            conversationId = conversation.id.toString(),
            checkpointId = archiveId,
            startNodeIndex = checkpointIndex + 1,
            endNodeIndex = endIndex - 1,
            nodes = nodes.subList(checkpointIndex + 1, endIndex),
        ) ?: throw IllegalStateException("压缩归档写入失败")

        try {
            // 原消息原样保留，摘要插在压缩范围的最后一条消息之后。摘要生成期间对话可能已变化，
            // 因此按节点定位插入到最新状态。
            session.update { latest ->
                val updated = latest.insertContextCheckpoint(
                    afterNodeId = nodes[endIndex - 1].id,
                    summary = materialized,
                ) ?: throw IllegalStateException(
                    context.getString(R.string.chat_page_compress_conversation_changed)
                )
                if (clearSuggestions) updated.copy(chatSuggestions = emptyList()) else updated
            }
            session.flush()
        } catch (error: Throwable) {
            compactionArchive.delete(conversation.id.toString(), archiveId)
            throw error
        }
        compactionStats.recordCheckpoint(
            messages = endIndex - checkpointIndex - 1,
            sourceChars = sourceMessages.sumOf { message ->
                message.parts.filterIsInstance<UIMessagePart.Text>().sumOf { it.text.length }
            },
            summaryChars = materialized.length,
        )
    }

    /**
     * 上下文超限后的一次性兜底：保留最后一条用户输入（若存在），把之前历史压成检查点后重试。
     * 压缩失败时返回 false，由调用方把原始溢出错误交给用户。
     */
    private suspend fun recoverFromContextOverflow(
        session: ConversationSession,
        turn: ChatTurnContext,
    ): Boolean {
        session.finishGeneration()
        session.setActivity(SessionActivity.Compressing)
        session.processingStatus.value = context.getString(R.string.chat_page_compressing)
        return try {
            val lastNode = session.state.value.messageNodes.lastOrNull()
            val keepRecentMessages = if (lastNode?.role == MessageRole.USER) 1 else 0
            insertCompressionCheckpoint(
                session = session,
                additionalPrompt = "The previous request exceeded the model context window. " +
                    "Write an extra compact checkpoint while preserving every active requirement, path, state and next action.",
                keepRecentMessages = keepRecentMessages,
                clearSuggestions = false,
                midTurn = lastNode?.role != MessageRole.USER,
                turnOverride = turn,
            )
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Context overflow recovery compression failed", e)
            false
        } finally {
            session.processingStatus.value = null
            if (currentCoroutineContext().isActive) session.setActivity(SessionActivity.Generating)
        }
    }

    // ---- 聊天页配置 ----

    /**
     * 聊天页对助手的修改：会话持有的字段只改当前会话，其余写回助手设置。
     *
     * @param update 接收会话视角下的助手，返回修改后的助手
     */
    suspend fun updateChatAssistant(conversationId: Uuid, update: (Assistant) -> Assistant) {
        withLoadedSession(conversationId) { session ->
            val settings = settingsStore.awaitLoaded()
            val conversation = session.state.value
            val stored = settings.getStoredAssistantOf(conversation)
            val updated = update(settings.getAssistantOf(conversation))
            val assistant = updated.withoutConversationFields(conversation, stored).let { candidate ->
                if (candidate.isBuiltIn) {
                    candidate.copy(modeInjectionIds = emptySet())
                } else {
                    candidate
                }
            }
            val conversationView = if (updated.isBuiltIn) {
                updated.copy(modeInjectionIds = emptySet())
            } else {
                updated
            }
            session.updateMetadata(
                transform = { it.withAssistantUpdate(conversationView, settings) },
                persist = conversationRepo::updateConversationConfig,
            )
            if (assistant != stored) {
                settingsStore.update { latest ->
                    latest.copy(assistants = latest.assistants.map { if (it.id == assistant.id) assistant else it })
                }
            }
        }
    }

    /**
     * 切换搜索方式，传 null 的一项保持不变。
     * 外部搜索属于助手设置；模型内置搜索在会话开始前是模型自身的开关，开始后固定在会话上。
     */
    suspend fun updateChatSearch(
        conversationId: Uuid,
        enableWebSearch: Boolean? = null,
        builtInSearch: Boolean? = null,
    ) {
        withLoadedSession(conversationId) { session ->
            val conversation = session.state.value
            if (conversation.config != null) {
                if (enableWebSearch != null) {
                    settingsStore.update { settings ->
                        val assistant = settings.getStoredAssistantOf(conversation)
                        settings.copy(
                            assistants = settings.assistants.map {
                                if (it.id == assistant.id) it.copy(enableWebSearch = enableWebSearch) else it
                            }
                        )
                    }
                }
                if (builtInSearch != null) {
                    session.updateMetadata(
                        transform = {
                            it.copy(
                                config = it.config?.copy(
                                    builtInSearch = builtInSearch
                                )
                            )
                        },
                        persist = conversationRepo::updateConversationConfig,
                    )
                }
                return@withLoadedSession
            }
            settingsStore.update { settings ->
                val assistant = settings.getAssistantOf(conversation)
                val model = settings.getChatModelOf(conversation)
                settings.copy(
                    assistants = if (enableWebSearch == null) {
                        settings.assistants
                    } else {
                        settings.assistants.map {
                            if (it.id == assistant.id) it.copy(enableWebSearch = enableWebSearch) else it
                        }
                    },
                    providers = if (builtInSearch == null || model == null) {
                        settings.providers
                    } else {
                        settings.providers.map { provider ->
                            provider.editModel(
                                model.copy(
                                    tools = if (builtInSearch) {
                                        model.tools + BuiltInTools.Search
                                    } else {
                                        model.tools - BuiltInTools.Search
                                    }
                                )
                            )
                        }
                    },
                )
            }
        }
    }

    // 工作目录和配置一起按列落库；还没落过库的新会话先留在内存里，发出第一条消息时一起写入
    suspend fun updateWorkspaceCwd(conversationId: Uuid, workspaceCwd: String?) {
        withLoadedSession(conversationId) { session ->
            session.updateMetadata(
                transform = { it.copy(workspaceCwd = workspaceCwd) },
                persist = conversationRepo::updateConversationConfig,
            )
        }
    }

    suspend fun updateConversationSystemPrompt(conversationId: Uuid, systemPrompt: String?) {
        updateColumn(
            conversationId = conversationId,
            transform = { it.copy(customSystemPrompt = systemPrompt) },
            persist = { conversationRepo.updateCustomSystemPrompt(conversationId, systemPrompt) },
        )
    }

    suspend fun updateTitle(conversationId: Uuid, title: String) {
        updateColumn(
            conversationId = conversationId,
            transform = { it.copy(title = title, titleManuallyEdited = true) },
            persist = { conversationRepo.updateTitle(conversationId, title) },
        )
    }

    /**
     * 用户在聊天页改的单列字段：已落库的会话只写这一列，生成中也不会顺带写入还没生成完的回复；
     * 还没落过库的新会话整份落库，留下记录（没有内容的新会话仍然不写）。
     */
    private suspend fun updateColumn(
        conversationId: Uuid,
        transform: (Conversation) -> Conversation,
        persist: suspend () -> Unit,
    ) {
        withLoadedSession(conversationId) { session ->
            session.updateMetadata(transform, persist = { persist() })
            if (!session.existsInDatabase) session.flush()
        }
    }

    // ---- 会话元数据 ----

    private suspend fun updateConversationMetadata(
        conversationId: Uuid,
        transform: (Conversation) -> Conversation,
        persist: suspend (Conversation) -> Unit,
    ) {
        withLoadedSession(conversationId, createIfMissing = false) { session ->
            session.updateMetadata(transform, persist)
        }
    }

    suspend fun toggleConversationPinned(conversationId: Uuid) {
        updateConversationMetadata(
            conversationId = conversationId,
            transform = { it.copy(isPinned = !it.isPinned) },
            persist = { conversationRepo.updatePinStatus(conversationId, it.isPinned) },
        )
    }

    suspend fun moveConversationToAssistant(conversationId: Uuid, assistantId: Uuid) {
        updateConversationMetadata(
            conversationId = conversationId,
            // 文件夹属于助手，移动后清除原助手的文件夹归属。
            transform = { it.copy(assistantId = assistantId, folderId = null) },
            persist = { conversationRepo.updateConversationAssistant(conversationId, it.assistantId) },
        )
    }

    /**
     * 移动会话到文件夹（folderId 为 null 表示移出到未归类）。
     * 有 session 的会话先改内存，免得之后整份落库时写回旧的文件夹；没有的只改这一列，不必加载整个会话。
     */
    suspend fun moveConversationToFolder(conversationId: Uuid, folderId: Uuid?) {
        if (sessionManager.get(conversationId) == null) {
            conversationRepo.updateConversationFolderId(conversationId, folderId)
            // 写库期间页面可能刚好打开了这个会话，加载时读到的可能是旧值，再同步一次内存
            if (sessionManager.get(conversationId) == null) return
        }
        updateConversationMetadata(
            conversationId = conversationId,
            transform = { it.copy(folderId = folderId) },
            persist = { conversationRepo.updateConversationFolderId(conversationId, folderId) },
        )
    }

    /**
     * 还没开始的新会话跟随抽屉里选中的文件夹，首次落库时归入；已经落库的会话不受影响，移动走 [moveConversationToFolder]。
     */
    suspend fun updateDraftConversationFolder(conversationId: Uuid, folderId: Uuid?) {
        val folder = folderId?.let { folderRepository.getFolderById(it) }
        try {
            withLoadedSession(
                conversationId = conversationId,
                origin = NewConversationOrigin.UserNewChat,
            ) { session ->
                session.updateDraft { latest ->
                    // 文件夹属于助手：已被删除或不属于会话的助手时不归入
                    val target = folder?.takeIf { it.assistantId == latest.assistantId }?.id
                    if (latest.folderId == target) latest else latest.copy(folderId = target)
                }
            }
        } catch (_: GroupOpeningRequiredException) {
            // The chat page's initializeConversation reports the missing opening selection.
        }
    }

    /**
     * 文件夹内是否存在正在生成回复的会话。
     * 仅活跃 session 可能在生成；内存态 folderId 为权威（移动会先同步内存态）。
     */
    fun hasGeneratingConversationInFolder(folderId: Uuid): Boolean {
        return sessionManager.snapshot().any { it.isGenerating && it.state.value.folderId == folderId }
    }

    /**
     * 删除文件夹（folder_id 归属会被清空，会话本身保留）。
     * 已加载的会话先改内存再删库，之后落库不会写回已删除的文件夹。
     */
    suspend fun deleteFolder(folderId: Uuid) {
        sessionManager.snapshot()
            .filter { it.isInitialized && it.state.value.folderId == folderId }
            .forEach { session ->
                // 这一列由下面删文件夹时统一清空，这里只改内存，不让会话因此变成有未落库的修改
                session.updateMetadata(
                    transform = { if (it.folderId == folderId) it.copy(folderId = null) else it },
                    persist = {},
                )
            }
        folderRepository.deleteFolder(folderId)
    }

    // ---- 删除会话 ----

    /**
     * 删除会话：停掉生成后在会话的写锁内删库，内存换成一个还没落过库的新会话。
     * 还停在这个会话上的页面看到的是空会话，之后再发消息会新建记录，不会写回已删除的那条。
     */
    suspend fun deleteConversation(conversationId: Uuid) {
        val draftFileUrls = context.chatDraftStore().read(conversationId).attachments
            .map { it.url.toUri() }
        var persistedFiles: Set<android.net.Uri>? = null
        subAgentCoordinator.deleteConversation(conversationId.toString())
        groupChatExecutor.cancelAndAwait(conversationId)
        val session = sessionManager.getOrCreate(conversationId)
        discardQueuedMessages(session)
        session.replace(
            newConversation(
                conversationId = conversationId,
                origin = NewConversationOrigin.InternalFallback,
                allowDeletedPendingOwner = true,
            ),
            existsInDatabase = false,
        ) { previous ->
            persistedFiles = previous?.files?.toSet()
            conversationRepo.getConversationById(conversationId)?.let { conversation ->
                memoryRepository.invalidateSource(
                    conversation.assistantId.toString(),
                    conversationId.toString(),
                )
                conversationRepo.deleteConversation(conversation)
            }
            compactionArchive.deleteConversation(conversationId.toString())
            // 数据库那份不知道只在内存里出现过的附件
            previous?.let { filesManager.deleteChatFiles(it.files) }
        }
        sessionManager.removeIfIdle(session)
        context.clearChatDraft(conversationId)
        val persisted = persistedFiles.orEmpty()
        val draftFilesToDelete = draftFileUrls.filterNot { it in persisted }
        if (draftFilesToDelete.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                filesManager.deleteChatFiles(draftFilesToDelete)
            }
        }
        _conversationDeletedFlow.emit(conversationId)
        // 后台命令随会话一起终止, 撤销删除也不会恢复; 终止要等宽限期, 不阻塞删除
        appScope.launch { backgroundShellManager.killConversation(conversationId) }
    }

    suspend fun deleteConversationsOfAssistant(assistantId: Uuid) {
        val persisted = conversationRepo.getConversationsOfAssistant(assistantId).first().map { it.id }
        val loaded = sessionManager.snapshot()
            .filter { it.isInitialized && it.state.value.assistantId == assistantId }
            .map { it.id }
        val pending = context.chatDraftStore().pendingNewConversationIds(assistantId)
        assistantConversationIdsForDeletion(persisted, loaded, pending).forEach { deleteConversation(it) }
    }

    private fun discardQueuedMessages(session: ConversationSession) {
        session.inbox.pause()
        session.inbox.state.value.messages.forEach { queued ->
            takeQueuedSendStart(queued.id)
            (session.inbox.remove(queued.id) as? QueuedMessage)?.let(::cleanupQueuedAttachments)
        }
        session.inbox.takeNotices()
    }

    // ---- 翻译消息 ----

    fun translateMessage(
        conversationId: Uuid,
        message: UIMessage,
        targetLanguage: Locale
    ) {
        appScope.launch(Dispatchers.IO) {
            sessionManager.withSession<Unit>(conversationId) { session ->
                try {
                    ensureInitialized(session)
                    val settings = settingsStore.awaitLoaded()

                    val assistant = settings.getStoredAssistantOf(session.state.value)
                    val imageAssets = assistant?.imageAssets.orEmpty()
                    val messageText = buildTranslationSourceText(message.parts, imageAssets).trim()

                    if (messageText.isBlank()) return@withSession

                    // Set loading state for translation
                    val loadingText = context.getString(R.string.translating)
                    session.update { it.withTranslation(message.id, loadingText) }

                    translationHandler.translateText(
                        settings = settings,
                        sourceText = messageText,
                        targetLanguage = targetLanguage
                    ) { translatedText ->
                        // Update translation field in real-time
                        session.update { it.withTranslation(message.id, translatedText) }
                    }.collect { /* Final translation already handled in onStreamUpdate */ }

                    session.flush()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    // Clear translation field on error
                    if (session.isInitialized) session.update { it.withTranslation(message.id, null) }
                    addError(e, conversationId, title = context.getString(R.string.error_title_translate_message))
                }
            }
        }
    }

    suspend fun clearTranslationField(conversationId: Uuid, messageId: Uuid) {
        mutate(conversationId) { it.withTranslation(messageId, null) }
    }

    // ---- 消息操作 ----

    suspend fun editMessage(
        conversationId: Uuid,
        messageId: Uuid,
        parts: List<UIMessagePart>
    ) {
        if (parts.isEmptyInputMessage()) return
        val settings = settingsStore.awaitLoaded()
        val turn = withLoadedSession(conversationId) { session ->
            session.state.value.turnNumberAtMessage(messageId)
        }

        val conversation = mutate(conversationId) { current ->
            current.editMessage(messageId, parts.replaceUserRegexes(settings.getStoredAssistantOf(current)))
        }
        memoryRepository.invalidateStaleSources(conversation)
        if (turn != null) {
            rpMemoryManager.deleteFromTurn(conversationId.toString(), turn)
        }
    }

    suspend fun forkConversationAtMessage(
        conversationId: Uuid,
        messageId: Uuid
    ): Conversation {
        val source = withLoadedSession(conversationId) { it.state.value }
        val existingTitles = conversationRepo.getTitlesOfAssistant(source.assistantId)
        val fork = source.fork(messageId, existingTitles, copyFile = ::copyChatFile)
            ?: throw NotFoundException("Message not found")
        // 新会话直接落库，打开时再从数据库加载
        val forkConversation = conversationStore.prepareWrite()(fork)
        conversationRepo.insertConversation(forkConversation)
        memoryConsolidationScheduler.onConversationForked(forkConversation)
        return forkConversation
    }

    private fun copyChatFile(url: String): String =
        if (filesManager.isProtectedMediaUrl(url)) {
            url
        } else {
            filesManager.createChatFilesByContents(listOf(url.toUri())).firstOrNull()?.toString() ?: url
        }

    suspend fun selectMessageNode(
        conversationId: Uuid,
        nodeId: Uuid,
        selectIndex: Int
    ) {
        val conversation = mutate(conversationId) { current ->
            val targetNode = current.messageNodes.firstOrNull { it.id == nodeId }
                ?: throw NotFoundException("Message node not found")
            if (selectIndex !in targetNode.messages.indices) {
                throw BadRequestException("Invalid selectIndex")
            }
            if (targetNode.selectIndex == selectIndex) return@mutate current
            current.selectBranch(nodeId, selectIndex)
        }
        memoryRepository.invalidateStaleSources(conversation)
    }

    // 收藏记录在单独的表里，节点上的标记只用于显示，不需要落库
    suspend fun setNodeFavorite(conversationId: Uuid, nodeId: Uuid, favorite: Boolean) {
        val session = sessionManager.get(conversationId)?.takeIf { it.isInitialized } ?: return
        session.updateMetadata(transform = { it.withNodeFavorite(nodeId, favorite) }, persist = {})
    }

    suspend fun deleteMessage(
        conversationId: Uuid,
        messageId: Uuid,
        failIfMissing: Boolean = true,
    ) {
        val turn = withLoadedSession(conversationId) { session ->
            session.state.value.turnNumberAtMessage(messageId)
        }
        val conversation = mutate(conversationId) { current ->
            current.deleteMessage(messageId)
                ?: if (failIfMissing) throw NotFoundException("Message not found") else current
        }
        memoryRepository.invalidateStaleSources(conversation)
        if (turn != null) {
            rpMemoryManager.deleteFromTurn(conversationId.toString(), turn)
        }
    }

    suspend fun deleteMessage(
        conversationId: Uuid,
        message: UIMessage,
    ) {
        deleteMessage(conversationId, message.id, failIfMissing = false)
    }

    // 停止当前会话生成任务（不清理会话缓存）
    suspend fun stopGeneration(conversationId: Uuid) {
        groupChatExecutor.cancel(conversationId)
        val session = sessionManager.get(conversationId) ?: return
        val jobs = synchronized(session) {
            session.inbox.pause()
            session.cancelJobs()
        }
        if (jobs.isEmpty()) return
        jobs.forEach { it.join() }
        if (session.isInitialized) finishInterruptedPendingTools(session)
    }
}

internal fun shouldWarnToolsUnavailable(model: Model, tools: List<me.rerere.ai.core.Tool>): Boolean =
    ModelAbility.TOOL !in model.abilities && tools.any {
        it.name != SHOW_IMAGE_TOOL_NAME && it.name != PRESENT_FILE_TOOL_NAME
    }

// 一批工具按顺序执行，最后一个有了结果就是都执行完了；模型开始回复后末尾是新内容，不再成立
private fun UIMessage.endsWithExecutedTool(): Boolean =
    (parts.lastOrNull() as? UIMessagePart.Tool)?.isExecuted == true
