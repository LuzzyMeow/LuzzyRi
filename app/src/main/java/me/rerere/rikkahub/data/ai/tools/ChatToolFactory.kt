package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import android.util.Log
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.agent.AgentToolCallResolution
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.ai.compaction.CompactionArchive
import me.rerere.rikkahub.data.ai.compaction.CompactionProfiles
import me.rerere.rikkahub.data.ai.rtk.RtkConfig
import me.rerere.rikkahub.data.ai.rtk.RtkStatsStore
import me.rerere.rikkahub.data.ai.rtk.RtkToolAdapter
import me.rerere.rikkahub.data.ai.tools.local.LocalTools
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.ai.tools.local.buildAssistantManagementTools
import me.rerere.rikkahub.data.ai.tools.local.buildSelfBindingTools
import me.rerere.rikkahub.data.ai.tools.local.buildSelfResourceTools
import me.rerere.rikkahub.data.ai.tools.local.buildUiScriptManagementTools
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.ai.tools.craft.CraftTools
import me.rerere.rikkahub.data.ai.tools.local.craftAppId
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.normalizedSkillBindingSets
import me.rerere.rikkahub.service.BackgroundShellManager
import me.rerere.rikkahub.data.subagents.SubAgentCoordinator
import me.rerere.rikkahub.data.subagents.SubAgentToolRegistry
import me.rerere.rikkahub.data.subagents.buildSubAgentTools
import me.rerere.workspace.WorkspaceShellStatus
import me.rerere.rikkahub.data.craft.CraftApp
import me.rerere.rikkahub.data.craft.CraftCatalog
import me.rerere.rikkahub.data.craft.CraftRunner
import me.rerere.rikkahub.data.craft.CraftStore
import java.io.File
import kotlin.uuid.Uuid

private const val TAG = "ChatToolFactory"
private const val MAX_TOOL_OUTPUT_CHARS = 32 * 1024
private const val TOOL_OUTPUT_PREVIEW_CHARS = 4 * 1024

internal fun availableCraftAppIds(
    options: List<me.rerere.rikkahub.data.ai.tools.local.LocalToolOption>,
    apps: List<CraftApp>,
    isInstalled: (String) -> Boolean,
): List<String> {
    val availableIds = apps.filterNot { it.experimental }.mapTo(hashSetOf()) { it.id }
    return options.mapNotNull { it.craftAppId() }
        .filter { it in availableIds && isInstalled(it) }
        .distinct()
}

/** 角色已启用的 Craft app（包含尚未安装的），用于让 craft_help 能报告“未安装”原因。 */
internal fun enabledCraftAppIds(
    options: List<me.rerere.rikkahub.data.ai.tools.local.LocalToolOption>,
    apps: List<CraftApp>,
): List<String> {
    val availableIds = apps.filterNot { it.experimental }.mapTo(hashSetOf()) { it.id }
    return options.mapNotNull { it.craftAppId() }
        .filter { it in availableIds }
        .distinct()
}

// 搜索和 B站结果的列表 UI、引用与 JSON 消费都依赖完整结构：
// 执行结果与持久消息保持全量，只在组装模型请求时按 32 KiB 字节预算截断请求副本。
private val TOOLS_WITHOUT_OUTPUT_TRUNCATION = setOf(
    "search_web",
    "bilibili_video",
    "bilibili_search",
    "bilibili_video_get",
    "bilibili_subtitle_get",
    "bilibili_comments_get",
    "bilibili_danmaku_get",
    "bilibili_dynamic_get",
)

internal fun shouldUseExternalWebSearch(assistant: Assistant, model: Model): Boolean {
    return assistant.enableWebSearch && BuiltInTools.Search !in model.tools
}

/**
 * 本轮模型是否由本机 llama.cpp 推理。
 *
 * 按 provider 的 backend 判断，不看 modelId；找不到 provider 时按远端处理，保持原有行为。
 */
class InvalidMcpServerNamesException(val names: List<String>) :
    IllegalStateException("Invalid MCP server names: ${names.joinToString(", ")}")

