package me.rerere.rikkahub.data.ai.tools.local

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.uiscript.CharxAssetStore
import me.rerere.rikkahub.data.ai.uiscript.CharxImporter
import me.rerere.rikkahub.data.ai.uiscript.UiScriptFolders
import me.rerere.rikkahub.data.ai.uiscript.UiScriptHistoryStore
import me.rerere.rikkahub.data.ai.uiscript.uiScriptRegexError
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.data.model.UiScript
import me.rerere.rikkahub.data.model.UiScriptAsset
import me.rerere.rikkahub.data.model.UiScriptRegexRule
import me.rerere.rikkahub.data.model.UiScriptRegexType
import me.rerere.rikkahub.data.model.UiScriptSettings
import me.rerere.rikkahub.data.model.UiScriptVariableField
import me.rerere.rikkahub.data.model.UiScriptVariableMode
import java.io.File
import java.util.Base64
import kotlin.uuid.Uuid

internal const val UI_SCRIPT_MANAGE_TOOL_NAME = "ui_script_manage"
internal const val UI_SCRIPT_DISPLAY_NAME_ZH = "UI 脚本"

private const val MAX_SCRIPT_TEXT_BYTES = 512 * 1024
private const val MAX_RULE_BYTES = 64 * 1024
private const val MAX_VARIABLES = 1_000
private const val MAX_ASSET_BYTES = 8 * 1024 * 1024
private const val DEFAULT_PAGE_SIZE = 20
private const val MAX_PAGE_SIZE = 100

private val uiScriptJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * UI 脚本管理工具。
 *
 * 一个系统分组工具集中处理 list/get/update/history/rollback/resource_list/resource_update，
 * 避免把十几个独立 tool 塞进模型上下文。所有写操作都要求脚本绑定在当前角色名下，
 * 并支持 dry_run、expected_revision、历史快照和回滚。
 */
fun buildUiScriptManagementTools(
    context: Context,
    settingsStore: SettingsStore,
    ownerId: String,
    displayName: String = UI_SCRIPT_DISPLAY_NAME_ZH,
): List<Tool> = listOf(
    Tool(
        name = UI_SCRIPT_MANAGE_TOOL_NAME,
        description = """
            $displayName 工具。管理已绑定到当前角色的 UI 脚本，不会访问其他角色的脚本。
            action=list/get/update/history/rollback/asset_list/asset_update。
            读取返回脚本名称、启用、修订号、规则/变量/资源摘要与完整正文；写操作支持
            dry_run 预览 diff、expected_revision 并发校验、修改前历史快照，以及按修订回滚。
            资源数量可能很大，asset_list 必须分页并可按名称检索；单次资源修改只接受明确名称。
            当前角色不可见或未绑定的脚本、内置只读脚本一律拒绝读写。
        """.trimIndent().replace("\n", " "),
        needsApproval = { false },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", buildJsonObject {
                        put("type", "string")
                        put(
                            "enum",
                            buildJsonArray {
                                add("list"); add("get"); add("update"); add("history"); add("rollback")
                                add("asset_list"); add("asset_update")
                            },
                        )
                    })
                    put("script_id", buildJsonObject {
                        put("type", "string")
                        put("description", "脚本 UUID；与 script_name 二选一。")
                    })
                    put("script_name", buildJsonObject {
                        put("type", "string")
                        put("description", "脚本名称，必须唯一匹配当前角色已绑定脚本。")
                    })
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "list/asset_list 的名称或描述关键词。")
                    })
                    put("page", buildJsonObject {
                        put("type", "integer")
                        put("description", "页码，从 1 开始。")
                    })
                    put("page_size", buildJsonObject {
                        put("type", "integer")
                        put("description", "每页数量，1-$MAX_PAGE_SIZE，默认 $DEFAULT_PAGE_SIZE。")
                    })
                    put("expected_revision", buildJsonObject {
                        put("type", "integer")
                        put("description", "可选；当前脚本修订号不是此值时返回 conflict。")
                    })
                    put("dry_run", buildJsonObject {
                        put("type", "boolean")
                        put("description", "只预览修改，不写入、不建快照。")
                    })
                    put("new_name", buildJsonObject { put("type", "string") })
                    put("description", buildJsonObject { put("type", "string") })
                    put("enabled", buildJsonObject { put("type", "boolean") })
                    put("bound_assistant_ids", buildJsonObject {
                        put("type", "array")
                        put("items", buildJsonObject { put("type", "string") })
                        put("description", "当前角色可见的角色 UUID 列表；省略时不改绑定。")
                    })
                    put("background_html", buildJsonObject { put("type", "string") })
                    put("variable_prompt", buildJsonObject { put("type", "string") })
                    put("variable_schema_json", buildJsonObject { put("type", "string") })
                    put("trigger_lua_code", buildJsonObject { put("type", "string") })
                    put("default_variables", buildJsonObject {
                        put("type", "object")
                        put("description", "完整替换默认变量；键和值都必须是字符串。")
                    })
                    put("remove_variable_keys", buildJsonObject {
                        put("type", "array")
                        put("items", buildJsonObject { put("type", "string") })
                    })
                    put("regex_rules", buildJsonObject {
                        put("type", "array")
                        put("description", "完整替换规则；每项可含 id/name/enabled/type/pattern/replacement/flags/able_flag。")
                        put("items", buildJsonObject { put("type", "object") })
                    })
                    put("variable_fields", buildJsonObject {
                        put("type", "array")
                        put("description", "完整替换变量字段定义。")
                        put("items", buildJsonObject { put("type", "object") })
                    })
                    put("variable_system_enabled", buildJsonObject { put("type", "boolean") })
                    put("variable_mode", buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray { add("main_model"); add("analysis_model") })
                    })
                    put("variable_analysis_model_id", buildJsonObject { put("type", "string") })
                    put("auto_retry_on_parse_error", buildJsonObject { put("type", "boolean") })
                    put("max_auto_retry_count", buildJsonObject { put("type", "integer") })
                    put("enable_background_embed", buildJsonObject { put("type", "boolean") })
                    put("enable_audio_assets", buildJsonObject { put("type", "boolean") })
                    put("enable_lua_triggers", buildJsonObject { put("type", "boolean") })
                    put("enable_interactive_html", buildJsonObject { put("type", "boolean") })
                    put("history_revision", buildJsonObject {
                        put("type", "integer")
                        put("description", "rollback 要恢复的历史修订号。")
                    })
                    put("operation", buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray { add("rename"); add("replace"); add("delete") })
                    })
                    put("resource_name", buildJsonObject { put("type", "string") })
                    put("new_resource_name", buildJsonObject { put("type", "string") })
                    put("resource_mime_type", buildJsonObject { put("type", "string") })
                    put("resource_base64", buildJsonObject {
                        put("type", "string")
                        put("description", "replace 时的文件内容，最大 8 MiB。")
                    })
                    put("resource_relative_path", buildJsonObject {
                        put("type", "string")
                        put("description", "replace 时从 app filesDir 复制文件；与 base64 二选一。")
                    })
                },
                required = listOf("action"),
            )
        },
        execute = execute@ { input ->
            executeUiScriptManagement(
                context = context,
                settingsStore = settingsStore,
                ownerId = ownerId,
                displayName = displayName,
                args = input,
            )
        },
    )
)

