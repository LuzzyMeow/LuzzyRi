package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.mcp.McpCommonOptions
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.skills.SkillManager
import kotlin.uuid.Uuid

internal fun buildSelfResourceTools(
    store: SettingsStore,
    conversations: ConversationRepository,
    skills: SkillManager,
    mcp: McpManager,
    ownerId: String,
): List<Tool> {
    val scope = SelfResourceScope(store, conversations, mcp, Uuid.parse(ownerId))
    return worldbookTools(scope) + skillTools(scope, skills) + mcpTools(scope)
}

private class SelfResourceScope(
    private val store: SettingsStore,
    private val conversations: ConversationRepository,
    private val mcp: McpManager,
    val ownerId: Uuid,
) {
    suspend fun settings(): Settings = store.awaitLoaded().also { settings ->
        val owner = settings.assistants.firstOrNull { it.id == ownerId }
        require(owner != null && LocalToolOption.PresetToolManagement in owner.effectiveLocalTools) {
            "预设与工具管理未开启"
        }
    }

    fun owner(settings: Settings): Assistant = checkNotNull(settings.assistants.firstOrNull { it.id == ownerId })

    suspend fun update(transform: (Settings, Assistant) -> Settings): Settings {
        lateinit var old: Assistant
        lateinit var next: Assistant
        store.update { settings ->
            old = owner(settings)
            val updated = transform(settings, old)
            next = owner(updated)
            updated
        }
        if (old.modeInjectionIds != next.modeInjectionIds || old.lorebookIds != next.lorebookIds) {
            conversations.syncAssistantInjectionBindings(ownerId, old.modeInjectionIds, next.modeInjectionIds, old.lorebookIds, next.lorebookIds)
        }
        if (old.mcpServers != next.mcpServers) mcp.syncAll()
        return store.settingsFlow.value
    }

    fun requireWorldbook(owner: Assistant, id: Uuid) = require(id in owner.lorebookIds) { "世界书未绑定到当前助手" }
    fun requireSkill(owner: Assistant, name: String) = require(name in owner.enabledSkills) { "Skill 未绑定到当前助手" }
    fun requireMcp(owner: Assistant, id: Uuid) = require(id in owner.mcpServers) { "MCP 未绑定到当前助手" }
}

