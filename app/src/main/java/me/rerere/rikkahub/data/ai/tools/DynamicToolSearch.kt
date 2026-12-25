package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.agent.AgentToolCallResolution
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import java.util.Locale

const val DISCOVER_TOOLS_TOOL_NAME = "discover_tools"
const val LOAD_TOOLS_TOOL_NAME = "load_tools"
const val INVOKE_TOOL_TOOL_NAME = "invoke_tool"

private const val MAX_DYNAMIC_TOOL_RESULTS = 8
private const val MAX_TOOL_DESCRIPTION_CHARS = 280
private val dynamicToolJson = Json

/** A request-scoped, cached tool directory. Invocation rechecks the live authorized registry. */
internal class DynamicToolSearch(
    tools: List<Tool>,
    private val model: Model,
    private val currentTools: suspend () -> List<Tool>,
) {
    private data class Entry(
        val tool: Tool,
        val schema: InputSchema.Obj?,
        val index: Int,
        val category: String,
        val usageConstraints: String,
        val searchableText: String,
    )

    private val entries = tools.asSequence()
        .filterNot { it.name.isEagerTool() || it.name.isDynamicTool() }
        .mapIndexed { index, tool ->
            val schema = runCatching { tool.parameters() as? InputSchema.Obj }.getOrNull()
            val category = tool.name.substringBefore('_').ifBlank { "tools" }
            val keywords = searchKeywords(tool.name)
            val systemPrompt = runCatching { tool.systemPrompt(model, emptyList<UIMessage>()) }
                .getOrDefault("")
            val schemaText = schema?.properties?.toString().orEmpty()
            Entry(
                tool = tool,
                schema = schema,
                index = index,
                category = category,
                usageConstraints = systemPrompt.trim().ifBlank { tool.description },
                searchableText = normalizeSearchText(
                    listOf(tool.name, tool.description, schemaText, systemPrompt, keywords).joinToString(" ")
                ),
            )
        }
        .toList()

    val tools: List<Tool> = if (entries.isEmpty()) emptyList() else listOf(discoverTool(), loadTool(), invokeTool())

    private fun discoverTool() = Tool(
        name = DISCOVER_TOOLS_TOOL_NAME,
        description = "Search the enabled tools available to this role. Returns a short list of names and descriptions. Search in Chinese or English, by tool name, purpose, or category.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "What the tool should do, in Chinese or English")
                    })
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("minimum", 1)
                        put("maximum", MAX_DYNAMIC_TOOL_RESULTS)
                        put("description", "Maximum results, between 1 and 8. Defaults to 8.")
                    })
                },
                required = listOf("query"),
            )
        },
        execute = { arguments ->
            safeResult {
                val values = arguments.jsonObject
                val queryValue = values["query"] as? JsonPrimitive
                    ?: return@safeResult failure("invalid_query", "query must be a string")
                if (!queryValue.isString) {
                    return@safeResult failure("invalid_query", "query must be a string")
                }
                val query = queryValue.content.trim()
                val limitValue = values["limit"]
                val limit = if (limitValue == null) {
                    MAX_DYNAMIC_TOOL_RESULTS
                } else {
                    val primitive = limitValue as? JsonPrimitive
                        ?: return@safeResult failure("invalid_limit", "limit must be an integer")
                    val requested = if (primitive.isString) null else primitive.intOrNull
                    requested?.takeIf { it in 1..MAX_DYNAMIC_TOOL_RESULTS }
                        ?: return@safeResult failure(
                            "invalid_limit",
                            "limit must be an integer between 1 and $MAX_DYNAMIC_TOOL_RESULTS",
                        )
                }
                val results = search(query).take(limit)
                buildJsonObject {
                    put("ok", true)
                    put("query", query)
                    put("results", buildJsonArray {
                        results.forEach { entry ->
                            add(buildJsonObject {
                                put("name", entry.tool.name)
                                put("description", compactDescription(entry.tool.description))
                                put("category", entry.category)
                            })
                        }
                    })
                    if (results.isEmpty()) {
                        put("hint", "Try broader Chinese or English keywords, or search one of these categories.")
                        put("available_categories", buildJsonArray {
                            entries.map { it.category }.distinct().sorted().forEach { add(it) }
                        })
                    }
                }.asTextPart()
            }
        },
    )

    private fun loadTool() = Tool(
        name = LOAD_TOOLS_TOOL_NAME,
        description = "Load up to 8 complete definitions for tools returned by discover_tools. Read the description and JSON input schema before calling invoke_tool.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("names", buildJsonObject {
                        put("type", "array")
                        put("description", "Exact tool names returned by discover_tools, up to 8")
                        put("maxItems", MAX_DYNAMIC_TOOL_RESULTS)
                        put("items", buildJsonObject { put("type", "string") })
                    })
                },
                required = listOf("names"),
            )
        },
        execute = { arguments ->
            safeResult {
                val namesValue = arguments.jsonObject["names"] as? JsonArray
                    ?: return@safeResult failure("invalid_names", "names must be an array of tool names")
                if (namesValue.size > MAX_DYNAMIC_TOOL_RESULTS) {
                    return@safeResult failure(
                        "too_many_tools",
                        "load_tools accepts at most $MAX_DYNAMIC_TOOL_RESULTS names per call",
                    )
                }
                val names = namesValue.mapIndexed { index, element ->
                    val primitive = element as? JsonPrimitive
                    if (primitive?.isString != true) {
                        return@safeResult failure("invalid_name", "names[$index] must be a string")
                    }
                    primitive.content
                }.distinct()
                val byName = entries.associateBy { it.tool.name }
                val unknown = names.filterNot(byName::containsKey)
                if (unknown.isNotEmpty()) {
                    return@safeResult failure(
                        "unknown_tool",
                        "These tools are not enabled for this role or were not found: ${unknown.joinToString()}",
                        "unknown_names" to buildJsonArray { unknown.forEach { add(it) } },
                    )
                }
                buildJsonObject {
                    put("ok", true)
                    put("tools", buildJsonArray {
                        names.forEach { name ->
                            val entry = checkNotNull(byName[name])
                            add(buildJsonObject {
                                put("name", entry.tool.name)
                                put("description", entry.tool.description)
                                put("input_schema", entry.schema.toJsonSchema())
                                put("usage_constraints", entry.usageConstraints)
                            })
                        }
                    })
                }.asTextPart()
            }
        },
    )

    private fun invokeTool() = Tool(
        name = INVOKE_TOOL_TOOL_NAME,
        description = "Call one enabled tool by exact name. arguments must be a JSON object encoded as a string, such as \"{}\" or \"{\\\"query\\\":\\\"text\\\"}\". Load the tool definition first and follow its schema.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("name", buildJsonObject {
                        put("type", "string")
                        put("description", "Exact tool name returned by discover_tools")
                    })
                    put("arguments", buildJsonObject {
                        put("type", "string")
                        put("description", "A JSON object string matching the loaded input schema")
                    })
                },
                required = listOf("name", "arguments"),
            )
        },
        execute = { wrapperArguments -> invoke(wrapperArguments) },
    )

    private suspend fun invoke(wrapperArguments: JsonElement): List<UIMessagePart> {
        return try {
            val invocation = parseInvocation(wrapperArguments).getOrElse {
                return failure("invalid_invocation", it.message ?: "invoke_tool expects name and arguments strings")
            }
            val cachedEntry = entries.firstOrNull { it.tool.name == invocation.name }
                ?: return failure("unknown_tool", "Tool '${invocation.name}' is not enabled or was not found")
            val parsedArguments = parseToolArguments(invocation.arguments).getOrElse {
                return failure("invalid_json", it.message ?: "arguments must be a JSON object string")
            }
            validateArguments(cachedEntry.tool, parsedArguments)?.let {
                return failure("invalid_arguments", it)
            }
            val liveTool = currentTools().firstOrNull { it.name == invocation.name }
                ?: return failure("tool_unavailable", "Tool '${invocation.name}' is no longer enabled for this role")
            validateArguments(liveTool, parsedArguments)?.let {
                return failure("invalid_arguments", it)
            }
            liveTool.execute(parsedArguments)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failure(
                "tool_failed",
                e.message?.takeIf { it.isNotBlank() } ?: "The selected tool failed",
                "exception" to JsonPrimitive(e.javaClass.simpleName),
            )
        }
    }

    private fun search(query: String): List<Entry> {
        val normalizedQuery = normalizeSearchText(query)
        if (normalizedQuery.isBlank()) return emptyList()
        val terms = searchTerms(query)
        return entries.mapNotNull { entry ->
            val name = normalizeSearchText(entry.tool.name)
            val description = normalizeSearchText(entry.tool.description)
            var score = 0
            if (name.contains(normalizedQuery)) score += 120
            if (description.contains(normalizedQuery)) score += 60
            if (entry.searchableText.contains(normalizedQuery)) score += 25
            terms.forEach { term ->
                when {
                    name.contains(term) -> score += 16
                    description.contains(term) -> score += 7
                    entry.searchableText.contains(term) -> score += 3
                }
            }
            if (score == 0) null else entry to score
        }.sortedWith(compareByDescending<Pair<Entry, Int>> { it.second }.thenBy { it.first.index })
            .map { it.first }
    }
}