private suspend fun executeUiScriptManagement(
    context: Context,
    settingsStore: SettingsStore,
    ownerId: String,
    displayName: String,
    args: JsonElement,
): List<UIMessagePart> {
    val params = runCatching { args.jsonObject }.getOrElse {
        return uiScriptResult(toolError("INVALID_ARGUMENT", "参数必须是 JSON 对象。"))
    }
    val action = params.string("action")?.trim()?.lowercase()
        ?: return uiScriptResult(toolError("MISSING_ACTION", "缺少 action。"))
    val owner = parseUuid(ownerId)
        ?: return uiScriptResult(toolError("INVALID_CONTEXT", "当前角色 ID 无效。"))
    val settings = settingsStore.awaitLoaded()
    return when (action) {
        "list" -> uiScriptList(settings, owner, params, displayName)
        "get" -> uiScriptGet(settings, owner, params, displayName)
        "update" -> uiScriptUpdate(context, settingsStore, settings, owner, params, displayName)
        "history" -> uiScriptHistory(context, settings, owner, params, displayName)
        "rollback" -> uiScriptRollback(context, settingsStore, settings, owner, params, displayName)
        "asset_list" -> uiScriptAssetList(settings, owner, params, displayName)
        "asset_update" -> uiScriptAssetUpdate(context, settingsStore, settings, owner, params, displayName)
        else -> uiScriptResult(toolError("UNSUPPORTED_ACTION", "不支持的 action：$action"))
    }
}

private fun uiScriptList(
    settings: Settings,
    owner: Uuid,
    params: JsonObject,
    displayName: String,
): List<UIMessagePart> {
    val bound = boundScripts(settings, owner)
    val query = params.string("query").orEmpty().trim()
    val page = page(params)
    val pageSize = pageSize(params)
    val matched = bound.filter { script ->
        query.isBlank() ||
            script.name.contains(query, ignoreCase = true) ||
            script.description.contains(query, ignoreCase = true)
    }
    val slice = matched.drop((page - 1) * pageSize).take(pageSize)
    val payload = buildJsonObject {
        put("ok", true)
        put("tool", UI_SCRIPT_MANAGE_TOOL_NAME)
        put("display_name", displayName)
        put("action", "list")
        put("total", matched.size)
        put("page", page)
        put("page_size", pageSize)
        put("has_more", page * pageSize < matched.size)
        putJsonArray("scripts") {
            slice.forEach { add(scriptSummaryJson(it, settings)) }
        }
    }
    return uiScriptResult(payload)
}

private fun uiScriptGet(
    settings: Settings,
    owner: Uuid,
    params: JsonObject,
    displayName: String,
): List<UIMessagePart> {
    val script = resolveScript(settings, owner, params)
        ?: return uiScriptResult(toolError("NOT_FOUND", "当前角色没有匹配的 UI 脚本。"))
    val page = page(params)
    val pageSize = pageSize(params)
    val assets = script.assets
    val payload = buildJsonObject {
        put("ok", true)
        put("tool", UI_SCRIPT_MANAGE_TOOL_NAME)
        put("display_name", displayName)
        put("action", "get")
        put("script", scriptJson(script, settings))
        putJsonObject("assets") {
            put("total", assets.size)
            put("page", page)
            put("page_size", pageSize)
            put("has_more", page * pageSize < assets.size)
            putJsonArray("items") {
                assets.drop((page - 1) * pageSize).take(pageSize).forEach { asset ->
                    add(buildJsonObject {
                        put("name", asset.name)
                        put("mime_type", asset.mimeType)
                        put("relative_path", asset.relativePath)
                    })
                }
            }
        }
        put("runtime_settings", runtimeSettingsJson(settings.uiScriptSettings))
    }
    return uiScriptResult(payload)
}