/** Creates the complete tool set for one generation run, including approval resumption. */
class ChatToolFactory(
    private val context: Context,
    private val conversationRepository: ConversationRepository,
    private val localTools: LocalTools,
    private val mcpManager: McpManager,
    private val skillManager: SkillManager,
    private val workspaceRepository: WorkspaceRepository,
    private val backgroundShellManager: BackgroundShellManager,
    private val memoryRepository: MemoryRepository,
    private val rtkStats: RtkStatsStore,
    private val craftStore: CraftStore,
    private val craftRunner: CraftRunner,
    private val craftCatalog: CraftCatalog,
    private val agentWorkStore: AgentWorkStore,
    private val settingsStore: SettingsStore,
    private val subAgentCoordinator: SubAgentCoordinator,
    private val subAgentToolRegistry: SubAgentToolRegistry,
    private val semanticSearchFactory: SemanticSearchToolFactory,
) {
    private val rtkSpillDir = File(context.filesDir, FileFolders.TOOL_OUTPUTS).apply { mkdirs() }
    private val compactionArchive = CompactionArchive(File(context.filesDir, "compaction"))

    suspend fun createTools(
        settings: Settings,
        assistant: Assistant,
        model: Model,
        conversationId: Uuid,
        workspaceCwd: String? = null,
    ): List<Tool> {
        val registeredTools = createRegisteredTools(
            settings = settings,
            assistant = assistant,
            model = model,
            conversationId = conversationId,
            workspaceCwd = workspaceCwd,
        )
        if (assistant.memoryMode != AssistantMemoryMode.NORMAL) return registeredTools

        val dynamicTools = DynamicToolSearch(registeredTools, model) {
            currentRegisteredTools(assistant, model, conversationId, workspaceCwd)
        }
        return registeredTools + dynamicTools.tools
    }

    suspend fun resolveDynamicToolCall(
        assistantSnapshot: Assistant,
        model: Model,
        conversationId: Uuid,
        workspaceCwd: String?,
        toolName: String,
        wrapperArguments: JsonElement,
    ): AgentToolCallResolution? {
        if (toolName != INVOKE_TOOL_TOOL_NAME) return null
        val current = currentRegisteredTools(assistantSnapshot, model, conversationId, workspaceCwd)
        return resolveDynamicInvokeForApproval(current, toolName, wrapperArguments)
    }

    private suspend fun currentRegisteredTools(
        assistantSnapshot: Assistant,
        model: Model,
        conversationId: Uuid,
        workspaceCwd: String?,
    ): List<Tool> {
        val settings = settingsStore.settingsFlow.value
        val currentAssistant = settings.assistants.firstOrNull { it.id == assistantSnapshot.id }
            ?.takeIf { it.memoryMode == AssistantMemoryMode.NORMAL }
            ?: return emptyList()
        val assistant = assistantSnapshot.withDynamicToolAuthorizationFrom(currentAssistant)
            ?: return emptyList()
        return try {
            createRegisteredTools(
                settings = settings,
                assistant = assistant,
                model = model,
                conversationId = conversationId,
                workspaceCwd = workspaceCwd,
                registerSubAgentTools = false,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            emptyList()
        }
    }

    private suspend fun createRegisteredTools(
        settings: Settings,
        assistant: Assistant,
        model: Model,
        conversationId: Uuid,
        workspaceCwd: String? = null,
        registerSubAgentTools: Boolean = true,
    ): List<Tool> {
        // 本机 llama.cpp 推理没有工具调用能力：不构建任何工具，也就不会把工具定义或工具说明发给它
        val workspaceTools =
            createWorkspaceToolsIfReady(assistant.workspaceId?.toString(), workspaceCwd, conversationId)
        val weaveEnabled = CompactionProfiles.weaveEnabled(assistant.memoryMode)
        val tools = buildList {
            addAll(createAgentWorkTools(agentWorkStore, conversationId.toString()))
            add(createShowImageTool(workspaceRepository, assistant.workspaceId?.toString()))
            add(createPresentFileTool(workspaceRepository, assistant.workspaceId?.toString()))
            if (shouldUseExternalWebSearch(assistant, model)) {
                addAll(createSearchTools(settings))
            }
            addAll(
                localTools.getTools(
                    assistant.effectiveLocalTools,
                    userName = settings.displaySetting.userNickname,
                    characterName = assistant.name,
                    rpGrepResultCount = assistant.rpGrepResultCount,
                    // 知识库工具按角色作用域：工具只能访问与该 assistantId 绑定的库。
                    assistantId = assistant.id.toString(),
                    workspaceRepository = workspaceRepository,
                    preferredWorkspaceId = assistant.workspaceId?.toString(),
                    conversationId = conversationId.toString(),
                    conversationImages = {
                        conversationRepository.getConversationById(conversationId)
                            ?.currentMessages
                            ?.lastOrNull {
                                it.role == MessageRole.USER &&
                                    !it.isSynthetic &&
                                    !it.isContextCheckpoint
                            }
                            ?.parts
                            ?.filterIsInstance<UIMessagePart.Image>()
                            ?.map { it.url }
                            ?.filter { it.isNotBlank() }
                            .orEmpty()
                    },
                    conversationReferencedImages = {
                        conversationRepository.getConversationById(conversationId)
                            ?.currentMessages
                            ?.flatMap { it.parts }
                            ?.filterIsInstance<UIMessagePart.Image>()
                            ?.map { it.url }
                            ?.filter { it.isNotBlank() }
                            ?.toSet()
                            .orEmpty()
                    },
                )
            )
            if (assistant.hasEnabledAgentTeamTool()) {
                addAll(
                    buildSubAgentTools(
                        conversationId = conversationId.toString(),
                        assistantId = assistant.id.toString(),
                        coordinator = subAgentCoordinator,
                        defaultWorkspaceCwd = workspaceCwd,
                    )
                )
            }
            if (LocalToolOption.SemanticSearch in assistant.effectiveLocalTools) {
                if (semanticSearchFactory.isAvailable(settings, assistant)) {
                    add(semanticSearchFactory.build(conversationId, assistant))
                }
            }
            val ownerId = assistant.id.toString()
            if (LocalToolOption.UiScriptManagement in assistant.effectiveLocalTools) {
                addAll(buildUiScriptManagementTools(context, settingsStore, ownerId))
            }
            if (LocalToolOption.AssistantManagement in assistant.effectiveLocalTools) {
                addAll(
                    buildAssistantManagementTools(
                        settingsStore = settingsStore,
                        conversationRepository = conversationRepository,
                        ownerId = ownerId,
                        skillManager = skillManager,
                        workspaceRepository = workspaceRepository,
                        context = context,
                        craftApps = craftStore.manifest.value.apps,
                    )
                )
            }
            if (LocalToolOption.PresetToolManagement in assistant.effectiveLocalTools) {
                addAll(buildSelfBindingTools(settingsStore, conversationRepository, ownerId))
                addAll(
                    buildSelfResourceTools(
                        context = context,
                        store = settingsStore,
                        conversations = conversationRepository,
                        skills = skillManager,
                        mcp = mcpManager,
                        ownerId = ownerId,
                        workspaceRepository = workspaceRepository,
                        preferredWorkspaceId = assistant.workspaceId?.toString(),
                        onWorldbookDeleted = { id -> localTools.deleteWorldbookKnowledge(id) },
                    )
                )
            }
            if (assistant.enableRecentChatsReference) {
                addAll(createConversationTools(conversationRepository, assistant.id))
            }
            if (assistant.memoryMode == AssistantMemoryMode.NORMAL && assistant.enableMemory) {
                addAll(buildMemoryTools(memoryRepository, assistant.memoryId))
            }
            addAll(workspaceTools)
            if (weaveEnabled) {
                addAll(createHistoryToolsIfNeeded(conversationId, conversationRepository, compactionArchive))
            }
            val enabledSkills = assistant.normalizedSkillBindingSets().second
            if (enabledSkills.isNotEmpty()) {
                addAll(
                    createSkillTools(
                        enabledSkills = enabledSkills,
                        allSkills = skillManager.listSkills(),
                    )
                )
            }
            addAll(createCraftToolsIfAvailable(assistant))

            val mcpTools = mcpManager.getAllAvailableTools(assistant)
            val invalidNames = mcpTools
                .map { it.second }
                .distinct()
                .filter { name -> name.isEmpty() || !name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } }
            if (invalidNames.isNotEmpty()) {
                throw InvalidMcpServerNamesException(invalidNames)
            }
            mcpTools.forEach { (serverId, serverName, tool) ->
                add(
                    Tool(
                        name = "mcp__${serverName}__${tool.name}",
                        description = tool.description ?: "",
                        parameters = { tool.inputSchema },
                        needsApproval = { false },
                        execute = { mcpManager.callTool(serverId, tool.name, it.jsonObject) },
                    )
                )
            }
        }
        // 过长的输出必须有界：本地 Rootfs 可读时落盘到 /tool_outputs 供按需回读；
        // 远程工作区或无工作区时只保留头尾预览并告诉模型缩小请求范围，避免把完整输出塞进上下文。
        val canReadToolOutputs = workspaceTools.isNotEmpty() &&
            assistant.workspaceId?.let { workspaceRepository.getById(it.toString()) }?.capabilities()?.rootfs == true
        val spillDir = if (weaveEnabled && canReadToolOutputs) rtkSpillDir else null
        val withRtk = if (weaveEnabled) {
            tools.map { tool ->
                if (RtkToolAdapter.isEligibleTool(tool.name)) {
                    withRtkCompression(tool, conversationId.toString(), spillDir)
                } else {
                    tool
                }
            }
        } else {
            tools
        }
        val finalTools = withRtk.map { tool -> withOutputTruncation(tool, canReadToolOutputs) }
        if (registerSubAgentTools) {
            subAgentToolRegistry.register(conversationId.toString(), finalTools)
        }
        return finalTools
    }

    private fun withRtkCompression(tool: Tool, conversationId: String, spillDir: File?): Tool {
        val execute = tool.execute
        return tool.copy(execute = { args ->
            val output = execute(args)
            runCatching {
                val command = runCatching {
                    args.jsonObject["command"]?.jsonPrimitive?.content
                }.getOrNull()
                val result = RtkToolAdapter.compress(tool.name, output, spillDir, RtkConfig(), command)
                result.report?.let { report ->
                    rtkStats.record(
                        tool = tool.name,
                        beforeBytes = report.beforeBytes,
                        afterBytes = report.afterBytes,
                        savedTokens = result.savedTokens,
                        conversationId = conversationId,
                    )
                }
                result.parts
            }.getOrDefault(output)
        })
    }

    private fun withOutputTruncation(tool: Tool, canSpill: Boolean): Tool {
        if (tool.name in TOOLS_WITHOUT_OUTPUT_TRUNCATION) return tool
        val execute = tool.execute
        return tool.copy(execute = { truncateOutput(execute(it), canSpill) })
    }

    private fun truncateOutput(output: List<UIMessagePart>, canSpill: Boolean): List<UIMessagePart> {
        val textParts = output.filterIsInstance<UIMessagePart.Text>()
        val totalChars = textParts.sumOf { it.text.length }
        if (totalChars <= MAX_TOOL_OUTPUT_CHARS) return output

        val fullText = textParts.joinToString("\n") { it.text }
        val spillFileName = if (canSpill) {
            val fileName = "${Uuid.random()}.txt"
            Log.i(TAG, "truncateOutput: saving $totalChars chars to $fileName")
            val outputDir = File(context.filesDir, FileFolders.TOOL_OUTPUTS).apply { mkdirs() }
            runCatching {
                File(outputDir, fileName).writeText(fullText)
                fileName
            }.getOrNull()
        } else {
            null
        }

        return listOf(
            UIMessagePart.Text(
                buildString {
                    appendLine("[Tool output truncated: $totalChars characters total]")
                    if (spillFileName != null) {
                        appendLine("Full output saved to: /tool_outputs/$spillFileName")
                        appendLine("Use shell to read: `cat /tool_outputs/$spillFileName`")
                        appendLine("Use shell to search: `grep \"pattern\" /tool_outputs/$spillFileName`")
                    } else {
                        appendLine("The full output was omitted to keep tool results bounded. Narrow the request or read a smaller range; do not repeat the same oversized call.")
                    }
                    appendLine()
                    append(fullText.take(TOOL_OUTPUT_PREVIEW_CHARS))
                    appendLine()
                    appendLine(
                        "… [omitted ${totalChars - TOOL_OUTPUT_PREVIEW_CHARS * 2} characters] …"
                    )
                    append(fullText.takeLast(TOOL_OUTPUT_PREVIEW_CHARS))
                }
            )
        ) + output.filter { it !is UIMessagePart.Text }
    }

    private suspend fun createWorkspaceToolsIfReady(
        workspaceId: String?,
        cwd: String?,
        conversationId: Uuid,
    ): List<Tool> {
        if (workspaceId.isNullOrBlank()) return emptyList()
        val workspace = workspaceRepository.getById(workspaceId) ?: return emptyList()
        if (workspace.shellStatus != WorkspaceShellStatus.READY.name) {
            Log.d(
                TAG,
                "createWorkspaceToolsIfReady: skip workspace tools, workspace=$workspaceId, status=${workspace.shellStatus}"
            )
            return emptyList()
        }
        return createWorkspaceTools(workspaceId, workspaceRepository, cwd, conversationId, backgroundShellManager)
    }

    /**
     * 子代理可以用自己的 workspace_cwd 重建工作区工具，替换继承自主会话的默认目录。
     * 仅当工作区已就绪且确实提供了不同目录时才重建；失败时保留原工具，不影响派遣。
     */
    suspend fun workspaceToolsForSubAgent(
        assistantId: String,
        conversationId: Uuid,
        workspaceCwd: String?,
    ): List<Tool> {
        if (workspaceCwd.isNullOrBlank()) return emptyList()
        val assistant = settingsStore.awaitLoaded().assistants
            .firstOrNull { it.id.toString() == assistantId }
            ?: return emptyList()
        return runCatching {
            createWorkspaceToolsIfReady(assistant.workspaceId?.toString(), workspaceCwd.trim(), conversationId)
        }.getOrDefault(emptyList())
    }

    /**
     * Craft 工具在“助手启用了对应 app + 该 app 已安装”时加入。
     * 工作区在每次调用时再解析, 因此尚未安装 Rootfs 时工具仍然可见, 调用会返回可操作的错误。
     */
    private suspend fun createCraftToolsIfAvailable(assistant: Assistant): List<Tool> {
        val enabled = enabledCraftAppIds(
            options = assistant.localTools,
            apps = craftStore.manifest.value.apps,
        )
        if (enabled.isEmpty()) return emptyList()
        return CraftTools(
            store = craftStore,
            runner = craftRunner,
            catalog = craftCatalog,
            workspaceRepository = workspaceRepository,
            preferredWorkspaceId = assistant.workspaceId?.toString(),
            enabledAppIds = enabled,
        ).build()
    }
}

/** Applies the active request's conversation-scoped fields and intersects live binding permissions. */
internal fun Assistant.withDynamicToolAuthorizationFrom(current: Assistant): Assistant? {
    if (id != current.id || memoryMode != AssistantMemoryMode.NORMAL || current.memoryMode != AssistantMemoryMode.NORMAL) {
        return null
    }
    val snapshotSkills = normalizedSkillBindingSets()
    val currentSkills = current.normalizedSkillBindingSets()
    return copy(
        localTools = effectiveLocalTools.filter { it in current.effectiveLocalTools },
        enableWebSearch = enableWebSearch && current.enableWebSearch,
        enableMemory = enableMemory && current.enableMemory,
        enableRecentChatsReference = enableRecentChatsReference && current.enableRecentChatsReference,
        mcpServers = mcpServers intersect current.mcpServers,
        lorebookIds = lorebookIds intersect current.lorebookIds,
        boundSkills = snapshotSkills.first intersect currentSkills.first,
        enabledSkills = snapshotSkills.second intersect currentSkills.second,
    )
}

internal fun Assistant.hasEnabledAgentTeamTool(): Boolean =
    memoryMode == AssistantMemoryMode.NORMAL && LocalToolOption.AgentTeam in effectiveLocalTools
