package me.rerere.rikkahub.data.ai.tools.local

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.skills.SkillManager
import kotlin.uuid.Uuid

internal fun buildSelfResourceTools(
    context: Context,
    store: SettingsStore,
    conversations: ConversationRepository,
    skills: SkillManager,
    mcp: McpManager,
    ownerId: String,
    workspaceRepository: WorkspaceRepository? = null,
    preferredWorkspaceId: String? = null,
    onWorldbookDeleted: suspend (String) -> Unit = {},
): List<Tool> {
    val scope = SelfResourceScope(store, conversations, mcp, Uuid.parse(ownerId), onWorldbookDeleted)
    val skillBackend = ManagerSkillToolBackend(
        manager = skills,
        context = context,
        workspaceRepository = workspaceRepository,
        preferredWorkspaceId = preferredWorkspaceId,
    )
    val mcpBackend = ManagerMcpToolBackend(scope, mcp)
    return worldbookTools(scope) +
        skillTools(scope, skillBackend) +
        mcpTools(scope, mcpBackend)
}

/**
 * 系统分组工具的公共设置作用域。
 *
 * 工具实现只依赖该接口，真实运行由 [SelfResourceScope] 落盘，单元测试可用内存实现验证
 * 权限、作用域、原子更新与返回契约。
 */
internal interface SelfResourceStore {
    val ownerId: Uuid

    suspend fun readSettings(): Settings

    suspend fun update(transform: (Settings, Assistant) -> Settings): Settings

    fun owner(settings: Settings): Assistant =
        settings.assistants.firstOrNull { it.id == ownerId }
            ?: toolFailure("permission_denied", "当前角色不存在或已被删除")

    suspend fun syncSkillRename(
        assistantIds: Collection<Uuid>,
        previousName: String,
        newName: String,
    ) = Unit

    suspend fun onWorldbookDeleted(id: Uuid) = Unit
}

private val selfResourceUpdateMutex = Mutex()

private class SelfResourceScope(
    private val store: SettingsStore,
    private val conversations: ConversationRepository,
    private val mcp: McpManager,
    override val ownerId: Uuid,
    private val onWorldbookDeleted: suspend (String) -> Unit,
) : SelfResourceStore {
    override suspend fun readSettings(): Settings = store.awaitLoaded().also(::checkToolEnabled)

    override suspend fun update(transform: (Settings, Assistant) -> Settings): Settings =
        selfResourceUpdateMutex.withLock {
            // 设置与依赖方同步完成后才返回；不可取消，避免已落盘的配置只同步了一半。
            withContext(NonCancellable) {
                lateinit var old: Assistant
                lateinit var next: Assistant
                store.update { settings ->
                    checkToolEnabled(settings)
                    old = owner(settings)
                    val updated = transform(settings, old)
                    next = owner(updated)
                    updated
                }
                if (old.modeInjectionIds != next.modeInjectionIds || old.lorebookIds != next.lorebookIds) {
                    conversations.syncAssistantInjectionBindings(
                        ownerId,
                        old.modeInjectionIds,
                        next.modeInjectionIds,
                        old.lorebookIds,
                        next.lorebookIds,
                    )
                }
                if (old.mcpServers != next.mcpServers) mcp.syncAll()
                store.settingsFlow.value
            }
        }

    override suspend fun syncSkillRename(
        assistantIds: Collection<Uuid>,
        previousName: String,
        newName: String,
    ) {
        assistantIds.forEach { assistantId ->
            conversations.syncAssistantSkillRename(assistantId, previousName, newName)
        }
    }

    override suspend fun onWorldbookDeleted(id: Uuid) {
        onWorldbookDeleted(id.toString())
    }

    private fun checkToolEnabled(settings: Settings) {
        val owner = settings.assistants.firstOrNull { it.id == ownerId }
        if (owner == null || LocalToolOption.PresetToolManagement !in owner.effectiveLocalTools) {
            toolFailure("permission_denied", "预设与工具管理未开启")
        }
    }
}