private suspend fun uiScriptUpdate(
    context: Context,
    settingsStore: SettingsStore,
    settings: Settings,
    owner: Uuid,
    params: JsonObject,
    displayName: String,
): List<UIMessagePart> {
    val script = resolveScript(settings, owner, params)
        ?: return uiScriptResult(toolError("NOT_FOUND", "当前角色没有匹配的 UI 脚本。"))
    if (script.readOnly) {
        return uiScriptResult(toolError("READ_ONLY", "该 UI 脚本是只读脚本，不能修改。"))
    }
    val expectedRevision = params.long("expected_revision")
    if (expectedRevision != null && expectedRevision != script.revision) {
        return uiScriptResult(toolConflict(script.revision))
    }
    val runtimePatch = hasRuntimePatch(params)

    val parsed = runCatching {
        buildUpdatedScript(script, settings, owner, params)
    }.getOrElse {
        return uiScriptResult(toolError("VALIDATION_FAILED", it.message ?: "脚本参数不合法。"))
    }
    val after = parsed.copy(revision = script.revision + 1)
    val changedFields = changedFields(script, after)
    val dryRun = params.bool("dry_run") == true
    if (dryRun) {
        return uiScriptResult(
            buildJsonObject {
                put("ok", true)
                put("tool", UI_SCRIPT_MANAGE_TOOL_NAME)
                put("display_name", displayName)
                put("action", "update")
                put("dry_run", true)
                put("revision", script.revision)
                putJsonArray("changed_fields") { changedFields.forEach { add(it) } }
                put("before", scriptJson(script, settings))
                put("after", scriptJson(after, settings))
                put(
                    "runtime_settings",
                    runtimeSettingsJson(
                        if (runtimePatch) applyRuntimePatch(settings.uiScriptSettings, params)
                        else settings.uiScriptSettings,
                    ),
                )
            }
        )
    }

    val history = UiScriptHistoryStore(context.filesDir, script.id)
    var updated: UiScript? = null
    try {
        settingsStore.update { latest ->
            val current = requireCurrentWritableBound(latest, owner, script.id)
            if (current.revision != script.revision) throw UiScriptToolException("CONFLICT", "脚本已被其他人修改。")
            val resolvedBound = resolveBoundAssistants(latest, owner, params)
            val next = buildUpdatedScript(current, latest, owner, params).copy(revision = current.revision + 1)
            history.snapshot(current)
            updated = next
            val assistants = applyBindings(latest, owner, current.id, resolvedBound)
            latest.copy(
                uiScripts = latest.uiScripts.map { if (it.id == next.id) next else it },
                assistants = assistants,
                uiScriptSettings = if (runtimePatch) {
                    applyRuntimePatch(latest.uiScriptSettings, params)
                } else {
                    latest.uiScriptSettings
                },
            )
        }
    } catch (e: UiScriptToolException) {
        return uiScriptResult(toolError(e.code, e.message.orEmpty(), extra = e.extra))
    } catch (e: Exception) {
        return uiScriptResult(toolError("UPDATE_FAILED", e.message ?: "写入 UI 脚本失败。"))
    }
    val final = updated ?: return uiScriptResult(toolError("UPDATE_FAILED", "脚本未写入。"))
    return uiScriptResult(
        buildJsonObject {
            put("ok", true)
            put("tool", UI_SCRIPT_MANAGE_TOOL_NAME)
            put("display_name", displayName)
            put("action", "update")
            put("dry_run", false)
            put("history_snapshot_revision", script.revision)
            put("revision", final.revision)
            putJsonArray("changed_fields") { changedFields.forEach { add(it) } }
            put("script", scriptJson(final, settings))
            put(
                "runtime_settings",
                runtimeSettingsJson(
                    if (runtimePatch) applyRuntimePatch(settings.uiScriptSettings, params)
                    else settings.uiScriptSettings,
                ),
            )
        }
    )
}

private fun uiScriptHistory(
    context: Context,
    settings: Settings,
    owner: Uuid,
    params: JsonObject,
    displayName: String,
): List<UIMessagePart> {
    val script = resolveScript(settings, owner, params)
        ?: return uiScriptResult(toolError("NOT_FOUND", "当前角色没有匹配的 UI 脚本。"))
    val entries = UiScriptHistoryStore(context.filesDir, script.id).list()
    return uiScriptResult(
        buildJsonObject {
            put("ok", true)
            put("tool", UI_SCRIPT_MANAGE_TOOL_NAME)
            put("display_name", displayName)
            put("action", "history")
            put("script_id", script.id.toString())
            put("current_revision", script.revision)
            putJsonArray("revisions") {
                entries.forEach { entry ->
                    add(buildJsonObject {
                        put("revision", entry.revision)
                        put("updated_at", entry.updatedAt)
                        put("bytes", entry.bytes)
                    })
                }
            }
        }
    )
}

