package me.rerere.rikkahub.data.ai.tools.local

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.ToolChoiceMode
import me.rerere.ai.provider.providers.local.LocalSamplingSettings
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.AssistantRegex
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.data.model.LuzzyPresetRules
import me.rerere.rikkahub.data.model.RP_DEDUP_CAPABILITY_ID
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.model.withTimeInfoEnabled
import me.rerere.rikkahub.data.skills.normalizedSkillBindingSets
import me.rerere.rikkahub.data.skills.sha256Hex
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.uuid.Uuid

internal val assistantAllToolOptions: List<LocalToolOption> =
    ALL_LOCAL_TOOL_OPTIONS + CRAFT_TOOL_OPTIONS + FIXED_SYSTEM_TOOLS + listOf(
        LocalToolOption.BilibiliVideo,
        LocalToolOption.RpEnhanced,
    )

internal fun LocalToolOption.assistantToolKey(): String =
    ((me.rerere.rikkahub.utils.JsonInstant.encodeToJsonElement(LocalToolOption.serializer(), this) as JsonObject)
        .getValue(me.rerere.rikkahub.utils.JsonInstant.configuration.classDiscriminator) as JsonPrimitive).content

internal val assistantFixedBuiltInFields: Set<String> = setOf(
    "name", "avatar", "enable_memory", "memory_mode", "auto_consolidate_memory",
    "enable_recent_chats_reference", "enable_web_search", "tool_call_strategy",
    "presets", "workspace_id", "background", "background_opacity",
    "use_avatar_as_background", "use_gradient_background", "enable_time_reminder",
    "time_reminder_interval_minutes",
)

internal data class AssistantPatchOutcome(
    val assistant: Assistant,
    val changedFields: List<String>,
    val warnings: List<String> = emptyList(),
)

internal const val ASSISTANT_MASKED_SECRET = "••••••••"

internal fun assistantConfigRevision(assistant: Assistant): String =
    sha256Hex(JsonInstant.encodeToString(Assistant.serializer(), assistant).toByteArray(Charsets.UTF_8))
        .take(16)

internal fun isSensitiveAssistantKey(name: String): Boolean {
    val lower = name.lowercase()
    return lower in setOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "set-cookie",
        "x-api-key",
        "api-key",
        "api_key",
        "apikey",
    ) || listOf(
        "token",
        "secret",
        "password",
        "passwd",
        "credential",
        "auth",
        "signature",
        "cookie",
        "api-key",
        "api_key",
        "apikey",
        "access_key",
        "private_key",
    ).any { it in lower }
}

