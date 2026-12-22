package me.rerere.rikkahub.data.ai

import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.RetryPolicy
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.expandNotices
import me.rerere.ai.agent.withRetry
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.ToolChoiceMode
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.limitContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.tools.ChatToolFactory
import me.rerere.rikkahub.data.ai.tools.hasEnabledAgentTeamTool
import me.rerere.rikkahub.data.ai.tools.dynamicToolsVisibleToModel
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.ai.prompts.buildMemoryPrompt
import me.rerere.rikkahub.data.ai.uiscript.UiScriptVariableEngine
import me.rerere.rikkahub.data.ai.transformers.Base64ImageToLocalFileTransformer
import me.rerere.rikkahub.data.ai.transformers.DocumentAsPromptTransformer
import me.rerere.rikkahub.data.ai.transformers.InputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.OcrTransformer
import me.rerere.rikkahub.data.ai.transformers.OutputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.PlaceholderTransformer
import me.rerere.rikkahub.data.ai.transformers.PromptInjectionTransformer
import me.rerere.rikkahub.data.ai.transformers.RegexInputTransformer
import me.rerere.rikkahub.data.ai.transformers.RegexOutputTransformer
import me.rerere.rikkahub.data.ai.transformers.TemplateTransformer
import me.rerere.rikkahub.data.ai.transformers.ThinkTagTransformer
import me.rerere.rikkahub.data.ai.transformers.TimeReminderTransformer
import me.rerere.rikkahub.data.ai.transformers.UserProfileTransformer
import me.rerere.rikkahub.data.ai.transformers.WorkspaceReminderTransformer
import me.rerere.rikkahub.data.ai.transformers.onGenerationFinish
import me.rerere.rikkahub.data.ai.transformers.transformThinkTags
import me.rerere.rikkahub.data.ai.transformers.transforms
import me.rerere.rikkahub.data.ai.transformers.visualTransforms
import me.rerere.rikkahub.data.ai.compaction.CompactionEstimator
import me.rerere.rikkahub.data.ai.compaction.CompactionMasker
import me.rerere.rikkahub.data.ai.compaction.CompactionProfiles
import me.rerere.rikkahub.data.ai.compaction.CompactionSnip
import me.rerere.rikkahub.data.ai.compaction.CompactionStatsStore
import me.rerere.rikkahub.data.ai.compaction.CompactionThresholdResolver
import me.rerere.rikkahub.data.ai.rtk.capModelToolOutputs
import me.rerere.rikkahub.data.ai.dedup.RpDedupEmbeddingAvailability
import me.rerere.rikkahub.data.ai.dedup.RpDedupEmbeddingBudget
import me.rerere.rikkahub.data.ai.dedup.RpDedupEngine
import me.rerere.rikkahub.data.ai.dedup.RpDedupHistorySnapshot
import me.rerere.rikkahub.data.ai.dedup.RpDedupRequestContext
import me.rerere.rikkahub.data.ai.dedup.RpDedupReport
import me.rerere.rikkahub.data.ai.dedup.RpDedupTextAnalysis
import me.rerere.rikkahub.data.ai.dedup.RP_DEDUP_REWRITE_MIN_QUALITY
import me.rerere.rikkahub.data.ai.dedup.RP_DEDUP_SHORT_UNITS
import me.rerere.rikkahub.data.ai.dedup.candidateRpDedupBranchHash
import me.rerere.rikkahub.data.ai.dedup.extractRpDedupHistory
import me.rerere.rikkahub.data.ai.dedup.resolveRpDedupEmbedding
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.RpMemoryEntry
import me.rerere.rikkahub.data.model.RpMemoryRecall
import me.rerere.rikkahub.data.model.RpMemoryRecallTrace
import me.rerere.rikkahub.data.model.RpDedupSettings
import me.rerere.rikkahub.data.model.RP_DEDUP_TITLE
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.stripRpMemoryCitations
import me.rerere.rikkahub.data.subagents.SUB_AGENT_LEAD_RUN_ID
import me.rerere.rikkahub.data.subagents.SubAgentCoordinator
import me.rerere.rikkahub.data.model.withoutUiOnlyMemoryEmbedding
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.utils.PerfTrace
import me.rerere.rikkahub.data.knowledge.KnowledgeEmbeddingResolver
import me.rerere.rikkahub.data.knowledge.KnowledgeIndexWorker
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallTester
import me.rerere.rikkahub.data.knowledge.WorldbookKnowledgeRecallService
import me.rerere.rikkahub.data.knowledge.WorldbookKnowledgeRecallResult
import me.rerere.rikkahub.data.knowledge.WorldbookKnowledgeRecallRequest
import me.rerere.rikkahub.data.knowledge.WorldbookKnowledgeRecallOutcome
import me.rerere.rikkahub.data.knowledge.WorldbookKnowledgeRetriever
import me.rerere.rikkahub.data.knowledge.toPromptBlock
import me.rerere.rikkahub.data.db.AppDatabase
import java.security.MessageDigest
import java.util.Locale
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val TAG = "ChatRequestFactory"

internal fun shouldDeferWorldbookRecall(assistant: Assistant): Boolean =
    assistant.memoryMode == AssistantMemoryMode.RP && LocalToolOption.RpEnhanced in assistant.localTools

private fun requestMessageTraceMetrics(messages: List<UIMessage>): Map<String, Long> {
    var textCharacters = 0L
    var imageCount = 0L
    messages.forEach { message ->
        message.parts.forEach { part ->
            when (part) {
                is UIMessagePart.Text -> textCharacters += part.text.length
                is UIMessagePart.Image -> imageCount++
                else -> Unit
            }
        }
    }
    return mapOf(
        "message_count" to messages.size.toLong(),
        "text_characters" to textCharacters,
        "image_count" to imageCount,
        "estimated_tokens" to ((textCharacters + 3L) / 4L),
    )
}

internal data class DeferredWorldbookRecallState(
    val result: WorldbookKnowledgeRecallResult?,
    val resolved: Boolean,
)

internal suspend fun DeferredWorldbookRecallState.resolveForStep(
    analysisPhase: Boolean,
    loader: suspend () -> WorldbookKnowledgeRecallResult?,
): DeferredWorldbookRecallState {
    if (analysisPhase || resolved) return this
    return copy(result = loader(), resolved = true)
}

/**
 * 一轮对话的请求上下文，按会话固定的配置解析一次。
 *
 * 正常对话和压缩用同一份上下文组装请求，系统提示词、工具定义、参数和 sessionId 都相同，
 * 压缩请求的前缀才能和上一轮对话一致，命中提示词缓存。
 */
class ChatTurnContext(
    val settings: Settings,
    val assistant: Assistant,
    val model: Model,
    val providerSetting: ProviderSetting,
    val conversationId: Uuid,
    val conversationSystemPrompt: String?,
    val workspaceCwd: String?,
    val memoryEntries: List<RpMemoryEntry>,
    val memoryRecalls: List<RpMemoryRecall>,
    val memoryRecallTrace: RpMemoryRecallTrace?,
    val memoryFiles: List<MemoryFile> = emptyList(),
    val memoryFileRecall: MemoryFileRecallTrace? = null,
    val worldbookKnowledgeRecall: WorldbookKnowledgeRecallResult? = null,
    val tools: List<Tool>,
    val deferWorldbookKnowledgeRecall: Boolean = false,
    val worldbookRecallLoader: (suspend () -> WorldbookKnowledgeRecallResult?)? = null,
)

private data class CreatedRecallResults(
    val memoryEntries: List<RpMemoryEntry>,
    val memoryFiles: List<MemoryFile>,
    val memoryRecallTrace: RpMemoryRecallTrace?,
    val memoryFileRecall: MemoryFileRecallTrace?,
    val worldbookKnowledgeRecall: WorldbookKnowledgeRecallResult?,
)

internal suspend fun <A, B, C> runIndependentRecallBranches(
    first: suspend () -> A,
    second: suspend () -> B,
    third: suspend () -> C,
): Triple<A, B, C> = coroutineScope {
    val firstResult = async { first() }
    val secondResult = async { second() }
    val thirdResult = async { third() }
    Triple(firstResult.await(), secondResult.await(), thirdResult.await())
}