internal fun dynamicToolsVisibleToModel(tools: List<Tool>): List<Tool> {
    val dynamicNames = listOf(DISCOVER_TOOLS_TOOL_NAME, LOAD_TOOLS_TOOL_NAME, INVOKE_TOOL_TOOL_NAME)
    val dynamic = dynamicNames.mapNotNull { name -> tools.firstOrNull { it.name == name } }
    if (dynamic.isEmpty()) return tools
    return dynamic + tools.filter { it.name.isEagerTool() }
}

internal data class FirstRequestExposure(
    val toolCount: Int,
    val estimatedToolDescriptionChars: Long,
    val estimatedToolSchemaChars: Long,
) {
    val estimatedToolDefinitionChars: Long get() = estimatedToolDescriptionChars + estimatedToolSchemaChars
}

internal fun firstRequestExposureForModel(
    model: Model,
    registeredTools: List<Tool>,
    assistantMemoryMode: AssistantMemoryMode,
): FirstRequestExposure {
    val dynamicTools = if (assistantMemoryMode == AssistantMemoryMode.NORMAL) {
        DynamicToolSearch(registeredTools, model) { registeredTools }.tools
    } else {
        emptyList()
    }
    val visible = if (dynamicTools.isNotEmpty()) {
        dynamicToolsVisibleToModel(registeredTools + dynamicTools)
    } else {
        registeredTools
    }
    return FirstRequestExposure(
        toolCount = visible.size,
        estimatedToolDescriptionChars = visible.sumOf { it.name.length + it.description.length.toLong() },
        estimatedToolSchemaChars = visible.sumOf { tool ->
            tool.name.length + runCatching { tool.parameters()?.toString().orEmpty().length.toLong() }.getOrDefault(0L)
        },
    )
}

