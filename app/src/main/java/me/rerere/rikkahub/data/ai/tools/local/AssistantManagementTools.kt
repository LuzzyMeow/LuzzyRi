package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.NonCancellable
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
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.data.model.LuzzyPresetRules
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.model.withTimeInfoEnabled
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.uuid.Uuid

fun buildAssistantManagementTools(
    settingsStore: SettingsStore,
    conversationRepository: ConversationRepository,
    ownerId: String,
    skillManager: SkillManager,
): List<Tool> {
    val scope = RoleToolScope(settingsStore, conversationRepository, ownerId, LocalToolOption.AssistantManagement)
    return listOf(
        roleTool("assistant_list", "List the roles this role can manage.") {
            val settings = scope.readSettings()
            buildJsonObject {
                put("roles", JsonArray(scope.visibleRoles(settings).map { it.summary() }))
            }
        },
        roleTool("assistant_get", "Inspect editable settings for an accessible role.", targetProperties) { args ->
            scope.target(scope.readSettings(), args).settingsView()
        },
        roleTool(
            "assistant_update",
            "Update supplied settings only. Omit assistant_id to edit yourself. " +
                "Use null to reset chat_model_id, temperature, top_p or max_tokens.",
            targetProperties + roleSettingProperties,
        ) { args ->
            if (args.keys.none { it in roleSettingProperties }) invalid("Supply at least one editable setting.")
            val installedSkills = skillManager.listSkills().mapTo(hashSetOf()) { it.name }
            scope.update(args, transform = { settings, target -> target.applySettings(settings, args, installedSkills) })
                .settingsView()
        },
    )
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
                put("skills", JsonArray(target.enabledSkills.sorted().map(::JsonPrimitive)))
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
        properties = bindingProperties,
        required = listOf("kind", "id"),
    ) { args ->
        val target = scope.update(args) { _, role ->
            when (args.string("kind")) {
                "skill" -> role.copy(enabledSkills = role.enabledSkills.removeBound(args.string("id")))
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

private class RoleToolScope(
    private val store: SettingsStore,
    private val conversations: ConversationRepository,
    ownerId: String,
    private val option: LocalToolOption,
) {
    private val ownerId = parseUuid(ownerId)

    private fun checkOwner(settings: Settings) {
        val owner = settings.assistants.firstOrNull { it.id == ownerId }
        if (owner == null || option !in owner.effectiveLocalTools) invalid("This role's management tool is disabled.")
    }

    suspend fun readSettings(): Settings = store.awaitLoaded().also(::checkOwner)

    fun visibleRoles(settings: Settings): List<Assistant> = settings.assistants.filter {
        ownerId == DefaultAssistant.id || it.id == ownerId
    }

    fun target(settings: Settings, args: JsonObject): Assistant {
        val id = args.uuid("assistant_id") ?: ownerId
        return visibleRoles(settings).firstOrNull { it.id == id }
            ?: invalid("The requested role is unavailable to this tool.")
    }

    suspend fun update(args: JsonObject, transform: (Settings, Assistant) -> Assistant): Assistant =
        bindingUpdateMutex.withLock {
            // Keep settings and inherited conversation bindings together even if generation is cancelled.
            withContext(NonCancellable) {
                lateinit var previous: Assistant
                lateinit var next: Assistant
                store.update { settings ->
                    checkOwner(settings)
                    previous = target(settings, args)
                    next = transform(settings, previous)
                    settings.copy(assistants = settings.assistants.map { if (it.id == next.id) next else it })
                }
                // Binding edits validate the requested IDs and reject built-in roles before writing.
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
                    ?: invalid("The requested role is no longer available.")
            }
        }
}

private val Assistant.bindingsLocked: Boolean get() = id == DefaultAssistant.id || isBuiltIn

private fun Assistant.summary(): JsonObject = buildJsonObject {
    put("id", id.toString())
    put("name", name)
    put("built_in", bindingsLocked)
}

private fun Assistant.settingsView(): JsonObject = buildJsonObject {
    summary().forEach { (key, value) -> put(key, value) }
    put("chat_model_id", chatModelId?.toString())
    put("stream_output", streamOutput)
    put("reasoning_level", reasoningLevel.name)
    put("temperature", temperature?.let(::JsonPrimitive) ?: JsonNull)
    put("top_p", topP?.let(::JsonPrimitive) ?: JsonNull)
    put("max_tokens", maxTokens?.let(::JsonPrimitive) ?: JsonNull)
    put("context_message_limit", contextMessageLimit)
    put("enable_memory", enableMemory)
    put("auto_consolidate_memory", autoConsolidateMemory)
    put("enable_recent_chats_reference", enableRecentChatsReference)
    put("enable_web_search", enableWebSearch)
    put("tool_call_strategy", toolCallStrategy.name)
    put("system_prompt", systemPrompt)
    put("local_tools", JsonArray(effectiveLocalTools.map { JsonPrimitive(it.toolKey()) }))
    put("skills", JsonArray(enabledSkills.sorted().map(::JsonPrimitive)))
    put("mcp_servers", JsonArray(mcpServers.map { JsonPrimitive(it.toString()) }))
    put("presets", JsonArray(modeInjectionIds.map { JsonPrimitive(it.toString()) }))
    put("lorebooks", JsonArray(lorebookIds.map { JsonPrimitive(it.toString()) }))
}

private val fixedRoleFields = setOf(
    "name", "enable_memory", "auto_consolidate_memory", "enable_recent_chats_reference",
    "enable_web_search", "tool_call_strategy", "presets", "lorebooks",
)

private val targetProperties = mapOf(
    "assistant_id" to field("string", "Target role UUID. Defaults to the calling role. Only 鹿溪 can target another role."),
)

private val roleSettingProperties = mapOf(
    "name" to field("string", "Display name."),
    "system_prompt" to field("string", "Replacement role prompt. An empty string clears it."),
    "chat_model_id" to field("string", "Configured chat model UUID. JSON null follows the default."),
    "stream_output" to field("boolean", "Stream model output."),
    "reasoning_level" to field("string", "Reasoning level.", *ReasoningLevel.entries.map { it.name }.toTypedArray()),
    "temperature" to field("number", "Temperature from 0 to 2, or JSON null."),
    "top_p" to field("number", "Top P from 0 to 1, or JSON null."),
    "max_tokens" to field("integer", "Positive output token limit, or JSON null."),
    "context_message_limit" to field("integer", "Nonnegative context message limit. Zero means unlimited."),
    "enable_memory" to field("boolean", "Enable memory for this role."),
    "auto_consolidate_memory" to field("boolean", "Automatically consolidate memory."),
    "enable_recent_chats_reference" to field("boolean", "Enable recent chat references."),
    "enable_web_search" to field("boolean", "Enable web search for this role."),
    "tool_call_strategy" to field("string", "Tool call strategy.", "AUTO", "REQUIRED"),
    "local_tools" to stringArray("Replace the role's local tools using their setting IDs."),
    "skills" to stringArray("Replace the role's enabled installed skills by name."),
    "mcp_servers" to stringArray("Replace the role's MCP server UUIDs."),
    "presets" to stringArray("Replace the role's preset UUIDs."),
    "lorebooks" to stringArray("Replace the role's lorebook UUIDs."),
)

private val localToolOptions = ALL_LOCAL_TOOL_OPTIONS + CRAFT_TOOL_OPTIONS + FIXED_SYSTEM_TOOLS + listOf(
    LocalToolOption.BilibiliVideo, LocalToolOption.KnowledgeBase, LocalToolOption.RpEnhanced,
)

private fun LocalToolOption.toolKey(): String =
    ((JsonInstant.encodeToJsonElement(LocalToolOption.serializer(), this) as JsonObject)
        .getValue(JsonInstant.configuration.classDiscriminator) as JsonPrimitive).content

private fun Assistant.applySettings(settings: Settings, args: JsonObject, installedSkills: Set<String>): Assistant {
    if (bindingsLocked && args.keys.any { it in fixedRoleFields }) invalid("One or more settings are fixed for this role.")
    val modelId = if ("chat_model_id" in args) args.uuid("chat_model_id") else chatModelId
    if ("chat_model_id" in args && modelId != null && settings.findModelById(modelId)?.type != ModelType.CHAT) {
        invalid("chat_model_id must identify a configured chat model.")
    }
    val tools = args.strings("local_tools")?.map { key ->
        localToolOptions.firstOrNull { it.toolKey() == key } ?: invalid("Unknown local tool: $key.")
    }
    val skills = args.strings("skills")?.also { if (!installedSkills.containsAll(it)) invalid("Unknown skill.") }
    val servers = args.bindingIds("mcp_servers", settings.mcpServers.map { it.id })
    val presets = args.bindingIds("presets", LuzzyPresetRules.visible(settings.modeInjections).map { it.id })
    val books = args.bindingIds("lorebooks", settings.lorebooks.map { it.id })
    val updated = copy(
        name = args.string("name")?.trim()?.also { if (it.isBlank()) invalid("name must not be blank.") } ?: name,
        systemPrompt = args.string("system_prompt") ?: systemPrompt,
        chatModelId = modelId,
        streamOutput = args.bool("stream_output") ?: streamOutput,
        reasoningLevel = args.enum<ReasoningLevel>("reasoning_level") ?: reasoningLevel,
        temperature = if ("temperature" in args) args.number("temperature", 0f..2f) else temperature,
        topP = if ("top_p" in args) args.number("top_p", 0f..1f) else topP,
        maxTokens = if ("max_tokens" in args) args.integer("max_tokens", 1) else maxTokens,
        contextMessageLimit = args.integer("context_message_limit", 0) ?: contextMessageLimit,
        enableMemory = args.bool("enable_memory") ?: enableMemory,
        autoConsolidateMemory = args.bool("auto_consolidate_memory") ?: autoConsolidateMemory,
        enableRecentChatsReference = args.bool("enable_recent_chats_reference") ?: enableRecentChatsReference,
        enableWebSearch = args.bool("enable_web_search") ?: enableWebSearch,
        toolCallStrategy = args.enum<ToolChoiceMode>("tool_call_strategy") ?: toolCallStrategy,
        localTools = tools ?: localTools,
        enabledSkills = skills ?: enabledSkills,
        mcpServers = servers ?: mcpServers,
        modeInjectionIds = presets?.plus(modeInjectionIds.intersect(LuzzyPresetRules.hiddenInLists)) ?: modeInjectionIds,
        lorebookIds = books ?: lorebookIds,
    )
    return if (tools == null) updated else updated.withTimeInfoEnabled(LocalToolOption.TimeInfo in tools)
}

private fun JsonObject.strings(key: String): Set<String>? = get(key)?.let { value ->
    if (value !is JsonArray) invalid("$key must be a list of strings.")
    value.mapTo(linkedSetOf()) { item ->
        (item as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid("$key must contain strings.")
    }
}

private fun JsonObject.bindingIds(key: String, available: List<Uuid>): Set<Uuid>? = strings(key)?.mapTo(linkedSetOf()) {
    parseUuid(it)?.takeIf(available::contains) ?: invalid("Unknown resource in $key.")
}

private fun stringArray(description: String): JsonObject = buildJsonObject {
    put("type", "array")
    put("description", description)
    put("items", buildJsonObject { put("type", "string") })
}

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
        } catch (e: RoleToolException) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message)
            }
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)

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