internal fun Assistant.applyAssistantPatch(
    settings: Settings,
    args: JsonObject,
    installedSkills: Set<String>,
    availableWorkspaceIds: Set<Uuid>? = null,
): AssistantPatchOutcome {
    val locked = isBuiltIn || id == DefaultAssistant.id
    if (locked) {
        val attemptedFixed = args.keys.filter { it in assistantFixedBuiltInFields }
        if (attemptedFixed.isNotEmpty()) {
            toolFailure(
                "read_only",
                "内置角色不允许修改固定字段：${attemptedFixed.joinToString()}",
                "fields" to attemptedFixed,
            )
        }
    }
    val warnings = mutableListOf<String>()

    val name = if (args.containsKey("name")) {
        val value = assistantStrictString(args, "name")
            ?: toolFailure("invalid_argument", "name 不能为 null", "field" to "name")
        value.trim().also {
            if (it.isEmpty() || it.length > 120) {
                toolFailure("invalid_argument", "name 长度必须为 1-120 字符", "field" to "name")
            }
        }
    } else {
        name
    }
    val description = if (args.containsKey("description")) {
        if (args["description"] is JsonNull) "" else assistantStrictString(args, "description").orEmpty()
    } else {
        description
    }.also {
        if (it.length > 4000) toolFailure("invalid_argument", "description 不能超过 4000 字符", "field" to "description")
    }
    val avatar = if (args.containsKey("avatar")) assistantParseAvatar(args["avatar"]) else avatar
    val tagIds = if (args.containsKey("tags")) assistantParseTags(args, settings) else tags
    val systemPrompt = when {
        !args.containsKey("system_prompt") -> systemPrompt
        args["system_prompt"] is JsonNull -> ""
        else -> assistantStrictString(args, "system_prompt").orEmpty()
    }
    val modelId = if (args.containsKey("chat_model_id")) {
        val id = assistantNullableUuid(args, "chat_model_id")
        if (id != null && settings.findModelById(id)?.type != ModelType.CHAT) {
            toolFailure("invalid_argument", "chat_model_id 必须是已配置的聊天模型", "field" to "chat_model_id")
        }
        id
    } else {
        chatModelId
    }
    val embeddingModelId = if (args.containsKey("memory_embedding_model_id")) {
        val id = assistantNullableUuid(args, "memory_embedding_model_id")
        if (id != null && settings.findModelById(id)?.type != ModelType.EMBEDDING) {
            toolFailure(
                "invalid_argument",
                "memory_embedding_model_id 必须是已配置的 EMBEDDING 模型",
                "field" to "memory_embedding_model_id",
            )
        }
        id
    } else {
        memoryEmbeddingModelId
    }
    val downloadedTools = if (args.containsKey("local_tools")) {
        val keys = assistantStringList(args, "local_tools")
        keys.map { key ->
            assistantAllToolOptions.firstOrNull { it.assistantToolKey() == key }
                ?: toolFailure(
                    "invalid_argument",
                    "未知本地工具：$key",
                    "field" to "local_tools",
                    "allowed" to assistantAllToolOptions.map { it.assistantToolKey() },
                )
        }
    } else {
        null
    }
    val (currentBoundSkills, currentEnabledSkills) = normalizedSkillBindingSets()
    val (boundSkills, enabledSkills) = if (args.containsKey("skills")) {
        val names = assistantStringList(args, "skills").map { it.trim() }.filter { it.isNotEmpty() }
        val unknown = names.filterNot { it in installedSkills }
        if (unknown.isNotEmpty()) {
            toolFailure(
                "invalid_argument",
                "包含未安装的 Skill：${unknown.joinToString()}",
                "field" to "skills",
                "unknown" to unknown,
                "allowed" to installedSkills.sorted(),
            )
        }
        val requestedBound = names.toSet()
        val nextEnabled = (currentEnabledSkills intersect requestedBound) +
            (requestedBound - currentBoundSkills)
        requestedBound to nextEnabled
    } else {
        currentBoundSkills to currentEnabledSkills
    }
    val mcpServers = if (args.containsKey("mcp_servers")) {
        assistantUuidSet(args, "mcp_servers", settings.mcpServers.map { it.id })
    } else {
        mcpServers
    }
    val hiddenPresetIds = modeInjectionIds.intersect(LuzzyPresetRules.hiddenInLists)
    val validPresetIds = LuzzyPresetRules.visible(settings.modeInjections).map { it.id } + hiddenPresetIds
    val presets = if (args.containsKey("presets")) {
        assistantUuidSet(args, "presets", LuzzyPresetRules.visible(settings.modeInjections).map { it.id }) +
            hiddenPresetIds
    } else {
        modeInjectionIds
    }
    val lorebooks = if (args.containsKey("lorebooks")) {
        assistantUuidSet(args, "lorebooks", settings.lorebooks.map { it.id })
    } else {
        lorebookIds
    }
    val uiScripts = if (args.containsKey("ui_scripts")) {
        assistantUuidSet(args, "ui_scripts", settings.uiScripts.map { it.id })
    } else {
        uiScriptIds
    }
    val quickMessages = if (args.containsKey("quick_messages")) {
        assistantUuidSet(args, "quick_messages", settings.quickMessages.map { it.id })
    } else {
        quickMessageIds
    }
    val requestedMemoryMode = assistantOptionalEnum(args, "memory_mode", AssistantMemoryMode.entries)
    if (requestedMemoryMode != null && requestedMemoryMode != memoryMode) {
        if (locked || memoryModeChosen) {
            toolFailure(
                "read_only",
                "该角色的记忆模式已锁定，不能切换",
                "field" to "memory_mode",
                "current" to memoryMode.name,
            )
        }
    }
    val memoryMode = requestedMemoryMode ?: memoryMode
    val workspaceId = if (args.containsKey("workspace_id")) {
        val id = assistantNullableUuid(args, "workspace_id")
        if (id != null) {
            if (!locked && id == DefaultAssistant.workspaceUuid) {
                toolFailure(
                    "invalid_argument",
                    "内置默认工作区仅供鹿溪绑定，普通角色不能绑定该工作区",
                    "field" to "workspace_id",
                )
            }
            if (availableWorkspaceIds != null && id !in availableWorkspaceIds) {
                toolFailure(
                    "invalid_argument",
                    "工作区不存在",
                    "field" to "workspace_id",
                    "workspace_id" to id.toString(),
                )
            }
        }
        id
    } else {
        workspaceId
    }
    val backgroundValue = if (args.containsKey("background")) {
        if (args["background"] is JsonNull) {
            null
        } else {
            val value = assistantStrictString(args, "background").orEmpty()
            if (value.isBlank()) {
                toolFailure("invalid_argument", "background 不能为空；清除请传 null", "field" to "background")
            }
            if (value.length > 8192) {
                toolFailure("invalid_argument", "background 不能超过 8192 字符", "field" to "background")
            }
            value
        }
    } else {
        background
    }
    val regexes = if (args.containsKey("regexes")) assistantParseRegexes(args.getValue("regexes")) else regexes
    val customHeaders = if (args.containsKey("custom_headers")) {
        assistantParseCustomHeaders(args.getValue("custom_headers"), customHeaders)
    } else {
        customHeaders
    }
    val customBodies = if (args.containsKey("custom_bodies")) {
        assistantParseCustomBodies(args.getValue("custom_bodies"), customBodies)
    } else {
        customBodies
    }
    val timeReminderPatch = assistantOptionalBoolean(args, "enable_time_reminder")
    val updated = copy(
        name = name,
        description = description,
        avatar = avatar,
        tags = tagIds,
        systemPrompt = systemPrompt,
        chatModelId = modelId,
        memoryEmbeddingModelId = embeddingModelId,
        memoryMode = memoryMode,
        memoryModeChosen = if (requestedMemoryMode != null && requestedMemoryMode != this.memoryMode) true else memoryModeChosen,
        streamOutput = assistantBooleanOrCurrent(args, "stream_output", streamOutput),
        reasoningLevel = assistantOptionalEnum(args, "reasoning_level", ReasoningLevel.entries) ?: reasoningLevel,
        temperature = if (args.containsKey("temperature")) {
            assistantNullableFloat(args, "temperature", 0f, 2f)
        } else {
            temperature
        },
        topP = if (args.containsKey("top_p")) {
            assistantNullableFloat(args, "top_p", 0f, 1f)
        } else {
            topP
        },
        maxTokens = if (args.containsKey("max_tokens")) {
            assistantNullableInt(args, "max_tokens", 1, Int.MAX_VALUE)
        } else {
            maxTokens
        },
        contextMessageLimit = assistantOptionalInt(args, "context_message_limit", 0, Int.MAX_VALUE)
            ?: contextMessageLimit,
        enableMemory = assistantBooleanOrCurrent(args, "enable_memory", enableMemory),
        autoConsolidateMemory = assistantBooleanOrCurrent(
            args,
            "auto_consolidate_memory",
            autoConsolidateMemory,
        ),
        enableRecentChatsReference = assistantBooleanOrCurrent(
            args,
            "enable_recent_chats_reference",
            enableRecentChatsReference,
        ),
        enableWebSearch = assistantBooleanOrCurrent(args, "enable_web_search", enableWebSearch),
        toolCallStrategy = assistantOptionalEnum(args, "tool_call_strategy", ToolChoiceMode.entries)
            ?: toolCallStrategy,
        localTools = downloadedTools ?: localTools,
        boundSkills = boundSkills,
        enabledSkills = enabledSkills,
        mcpServers = mcpServers,
        modeInjectionIds = presets,
        lorebookIds = lorebooks,
        uiScriptIds = uiScripts,
        quickMessageIds = quickMessages,
        workspaceId = workspaceId,
        background = backgroundValue,
        backgroundOpacity = assistantOptionalFloat(args, "background_opacity", 0f, 1f)
            ?: backgroundOpacity,
        useAvatarAsBackground = assistantBooleanOrCurrent(
            args,
            "use_avatar_as_background",
            useAvatarAsBackground,
        ),
        useGradientBackground = assistantBooleanOrCurrent(
            args,
            "use_gradient_background",
            useGradientBackground,
        ),
        allowConversationSystemPrompt = assistantBooleanOrCurrent(
            args,
            "allow_conversation_system_prompt",
            allowConversationSystemPrompt,
        ),
        timeReminderIntervalMinutes = assistantOptionalInt(args, "time_reminder_interval_minutes", 1, 1440)
            ?: timeReminderIntervalMinutes,
        rpGrepResultCount = assistantOptionalInt(args, "rp_grep_result_count", 1, 50)
            ?: rpGrepResultCount,
        regexes = regexes,
        customHeaders = customHeaders,
        customBodies = customBodies,
    )
    val synced = if (timeReminderPatch != null) {
        updated.withTimeInfoEnabled(timeReminderPatch)
    } else if (downloadedTools != null) {
        updated.withTimeInfoEnabled(LocalToolOption.TimeInfo in downloadedTools)
    } else {
        updated
    }
    if (validPresetIds.isEmpty() && args.containsKey("presets")) {
        warnings += "当前没有可见预设"
    }
    return AssistantPatchOutcome(
        assistant = synced,
        changedFields = assistantChangedFields(this, synced),
        warnings = warnings,
    )
}

