package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.LuzzyRpPresets
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.UiScriptVariableMode
import me.rerere.rikkahub.data.model.extractContextForMatching
import me.rerere.rikkahub.data.model.isTriggered

/**
 * 提示词注入转换器
 *
 * 根据 Assistant 关联的 ModeInjection 和 Lorebook 进行提示词注入
 */
object PromptInjectionTransformer : InputMessageTransformer {
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        return transformMessages(
            messages = messages,
            assistant = ctx.assistant,
            modeInjections = runtimeModeInjections(ctx, messages),
            lorebooks = ctx.settings.lorebooks,
        )
    }
}

private val MEMORY_CITATION_MARKER = Regex("""\[M\d+\]|<memory_fragment""")
private val THINKING_COT_MODEL = Regex("(?:deepseek|glm|kimi)", RegexOption.IGNORE_CASE)

/**
 * RP-Hub 的 COT 与两条 Prefill 预注入会随记忆开关、模型、剧情面板和人称动态改写内容。
 * 这里只改写发给模型的副本，不改写用户持久化保存的预设；抗截断开启时临时停用 COT。
 */
private fun runtimeModeInjections(
    ctx: TransformerContext,
    messages: List<UIMessage>,
): List<PromptInjection.ModeInjection> = buildRuntimeModeInjections(
    modeInjections = ctx.settings.modeInjections,
    assistant = ctx.assistant,
    settings = ctx.settings,
    modelId = ctx.model.modelId,
    antiTruncationEnabled = ctx.antiTruncationEnabled,
    messages = messages,
)

internal fun buildRuntimeModeInjections(
    modeInjections: List<PromptInjection.ModeInjection>,
    assistant: Assistant,
    settings: me.rerere.rikkahub.data.datastore.Settings,
    modelId: String,
    antiTruncationEnabled: Boolean,
    messages: List<UIMessage>,
): List<PromptInjection.ModeInjection> {
    val memoryEnabled = assistant.memoryMode == AssistantMemoryMode.RP && settings.rpMemory.enabled
    val cotPreset = modeInjections.firstOrNull { it.id == LuzzyRpPresets.cotId }
    val cotActive = cotPreset?.enabled == true &&
        cotPreset.id in assistant.modeInjectionIds &&
        !antiTruncationEnabled
    val storyPanelsEnabled = modeInjections.any { preset ->
        preset.id == LuzzyRpPresets.storyPanelsId && preset.enabled && preset.id in assistant.modeInjectionIds
    }
    val uiTemplateEnabled = assistant.uiScriptIds.isNotEmpty() &&
        settings.uiScriptSettings.enabled &&
        settings.uiScriptSettings.variableSystemEnabled &&
        settings.uiScriptSettings.variableMode == UiScriptVariableMode.MAIN_MODEL
    val useThinkingOpening = THINKING_COT_MODEL.containsMatchIn(modelId)
    val memoryCitationEnabled = messages.any { message ->
        message.parts.any { part -> part is UIMessagePart.Text && MEMORY_CITATION_MARKER.containsMatchIn(part.text) }
    }
    val cotContent = LuzzyRpPresets.buildCotPresetContent(
        memoryEnabled = memoryEnabled,
        uiTemplateAnalysisEnabled = uiTemplateEnabled,
        storyPanelsEnabled = storyPanelsEnabled,
        useThinkingOpening = useThinkingOpening,
        memoryCitationEnabled = memoryCitationEnabled,
    )
    return modeInjections.mapNotNull { preset ->
        if (antiTruncationEnabled && preset.id == LuzzyRpPresets.cotId) return@mapNotNull null
        when (preset.id) {
            LuzzyRpPresets.cotId -> preset.copy(content = cotContent)
            LuzzyRpPresets.core2Id -> preset.copy(
                content = LuzzyRpPresets.buildCotPresetContent(
                    memoryEnabled = memoryEnabled,
                    uiTemplateAnalysisEnabled = uiTemplateEnabled,
                    storyPanelsEnabled = storyPanelsEnabled,
                    useThinkingOpening = useThinkingOpening,
                    prefillPhase = 1,
                    prefillEnabled = cotActive,
                    prefillBaseContent = preset.content,
                )
            )
            LuzzyRpPresets.core4Id -> preset.copy(
                content = LuzzyRpPresets.buildCotPresetContent(
                    memoryEnabled = memoryEnabled,
                    uiTemplateAnalysisEnabled = uiTemplateEnabled,
                    storyPanelsEnabled = storyPanelsEnabled,
                    useThinkingOpening = useThinkingOpening,
                    prefillPhase = 2,
                    prefillEnabled = cotActive,
                    prefillBaseContent = preset.content,
                )
            )
            else -> preset
        }
    }
}