private fun worldbookTools(scope: SelfResourceScope): List<Tool> = listOf(
    jsonTool("worldbook_list", "列出当前助手已绑定的世界书和条目") { _ ->
        val settings = scope.settings(); val owner = scope.owner(settings)
        obj("worldbooks" to JsonArray(settings.lorebooks.filter { it.id in owner.lorebookIds }.map { book ->
            obj("id" to book.id.toString(), "name" to book.name, "description" to book.description, "enabled" to book.enabled, "entry_count" to book.entries.size)
        }))
    },
    jsonTool("worldbook_create", "创建并绑定世界书", mapOf("name" to strField("标题"), "description" to strField("描述"), "enabled" to boolField())) { args ->
        val id = Uuid.random(); val name = args.text("name") ?: "世界书"
        scope.update { settings, owner -> settings.copy(lorebooks = settings.lorebooks + Lorebook(id, name, args.text("description").orEmpty(), args.bool("enabled") ?: true), assistants = settings.assistants.map { if (it.id == owner.id) it.copy(lorebookIds = it.lorebookIds + id) else it }) }
        obj("id" to id.toString())
    },
    jsonTool("worldbook_update", "修改当前助手已绑定世界书的标题、描述或开关", idProps + mapOf("name" to strField("标题"), "description" to strField("描述"), "enabled" to boolField())) { args ->
        val id = args.uuid("id") ?: error("id 必填")
        scope.update { settings, owner -> scope.requireWorldbook(owner, id); settings.copy(lorebooks = settings.lorebooks.map { if (it.id == id) it.copy(name = args.text("name") ?: it.name, description = args.text("description") ?: it.description, enabled = args.bool("enabled") ?: it.enabled) else it }) }
        obj("updated" to true)
    },
    jsonTool("worldbook_delete", "删除当前助手已绑定的世界书", idProps) { args ->
        val id = args.uuid("id") ?: error("id 必填")
        scope.update { settings, owner -> scope.requireWorldbook(owner, id); require(settings.assistants.none { it.id != owner.id && id in it.lorebookIds }) { "世界书已被其他助手绑定" }; settings.copy(lorebooks = settings.lorebooks.filterNot { it.id == id }, assistants = settings.assistants.map { it.copy(lorebookIds = it.lorebookIds - id) }) }
        obj("deleted" to true)
    },
    jsonTool("worldbook_entry_add", "向已绑定世界书新增条目", idProps("worldbook_id") + entryProps) { args ->
        val bookId = args.uuid("worldbook_id") ?: error("worldbook_id 必填")
        val entry = entryFrom(args)
        scope.update { settings, owner -> scope.requireWorldbook(owner, bookId); settings.copy(lorebooks = settings.lorebooks.map { if (it.id == bookId) it.copy(entries = it.entries + entry) else it }) }
        obj("id" to entry.id.toString())
    },
    jsonTool("worldbook_entry_update", "编辑已绑定世界书条目的标题、关键词、正文和匹配设置", idProps("worldbook_id") + idProps("entry_id") + entryProps) { args ->
        val bookId = args.uuid("worldbook_id") ?: error("worldbook_id 必填"); val entryId = args.uuid("entry_id") ?: error("entry_id 必填")
        scope.update { settings, owner -> scope.requireWorldbook(owner, bookId); settings.copy(lorebooks = settings.lorebooks.map { book -> if (book.id != bookId) book else book.copy(entries = book.entries.map { if (it.id != entryId) it else it.copy(name = args.text("title") ?: it.name, content = args.text("content") ?: it.content, keywords = if ("keywords" in args) args.strings("keywords") else it.keywords, enabled = args.bool("enabled") ?: it.enabled, useRegex = args.bool("use_regex") ?: it.useRegex, caseSensitive = args.bool("case_sensitive") ?: it.caseSensitive, constantActive = args.bool("constant_active") ?: it.constantActive, priority = args.int("priority") ?: it.priority) }) }) }
        obj("updated" to true)
    },
    jsonTool("worldbook_entry_delete", "删除已绑定世界书条目", idProps("worldbook_id") + idProps("entry_id")) { args ->
        val bookId = args.uuid("worldbook_id") ?: error("worldbook_id 必填"); val entryId = args.uuid("entry_id") ?: error("entry_id 必填")
        scope.update { settings, owner -> scope.requireWorldbook(owner, bookId); settings.copy(lorebooks = settings.lorebooks.map { if (it.id == bookId) it.copy(entries = it.entries.filterNot { entry -> entry.id == entryId }) else it }) }
        obj("deleted" to true)
    },
)

private fun skillTools(scope: SelfResourceScope, manager: SkillManager): List<Tool> = listOf(
    jsonTool("skill_list", "列出当前助手已绑定 Skill") { _ -> val settings = scope.settings(); val owner = scope.owner(settings); obj("skills" to JsonArray(manager.listSkills().filter { it.name in owner.enabledSkills }.map { obj("name" to it.name, "description" to it.description, "builtin" to it.builtin, "enabled" to true) })) },
    jsonTool("skill_unbind", "解绑 Skill", mapOf("name" to strField("Skill 名称"))) { args -> val name = args.text("name") ?: error("name 必填"); scope.update { settings, owner -> scope.requireSkill(owner, name); settings.copy(assistants = settings.assistants.map { if (it.id == owner.id) it.copy(enabledSkills = it.enabledSkills - name) else it }) }; obj("bound" to false) },
    jsonTool("skill_set_enabled", "启用或停用已绑定 Skill", mapOf("name" to strField("Skill 名称"), "enabled" to boolField())) { args -> val name = args.text("name") ?: error("name 必填"); val enabled = args.bool("enabled") ?: error("enabled 必填"); scope.update { settings, owner -> scope.requireSkill(owner, name); settings.copy(assistants = settings.assistants.map { if (it.id == owner.id && enabled) it.copy(enabledSkills = it.enabledSkills + name) else if (it.id == owner.id) it.copy(enabledSkills = it.enabledSkills - name) else it }) }; obj("enabled" to enabled) },
    jsonTool("skill_save", "创建 Skill，或编辑当前助手已绑定的用户 Skill", mapOf("name" to strField("Skill 名称"), "content" to strField("完整 SKILL.md 内容"))) { args ->
        val name = args.text("name") ?: error("name 必填")
        val content = args.text("content") ?: error("content 必填")
        val settings = scope.settings()
        val owner = scope.owner(settings)
        val existing = manager.findSkill(name)
        require(existing?.builtin != true) { "内置 Skill 只读" }
        require(existing == null || name in owner.enabledSkills) { "只能编辑当前助手已绑定的 Skill" }
        require(manager.saveSkill(name, content) != null) { "SKILL.md 格式不合法或保存失败" }
        scope.update { current, currentOwner ->
            require(manager.findSkill(name) != null) { "Skill 保存后未找到" }
            current.copy(assistants = current.assistants.map { if (it.id == currentOwner.id) it.copy(enabledSkills = it.enabledSkills + name) else it })
        }
        obj("saved" to true)
    },
    jsonTool("skill_delete", "删除当前助手已绑定且未被其他助手引用的用户 Skill", mapOf("name" to strField("Skill 名称"))) { args ->
        val name = args.text("name") ?: error("name 必填")
        val settings = scope.settings()
        val owner = scope.owner(settings)
        scope.requireSkill(owner, name)
        require(settings.assistants.none { it.id != owner.id && name in it.enabledSkills }) { "Skill 已被其他助手引用" }
        val skill = manager.findSkill(name)
        require(skill != null && !skill.builtin) { "内置 Skill 只读" }
        require(manager.deleteSkill(skill)) { "Skill 删除失败" }
        scope.update { current, currentOwner ->
            scope.requireSkill(currentOwner, name)
            require(current.assistants.none { it.id != currentOwner.id && name in it.enabledSkills }) { "Skill 已被其他助手引用" }
            current.copy(assistants = current.assistants.map { if (it.id == currentOwner.id) it.copy(enabledSkills = it.enabledSkills - name) else it })
        }
        obj("deleted" to true)
    },
)