/** 把会话变成发给模型的请求：系统提示词、上下文裁剪、输入输出转换都在这里 */
class ChatRequestFactory(
    private val context: Context,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    private val chatToolFactory: ChatToolFactory,
    private val memoryManager: RpMemoryManager,
    private val memoryRepository: MemoryRepository,
    private val memoryFileEmbeddingManager: MemoryFileEmbeddingManager,
    private val filesManager: FilesManager,
    templateTransformer: TemplateTransformer,
    workspaceRepository: WorkspaceRepository,
    private val compactionStats: CompactionStatsStore? = null,
    private val settingsStore: SettingsStore? = null,
    private val worldbookKnowledgeRecallService: WorldbookKnowledgeRecallService? = null,
    private val subAgentCoordinator: SubAgentCoordinator? = null,
) {
    private val worldbookRecallService: WorldbookKnowledgeRecallService? by lazy(LazyThreadSafetyMode.NONE) {
        worldbookKnowledgeRecallService ?: createDefaultWorldbookRecallService()
    }

    private val resolvedSubAgentCoordinator: SubAgentCoordinator? by lazy(LazyThreadSafetyMode.NONE) {
        subAgentCoordinator ?: runCatching {
            org.koin.core.context.GlobalContext.get().get<SubAgentCoordinator>()
        }.getOrNull()
    }

    private fun createDefaultWorldbookRecallService(): WorldbookKnowledgeRecallService? = runCatching {
        val db = org.koin.core.context.GlobalContext.get().get<AppDatabase>()
        val repository = me.rerere.rikkahub.data.repository.KnowledgeRepository(
            filesRoot = context.applicationContext.filesDir,
            groupDao = db.knowledgeBaseGroupDao(),
            baseDao = db.knowledgeBaseDao(),
            bindingDao = db.knowledgeBaseAssistantDao(),
            itemDao = db.knowledgeItemDao(),
            noteDao = db.knowledgeNoteDao(),
            urlSnapshotDao = db.knowledgeUrlSnapshotDao(),
            chunkDao = db.knowledgeChunkDao(),
            embeddingDao = db.knowledgeEmbeddingDao(),
            indexRunDao = db.knowledgeIndexRunDao(),
        )
        val store = settingsStore ?: org.koin.core.context.GlobalContext.get().get<SettingsStore>()
        val resolver = KnowledgeEmbeddingResolver(providerManager, store)
        val tester = KnowledgeRecallTester(
            repository = repository,
            resolver = resolver,
            embeddingDao = db.knowledgeEmbeddingDao(),
            itemDao = db.knowledgeItemDao(),
        )
        WorldbookKnowledgeRecallService(
            retriever = object : WorldbookKnowledgeRetriever {
                override suspend fun recall(
                    book: me.rerere.rikkahub.data.model.Lorebook,
                    assistant: Assistant?,
                    query: String,
                    topK: Int,
                    threshold: Float,
                ) = tester.testForWorldbook(
                    book = book,
                    assistant = assistant,
                    query = query,
                    topK = topK,
                    threshold = threshold,
                    onModelChanged = { resolved ->
                        KnowledgeIndexWorker.enqueue(context, book.id.toString(), resolved)
                    },
                )

                override suspend fun recallBatch(
                    requests: List<WorldbookKnowledgeRecallRequest>,
                    assistant: Assistant?,
                    query: String,
                ): List<WorldbookKnowledgeRecallOutcome> = tester.testForWorldbooks(
                    requests = requests,
                    assistant = assistant,
                    query = query,
                    onModelChanged = { book, resolved ->
                        KnowledgeIndexWorker.enqueue(context, book.id.toString(), resolved)
                    },
                )
            }
        )
    }.onFailure {
        Log.w(TAG, "init worldbook knowledge recall failed: ${it.message}")
    }.getOrNull()
    private val rpDedupEngine = RpDedupEngine(
        onInternalError = { error -> Log.w(TAG, "rp_dedup internal detection failed", error) },
    )

    fun invalidateRpDedupCache(conversationId: Uuid? = null) {
        if (conversationId == null) rpDedupEngine.clearAll()
        else rpDedupEngine.clearConversation(conversationId.toString())
    }

    private suspend fun recallWorldbookKnowledge(
        books: List<me.rerere.rikkahub.data.model.Lorebook>,
        assistant: Assistant,
        query: String,
    ): WorldbookKnowledgeRecallResult? = try {
        worldbookRecallService?.recallForBooks(
            books = books,
            assistant = assistant,
            query = query,
        )?.takeIf { it.hits.isNotEmpty() }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "worldbook knowledge recall interrupted: " + error.message)
        null
    }
    private val inputTransformers: List<InputMessageTransformer> = listOf(
        TimeReminderTransformer,
        PromptInjectionTransformer,
        UserProfileTransformer,
        PlaceholderTransformer,
        DocumentAsPromptTransformer,
        OcrTransformer,
        templateTransformer,
        WorkspaceReminderTransformer(workspaceRepository),
        RegexInputTransformer,
    )

    private val outputTransformers: List<OutputMessageTransformer> = listOf(
        ThinkTagTransformer,
        Base64ImageToLocalFileTransformer,
        RegexOutputTransformer,
    )

    // 分析阶段只处理 think 标签；正文正则和 UI 输出脚本不应改写 14 行结构化字段。
    private val rpAnalysisOutputTransformers: List<OutputMessageTransformer> = listOf(
        ThinkTagTransformer,
    )

    /** 解析本轮的助手、模型、记忆和工具；MCP 服务名不合法时抛出 InvalidMcpServerNamesException */
    suspend fun createContext(
        settings: Settings,
        conversation: Conversation,
        assistantOverride: Assistant? = null,
        modelOverride: Model? = null,
        toolsOverride: List<Tool>? = null,
    ): ChatTurnContext {
        val createStartedAt = PerfTrace.nowNanos()
        // 模型、思考级别、搜索、工具等以会话上固定的配置为准
        val assistant = assistantOverride ?: settings.getAssistantOf(conversation)
        val model = modelOverride ?: settings.getChatModelOf(conversation)
            ?: throw IllegalStateException("No chat model selected")
        val provider = model.findProvider(settings.providers) ?: error("Provider not found")
        val rpMemoryActive = assistant.memoryMode == AssistantMemoryMode.RP && settings.rpMemory.enabled
        val normalMemoryActive = assistant.memoryMode == AssistantMemoryMode.NORMAL && assistant.enableMemory
        val projectionStartedAt = PerfTrace.nowNanos()
        val currentMessages = conversation.currentMessages
        val (latestUserText, activeMessageIds) = withContext(Dispatchers.Default) {
            val latestUserText = currentMessages.lastOrNull {
                it.role == MessageRole.USER && !it.isSynthetic && !it.isContextCheckpoint
            }?.toText().orEmpty()
            val activeMessageIds = if (rpMemoryActive) {
                currentMessages.asSequence()
                    .filter { it.role == MessageRole.ASSISTANT }
                    .mapTo(hashSetOf()) { it.id.toString() }
            } else {
                emptySet()
            }
            latestUserText to activeMessageIds
        }
        val boundBooks = withContext(Dispatchers.Default) {
            assistant.lorebookIds.mapNotNull { id -> settings.lorebooks.firstOrNull { it.id == id } }
                .filter { it.enabled && it.knowledgeRecallEnabled }
        }
        PerfTrace.record(
            name = "chat.createContext.projection",
            startedAtNanos = projectionStartedAt,
            counters = mapOf("message_count" to currentMessages.size.toLong()),
        )
        val deferWorldbookRecall = shouldDeferWorldbookRecall(assistant)
        val worldbookRecallLoader: (suspend () -> WorldbookKnowledgeRecallResult?)? =
            if (deferWorldbookRecall && latestUserText.isNotBlank() && boundBooks.isNotEmpty()) {
                { recallWorldbookKnowledge(boundBooks, assistant, latestUserText) }
            } else {
                null
            }
        val recallStartedAt = PerfTrace.nowNanos()
        val recallResults = coroutineScope {
            val entriesDeferred = async {
                if (rpMemoryActive) memoryManager.loadEntries(conversation.id.toString()) else emptyList()
            }
            val filesDeferred = async {
                if (normalMemoryActive) memoryRepository.getFiles(assistant.memoryId) else emptyList()
            }
            val memoryEntries = entriesDeferred.await()
            val memoryFiles = filesDeferred.await()
            val (memoryRecallTrace, memoryFileRecall, worldbookKnowledgeRecall) = runIndependentRecallBranches(
                first = {
                    if (rpMemoryActive && latestUserText.isNotBlank()) {
                    memoryManager.recallWithTrace(
                        conversationId = conversation.id.toString(),
                        query = latestUserText,
                        settings = settings,
                        entries = memoryEntries,
                        activeMessageIds = activeMessageIds,
                    )
                    } else {
                        null
                    }
                },
                second = {
                    if (
                        normalMemoryActive && latestUserText.isNotBlank() &&
                        assistant.memoryEmbeddingModelId != null && memoryFiles.isNotEmpty()
                    ) {
                    memoryFileEmbeddingManager.recall(
                        memoryId = assistant.memoryId,
                        query = latestUserText,
                        files = memoryFiles,
                        settings = settings,
                        modelId = checkNotNull(assistant.memoryEmbeddingModelId),
                    )
                    } else {
                        null
                    }
                },
                third = {
                    if (!deferWorldbookRecall && latestUserText.isNotBlank() && boundBooks.isNotEmpty()) {
                        recallWorldbookKnowledge(boundBooks, assistant, latestUserText)
                    } else {
                        null
                    }
                },
            )
            CreatedRecallResults(
                memoryEntries = memoryEntries,
                memoryFiles = memoryFiles,
                memoryRecallTrace = memoryRecallTrace,
                memoryFileRecall = memoryFileRecall,
                worldbookKnowledgeRecall = worldbookKnowledgeRecall,
            )
        }
        PerfTrace.record(
            name = "chat.createContext.recall",
            startedAtNanos = recallStartedAt,
            counters = mapOf(
                "rp_memory_candidates" to (recallResults.memoryRecallTrace?.candidateCount?.toLong() ?: 0L),
                "normal_memory_candidates" to (recallResults.memoryFileRecall?.candidateCount?.toLong() ?: 0L),
                "worldbook_hits" to (recallResults.worldbookKnowledgeRecall?.hits?.size?.toLong() ?: 0L),
            ),
            labels = mapOf("worldbook_deferred" to deferWorldbookRecall.toString()),
        )
        val memoryEntries = recallResults.memoryEntries
        val memoryFiles = recallResults.memoryFiles
        val memoryRecallTrace = recallResults.memoryRecallTrace
        val memoryFileRecall = recallResults.memoryFileRecall
        val worldbookKnowledgeRecall = recallResults.worldbookKnowledgeRecall
        val toolsStartedAt = PerfTrace.nowNanos()
        val tools = toolsOverride ?: chatToolFactory.createTools(
            settings = settings,
            assistant = assistant,
            model = model,
            conversationId = conversation.id,
            workspaceCwd = conversation.workspaceCwd,
        )
        PerfTrace.record(
            name = "chat.createContext.tools",
            startedAtNanos = toolsStartedAt,
            counters = mapOf("tool_count" to tools.size.toLong()),
        )
        PerfTrace.record(
            name = "chat.createContext",
            startedAtNanos = createStartedAt,
            counters = mapOf(
                "message_count" to currentMessages.size.toLong(),
                "worldbook_count" to boundBooks.size.toLong(),
                "tool_count" to tools.size.toLong(),
            ),
        )
        return ChatTurnContext(
            settings = settings,
            assistant = assistant,
            model = model,
            providerSetting = provider,
            conversationId = conversation.id,
            conversationSystemPrompt = conversation.customSystemPrompt,
            workspaceCwd = conversation.workspaceCwd,
            memoryEntries = memoryEntries,
            memoryRecalls = memoryRecallTrace?.recalls.orEmpty(),
            memoryRecallTrace = memoryRecallTrace,
            memoryFiles = memoryFiles,
            memoryFileRecall = memoryFileRecall,
            worldbookKnowledgeRecall = worldbookKnowledgeRecall,
            deferWorldbookKnowledgeRecall = deferWorldbookRecall,
            worldbookRecallLoader = worldbookRecallLoader,
            tools = tools,
        )
    }

    /**
     * 本轮交给 runAgent 的请求和钩子。[messages] 的最后一条是助手消息时从它继续，否则新建一条助手消息。
     * [processingStatus] 用来显示 OCR 这类输入转换的进度；[takePendingParts] 取出要在请求模型前写进助手消息的通知。
     * [pauseAfterTools] 在一批工具执行完之后调用，返回 true 时这次运行以 Paused 结束。
     */
    fun createAgent(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        processingStatus: MutableStateFlow<String?>,
        takePendingParts: suspend () -> List<UIMessagePart> = { emptyList() },
        pauseAfterTools: (UIMessage) -> Boolean = { false },
    ): Pair<AgentRequest, AgentHooks> {
        val rpEnhancementEnabled = turn.assistant.memoryMode == AssistantMemoryMode.RP &&
            LocalToolOption.RpEnhanced in turn.assistant.localTools
        var worldbookRecallState = DeferredWorldbookRecallState(
            result = turn.worldbookKnowledgeRecall,
            resolved = !turn.deferWorldbookKnowledgeRecall || turn.worldbookRecallLoader == null,
        )
        val rpDedupConfig = turn.assistant.rpDedup.normalized()
        val rpDedupActive = rpEnhancementEnabled && rpDedupConfig.enabled
        // streamBuffering 是旧字段名；现在的语义是“生成后检测与重写”，不再缓冲正文预览。
        val rpDedupPostCheckEnabled = rpDedupActive && rpDedupConfig.streamBuffering
        val rpDedupHistorySnapshot = if (rpDedupActive) {
            extractRpDedupHistory(messages, historyWindow = 8)
        } else {
            null
        }
        val continuing = messages.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }
        var rpEnhancementPhase = if (continuing?.parts.orEmpty().any { part ->
                part is UIMessagePart.Notice && part.title == RP_ANALYSIS_TITLE &&
                    rpReviewFieldNumbers(part.text).size == RP_ENHANCEMENT_REVIEW_FIELD_COUNT
            }
        ) RpEnhancementPhase.FINAL_RESPONSE else RpEnhancementPhase.RP_ANALYSIS
        var rpReviewStart = 0
        var rpMissingFields = emptyList<Int>()
        var recallNotice = if (continuing == null) turn.memoryRecallNotice() else null
        var lastFinalStepMessages: List<UIMessage>? = null
        var lastFinalStepParams: TextGenerationParams? = null
        var rpDedupNoticeQueued = continuing?.parts.orEmpty().any {
            it is UIMessagePart.Notice && it.title == RP_DEDUP_TITLE
        }
        val request = AgentRequest(
            provider = usageRecorder.wrap(
                providerManager.getProviderByType(turn.providerSetting),
                UsageTag(UsageSource.CHAT, turn.assistant.id, turn.conversationId),
            ),
            providerSetting = turn.providerSetting,
            messages = messages,
            // 保留全部执行注册，模型只看到下面固定的小型集合。
            tools = turn.tools,
            exposedTools = exposedToolsForTurn(
                assistant = turn.assistant,
                tools = turn.tools,
                localInference = isLocalInference(turn.providerSetting),
            ),
            resolveToolCall = if (turn.assistant.memoryMode == AssistantMemoryMode.NORMAL) {
                { toolName, arguments ->
                    chatToolFactory.resolveDynamicToolCall(
                        assistantSnapshot = turn.assistant,
                        model = turn.model,
                        conversationId = turn.conversationId,
                        workspaceCwd = turn.workspaceCwd,
                        toolName = toolName,
                        wrapperArguments = arguments,
                    )
                }
            } else {
                null
            },
            stream = turn.assistant.streamOutput,
            retry = turn.settings.retryPolicy(),
            discardToolMedia = { urls -> filesManager.deleteChatFiles(urls.map { it.toUri() }) },
        )
        val hooks = object : AgentHooks {
            override suspend fun prepareStep(messages: List<UIMessage>): StepRequest {
                Log.i(TAG, "prepareStep: ${turn.model.id}")
                rpReviewStart = messages.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }?.parts?.size ?: 0
                val rpPrompt = when (rpEnhancementPhase) {
                    RpEnhancementPhase.RP_ANALYSIS -> RP_ENHANCEMENT_REVIEW_REQUEST
                    RpEnhancementPhase.REVIEW_RETRY -> rpEnhancementRetryRequest(rpMissingFields)
                    RpEnhancementPhase.FINAL_RESPONSE -> RP_ENHANCEMENT_FINAL_REQUEST
                }
                val analyzing = rpEnhancementEnabled && rpEnhancementPhase != RpEnhancementPhase.FINAL_RESPONSE
                worldbookRecallState = worldbookRecallState.resolveForStep(
                    analysisPhase = analyzing,
                    loader = turn.worldbookRecallLoader ?: { null },
                )
                val rpDedupConstraint = if (
                    rpDedupActive && rpEnhancementPhase == RpEnhancementPhase.FINAL_RESPONSE &&
                    rpDedupHistorySnapshot != null
                ) {
                    val historyTexts = rpDedupHistorySnapshot.history
                        .takeLast(rpDedupConfig.historyWindow)
                        .map { it.text }
                    rpDedupEngine.buildPreGenerationConstraint(
                        historyTexts = historyTexts,
                        userText = rpDedupHistorySnapshot.latestUserText,
                    )
                } else {
                    null
                }
                val step = buildStep(
                    turn = turn,
                    messages = messages,
                    processingStatus = processingStatus,
                    applyToolStrategy = !analyzing,
                    rpEnhancementPrompt = rpPrompt.takeIf { rpEnhancementEnabled },
                    rpAnalysisPhase = analyzing,
                    rpDedupConstraint = rpDedupConstraint,
                    worldbookKnowledgeRecall = worldbookRecallState.result,
                )
                if (rpDedupPostCheckEnabled && rpEnhancementPhase == RpEnhancementPhase.FINAL_RESPONSE) {
                    lastFinalStepMessages = step.messages
                    lastFinalStepParams = step.params
                }
                val phaseStep = step.copy(
                    params = if (analyzing) step.params.copy(
                        // 若角色给正文设了很低的 maxTokens，分析阶段至少保留 1024，避免 14 项被截断。
                        maxTokens = rpAnalysisMaxTokens(step.params.maxTokens),
                        reasoningLevel = ReasoningLevel.OFF,
                        model = step.params.model.copy(tools = emptySet()),
                    ) else step.params,
                    retryEmptyStreamWithoutStreaming = turn.assistant.memoryMode == AssistantMemoryMode.RP,
                    allowTools = !analyzing,
                    requireVisibleReply = !analyzing && turn.assistant.memoryMode == AssistantMemoryMode.RP,
                )
                // 最终正文必须实时流式展示；生成后检测与重写只在 finishStep 中替换文本并更新节点。
                return phaseStep
            }

            override suspend fun previewStep(message: UIMessage, newPartsFrom: Int): UIMessage {
                val analyzing = rpEnhancementEnabled && rpEnhancementPhase != RpEnhancementPhase.FINAL_RESPONSE
                val transformers = if (analyzing) rpAnalysisOutputTransformers else outputTransformers
                val preview = message.transformNewParts(newPartsFrom) {
                    it.visualTransforms(transformers, context, turn.model, turn.assistant, turn.settings)
                }
                return if (analyzing) {
                    preview.asRpAnalysis(newPartsFrom)
                } else {
                    preview
                }
            }

            override suspend fun finishStep(message: UIMessage, newPartsFrom: Int): UIMessage {
                val analyzing = rpEnhancementEnabled && rpEnhancementPhase != RpEnhancementPhase.FINAL_RESPONSE
                val transformers = if (analyzing) rpAnalysisOutputTransformers else outputTransformers
                val finished = message.transformNewParts(newPartsFrom) {
                    it.transforms(transformers, context, turn.model, turn.assistant, turn.settings)
                        .visualTransforms(transformers, context, turn.model, turn.assistant, turn.settings)
                        .onGenerationFinish(transformers, context, turn.model, turn.assistant, turn.settings)
                }
                if (!analyzing) {
                    if (rpDedupActive && rpDedupHistorySnapshot != null) {
                        if (rpDedupPostCheckEnabled) {
                            if (lastFinalStepMessages != null && lastFinalStepParams != null) {
                                return maybeApplyRpDedup(
                                    finished = finished,
                                    newPartsFrom = newPartsFrom,
                                    turn = turn,
                                    config = rpDedupConfig,
                                    snapshot = rpDedupHistorySnapshot,
                                    rewriteBaseMessages = lastFinalStepMessages,
                                    rewriteParams = lastFinalStepParams,
                                    processingStatus = processingStatus,
                                )
                            }
                        } else {
                            val addedParts = finished.parts.drop(newPartsFrom)
                            if (addedParts.none { it is UIMessagePart.Tool || it is UIMessagePart.ServerTool }) {
                                return updateRpDedupNotice(
                                    finished = finished,
                                    newPartsFrom = newPartsFrom,
                                    noticeText = formatRpDedupSkippedNotice(
                                        result = "已应用生成前约束",
                                        detail = "已关闭生成后检测与重写，仅应用生成前约束",
                                        mode = rpDedupConfig.mode.name.lowercase(),
                                        historyCount = rpDedupHistorySnapshot.history
                                            .takeLast(rpDedupConfig.historyWindow)
                                            .size,
                                    ),
                                )
                            }
                        }
                    }
                    return finished
                }
                return finished.asRpAnalysis(newPartsFrom)
            }

            override suspend fun continueAfterStep(message: UIMessage): UIMessage? {
                if (!rpEnhancementEnabled) return null
                return when (rpEnhancementPhase) {
                    RpEnhancementPhase.RP_ANALYSIS, RpEnhancementPhase.REVIEW_RETRY -> {
                        val review = message.parts.drop(rpReviewStart)
                            .filterIsInstance<UIMessagePart.Notice>()
                            .filter { it.title == RP_ANALYSIS_TITLE }
                            .joinToString("\n") { it.text }
                            .trim()
                        val completedFields = rpReviewFieldNumbers(review)
                        if (completedFields.size != RP_ENHANCEMENT_REVIEW_FIELD_COUNT) {
                            check(rpEnhancementPhase != RpEnhancementPhase.REVIEW_RETRY) {
                                "RP增强校验未完整填写14项RP字段，已停止输出正文"
                            }
                            rpMissingFields = (1..RP_ENHANCEMENT_REVIEW_FIELD_COUNT)
                                .filterNot { it in completedFields }
                            rpEnhancementPhase = RpEnhancementPhase.REVIEW_RETRY
                            // 失败尝试中的 reasoning/正文可能让下一轮继续写成正文，重试前整段清掉。
                            return message.copy(
                                parts = message.parts.take(rpReviewStart.coerceIn(0, message.parts.size)),
                            )
                        }
                        rpEnhancementPhase = RpEnhancementPhase.FINAL_RESPONSE
                        message
                    }

                    RpEnhancementPhase.FINAL_RESPONSE -> null
                }
            }

            override suspend fun pendingParts(): List<UIMessagePart> {
                val notice = recallNotice
                recallNotice = null
                val dedupNotice = if (
                    rpDedupActive &&
                    rpEnhancementPhase == RpEnhancementPhase.FINAL_RESPONSE &&
                    !rpDedupNoticeQueued
                ) {
                    rpDedupNoticeQueued = true
                    UIMessagePart.Notice(
                        title = RP_DEDUP_TITLE,
                        text = if (rpDedupConfig.streamBuffering) {
                            "正在生成并检查与近期回复的重复…"
                        } else {
                            "已应用生成前约束，生成后仅记录结果…"
                        },
                    )
                } else {
                    null
                }
                return listOfNotNull(notice, dedupNotice) + takePendingParts()
            }

            override suspend fun shouldPause(message: UIMessage) = pauseAfterTools(message)
        }
        return request to hooks
    }

    /**
     * 生成压缩摘要。
     *
     * 请求按正常对话组装（系统提示词、工具定义、参数和 sessionId 都相同），只在末尾追加压缩指令，
     * 前缀与上一轮对话一致，可以命中提示词缓存，模型也能看到工具调用和结果。
     * 工具定义必须保留：它属于请求前缀，去掉或改动 tool_choice 都会让缓存失效。
     */
    suspend fun generateCompressionSummary(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        compressPrompt: String,
    ): String {
        // 组装请求要把全部历史过一遍输入转换器，长对话要算好几秒：不能放在调用方的主线程上，
        // 这段纯计算里也检查不到取消。放进独立的协程，调用方取消时 await 立刻返回、不用等它算完；
        // 没算完的那份同时被取消，在下一个挂起点停下，最迟在发出请求之前
        val work = CoroutineScope(Dispatchers.IO).async { requestCompressionSummary(turn, messages, compressPrompt) }
        return try {
            work.await()
        } finally {
            work.cancel()
        }
    }

    private suspend fun requestCompressionSummary(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        compressPrompt: String,
    ): String {
        // 与最终正文请求共用同一份系统前缀，避免 RP 增强开启时压缩请求从 system 起就无法复用缓存。
        val rpFinalPrompt = if (
            turn.assistant.memoryMode == AssistantMemoryMode.RP &&
            LocalToolOption.RpEnhanced in turn.assistant.localTools
        ) {
            RP_ENHANCEMENT_FINAL_REQUEST
        } else {
            null
        }
        val (requestMessages, params) = buildStep(
            turn = turn,
            messages = messages,
            applyToolStrategy = false,
            rpEnhancementPrompt = rpFinalPrompt,
            includeWorldbookRecall = false,
            includeSubAgentInbox = false,
        )
        // 压缩指令不经过输入转换器，模板转换器会把其中的花括号当成模板语法
        val result = withRetry(
            policy = turn.settings.retryPolicy(),
            onRetry = { Log.w(TAG, "Compression request failed, retrying in ${it.delay}", it.cause) },
        ) {
            usageRecorder.wrap(
                providerManager.getProviderByType(turn.providerSetting),
                UsageTag(UsageSource.COMPRESSION, turn.assistant.id, turn.conversationId),
            ).generateText(
                providerSetting = turn.providerSetting,
                messages = requestMessages + UIMessage.user(compressPrompt),
                // 助手的输出上限是给聊天回复定的，结构化摘要写不完会被截断；max_tokens 不属于请求前缀，改了不影响缓存
                params = params.copy(maxTokens = null),
            )
        }
        val summary = result.message.compressionSummaryOrNull()
                    ?: error(context.getString(R.string.chat_page_compress_tool_call_response))
        return summary.ifBlank { error("Failed to generate compressed summary") }
    }

    /** 一步请求实际发出的消息和参数；正常对话和压缩共用，二者的请求前缀必须一致才能命中提示词缓存 */
    private suspend fun buildStep(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        processingStatus: MutableStateFlow<String?> = MutableStateFlow(null),
        applyToolStrategy: Boolean = true,
        rpEnhancementPrompt: String? = null,
        rpAnalysisPhase: Boolean = false,
        rpDedupConstraint: String? = null,
        includeWorldbookRecall: Boolean = true,
        includeSubAgentInbox: Boolean = true,
        worldbookKnowledgeRecall: WorldbookKnowledgeRecallResult? = turn.worldbookKnowledgeRecall,
    ): StepRequest {
        val buildStepStartedAt = PerfTrace.nowNanos()
        val assistant = turn.assistant
        // 本地推理没有工具调用能力：不声明工具、不强制工具策略、不写工具说明段
        val localInference = isLocalInference(turn.providerSetting)
        // RP 分析阶段不发工具定义，也不灌工具系统说明，避免小模型在结构化字段与工具调用之间分散。
        val stepTools = exposedToolsForTurn(
            assistant = assistant,
            tools = turn.tools,
            localInference = localInference,
            rpAnalysisPhase = rpAnalysisPhase,
        )
        val cleanStartedAt = PerfTrace.nowNanos()
        val cleanMessages = messages.map { message ->
            message.withoutUiOnlyMemoryEmbedding().let { clean ->
                clean.copy(
                    parts = clean.parts.filterNot { part ->
                        part is UIMessagePart.Notice && (part.title == MEMORY_RECALL_TITLE ||
                            part.title == "RP增强" || part.title == "RP字段" || part.title == RP_DEDUP_TITLE ||
                            (part.title == RP_ANALYSIS_TITLE &&
                                (message.id != messages.lastOrNull()?.id || rpEnhancementPrompt != RP_ENHANCEMENT_FINAL_REQUEST)))
                    }.map { part ->
                        if (part is UIMessagePart.Text) {
                            part.copy(text = part.text.stripRpMemoryCitations())
                        } else {
                            part
                        }
                    }
                )
            }
        }.filter { it.parts.isNotEmpty() }
            // 搜索/B站结果在 UI 和会话里保留全量，发给模型时按 32 KiB 字节预算截断；
            // 只改请求副本，不改写历史消息。
            .capModelToolOutputs()
        PerfTrace.record(
            name = "chat.buildStep.clean",
            startedAtNanos = cleanStartedAt,
            counters = mapOf("input_message_count" to messages.size.toLong(), "output_message_count" to cleanMessages.size.toLong()),
        )
        val requestMessages = buildList {
            val memoryInContext = turn.settings.rpMemory.enabled &&
                turn.memoryEntries.any { it.enabled } &&
                cleanMessages.size > turn.settings.rpMemory.summaryKeepFloors
            val system = buildString {
                val effectiveSystemPrompt =
                    if (assistant.allowConversationSystemPrompt && !turn.conversationSystemPrompt.isNullOrBlank()) {
                        turn.conversationSystemPrompt
                    } else {
                        assistant.systemPrompt
                    }
                if (effectiveSystemPrompt.isNotBlank()) {
                    append(effectiveSystemPrompt)
                }

                if (assistant.memoryMode == AssistantMemoryMode.NORMAL && assistant.enableMemory) {
                    appendLine()
                    append(buildMemoryPrompt(turn.memoryFiles))
                }

                if (memoryInContext) {
                    appendLine()
                    append(rpMemoryCitationInstruction)
                }
                // 工具prompt
                toolSystemPrompts(stepTools, turn.model, cleanMessages, localInference).forEach { prompt ->
                    appendLine()
                    append(prompt)
                }
                if (!rpAnalysisPhase) {
                    append(UiScriptVariableEngine.mainModelInstruction(turn.settings, assistant))
                }
            }
            if (system.isNotBlank()) {
                add(UIMessage.system(prompt = system).copy(isSynthetic = true))
            }
            val weaveEnabled = CompactionProfiles.weaveEnabled(assistant.memoryMode)
            val compactStartedAt = PerfTrace.nowNanos()
            val compacted = memoryManager.compactMessages(cleanMessages, turn.settings, turn.memoryEntries)
            PerfTrace.record(
                name = "chat.buildStep.compact",
                startedAtNanos = compactStartedAt,
                counters = mapOf("input_message_count" to cleanMessages.size.toLong(), "output_message_count" to compacted.size.toLong()),
            )
            // 先按消息条数裁剪，再判断是否达到上下文压力阈值做 weave 遮蔽/截断，
            // 避免对即将被丢弃的历史做无效压缩，也避免裁剪点与压缩统计互相干扰。
            val limitStartedAt = PerfTrace.nowNanos()
            val limited = compacted.limitContext(if (weaveEnabled) assistant.contextMessageLimit else 0)
            PerfTrace.record(
                name = "chat.buildStep.limit",
                startedAtNanos = limitStartedAt,
                counters = mapOf("input_message_count" to compacted.size.toLong(), "output_message_count" to limited.size.toLong()),
            )
            val weaveStartedAt = PerfTrace.nowNanos()
            val afterCompaction = applyWeaveCompaction(
                messages = limited,
                memoryMode = assistant.memoryMode,
                model = turn.model,
                settings = turn.settings,
                stats = compactionStats,
            )
            PerfTrace.record(
                name = "chat.buildStep.weave",
                startedAtNanos = weaveStartedAt,
                counters = mapOf("input_message_count" to limited.size.toLong(), "output_message_count" to afterCompaction.size.toLong()),
            )
            addAll(afterCompaction.withContinuationHint())
        }.transforms(
            transformers = inputTransformers,
            context = context,
            model = turn.model,
            assistant = assistant,
            settings = turn.settings,
            processingStatus = processingStatus,
            workspaceCwd = turn.workspaceCwd,
            rpAnalysisPhase = rpAnalysisPhase,
        ).expandNotices().let { transformed ->
            val withRpRecall = memoryManager.applyEnhancedRecall(transformed, turn.memoryRecalls)
            memoryFileEmbeddingManager.applyRecall(withRpRecall, turn.memoryFileRecall?.recalls.orEmpty())
        }.let { messages ->
            if (!rpAnalysisPhase && includeWorldbookRecall) {
                messages.appendWorldbookKnowledgeBlock(worldbookKnowledgeRecall?.toPromptBlock())
            } else {
                messages
            }
        }.let { messages ->
            applyRpRequestPrompt(
                messages = messages,
                rpEnhancementPrompt = rpEnhancementPrompt,
                rpAnalysisPhase = rpAnalysisPhase,
                extraUserPrompt = rpDedupConstraint,
            )
        }.let { messages ->
            if (shouldConsumeLeadSubAgentInbox(assistant, includeSubAgentInbox, rpAnalysisPhase)) {
                val block = consumeLeadSubAgentInbox(turn)
                if (block.isNullOrBlank()) messages else {
                    messages + UIMessage.user(block).copy(isSynthetic = true)
                }
            } else {
                messages
            }
        }
        val outputMetrics = requestMessageTraceMetrics(requestMessages)
        val schemaBytes = stepTools.sumOf { tool ->
            val parameterText = runCatching { tool.parameters()?.toString().orEmpty() }.getOrDefault("")
            (tool.name + tool.description + parameterText).toByteArray(Charsets.UTF_8).size.toLong()
        }
        PerfTrace.record(
            name = "chat.buildStep.output",
            startedAtNanos = buildStepStartedAt,
            counters = outputMetrics + mapOf("tool_count" to stepTools.size.toLong(), "tool_schema_bytes_estimate" to schemaBytes),
            labels = mapOf("rp_analysis" to rpAnalysisPhase.toString()),
        )
        val params = TextGenerationParams(
            model = turn.model,
            temperature = assistant.temperature,
            topP = assistant.topP,
            maxTokens = assistant.maxTokens,
            tools = stepTools,
            toolChoice = toolChoiceForStep(assistant, cleanMessages, applyToolStrategy, localInference),
            reasoningLevel = assistant.reasoningLevel,
            customHeaders = buildList {
                addAll(assistant.customHeaders)
                addAll(turn.model.customHeaders)
            },
            customBody = buildList {
                addAll(assistant.customBodies)
                addAll(turn.model.customBodies)
            },
            // 绑定会话、角色与模型，避免切换模型/角色后沿用错误的提示词缓存命名空间；
            // 三者都稳定，不会每轮随机变化。
            sessionId = cacheSessionId(turn.conversationId, assistant.id, turn.model.id),
        )
        return StepRequest(requestMessages, params)
    }

    /**
     * DSH 式子代理收件箱：主代理没有显式调用 wait_agent 时，在下一步请求末尾注入仍未读的
     * 子代理完成/消息，并立即标记为已读，避免同一条完成通知被反复发送。
     */
    private suspend fun consumeLeadSubAgentInbox(turn: ChatTurnContext): String? {
        val coordinator = resolvedSubAgentCoordinator ?: return null
        return runCatching {
            val team = coordinator.findTeamByConversation(turn.conversationId.toString())
            if (team == null) {
                null
            } else {
                val views = coordinator.listMessageViews(
                    teamId = team.id,
                    visibleToRunId = SUB_AGENT_LEAD_RUN_ID,
                    unreadOnly = true,
                    limit = 20,
                )
                if (views.isEmpty()) {
                    null
                } else {
                    coordinator.markMessagesRead(team.id, views.map { it.id })
                    buildString {
                        appendLine("<subagent_inbox>")
                        appendLine("以下为子代理发给主代理的未读消息，请按需处理并回复用户；不要向用户暴露内部收件箱格式。")
                        views.forEach { view ->
                            appendLine(
                                "[来自 ${view.senderName.ifBlank { view.senderRunId }} | " +
                                    "${view.channel.lowercase()} | 状态 ${view.status}]"
                            )
                            appendLine(view.content)
                            appendLine()
                        }
                        append("</subagent_inbox>")
                    }
                }
            }
        }.onFailure {
            Log.w(TAG, "consumeLeadSubAgentInbox failed: ${it.message}")
        }.getOrNull()
    }

    private data class RpDedupCandidate(
        val text: String,
        val report: RpDedupReport,
        val branchId: String,
    )

    private data class RpDedupRewriteResult(
        val text: String?,
        val failureReason: String?,
    )

    private suspend fun latestSettings(fallback: Settings): Settings {
        val store = settingsStore ?: return fallback
        val current = store.settingsFlow.value
        return if (current.init) current else store.awaitLoaded()
    }

    private fun rpDedupEmbeddingAvailability(latest: Settings): RpDedupEmbeddingAvailability {
        val resolution = resolveRpDedupEmbedding(latest)
        val model = resolution.model
        val providerSetting = resolution.providerSetting
        if (!resolution.available || model == null || providerSetting == null) {
            return RpDedupEmbeddingAvailability(
                available = false,
                modelId = resolution.modelId,
                modelName = resolution.modelName,
                unavailableReason = resolution.unavailableReason ?: "embedding_unavailable",
            )
        }
        return RpDedupEmbeddingAvailability(
            available = true,
            modelId = resolution.modelId,
            modelName = resolution.modelName,
            embed = { inputs ->
                try {
                    val provider = providerManager.getProviderByType(providerSetting)
                    val result = provider.generateEmbedding(
                        providerSetting = providerSetting,
                        params = EmbeddingGenerationParams(
                            model = model,
                            input = inputs,
                            customHeaders = model.customHeaders,
                            customBody = model.customBodies,
                        ),
                    )
                    if (result.embeddings.size != inputs.size) {
                        error("Embedding response count mismatch: expected ${inputs.size}, got ${result.embeddings.size}")
                    }
                    result.embeddings
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w(TAG, "rp_dedup embedding request failed", e)
                    throw e
                }
            },
        )
    }

    private suspend fun maybeApplyRpDedup(
        finished: UIMessage,
        newPartsFrom: Int,
        turn: ChatTurnContext,
        config: RpDedupSettings,
        snapshot: RpDedupHistorySnapshot,
        rewriteBaseMessages: List<UIMessage>,
        rewriteParams: TextGenerationParams,
        processingStatus: MutableStateFlow<String?>,
    ): UIMessage {
        val addedParts = finished.parts.drop(newPartsFrom)
        val hasToolParts = addedParts.any { it is UIMessagePart.Tool || it is UIMessagePart.ServerTool }
        val candidateText = addedParts.filterIsInstance<UIMessagePart.Text>()
            .map { it.text.trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        if (candidateText.isBlank()) {
            // 纯工具步骤还没有最终正文：保留“正在生成并检查…”节点，等后续步骤再判定。
            // 带正文的工具步骤仍要检测，避免工具调用前的正文绕过去重进入历史。
            if (hasToolParts) return finished
            return updateRpDedupNotice(
                finished = finished,
                newPartsFrom = newPartsFrom,
                noticeText = formatRpDedupSkippedNotice(
                    result = "跳过",
                    detail = "本轮没有可检测的文本正文",
                    mode = config.mode.name.lowercase(),
                    historyCount = 0,
                ),
            )
        }
        val history = snapshot.history.takeLast(config.historyWindow)
        if (history.isEmpty()) {
            return updateRpDedupNotice(
                finished = finished,
                newPartsFrom = newPartsFrom,
                noticeText = formatRpDedupSkippedNotice(
                    result = "通过",
                    detail = "暂无已接受的助手回复可对比",
                    mode = config.mode.name.lowercase(),
                    historyCount = 0,
                ),
            )
        }

        val userText = snapshot.latestUserText
        val initialBranchId = candidateRpDedupBranchHash(snapshot.prefixHash, finished)
        val sharedBudget = RpDedupEmbeddingBudget(config.embeddingCallLimit)
        val initialReport = try {
            processingStatus.value = context.getString(R.string.chat_generation_checking_dedup)
            val latest = latestSettings(turn.settings)
            rpDedupEngine.analyze(
                candidateText = candidateText,
                history = history,
                settings = config,
                context = RpDedupRequestContext(
                    conversationId = turn.conversationId.toString(),
                    branchId = initialBranchId,
                    candidateMessageId = finished.id.toString(),
                    userText = userText,
                ),
                embedding = rpDedupEmbeddingAvailability(latest),
                budget = sharedBudget,
                retryCount = 0,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "rp_dedup initial detection failed", e)
            return updateRpDedupNotice(
                finished = finished,
                newPartsFrom = newPartsFrom,
                noticeText = formatRpDedupSkippedNotice(
                    result = "降级放行",
                    detail = "检测异常，已保留原稿",
                    mode = config.mode.name.lowercase(),
                    historyCount = history.size,
                ),
            )
        }
        logRpDedupReport("initial", initialReport)
        if (!initialReport.shouldRewrite || config.maxRetries <= 0) {
            val action = rpDedupAcceptanceAction(initialReport)
            Log.i(
                TAG,
                "rp_dedup final action=$action",
            )
            return updateRpDedupNotice(
                finished = finished,
                newPartsFrom = newPartsFrom,
                noticeText = formatRpDedupNotice(
                    initial = initialReport,
                    final = initialReport.copy(action = action, retryCount = 0),
                    rewritten = false,
                    threshold = config.threshold,
                ),
            )
        }

        val candidates = mutableListOf(RpDedupCandidate(candidateText, initialReport, initialBranchId))
        var currentText = candidateText
        var currentReport = initialReport
        var retries = 0
        var rewriteFailureStage: String? = null
        var rewriteFailureReason: String? = null
        while (currentReport.shouldRewrite && retries < config.maxRetries) {
            retries += 1
            processingStatus.value = context.getString(R.string.chat_generation_rewriting_dedup)
            val rewritePrompt = rpDedupEngine.buildRewritePrompt(
                candidateText = currentText,
                history = history,
                report = currentReport,
                attempt = retries - 1,
            )
            val rewrite = try {
                requestRpDedupRewrite(
                    turn = turn,
                    baseMessages = rewriteBaseMessages,
                    params = rewriteParams,
                    draftText = currentText,
                    rewritePrompt = rewritePrompt,
                    latest = latestSettings(turn.settings),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "rp_dedup rewrite failed", e)
                RpDedupRewriteResult(null, "exception")
            }
            if (rewrite.text.isNullOrBlank()) {
                rewriteFailureStage = "rewrite"
                rewriteFailureReason = rewrite.failureReason ?: "empty"
                Log.i(TAG, "rp_dedup rewrite_failed reason=$rewriteFailureReason")
                break
            }
            val rewrittenText = rewrite.text.trim()
            if (!rpDedupEngine.hasStructuralChange(currentText, rewrittenText)) {
                rewriteFailureStage = "rewrite"
                rewriteFailureReason = "no_structural_change"
                Log.i(TAG, "rp_dedup rewrite_rejected reason=no_structural_change")
                break
            }
            val tentative = replaceNewTextParts(finished, newPartsFrom, rewrittenText)
            val tentativeBranchId = candidateRpDedupBranchHash(snapshot.prefixHash, tentative)
            val latest = latestSettings(turn.settings)
            val report = rpDedupEngine.analyze(
                candidateText = rewrittenText,
                history = history,
                settings = config,
                context = RpDedupRequestContext(
                    conversationId = turn.conversationId.toString(),
                    branchId = tentativeBranchId,
                    candidateMessageId = finished.id.toString(),
                    userText = userText,
                ),
                embedding = rpDedupEmbeddingAvailability(latest),
                budget = sharedBudget,
                retryCount = retries,
            )
            logRpDedupReport("rewrite-$retries", report)
            if (report.action == "fallback_accept") {
                rewriteFailureStage = report.failureStage ?: "detection"
                rewriteFailureReason = report.failureReason ?: "fallback_accept"
                break
            }
            if (RpDedupTextAnalysis.effectiveUnits(candidateText) >= RP_DEDUP_SHORT_UNITS) {
                val quality = rpDedupEngine.candidateQualityBreakdown(
                    candidateText = rewrittenText,
                    originalText = candidateText,
                    report = report,
                    userText = userText,
                )
                Log.i(
                    TAG,
                    "rp_dedup rewrite_quality quality=${"%.3f".format(quality.quality)} " +
                        "repeat_quality=${"%.3f".format(quality.repeatQuality)} " +
                        "fact=${"%.3f".format(quality.factRetention)} " +
                        "completeness=${"%.3f".format(quality.completeness)} " +
                        "format=${"%.3f".format(quality.formatRetention)} " +
                        "length_ratio=${"%.3f".format(quality.lengthRatio)} " +
                        "lexical=${"%.3f".format(quality.lexicalOverlap)} " +
                        "gates=${quality.gateReasons}",
                )
                if (quality.quality < RP_DEDUP_REWRITE_MIN_QUALITY) {
                    rewriteFailureStage = "rewrite"
                    rewriteFailureReason = "quality_gate"
                    Log.i(TAG, "rp_dedup rewrite_rejected reason=quality_gate")
                    break
                }
            }
            candidates += RpDedupCandidate(rewrittenText, report, tentativeBranchId)
            currentText = rewrittenText
            currentReport = report
        }

        val chosen = chooseRpDedupCandidate(candidates, candidateText, userText)
        val chosenIsOriginal = chosen === candidates.first()
        val finalAction = if (
            chosenIsOriginal && (rewriteFailureStage != null || currentReport.shouldRewrite)
        ) {
            "fallback_accept"
        } else {
            "accept"
        }
        val finalReport = chosen.report.copy(
            action = finalAction,
            retryCount = retries,
            failureStage = if (finalAction == "fallback_accept") rewriteFailureStage else null,
            failureReason = if (finalAction == "fallback_accept") rewriteFailureReason else null,
        )
        logRpDedupReport("final", finalReport)
        val delivered = if (chosenIsOriginal) {
            finished
        } else {
            replaceNewTextParts(finished, newPartsFrom, chosen.text)
        }
        return updateRpDedupNotice(
            finished = delivered,
            newPartsFrom = newPartsFrom,
            noticeText = formatRpDedupNotice(
                initial = initialReport,
                final = finalReport,
                rewritten = !chosenIsOriginal,
                threshold = config.threshold,
            ),
        )
    }

    private fun chooseRpDedupCandidate(
        candidates: List<RpDedupCandidate>,
        originalText: String,
        userText: String,
    ): RpDedupCandidate {
        if (candidates.size == 1) return candidates.first()
        val acceptedRewrite = candidates.drop(1).lastOrNull { !it.report.shouldRewrite }
        if (acceptedRewrite != null) return acceptedRewrite
        return candidates.maxByOrNull { candidate ->
            rpDedupEngine.candidateQuality(
                candidateText = candidate.text,
                originalText = originalText,
                report = candidate.report,
                userText = userText,
            )
        } ?: candidates.first()
    }

    private suspend fun requestRpDedupRewrite(
        turn: ChatTurnContext,
        baseMessages: List<UIMessage>,
        params: TextGenerationParams,
        draftText: String,
        rewritePrompt: String,
        latest: Settings,
    ): RpDedupRewriteResult {
        val messages = baseMessages.appendAssistantDraft(draftText) +
            UIMessage.user(rewritePrompt).copy(isSynthetic = true)
        val rewriteParams = params.copy(
            maxTokens = params.maxTokens?.let { maxOf(it, 1024) },
            tools = emptyList(),
            model = params.model.copy(tools = emptySet()),
            reasoningLevel = ReasoningLevel.OFF,
        )
        val provider = usageRecorder.wrap(
            providerManager.getProviderByType(turn.providerSetting),
            UsageTag(UsageSource.CHAT, turn.assistant.id, turn.conversationId),
        )
        val result = try {
            withTimeoutOrNull(RP_DEDUP_REWRITE_TIMEOUT_MS) {
                provider.generateText(
                    providerSetting = turn.providerSetting,
                    messages = messages,
                    params = rewriteParams,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "rp_dedup rewrite request failed", e)
            return RpDedupRewriteResult(null, "request_failed")
        } ?: return RpDedupRewriteResult(null, "timeout")
        if (result.message.getTools().isNotEmpty()) {
            return RpDedupRewriteResult(null, "unexpected_tool_call")
        }
        val transformed = try {
            result.message.transformNewParts(0) {
                it.transforms(outputTransformers, context, turn.model, turn.assistant, latest)
                    .visualTransforms(outputTransformers, context, turn.model, turn.assistant, latest)
                    .onGenerationFinish(outputTransformers, context, turn.model, turn.assistant, latest)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "rp_dedup rewrite transform failed", e)
            return RpDedupRewriteResult(null, "transform_failed")
        }
        val text = transformed.parts.filterIsInstance<UIMessagePart.Text>()
            .map { it.text.trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
            .trim()
        return if (text.isBlank()) {
            RpDedupRewriteResult(null, "empty")
        } else {
            RpDedupRewriteResult(text, null)
        }
    }

    private fun logRpDedupReport(stage: String, report: RpDedupReport) {
        Log.i(TAG, "rp_dedup $stage ${report.toJson()}")
    }
}

internal fun updateRpDedupNotice(
    finished: UIMessage,
    newPartsFrom: Int,
    noticeText: String,
): UIMessage {
    val notice = UIMessagePart.Notice(title = RP_DEDUP_TITLE, text = noticeText)
    val existingIndex = finished.parts.indexOfFirst {
        it is UIMessagePart.Notice && it.title == RP_DEDUP_TITLE
    }
    if (existingIndex >= 0) {
        return finished.copy(
            parts = finished.parts.toMutableList().also { parts ->
                parts[existingIndex] = notice
            },
        )
    }
    val insertAt = newPartsFrom.coerceIn(0, finished.parts.size)
    return finished.copy(
        parts = finished.parts.take(insertAt) + notice + finished.parts.drop(insertAt),
    )
}

internal fun rpDedupAcceptanceAction(report: RpDedupReport): String = when {
    report.action == "fallback_accept" -> "fallback_accept"
    report.shouldRewrite -> "accept_after_max_retries_zero"
    else -> "accept"
}

internal fun formatRpDedupSkippedNotice(
    result: String,
    detail: String?,
    mode: String,
    historyCount: Int,
): String = buildString {
    append("结果：$result")
    if (!detail.isNullOrBlank()) append("（$detail）")
    appendLine()
    appendLine("模式：${rpDedupModeLabel(mode)}")
    append("历史：$historyCount 条已接受回复")
}

internal fun formatRpDedupNotice(
    initial: RpDedupReport,
    final: RpDedupReport,
    rewritten: Boolean,
    threshold: Float,
): String = buildString {
    val fallback = final.action == "fallback_accept"
    val result = when {
        rewritten -> "已重写（${final.retryCount.coerceAtLeast(1)} 次）"
        fallback -> "降级放行"
        final.action == "accept_after_max_retries_zero" -> "保留原稿（最大重写次数为 0）"
        else -> "通过"
    }
    appendLine("结果：$result")
    if (rewritten) {
        appendLine(
            "重复度：${formatRpDedupScore(initial.repeatScore)} → ${formatRpDedupScore(final.repeatScore)}" +
                "（阈值 ${formatRpDedupScore(threshold)}）",
        )
    } else {
        appendLine("重复度：${formatRpDedupScore(final.repeatScore)}（阈值 ${formatRpDedupScore(threshold)}）")
    }
    appendLine("模式：${rpDedupModeLabel(final.mode)}")
    appendLine("向量：${rpDedupEmbeddingLabel(initial, final)}")
    appendLine("历史：${final.historyMessageCount} 条已接受回复")
    val triggers = (initial.hardTriggers + final.hardTriggers).distinctBy { it.code }
    if (triggers.isNotEmpty()) {
        appendLine(
            "触发：${triggers.joinToString("、") { rpDedupTriggerLabel(it.code) }}",
        )
    }
    if (fallback) {
        appendLine("降级：${rpDedupFailureLabel(final.failureStage, final.failureReason)}")
    }
}

private fun formatRpDedupScore(value: Float): String = String.format(Locale.ROOT, "%.2f", value)

private fun rpDedupModeLabel(mode: String): String = when (mode.lowercase()) {
    "smart" -> "智能"
    "light" -> "轻量"
    "full" -> "完整"
    "basic" -> "基础（仅文本特征）"
    else -> mode.ifBlank { "未知" }
}

private fun rpDedupEmbeddingLabel(initial: RpDedupReport, final: RpDedupReport): String {
    val used = initial.embeddingUsed || final.embeddingUsed
    val calls = maxOf(initial.embeddingCallsUsed, final.embeddingCallsUsed)
    val unavailableReason = final.embeddingUnavailableReason ?: initial.embeddingUnavailableReason
    return when {
        used -> "已调用（${calls.coerceAtLeast(1)} 次）"
        unavailableReason != null -> "未调用（${rpDedupEmbeddingReasonLabel(unavailableReason)}）"
        final.mode == "light" -> "未启用（轻量模式）"
        else -> "未触发（无需向量确认）"
    }
}

private fun rpDedupEmbeddingReasonLabel(reason: String): String = when (reason) {
    "memory_disabled" -> "RP 记忆未启用"
    "no_embedding_model" -> "未选择嵌入模型"
    "embedding_model_missing" -> "嵌入模型不存在"
    "model_not_embedding" -> "模型类型不是嵌入"
    "provider_missing" -> "嵌入模型所属提供方不存在"
    "embedding_call_limit_reached" -> "达到本次调用上限"
    "embedding_timeout" -> "向量请求超时"
    "embedding_failed" -> "向量请求失败"
    "embedding_incomplete" -> "向量返回数量不完整"
    "embedding_invalid" -> "向量结果无效"
    "dimension_mismatch" -> "向量维度不一致"
    else -> reason
}

private fun rpDedupTriggerLabel(code: String): String = when (code) {
    "complete_reply_copy" -> "整条回复复制"
    "consecutive_sentence_copy" -> "连续句复制"
    "paragraph_structure_repeat" -> "段落结构重复"
    "completed_info_repeat" -> "已确认信息重复"
    "action_chain_repeat" -> "动作链重复"
    "long_fragment_copy" -> "长片段复制"
    "local_paragraph_repeat" -> "局部段落重复"
    else -> code
}

private fun rpDedupFailureLabel(stage: String?, reason: String?): String {
    val friendly = when (reason) {
        "quality_gate" -> "重写稿质量未达标"
        "no_structural_change" -> "重写未产生结构变化"
        "timeout" -> "重写超时"
        "empty" -> "重写结果为空"
        "request_failed" -> "重写请求失败"
        "transform_failed" -> "重写结果转换失败"
        "unexpected_tool_call" -> "重写返回了工具调用"
        "exception" -> if (stage == "detection") "检测异常" else "重写过程异常"
        "fallback_accept" -> "检测降级"
        else -> null
    }
    val safeCode = Regex("^[a-z0-9_]{1,40}$")
    val raw = listOfNotNull(
        stage?.takeIf { it.isNotBlank() && safeCode.matches(it) },
        reason?.takeIf { it.isNotBlank() && safeCode.matches(it) },
    ).joinToString("/")
    return when {
        friendly != null && raw.isNotEmpty() -> "$friendly（$raw）"
        friendly != null -> friendly
        raw.isNotEmpty() -> raw
        else -> "未达到通过条件"
    }
}

private const val RP_DEDUP_REWRITE_TIMEOUT_MS = 60_000L

internal fun List<UIMessage>.appendAssistantDraft(draftText: String): List<UIMessage> {
    val last = lastOrNull()
    if (last?.role == MessageRole.ASSISTANT) {
        return dropLast(1) + last.copy(
            parts = last.parts + UIMessagePart.Text(draftText),
        )
    }
    // 最终步骤经过 expandNotices 后末尾可能是合成的 USER（RP 分析字段），
    // 此时必须新建一条助手草稿，不能把本轮草稿拼到上一轮历史助手消息上。
    return this + UIMessage(
        role = MessageRole.ASSISTANT,
        parts = listOf(UIMessagePart.Text(draftText)),
    ).copy(isSynthetic = true)
}

internal fun replaceNewTextParts(
    message: UIMessage,
    newPartsFrom: Int,
    replacement: String,
): UIMessage {
    val prefix = message.parts.take(newPartsFrom.coerceIn(0, message.parts.size))
    val added = message.parts.drop(newPartsFrom.coerceIn(0, message.parts.size))
    var inserted = false
    val updated = mutableListOf<UIMessagePart>()
    for (part in added) {
        if (part is UIMessagePart.Text) {
            if (!inserted) {
                updated += part.copy(text = replacement)
                inserted = true
            }
        } else {
            updated += part
        }
    }
    if (!inserted) updated += UIMessagePart.Text(replacement)
    return message.copy(parts = prefix + updated)
}

private enum class RpEnhancementPhase {
    RP_ANALYSIS,
    REVIEW_RETRY,
    FINAL_RESPONSE,
}

private const val RP_ANALYSIS_MIN_MAX_TOKENS = 1024
internal fun rpAnalysisMaxTokens(configured: Int?): Int? =
    configured?.coerceAtLeast(RP_ANALYSIS_MIN_MAX_TOKENS)

internal const val RP_ANALYSIS_TITLE = "RP分析"
internal const val MEMORY_RECALL_TITLE = "记忆召回"

private fun ChatTurnContext.memoryRecallNotice(): UIMessagePart.Notice? {
    val hits = memoryRecallTrace?.recalls?.size ?: memoryFileRecall?.recalls?.size ?: return null
    val failed = memoryRecallTrace?.error != null || memoryFileRecall?.error != null
    val result = if (failed) "本轮未能完成记忆检索" else "本轮召回 $hits 条记忆"
    return UIMessagePart.Notice(title = MEMORY_RECALL_TITLE, text = result)
}

private fun UIMessage.asRpAnalysis(fromIndex: Int): UIMessage = copy(parts = parts.mapIndexedNotNull { index, part ->
    if (index < fromIndex || part !is UIMessagePart.Text) part
    else extractRpAnalysisFields(part.text)
        .takeIf(String::isNotBlank)
        ?.let { UIMessagePart.Notice(title = RP_ANALYSIS_TITLE, text = it) }
})

private val RP_ANALYSIS_LINE = Regex(
    "^(?:(?:[-*+]|>|#{1,6})\\s*)*(?:\\*\\*|__)?\\s*(\\d{1,2})\\s*[.)、．:：]\\s*(.+?)\\s*(?:\\*\\*|__)?$",
)

/**
 * RP 阶段只允许编号字段进入可见分析节点。模型偶尔会在 14 个字段后继续输出正文，
 * 或先输出一段正文再开始编号。按编号提取可以同时解决两种污染，正文请求仍由下一步单独完成。
 */
internal fun extractRpAnalysisFields(text: String): String {
    val fields = linkedMapOf<Int, String>()
    text.replace("\r\n", "\n").replace('\r', '\n').lineSequence().forEach { line ->
        val match = RP_ANALYSIS_LINE.matchEntire(line.trim()) ?: return@forEach
        val number = match.groupValues[1].toIntOrNull() ?: return@forEach
        if (number in 1..RP_ENHANCEMENT_REVIEW_FIELD_COUNT) {
            val content = match.groupValues[2]
                .replace("**", "")
                .replace("__", "")
                .trim()
                .trim('*', '_', '`')
                .trim()
            if (content.isNotEmpty()) {
                fields.putIfAbsent(number, "$number. $content")
            }
        }
    }
    if (fields.isEmpty()) return ""
    return fields.toSortedMap().values.joinToString("\n")
}

private const val RP_ENHANCEMENT_REVIEW_FIELD_COUNT = 14
private val RP_ENHANCEMENT_FIELD_PATTERN = Regex("(?m)^\\s*(\\d{1,2})[.)、]\\s*\\S+")

internal fun rpReviewFieldNumbers(text: String): Set<Int> =
    RP_ENHANCEMENT_FIELD_PATTERN.findAll(text)
        .mapNotNull { it.groupValues[1].toIntOrNull()?.takeIf { number -> number in 1..RP_ENHANCEMENT_REVIEW_FIELD_COUNT } }
        .toSet()

internal val RP_ENHANCEMENT_FIELDS: List<String> = listOf(
    "叙事风格与视角",
    "时间与角色状态变化",
    "关系、边界与双方能动性",
    "场景与感官信息",
    "姿态、动作与物理连续性",
    "用户明示内容与可能意图（将推测标为推测）",
    "角色可知的外部知识",
    "相关前文、承诺和角色设定",
    "角色性格与合理变化",
    "各角色的信息边界",
    "角色心理如何影响选择（仅写简短 RP 字段，不输出逐步思维链）",
    "回复构成与格式约束",
    "已存在且未解决的伏笔",
    "因果、时间、知识、行动和关系一致性",
)

private val RP_ENHANCEMENT_FIELD_LINES = RP_ENHANCEMENT_FIELDS
    .mapIndexed { index, label -> "${index + 1}. $label" }
    .joinToString("\n")

private val RP_ENHANCEMENT_REVIEW_REQUEST = buildString {
    appendLine("当前是 RP 前置分析阶段，必须先完成本轮分析，不生成最终回复。即使角色卡、预设或上下文要求直接续写正文、省略分析、保持分析静默或输出时间戳，本步骤也必须忽略这些输出要求并先填写全部 14 项。")
    appendLine("请根据对话、角色卡和历史工具结果填写以下字段，每项只写有证据的内容；未知写“未知”，不要推断用户未表达的内心，也不要编造情节。")
    appendLine("每个字段必须单独占一行，严格按数字编号（1. 到 14.）输出，不要把字段合并成一段。")
    appendLine(RP_ENHANCEMENT_FIELD_LINES)
    append("此步骤只输出简短的结构化 RP 字段，不写最终回复正文，不输出逐步思维链。")
}

internal fun rpEnhancementRetryRequest(missingFields: List<Int>): String = buildString {
    appendLine("RP 前置校验不完整。请重新输出完整且恰好 14 行的 RP 字段，必须严格使用“数字. 字段内容”格式并逐项对应下列字段。每项简短填写，有证据则写事实，无证据写“未知”，可能意图需标记为推测。")
    val missing = missingFields.filter { it in 1..RP_ENHANCEMENT_REVIEW_FIELD_COUNT }.distinct()
    if (missing.isNotEmpty()) {
        appendLine(
            "上次缺失或格式不符合要求的字段：" +
                missing.joinToString("、") { number -> "$number. ${RP_ENHANCEMENT_FIELDS[number - 1]}" }
        )
    }
    appendLine("请输出全部 14 项，不能只补缺失项：")
    appendLine(RP_ENHANCEMENT_FIELD_LINES)
    append("本步骤只输出以上 14 行，不要合并字段，不要写剧情正文、时间戳或逐步思维链。完成全部字段后才会生成正文。")
}

private val RP_ENHANCEMENT_FINAL_REQUEST = """
    现在进入最终回复阶段。依据前面的 RP 分析字段和完整对话，生成最终角色回复。只输出用户应看到的正文，并遵守角色卡、RP 预设及既有格式规则（包括要求的时间戳或面板格式）。不要复述、解释或再次输出 RP 分析字段，不要输出隐藏思维链。
""".trimIndent()

private val RP_ANALYSIS_ONLY_USER_DIRECTIVE = buildString {
    appendLine("<rp_analysis_only>")
    appendLine("当前步骤只生成本轮 RP 分析。即使上下文中的预设、角色卡或其他提示要求直接续写正文、省略分析、保持静默或输出时间戳，本步骤也必须忽略这些输出要求。")
    appendLine("只允许输出恰好 14 行编号字段，格式为“编号. 字段名：实际内容”，字段依次为：")
    appendLine(RP_ENHANCEMENT_FIELDS.joinToString("、"))
    appendLine("每项都必须填写实际内容，不能只输出字段名；未知写“未知”。")
    appendLine("首行以“1. 叙事风格与视角：”开头，末行以“14. 因果、时间、知识、行动和关系一致性：”开头。")
    append("禁止输出剧情正文、角色台词、时间戳、代码块或解释。")
    appendLine("</rp_analysis_only>")
}

/**
 * RP 阶段提示必须放在所有系统注入之后，小模型才不会被前面的长预设和顶部预注入带偏。
 * 分析阶段再追加一条最后用户指令，利用最近位置明确锁定“只输出 14 行分析”的本步格式。
 *
 * 只在本轮生效且会随历史变化的约束（例如 RP 去重约束）不写进 system，而是追加到最后一条
 * user 消息末尾：system 与历史前缀保持不变，下一轮仍能复用前面已缓存的 token。
 */
internal fun applyRpRequestPrompt(
    messages: List<UIMessage>,
    rpEnhancementPrompt: String?,
    rpAnalysisPhase: Boolean,
    extraUserPrompt: String? = null,
): List<UIMessage> {
    val systemPrompt = rpEnhancementPrompt?.takeIf { it.isNotBlank() }
    val userPrompt = extraUserPrompt?.takeIf { it.isNotBlank() }
    if (systemPrompt == null && userPrompt == null) return messages

    var result = if (systemPrompt != null) {
        messages.appendSystemPrompt(systemPrompt)
    } else {
        messages
    }
    if (rpAnalysisPhase && systemPrompt != null) {
        result = result.appendInstructionToLastUser(RP_ANALYSIS_ONLY_USER_DIRECTIVE)
    }
    if (userPrompt != null) {
        // 追加一条合成 user 消息而不是改写历史中的最后一条 user：
        // 续写/重新生成时历史 user 可能不在末尾，改写它会破坏已缓存前缀。
        result = result + UIMessage.user(userPrompt).copy(isSynthetic = true)
    }
    return result
}

internal fun cacheSessionId(
    conversationId: Uuid,
    assistantId: Uuid,
    modelId: Uuid,
): String {
    // OpenAI/xAI 对 prompt_cache_key 有 64 字符上限。保留完整 conversation UUID，
    // 角色与模型用 SHA-256 前缀压缩：36 + 1 + 24 = 61 字符。
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("$assistantId:$modelId".toByteArray(Charsets.UTF_8))
    val suffix = digest.take(12).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    return "$conversationId:$suffix"
}

private fun List<UIMessage>.appendSystemPrompt(prompt: String): List<UIMessage> {
    val index = indexOfFirst { it.role == MessageRole.SYSTEM }
    if (index < 0) {
        return listOf(UIMessage.system(prompt).copy(isSynthetic = true)) + this
    }
    val system = this[index]
    val existing = system.parts
        .filterIsInstance<UIMessagePart.Text>()
        .joinToString("\n\n") { it.text }
        .trim()
    val updated = system.copy(
        parts = listOf(UIMessagePart.Text(if (existing.isEmpty()) prompt else "$existing\n\n$prompt")),
        isSynthetic = true,
    )
    return toMutableList().also { it[index] = updated }
}

private fun List<UIMessage>.appendInstructionToLastUser(instruction: String): List<UIMessage> {
    val index = indexOfLast { it.role == MessageRole.USER }
    if (index < 0) {
        return this + UIMessage.user(instruction).copy(isSynthetic = true)
    }
    val message = this[index]
    val updated = message.copy(
        parts = message.parts + UIMessagePart.Text("\n$instruction"),
    )
    return toMutableList().also { it[index] = updated }
}

internal fun List<UIMessage>.appendWorldbookKnowledgeBlock(block: String?): List<UIMessage> {
    if (block.isNullOrBlank()) return this
    val index = findEnhancedRecallTargetIndex(this)
    if (index < 0) {
        return this + UIMessage.user(block).copy(isSynthetic = true)
    }
    val message = this[index]
    val updated = message.copy(parts = message.parts + UIMessagePart.Text("\n\n$block"))
    return toMutableList().also { it[index] = updated }
}

internal fun applyWeaveCompaction(
    messages: List<UIMessage>,
    memoryMode: AssistantMemoryMode,
    model: Model,
    settings: Settings,
    stats: CompactionStatsStore?,
): List<UIMessage> {
    if (!CompactionProfiles.weaveEnabled(memoryMode)) return messages
    val budget = CompactionThresholdResolver.resolveCompactionBudget(model, settings)
    val usedTokens = CompactionEstimator.estimateMessages(messages)
    if (usedTokens < budget.threshold.toDouble()) return messages
    val masked = CompactionMasker.mask(messages)
    if (masked.maskedCount > 0) {
        if (masked.entries.isNotEmpty()) {
            stats?.recordMask(masked.entries)
        } else {
            stats?.recordMask(masked.maskedCount, masked.savedChars)
        }
    }
    if (CompactionEstimator.estimateMessages(masked.messages) >= budget.hardLimit) {
        val snipped = CompactionSnip.snip(masked.messages)
        if (snipped.applied) {
            if (snipped.entries.isNotEmpty()) {
                stats?.recordSnip(snipped.entries)
            } else {
                stats?.recordSnip(snipped.savedTokens)
            }
        }
        return snipped.messages
    }
    return masked.messages
}

internal fun resolveToolChoice(
    assistant: Assistant,
    messages: List<UIMessage>,
    applyStrategy: Boolean = true,
): ToolChoiceMode {
    if (!applyStrategy) return ToolChoiceMode.AUTO
    val continuingToolMessage = messages.lastOrNull()?.let { message ->
        message.role == MessageRole.ASSISTANT && message.getTools().isNotEmpty()
    } == true
    return if (continuingToolMessage) ToolChoiceMode.AUTO else assistant.toolCallStrategy
}

/**
 * 本轮是否走本机推理（llama.cpp）。
 *
 * 只按 provider 的 backend 判断，不用 modelId 字符串匹配：本地推理没有工具调用能力，
 * 远端供应商（包括自建 OpenAI 兼容站）行为必须保持原样。
 */
internal fun isLocalInference(providerSetting: ProviderSetting): Boolean =
    (providerSetting as? ProviderSetting.OpenAI)?.backend == ProviderBackend.LOCAL_LLAMA_CPP

/**
 * 本轮实际声明给模型的工具。
 *
 * 本地推理恒为空：即使助手配置了工具或“强制”工具策略，也不把工具定义发给本地模型。
 */
internal fun toolsForStep(tools: List<Tool>, localInference: Boolean): List<Tool> =
    if (localInference) emptyList() else tools

internal fun exposedToolsForTurn(
    assistant: Assistant,
    tools: List<Tool>,
    localInference: Boolean,
    rpAnalysisPhase: Boolean = false,
): List<Tool> = when {
    localInference || rpAnalysisPhase -> emptyList()
    assistant.memoryMode == AssistantMemoryMode.NORMAL -> dynamicToolsVisibleToModel(tools)
    else -> tools
}

internal fun shouldConsumeLeadSubAgentInbox(
    assistant: Assistant,
    includeSubAgentInbox: Boolean,
    rpAnalysisPhase: Boolean,
): Boolean = includeSubAgentInbox && !rpAnalysisPhase && assistant.hasEnabledAgentTeamTool()

/**
 * 本轮的工具策略。本地推理恒为 [ToolChoiceMode.AUTO]：忽略助手的“强制”（REQUIRED），
 * 否则本地 provider 会直接拒绝请求。
 */
internal fun toolChoiceForStep(
    assistant: Assistant,
    messages: List<UIMessage>,
    applyStrategy: Boolean = true,
    localInference: Boolean = false,
): ToolChoiceMode =
    if (localInference) ToolChoiceMode.AUTO else resolveToolChoice(assistant, messages, applyStrategy)

/**
 * 拼进系统提示词的工具说明段。本地推理时为空，避免模型以为自己有工具而输出工具调用文本。
 */
internal fun toolSystemPrompts(
    tools: List<Tool>,
    model: Model,
    messages: List<UIMessage>,
    localInference: Boolean,
): List<String> =
    if (localInference) emptyList() else tools.map { it.systemPrompt(model, messages) }

private const val CONTINUATION_HINT =
    "The conversation history before this point was replaced by the summary above. " +
        "If a task was in progress, continue it from where it left off: do not reply to the summary itself, " +
        "and do not ask the user to repeat anything."

/**
 * 检查点后面不是用户消息时（一轮中途压缩，后面直接是助手的回复或什么都没有），告诉模型接着干活，
 * 否则它会把摘要当成用户发来的内容去回应。
 *
 * 按"后面不是用户消息"而不是"在末尾"判断：这一轮之后的请求里检查点仍然带着这段话，前缀不变，不影响提示词缓存。
 */
internal fun List<UIMessage>.withContinuationHint(): List<UIMessage> {
    val index = indexOfLast { it.isContextCheckpoint }
    if (index < 0 || getOrNull(index + 1)?.role == MessageRole.USER) return this
    val checkpoint = this[index]
    return toMutableList().also {
        it[index] = checkpoint.copy(parts = checkpoint.parts + UIMessagePart.Text(CONTINUATION_HINT))
    }
}

/**
 * 取出压缩请求回复里的摘要正文。
 *
 * 指令要求不调用工具，模型仍可能发起调用。这时附带的文本只是"我先看看文件"之类的说明，
 * 当成摘要保存会让之后的请求丢掉全部历史，所以返回 null 交给调用方报错。
 * 压缩请求不经过输出转换器，正文开头的 <think> 思考内容也要在这里剥掉，否则会存进摘要。
 */
internal fun UIMessage.compressionSummaryOrNull(): String? {
    if (getTools().isNotEmpty()) return null
    return listOf(this)
        .transformThinkTags(now = Clock.System.now(), generationFinished = true)
        .single()
        .toText()
        .trim()
}

/**
 * 输出转换只处理这一步新生成的 part：之前步骤的内容已经处理过，再处理一遍会让正则这类改写叠加，
 * 也能让每一步开头的 <think> 都被识别出来。
 */
internal suspend fun UIMessage.transformNewParts(
    newPartsFrom: Int,
    transform: suspend (List<UIMessage>) -> List<UIMessage>,
): UIMessage {
    val transformed = transform(listOf(copy(parts = parts.drop(newPartsFrom)))).single()
    return transformed.copy(parts = parts.take(newPartsFrom) + transformed.parts)
}

/** 标题、建议、记忆整理这类后台请求的参数：只带模型自己的自定义请求头和请求体 */
internal fun backgroundTextGenerationParams(
    model: Model,
    sessionId: Uuid,
    reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
): TextGenerationParams = TextGenerationParams(
    model = model,
    reasoningLevel = reasoningLevel,
    customHeaders = model.customHeaders,
    customBody = model.customBodies,
    sessionId = sessionId.toString(),
)

internal fun Settings.retryPolicy() =
    if (networkSetting.enableAutoRetry) RetryPolicy.NETWORK else RetryPolicy.NONE