/**
 * 核心注入逻辑（可测试的纯函数）
 */
internal fun transformMessages(
    messages: List<UIMessage>,
    assistant: Assistant,
    modeInjections: List<PromptInjection.ModeInjection>,
    lorebooks: List<Lorebook>,
): List<UIMessage> {
    // 收集所有需要注入的内容
    val injections = collectInjections(
        messages = messages,
        assistant = assistant,
        modeInjections = modeInjections,
        lorebooks = lorebooks,
    )

    if (injections.isEmpty()) {
        return messages
    }

    // 按位置和优先级分组
    val byPosition = injections
        .sortedByDescending { it.priority }
        .groupBy { it.position }

    // 应用注入
    return applyInjections(messages, byPosition)
}

/**
 * 收集需要注入的内容
 */
internal fun collectInjections(
    messages: List<UIMessage>,
    assistant: Assistant,
    modeInjections: List<PromptInjection.ModeInjection>,
    lorebooks: List<Lorebook>,
): List<PromptInjection> {
    val injections = mutableListOf<PromptInjection>()

    // 1. 获取关联的 ModeInjection
    modeInjections
        .filter { it.enabled && assistant.modeInjectionIds.contains(it.id) }
        .forEach { injections.add(it) }

    // 2. 获取关联的 Lorebook 中被触发的 RegexInjection
    val enabledLorebooks = lorebooks.filter {
        it.enabled && assistant.lorebookIds.contains(it.id)
    }
    if (enabledLorebooks.isNotEmpty()) {
        // 提取上下文用于匹配（只取非 SYSTEM 消息）
        val nonSystemMessages = messages.filter { it.role != MessageRole.SYSTEM }

        enabledLorebooks.forEach { lorebook ->
            lorebook.entries
                .filter { entry ->
                    val context = extractContextForMatching(nonSystemMessages, entry.scanDepth)
                    entry.isTriggered(context)
                }
                .forEach { injections.add(it) }
        }
    }

    return injections
}

/**
 * 应用注入到消息列表
 */