internal fun resolveDynamicInvokeForApproval(
    tools: List<Tool>,
    toolName: String,
    wrapperArguments: JsonElement,
): AgentToolCallResolution? {
    if (toolName != INVOKE_TOOL_TOOL_NAME) return null
    val invocation = parseInvocation(wrapperArguments).getOrNull() ?: return null
    val arguments = parseToolArguments(invocation.arguments).getOrNull() ?: return null
    val tool = tools.firstOrNull { it.name == invocation.name } ?: return null
    if (validateArguments(tool, arguments) != null) return null
    return AgentToolCallResolution(tool, arguments)
}

internal data class ResolvedToolCall(
    val toolName: String,
    val arguments: JsonElement,
)

/** Resolves a dynamic wrapper call and safely falls back to the persisted call when parsing fails. */
internal fun resolveEffectiveToolCall(tool: UIMessagePart.Tool): ResolvedToolCall {
    val originalArguments = tool.inputAsJson()
    if (tool.toolName != INVOKE_TOOL_TOOL_NAME) return ResolvedToolCall(tool.toolName, originalArguments)
    val invocation = parseInvocation(originalArguments).getOrNull()
        ?: return ResolvedToolCall(tool.toolName, originalArguments)
    val arguments = parseToolArguments(invocation.arguments).getOrNull()
        ?: return ResolvedToolCall(tool.toolName, originalArguments)
    return ResolvedToolCall(invocation.name, arguments)
}

/** Rewrites a render-only copy. The persisted tool call remains the original wrapper call. */
internal fun UIMessagePart.Tool.asDynamicToolDisplayPart(): UIMessagePart.Tool {
    val resolved = resolveEffectiveToolCall(this)
    if (resolved.toolName == toolName) return this
    return copy(toolName = resolved.toolName, input = resolved.arguments.toString())
}

internal fun findWebSearchCitationUrl(parts: List<UIMessagePart>, citationId: String): String? {
    for (part in parts) {
        if (part !is UIMessagePart.Tool || !part.isExecuted) continue
        if (resolveEffectiveToolCall(part).toolName != "search_web") continue
        val output = part.output.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
        val items = runCatching { dynamicToolJson.parseToJsonElement(output).jsonObject["items"]?.jsonArray }
            .getOrNull() ?: continue
        for (item in items) {
            val fields = item as? JsonObject ?: continue
            val id = (fields["id"] as? JsonPrimitive)?.contentOrNull ?: continue
            if (id == citationId) return (fields["url"] as? JsonPrimitive)?.contentOrNull
        }
    }
    return null
}

