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
import me.rerere.ai.provider.GeminiAntiTruncationProvider
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.OutputReplyTool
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
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.RpMemoryEntry
import me.rerere.rikkahub.data.model.RpMemoryMode
import me.rerere.rikkahub.data.model.RpMemoryRecall
import me.rerere.rikkahub.data.model.RpMemoryRecallTrace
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
                    if (latestUserText.isNotBlank() && boundBooks.isNotEmpty()) {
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
        )
        val memoryEntries = recallResults.memoryEntries
        val memoryFiles = recallResults.memoryFiles
        val memoryRecallTrace = recallResults.memoryRecallTrace
        val memoryFileRecall = recallResults.memoryFileRecall
        val worldbookKnowledgeRecall = recallResults.worldbookKnowledgeRecall
        logMemoryRecall(
            assistant = assistant,
            settings = settings,
            latestUserText = latestUserText,
            memoryEntries = memoryEntries,
            memoryFiles = memoryFiles,
            rpTrace = memoryRecallTrace,
            fileTrace = memoryFileRecall,
            durationMs = (PerfTrace.nowNanos() - recallStartedAt) / 1_000_000L,
        )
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
        val antiTruncationActive = turn.settings.geminiAntiTruncationEnabled &&
            isGeminiModelId(turn.model.modelId)
        val baseProvider = usageRecorder.wrap(
            providerManager.getProviderByType(turn.providerSetting),
            UsageTag(UsageSource.CHAT, turn.assistant.id, turn.conversationId),
        )
        val provider: me.rerere.ai.provider.Provider<ProviderSetting> =
            if (antiTruncationActive) {
                GeminiAntiTruncationProvider(baseProvider)
            } else {
                baseProvider
            }
        val request = AgentRequest(
            provider = provider,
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
                val step = buildStep(
                    turn = turn,
                    messages = messages,
                    processingStatus = processingStatus,
                    antiTruncationEnabled = antiTruncationActive,
                )
                return step.copy(
                    retryEmptyStreamWithoutStreaming =
                        turn.assistant.memoryMode == AssistantMemoryMode.RP && !antiTruncationActive,
                    requireVisibleReply = turn.assistant.memoryMode == AssistantMemoryMode.RP,
                )
            }

            override suspend fun previewStep(message: UIMessage, newPartsFrom: Int): UIMessage {
                return message.transformNewParts(newPartsFrom) {
                    it.visualTransforms(outputTransformers, context, turn.model, turn.assistant, turn.settings)
                }
            }

            override suspend fun finishStep(message: UIMessage, newPartsFrom: Int): UIMessage {
                return message.transformNewParts(newPartsFrom) {
                    it.transforms(outputTransformers, context, turn.model, turn.assistant, turn.settings)
                        .visualTransforms(outputTransformers, context, turn.model, turn.assistant, turn.settings)
                        .onGenerationFinish(outputTransformers, context, turn.model, turn.assistant, turn.settings)
                }
            }

            override suspend fun pendingParts(): List<UIMessagePart> {
                return takePendingParts()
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
        val (requestMessages, params) = buildStep(
            turn = turn,
            messages = messages,
            applyToolStrategy = false,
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
        includeWorldbookRecall: Boolean = true,
        includeSubAgentInbox: Boolean = true,
        antiTruncationEnabled: Boolean = false,
    ): StepRequest {
        val buildStepStartedAt = PerfTrace.nowNanos()
        val assistant = turn.assistant
        // 本地推理没有工具调用能力：不声明工具、不强制工具策略、不写工具说明段
        val localInference = isLocalInference(turn.providerSetting)
        val stepTools = exposedToolsForTurn(
            assistant = assistant,
            tools = turn.tools,
            localInference = localInference,
        )
        val cleanStartedAt = PerfTrace.nowNanos()
        val cleanMessages = messages.map { message ->
            message.withoutUiOnlyMemoryEmbedding().let { clean ->
                clean.copy(
                    parts = clean.parts.filterNot { part ->
                        part is UIMessagePart.Notice && (
                            part.title == MEMORY_RECALL_TITLE ||
                                part.title == "RP增强" ||
                                part.title == "RP字段" ||
                                part.title == "RP分析" ||
                                part.title == "RP去重"
                            )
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
                append(UiScriptVariableEngine.mainModelInstruction(turn.settings, assistant))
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
            antiTruncationEnabled = antiTruncationEnabled,
        ).expandNotices().let { transformed ->
            val withRpRecall = memoryManager.applyEnhancedRecall(transformed, turn.memoryRecalls)
            memoryFileEmbeddingManager.applyRecall(withRpRecall, turn.memoryFileRecall?.recalls.orEmpty())
        }.let { messages ->
            if (includeWorldbookRecall) {
                messages.appendWorldbookKnowledgeBlock(turn.worldbookKnowledgeRecall?.toPromptBlock())
            } else {
                messages
            }
        }.let { messages ->
            applyRequestPrompts(
                messages = messages,
                lastUserSuffix = if (antiTruncationEnabled) OutputReplyTool.REMINDER else null,
            )
        }.let { messages ->
            if (shouldConsumeLeadSubAgentInbox(assistant, includeSubAgentInbox)) {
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
}

internal const val MEMORY_RECALL_TITLE = "记忆召回"

internal fun logMemoryRecall(
    assistant: Assistant,
    settings: Settings,
    latestUserText: String,
    memoryEntries: List<RpMemoryEntry>,
    memoryFiles: List<MemoryFile>,
    rpTrace: RpMemoryRecallTrace?,
    fileTrace: MemoryFileRecallTrace?,
    durationMs: Long,
) {
    val traceError = rpTrace?.error ?: fileTrace?.error
    val candidateCount = rpTrace?.candidateCount ?: fileTrace?.candidateCount ?: 0
    val recallCount = rpTrace?.recalls?.size ?: fileTrace?.recalls?.size ?: 0
    val traceModelName = rpTrace?.modelName ?: fileTrace?.modelName.orEmpty()
    val traceDurationMs = rpTrace?.durationMs ?: fileTrace?.durationMs ?: durationMs
    val activeRp = assistant.memoryMode == AssistantMemoryMode.RP && settings.rpMemory.enabled
    val activeNormal = assistant.memoryMode == AssistantMemoryMode.NORMAL && assistant.enableMemory
    val status = when {
        traceError != null -> "失败"
        activeRp -> when {
            settings.rpMemory.mode != RpMemoryMode.ENHANCED -> "跳过（RP 增强召回未启用）"
            rpTrace != null -> if (rpTrace.recalls.isEmpty()) "成功（0 命中）" else "成功（${rpTrace.recalls.size} 命中）"
            memoryEntries.isEmpty() -> "跳过（没有记忆条目）"
            latestUserText.isBlank() -> "跳过（本轮没有用户文本）"
            else -> "跳过（没有可用候选）"
        }
        activeNormal -> when {
            latestUserText.isBlank() -> "跳过（本轮没有用户文本）"
            assistant.memoryEmbeddingModelId == null -> "跳过（未配置记忆嵌入模型）"
            memoryFiles.isEmpty() -> "跳过（没有记忆文件）"
            fileTrace != null -> if (fileTrace.recalls.isEmpty()) "成功（0 命中）" else "成功（${fileTrace.recalls.size} 命中）"
            else -> "跳过（没有可用候选）"
        }
        else -> "跳过（记忆未启用）"
    }
    val mode = assistant.memoryMode.name
    val details = buildString {
        append("模式=$mode")
        append("; 状态=$status")
        if (rpTrace != null || fileTrace != null) {
            append("; 候选=$candidateCount")
            append("; 命中=$recallCount")
            append("; 模型=$traceModelName")
            append("; 耗时=${traceDurationMs}ms")
            traceError?.let { append("; 错误=召回失败") }
        } else {
            append("; 候选=0; 命中=0; 耗时=${durationMs}ms")
        }
    }
    me.rerere.common.android.Logging.log("MemoryRecall", details)
}

/**
 * 只在本轮生效且会随历史变化的约束不写进 system，
 * 而是追加到最后一条 user 消息末尾或一条合成 user 消息中，保持系统与历史前缀稳定。
 */
internal fun applyRequestPrompts(
    messages: List<UIMessage>,
    lastUserSuffix: String? = null,
): List<UIMessage> {
    if (lastUserSuffix.isNullOrEmpty()) return messages
    return messages.appendSuffixToLastUser(lastUserSuffix)
}

internal fun isGeminiModelId(modelId: String): Boolean =
    modelId.contains("gemini", ignoreCase = true)

private fun List<UIMessage>.appendSuffixToLastUser(suffix: String): List<UIMessage> {
    val index = indexOfLast { it.role == MessageRole.USER }
    if (index < 0) {
        return this + UIMessage.user(suffix).copy(isSynthetic = true)
    }
    val message = this[index]
    val parts = message.parts.toMutableList()
    val lastTextIndex = parts.indexOfLast { it is UIMessagePart.Text }
    if (lastTextIndex >= 0) {
        val part = parts[lastTextIndex] as UIMessagePart.Text
        parts[lastTextIndex] = part.copy(text = part.text.trimEnd() + suffix)
    } else {
        parts += UIMessagePart.Text(suffix)
    }
    return toMutableList().also { it[index] = message.copy(parts = parts) }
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
): List<Tool> = when {
    localInference -> emptyList()
    assistant.memoryMode == AssistantMemoryMode.NORMAL -> dynamicToolsVisibleToModel(tools)
    else -> tools
}

internal fun shouldConsumeLeadSubAgentInbox(
    assistant: Assistant,
    includeSubAgentInbox: Boolean,
): Boolean = includeSubAgentInbox && assistant.hasEnabledAgentTeamTool()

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
    rotateKeysOnFailure = true,
)

internal fun Settings.retryPolicy() =
    if (networkSetting.enableAutoRetry) RetryPolicy.NETWORK else RetryPolicy.NONE