private suspend fun uiScriptRollback(
    context: Context,
    settingsStore: SettingsStore,
    settings: Settings,
    owner: Uuid,
    params: JsonObject,
    displayName: String,
): List<UIMessagePart> {
    val script = resolveScript(settings, owner, params)
        ?: return uiScriptResult(toolError("NOT_FOUND", "当前角色没有匹配的 UI 脚本。"))
    if (script.readOnly) {
        return uiScriptResult(toolError("READ_ONLY", "该 UI 脚本是只读脚本。"))
    }
    val revision = params.long("history_revision")
        ?: params.long("revision")
        ?: return uiScriptResult(toolError("MISSING_REVISION", "缺少 history_revision。"))
    val store = UiScriptHistoryStore(context.filesDir, script.id)
    val historical = store.read(revision)
        ?: return uiScriptResult(toolError("NOT_FOUND", "没有找到修订 $revision 的快照。"))
    val expectedRevision = params.long("expected_revision")
    if (expectedRevision != null && expectedRevision != script.revision) {
        return uiScriptResult(toolConflict(script.revision))
    }
    val restored = historical.copy(
        id = script.id,
        revision = script.revision + 1,
        readOnly = script.readOnly,
    )
    if (params.bool("dry_run") == true) {
        return uiScriptResult(
            buildJsonObject {
                put("ok", true)
                put("action", "rollback")
                put("dry_run", true)
                put("revision", script.revision)
                putJsonObject("would_restore") {
                    put("from_revision", revision)
                    put("to_revision", restored.revision)
                }
                put("script", scriptJson(restored, settings))
            }
        )
    }
    try {
        settingsStore.update { latest ->
            val current = requireCurrentWritableBound(latest, owner, script.id)
            if (current.revision != script.revision) throw UiScriptToolException("CONFLICT", "脚本已被其他人修改。")
            val target = historical.copy(
                id = current.id,
                revision = current.revision + 1,
                readOnly = current.readOnly,
            )
            store.snapshot(current)
            store.restoreFiles(historical, revision)
            latest.copy(uiScripts = latest.uiScripts.map { if (it.id == target.id) target else it })
        }
    } catch (e: UiScriptToolException) {
        return uiScriptResult(toolError(e.code, e.message.orEmpty()))
    } catch (e: Exception) {
        return uiScriptResult(toolError("ROLLBACK_FAILED", e.message ?: "回滚失败。"))
    }
    return uiScriptResult(
        buildJsonObject {
            put("ok", true)
            put("action", "rollback")
            put("dry_run", false)
            put("restored_from_revision", revision)
            put("revision", restored.revision)
        }
    )
}

private fun uiScriptAssetList(
    settings: Settings,
    owner: Uuid,
    params: JsonObject,
    displayName: String,
): List<UIMessagePart> {
    val script = resolveScript(settings, owner, params)
        ?: return uiScriptResult(toolError("NOT_FOUND", "当前角色没有匹配的 UI 脚本。"))
    val query = params.string("query").orEmpty().trim()
    val page = page(params)
    val pageSize = pageSize(params)
    val matched = script.assets.filter { it.name.contains(query, ignoreCase = true) }
    return uiScriptResult(
        buildJsonObject {
            put("ok", true)
            put("tool", UI_SCRIPT_MANAGE_TOOL_NAME)
            put("display_name", displayName)
            put("action", "asset_list")
            put("script_id", script.id.toString())
            put("total", matched.size)
            put("page", page)
            put("page_size", pageSize)
            put("has_more", page * pageSize < matched.size)
            putJsonArray("items") {
                matched.drop((page - 1) * pageSize).take(pageSize).forEach { asset ->
                    add(buildJsonObject {
                        put("name", asset.name)
                        put("mime_type", asset.mimeType)
                        put("relative_path", asset.relativePath)
                    })
                }
            }
        }
    )
}