internal class SelfResourceToolException(
    val code: String,
    override val message: String,
    val details: JsonObject = JsonObject(emptyMap()),
) : IllegalStateException(message)

internal fun toolFailure(code: String, message: String, vararg details: Pair<String, Any?>): Nothing {
    throw SelfResourceToolException(code, message, obj(*details))
}

internal fun requireWorldbookBound(owner: Assistant, id: Uuid) {
    if (id !in owner.lorebookIds) toolFailure("permission_denied", "世界书未绑定到当前角色")
}

internal fun requireSkillBound(owner: Assistant, name: String) {
    if (name !in owner.boundSkills) toolFailure("permission_denied", "Skill 未绑定到当前角色")
}

internal fun requireMcpBound(owner: Assistant, id: Uuid) {
    if (id !in owner.mcpServers) toolFailure("permission_denied", "MCP 未绑定到当前角色")
}

internal fun findBoundWorldbook(settings: Settings, owner: Assistant, id: Uuid): Lorebook {
    requireWorldbookBound(owner, id)
    return settings.lorebooks.firstOrNull { it.id == id }
        ?: toolFailure("not_found", "未找到世界书", "worldbook_id" to id.toString())
}

internal fun assistantReference(assistant: Assistant): JsonObject = obj(
    "assistant_id" to assistant.id.toString(),
    "name" to assistant.name,
)