internal fun assistantChangedFields(before: Assistant, after: Assistant): List<String> = buildList {
    if (before.name != after.name) add("name")
    if (before.description != after.description) add("description")
    if (before.avatar != after.avatar) add("avatar")
    if (before.tags != after.tags) add("tags")
    if (before.systemPrompt != after.systemPrompt) add("system_prompt")
    if (before.chatModelId != after.chatModelId) add("chat_model_id")
    if (before.streamOutput != after.streamOutput) add("stream_output")
    if (before.reasoningLevel != after.reasoningLevel) add("reasoning_level")
    if (before.temperature != after.temperature) add("temperature")
    if (before.topP != after.topP) add("top_p")
    if (before.maxTokens != after.maxTokens) add("max_tokens")
    if (before.contextMessageLimit != after.contextMessageLimit) add("context_message_limit")
    if (before.enableMemory != after.enableMemory) add("enable_memory")
    if (before.memoryMode != after.memoryMode) add("memory_mode")
    if (before.memoryEmbeddingModelId != after.memoryEmbeddingModelId) add("memory_embedding_model_id")
    if (before.autoConsolidateMemory != after.autoConsolidateMemory) add("auto_consolidate_memory")
    if (before.enableRecentChatsReference != after.enableRecentChatsReference) add("enable_recent_chats_reference")
    if (before.enableWebSearch != after.enableWebSearch) add("enable_web_search")
    if (before.toolCallStrategy != after.toolCallStrategy) add("tool_call_strategy")
    if (before.effectiveLocalTools.toSet() != after.effectiveLocalTools.toSet()) add("local_tools")
    if (before.boundSkills != after.boundSkills || before.enabledSkills != after.enabledSkills) add("skills")
    if (before.mcpServers != after.mcpServers) add("mcp_servers")
    if (before.modeInjectionIds != after.modeInjectionIds) add("presets")
    if (before.lorebookIds != after.lorebookIds) add("lorebooks")
    if (before.uiScriptIds != after.uiScriptIds) add("ui_scripts")
    if (before.quickMessageIds != after.quickMessageIds) add("quick_messages")
    if (before.workspaceId != after.workspaceId) add("workspace_id")
    if (before.background != after.background) add("background")
    if (before.backgroundOpacity != after.backgroundOpacity) add("background_opacity")
    if (before.useAvatarAsBackground != after.useAvatarAsBackground) add("use_avatar_as_background")
    if (before.useGradientBackground != after.useGradientBackground) add("use_gradient_background")
    if (before.allowConversationSystemPrompt != after.allowConversationSystemPrompt) {
        add("allow_conversation_system_prompt")
    }
    if (before.enableTimeReminder != after.enableTimeReminder) add("enable_time_reminder")
    if (before.timeReminderIntervalMinutes != after.timeReminderIntervalMinutes) {
        add("time_reminder_interval_minutes")
    }
    if (before.rpGrepResultCount != after.rpGrepResultCount) add("rp_grep_result_count")
    if (before.rpDedup != after.rpDedup) add("rp_dedup")
    if (before.regexes != after.regexes) add("regexes")
    if (before.customHeaders != after.customHeaders) add("custom_headers")
    if (before.customBodies != after.customBodies) add("custom_bodies")
}