private suspend fun uiScriptAssetUpdate(
    context: Context,
    settingsStore: SettingsStore,
    settings: Settings,
    owner: Uuid,
    params: JsonObject,
    displayName: String,
): List<UIMessagePart> {
    val script = resolveScript(settings, owner, params)
        ?: return uiScriptResult(toolError("NOT_FOUND", "当前角色没有匹配的 UI 脚本。"))
    if (script.readOnly) {
        return uiScriptResult(toolError("READ_ONLY", "该 UI 脚本是只读脚本。"))
    }
    val operation = params.string("operation")?.trim()?.lowercase()
        ?: return uiScriptResult(toolError("MISSING_OPERATION", "缺少 operation（rename/replace/delete）。"))
    val resourceName = params.string("resource_name")?.trim()
        ?: return uiScriptResult(toolError("MISSING_RESOURCE", "缺少 resource_name。"))
    val asset = script.assets.firstOrNull { it.name == resourceName }
        ?: return uiScriptResult(toolError("NOT_FOUND", "脚本中没有资源：$resourceName"))
    val expectedRevision = params.long("expected_revision")
    if (expectedRevision != null && expectedRevision != script.revision) {
        return uiScriptResult(toolConflict(script.revision))
    }
    val dryRun = params.bool("dry_run") == true
    val newAssets = script.assets.toMutableList()
    var removed: UiScriptAsset? = null
    var renamed: Pair<String, String>? = null
    var relativePath = asset.relativePath
    var pendingAssetTarget: File? = null
    when (operation) {
        "rename" -> {
            val newName = params.string("new_resource_name")?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return uiScriptResult(toolError("MISSING_RESOURCE_NAME", "rename 需要 new_resource_name。"))
            validateResourceName(newName)
            if (script.assets.any { it.name == newName && it.name != resourceName }) {
                return uiScriptResult(toolError("ALREADY_EXISTS", "资源名已存在：$newName"))
            }
            val index = newAssets.indexOf(asset)
            newAssets[index] = asset.copy(name = newName)
            renamed = resourceName to newName
        }

        "delete" -> {
            newAssets.remove(asset)
            removed = asset
        }

        "replace" -> {
            val mime = params.string("resource_mime_type")?.trim()?.takeIf { it.isNotBlank() }
                ?: asset.mimeType
            val bytes = readResourceBytes(context, params, script.id)
                ?: return uiScriptResult(toolError("MISSING_RESOURCE_DATA", "replace 需要 resource_base64 或 resource_relative_path。"))
            if (bytes.size > MAX_ASSET_BYTES) {
                return uiScriptResult(toolError("RESOURCE_TOO_LARGE", "资源超过 8 MiB。"))
            }
            val fileName = CharxAssetStore.assetFileName(resourceName)
            // 每修订写入独立目录，避免并发修订互相覆盖；旧文件保留给历史快照回滚。
            val target = File(
                UiScriptFolders.scriptDir(context, script.id),
                "assets/r${script.revision + 1}/$fileName",
            )
            if (!dryRun) {
                // 目标路径带修订号，先写完不可变文件再提交元数据；冲突时删除该未引用文件。
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
                pendingAssetTarget = target
            }
            relativePath = target.relativeTo(context.filesDir).path
            val index = newAssets.indexOf(asset)
            newAssets[index] = asset.copy(mimeType = mime, relativePath = relativePath)
        }

        else -> return uiScriptResult(toolError("UNSUPPORTED_OPERATION", "不支持的资源操作：$operation"))
    }
    val afterAssets = newAssets.toList()
    if (!dryRun) {
        try {
            settingsStore.update { latest ->
                val current = requireCurrentWritableBound(latest, owner, script.id)
                if (current.revision != script.revision) throw UiScriptToolException("CONFLICT", "脚本已被其他人修改。")
                val updated = current.copy(
                    revision = current.revision + 1,
                    assets = afterAssets,
                )
                UiScriptHistoryStore(context.filesDir, current.id).snapshot(current)
                latest.copy(uiScripts = latest.uiScripts.map { if (it.id == updated.id) updated else it })
            }
            CharxAssetStore.updateIndex(
                context = context,
                script = script,
                removeNames = removed?.let { setOf(it.name) }.orEmpty(),
                rename = renamed?.let { mapOf(it) }.orEmpty(),
            )
            removed?.relativePath?.takeIf { it.isNotBlank() }?.let { path ->
                val file = File(context.filesDir, path)
                if (file.canonicalPath.startsWith(UiScriptFolders.scriptDir(context, script.id).canonicalPath)) {
                    file.delete()
                }
            }
        } catch (e: Exception) {
            pendingAssetTarget?.delete()
            return uiScriptResult(toolError("ASSET_UPDATE_FAILED", e.message ?: "资源更新失败。"))
        }
    }
    return uiScriptResult(
        buildJsonObject {
            put("ok", true)
            put("action", "asset_update")
            put("dry_run", dryRun)
            put("operation", operation)
            put("resource_name", resourceName)
            put("assets_count", afterAssets.size)
            newAssets.firstOrNull { it.name == (renamed?.second ?: resourceName) }?.let { updated ->
                putJsonObject("asset") {
                    put("name", updated.name)
                    put("mime_type", updated.mimeType)
                    put("relative_path", updated.relativePath)
                }
            }
            removed?.let { put("removed", it.name) }
            put("revision", script.revision + 1)
        }
    )
}

