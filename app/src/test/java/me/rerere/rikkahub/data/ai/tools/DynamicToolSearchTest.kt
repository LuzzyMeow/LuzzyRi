package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicToolSearchTest {
    private val model = Model(modelId = "dynamic-tool-test")

    @Test
    fun `first model exposure stays small across file skill agent app and audio tools`() = runBlocking {
        val enabled = listOf(
            tool("workspace_read_file", "Read a workspace file and return a bounded preview from the selected workspace. ".repeat(12)),
            tool("skill_use", "Load the selected skill and apply its complete workflow to the current request. ".repeat(12)),
            tool("spawn_agent", "Start a sub-agent with an isolated task description and scoped workspace access. ".repeat(12)),
            tool("craft_run", "Run an available application command and return its structured result. ".repeat(12)),
            tool("audio_transcribe", "Transcribe the selected audio and preserve timestamps when supported. ".repeat(12)),
        )
        val search = DynamicToolSearch(enabled, model) { enabled }

        assertEquals(
            listOf(DISCOVER_TOOLS_TOOL_NAME, LOAD_TOOLS_TOOL_NAME, INVOKE_TOOL_TOOL_NAME),
            search.tools.map { it.name },
        )
        val discovered = search.call(DISCOVER_TOOLS_TOOL_NAME, buildJsonObject { put("query", "audio") })
        assertEquals(
            "audio_transcribe",
            discovered.getValue("results").jsonArray.single().jsonObject.getValue("name").jsonPrimitive.content,
        )
        val loaded = search.call(LOAD_TOOLS_TOOL_NAME, buildJsonObject {
            put("names", kotlinx.serialization.json.buildJsonArray { add("audio_transcribe") })
        }).getValue("tools").jsonArray.single().jsonObject
        assertEquals("audio_transcribe", loaded.getValue("name").jsonPrimitive.content)
        assertEquals("object", loaded.getValue("input_schema").jsonObject.getValue("type").jsonPrimitive.content)

        val normalExposure = firstRequestExposureForModel(model, enabled, AssistantMemoryMode.NORMAL)
        val rpExposure = firstRequestExposureForModel(model, enabled, AssistantMemoryMode.RP)
        assertEquals(3, normalExposure.toolCount)
        assertEquals(5, rpExposure.toolCount)
        assertTrue(normalExposure.estimatedToolDefinitionChars < rpExposure.estimatedToolDefinitionChars)
    }

    @Test
    fun chinese_english_name_description_and_limit_search_are_deterministic() = runBlocking {
        val tools = listOf(
            tool("calendar_create", "Create a calendar event"),
            tool("workspace_read_file", "Read a file using the workspace Rootfs"),
            tool("task_create", "Create a shared task"),
            tool("weather_lookup", "Look up a weather forecast"),
        )
        val search = DynamicToolSearch(tools, model) { tools }

        val chinese = search.call(DISCOVER_TOOLS_TOOL_NAME, buildJsonObject { put("query", "日历 预约") })
        val english = search.call(DISCOVER_TOOLS_TOOL_NAME, buildJsonObject { put("query", "weather forecast") })
        val byName = search.call(DISCOVER_TOOLS_TOOL_NAME, buildJsonObject { put("query", "workspace_read_file") })
        val limited = search.call(DISCOVER_TOOLS_TOOL_NAME, buildJsonObject {
            put("query", "create")
            put("limit", 1)
        })

        assertEquals("calendar_create", chinese.getValue("results").jsonArray.first().jsonObject.getValue("name").jsonPrimitive.content)
        assertEquals("weather_lookup", english.getValue("results").jsonArray.first().jsonObject.getValue("name").jsonPrimitive.content)
        assertEquals("workspace_read_file", byName.getValue("results").jsonArray.first().jsonObject.getValue("name").jsonPrimitive.content)
        assertEquals(1, limited.getValue("results").jsonArray.size)

        val repeated = search.call(DISCOVER_TOOLS_TOOL_NAME, buildJsonObject { put("query", "create") })
        assertEquals(
            repeated.getValue("results").jsonArray.map { it.jsonObject.getValue("name") },
            search.call(DISCOVER_TOOLS_TOOL_NAME, buildJsonObject { put("query", "create") })
                .getValue("results").jsonArray.map { it.jsonObject.getValue("name") },
        )
    }

    @Test
    fun empty_and_unenabled_tools_are_not_discoverable() = runBlocking {
        assertTrue(DynamicToolSearch(emptyList(), model) { emptyList() }.tools.isEmpty())
        val enabled = listOf(tool("calendar_create", "Create a calendar event"))
        val search = DynamicToolSearch(enabled, model) { enabled }

        val result = search.call(DISCOVER_TOOLS_TOOL_NAME, buildJsonObject { put("query", "secret_disabled_tool") })

        assertTrue(result.getValue("results").jsonArray.isEmpty())
        assertTrue(result.getValue("hint").jsonPrimitive.content.contains("broader"))
        val load = search.call(LOAD_TOOLS_TOOL_NAME, buildJsonObject {
            put("names", kotlinx.serialization.json.buildJsonArray { add("secret_disabled_tool") })
        })
        assertTrue(load.getValue("isError").jsonPrimitive.content.toBoolean())
    }

    @Test
    fun load_tools_returns_full_schema_and_reports_unknown_or_excess_names() = runBlocking {
        val fileTool = Tool(
            name = "workspace_read_file",
            description = "Read a file by absolute path",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", buildJsonObject {
                            put("type", "string")
                            put("description", "Absolute file path")
                        })
                    },
                    required = listOf("path"),
                )
            },
            execute = { listOf(UIMessagePart.Text("read")) },
        )
        val search = DynamicToolSearch(listOf(fileTool), model) { listOf(fileTool) }

        val loaded = search.call(LOAD_TOOLS_TOOL_NAME, buildJsonObject {
            put("names", kotlinx.serialization.json.buildJsonArray { add("workspace_read_file") })
        }).getValue("tools").jsonArray.single().jsonObject
        val tooMany = search.call(LOAD_TOOLS_TOOL_NAME, buildJsonObject {
            put("names", kotlinx.serialization.json.buildJsonArray { repeat(9) { add("workspace_read_file") } })
        })
        val unknown = search.call(LOAD_TOOLS_TOOL_NAME, buildJsonObject {
            put("names", kotlinx.serialization.json.buildJsonArray { add("disabled_tool") })
        })

        assertEquals("workspace_read_file", loaded.getValue("name").jsonPrimitive.content)
        assertEquals("string", loaded.getValue("input_schema").jsonObject.getValue("properties")
            .jsonObject.getValue("path").jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals("path", loaded.getValue("input_schema").jsonObject.getValue("required")
            .jsonArray.single().jsonPrimitive.content)
        assertTrue(tooMany.getValue("isError").jsonPrimitive.content.toBoolean())
        assertTrue(unknown.getValue("error").jsonObject.getValue("message").jsonPrimitive.content.contains("disabled_tool"))
    }

    @Test
    fun invoke_tool_validates_arguments_and_preserves_multimodal_metadata() = runBlocking {
        val imageMetadata = buildJsonObject { put("transient", true) }
        val documentMetadata = buildJsonObject { put("source", "tool") }
        val output = listOf(
            UIMessagePart.Text("done"),
            UIMessagePart.Image("file:///tmp/result.png", imageMetadata),
            UIMessagePart.Document("file:///tmp/report.pdf", "report.pdf", "application/pdf", documentMetadata),
        )
        val real = Tool(
            name = "make_report",
            description = "Create a report",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject { put("title", buildJsonObject { put("type", "string") }) },
                    required = listOf("title"),
                )
            },
            execute = { output },
        )
        val search = DynamicToolSearch(listOf(real), model) { listOf(real) }
        val invoke = search.tools.single { it.name == INVOKE_TOOL_TOOL_NAME }

        val successful = invoke.execute(buildJsonObject {
            put("name", "make_report")
            put("arguments", """{"title":"summary"}""")
        })
        val malformedJson = invoke.execute(buildJsonObject {
            put("name", "make_report")
            put("arguments", "{bad")
        })
        val invalidType = invoke.execute(buildJsonObject {
            put("name", "make_report")
            put("arguments", """{"title":5}""")
        })
        val unknown = invoke.execute(buildJsonObject {
            put("name", "disabled_tool")
            put("arguments", "{}")
        })

        assertEquals(output, successful)
        assertEquals(imageMetadata, (successful[1] as UIMessagePart.Image).metadata)
        assertEquals(documentMetadata, (successful[2] as UIMessagePart.Document).metadata)
        assertTrue(textResult(malformedJson).getValue("isError").jsonPrimitive.content.toBoolean())
        assertTrue(textResult(invalidType).getValue("error").jsonObject.getValue("code").jsonPrimitive.content == "invalid_arguments")
        assertTrue(textResult(unknown).getValue("error").jsonObject.getValue("code").jsonPrimitive.content == "unknown_tool")

        val approval = resolveDynamicInvokeForApproval(
            tools = listOf(real),
            toolName = INVOKE_TOOL_TOOL_NAME,
            wrapperArguments = buildJsonObject {
                put("name", "make_report")
                put("arguments", """{"title":"approved"}""")
            },
        )
        assertEquals(real.name, approval?.tool?.name)
        assertNull(resolveDynamicInvokeForApproval(listOf(real), "load_tools", buildJsonObject { }))
    }

    @Test
    fun display_mapping_changes_only_the_render_copy() {
        val original = UIMessagePart.Tool(
            toolCallId = "wrapper-call",
            toolName = INVOKE_TOOL_TOOL_NAME,
            input = """{"name":"workspace_read_file","arguments":"{\"path\":\"/workspace/readme.md\"}"}""",
            metadata = buildJsonObject { put("toolBatchId", "batch") },
        )

        val display = original.asDynamicToolDisplayPart()

        assertEquals(INVOKE_TOOL_TOOL_NAME, original.toolName)
        assertEquals("workspace_read_file", display.toolName)
        assertEquals("wrapper-call", display.toolCallId)
        assertEquals("batch", display.metadata?.get("toolBatchId")?.jsonPrimitive?.content)
        assertFalse(display.input.contains("invoke_tool"))
    }

    @Test
    fun effective_tool_call_resolves_wrapper_arguments_and_falls_back_safely() {
        val wrapped = UIMessagePart.Tool(
            toolCallId = "wrapper-call",
            toolName = INVOKE_TOOL_TOOL_NAME,
            input = """{"name":"search_web","arguments":"{\"query\":\"weather\"}"}""",
        )
        val malformed = wrapped.copy(input = "{bad")

        val resolved = resolveEffectiveToolCall(wrapped)
        val fallback = resolveEffectiveToolCall(malformed)

        assertEquals("search_web", resolved.toolName)
        assertEquals("weather", resolved.arguments.jsonObject.getValue("query").jsonPrimitive.content)
        assertEquals(INVOKE_TOOL_TOOL_NAME, fallback.toolName)
        assertTrue(fallback.arguments is JsonObject)
    }

    @Test
    fun citation_lookup_resolves_dynamic_search_wrappers() {
        val wrappedSearch = UIMessagePart.Tool(
            toolCallId = "search-call",
            toolName = INVOKE_TOOL_TOOL_NAME,
            input = """{"name":"search_web","arguments":"{\"query\":\"weather\"}"}""",
            output = listOf(UIMessagePart.Text("""{"items":[{"id":"cite-1","url":"https://example.test"}]}""")),
        )

        assertEquals("https://example.test", findWebSearchCitationUrl(listOf(wrappedSearch), "cite-1"))
    }

    @Test
    fun invoke_tool_rechecks_current_authorization_before_execution() = runBlocking {
        var executed = 0
        val snapshotTool = Tool(
            name = "calendar_delete",
            description = "Delete a calendar event",
            execute = {
                executed++
                listOf(UIMessagePart.Text("deleted"))
            },
        )
        val search = DynamicToolSearch(listOf(snapshotTool), model) { emptyList() }

        val result = search.tools.single { it.name == INVOKE_TOOL_TOOL_NAME }.execute(buildJsonObject {
            put("name", "calendar_delete")
            put("arguments", "{}")
        })

        assertEquals("tool_unavailable", textResult(result).getValue("error").jsonObject
            .getValue("code").jsonPrimitive.content)
        assertEquals(0, executed)
    }

    private suspend fun DynamicToolSearch.call(name: String, arguments: JsonObject): JsonObject {
        val result = tools.single { it.name == name }.execute(arguments).single() as UIMessagePart.Text
        return Json.parseToJsonElement(result.text).jsonObject
    }

    private fun textResult(parts: List<UIMessagePart>): JsonObject =
        Json.parseToJsonElement((parts.single() as UIMessagePart.Text).text).jsonObject

    private fun tool(name: String, description: String) = Tool(
        name = name,
        description = description,
        execute = { listOf(UIMessagePart.Text("ok")) },
    )
}