internal fun jsonTool(
    name: String,
    description: String,
    properties: Map<String, JsonObject> = emptyMap(),
    required: List<String> = emptyList(),
    execute: suspend (JsonObject) -> JsonObject,
): Tool = Tool(
    name = name,
    description = description,
    parameters = {
        InputSchema.Obj(
            properties = JsonObject(properties),
            required = required.takeIf { it.isNotEmpty() },
        )
    },
    execute = { input ->
        val result = try {
            val output = execute(input.jsonObject)
            if ("ok" in output) output else JsonObject(output + ("ok" to JsonPrimitive(true)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SelfResourceToolException) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message)
                put("code", e.code)
                e.details.forEach { (key, value) ->
                    if (key !in RESERVED_RESULT_KEYS) put(key, value)
                }
            }
        } catch (e: IllegalArgumentException) {
            obj("ok" to false, "error" to (e.message ?: "参数不合法"), "code" to "invalid_argument")
        } catch (e: Throwable) {
            obj(
                "ok" to false,
                "error" to (e.message ?: "操作失败"),
                "code" to "operation_failed",
            )
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)

private val RESERVED_RESULT_KEYS = setOf("ok", "error", "code")

internal fun obj(vararg values: Pair<String, Any?>): JsonObject = buildJsonObject {
    values.forEach { (key, value) -> put(key, value.toJsonElement()) }
}

private fun Any?.toJsonElement(): JsonElement = when (this) {
    null -> JsonNull
    is JsonElement -> this
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Number -> {
        val double = toDouble()
        if (double.isFinite()) JsonPrimitive(this) else JsonNull
    }
    is Map<*, *> -> JsonObject(entries.associate { (key, value) -> key.toString() to value.toJsonElement() })
    is Iterable<*> -> JsonArray(map { it.toJsonElement() })
    is Array<*> -> JsonArray(map { it.toJsonElement() })
    else -> JsonPrimitive(toString())
}

internal fun strField(
    description: String,
    enumValues: List<String>? = null,
): JsonObject = buildJsonObject {
    put("type", "string")
    if (description.isNotBlank()) put("description", description)
    if (!enumValues.isNullOrEmpty()) {
        put("enum", JsonArray(enumValues.map(::JsonPrimitive)))
    }
}

internal fun boolField(description: String = "true 或 false"): JsonObject = buildJsonObject {
    put("type", "boolean")
    if (description.isNotBlank()) put("description", description)
}

internal fun intField(
    description: String = "",
    minimum: Int? = null,
    maximum: Int? = null,
): JsonObject = buildJsonObject {
    put("type", "integer")
    if (description.isNotBlank()) put("description", description)
    minimum?.let { put("minimum", it) }
    maximum?.let { put("maximum", it) }
}

internal fun arrayField(
    description: String = "",
    items: JsonObject = strField(""),
): JsonObject = buildJsonObject {
    put("type", "array")
    if (description.isNotBlank()) put("description", description)
    put("items", items)
}

internal fun objectField(
    description: String = "",
    properties: Map<String, JsonObject> = emptyMap(),
): JsonObject = buildJsonObject {
    put("type", "object")
    if (description.isNotBlank()) put("description", description)
    if (properties.isNotEmpty()) put("properties", JsonObject(properties))
}

internal fun anyField(description: String = ""): JsonObject = buildJsonObject {
    if (description.isNotBlank()) put("description", description)
}

internal fun JsonObject.hasValue(key: String): Boolean = containsKey(key) && this[key] !is JsonNull

internal fun JsonObject.stringField(key: String): String? {
    if (!containsKey(key)) return null
    val value = get(key)
    if (value is JsonNull) return null
    val primitive = value as? JsonPrimitive
        ?: toolFailure("invalid_argument", "字段 $key 必须是字符串", "field" to key)
    if (!primitive.isString) {
        toolFailure("invalid_argument", "字段 $key 必须是字符串", "field" to key)
    }
    return primitive.contentOrNull
}

internal fun JsonObject.nonBlankStringField(key: String): String? =
    stringField(key)?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonObject.boolFieldValue(key: String): Boolean? {
    if (!containsKey(key)) return null
    val value = get(key)
    if (value is JsonNull) return null
    val primitive = value as? JsonPrimitive
        ?: toolFailure("invalid_argument", "字段 $key 必须是布尔值", "field" to key)
    if (primitive.isString || primitive.booleanOrNull == null) {
        toolFailure("invalid_argument", "字段 $key 必须是布尔值", "field" to key)
    }
    return primitive.booleanOrNull
}

internal fun JsonObject.intFieldValue(key: String): Int? {
    if (!containsKey(key)) return null
    val value = get(key)
    if (value is JsonNull) return null
    val primitive = value as? JsonPrimitive
        ?: toolFailure("invalid_argument", "字段 $key 必须是整数", "field" to key)
    return primitive.intOrNull
        ?: toolFailure("invalid_argument", "字段 $key 必须是整数", "field" to key)
}

internal fun JsonObject.longFieldValue(key: String): Long? {
    if (!containsKey(key)) return null
    val value = get(key)
    if (value is JsonNull) return null
    val primitive = value as? JsonPrimitive
        ?: toolFailure("invalid_argument", "字段 $key 必须是整数", "field" to key)
    return primitive.longOrNull
        ?: toolFailure("invalid_argument", "字段 $key 必须是整数", "field" to key)
}

internal fun JsonObject.stringListField(key: String): List<String>? {
    if (!containsKey(key)) return null
    val value = get(key)
    if (value is JsonNull) return null
    val array = value as? JsonArray
        ?: toolFailure("invalid_argument", "字段 $key 必须是字符串数组", "field" to key)
    return array.mapIndexed { index, element ->
        val primitive = element as? JsonPrimitive
        if (primitive == null || !primitive.isString) {
            toolFailure(
                "invalid_argument",
                "字段 $key 的第 ${index + 1} 项必须是字符串",
                "field" to key,
                "index" to index,
            )
        }
        primitive.contentOrNull.orEmpty()
    }
}

internal fun JsonObject.uuidFieldValue(key: String): Uuid? {
    if (!containsKey(key) || get(key) is JsonNull) return null
    val raw = stringField(key)?.trim().orEmpty()
    if (raw.isEmpty()) toolFailure("invalid_argument", "字段 $key 不能为空", "field" to key)
    return runCatching { Uuid.parse(raw) }.getOrNull()
        ?: toolFailure("invalid_argument", "字段 $key 不是有效的 UUID", "field" to key)
}