private fun buildUpdatedScript(
    current: UiScript,
    settings: Settings,
    owner: Uuid,
    params: JsonObject,
): UiScript {
    var next = current
    params.string("new_name")?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
        require(name.length <= 200) { "脚本名称过长。" }
        next = next.copy(name = name)
    }
    params.string("description")?.let { next = next.copy(description = it.take(4_000)) }
    params.bool("enabled")?.let { next = next.copy(enabled = it) }
    params.string("background_html")?.let { html ->
        require(html.toByteArray().size <= MAX_SCRIPT_TEXT_BYTES) { "background_html 超过 512 KiB。" }
        next = next.copy(backgroundHtml = html)
    }
    params.string("variable_prompt")?.let { prompt ->
        require(prompt.toByteArray().size <= MAX_SCRIPT_TEXT_BYTES) { "variable_prompt 超过 512 KiB。" }
        next = next.copy(variablePrompt = prompt)
    }
    params.string("variable_schema_json")?.let { schema ->
        require(schema.toByteArray().size <= MAX_SCRIPT_TEXT_BYTES) { "variable_schema_json 超过 512 KiB。" }
        next = next.copy(variableSchemaJson = schema)
    }
    params.string("trigger_lua_code")?.let { code ->
        require(code.toByteArray().size <= MAX_SCRIPT_TEXT_BYTES) { "trigger_lua_code 超过 512 KiB。" }
        next = next.copy(triggerLuaCode = code)
    }
    params.obj("default_variables")?.let { objectValue ->
        require(objectValue.size <= MAX_VARIABLES) { "默认变量超过 1000 项。" }
        next = next.copy(defaultVariables = objectValue.mapValues { (_, value) ->
            (value as? JsonPrimitive)?.contentOrNull ?: ""
        })
    }
    val removeKeys = params.stringList("remove_variable_keys")
    if (!removeKeys.isNullOrEmpty()) {
        next = next.copy(defaultVariables = next.defaultVariables - removeKeys.toSet())
    }
    params.array("regex_rules")?.let { rulesArray ->
        val rules = rulesArray.mapIndexed { index, element ->
            parseRule(element, index)
        }
        val duplicateIds = rules.groupingBy { it.id }.eachCount().filterValues { it > 1 }
        require(duplicateIds.isEmpty()) { "regex_rules 存在重复 id。" }
        next = next.copy(regexRules = rules)
    }
    params.array("variable_fields")?.let { fields ->
        next = next.copy(variableFields = fields.mapIndexed { index, element ->
            parseVariableField(element, index)
        })
    }
    return next
}

private fun parseRule(element: JsonElement, index: Int): UiScriptRegexRule {
    val obj = element as? JsonObject ?: error("regex_rules[$index] 必须是对象。")
    val id = obj.string("id")?.let { parseUuid(it) ?: error("regex_rules[$index].id 不是 UUID。") }
        ?: Uuid.random()
    val type = obj.string("type")?.let { value ->
        UiScriptRegexType.entries.firstOrNull { it.name.equals(value, true) || it.name.lowercase() == value.lowercase() }
            ?: error("regex_rules[$index].type 不合法。")
    } ?: UiScriptRegexType.EDIT_DISPLAY
    val pattern = obj.string("pattern").orEmpty()
    val flags = obj.string("flags").orEmpty().ifBlank { "g" }
    val patternBytes = pattern.toByteArray().size
    val replacement = obj.string("replacement").orEmpty()
    require(patternBytes <= MAX_RULE_BYTES) { "regex_rules[$index].pattern 超过 64 KiB。" }
    require(replacement.toByteArray().size <= MAX_RULE_BYTES) { "regex_rules[$index].replacement 超过 64 KiB。" }
    if (pattern.isNotBlank()) {
        uiScriptRegexError(pattern, flags)?.let { error("regex_rules[$index] 正则无效：$it") }
    }
    return UiScriptRegexRule(
        id = id,
        name = obj.string("name").orEmpty().take(200),
        enabled = obj.bool("enabled") ?: true,
        type = type,
        pattern = pattern,
        replacement = replacement,
        flags = flags,
        ableFlag = obj.bool("able_flag") == true,
    )
}

private fun parseVariableField(element: JsonElement, index: Int): UiScriptVariableField {
    val obj = element as? JsonObject ?: error("variable_fields[$index] 必须是对象。")
    val key = obj.string("key")?.trim().orEmpty()
    require(key.isNotEmpty() && key.length <= 128) { "variable_fields[$index].key 必须为 1..128 字符。" }
    return UiScriptVariableField(
        key = key,
        label = obj.string("label").orEmpty().take(200),
        type = obj.string("type").orEmpty().ifBlank { "string" },
        defaultValue = obj.string("default_value").orEmpty(),
        description = obj.string("description").orEmpty().take(1_000),
    )
}

private fun resolveScript(settings: Settings, owner: Uuid, params: JsonObject): UiScript? {
    val id = params.string("script_id")?.let { parseUuid(it) }
    val name = params.string("script_name")?.trim()?.takeIf { it.isNotEmpty() }
    val bound = boundScripts(settings, owner)
    return when {
        id != null -> bound.firstOrNull { it.id == id }
        name != null -> bound.filter { it.name.equals(name, ignoreCase = true) }
            .singleOrNull()
        else -> null
    }
}

/** 提交闭包内重新确认脚本仍属于当前助手且可写，避免预检后解绑/转只读仍被写入。 */
private fun requireCurrentWritableBound(settings: Settings, owner: Uuid, scriptId: Uuid): UiScript {
    val current = settings.uiScripts.firstOrNull { it.id == scriptId }
        ?: throw UiScriptToolException("NOT_FOUND", "脚本在修改前已被删除。")
    if (current.readOnly) throw UiScriptToolException("READ_ONLY", "脚本已变为只读。")
    val assistant = settings.assistants.firstOrNull { it.id == owner }
        ?: throw UiScriptToolException("PERMISSION_DENIED", "当前助手已不存在。")
    if (scriptId !in assistant.uiScriptIds) {
        throw UiScriptToolException("PERMISSION_DENIED", "脚本已从当前助手解绑。")
    }
    return current
}

private fun boundScripts(settings: Settings, owner: Uuid): List<UiScript> {
    val assistant = settings.assistants.firstOrNull { it.id == owner } ?: return emptyList()
    return settings.uiScripts.filter { it.id in assistant.uiScriptIds }
}