private data class Invocation(val name: String, val arguments: String)

private fun parseInvocation(value: JsonElement): Result<Invocation> = runCatching {
    val fields = value as? JsonObject ?: error("wrapper input must be a JSON object")
    val name = (fields["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?.takeIf { it.isNotBlank() } ?: error("name must be a non-empty string")
    val arguments = (fields["arguments"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: error("arguments must be a JSON object string")
    Invocation(name, arguments)
}

private fun parseToolArguments(raw: String): Result<JsonObject> = runCatching {
    val parsed = dynamicToolJson.parseToJsonElement(raw)
    parsed as? JsonObject ?: error("arguments must contain a JSON object")
}

private fun validateArguments(tool: Tool, arguments: JsonObject): String? {
    return try {
        val schema = tool.parameters() as? InputSchema.Obj ?: return null
        val missing = schema.required.orEmpty().filter { name ->
            val value = arguments[name]
            value == null || value == JsonNull
        }
        if (missing.isNotEmpty()) return "Missing required argument(s): ${missing.joinToString()}"
        validateObject(arguments, schema.properties, "arguments")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        "Could not validate the tool schema: ${e.message ?: e.javaClass.simpleName}"
    }
}

private fun validateObject(values: JsonObject, properties: JsonObject, path: String): String? {
    values.forEach { (name, value) ->
        val schema = properties[name] as? JsonObject ?: return@forEach
        validateValue(value, schema, "$path.$name")?.let { return it }
    }
    return null
}

private fun validateValue(value: JsonElement, schema: JsonObject, path: String): String? {
    val type = (schema["type"] as? JsonPrimitive)?.content
    if (type != null && !matchesType(value, type)) return "$path must be $type"
    val enumValues = schema["enum"] as? JsonArray
    if (enumValues != null && value !in enumValues) return "$path must be one of ${enumValues.joinToString()}"
    val primitive = value as? JsonPrimitive
    if (primitive?.isString == true) {
        val length = primitive.content.length
        val minLength = (schema["minLength"] as? JsonPrimitive)?.intOrNull
        val maxLength = (schema["maxLength"] as? JsonPrimitive)?.intOrNull
        if (minLength != null && length < minLength) return "$path must have at least $minLength characters"
        if (maxLength != null && length > maxLength) return "$path must have at most $maxLength characters"
    }
    val numericValue = primitive?.takeIf { !it.isString }?.doubleOrNull
    if (numericValue != null) {
        val minimum = (schema["minimum"] as? JsonPrimitive)?.doubleOrNull
        val maximum = (schema["maximum"] as? JsonPrimitive)?.doubleOrNull
        if (minimum != null && numericValue < minimum) return "$path must be at least $minimum"
        if (maximum != null && numericValue > maximum) return "$path must be at most $maximum"
    }
    if (value is JsonObject) {
        val properties = schema["properties"] as? JsonObject ?: return null
        val required = (schema["required"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val missing = required.firstOrNull { it !in value || value[it] == JsonNull }
        if (missing != null) return "$path is missing required field '$missing'"
        if ((schema["additionalProperties"] as? JsonPrimitive)?.booleanOrNull == false) {
            val unknown = value.keys.firstOrNull { it !in properties }
            if (unknown != null) return "$path contains unknown field '$unknown'"
        }
        return validateObject(value, properties, path)
    }
    if (value is JsonArray) {
        val minItems = (schema["minItems"] as? JsonPrimitive)?.intOrNull
        val maxItems = (schema["maxItems"] as? JsonPrimitive)?.intOrNull
        if (minItems != null && value.size < minItems) return "$path must contain at least $minItems items"
        if (maxItems != null && value.size > maxItems) return "$path must contain at most $maxItems items"
        val itemSchema = schema["items"] as? JsonObject ?: return null
        value.forEachIndexed { index, item ->
            validateValue(item, itemSchema, "$path[$index]")?.let { return it }
        }
    }
    return null
}

private fun matchesType(value: JsonElement, expected: String): Boolean = when (expected) {
    "string" -> (value as? JsonPrimitive)?.isString == true
    "integer" -> (value as? JsonPrimitive)?.let { !it.isString && it.longOrNull != null } == true
    "number" -> (value as? JsonPrimitive)?.let { !it.isString && it.doubleOrNull != null } == true
    "boolean" -> (value as? JsonPrimitive)?.let { !it.isString && it.booleanOrNull != null } == true
    "array" -> value is JsonArray
    "object" -> value is JsonObject
    "null" -> value == JsonNull
    else -> true
}

private fun InputSchema.Obj?.toJsonSchema(): JsonObject = buildJsonObject {
    put("type", "object")
    put("properties", this@toJsonSchema?.properties ?: buildJsonObject { })
    this@toJsonSchema?.required?.takeIf { it.isNotEmpty() }?.let { required ->
        put("required", buildJsonArray { required.forEach { add(it) } })
    }
}

private fun searchKeywords(toolName: String): String = when (toolName.substringBefore('_')) {
    "search", "scrape", "web" -> "网络 网页 搜索 查找 抓取 internet search web browse extract"
    "calendar" -> "日历 日程 事件 预约 时间安排 calendar event schedule"
    "workspace" -> "工作区 文件 读取 写入 编辑 命令 workspace file read write edit shell"
    "memory" -> "记忆 回忆 保存 整理 memory recall remember"
    "worldbook", "knowledge", "kb" -> "世界书 知识 知识库 检索 worldbook knowledge search"
    "draw", "image", "chart" -> "绘图 画图 图片 图像 图表 drawing image picture chart"
    "bilibili", "video" -> "哔哩哔哩 B站 视频 动态 字幕 bilibili video subtitle"
    "subagent", "agent", "team" -> "子代理 代理 协作 任务 team agent subagent"
    "task", "todo", "goal", "plan" -> "任务 待办 目标 计划 task todo goal plan"
    "craft" -> "文档 图片 音频 视频 转换 craft office document media convert"
    "conversation", "recent" -> "会话 对话 历史 聊天 conversation history recent chat"
    "skill" -> "技能 skill"
    "assistant" -> "角色 助手 角色管理 assistant character role"
    "phone", "screen" -> "手机 屏幕 设备 操作 phone screen device"
    "time" -> "时间 日期 时区 time date timezone"
    "clipboard" -> "剪贴板 复制 粘贴 clipboard copy paste"
    "theme" -> "主题 外观 颜色 theme appearance color"
    "location" -> "位置 地点 定位 location position gps"
    "rp" -> "角色扮演 设定 角色 rp roleplay character"
    "mcp" -> "外部工具 服务连接器 mcp server connector"
    "tts" -> "语音 朗读 合成 speech voice text to speech"
    "ui" -> "界面 脚本 用户界面 ui script"
    else -> toolName.replace('_', ' ')
}

private fun searchTerms(query: String): List<String> {
    val normalized = normalizeSearchText(query)
    val terms = linkedSetOf(normalized)
    val wordTerms = normalized.split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.length > 1 }
    terms += wordTerms
    wordTerms.filter { word -> word.any { it in '\u3400'..'\u9fff' } }
        .forEach { word ->
            for (index in 0 until word.lastIndex) terms += word.substring(index, index + 2)
        }
    return terms.filter { it.isNotBlank() }
}

private fun normalizeSearchText(text: String): String = text
    .lowercase(Locale.ROOT)
    .replace('_', ' ')
    .replace(Regex("\\s+"), " ")
    .trim()

private fun compactDescription(description: String): String = description
    .replace(Regex("\\s+"), " ")
    .trim()
    .take(MAX_TOOL_DESCRIPTION_CHARS)

private fun String.isEagerTool(): Boolean = this == "ask_user" || this == "group_speak" || this == "group_pass"

private fun String.isDynamicTool(): Boolean = this == DISCOVER_TOOLS_TOOL_NAME ||
    this == LOAD_TOOLS_TOOL_NAME || this == INVOKE_TOOL_TOOL_NAME

private suspend fun safeResult(block: suspend () -> List<UIMessagePart>): List<UIMessagePart> = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    failure("tool_failed", e.message?.takeIf { it.isNotBlank() } ?: "Dynamic tool operation failed")
}

private fun failure(
    code: String,
    message: String,
    vararg fields: Pair<String, JsonElement>,
): List<UIMessagePart> = buildJsonObject {
    put("ok", false)
    put("isError", true)
    put("error", buildJsonObject {
        put("code", code)
        put("message", message)
    })
    fields.forEach { (name, value) -> put(name, value) }
}.asTextPart()

private fun JsonElement.asTextPart(): List<UIMessagePart> = listOf(UIMessagePart.Text(toString()))
