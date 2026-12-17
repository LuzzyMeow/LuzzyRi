package me.rerere.rikkahub.data.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.RetryPolicy
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.expandNotices
import me.rerere.ai.agent.withRetry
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
import me.rerere.rikkahub.data.ai.compaction.CompactionBudgetCalculator
import me.rerere.rikkahub.data.ai.compaction.CompactionEstimator
import me.rerere.rikkahub.data.ai.compaction.CompactionMasker
import me.rerere.rikkahub.data.ai.compaction.CompactionProfiles
import me.rerere.rikkahub.data.ai.compaction.CompactionSnip
import me.rerere.rikkahub.data.ai.compaction.CompactionStatsStore
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.RpMemoryEntry
import me.rerere.rikkahub.data.model.RpMemoryRecall
import me.rerere.rikkahub.data.model.RpMemoryRecallTrace
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.stripRpMemoryCitations
import me.rerere.rikkahub.data.model.withoutUiOnlyMemoryEmbedding
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.memoryId
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val TAG = "ChatRequestFactory"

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
    val tools: List<Tool>,
)

/** 把会话变成发给模型的请求：系统提示词、上下文裁剪、输入输出转换都在这里 */
class ChatRequestFactory(
    private val context: Context,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    private val chatToolFactory: ChatToolFactory,
    private val memoryManager: RpMemoryManager,
    private val memoryRepository: MemoryRepository,
    private val memoryFileEmbeddingManager: MemoryFileEmbeddingManager,
    templateTransformer: TemplateTransformer,
    workspaceRepository: WorkspaceRepository,
    private val compactionStats: CompactionStatsStore? = null,
) {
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
    suspend fun createContext(settings: Settings, conversation: Conversation): ChatTurnContext {
        // 模型、思考级别、搜索、工具等以会话上固定的配置为准
        val assistant = settings.getAssistantOf(conversation)
        val model = settings.getChatModelOf(conversation)
            ?: throw IllegalStateException("No chat model selected")
        val provider = model.findProvider(settings.providers) ?: error("Provider not found")
        val rpMemoryActive = assistant.memoryMode == AssistantMemoryMode.RP && settings.rpMemory.enabled
        val normalMemoryActive = assistant.memoryMode == AssistantMemoryMode.NORMAL && assistant.enableMemory
        val memoryEntries = if (rpMemoryActive) {
            memoryManager.loadEntries(conversation.id.toString())
        } else {
            emptyList()
        }
        val memoryFiles = if (normalMemoryActive) {
            memoryRepository.getFiles(assistant.memoryId)
        } else {
            emptyList()
        }
        val latestUserText = conversation.currentMessages
            .lastOrNull { it.role == MessageRole.USER }
            ?.toText()
            .orEmpty()
        val memoryRecallTrace = if (rpMemoryActive && latestUserText.isNotBlank()) {
            val activeMessageIds = conversation.currentMessages
                .filter { it.role == MessageRole.ASSISTANT }
                .mapTo(hashSetOf()) { it.id.toString() }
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
        val memoryFileRecall = if (
            normalMemoryActive &&
            latestUserText.isNotBlank() &&
            assistant.memoryEmbeddingModelId != null &&
            memoryFiles.isNotEmpty()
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
            tools = chatToolFactory.createTools(
                settings = settings,
                assistant = assistant,
                model = model,
                conversationId = conversation.id,
                workspaceCwd = conversation.workspaceCwd,
            ),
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
        val continuing = messages.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }
        var rpEnhancementPhase = if (continuing?.parts.orEmpty().any { part ->
                part is UIMessagePart.Notice && part.title == RP_ANALYSIS_TITLE &&
                    rpReviewFieldNumbers(part.text).size == RP_ENHANCEMENT_REVIEW_FIELD_COUNT
            }
        ) RpEnhancementPhase.FINAL_RESPONSE else RpEnhancementPhase.RP_ANALYSIS
        var rpReviewStart = 0
        var rpMissingFields = emptyList<Int>()
        var recallNotice = if (continuing == null) turn.memoryRecallNotice() else null
        val request = AgentRequest(
            provider = usageRecorder.wrap(
                providerManager.getProviderByType(turn.providerSetting),
                UsageTag(UsageSource.CHAT, turn.assistant.id, turn.conversationId),
            ),
            providerSetting = turn.providerSetting,
            messages = messages,
            // AgentLoop 会用 request.tools 覆盖每一步的 params.tools，这里同样按本地推理裁剪
            tools = toolsForStep(turn.tools, isLocalInference(turn.providerSetting)),
            stream = turn.assistant.streamOutput,
            retry = turn.settings.retryPolicy(),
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
                val step = buildStep(
                    turn = turn,
                    messages = messages,
                    processingStatus = processingStatus,
                    applyToolStrategy = !analyzing,
                    rpEnhancementPrompt = rpPrompt.takeIf { rpEnhancementEnabled },
                    rpAnalysisPhase = analyzing,
                )
                return step.copy(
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
                return listOfNotNull(notice) + takePendingParts()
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
        val (requestMessages, params) = buildStep(turn, messages, applyToolStrategy = false)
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
    ): StepRequest {
        val assistant = turn.assistant
        // 本地推理没有工具调用能力：不声明工具、不强制工具策略、不写工具说明段
        val localInference = isLocalInference(turn.providerSetting)
        // RP 分析阶段不发工具定义，也不灌工具系统说明，避免小模型在结构化字段与工具调用之间分散。
        val stepTools = if (rpAnalysisPhase) emptyList() else toolsForStep(turn.tools, localInference)
        val cleanMessages = messages.map { message ->
            message.withoutUiOnlyMemoryEmbedding().let { clean ->
                clean.copy(
                    parts = clean.parts.filterNot { part ->
                        part is UIMessagePart.Notice && (part.title == MEMORY_RECALL_TITLE ||
                            part.title == "RP增强" || part.title == "RP字段" ||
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
            val compacted = memoryManager.compactMessages(cleanMessages, turn.settings, turn.memoryEntries)
            val afterCompaction = applyWeaveCompaction(
                messages = compacted,
                memoryMode = assistant.memoryMode,
                contextLength = turn.model.contextLength,
                stats = compactionStats,
            )
            addAll(
                afterCompaction
                    // RP 记忆模式只丢弃检查点之前的原文, 不按消息条数裁剪
                    .limitContext(if (weaveEnabled) assistant.contextMessageLimit else 0)
                    .withContinuationHint()
            )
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
            applyRpRequestPrompt(
                messages = messages,
                rpEnhancementPrompt = rpEnhancementPrompt,
                rpAnalysisPhase = rpAnalysisPhase,
            )
        }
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
            sessionId = turn.conversationId.toString(),
        )
        return StepRequest(requestMessages, params)
    }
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
 */
internal fun applyRpRequestPrompt(
    messages: List<UIMessage>,
    rpEnhancementPrompt: String?,
    rpAnalysisPhase: Boolean,
): List<UIMessage> {
    if (rpEnhancementPrompt.isNullOrBlank()) return messages
    val withSystemPrompt = messages.appendSystemPrompt(rpEnhancementPrompt)
    return if (rpAnalysisPhase) {
        withSystemPrompt.appendInstructionToLastUser(RP_ANALYSIS_ONLY_USER_DIRECTIVE)
    } else {
        withSystemPrompt
    }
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
        parts = message.parts + UIMessagePart.Text("\n\n$instruction"),
    )
    return toMutableList().also { it[index] = updated }
}

internal fun applyWeaveCompaction(
    messages: List<UIMessage>,
    memoryMode: AssistantMemoryMode,
    contextLength: Int,
    stats: CompactionStatsStore?,
): List<UIMessage> {
    if (!CompactionProfiles.weaveEnabled(memoryMode)) return messages
    val masked = CompactionMasker.mask(messages)
    if (masked.maskedCount > 0) {
        stats?.recordMask(masked.maskedCount, masked.savedChars)
    }
    val budget = CompactionBudgetCalculator.compute(contextLength)
    if (CompactionEstimator.estimateMessages(masked.messages) >= budget.hardLimit) {
        val snipped = CompactionSnip.snip(masked.messages)
        if (snipped.applied) {
            stats?.recordSnip(snipped.savedTokens)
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