private fun mcpTools(scope: SelfResourceScope): List<Tool> = listOf(
    jsonTool("mcp_list", "列出当前助手已绑定 MCP 和其工具") { _ -> val settings=scope.settings(); val owner=scope.owner(settings); obj("servers" to JsonArray(settings.mcpServers.filter { it.id in owner.mcpServers }.map { server -> obj("id" to server.id.toString(), "name" to server.commonOptions.name, "enabled" to server.commonOptions.enable, "tools" to JsonArray(server.commonOptions.tools.map { obj("name" to it.name, "enabled" to it.enable, "description" to (it.description ?: "")) })) })) },
    jsonTool("mcp_create", "创建并绑定一个 MCP 服务器", mapOf("name" to strField("标题"), "url" to strField("地址"), "transport" to strField("sse 或 streamable_http"), "enabled" to boolField())) { args -> val id=Uuid.random(); val url=args.text("url")?:error("url 必填"); val common=me.rerere.rikkahub.data.ai.mcp.McpCommonOptions(name=args.text("name")?:"MCP",enable=args.bool("enabled")?:true); val config=if(args.text("transport").equals("sse",true)) McpServerConfig.SseTransportServer(id=id,commonOptions=common,url=url) else McpServerConfig.StreamableHTTPServer(id=id,commonOptions=common,url=url); scope.update { settings,owner -> settings.copy(mcpServers=settings.mcpServers+config, assistants=settings.assistants.map { if(it.id==owner.id) it.copy(mcpServers=it.mcpServers+id) else it }) }; obj("id" to id.toString()) },
    jsonTool("mcp_unbind", "解绑 MCP", idProps) { args -> val id=args.uuid("id")?:error("id 必填"); scope.update { settings,owner -> scope.requireMcp(owner,id); settings.copy(assistants=settings.assistants.map { if(it.id==owner.id) it.copy(mcpServers=it.mcpServers-id) else it }) }; obj("bound" to false) },
    jsonTool("mcp_update", "修改已绑定 MCP 的标题、地址和启用状态", idProps + mapOf("name" to strField("标题"), "url" to strField("地址"), "enabled" to boolField())) { args -> val id=args.uuid("id")?:error("id 必填"); scope.update { settings,owner -> scope.requireMcp(owner,id); settings.copy(mcpServers=settings.mcpServers.map { if(it.id!=id) it else updateMcp(it,args) }) }; obj("updated" to true) },
    jsonTool("mcp_tool_set_enabled", "启用或停用已绑定 MCP 的工具", idProps + mapOf("tool_name" to strField("工具名"), "enabled" to boolField())) { args -> val id=args.uuid("id")?:error("id 必填"); val name=args.text("tool_name")?:error("tool_name 必填"); val enabled=args.bool("enabled")?:error("enabled 必填"); scope.update { settings,owner -> scope.requireMcp(owner,id); settings.copy(mcpServers=settings.mcpServers.map { if(it.id!=id) it else it.clone(commonOptions=it.commonOptions.copy(tools=it.commonOptions.tools.map { tool -> if(tool.name==name) tool.copy(enable=enabled) else tool })) }) }; obj("enabled" to enabled) },
    jsonTool("mcp_delete", "删除当前助手绑定的 MCP 服务器", idProps) { args -> val id=args.uuid("id")?:error("id 必填"); scope.update { settings,owner -> scope.requireMcp(owner,id); require(settings.assistants.none { it.id!=owner.id && id in it.mcpServers }) { "MCP 已被其他助手绑定" }; settings.copy(mcpServers=settings.mcpServers.filterNot { it.id==id }, assistants=settings.assistants.map { it.copy(mcpServers=it.mcpServers-id) }) }; obj("deleted" to true) },
)

