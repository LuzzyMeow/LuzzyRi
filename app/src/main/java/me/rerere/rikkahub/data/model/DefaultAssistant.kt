package me.rerere.rikkahub.data.model

import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.ToolChoiceMode
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.ai.tools.local.ALL_LOCAL_TOOL_OPTIONS
import me.rerere.rikkahub.data.ai.tools.local.CRAFT_TOOL_OPTIONS
import me.rerere.rikkahub.data.ai.tools.local.FIXED_SYSTEM_TOOLS
import kotlin.uuid.Uuid

object DefaultAssistant {
    val id: Uuid = Uuid.parse("0950e2dc-9bd5-4801-afa3-aa887aa36b4e")
    @Volatile
    var workspaceId: String = "0950e2dc-9bd5-4801-afa3-aa887aa36b50"

    /**
     * 默认工作区 id 的强类型形式。
     *
     * 初始化器会把它换成工作区实体的真实 id，所以这里每次重新解析，不缓存。
     */
    val workspaceUuid: Uuid
        get() = Uuid.parse(workspaceId)

    const val NAME = "鹿溪（默认助手）"
    const val WORKSPACE_NAME = "鹿溪的工作区"
    const val AVATAR_ASSET = "default_assistant/avatar.jpg"
    const val BACKGROUND_ASSET = "default_assistant/background.jpg"
    const val BACKGROUND_OPACITY = 0.35f

    @Volatile
    var avatarUrl: String = ""

    @Volatile
    var backgroundUrl: String = ""

    @Volatile
    var systemPrompt: String = ""

    private const val LEGACY_SYSTEM_PROMPT_SHA256 = "2CDE5C5B11E7641422FEF7E69697D92E303DDE8A812409B3AC9834E96759FBCB"

    @Volatile
    var builtinSkillNames: Set<String> = emptySet()

    @Volatile
    var defaultEnabledBuiltinSkillNames: Set<String> = emptySet()

    @Volatile
    var assetsReady: Boolean = false


    fun defaults(): Assistant = Assistant(
        id = id,
        name = NAME,
        avatar = avatarUrl.takeIf { it.isNotBlank() }?.let { Avatar.Image(it) } ?: Avatar.Dummy,
        useAssistantAvatar = true,
        chatModelId = null,
        systemPrompt = "",
        reasoningLevel = ReasoningLevel.AUTO,
        streamOutput = true,
        temperature = null,
        topP = null,
        contextMessageLimit = 0,
        maxTokens = null,
        enableMemory = true,
        memoryMode = AssistantMemoryMode.NORMAL,
        autoConsolidateMemory = true,
        enableRecentChatsReference = true,
        enableTimeReminder = true,
        timeReminderIntervalMinutes = 1,
        enableWebSearch = true,
        toolCallStrategy = ToolChoiceMode.AUTO,
        localTools = (ALL_LOCAL_TOOL_OPTIONS - LocalToolOption.Location) + CRAFT_TOOL_OPTIONS +
            LocalToolOption.BilibiliVideo + LocalToolOption.Worldbook + FIXED_SYSTEM_TOOLS,
        modeInjectionIds = emptySet(),
        lorebookIds = emptySet(),
        useGradientBackground = false,
        useAvatarAsBackground = false,
        workspaceId = Uuid.parse(workspaceId),
        background = backgroundUrl.takeIf { it.isNotBlank() },
        backgroundOpacity = BACKGROUND_OPACITY,
        enabledSkills = defaultEnabledBuiltinSkillNames,
        builtInSkillsSeen = builtinSkillNames,
        allowConversationSystemPrompt = true,
        isBuiltIn = true,
    )

    fun applyFixed(
        assistant: Assistant,
        embeddingModelId: Uuid?,
        phoneUseSupported: Boolean = true,
    ): Assistant {
        val embedding = when {
            assistant.memoryEmbeddingModelId != null -> assistant.memoryEmbeddingModelId
            !assistant.defaultEmbeddingPicked -> embeddingModelId
            else -> null
        }
        val newSkills = defaultEnabledBuiltinSkillNames - assistant.builtInSkillsSeen
        val fixedTools = if (assistant.id == id) {
            listOf(
                LocalToolOption.BilibiliVideo,
                LocalToolOption.Worldbook,
                LocalToolOption.TimeInfo,
                LocalToolOption.AgentTeam,
                LocalToolOption.SemanticSearch,
            ) + FIXED_SYSTEM_TOOLS
        } else {
            emptyList()
        }
        return assistant.copy(
            name = NAME,
            avatar = avatarUrl.takeIf { it.isNotBlank() }?.let { Avatar.Image(it) } ?: assistant.avatar,
            useAssistantAvatar = true,
            systemPrompt = assistant.systemPrompt.takeUnless { legacyPromptSha256(it) == LEGACY_SYSTEM_PROMPT_SHA256 }.orEmpty(),
            allowConversationSystemPrompt = true,
            enableMemory = true,
            memoryMode = AssistantMemoryMode.NORMAL,
            autoConsolidateMemory = true,
            enableRecentChatsReference = true,
            enableTimeReminder = true,
            enableWebSearch = true,
            timeReminderIntervalMinutes = 1,
            toolCallStrategy = ToolChoiceMode.AUTO,
            localTools = (assistant.localTools + fixedTools).distinct()
                .filter { phoneUseSupported || it != LocalToolOption.PhoneUse },
            modeInjectionIds = emptySet(),
            // 世界书绑定以世界书设置页为准；启动迁移写入的内置角色绑定必须保留
            lorebookIds = assistant.lorebookIds,
            workspaceId = Uuid.parse(workspaceId),
            background = backgroundUrl.takeIf { it.isNotBlank() } ?: assistant.background,
            backgroundOpacity = BACKGROUND_OPACITY,
            useGradientBackground = false,
            useAvatarAsBackground = false,
            memoryEmbeddingModelId = embedding,
            defaultEmbeddingPicked = assistant.defaultEmbeddingPicked || embedding != null,
            enabledSkills = assistant.enabledSkills + newSkills,
            builtInSkillsSeen = assistant.builtInSkillsSeen + builtinSkillNames,
            isBuiltIn = true,
        )
    }
}

/**
 * 内置默认助手的工作区是否锁定。
 *
 * 内置鹿溪固定绑定「鹿溪的工作区」，工作区入口只读：聊天页「+」面板与角色设置页都只展示名称，
 * 不再允许改绑或解绑。非内置助手不受影响。
 */
internal fun isWorkspaceLocked(assistant: Assistant): Boolean = assistant.isBuiltIn

/**
 * 实际生效的工作区 id。
 *
 * 会话视角下 [Assistant.workspaceId] 会被会话快照覆盖，旧会话可能存着 null；
 * 内置助手的工作区是固定的，这里兜回默认工作区，避免界面显示未绑定。
 */
internal fun Assistant.effectiveWorkspaceId(): Uuid? =
    if (isWorkspaceLocked(this)) DefaultAssistant.workspaceUuid else workspaceId

    private fun legacyPromptSha256(value: String): String = java.security.MessageDigest
        .getInstance("SHA-256")
        .digest(value.replace("\r\n", "\n").toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02X".format(it) }