internal fun Assistant.toFullJson(
    settings: Settings,
    installedSkills: Map<String, String> = emptyMap(),
    workspaceNames: Map<Uuid, String> = emptyMap(),
    includeFieldMetadata: Boolean = true,
    historyCount: Int = 0,
    localToolDisplay: ((LocalToolOption) -> LocalToolDisplayInfo?)? = null,
): JsonObject {
    val model = settings.findModelById(chatModelId)
    val globalModel = settings.findModelById(settings.chatModelId)
    val resolvedModel = model ?: globalModel
    val enabledToolOptions = effectiveLocalTools.distinct()
    val (boundSkillNames, enabledSkillNames) = normalizedSkillBindingSets()
    val resolveToolDisplay: (LocalToolOption) -> LocalToolDisplayInfo? = localToolDisplay ?: { option ->
        LocalToolCatalog.displayInfo(option)
    }
    return buildJsonObject {
        put("id", id.toString())
        put("revision", assistantConfigRevision(this@toFullJson))
        put("name", name)
        put("description", description)
        put("avatar", avatar.toJson())
        put("use_assistant_avatar", useAssistantAvatar)
        put("tags", JsonArray(tags.map { JsonPrimitive(it.toString()) }))
        put(
            "tag_names",
            JsonArray(tags.map { tagId ->
                JsonPrimitive(settings.assistantTags.firstOrNull { it.id == tagId }?.name ?: tagId.toString())
            }),
        )
        put("built_in", isBuiltIn || id == DefaultAssistant.id)
        put("bindings_locked", isBuiltIn || id == DefaultAssistant.id)
        put("system_prompt", systemPrompt)
        put("chat_model_id", chatModelId?.toString())
        put("follows_global_chat_model", chatModelId == null)
        put("effective_chat_model_id", resolvedModel?.id?.toString())
        put("effective_chat_model_name", resolvedModel?.displayName?.ifBlank { resolvedModel.modelId })
        put("stream_output", streamOutput)
        put("reasoning_level", reasoningLevel.name)
        put("temperature", temperature)
        put("top_p", topP)
        put("max_tokens", maxTokens)
        put("context_message_limit", contextMessageLimit)
        put("enable_memory", enableMemory)
        put("memory_mode", memoryMode.name)
        put("memory_mode_chosen", memoryModeChosen)
        put("memory_embedding_model_id", memoryEmbeddingModelId?.toString())
        put("auto_consolidate_memory", autoConsolidateMemory)
        put("enable_recent_chats_reference", enableRecentChatsReference)
        put("enable_web_search", enableWebSearch)
        put("tool_call_strategy", toolCallStrategy.name)
        put(
            "local_tools",
            JsonArray(enabledToolOptions.map { JsonPrimitive(it.assistantToolKey()) }),
        )
        put(
            "local_tools_resolved",
            JsonArray(enabledToolOptions.mapNotNull { option ->
                resolveToolDisplay(option)?.toJson(enabled = true)
            }),
        )
        put(
            "available_local_tools",
            JsonArray(assistantAllToolOptions.distinct().mapNotNull { option ->
                resolveToolDisplay(option)?.toJson(enabled = option in enabledToolOptions)
            }),
        )
        put("skills", JsonArray(boundSkillNames.sorted().map(::JsonPrimitive)))
        put("enabled_skills", JsonArray(enabledSkillNames.sorted().map(::JsonPrimitive)))
        put("mcp_servers", JsonArray(mcpServers.map { JsonPrimitive(it.toString()) }))
        put("presets", JsonArray(modeInjectionIds.map { JsonPrimitive(it.toString()) }))
        put("lorebooks", JsonArray(lorebookIds.map { JsonPrimitive(it.toString()) }))
        put("ui_scripts", JsonArray(uiScriptIds.map { JsonPrimitive(it.toString()) }))
        put("quick_messages", JsonArray(quickMessageIds.map { JsonPrimitive(it.toString()) }))
        put("workspace_id", workspaceId?.toString())
        put("workspace_name", workspaceId?.let { workspaceNames[it] })
        put("workspace_locked", id == DefaultAssistant.id)
        put("background", background)
        put("background_opacity", backgroundOpacity)
        put("use_avatar_as_background", useAvatarAsBackground)
        put("use_gradient_background", useGradientBackground)
        put("allow_conversation_system_prompt", allowConversationSystemPrompt)
        put("enable_time_reminder", enableTimeReminder || id == DefaultAssistant.id)
        put("time_reminder_interval_minutes", timeReminderIntervalMinutes)
        put("rp_grep_result_count", rpGrepResultCount)
        put(
            "rp_dedup",
            buildJsonObject {
                val rpEnhancedOn = LocalToolOption.RpEnhanced in effectiveLocalTools
                put("id", RP_DEDUP_CAPABILITY_ID)
                put("parent", LocalToolOption.RpEnhanced.assistantToolKey())
                put("parent_enabled", rpEnhancedOn)
                put("enabled", rpDedup.enabled)
                put(
                    "effective_enabled",
                    rpDedup.enabled && rpEnhancedOn && memoryMode == AssistantMemoryMode.RP,
                )
                put("mode", rpDedup.mode.name.lowercase())
                put("threshold", rpDedup.threshold)
                put("max_retries", rpDedup.maxRetries)
                put("history_window", rpDedup.historyWindow)
                put("embedding_call_limit", rpDedup.embeddingCallLimit)
                put("stream_buffering", rpDedup.streamBuffering)
            },
        )
        put("regex_count", regexes.size)
        put("custom_header_count", customHeaders.size)
        put("custom_body_count", customBodies.size)
        put(
            "regexes",
            JsonArray(regexes.map { regex ->
                obj(
                    "id" to regex.id.toString(),
                    "name" to regex.name,
                    "enabled" to regex.enabled,
                    "find_regex" to regex.findRegex,
                    "replace_string" to regex.replaceString,
                    "affect_scope" to regex.affectingScope.map { it.name },
                    "visual_only" to regex.visualOnly,
                )
            }),
        )
        put(
            "custom_headers",
            JsonArray(customHeaders.map { header ->
                val secret = isSensitiveAssistantKey(header.name)
                obj(
                    "name" to header.name,
                    "value" to if (secret && header.value.isNotEmpty()) ASSISTANT_MASKED_SECRET else header.value,
                    "secret" to secret,
                    "configured" to header.value.isNotEmpty(),
                )
            }),
        )
        put(
            "custom_bodies",
            JsonArray(customBodies.map { body ->
                val secret = isSensitiveAssistantKey(body.key)
                obj(
                    "key" to body.key,
                    "value" to if (secret && body.value !is JsonNull) {
                        JsonPrimitive(ASSISTANT_MASKED_SECRET)
                    } else {
                        body.value
                    },
                    "secret" to secret,
                    "configured" to (body.value !is JsonNull),
                )
            }),
        )
        put("history_count", historyCount)
        put("fixed_fields", JsonArray(assistantFixedBuiltInFields.sorted().map(::JsonPrimitive)))
        put(
            "bindings_resolved",
            obj(
                "skills" to boundSkillNames.sorted().map { skillName ->
                    obj(
                        "name" to skillName,
                        "bound" to true,
                        "enabled" to (skillName in enabledSkillNames),
                        "installed" to (skillName in installedSkills),
                        "description" to installedSkills[skillName],
                    )
                },
                "mcp_servers" to mcpServers.map { serverId ->
                    val server = settings.mcpServers.firstOrNull { it.id == serverId }
                    obj(
                        "id" to serverId.toString(),
                        "exists" to (server != null),
                        "name" to server?.commonOptions?.name,
                        "enabled" to server?.commonOptions?.enable,
                    )
                },
                "presets" to modeInjectionIds.map { presetId ->
                    val preset = settings.modeInjections.firstOrNull { it.id == presetId }
                    obj(
                        "id" to presetId.toString(),
                        "exists" to (preset != null),
                        "name" to preset?.name,
                    )
                },
                "lorebooks" to lorebookIds.map { bookId ->
                    val book = settings.lorebooks.firstOrNull { it.id == bookId }
                    obj(
                        "id" to bookId.toString(),
                        "exists" to (book != null),
                        "name" to book?.name,
                    )
                },
            ),
        )
        if (includeFieldMetadata) put("field_metadata", JsonArray(assistantFieldSchemaJson()))
    }
}