internal fun applyInjections(
    messages: List<UIMessage>,
    byPosition: Map<InjectionPosition, List<PromptInjection>>
): List<UIMessage> {
    val result = messages.toMutableList()

    // 找到系统消息的索引（通常是第一条）
    val systemIndex = result.indexOfFirst { it.role == MessageRole.SYSTEM }

    // 处理 BEFORE_SYSTEM_PROMPT 和 AFTER_SYSTEM_PROMPT
    if (systemIndex >= 0) {
        val beforeContent = byPosition[InjectionPosition.BEFORE_SYSTEM_PROMPT]
            ?.joinToString("\n") { it.content } ?: ""
        val afterContent = byPosition[InjectionPosition.AFTER_SYSTEM_PROMPT]
            ?.joinToString("\n") { it.content } ?: ""

        if (beforeContent.isNotEmpty() || afterContent.isNotEmpty()) {
            val systemMessage = result[systemIndex]
            val originalText = systemMessage.parts
                .filterIsInstance<UIMessagePart.Text>()
                .joinToString("") { it.text }

            val newText = buildString {
                if (beforeContent.isNotEmpty()) {
                    append(beforeContent)
                    appendLine()
                }
                append(originalText)
                if (afterContent.isNotEmpty()) {
                    appendLine()
                    append(afterContent)
                }
            }

            result[systemIndex] = systemMessage.copy(
                parts = listOf(UIMessagePart.Text(newText)),
                isSynthetic = true,
            )
        }
    } else {
        // 没有系统消息时，创建一个新的系统消息
        val beforeContent = byPosition[InjectionPosition.BEFORE_SYSTEM_PROMPT]
            ?.joinToString("\n") { it.content } ?: ""
        val afterContent = byPosition[InjectionPosition.AFTER_SYSTEM_PROMPT]
            ?.joinToString("\n") { it.content } ?: ""

        val combinedContent = buildString {
            if (beforeContent.isNotEmpty()) {
                append(beforeContent)
            }
            if (afterContent.isNotEmpty()) {
                if (isNotEmpty()) appendLine()
                append(afterContent)
            }
        }

        if (combinedContent.isNotEmpty()) {
            result.add(0, UIMessage.system(combinedContent).copy(isSynthetic = true))
        }
    }

    // 处理 TOP_OF_CHAT：在第一条用户消息之前插入
    val topInjections = byPosition[InjectionPosition.TOP_OF_CHAT]
    if (!topInjections.isNullOrEmpty()) {
        // 重新计算索引（因为可能插入了系统消息）
        var insertIndex = result.indexOfFirst { it.role == MessageRole.USER }
            .takeIf { it >= 0 } ?: result.size
        insertIndex = findSafeInsertIndex(result, insertIndex)
        createMergedInjectionMessages(topInjections).forEach { message ->
            result.add(insertIndex, message)
            insertIndex++
        }
    }

    // 处理 BOTTOM_OF_CHAT：在最后一条消息之前插入
    val bottomInjections = byPosition[InjectionPosition.BOTTOM_OF_CHAT]
    if (!bottomInjections.isNullOrEmpty()) {
        var insertIndex = (result.size - 1).coerceAtLeast(0)
        insertIndex = findSafeInsertIndex(result, insertIndex)
        createMergedInjectionMessages(bottomInjections).forEach { message ->
            result.add(insertIndex, message)
            insertIndex++
        }
    }

    // 处理 AT_DEPTH：在指定深度位置插入（从最新消息往前数）
    // 按 injectDepth 分组，相同深度的合并，按深度从大到小处理（避免索引变化问题）
    val atDepthInjections = byPosition[InjectionPosition.AT_DEPTH]
    if (!atDepthInjections.isNullOrEmpty()) {
        val byDepth = atDepthInjections.groupBy { it.injectDepth }
        byDepth.keys.sortedDescending().forEach { depth ->
            val injections = byDepth[depth] ?: return@forEach
            // 计算插入位置：result.size - depth，但要确保在有效范围内
            // depth=1 表示在最后一条消息之前，depth=2 表示在倒数第二条之前...
            var insertIndex = (result.size - depth.coerceAtLeast(1)).coerceIn(0, result.size)
            insertIndex = findSafeInsertIndex(result, insertIndex)
            createMergedInjectionMessages(injections).forEach { message ->
                result.add(insertIndex, message)
                insertIndex++
            }
        }
    }

    return result
}

/**
 * 将连续同一 role 的注入合并成消息列表，保留 USER/ASSISTANT 交替的破限预注入顺序。
 */
private fun createMergedInjectionMessages(injections: List<PromptInjection>): List<UIMessage> {
    val messages = mutableListOf<UIMessage>()
    var currentRole: MessageRole? = null
    val currentContents = mutableListOf<String>()
    fun flush() {
        val role = currentRole ?: return
        if (currentContents.isEmpty()) return
        val mergedContent = currentContents.joinToString("\n")
        messages += when (role) {
            MessageRole.ASSISTANT -> UIMessage.assistant(mergedContent)
            else -> UIMessage.user(mergedContent)
        }.copy(isSynthetic = true)
        currentContents.clear()
    }
    injections.forEach { injection ->
        if (currentRole != injection.role) {
            flush()
            currentRole = injection.role
        }
        currentContents += injection.content
    }
    flush()
    return messages
}

/**
 * 查找安全的插入位置，避免注入到 USER → ASSISTANT(含Tool) 之间
 *
 * 某些提供商（如 deepseek）要求 USER 之后紧跟带工具的 ASSISTANT，
 * 在两者之间插入消息会导致报错或破坏推理连续性。
 */
internal fun findSafeInsertIndex(messages: List<UIMessage>, targetIndex: Int): Int {
    var index = targetIndex.coerceIn(0, messages.size)

    // 向前查找，直到找到一个安全的位置
    while (index > 0) {
        val prevMessage = messages.getOrNull(index - 1)
        val currentMessage = messages.getOrNull(index)

        // 不能插入到 USER → ASSISTANT(含Tool) 之间
        val isPrevUser = prevMessage?.role == MessageRole.USER
        val isCurrentAssistantWithTools = currentMessage?.role == MessageRole.ASSISTANT
            && currentMessage.getTools().isNotEmpty()

        if (isPrevUser && isCurrentAssistantWithTools) {
            index--
        } else {
            break
        }
    }

    return index
}