private fun resolveBoundAssistants(
    settings: Settings,
    owner: Uuid,
    params: JsonObject,
): Set<Uuid>? {
    val raw = params.stringList("bound_assistant_ids") ?: return null
    val ids = raw.map { parseUuid(it) ?: error("bound_assistant_ids 中有非法 UUID：$it") }.toSet()
    val visible = visibleAssistants(settings, owner).mapTo(hashSetOf()) { it.id }
    val denied = ids - visible
    require(denied.isEmpty()) { "不能绑定当前角色不可见的角色：${denied.joinToString()}" }
    val known = settings.assistants.mapTo(hashSetOf()) { it.id }
    require(ids.all { it in known }) { "bound_assistant_ids 中有不存在的角色。" }
    return ids
}

private fun applyBindings(
    settings: Settings,
    owner: Uuid,
    scriptId: Uuid,
    requested: Set<Uuid>?,
): List<me.rerere.rikkahub.data.model.Assistant> {
    if (requested == null) return settings.assistants
    val visible = visibleAssistants(settings, owner).mapTo(hashSetOf()) { it.id }
    return settings.assistants.map { assistant ->
        if (assistant.id !in visible) {
            assistant
        } else if (assistant.id in requested) {
            if (scriptId in assistant.uiScriptIds) assistant else {
                assistant.copy(uiScriptIds = assistant.uiScriptIds + scriptId)
            }
        } else if (scriptId in assistant.uiScriptIds) {
            assistant.copy(uiScriptIds = assistant.uiScriptIds - scriptId)
        } else {
            assistant
        }
    }
}

private fun visibleAssistants(
    settings: Settings,
    owner: Uuid,
): List<me.rerere.rikkahub.data.model.Assistant> =
    if (owner == DefaultAssistant.id) settings.assistants
    else settings.assistants.filter { it.id == owner }

private fun hasRuntimePatch(params: JsonObject): Boolean =
    listOf(
        "variable_system_enabled", "variable_mode", "variable_analysis_model_id",
        "auto_retry_on_parse_error", "max_auto_retry_count", "enable_background_embed",
        "enable_audio_assets", "enable_lua_triggers", "enable_interactive_html",
    ).any { it in params }

private fun applyRuntimePatch(
    current: me.rerere.rikkahub.data.model.UiScriptSettings,
    params: JsonObject,
): me.rerere.rikkahub.data.model.UiScriptSettings {
    var next = current
    params.bool("variable_system_enabled")?.let { next = next.copy(variableSystemEnabled = it) }
    params.string("variable_mode")?.let { raw ->
        next = next.copy(
            variableMode = when (raw.trim().lowercase()) {
                "main_model", "main", "mainmodel" -> UiScriptVariableMode.MAIN_MODEL
                "analysis_model", "analysis", "analysismodel" -> UiScriptVariableMode.ANALYSIS_MODEL
                else -> error("variable_mode 必须是 main_model 或 analysis_model。")
            }
        )
    }
    params.string("variable_analysis_model_id")?.let { raw ->
        next = next.copy(variableAnalysisModelId = raw.trim().takeIf { it.isNotEmpty() }?.let {
            parseUuid(it) ?: error("variable_analysis_model_id 不是 UUID。")
        })
    }
    params.bool("auto_retry_on_parse_error")?.let { next = next.copy(autoRetryOnParseError = it) }
    params.long("max_auto_retry_count")?.let { next = next.copy(maxAutoRetryCount = it.toInt().coerceIn(0, 3)) }
    params.bool("enable_background_embed")?.let { next = next.copy(enableBackgroundEmbed = it) }
    params.bool("enable_audio_assets")?.let { next = next.copy(enableAudioAssets = it) }
    params.bool("enable_lua_triggers")?.let { next = next.copy(enableLuaTriggers = it) }
    params.bool("enable_interactive_html")?.let { next = next.copy(enableInteractiveHtml = it) }
    return next.normalized()
}

internal fun changedFields(before: UiScript, after: UiScript): List<String> = buildList {
    if (before.name != after.name) add("name")
    if (before.description != after.description) add("description")
    if (before.enabled != after.enabled) add("enabled")
    if (before.backgroundHtml != after.backgroundHtml) add("background_html")
    if (before.variablePrompt != after.variablePrompt) add("variable_prompt")
    if (before.variableSchemaJson != after.variableSchemaJson) add("variable_schema_json")
    if (before.defaultVariables != after.defaultVariables) add("default_variables")
    if (before.variableFields != after.variableFields) add("variable_fields")
    if (before.regexRules != after.regexRules) add("regex_rules")
    if (before.triggerLuaCode != after.triggerLuaCode) add("trigger_lua_code")
    if (before.assets != after.assets) add("assets")
}

private fun scriptSummaryJson(script: UiScript, settings: Settings): JsonObject = buildJsonObject {
    put("id", script.id.toString())
    put("name", script.name)
    put("description", script.description)
    put("enabled", script.enabled)
    put("revision", script.revision)
    put("read_only", script.readOnly)
    put("rule_count", script.regexRules.size)
    put("variable_count", script.defaultVariables.size)
    put("asset_count", script.assets.size)
    put("bound_assistant_count", settings.assistants.count { script.id in it.uiScriptIds })
    putJsonArray("bound_assistants") {
        settings.assistants.filter { script.id in it.uiScriptIds }.forEach { assistant ->
            add(buildJsonObject {
                put("id", assistant.id.toString())
                put("name", assistant.name)
            })
        }
    }
}