internal fun assistantFieldSchemaJson(): List<JsonObject> = listOf(
    assistantField("name", "string", false, "non-blank, 1-120 chars", "custom_only_for_builtin", "Display name."),
    assistantField("description", "string", true, "max 4000 chars; null clears", "all", "Role intro/description."),
    assistantField("avatar", "object|null", true, "type=dummy|emoji|image + value", "custom_only_for_builtin", "Avatar."),
    assistantField("tags", "array<string>", false, "existing tag names or UUIDs; [] clears", "all", "Role tags."),
    assistantField("system_prompt", "string|null", true, "empty string or null clears", "all", "System prompt."),
    assistantField("chat_model_id", "uuid|null", true, "must be ModelType.CHAT; null follows global", "all", "Pinned chat model."),
    assistantField("stream_output", "boolean", false, "true/false", "all", "Stream output."),
    assistantField("reasoning_level", "enum", false, ReasoningLevel.entries.joinToString("|"), "all", "Reasoning level."),
    assistantField("temperature", "number|null", true, "0..2; null resets", "all", "Sampling temperature."),
    assistantField("top_p", "number|null", true, "0..1; null resets", "all", "Top P."),
    assistantField("max_tokens", "integer|null", true, ">=1; null resets", "all", "Max output tokens."),
    assistantField("context_message_limit", "integer", false, ">=0; 0 unlimited", "all", "Context message limit."),
    assistantField("enable_memory", "boolean", false, "true/false", "custom_only_for_builtin", "Enable memory."),
    assistantField("memory_mode", "enum", false, "RP|NORMAL; locked after chosen", "custom_before_choice", "Memory pipeline."),
    assistantField("memory_embedding_model_id", "uuid|null", true, "ModelType.EMBEDDING or null", "all", "Memory embedding model."),
    assistantField("auto_consolidate_memory", "boolean", false, "true/false", "custom_only_for_builtin", "Auto consolidate."),
    assistantField("enable_recent_chats_reference", "boolean", false, "true/false", "custom_only_for_builtin", "Recent chats reference."),
    assistantField("enable_web_search", "boolean", false, "true/false", "custom_only_for_builtin", "Web search."),
    assistantField("tool_call_strategy", "enum", false, "AUTO|REQUIRED", "custom_only_for_builtin", "Tool call strategy."),
    assistantField("local_tools", "array<string>", false, "tool keys; replaces array", "all", "Enabled local tools."),
    assistantField("skills", "array<string>", false, "installed skill names; replaces array", "all", "Bound skills."),
    assistantField("mcp_servers", "array<uuid>", false, "existing MCP IDs; replaces array", "all", "Bound MCP servers."),
    assistantField("presets", "array<uuid>", false, "visible preset IDs; replaces array", "custom_only_for_builtin", "Bound presets."),
    assistantField("lorebooks", "array<uuid>", false, "existing worldbook IDs; replaces array", "all", "Bound worldbooks."),
    assistantField("ui_scripts", "array<uuid>", false, "existing UI script IDs", "all", "Bound UI scripts."),
    assistantField("quick_messages", "array<uuid>", false, "existing quick message IDs", "all", "Enabled quick messages."),
    assistantField("workspace_id", "uuid|null", true, "existing workspace ID; null unbinds", "custom_only_for_builtin", "Bound workspace."),
    assistantField("background", "string|null", true, "non-blank image URL/URI; null clears", "custom_only_for_builtin", "Chat background."),
    assistantField("background_opacity", "number", false, "0..1", "custom_only_for_builtin", "Background opacity."),
    assistantField("use_avatar_as_background", "boolean", false, "true/false", "custom_only_for_builtin", "Use avatar as background."),
    assistantField("use_gradient_background", "boolean", false, "true/false", "custom_only_for_builtin", "Use gradient background."),
    assistantField("allow_conversation_system_prompt", "boolean", false, "true/false", "all", "Allow per-conversation system prompt."),
    assistantField("enable_time_reminder", "boolean", false, "synced with TimeInfo local tool", "custom_only_for_builtin", "Time reminder switch."),
    assistantField("time_reminder_interval_minutes", "integer", false, "1..1440", "custom_only_for_builtin", "Reminder interval."),
    assistantField("rp_grep_result_count", "integer", false, "1..50", "all", "RP grep result limit."),
    assistantField("regexes", "array<object>", false, "id?, name, enabled, find_regex(valid regex), replace_string, affect_scope[], visual_only", "all", "Regex rules."),
    assistantField("custom_headers", "array<object>", false, "name, value; replaces array", "all", "Custom request headers."),
    assistantField("custom_bodies", "array<object>", false, "key, value(JSON); replaces array", "all", "Custom request body fields."),
)

private fun assistantField(
    name: String,
    type: String,
    nullable: Boolean,
    constraints: String,
    editability: String,
    description: String,
): JsonObject = obj(
    "name" to name,
    "type" to type,
    "nullable" to nullable,
    "constraints" to constraints,
    "editability" to editability,
    "default" to assistantFieldDefault(name),
    "description" to description,
)

private fun assistantFieldDefault(name: String): Any? = when (name) {
    "name" -> null
    "description", "system_prompt" -> ""
    "avatar" -> "dummy"
    "tags", "skills", "mcp_servers", "presets", "lorebooks", "ui_scripts",
    "quick_messages", "regexes", "custom_headers", "custom_bodies" -> emptyList<String>()
    "chat_model_id", "temperature", "top_p", "max_tokens", "memory_embedding_model_id",
    "workspace_id", "background" -> null
    "stream_output", "auto_consolidate_memory", "use_avatar_as_background" -> true
    "reasoning_level" -> "AUTO"
    "context_message_limit" -> 0
    "enable_memory", "enable_recent_chats_reference", "enable_web_search",
    "use_gradient_background", "allow_conversation_system_prompt", "enable_time_reminder" -> false
    "memory_mode" -> "RP"
    "tool_call_strategy" -> "AUTO"
    "local_tools" -> listOf("time_info", "rp_grep", "rp_random")
    "background_opacity" -> 1.0
    "time_reminder_interval_minutes" -> 60
    "rp_grep_result_count" -> 5
    else -> null
}

internal fun assistantModelCatalog(
    settings: Settings,
    typeFilter: ModelType? = null,
    providerFilter: String? = null,
): List<JsonObject> {
    val providers = settings.providers.filter { provider ->
        providerFilter == null ||
            provider.id.toString().equals(providerFilter, ignoreCase = true) ||
            provider.name.equals(providerFilter, ignoreCase = true)
    }
    return providers.flatMap { provider ->
        provider.models.mapNotNull { model ->
            if (typeFilter != null && model.type != typeFilter) return@mapNotNull null
            assistantModelJson(provider, model)
        }
    }
}

private fun assistantModelJson(provider: ProviderSetting, model: Model): JsonObject = obj(
    "uuid" to model.id.toString(),
    "provider_id" to provider.id.toString(),
    "provider_name" to provider.name,
    "provider_builtin" to provider.builtIn,
    "model_id" to model.modelId,
    "display_name" to model.displayName.ifBlank { model.modelId },
    "type" to model.type.name,
    "context_length" to model.contextLength,
    "input_modalities" to model.inputModalities.map { it.name },
    "output_modalities" to model.outputModalities.map { it.name },
    "abilities" to model.abilities.map { it.name },
    "supports_reasoning" to (ModelAbility.REASONING in model.abilities),
    "supports_tools" to (ModelAbility.TOOL in model.abilities),
    "builtin_tools" to model.tools.map { tool ->
        when (tool) {
            BuiltInTools.Search -> "search"
            BuiltInTools.UrlContext -> "url_context"
            BuiltInTools.ImageGeneration -> "image_generation"
        }
    },
    "selectable_as_chat_model" to (model.type == ModelType.CHAT),
    "selectable_as_embedding_model" to (model.type == ModelType.EMBEDDING),
    "local_sampling" to JsonInstant.encodeToJsonElement(LocalSamplingSettings.serializer(), model.localSampling),
    "field_compatibility" to obj(
        "temperature" to (model.type == ModelType.CHAT),
        "temperature_note" to if (model.type == ModelType.CHAT) "可配置" else "仅 CHAT 模型支持采样温度",
        "top_p" to (model.type == ModelType.CHAT),
        "top_p_note" to if (model.type == ModelType.CHAT) "可配置" else "仅 CHAT 模型支持 Top P",
        "max_tokens" to (model.type == ModelType.CHAT),
        "max_tokens_note" to if (model.type == ModelType.CHAT) "可配置" else "仅 CHAT 模型支持输出长度上限",
        "reasoning_level" to (model.type == ModelType.CHAT),
        "reasoning_level_available" to (model.type == ModelType.CHAT),
        "reasoning_level_note" to if (ModelAbility.REASONING in model.abilities) {
            "模型声明支持推理"
        } else {
            "模型未声明 REASONING 能力，推理等级可能被供应商忽略"
        },
    ),
)