private val idProps = mapOf("id" to strField("UUID"))
private val entryProps = mapOf("title" to strField("标题"), "content" to strField("正文"), "keywords" to arrayField("关键词数组"), "enabled" to boolField(), "use_regex" to boolField(), "case_sensitive" to boolField(), "constant_active" to boolField(), "priority" to intField())
private fun idProps(key: String) = mapOf(key to strField("UUID"))
private fun strField(description: String) = buildJsonObject { put("type", "string"); put("description", description) }
private fun boolField() = buildJsonObject { put("type", "boolean") }
private fun intField() = buildJsonObject { put("type", "integer") }
private fun arrayField(description: String) = buildJsonObject { put("type", "array"); put("description", description); put("items", buildJsonObject { put("type", "string") }) }
private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.bool(key: String): Boolean? = (get(key) as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.intOrNull
private fun JsonObject.uuid(key: String): Uuid? = text(key)?.let { runCatching { Uuid.parse(it) }.getOrNull() }
private fun JsonObject.strings(key: String): List<String> = (get(key) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
private fun obj(vararg values: Pair<String, Any?>): JsonObject = buildJsonObject { values.forEach { (key, value) -> when (value) { null -> put(key, ""); is String -> put(key, value); is Boolean -> put(key, value); is Int -> put(key, value); is JsonArray -> put(key, value) } } }
private fun PromptInjection.RegexInjection.copyFrom(args: JsonObject) = copy(name=args.text("title")?:name, content=args.text("content")?:content, keywords=if("keywords" in args) args.strings("keywords") else keywords, enabled=args.bool("enabled")?:enabled, useRegex=args.bool("use_regex")?:useRegex, caseSensitive=args.bool("case_sensitive")?:caseSensitive, constantActive=args.bool("constant_active")?:constantActive, priority=args.int("priority")?:priority)
private fun entryFrom(args: JsonObject) = PromptInjection.RegexInjection(name=args.text("title")?:"条目", content=args.text("content")?:"", keywords=args.strings("keywords"), enabled=args.bool("enabled")?:true, useRegex=args.bool("use_regex")?:false, caseSensitive=args.bool("case_sensitive")?:false, constantActive=args.bool("constant_active")?:false, priority=args.int("priority")?:100)
private fun updateMcp(config: McpServerConfig, args: JsonObject): McpServerConfig { val common=config.commonOptions.copy(name=args.text("name")?:config.commonOptions.name, enable=args.bool("enabled")?:config.commonOptions.enable); val url=args.text("url"); return when(config) { is McpServerConfig.SseTransportServer -> config.copy(commonOptions=common,url=url?:config.url); is McpServerConfig.StreamableHTTPServer -> config.copy(commonOptions=common,url=url?:config.url) } }
private fun jsonTool(name: String, description: String, properties: Map<String, JsonObject> = emptyMap(), execute: suspend (JsonObject) -> JsonObject): Tool = Tool(name=name, description=description, parameters={ InputSchema.Obj(JsonObject(properties)) }, execute={ input -> runCatching { UIMessagePart.Text(execute(input.jsonObject).toString()) }.getOrElse { UIMessagePart.Text(obj("error" to (it.message ?: "操作失败")).toString()) }.let(::listOf) })