private fun scriptJson(script: UiScript, settings: Settings): JsonObject = buildJsonObject {
    put("id", script.id.toString())
    put("name", script.name)
    put("description", script.description)
    put("enabled", script.enabled)
    put("revision", script.revision)
    put("read_only", script.readOnly)
    put("background_html", script.backgroundHtml)
    put("variable_prompt", script.variablePrompt)
    put("variable_schema_json", script.variableSchemaJson)
    putJsonObject("default_variables") {
        script.defaultVariables.forEach { (key, value) -> put(key, value) }
    }
    putJsonArray("variable_fields") {
        script.variableFields.forEach { field ->
            add(buildJsonObject {
                put("key", field.key)
                put("label", field.label)
                put("type", field.type)
                put("default_value", field.defaultValue)
                put("description", field.description)
            })
        }
    }
    putJsonArray("regex_rules") {
        script.regexRules.forEach { rule ->
            add(buildJsonObject {
                put("id", rule.id.toString())
                put("name", rule.name)
                put("enabled", rule.enabled)
                put("type", rule.type.name.lowercase())
                put("pattern", rule.pattern)
                put("replacement", rule.replacement)
                put("flags", rule.flags)
                put("able_flag", rule.ableFlag)
            })
        }
    }
    put("trigger_lua_code", script.triggerLuaCode)
    put("source_format", script.sourceFormat)
    put("asset_count", script.assets.size)
    putJsonArray("bound_assistant_ids") {
        settings.assistants.filter { script.id in it.uiScriptIds }
            .forEach { add(it.id.toString()) }
    }
}

private fun runtimeSettingsJson(current: UiScriptSettings): JsonObject = buildJsonObject {
    put("scope", "global")
    put("variable_system_enabled", current.variableSystemEnabled)
    put("variable_mode", current.variableMode.name.lowercase())
    put(
        "variable_analysis_model_id",
        current.variableAnalysisModelId?.let { JsonPrimitive(it.toString()) } ?: JsonNull,
    )
    put("auto_retry_on_parse_error", current.autoRetryOnParseError)
    put("max_auto_retry_count", current.maxAutoRetryCount)
    put("enable_background_embed", current.enableBackgroundEmbed)
    put("enable_audio_assets", current.enableAudioAssets)
    put("enable_lua_triggers", current.enableLuaTriggers)
    put("enable_interactive_html", current.enableInteractiveHtml)
}

private fun readResourceBytes(context: Context, params: JsonObject, scriptId: Uuid): ByteArray? {
    params.string("resource_base64")?.trim()?.takeIf { it.isNotEmpty() }?.let { encoded ->
        return runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()
    }
    val relative = params.string("resource_relative_path")?.trim()?.takeIf { it.isNotEmpty() }
        ?: return null
    require(!relative.startsWith("/") && '\\' !in relative) { "resource_relative_path 必须是 filesDir 内相对路径。" }
    val root = context.filesDir.canonicalFile
    val file = File(root, relative).canonicalFile
    require(file.path.startsWith(root.path + File.separator)) { "resource_relative_path 越界。" }
    val normalized = file.relativeTo(root).path.replace('\\', '/')
    require(
        normalized.startsWith("ui_scripts/$scriptId/") || normalized.startsWith("upload/"),
    ) { "resource_relative_path 只能来自当前脚本目录或 upload 目录。" }
    require(file.isFile) { "资源文件不存在：$relative" }
    require(file.length() <= MAX_ASSET_BYTES) { "资源超过 8 MiB。" }
    return file.readBytes()
}

internal fun validateResourceName(name: String) {
    require(name.length in 1..128) { "资源名必须为 1..128 字符。" }
    require(name.none { it.code < 32 || it.code == 127 }) { "资源名不能包含控制字符。" }
    require('/' !in name && '\\' !in name) { "资源名不能包含路径分隔符。" }
}

private fun toolConflict(currentRevision: Long): JsonObject = buildJsonObject {
    put("ok", false)
    put("code", "CONFLICT")
    put("error", "脚本修订号已变化。")
    put("revision", currentRevision)
}

private fun toolError(code: String, message: String, extra: JsonObject? = null): JsonObject =
    buildJsonObject {
        put("ok", false)
        put("code", code)
        put("error", message)
        extra?.forEach { (key, value) -> put(key, value) }
    }

private fun uiScriptResult(payload: JsonObject): List<UIMessagePart> =
    listOf(UIMessagePart.Text(payload.toString()))

private class UiScriptToolException(
    val code: String,
    override val message: String,
    val extra: JsonObject? = null,
) : Exception(message)

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

private fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.stringList(key: String): List<String>? =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

private fun page(params: JsonObject): Int =
    (params.long("page")?.toInt() ?: 1).coerceAtLeast(1)

internal fun pageSize(params: JsonObject): Int =
    (params.long("page_size")?.toInt() ?: DEFAULT_PAGE_SIZE).coerceIn(1, MAX_PAGE_SIZE)

private fun parseUuid(raw: String): Uuid? =
    runCatching { Uuid.parse(raw.trim()) }.getOrNull()