internal fun Avatar.toJson(): JsonObject = when (this) {
    Avatar.Dummy -> obj("type" to "dummy")
    is Avatar.Emoji -> obj("type" to "emoji", "value" to content)
    is Avatar.Image -> obj("type" to "image", "value" to url)
}

private fun assistantParseAvatar(element: JsonElement?): Avatar {
    if (element == null || element is JsonNull) return Avatar.Dummy
    if (element !is JsonObject) toolFailure("invalid_argument", "avatar 必须是对象或 null", "field" to "avatar")
    val type = element.stringField("type")?.lowercase()
        ?: toolFailure("invalid_argument", "avatar.type 必填", "field" to "avatar.type")
    return when (type) {
        "dummy" -> Avatar.Dummy
        "emoji" -> {
            val value = element.nonBlankStringField("value") ?: element.nonBlankStringField("content")
                ?: toolFailure("invalid_argument", "emoji 头像需要 value", "field" to "avatar.value")
            Avatar.Emoji(value)
        }
        "image" -> {
            val value = element.nonBlankStringField("value") ?: element.nonBlankStringField("url")
                ?: toolFailure("invalid_argument", "image 头像需要 value", "field" to "avatar.value")
            Avatar.Image(value)
        }
        else -> toolFailure("invalid_argument", "avatar.type 必须为 dummy/emoji/image", "field" to "avatar.type")
    }
}

private fun assistantParseTags(args: JsonObject, settings: Settings): List<Uuid> {
    val tags = settings.assistantTags
    val values = assistantStringList(args, "tags")
    return values.map { raw ->
        val value = raw.trim()
        tags.firstOrNull { it.id.toString().equals(value, ignoreCase = true) || it.name == value }?.id
            ?: toolFailure(
                "invalid_argument",
                "未知标签：$value",
                "field" to "tags",
                "allowed" to tags.map { obj("id" to it.id.toString(), "name" to it.name) },
            )
    }.distinct()
}

private fun assistantParseRegexes(element: JsonElement): List<AssistantRegex> {
    val array = element as? JsonArray ?: toolFailure("invalid_argument", "regexes 必须是数组", "field" to "regexes")
    return array.mapIndexed { index, item ->
        val obj = item as? JsonObject ?: toolFailure("invalid_argument", "regexes[$index] 必须是对象")
        val pattern = obj.stringField("find_regex").orEmpty()
        if (pattern.isEmpty() || runCatching { Regex(pattern) }.isFailure) {
            toolFailure("invalid_argument", "regexes[$index].find_regex 不是有效正则表达式", "field" to "regexes[$index].find_regex")
        }
        val scopeValues = obj.stringListField("affect_scope").orEmpty().map { raw ->
            AssistantAffectScope.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: toolFailure("invalid_argument", "regexes[$index].affect_scope 取值无效：$raw")
        }
        AssistantRegex(
            id = assistantOptionalUuid(obj, "id") ?: Uuid.random(),
            name = obj.stringField("name").orEmpty().trim(),
            enabled = obj.boolFieldValue("enabled") ?: true,
            findRegex = pattern,
            replaceString = obj.stringField("replace_string").orEmpty(),
            affectingScope = scopeValues.toSet().ifEmpty { setOf(AssistantAffectScope.ASSISTANT) },
            visualOnly = obj.boolFieldValue("visual_only") ?: false,
        )
    }
}

private fun assistantParseCustomHeaders(
    element: JsonElement,
    existing: List<CustomHeader>,
): List<CustomHeader> {
    val array = element as? JsonArray ?: toolFailure("invalid_argument", "custom_headers 必须是数组")
    return array.mapIndexed { index, item ->
        val obj = item as? JsonObject ?: toolFailure("invalid_argument", "custom_headers[$index] 必须是对象")
        val name = obj.nonBlankStringField("name")
            ?: toolFailure("invalid_argument", "custom_headers[$index].name 必填")
        val rawValue = obj.stringField("value").orEmpty()
        val secret = isSensitiveAssistantKey(name)
        val value = if (secret && rawValue == ASSISTANT_MASKED_SECRET) {
            existing.firstOrNull { it.name.equals(name, ignoreCase = true) }?.value
                ?: toolFailure(
                    "invalid_argument",
                    "custom_headers[$index].value 使用了脱敏占位符，但没有可保留的旧值",
                    "field" to "custom_headers[$index].value",
                )
        } else {
            rawValue
        }
        if (name.any { it == '\r' || it == '\n' || it == ':' } || value.any { it == '\r' || it == '\n' }) {
            toolFailure("invalid_argument", "custom_headers[$index] 包含非法换行或分隔符")
        }
        if (value.length > 8192) {
            toolFailure("invalid_argument", "custom_headers[$index].value 超过 8192 字符")
        }
        CustomHeader(name = name, value = value)
    }
}

private fun assistantParseCustomBodies(
    element: JsonElement,
    existing: List<CustomBody>,
): List<CustomBody> {
    val array = element as? JsonArray ?: toolFailure("invalid_argument", "custom_bodies 必须是数组")
    return array.mapIndexed { index, item ->
        val obj = item as? JsonObject ?: toolFailure("invalid_argument", "custom_bodies[$index] 必须是对象")
        val key = obj.nonBlankStringField("key")
            ?: toolFailure("invalid_argument", "custom_bodies[$index].key 必填")
        val rawValue = obj["value"] ?: JsonNull
        val secret = isSensitiveAssistantKey(key)
        val isMasked = rawValue is JsonPrimitive && rawValue.isString &&
            rawValue.content == ASSISTANT_MASKED_SECRET
        val value = if (secret && isMasked) {
            existing.firstOrNull { it.key == key }?.value
                ?: toolFailure(
                    "invalid_argument",
                    "custom_bodies[$index].value 使用了脱敏占位符，但没有可保留的旧值",
                    "field" to "custom_bodies[$index].value",
                )
        } else {
            rawValue
        }
        CustomBody(key = key, value = value)
    }
}

private fun assistantStrictString(args: JsonObject, key: String): String? {
    if (!args.containsKey(key)) return null
    if (args[key] is JsonNull) return null
    return args.stringField(key)
}

