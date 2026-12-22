package me.rerere.rikkahub.data.ai.tools.local

import android.content.Context
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ToolChoiceMode
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.craft.CraftApp
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantArchive
import me.rerere.rikkahub.data.model.AssistantRevision
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.data.model.LuzzyPresetRules
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.model.withTimeInfoEnabled
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.hasSkillBinding
import me.rerere.rikkahub.data.skills.normalizedSkillBindingSets
import me.rerere.rikkahub.data.skills.withNormalizedSkillBinding
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.uuid.Uuid

fun buildAssistantManagementTools(
    settingsStore: SettingsStore,
    conversationRepository: ConversationRepository,
    ownerId: String,
    skillManager: SkillManager,
    workspaceRepository: WorkspaceRepository? = null,
    context: Context? = null,
    craftApps: List<CraftApp> = emptyList(),
): List<Tool> {
    val scope = RoleToolScope(settingsStore, conversationRepository, ownerId, LocalToolOption.AssistantManagement)
    val loadedCraftApps by lazy {
        craftApps.ifEmpty { context?.let(LocalToolCatalog::loadCraftApps).orEmpty() }
    }
    val localToolDisplay: (LocalToolOption) -> LocalToolDisplayInfo? = { option ->
        LocalToolCatalog.displayInfo(option, context = context, craftApps = loadedCraftApps)
    }
    suspend fun workspaceNames(): Map<Uuid, String> {
        val repo = workspaceRepository ?: return emptyMap()
        return runCatching {
            repo.listFlow().first().mapNotNull { workspace ->
                runCatching { Uuid.parse(workspace.id) }.getOrNull()?.let { it to workspace.name }
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    suspend fun installedSkillsMap(): Map<String, String> =
        skillManager.listSkills().associate { it.name to it.description }

    suspend fun workspaceIds(): Set<Uuid>? {
        val repo = workspaceRepository ?: return null
        return runCatching {
            repo.listFlow().first().mapNotNull { runCatching { Uuid.parse(it.id) }.getOrNull() }.toSet()
        }.getOrNull()
    }

    suspend fun assistantPatchAsync(
        args: JsonObject,
        settings: Settings,
        target: Assistant,
    ): AssistantPatchOutcome = target.applyAssistantPatch(
        settings = settings,
        args = args,
        installedSkills = skillManager.listSkills().mapTo(hashSetOf()) { it.name },
        availableWorkspaceIds = workspaceIds(),
    )

    return listOf(
        roleTool(
            name = "assistant_list",
            description = "列出当前工具可管理的活动角色；鹿溪可管理全部角色，其他角色仅能管理自己。" +
                "可选包含已归档/停用/已删除快照。",
            properties = mapOf(
                "include_archived" to field("boolean", "是否包含归档、停用和删除快照，默认 false。"),
                "include_details" to field("boolean", "是否返回完整字段快照，默认 false。"),
            ),
        ) { args ->
            val settings = scope.readSettings()
            val includeArchived = args.bool("include_archived") ?: false
            val includeDetails = args.bool("include_details") ?: false
            val visible = scope.visibleRoles(settings)
            val archives = if (!includeArchived) {
                emptyList()
            } else if (scope.isDeerCaller) {
                settings.archivedAssistants
            } else {
                settings.archivedAssistants.filter { it.assistant.id == scope.callerId }
            }
            val skills = installedSkillsMap()
            val workspaces = workspaceNames()
            buildJsonObject {
                put("roles", JsonArray(visible.map { assistant ->
                    if (includeDetails) {
                        assistant.toFullJson(
                            settings,
                            skills,
                            workspaces,
                            includeFieldMetadata = false,
                            localToolDisplay = localToolDisplay,
                        )
                    } else {
                        assistantSummary(assistant, localToolDisplay)
                    }
                }))
                put("count", visible.size)
                put("archived", JsonArray(archives.map { archive ->
                    assistantArchiveJson(
                        archive,
                        settings,
                        includeSnapshot = includeDetails,
                        localToolDisplay = localToolDisplay,
                    )
                }))
                put("archived_count", archives.size)
                put("can_manage_all_roles", scope.isDeerCaller)
            }
        },
        roleTool(
            name = "assistant_get",
            description = "读取角色完整详情：展示信息、提示词、模型、推理与采样、上下文、记忆、" +
                "工具策略、全部绑定、解析后的绑定名称、字段元数据、工作区和历史数量。" +
                "local_tools 为内部 id；向用户说明工具时优先使用 local_tools_resolved / available_local_tools 中的 display_name。",
            properties = targetProperties + mapOf(
                "include_field_metadata" to field("boolean", "是否包含字段元数据，默认 true。"),
            ),
        ) { args ->
            val settings = scope.readSettings()
            val target = scope.target(settings, args)
            val includeMetadata = args.bool("include_field_metadata") ?: true
            val historyCount = settings.assistantRevisions.count { it.assistantId == target.id }
            target.toFullJson(
                settings = settings,
                installedSkills = installedSkillsMap(),
                workspaceNames = workspaceNames(),
                includeFieldMetadata = includeMetadata,
                historyCount = historyCount,
                localToolDisplay = localToolDisplay,
            )
        },
        roleTool(
            name = "assistant_field_schema",
            description = "列出助手全部可编辑字段的类型、可空性、范围/枚举约束、默认值语义、可编辑边界和修改影响。",
        ) { _ ->
            buildJsonObject {
                put("fields", JsonArray(assistantFieldSchemaJson()))
                put("fixed_for_builtin", JsonArray(assistantFixedBuiltInFields.sorted().map(::JsonPrimitive)))
                put("null_semantics", "省略字段保持原值；声明可空的字段传 null 清除/跟随全局；字符串提示词传空串清空；数组传 [] 清空绑定，数组字段传 null 会被拒绝。")
                put("batch_semantics", "assistant_update 为原子字段补丁；任一字段校验失败则不写入。")
            }
        },
        roleTool(
            name = "assistant_model_list",
            description = "列出已配置供应商中的模型目录及能力信息（聊天/图像/嵌入、上下文、模态、工具/推理能力），" +
                "并说明字段兼容性和不可选原因。只读本地配置，不发起网络请求。",
            properties = mapOf(
                "type" to field("string", "按模型类型筛选。", "CHAT", "IMAGE", "EMBEDDING"),
                "provider" to field("string", "按供应商名称或 UUID 筛选。"),
            ),
        ) { args ->
            val settings = scope.readSettings()
            val type = args.string("type")?.uppercase()?.let { raw ->
                ModelType.entries.firstOrNull { it.name == raw }
                    ?: invalid("type must be CHAT, IMAGE or EMBEDDING.")
            }
            val models = assistantModelCatalog(
                settings = settings,
                typeFilter = type,
                providerFilter = args.string("provider"),
            )
            buildJsonObject {
                put("models", JsonArray(models))
                put("count", models.size)
                put("source", "configured_providers_only")
                put(
                    "compatibility_note",
                    "只有 type=CHAT 的模型可绑定为 chat_model_id；只有 type=EMBEDDING 的模型可绑定为 memory_embedding_model_id。",
                )
            }
        },
        roleTool(
            name = "assistant_binding_options",
            description = "返回可绑定资源目录：本地工具、Skill、MCP、预设、世界书、标签、工作区、聊天与嵌入模型。" +
                "local_tools 每项包含内部 id/key、前端实际 display_name、subtitle、category 和 enabled。" +
                "写接口传 id/key；向用户提及工具名称时优先使用 display_name。",
            properties = mapOf(
                "kind" to field(
                    "string",
                    "可选，仅返回指定类别。",
                    "local_tools", "skills", "mcp_servers", "presets", "lorebooks",
                    "tags", "workspaces", "models",
                ),
                "assistant_id" to field(
                    "string",
                    "可选：用于计算 local_tools.enabled 的目标角色 UUID，默认当前调用角色。",
                ),
            ),
        ) { args ->
            val settings = scope.readSettings()
            val kind = args.string("kind")
            val enabledTools = scope.target(settings, args).effectiveLocalTools.toSet()
            fun localToolEntry(option: LocalToolOption, enabled: Boolean): JsonObject {
                val display = localToolDisplay(option)
                return buildJsonObject {
                    put("key", option.assistantToolKey())
                    put("name", option::class.simpleName ?: option.assistantToolKey())
                    display?.let { info ->
                        put("id", info.id)
                        put("display_name", info.displayName)
                        info.subtitle?.takeIf { it.isNotBlank() }?.let { put("subtitle", it) }
                        put("category", info.category)
                    }
                    put("enabled", enabled)
                }
            }
            val localToolsJson = JsonArray(assistantAllToolOptions.distinct().map { option ->
                localToolEntry(option, option in enabledTools)
            })
            val enabledLocalToolsJson = JsonArray(assistantAllToolOptions.distinct()
                .filter { it in enabledTools }
                .map { option -> localToolEntry(option, enabled = true) })
            val all = buildJsonObject {
                put("local_tools", localToolsJson)
                put("local_tools_resolved", enabledLocalToolsJson)
                put("available_local_tools", localToolsJson)
                put("skills", JsonArray(skillManager.listSkills().map { skill ->
                    buildJsonObject {
                        put("name", skill.name)
                        put("description", skill.description)
                        put("built_in", skill.builtin)
                        put("source", if (skill.builtin) "builtin" else "user")
                    }
                }))
                put("mcp_servers", JsonArray(settings.mcpServers.map { server ->
                    buildJsonObject {
                        put("id", server.id.toString())
                        put("name", server.commonOptions.name)
                        put("enabled", server.commonOptions.enable)
                        put("tool_count", server.commonOptions.tools.size)
                    }
                }))
                put("presets", JsonArray(LuzzyPresetRules.visible(settings.modeInjections).map { preset ->
                    buildJsonObject {
                        put("id", preset.id.toString())
                        put("name", preset.name)
                        put("enabled", preset.enabled)
                    }
                }))
                put("lorebooks", JsonArray(settings.lorebooks.map { book ->
                    buildJsonObject {
                        put("id", book.id.toString())
                        put("name", book.name)
                        put("enabled", book.enabled)
                        put("entry_count", book.entries.size)
                    }
                }))
                put("tags", JsonArray(settings.assistantTags.map { tag ->
                    buildJsonObject {
                        put("id", tag.id.toString())
                        put("name", tag.name)
                    }
                }))
                val workspaces = workspaceRepository?.let { repo ->
                    runCatching {
                        repo.listFlow().first().map { workspace ->
                            buildJsonObject {
                                put("id", workspace.id)
                                put("name", workspace.name)
                                put("type", workspace.type)
                                put("shell_status", workspace.shellStatus)
                            }
                        }
                    }.getOrDefault(emptyList())
                }.orEmpty()
                put("workspaces", JsonArray(workspaces))
                put("models", JsonArray(assistantModelCatalog(settings)))
                put("workspace_discovery_available", workspaceRepository != null)
                put("presets_locked_for_builtin", true)
            }
            if (kind == null) {
                all
            } else if (kind == "local_tools") {
                JsonObject(
                    mapOf(
                        "local_tools" to localToolsJson,
                        "local_tools_resolved" to enabledLocalToolsJson,
                        "available_local_tools" to localToolsJson,
                    )
                )
            } else {
                val selected = all[kind] ?: toolFailure(
                    "invalid_argument",
                    "不支持的绑定目录类型：$kind",
                    "field" to "kind",
                    "allowed" to listOf(
                        "local_tools", "skills", "mcp_servers", "presets", "lorebooks",
                        "tags", "workspaces", "models",
                    ),
                )
                JsonObject(mapOf(kind to selected))
            }
        },
        roleTool(
            name = "assistant_create",
            description = "创建自定义角色。支持完整字段、头像、简介、模型、采样、记忆、工具、绑定、工作区、背景、" +
                "正则和自定义请求头/请求体；保存前校验字段。",
            properties = mapOf("id" to field("string", "可选指定新角色 UUID。")) +
                ("name" to field("string", "角色名称（必填）。")) +
                assistantPatchProperties +
                mapOf(
                    "activate" to field("boolean", "创建后是否设为当前角色，默认 false。"),
                    "dry_run" to field("boolean", "仅校验并返回预览，默认 false。"),
                ),
            required = listOf("name"),
        ) { args ->
            if (!scope.isDeerCaller) {
                toolFailure("permission_denied", "只有鹿溪默认助手可以创建新的全局角色")
            }
            val settings = scope.readSettings()
            val id = args.uuid("id") ?: Uuid.random()
            if (settings.assistants.any { it.id == id }) {
                toolFailure("already_exists", "角色 UUID 已存在", "id" to id.toString())
            }
            val blank = Assistant(
                id = id,
                name = "",
                isBuiltIn = false,
            )
            val outcome = assistantPatchAsync(args, settings, blank)
            if (outcome.assistant.name.isBlank()) {
                toolFailure("invalid_argument", "name 必填且不能为空", "field" to "name")
            }
            val activate = args.bool("activate") ?: false
            val dryRun = args.bool("dry_run") ?: false
            if (dryRun) {
                return@roleTool buildJsonObject {
                    put("dry_run", true)
                    put("valid", true)
                    put("would_create", true)
                    put("warnings", JsonArray(outcome.warnings.map(::JsonPrimitive)))
                    put(
                        "preview",
                        outcome.assistant.toFullJson(
                            settings,
                            installedSkillsMap(),
                            workspaceNames(),
                            localToolDisplay = localToolDisplay,
                        ),
                    )
                }
            }
            val saved = scope.mutate { current ->
                if (current.assistants.any { it.id == id }) {
                    toolFailure("already_exists", "角色 UUID 已存在")
                }
                current.copy(
                    assistants = current.assistants + outcome.assistant,
                    assistantId = if (activate) id else current.assistantId,
                )
            }
            val finalAssistant = saved.assistants.firstOrNull { it.id == id } ?: outcome.assistant
            buildJsonObject {
                put("created", true)
                put("activated", activate)
                put(
                    "modified_fields",
                    JsonArray(assistantChangedFields(blank, finalAssistant).map(::JsonPrimitive)),
                )
                put("assistant", finalAssistant.toFullJson(
                    saved,
                    installedSkillsMap(),
                    workspaceNames(),
                    localToolDisplay = localToolDisplay,
                ))
                put("warnings", JsonArray(outcome.warnings.map(::JsonPrimitive)))
            }
        },
        roleTool(
            name = "assistant_duplicate",
            description = "复制一个可访问角色为新的自定义角色。复制全部配置与绑定，不复制内置标记、图片头像、" +
                "记忆文件或历史会话；新角色默认固定记忆模式选择。",
            properties = targetProperties + mapOf(
                "new_name" to field("string", "副本名称，默认「原名（副本）」。"),
                "activate" to field("boolean", "复制后是否设为当前角色，默认 false。"),
                "dry_run" to field("boolean", "仅校验并返回预览，默认 false。"),
            ),
        ) { args ->
            if (!scope.isDeerCaller) {
                toolFailure("permission_denied", "只有鹿溪默认助手可以复制并创建新的全局角色")
            }
            val settings = scope.readSettings()
            val source = scope.target(settings, args)
            val newName = (args.string("new_name") ?: "${source.name}（副本）").trim()
            if (newName.isBlank() || newName.length > 120) {
                toolFailure("invalid_argument", "new_name 长度必须为 1-120 字符", "field" to "new_name")
            }
            val copied = source.copy(
                id = Uuid.random(),
                name = newName,
                avatar = if (source.avatar is Avatar.Image) Avatar.Dummy else source.avatar,
                isBuiltIn = false,
                defaultEmbeddingPicked = false,
                builtInSkillsSeen = emptySet(),
                memoryModeChosen = true,
            )
            val activate = args.bool("activate") ?: false
            val dryRun = args.bool("dry_run") ?: false
            if (dryRun) {
                return@roleTool buildJsonObject {
                    put("dry_run", true)
                    put("valid", true)
                    put("would_create", true)
                    put("source_id", source.id.toString())
                    put(
                        "preview",
                        copied.toFullJson(
                            settings,
                            installedSkillsMap(),
                            workspaceNames(),
                            localToolDisplay = localToolDisplay,
                        ),
                    )
                }
            }
            val saved = scope.mutate { current ->
                current.copy(
                    assistants = current.assistants + copied,
                    assistantId = if (activate) copied.id else current.assistantId,
                )
            }
            val finalCopied = saved.assistants.firstOrNull { it.id == copied.id } ?: copied
            buildJsonObject {
                put("duplicated", true)
                put("source_id", source.id.toString())
                put("activated", activate)
                put(
                    "modified_fields",
                    JsonArray((listOf("id") + assistantChangedFields(source, finalCopied)).distinct().map(::JsonPrimitive)),
                )
                put(
                    "assistant",
                    finalCopied.toFullJson(
                        saved,
                        installedSkillsMap(),
                        workspaceNames(),
                        localToolDisplay = localToolDisplay,
                    ),
                )
            }
        },
        roleTool(
            name = "assistant_update",
            description = "对可访问角色做字段级补丁；省略字段保持原值。" +
                "可空字段传 null 清除或恢复跟随全局；system_prompt 传空串或 null 清空；绑定数组传 [] 清空。" +
                "内置角色固定字段只读（见 assistant_field_schema）。dry_run=true 返回差异预览；" +
                "实际保存前自动记录版本历史。修改 local_tools 时传内部 id/key；向用户提及工具名称时使用 display_name。",
            properties = targetProperties + assistantPatchProperties + revisionGuardProps + mapOf(
                "dry_run" to field("boolean", "仅校验并预览差异，默认 false。"),
                "record_history" to field("boolean", "保存前记录旧版本，默认 true。"),
            ),
        ) { args ->
            val patchArgKeys = args.keys.filter {
                it != "assistant_id" && it != "dry_run" && it != "record_history" &&
                    it != "expected_revision"
            }
            if (patchArgKeys.isEmpty()) {
                toolFailure("invalid_argument", "至少提供一个要修改的字段")
            }
            val settings = scope.readSettings()
            val target = scope.target(settings, args)
            checkExpectedRevision(args, target)
            val outcome = assistantPatchAsync(args, settings, target)
            val dryRun = args.bool("dry_run") ?: false
            val recordHistory = args.bool("record_history") ?: true
            val skills = installedSkillsMap()
            val workspaces = workspaceNames()
            if (dryRun) {
                return@roleTool buildJsonObject {
                    put("dry_run", true)
                    put("revision", assistantConfigRevision(target))
                    put("would_write", outcome.changedFields.isNotEmpty())
                    put("changed", outcome.changedFields.isNotEmpty())
                    put("modified_fields", JsonArray(outcome.changedFields.map(::JsonPrimitive)))
                    put("validation", obj("valid" to true, "issues" to emptyList<Any>()))
                    put("warnings", JsonArray(outcome.warnings.map(::JsonPrimitive)))
                    put("before", target.toFullJson(settings, skills, workspaces, includeFieldMetadata = false, localToolDisplay = localToolDisplay))
                    put("after_preview", outcome.assistant.toFullJson(settings, skills, workspaces, includeFieldMetadata = false, localToolDisplay = localToolDisplay))
                }
            }
            val workspaceIdSet = workspaceIds()
            val transaction = scope.updateWithHistory(
                args = args,
                reason = "assistant_update",
                recordHistory = recordHistory,
            ) { currentSettings, latestTarget ->
                checkExpectedRevision(args, latestTarget)
                val latestOutcome = latestTarget.applyAssistantPatch(
                    settings = currentSettings,
                    args = args,
                    installedSkills = skillManager.listSkills().mapTo(hashSetOf()) { it.name },
                    availableWorkspaceIds = workspaceIdSet,
                )
                latestOutcome.assistant to latestOutcome
            }
            val finalAssistant = transaction.settings.assistants
                .firstOrNull { it.id == target.id }
                ?: transaction.next
            val finalChangedFields = assistantChangedFields(transaction.previous, finalAssistant)
            buildJsonObject {
                put("updated", finalChangedFields.isNotEmpty())
                put("changed", finalChangedFields.isNotEmpty())
                put("modified_fields", JsonArray(finalChangedFields.map(::JsonPrimitive)))
                put("validation", obj("valid" to true, "issues" to emptyList<Any>()))
                put("warnings", JsonArray(transaction.warnings.map(::JsonPrimitive)))
                put("before", transaction.previous.toFullJson(settings, skills, workspaces, includeFieldMetadata = false, localToolDisplay = localToolDisplay))
                put("assistant", finalAssistant.toFullJson(
                    transaction.settings,
                    skills,
                    workspaces,
                    historyCount = transaction.settings.assistantRevisions.count { it.assistantId == target.id },
                    localToolDisplay = localToolDisplay,
                ))
                put("revision", assistantConfigRevision(finalAssistant))
                put("history_revision", transaction.revisionId)
            }
        },
        roleTool(
            name = "assistant_binding_remove",
            description = "解绑角色的单个本地工具、Skill、MCP、预设、世界书、UI 脚本或快捷消息，不删除资源本身；" +
                "显示前后绑定和影响。内置角色固定工具与预设不可移除；世界书绑定可调整。dry_run=true 仅预览。",
            properties = targetProperties + revisionGuardProps + mapOf(
                "kind" to field(
                    "string",
                    "绑定类型。",
                    "local_tool", "skill", "mcp", "preset", "lorebook", "ui_script", "quick_message",
                ),
                "id" to field("string", "资源 key、名称或 UUID。"),
                "dry_run" to field("boolean", "仅预览，默认 false。"),
            ),
            required = listOf("kind", "id"),
        ) { args ->
            val kind = args.string("kind") ?: invalid("kind is required.")
            val resourceId = args.string("id")?.trim()?.takeIf { it.isNotEmpty() }
                ?: invalid("id is required.")
            val dryRun = args.bool("dry_run") ?: false
            val settings = scope.readSettings()
            val target = scope.target(settings, args)
            checkExpectedRevision(args, target)
            val outcome = removeAssistantBinding(settings, target, kind, resourceId)
            val skills = installedSkillsMap()
            val workspaces = workspaceNames()
            var finalOutcome = outcome
            var finalSettings = settings
            if (!dryRun && outcome.changedFields.isNotEmpty()) {
                val transaction = scope.updateWithHistory(
                    args,
                    "assistant_binding_remove",
                    recordHistory = true,
                ) { _, latest ->
                    checkExpectedRevision(args, latest)
                    val latestOutcome = removeAssistantBinding(
                        settings = settings,
                        target = latest,
                        kind = kind,
                        resourceId = resourceId,
                    )
                    finalOutcome = latestOutcome
                    latestOutcome.assistant to latestOutcome
                }
                finalSettings = transaction.settings
            }
            val finalAssistant = if (!dryRun && outcome.changedFields.isNotEmpty()) {
                finalSettings.assistants.firstOrNull { it.id == target.id } ?: finalOutcome.assistant
            } else {
                target
            }
            val finalFields = if (!dryRun && outcome.changedFields.isNotEmpty()) {
                assistantChangedFields(target, finalAssistant)
            } else {
                outcome.changedFields
            }
            buildJsonObject {
                put("dry_run", dryRun)
                put("unbound", !dryRun && finalFields.isNotEmpty())
                put("changed", finalFields.isNotEmpty())
                put("modified_fields", JsonArray(finalFields.map(::JsonPrimitive)))
                put("before", target.toFullJson(settings, skills, workspaces, includeFieldMetadata = false, localToolDisplay = localToolDisplay))
                put(
                    if (dryRun) "after_preview" else "assistant",
                    (if (dryRun) finalOutcome.assistant else finalAssistant).toFullJson(
                        if (dryRun) settings else finalSettings,
                        skills,
                        workspaces,
                        includeFieldMetadata = false,
                        localToolDisplay = localToolDisplay,
                    ),
                )
                put("revision", assistantConfigRevision(finalAssistant))
                put("resource_deleted", false)
            }
        },
        roleTool(
            name = "assistant_archive",
            description = "归档一个自定义角色：从活动列表移除并保存完整快照，可稍后用 assistant_restore 恢复。" +
                "内置角色不可归档；不能归档最后一个活动角色。返回影响到的会话数量。",
            properties = targetProperties + revisionGuardProps + mapOf(
                "reason" to field("string", "归档原因。"),
                "dry_run" to field("boolean", "仅预览影响，默认 false。"),
            ),
        ) { args ->
            archiveAssistant(scope, conversationRepository, args, kind = "archived", localToolDisplay = localToolDisplay)
        },
        roleTool(
            name = "assistant_disable",
            description = "停用一个自定义角色（可恢复的归档态），将其从活动角色列表移除并保留完整配置快照；" +
                "可用 assistant_restore 重新启用。内置角色不可停用。",
            properties = targetProperties + revisionGuardProps + mapOf(
                "reason" to field("string", "停用原因。"),
                "dry_run" to field("boolean", "仅预览影响，默认 false。"),
            ),
        ) { args ->
            archiveAssistant(scope, conversationRepository, args, kind = "disabled", localToolDisplay = localToolDisplay)
        },
        roleTool(
            name = "assistant_restore",
            description = "从归档、停用或删除快照恢复自定义角色。仅鹿溪（默认助手）可执行全局恢复；" +
                "恢复后角色使用原 UUID，历史会话可重新关联。",
            properties = mapOf(
                "archive_id" to field("string", "assistant_list(include_archived=true) 返回的 archive_id。"),
                "activate" to field("boolean", "恢复后是否设为当前角色，默认 false。"),
                "dry_run" to field("boolean", "仅预览恢复后的配置与依赖检查，默认 false。"),
            ),
            required = listOf("archive_id"),
        ) { args ->
            if (!scope.isDeerCaller) {
                toolFailure("permission_denied", "只有鹿溪默认助手可以恢复归档角色")
            }
            val archiveId = args.string("archive_id")?.trim()?.takeIf { it.isNotEmpty() }
                ?: invalid("archive_id is required.")
            val settings = scope.readSettings()
            val archive = settings.archivedAssistants.firstOrNull { it.id == archiveId }
                ?: toolFailure("not_found", "归档快照不存在", "archive_id" to archiveId)
            if (settings.assistants.any { it.id == archive.assistant.id }) {
                toolFailure(
                    "already_exists",
                    "具有相同 UUID 的活动角色已存在，无法恢复该快照",
                    "assistant_id" to archive.assistant.id.toString(),
                )
            }
            val activate = args.bool("activate") ?: false
            val dryRun = args.bool("dry_run") ?: false
            val installedSkills = installedSkillsMap().keys
            val availableWorkspaces = workspaceIds()
            val plan = planAssistantRestore(
                settings = settings,
                current = archive.assistant.copy(isBuiltIn = false),
                candidate = archive.assistant.copy(isBuiltIn = false),
                installedSkills = installedSkills,
                availableWorkspaceIds = availableWorkspaces,
            )
            val restored = plan.assistant
            if (dryRun) {
                return@roleTool buildJsonObject {
                    put("dry_run", true)
                    put("restored", false)
                    put("would_restore", true)
                    put("restored_from_kind", archive.kind)
                    put("modified_fields", JsonArray(listOf("status").map(::JsonPrimitive)))
                    put("warnings", JsonArray(plan.warnings.map(::JsonPrimitive)))
                    put("removed_references", JsonArray(plan.removedReferences.map(::JsonPrimitive)))
                    put("snapshot", restored.toFullJson(settings, installedSkillsMap(), workspaceNames(), localToolDisplay = localToolDisplay))
                    put("assistant", restored.toFullJson(settings, installedSkillsMap(), workspaceNames(), localToolDisplay = localToolDisplay))
                }
            }
            var actualPlan = plan
            val saved = scope.mutate { current ->
                if (current.archivedAssistants.none { it.id == archiveId }) {
                    toolFailure("not_found", "归档快照已被移除")
                }
                val latestPlan = planAssistantRestore(
                    settings = current,
                    current = archive.assistant.copy(isBuiltIn = false),
                    candidate = archive.assistant.copy(isBuiltIn = false),
                    installedSkills = installedSkills,
                    availableWorkspaceIds = availableWorkspaces,
                )
                actualPlan = latestPlan
                val latestRestored = latestPlan.assistant
                if (current.assistants.any { it.id == latestRestored.id }) {
                    toolFailure("already_exists", "角色 UUID 已存在")
                }
                current.copy(
                    assistants = current.assistants + latestRestored,
                    archivedAssistants = current.archivedAssistants.filterNot { it.id == archiveId },
                    assistantId = if (activate) latestRestored.id else current.assistantId,
                )
            }
            val finalRestored = saved.assistants.firstOrNull { it.id == restored.id } ?: actualPlan.assistant
            buildJsonObject {
                put("restored", true)
                put("restored_from_kind", archive.kind)
                put("activated", activate)
                put("modified_fields", JsonArray(listOf("status").map(::JsonPrimitive)))
                put("warnings", JsonArray(actualPlan.warnings.map(::JsonPrimitive)))
                put("removed_references", JsonArray(actualPlan.removedReferences.map(::JsonPrimitive)))
                put("assistant", finalRestored.toFullJson(saved, installedSkillsMap(), workspaceNames(), localToolDisplay = localToolDisplay))
            }
        },
        roleTool(
            name = "assistant_delete",
            description = "永久删除一个自定义角色。默认拒绝删除仍有关联会话的角色；传 force=true 才会保留会话。" +
                "默认保存可恢复删除快照到归档列表；dry_run=true 返回影响范围。内置角色与最后一个角色不可删除。",
            properties = targetProperties + revisionGuardProps + mapOf(
                "reason" to field("string", "删除原因。"),
                "force" to field("boolean", "存在会话时仍允许删除（会话将保留），默认 false。"),
                "keep_recovery_copy" to field("boolean", "保存可恢复快照，默认 true。"),
                "dry_run" to field("boolean", "仅预览，默认 false。"),
            ),
        ) { args ->
            val settings = scope.readSettings()
            val target = scope.target(settings, args)
            checkExpectedRevision(args, target)
            rejectProtectedLifecycleTarget(settings, target, "删除")
            val conversations = conversationRepository
                .countConversationsByAssistant()[target.id] ?: 0
            val force = args.bool("force") ?: false
            if (conversations > 0 && !force) {
                toolFailure(
                    "resource_in_use",
                    "角色仍有 $conversations 个关联会话；如需保留会话强制删除请传 force=true",
                    "conversation_count" to conversations,
                    "assistant_id" to target.id.toString(),
                )
            }
            val dryRun = args.bool("dry_run") ?: false
            val keepRecovery = args.bool("keep_recovery_copy") ?: true
            val reason = args.string("reason").orEmpty().take(500)
            if (dryRun) {
                return@roleTool buildJsonObject {
                    put("dry_run", true)
                    put("deleted", false)
                    put("impact", obj(
                        "assistant_id" to target.id.toString(),
                        "name" to target.name,
                        "conversation_count" to conversations,
                        "conversations_preserved" to (conversations > 0),
                        "bound_skills" to target.normalizedSkillBindingSets().first.size,
                        "bound_mcp_servers" to target.mcpServers.size,
                        "bound_lorebooks" to target.lorebookIds.size,
                        "recoverable" to keepRecovery,
                        "memory_mode" to target.memoryMode.name,
                        "memory_retained" to true,
                        "revision" to assistantConfigRevision(target),
                    ))
                    put("snapshot", target.toFullJson(settings, installedSkillsMap(), workspaceNames(), includeFieldMetadata = false, localToolDisplay = localToolDisplay))
                }
            }
            var createdArchive: AssistantArchive? = null
            val saved = scope.mutate { current ->
                val latest = scope.target(current, args)
                checkExpectedRevision(args, latest)
                rejectProtectedLifecycleTarget(current, latest, "删除")
                val archive = AssistantArchive(
                    kind = "deleted",
                    archivedAt = System.currentTimeMillis(),
                    reason = reason,
                    assistant = latest,
                )
                if (keepRecovery) createdArchive = archive
                current.copy(
                    assistants = current.assistants.filterNot { it.id == latest.id },
                    archivedAssistants = if (keepRecovery) {
                        (current.archivedAssistants + archive).takeLast(50)
                    } else {
                        current.archivedAssistants
                    },
                    assistantRevisions = current.assistantRevisions.filterNot { it.assistantId == latest.id },
                    assistantId = if (current.assistantId == latest.id) {
                        current.assistants.firstOrNull { it.id != latest.id }?.id ?: current.assistantId
                    } else {
                        current.assistantId
                    },
                )
            }
            val actualDeleted = createdArchive?.assistant ?: target
            buildJsonObject {
                put("dry_run", false)
                put("deleted", true)
                put("modified_fields", JsonArray(listOf("deleted", "status").map(::JsonPrimitive)))
                put("assistant_id", actualDeleted.id.toString())
                put("conversation_count", conversations)
                put("conversations_preserved", conversations > 0)
                put("recoverable", keepRecovery)
                put("archive_id", createdArchive?.id)
                put("memory_mode", actualDeleted.memoryMode.name)
                put("memory_retained", true)
                put("snapshot", actualDeleted.toFullJson(saved, installedSkillsMap(), workspaceNames(), includeFieldMetadata = false, localToolDisplay = localToolDisplay))
                if (conversations > 0) put("warning", "$conversations 个会话仍保留原 assistant_id，恢复角色后可重新归属。")
            }
        },
        roleTool(
            name = "assistant_history",
            description = "列出指定角色的配置版本历史（每次更新/解绑/恢复前的快照），按时间倒序。" +
                "鹿溪可查询任意角色，其他角色仅能查询自己。",
            properties = targetProperties + mapOf(
                "limit" to field("integer", "返回条数，1-50，默认 20。"),
                "include_snapshot" to field("boolean", "是否包含完整角色快照，默认 false。"),
            ),
        ) { args ->
            val settings = scope.readSettings()
            val targetId = args.uuid("assistant_id") ?: scope.callerId
            if (!scope.isDeerCaller && targetId != scope.callerId) {
                toolFailure("permission_denied", "只能查看自己的角色历史")
            }
            val limit = (args.integer("limit", 1) ?: 20).coerceIn(1, 50)
            val includeSnapshot = args.bool("include_snapshot") ?: false
            val revisions = settings.assistantRevisions
                .filter { it.assistantId == targetId }
                .sortedByDescending { it.createdAt }
                .take(limit)
            buildJsonObject {
                put("assistant_id", targetId.toString())
                put("revisions", JsonArray(revisions.map { revision ->
                    buildJsonObject {
                        put("revision", revision.id)
                        put("assistant_id", revision.assistantId.toString())
                        put("created_at", Instant.ofEpochMilli(revision.createdAt).toString())
                        put("reason", revision.reason)
                        put("changed_fields", JsonArray(revision.changedFields.map(::JsonPrimitive)))
                        if (includeSnapshot) {
                            put("snapshot", revision.assistant.toFullJson(
                                settings,
                                installedSkillsMap(),
                                workspaceNames(),
                                includeFieldMetadata = false,
                                localToolDisplay = localToolDisplay,
                            ))
                        }
                    }
                }))
                put("count", revisions.size)
            }
        },
        roleTool(
            name = "assistant_restore_revision",
            description = "将活动角色配置恢复到指定历史 revision。恢复前会再次记录当前版本；" +
                "dry_run=true 返回差异预览。角色当前必须处于活动列表。",
            properties = targetProperties + revisionGuardProps + mapOf(
                "revision" to field("string", "assistant_history 返回的 revision ID。"),
                "dry_run" to field("boolean", "仅预览，默认 false。"),
            ),
            required = listOf("revision"),
        ) { args ->
            val revisionId = args.string("revision")?.trim()?.takeIf { it.isNotEmpty() }
                ?: invalid("revision is required.")
            val settings = scope.readSettings()
            val target = scope.target(settings, args)
            checkExpectedRevision(args, target)
            val revision = settings.assistantRevisions.firstOrNull {
                it.id == revisionId && it.assistantId == target.id
            } ?: toolFailure("not_found", "未找到该角色的指定历史版本", "revision" to revisionId)
            val skills = installedSkillsMap()
            val workspaces = workspaceNames()
            val installedSkillNames = skills.keys
            val workspaceIdSet = workspaceIds()
            val plan = planAssistantRestore(
                settings = settings,
                current = target,
                candidate = revision.assistant,
                installedSkills = installedSkillNames,
                availableWorkspaceIds = workspaceIdSet,
            )
            val restored = plan.assistant
            val fields = assistantChangedFields(target, restored)
            val dryRun = args.bool("dry_run") ?: false
            if (dryRun) {
                return@roleTool buildJsonObject {
                    put("dry_run", true)
                    put("would_restore", fields.isNotEmpty())
                    put("modified_fields", JsonArray(fields.map(::JsonPrimitive)))
                    put("warnings", JsonArray(plan.warnings.map(::JsonPrimitive)))
                    put("removed_references", JsonArray(plan.removedReferences.map(::JsonPrimitive)))
                    put("revision", assistantConfigRevision(target))
                    put("before", target.toFullJson(settings, skills, workspaces, includeFieldMetadata = false, localToolDisplay = localToolDisplay))
                    put("after_preview", restored.toFullJson(settings, skills, workspaces, includeFieldMetadata = false, localToolDisplay = localToolDisplay))
                }
            }
            val transaction = scope.updateWithHistory(
                args = args,
                reason = "restore_revision:$revisionId",
                recordHistory = true,
            ) { currentSettings, latest ->
                checkExpectedRevision(args, latest)
                val latestRevision = currentSettings.assistantRevisions.firstOrNull {
                    it.id == revisionId && it.assistantId == latest.id
                } ?: toolFailure("not_found", "历史版本不存在")
                val latestPlan = planAssistantRestore(
                    settings = currentSettings,
                    current = latest,
                    candidate = latestRevision.assistant,
                    installedSkills = installedSkillNames,
                    availableWorkspaceIds = workspaceIdSet,
                )
                latestPlan.assistant to AssistantPatchOutcome(
                    assistant = latestPlan.assistant,
                    changedFields = assistantChangedFields(latest, latestPlan.assistant),
                    warnings = latestPlan.warnings + latestPlan.removedReferences.map { "移除失效引用：$it" },
                )
            }
            val finalRestored = transaction.settings.assistants
                .firstOrNull { it.id == target.id }
                ?: transaction.next
            buildJsonObject {
                put("restored", true)
                put("history_revision", revisionId)
                put("revision", assistantConfigRevision(finalRestored))
                put(
                    "modified_fields",
                    JsonArray(assistantChangedFields(target, finalRestored).map(::JsonPrimitive)),
                )
                put("warnings", JsonArray(transaction.warnings.map(::JsonPrimitive)))
                put("assistant", finalRestored.toFullJson(
                    transaction.settings,
                    skills,
                    workspaces,
                    localToolDisplay = localToolDisplay,
                ))
            }
        },
    )
}

private suspend fun archiveAssistant(
    scope: RoleToolScope,
    conversationRepository: ConversationRepository,
    args: JsonObject,
    kind: String,
    localToolDisplay: ((LocalToolOption) -> LocalToolDisplayInfo?)? = null,
): JsonObject {
    val settings = scope.readSettings()
    val target = scope.target(settings, args)
    checkExpectedRevision(args, target)
    rejectProtectedLifecycleTarget(settings, target, if (kind == "disabled") "停用" else "归档")
    val conversations = conversationRepository.countConversationsByAssistant()[target.id] ?: 0
    val dryRun = args.bool("dry_run") ?: false
    val reason = args.string("reason").orEmpty().take(500)
    if (dryRun) {
        return obj(
            "dry_run" to true,
            "changed" to true,
            "would_archive" to true,
            "kind" to kind,
            "assistant_id" to target.id.toString(),
            "conversation_count" to conversations,
            "conversations_preserved" to true,
            "recoverable" to true,
            "modified_fields" to listOf("status"),
            "snapshot" to target.toFullJson(
                settings,
                includeFieldMetadata = false,
                localToolDisplay = localToolDisplay,
            ),
            "revision" to assistantConfigRevision(target),
        )
    }
    var createdArchive: AssistantArchive? = null
    scope.mutate { current ->
        val latest = scope.target(current, args)
        checkExpectedRevision(args, latest)
        rejectProtectedLifecycleTarget(current, latest, if (kind == "disabled") "停用" else "归档")
        val archive = AssistantArchive(
            kind = kind,
            archivedAt = System.currentTimeMillis(),
            reason = reason,
            assistant = latest,
        )
        createdArchive = archive
        current.copy(
            assistants = current.assistants.filterNot { it.id == latest.id },
            archivedAssistants = (current.archivedAssistants + archive.copy(assistant = latest)).takeLast(50),
            assistantId = if (current.assistantId == latest.id) {
                current.assistants.firstOrNull { it.id != latest.id }?.id ?: current.assistantId
            } else {
                current.assistantId
            },
        )
    }
    val actual = createdArchive?.assistant ?: target
    return obj(
        "dry_run" to false,
        "changed" to true,
        "archived" to (kind == "archived"),
        "disabled" to (kind == "disabled"),
        "kind" to kind,
        "archive_id" to createdArchive?.id,
        "assistant_id" to actual.id.toString(),
        "conversation_count" to conversations,
        "conversations_preserved" to true,
        "recoverable" to true,
        "modified_fields" to listOf("status"),
        "snapshot" to actual.toFullJson(
            scope.readSettings(),
            includeFieldMetadata = false,
            localToolDisplay = localToolDisplay,
        ),
        "warning" to if (target.id == scope.callerId) {
            "已停用/归档当前调用角色；之后的工具调用需由鹿溪或其他角色发起。"
        } else {
            "历史会话保留原 assistant_id，恢复角色后可重新归属。"
        },
    )
}

private fun rejectProtectedLifecycleTarget(settings: Settings, target: Assistant, action: String) {
    if (target.isBuiltIn || target.id == DefaultAssistant.id) {
        toolFailure("read_only", "内置角色不可$action", "assistant_id" to target.id.toString())
    }
    if (settings.assistants.size <= 1) {
        toolFailure("last_role", "不能${action}最后一个活动角色")
    }
}

private fun removeAssistantBinding(
    settings: Settings,
    target: Assistant,
    kind: String,
    resourceId: String,
): AssistantPatchOutcome {
    val locked = target.isBuiltIn || target.id == DefaultAssistant.id
    val updated = when (kind) {
        "local_tool" -> {
            val option = assistantAllToolOptions.firstOrNull { it.assistantToolKey() == resourceId }
                ?: toolFailure("not_found", "未知本地工具：$resourceId", "id" to resourceId)
            if (option !in target.localTools) {
                toolFailure("not_found", "当前角色未开启该本地工具", "id" to resourceId)
            }
            if (locked && target.id == DefaultAssistant.id &&
                (option in FIXED_SYSTEM_TOOLS || option in setOf(
                    LocalToolOption.TimeInfo, LocalToolOption.BilibiliVideo, LocalToolOption.Worldbook,
                ))
            ) {
                toolFailure("read_only", "默认助手固定工具不可解绑", "id" to resourceId)
            }
            val nextTools = target.localTools - option
            val next = target.copy(localTools = nextTools)
            if (option == LocalToolOption.TimeInfo) next.withTimeInfoEnabled(false) else next
        }
        "skill" -> {
            if (!target.hasSkillBinding(resourceId)) toolFailure("not_found", "角色未绑定该 Skill")
            target.withNormalizedSkillBinding(resourceId, bound = false)
        }
        "mcp" -> {
            val id = parseUuid(resourceId) ?: toolFailure("invalid_argument", "MCP id 不是有效 UUID")
            if (id !in target.mcpServers) toolFailure("not_found", "角色未绑定该 MCP")
            target.copy(mcpServers = target.mcpServers - id)
        }
        "preset" -> {
            if (locked) toolFailure("read_only", "内置角色预设绑定已锁定")
            val id = parseUuid(resourceId) ?: toolFailure("invalid_argument", "preset id 不是有效 UUID")
            if (id in LuzzyPresetRules.hiddenInLists) {
                toolFailure("read_only", "该预设由视角设置自动控制，不能单独解绑")
            }
            if (id !in target.modeInjectionIds) toolFailure("not_found", "角色未绑定该预设")
            target.copy(modeInjectionIds = target.modeInjectionIds - id)
        }
        "lorebook" -> {
            val id = parseUuid(resourceId) ?: toolFailure("invalid_argument", "lorebook id 不是有效 UUID")
            if (id !in target.lorebookIds) toolFailure("not_found", "角色未绑定该世界书")
            target.copy(lorebookIds = target.lorebookIds - id)
        }
        "ui_script" -> {
            val id = parseUuid(resourceId) ?: toolFailure("invalid_argument", "ui_script id 不是有效 UUID")
            if (id !in target.uiScriptIds) toolFailure("not_found", "角色未绑定该 UI 脚本")
            target.copy(uiScriptIds = target.uiScriptIds - id)
        }
        "quick_message" -> {
            val id = parseUuid(resourceId) ?: toolFailure("invalid_argument", "quick_message id 不是有效 UUID")
            if (id !in target.quickMessageIds) toolFailure("not_found", "角色未启用该快捷消息")
            target.copy(quickMessageIds = target.quickMessageIds - id)
        }
        else -> toolFailure("invalid_argument", "不支持的绑定类型：$kind")
    }
    val fields = when (kind) {
        "local_tool" -> {
            val before = target.effectiveLocalTools.toSet()
            val after = updated.effectiveLocalTools.toSet()
            if (before != after) listOf("local_tools") else emptyList()
        }
        "skill" -> listOf("skills")
        "mcp" -> listOf("mcp_servers")
        "preset" -> listOf("presets")
        "lorebook" -> listOf("lorebooks")
        "ui_script" -> listOf("ui_scripts")
        "quick_message" -> listOf("quick_messages")
        else -> emptyList()
    }
    return AssistantPatchOutcome(updated, fields)
}

fun buildSelfBindingTools(
    settingsStore: SettingsStore,
    conversationRepository: ConversationRepository,
    ownerId: String,
): List<Tool> {
    val scope = RoleToolScope(settingsStore, conversationRepository, ownerId, LocalToolOption.PresetToolManagement)
    return listOf(
        roleTool("self_binding_list", "List this role's bound presets, skills, MCP servers and lorebooks.") { args ->
            val settings = scope.readSettings()
            val target = scope.target(settings, args)
            buildJsonObject {
                put("assistant_id", target.id.toString())
                put("locked", target.bindingsLocked)
                val presets = LuzzyPresetRules.visible(settings.modeInjections).filter { it.id in target.modeInjectionIds }
                put("presets", JsonArray(presets.map { preset ->
                    buildJsonObject {
                        put("id", preset.id.toString())
                        put("name", preset.name)
                        put("enabled", preset.enabled)
                        put("bound", preset.id in target.modeInjectionIds)
                    }
                }))
                put("lorebooks", JsonArray(settings.lorebooks.filter { it.id in target.lorebookIds }.map { book ->
                    buildJsonObject {
                        put("id", book.id.toString())
                        put("name", book.name)
                        put("enabled", book.enabled)
                        put("entry_count", book.entries.size)
                    }
                }))
                val (boundSkills, enabledSkills) = target.normalizedSkillBindingSets()
                put("skills", JsonArray(boundSkills.sorted().map(::JsonPrimitive)))
                put("enabled_skills", JsonArray(enabledSkills.sorted().map(::JsonPrimitive)))
                put("mcp_servers", JsonArray(settings.mcpServers.filter { it.id in target.mcpServers }.map { server ->
                    buildJsonObject {
                        put("id", server.id.toString())
                        put("name", server.commonOptions.name)
                        put("enabled", server.commonOptions.enable)
                    }
                }))
            }
        },
        removeBindingTool(scope),
    )
}

private val bindingProperties = mapOf(
    "kind" to field("string", "Binding kind.", "preset", "lorebook", "skill", "mcp"),
    "id" to field("string", "Bound resource UUID or skill name."),
)

private fun removeBindingTool(scope: RoleToolScope): Tool {
    return roleTool(
        name = "self_binding_remove",
        description = "Remove one of this role's existing bindings without deleting the resource.",
        properties = bindingProperties + targetProperties,
        required = listOf("kind", "id"),
    ) { args ->
        val target = scope.update(args) { _, role ->
            when (args.string("kind")) {
                "skill" -> {
                    val name = args.string("id")
                    if (name == null || !role.hasSkillBinding(name)) {
                        invalid("The resource is not bound to this role.")
                    }
                    role.withNormalizedSkillBinding(name, bound = false)
                }
                "mcp" -> role.copy(mcpServers = role.mcpServers.removeBound(args.uuid("id")))
                "lorebook" -> role.copy(lorebookIds = role.lorebookIds.removeBound(args.uuid("id")))
                "preset" -> {
                    val id = args.uuid("id")
                    if (id in LuzzyPresetRules.hiddenInLists) invalid("This preset is controlled by the perspective setting.")
                    role.copy(modeInjectionIds = role.modeInjectionIds.removeBound(id))
                }
                else -> invalid("Invalid binding kind.")
            }
        }
        buildJsonObject { put("assistant_id", target.id.toString()) }
    }
}

private fun <T : Any> Set<T>.removeBound(id: T?): Set<T> {
    if (id == null || id !in this) invalid("The resource is not bound to this role.")
    return this - id
}

private val bindingUpdateMutex = Mutex()

private data class AssistantUpdateTransaction(
    val settings: Settings,
    val previous: Assistant,
    val next: Assistant,
    val changedFields: List<String>,
    val warnings: List<String>,
    val revisionId: String?,
)

private class RoleToolScope(
    private val store: SettingsStore,
    private val conversations: ConversationRepository,
    ownerId: String,
    private val option: LocalToolOption,
) {
    val callerId: Uuid = parseUuid(ownerId) ?: toolFailure("invalid_argument", "当前角色 ID 无效")

    val isDeerCaller: Boolean get() = callerId == DefaultAssistant.id

    private fun checkOwner(settings: Settings) {
        val owner = settings.assistants.firstOrNull { it.id == callerId }
        if (owner == null || option !in owner.effectiveLocalTools) {
            toolFailure("permission_denied", "当前角色未开启该管理工具")
        }
    }

    suspend fun readSettings(): Settings = store.awaitLoaded().also(::checkOwner)

    fun visibleRoles(settings: Settings): List<Assistant> = settings.assistants.filter {
        isDeerCaller || it.id == callerId
    }

    fun target(settings: Settings, args: JsonObject): Assistant {
        val id = args.uuid("assistant_id") ?: callerId
        return visibleRoles(settings).firstOrNull { it.id == id }
            ?: toolFailure("permission_denied", "无权访问该角色或角色不存在", "assistant_id" to id.toString())
    }

    suspend fun mutate(transform: (Settings) -> Settings): Settings = bindingUpdateMutex.withLock {
        withContext(NonCancellable) {
            store.update { settings ->
                checkOwner(settings)
                transform(settings)
            }
            store.settingsFlow.value
        }
    }

    suspend fun update(args: JsonObject, transform: (Settings, Assistant) -> Assistant): Assistant =
        bindingUpdateMutex.withLock {
            withContext(NonCancellable) {
                lateinit var previous: Assistant
                lateinit var next: Assistant
                store.update { settings ->
                    checkOwner(settings)
                    previous = target(settings, args)
                    next = transform(settings, previous)
                    settings.copy(assistants = settings.assistants.map { if (it.id == next.id) next else it })
                }
                if (previous.modeInjectionIds != next.modeInjectionIds || previous.lorebookIds != next.lorebookIds) {
                    conversations.syncAssistantInjectionBindings(
                        assistantId = next.id,
                        previousModeInjectionIds = previous.modeInjectionIds,
                        newModeInjectionIds = next.modeInjectionIds,
                        previousLorebookIds = previous.lorebookIds,
                        newLorebookIds = next.lorebookIds,
                    )
                }
                store.settingsFlow.value.assistants.firstOrNull { it.id == next.id }
                    ?: toolFailure("not_found", "目标角色已不存在")
            }
        }

    suspend fun updateWithHistory(
        args: JsonObject,
        reason: String,
        recordHistory: Boolean,
        transform: (Settings, Assistant) -> Pair<Assistant, AssistantPatchOutcome>,
    ): AssistantUpdateTransaction = bindingUpdateMutex.withLock {
        withContext(NonCancellable) {
            lateinit var previous: Assistant
            lateinit var next: Assistant
            lateinit var outcome: AssistantPatchOutcome
            var revisionId: String? = null
            store.update { settings ->
                checkOwner(settings)
                previous = target(settings, args)
                val transformed = transform(settings, previous)
                outcome = transformed.second
                next = transformed.first.copy(id = previous.id)
                var revisions = settings.assistantRevisions
                if (recordHistory && previous != next) {
                    val revision = AssistantRevision(
                        assistantId = previous.id,
                        reason = reason,
                        changedFields = assistantChangedFields(previous, next),
                        assistant = previous,
                    )
                    revisionId = revision.id
                    val others = revisions.filterNot { it.assistantId == previous.id }
                    val own = (revisions.filter { it.assistantId == previous.id } + revision).takeLast(20)
                    revisions = (others + own).takeLast(200)
                }
                settings.copy(
                    assistants = settings.assistants.map { if (it.id == previous.id) next else it },
                    assistantRevisions = revisions,
                )
            }
            if (previous.modeInjectionIds != next.modeInjectionIds || previous.lorebookIds != next.lorebookIds) {
                conversations.syncAssistantInjectionBindings(
                    assistantId = next.id,
                    previousModeInjectionIds = previous.modeInjectionIds,
                    newModeInjectionIds = next.modeInjectionIds,
                    previousLorebookIds = previous.lorebookIds,
                    newLorebookIds = next.lorebookIds,
                )
            }
            AssistantUpdateTransaction(
                settings = store.settingsFlow.value,
                previous = previous,
                next = next,
                changedFields = assistantChangedFields(previous, next),
                warnings = outcome.warnings,
                revisionId = revisionId,
            )
        }
    }
}

private val Assistant.bindingsLocked: Boolean get() = id == DefaultAssistant.id || isBuiltIn

private fun assistantSummary(
    assistant: Assistant,
    localToolDisplay: ((LocalToolOption) -> LocalToolDisplayInfo?)? = null,
): JsonObject = buildJsonObject {
    val enabledTools = assistant.effectiveLocalTools.distinct()
    val resolver: (LocalToolOption) -> LocalToolDisplayInfo? = localToolDisplay ?: { option ->
        LocalToolCatalog.displayInfo(option)
    }
    put("id", assistant.id.toString())
    put("revision", assistantConfigRevision(assistant))
    put("name", assistant.name)
    put("description", assistant.description)
    put("built_in", assistant.bindingsLocked)
    put("avatar", assistant.avatar.toJson())
    put("model_id", assistant.chatModelId?.toString())
    put("role_source", if (assistant.bindingsLocked) "builtin" else "user")
    put("status", "active")
    put("local_tools", JsonArray(enabledTools.map { JsonPrimitive(it.assistantToolKey()) }))
    put(
        "local_tools_resolved",
        JsonArray(enabledTools.mapNotNull { option ->
            resolver(option)?.toJson(enabled = true)
        }),
    )
    put(
        "available_local_tools",
        JsonArray(assistantAllToolOptions.distinct().mapNotNull { option ->
            resolver(option)?.toJson(enabled = option in enabledTools)
        }),
    )
}

private val targetProperties = mapOf(
    "assistant_id" to field("string", "Target role UUID. Defaults to the calling role. Only 鹿溪 can target another role."),
)

private val revisionGuardProps = mapOf(
    "expected_revision" to field(
        "string",
        "可选并发校验值：传 assistant_get/list 返回的 revision。若角色已变化则返回 code=conflict，不写入。",
    ),
)

private fun checkExpectedRevision(args: JsonObject, target: Assistant) {
    if (!args.containsKey("expected_revision")) return
    val expected = args.nonBlankStringField("expected_revision")
        ?: toolFailure("invalid_argument", "expected_revision 不能为空", "field" to "expected_revision")
    val current = assistantConfigRevision(target)
    if (expected != current) {
        toolFailure(
            "conflict",
            "角色配置已被其他操作修改，请先重新读取再提交",
            "expected_revision" to expected,
            "current_revision" to current,
            "assistant_id" to target.id.toString(),
        )
    }
}

private val assistantPatchProperties = mapOf(
    "name" to field("string", "Display name."),
    "description" to field("string", "Role introduction; null clears."),
    "avatar" to field("object", "Avatar object {type:dummy|emoji|image, value?}; null resets to dummy."),
    "tags" to stringArray("Replace role tag IDs or names; [] clears."),
    "system_prompt" to field("string", "Replacement role prompt. Empty string or null clears it."),
    "chat_model_id" to field("string", "Configured chat model UUID. JSON null follows the global chat model."),
    "stream_output" to field("boolean", "Stream model output."),
    "reasoning_level" to field("string", "Reasoning level.", *ReasoningLevel.entries.map { it.name }.toTypedArray()),
    "temperature" to field("number", "Temperature from 0 to 2, or JSON null."),
    "top_p" to field("number", "Top P from 0 to 1, or JSON null."),
    "max_tokens" to field("integer", "Positive output token limit, or JSON null."),
    "context_message_limit" to field("integer", "Nonnegative context message limit. Zero means unlimited."),
    "enable_memory" to field("boolean", "Enable memory for this role."),
    "memory_mode" to field("string", "Memory mode.", "RP", "NORMAL"),
    "memory_embedding_model_id" to field("string", "EMBEDDING model UUID or JSON null."),
    "auto_consolidate_memory" to field("boolean", "Automatically consolidate memory."),
    "enable_recent_chats_reference" to field("boolean", "Enable recent chat references."),
    "enable_web_search" to field("boolean", "Enable web search for this role."),
    "tool_call_strategy" to field("string", "Tool call strategy.", "AUTO", "REQUIRED"),
    "local_tools" to stringArray("Replace the role's local tools using their internal ids/keys from assistant_binding_options; use display_name when speaking to the user."),
    "skills" to stringArray("Replace the role's enabled installed skills by name."),
    "mcp_servers" to stringArray("Replace the role's MCP server UUIDs."),
    "presets" to stringArray("Replace the role's preset UUIDs."),
    "lorebooks" to stringArray("Replace the role's lorebook UUIDs."),
    "ui_scripts" to stringArray("Replace the role's UI script UUIDs."),
    "quick_messages" to stringArray("Replace the role's quick message UUIDs."),
    "workspace_id" to field("string", "Workspace UUID or JSON null."),
    "background" to field("string", "Background image URL/URI or JSON null."),
    "background_opacity" to field("number", "Background opacity 0..1."),
    "use_avatar_as_background" to field("boolean", "Use avatar image as chat background."),
    "use_gradient_background" to field("boolean", "Use gradient background."),
    "allow_conversation_system_prompt" to field("boolean", "Allow conversation-level system prompt override."),
    "enable_time_reminder" to field("boolean", "Synced with TimeInfo tool."),
    "time_reminder_interval_minutes" to field("integer", "Time reminder interval, 1-1440 minutes."),
    "rp_grep_result_count" to field("integer", "RP grep result limit, 1-50."),
    "regexes" to field("array", "Replace regex list: id?, name, enabled, find_regex, replace_string, affect_scope[], visual_only."),
    "custom_headers" to field("array", "Replace custom request headers: [{name,value}]."),
    "custom_bodies" to field("array", "Replace custom request body values: [{key,value}]."),
)

private fun stringArray(description: String): JsonObject = buildJsonObject {
    put("type", "array")
    put("description", description)
    put("items", buildJsonObject { put("type", "string") })
}

private fun field(type: String, description: String, vararg choices: String): JsonObject = buildJsonObject {
    put("type", type)
    put("description", description)
    if (choices.isNotEmpty()) put("enum", JsonArray(choices.map(::JsonPrimitive)))
}

private fun JsonObject.primitive(key: String): JsonPrimitive? = get(key)?.let {
    it as? JsonPrimitive ?: invalid("Invalid value for $key.")
}

private fun JsonObject.string(key: String): String? = primitive(key)?.let {
    if (!it.isString) invalid("$key must be a string.")
    it.content
}

private fun JsonObject.uuid(key: String): Uuid? = if (get(key) == JsonNull && key == "chat_model_id") {
    null
} else {
    string(key)?.let { parseUuid(it) ?: invalid("$key must be a UUID.") }
}

private fun JsonObject.bool(key: String): Boolean? = primitive(key)?.let {
    it.takeUnless { value -> value.isString }?.booleanOrNull ?: invalid("$key must be a boolean.")
}

private fun JsonObject.number(key: String, range: ClosedFloatingPointRange<Float>): Float? =
    primitive(key)?.takeUnless { it == JsonNull }?.let {
        it.takeUnless { value -> value.isString }?.floatOrNull?.takeIf { value -> value in range }
            ?: invalid("$key is outside the allowed range.")
    }

private fun JsonObject.integer(key: String, minimum: Int): Int? = primitive(key)?.let {
    if (it == JsonNull && key == "max_tokens") return null
    it.takeUnless { value -> value.isString }?.intOrNull?.takeIf { value -> value >= minimum }
        ?: invalid("$key must be an integer of at least $minimum.")
}

private inline fun <reified T : Enum<T>> JsonObject.enum(key: String): T? = string(key)?.let { value ->
    enumValues<T>().firstOrNull { it.name == value } ?: invalid("Invalid value for $key.")
}

private fun parseUuid(value: String): Uuid? = try {
    Uuid.parse(value)
} catch (_: IllegalArgumentException) {
    null
}

private class RoleToolException(message: String) : IllegalArgumentException(message)

private fun invalid(message: String): Nothing = throw RoleToolException(message)

private fun roleTool(
    name: String,
    description: String,
    properties: Map<String, JsonObject> = emptyMap(),
    required: List<String> = emptyList(),
    needsApproval: (kotlinx.serialization.json.JsonElement) -> Boolean = { false },
    execute: suspend (JsonObject) -> JsonObject,
): Tool = Tool(
    name = name,
    description = description,
    parameters = { InputSchema.Obj(JsonObject(properties), required) },
    needsApproval = needsApproval,
    execute = { raw ->
        val result = try {
            val args = raw as? JsonObject ?: invalid("Expected a JSON object.")
            if (args.keys.any { it !in properties }) invalid("An unsupported parameter was supplied.")
            buildJsonObject {
                put("ok", true)
                put("result", execute(args))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SelfResourceToolException) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message)
                put("code", e.code)
                e.details.forEach { (key, value) -> if (key !in setOf("ok", "error", "code")) put(key, value) }
            }
        } catch (e: RoleToolException) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message)
                put("code", "invalid_argument")
            }
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