private fun assistantStringList(args: JsonObject, key: String): List<String> {
    if (!args.containsKey(key)) return emptyList()
    if (args[key] is JsonNull) {
        toolFailure(
            "invalid_argument",
            "$key 不能为 null；清空数组请传 []",
            "field" to key,
        )
    }
    return args.stringListField(key) ?: emptyList()
}

private fun assistantNullableUuid(args: JsonObject, key: String): Uuid? {
    if (!args.containsKey(key) || args[key] is JsonNull) return null
    return args.uuidFieldValue(key)
}

private fun assistantOptionalUuid(args: JsonObject, key: String): Uuid? =
    if (!args.containsKey(key) || args[key] is JsonNull) null else args.uuidFieldValue(key)

private fun assistantUuidSet(args: JsonObject, key: String, allowed: List<Uuid>): Set<Uuid> {
    val allowedSet = allowed.toSet()
    return assistantStringList(args, key).mapTo(linkedSetOf()) { raw ->
        val id = runCatching { Uuid.parse(raw.trim()) }.getOrNull()
            ?: toolFailure("invalid_argument", "$key 包含无效 UUID：$raw", "field" to key)
        if (id !in allowedSet) {
            toolFailure(
                "invalid_argument",
                "$key 包含不存在的资源：$id",
                "field" to key,
                "allowed" to allowed.map { it.toString() },
            )
        }
        id
    }
}

private fun assistantBooleanOrCurrent(args: JsonObject, key: String, current: Boolean): Boolean {
    if (!args.containsKey(key)) return current
    if (args[key] is JsonNull) toolFailure("invalid_argument", "$key 不能为 null", "field" to key)
    return args.boolFieldValue(key) ?: current
}

private fun assistantOptionalBoolean(args: JsonObject, key: String): Boolean? {
    if (!args.containsKey(key)) return null
    if (args[key] is JsonNull) toolFailure("invalid_argument", "$key 不能为 null", "field" to key)
    return args.boolFieldValue(key)
}

private fun assistantOptionalInt(args: JsonObject, key: String, min: Int, max: Int): Int? {
    if (!args.containsKey(key)) return null
    if (args[key] is JsonNull) toolFailure("invalid_argument", "$key 不能为 null", "field" to key)
    val value = args.intFieldValue(key) ?: return null
    if (value !in min..max) toolFailure("invalid_argument", "$key 超出范围 $min..$max", "field" to key)
    return value
}

private fun assistantNullableInt(args: JsonObject, key: String, min: Int, max: Int): Int? {
    if (args[key] is JsonNull) return null
    val value = args.intFieldValue(key) ?: return null
    if (value !in min..max) toolFailure("invalid_argument", "$key 超出范围 $min..$max", "field" to key)
    return value
}

private fun assistantOptionalFloat(args: JsonObject, key: String, min: Float, max: Float): Float? {
    if (!args.containsKey(key)) return null
    if (args[key] is JsonNull) toolFailure("invalid_argument", "$key 不能为 null", "field" to key)
    val value = (args[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toFloatOrNull()
        ?: toolFailure("invalid_argument", "$key 必须是数字", "field" to key)
    if (value !in min..max) toolFailure("invalid_argument", "$key 超出范围 $min..$max", "field" to key)
    return value
}

private fun assistantNullableFloat(args: JsonObject, key: String, min: Float, max: Float): Float? {
    if (args[key] is JsonNull) return null
    val value = (args[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toFloatOrNull()
        ?: toolFailure("invalid_argument", "$key 必须是数字", "field" to key)
    if (value !in min..max) toolFailure("invalid_argument", "$key 超出范围 $min..$max", "field" to key)
    return value
}

private fun <T : Enum<T>> assistantOptionalEnum(
    args: JsonObject,
    key: String,
    values: List<T>,
): T? {
    if (!args.containsKey(key)) return null
    if (args[key] is JsonNull) toolFailure("invalid_argument", "$key 不能为 null", "field" to key)
    val raw = args.stringField(key)?.trim()
        ?: toolFailure("invalid_argument", "$key 必须是字符串", "field" to key)
    return values.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        ?: toolFailure(
            "invalid_argument",
            "$key 取值无效",
            "field" to key,
            "allowed" to values.map { it.name },
        )
}

internal data class AssistantRestorePlan(
    val assistant: Assistant,
    val warnings: List<String>,
    val removedReferences: List<String>,
)

/**
 * 历史/归档快照恢复前的兼容性收敛。
 *
 * 内置角色的固定字段永远取当前生效值；已删除的模型与绑定项会被移除并写入 warnings，
 * 而不是把失效引用重新写回设置。返回的快照与最终写入值一致。
 */
internal fun planAssistantRestore(
    settings: Settings,
    current: Assistant,
    candidate: Assistant,
    installedSkills: Set<String>,
    availableWorkspaceIds: Set<Uuid>?,
): AssistantRestorePlan {
    val warnings = mutableListOf<String>()
    val removed = mutableListOf<String>()
    val locked = current.isBuiltIn || current.id == DefaultAssistant.id

    var next = candidate.copy(id = current.id, isBuiltIn = current.isBuiltIn)
    if (locked) {
        next = next.copy(
            name = current.name,
            avatar = current.avatar,
            enableMemory = current.enableMemory,
            memoryMode = current.memoryMode,
            autoConsolidateMemory = current.autoConsolidateMemory,
            enableRecentChatsReference = current.enableRecentChatsReference,
            enableWebSearch = current.enableWebSearch,
            toolCallStrategy = current.toolCallStrategy,
            modeInjectionIds = current.modeInjectionIds,
            lorebookIds = current.lorebookIds,
            workspaceId = current.workspaceId,
            background = current.background,
            backgroundOpacity = current.backgroundOpacity,
            useAvatarAsBackground = current.useAvatarAsBackground,
            useGradientBackground = current.useGradientBackground,
            enableTimeReminder = current.enableTimeReminder,
            timeReminderIntervalMinutes = current.timeReminderIntervalMinutes,
        )
    } else {
        val validName = candidate.name.trim().takeIf { it.isNotEmpty() && it.length <= 120 }
        if (validName == null) {
            warnings += "历史快照中的角色名无效，已保留当前名称"
            next = next.copy(name = current.name)
        } else if (validName != candidate.name) {
            next = next.copy(name = validName)
        }
        if (next.description.length > 4000) {
            next = next.copy(description = next.description.take(4000))
            warnings += "角色简介超过 4000 字符，已截断"
        }
        if (current.memoryModeChosen && next.memoryMode != current.memoryMode) {
            warnings += "记忆模式已锁定，已保留当前模式"
            next = next.copy(memoryMode = current.memoryMode, memoryModeChosen = true)
        }
    }

    if (next.chatModelId != null && settings.findModelById(next.chatModelId)?.type != ModelType.CHAT) {
        removed += "chat_model_id:${next.chatModelId}"
        warnings += "原聊天模型已不存在或不再是 CHAT 模型，已改为跟随全局模型"
        next = next.copy(chatModelId = null)
    }
    if (next.memoryEmbeddingModelId != null &&
        settings.findModelById(next.memoryEmbeddingModelId)?.type != ModelType.EMBEDDING
    ) {
        removed += "memory_embedding_model_id:${next.memoryEmbeddingModelId}"
        warnings += "原记忆嵌入模型已不存在或不再是 EMBEDDING 模型，已清除绑定"
        next = next.copy(memoryEmbeddingModelId = null)
    }

    val validTags = settings.assistantTags.mapTo(mutableSetOf()) { it.id }
    if (next.tags.any { it !in validTags }) {
        removed += next.tags.filterNot { it in validTags }.map { "tag:$it" }
        warnings += "已移除不存在的角色标签"
        next = next.copy(tags = next.tags.filter { it in validTags })
    }

    val (candidateBound, candidateEnabled) = next.normalizedSkillBindingSets()
    val missingSkills = (candidateBound + candidateEnabled)
        .filterNot { it in installedSkills }
        .toSet()
    if (missingSkills.isNotEmpty()) {
        removed += missingSkills.sorted().map { "skill:$it" }
        warnings += "已移除不存在的 Skill 绑定：${missingSkills.sorted().joinToString()}"
    }
    val keptBound = candidateBound - missingSkills
    val keptEnabled = candidateEnabled - missingSkills
    if (next.boundSkills != keptBound || next.enabledSkills != keptEnabled) {
        next = next.copy(boundSkills = keptBound, enabledSkills = keptEnabled)
    }

    val validMcp = settings.mcpServers.mapTo(mutableSetOf()) { it.id }
    if (next.mcpServers.any { it !in validMcp }) {
        val missing = next.mcpServers.filterNot { it in validMcp }
        removed += missing.map { "mcp:$it" }
        warnings += "已移除不存在的 MCP 绑定：${missing.joinToString()}"
        next = next.copy(mcpServers = next.mcpServers - missing.toSet())
    }

    val validUiScripts = settings.uiScripts.mapTo(mutableSetOf()) { it.id }
    val validQuickMessages = settings.quickMessages.mapTo(mutableSetOf()) { it.id }
    if (next.uiScriptIds.any { it !in validUiScripts }) {
        val missing = next.uiScriptIds.filterNot { it in validUiScripts }
        removed += missing.map { "ui_script:$it" }
        warnings += "已移除不存在的 UI 脚本绑定"
        next = next.copy(uiScriptIds = next.uiScriptIds.filter { it in validUiScripts }.toSet())
    }
    if (next.quickMessageIds.any { it !in validQuickMessages }) {
        val missing = next.quickMessageIds.filterNot { it in validQuickMessages }
        removed += missing.map { "quick_message:$it" }
        warnings += "已移除不存在的快捷消息绑定"
        next = next.copy(quickMessageIds = next.quickMessageIds.filter { it in validQuickMessages }.toSet())
    }

    if (!locked) {
        val hiddenAllowed = current.modeInjectionIds.intersect(LuzzyPresetRules.hiddenInLists)
        val validPresets = LuzzyPresetRules.visible(settings.modeInjections).mapTo(mutableSetOf()) { it.id } +
            hiddenAllowed
        val validLorebooks = settings.lorebooks.mapTo(mutableSetOf()) { it.id }
        if (next.modeInjectionIds.any { it !in validPresets }) {
            val missing = next.modeInjectionIds.filterNot { it in validPresets }
            removed += missing.map { "preset:$it" }
            warnings += "已移除不存在的预设绑定"
            next = next.copy(modeInjectionIds = next.modeInjectionIds.filter { it in validPresets }.toSet())
        }
        if (next.lorebookIds.any { it !in validLorebooks }) {
            val missing = next.lorebookIds.filterNot { it in validLorebooks }
            removed += missing.map { "lorebook:$it" }
            warnings += "已移除不存在的世界书绑定"
            next = next.copy(lorebookIds = next.lorebookIds.filter { it in validLorebooks }.toSet())
        }
        val workspaceId = next.workspaceId
        if (workspaceId != null && (
                workspaceId == DefaultAssistant.workspaceUuid ||
                    (availableWorkspaceIds != null && workspaceId !in availableWorkspaceIds)
                )
        ) {
            removed += "workspace:$workspaceId"
            warnings += "原工作区不存在或不可由该角色使用，已解除绑定"
            next = next.copy(workspaceId = null)
        }
    }

    val validRegexes = next.regexes.filter { regex -> runCatching { Regex(regex.findRegex) }.isSuccess }
    if (validRegexes.size != next.regexes.size) {
        removed += next.regexes.filterNot { it in validRegexes }.map { "regex:${it.id}" }
        warnings += "已移除无效正则配置"
        next = next.copy(regexes = validRegexes)
    }

    next = next.withTimeInfoEnabled(
        next.id == DefaultAssistant.id ||
            next.enableTimeReminder ||
            LocalToolOption.TimeInfo in next.localTools,
    )
    return AssistantRestorePlan(
        assistant = next,
        warnings = warnings.distinct(),
        removedReferences = removed.distinct(),
    )
}

internal fun assistantArchiveJson(
    archive: me.rerere.rikkahub.data.model.AssistantArchive,
    settings: Settings,
    includeSnapshot: Boolean = true,
    localToolDisplay: ((LocalToolOption) -> LocalToolDisplayInfo?)? = null,
): JsonObject = obj(
    "archive_id" to archive.id,
    "kind" to archive.kind,
    "name" to archive.assistant.name,
    "assistant_id" to archive.assistant.id.toString(),
    "archived_at" to Instant.ofEpochMilli(archive.archivedAt).toString(),
    "reason" to archive.reason,
    "restorable" to (settings.assistants.none { it.id == archive.assistant.id }),
    "snapshot" to if (includeSnapshot) {
        archive.assistant.toFullJson(
            settings,
            includeFieldMetadata = false,
            localToolDisplay = localToolDisplay,
        )
    } else {
        null
    },
)

internal fun assistantRevisionJson(
    revision: me.rerere.rikkahub.data.model.AssistantRevision,
    includeSnapshot: Boolean = false,
): JsonObject = obj(
    "revision" to revision.id,
    "assistant_id" to revision.assistantId.toString(),
    "created_at" to Instant.ofEpochMilli(revision.createdAt).toString(),
    "reason" to revision.reason,
    "changed_fields" to revision.changedFields,
    "snapshot" to if (includeSnapshot) revision.assistant.toFullJson(
        me.rerere.rikkahub.data.datastore.Settings(),
        includeFieldMetadata = false,
    ) else null,
)
