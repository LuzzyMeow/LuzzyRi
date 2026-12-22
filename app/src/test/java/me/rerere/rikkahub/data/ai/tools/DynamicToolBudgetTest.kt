package me.rerere.rikkahub.data.ai.tools

import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.openai.ChatCompletionsAPI
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.exposedToolsForTurn
import me.rerere.rikkahub.data.ai.toolSystemPrompts
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.data.ai.tools.local.KnowledgeBaseScope
import me.rerere.rikkahub.data.ai.tools.local.WorldbookKnowledgeToolNames
import me.rerere.rikkahub.data.ai.tools.local.buildAskUserTool
import me.rerere.rikkahub.data.ai.tools.local.buildRpGrepTool
import me.rerere.rikkahub.data.ai.tools.local.buildRpRandomTool
import me.rerere.rikkahub.data.ai.tools.local.buildWorldbookKnowledgeTools
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallHit
import me.rerere.rikkahub.data.repository.FakeMemoryDAO
import me.rerere.rikkahub.data.repository.MemoryRepository
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import me.rerere.ai.util.KeyRoulette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

class DynamicToolBudgetTest {
    private val model = Model(
        modelId = "budget-test-model",
        abilities = listOf(ModelAbility.TOOL),
    )
    private val api = ChatCompletionsAPI(OkHttpClient(), KeyRoulette.default())

    /**
     * This fixture uses the production Chat Completions serializer and real schemas from pure tool builders.
     * Settings-backed, workspace-backed, skill, MCP, and platform tools need application services unavailable in
     * this JVM test, so their canonical names are represented with stable schemas and prompts. The measured
     * reduction is reproducible for this fixture and is not a complete installed-registry baseline.
     */
    @Test
    fun normal_visible_definitions_are_serialized_and_materially_smaller_than_the_representative_full_set() {
        val assistant = DefaultAssistant.defaults()
        assertEquals(AssistantMemoryMode.NORMAL, assistant.memoryMode)
        val actualTools = actualPureDefaultTools()
        val actualNames = actualTools.mapTo(HashSet()) { it.name }
        assertEquals(
            WorldbookKnowledgeToolNames.ALL,
            actualTools.map { it.name }.filter { it.startsWith("worldbook_") }.toSet(),
        )
        val registeredTools = representativeDefaultToolDefinitions().filterNot { it.name in actualNames } + actualTools
        val directory = DynamicToolSearch(registeredTools, model) { registeredTools }.tools
        val completeRegistry = registeredTools + directory
        val normalTools = exposedToolsForTurn(
            assistant = assistant,
            tools = completeRegistry,
            localInference = false,
        )
        val messages = listOf(
            UIMessage.system(
                toolSystemPrompts(normalTools, model, emptyList(), localInference = false)
                    .joinToString("\n\n")
            )
        )
        val fullRequest = serializeRequest(registeredTools, messages = listOf(
            UIMessage.system(toolSystemPrompts(registeredTools, model, emptyList(), localInference = false).joinToString("\n\n"))
        ))
        val normalRequest = serializeRequest(normalTools, messages)

        assertEquals(listOf(DISCOVER_TOOLS_TOOL_NAME, LOAD_TOOLS_TOOL_NAME, INVOKE_TOOL_TOOL_NAME, "ask_user"), normalTools.map { it.name })
        assertTrue(registeredTools.size >= 100)
        assertTrue(normalRequest.toString().length * 2 < fullRequest.toString().length)
        assertTrue(normalRequest.toString().contains("\"$DISCOVER_TOOLS_TOOL_NAME\""))
        assertTrue(normalRequest.toString().contains("\"$LOAD_TOOLS_TOOL_NAME\""))
        assertTrue(normalRequest.toString().contains("\"$INVOKE_TOOL_TOOL_NAME\""))
        assertTrue(normalRequest.toString().contains("\"ask_user\""))
        assertFalse(normalRequest.toString().contains("\"search_web\""))
        assertFalse(normalRequest.toString().contains("\"worldbook_manage\""))
        writeMeasurementRequests(fullRequest, normalRequest)
    }

    private fun actualPureDefaultTools(): List<Tool> = buildList {
        add(buildAskUserTool())
        add(buildRpGrepTool(userName = "用户", characterName = "鹿溪", resultCount = 5))
        add(buildRpRandomTool())
        addAll(buildMemoryTools(MemoryRepository(FakeMemoryDAO()), "default-assistant"))
        addAll(buildWorldbookKnowledgeTools(emptyKnowledgeScope()))
    }

    private fun emptyKnowledgeScope() = object : KnowledgeBaseScope {
        override suspend fun accessibleBases(): List<KnowledgeBaseEntity> = emptyList()
        override suspend fun recall(base: KnowledgeBaseEntity, query: String, topK: Int): List<KnowledgeRecallHit> = emptyList()
        override suspend fun chunks(itemId: String, generation: Int): List<String> = emptyList()
        override suspend fun items(baseId: String): List<KnowledgeItemEntity> = emptyList()
    }

    private fun serializeRequest(tools: List<Tool>, messages: List<UIMessage>): JsonObject {
        val method = ChatCompletionsAPI::class.java.getDeclaredMethod(
            "buildChatCompletionRequest",
            List::class.java,
            TextGenerationParams::class.java,
            ProviderSetting.OpenAI::class.java,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        return method.invoke(
            api,
            messages,
            TextGenerationParams(model = model, tools = tools),
            ProviderSetting.OpenAI(baseUrl = "https://api.openai.com/v1"),
            false,
        ) as JsonObject
    }

    private fun writeMeasurementRequests(full: JsonObject, normal: JsonObject) {
        val outputPath = System.getenv("LUZZY_DYNAMIC_TOOL_BUDGET_OUTPUT")?.takeIf { it.isNotBlank() } ?: return
        val path = Path.of(outputPath)
        Files.createDirectories(requireNotNull(path.parent))
        Files.writeString(path, buildJsonObject {
            put("full", full)
            put("normal", normal)
        }.toString())
    }

    private fun representativeDefaultToolDefinitions(): List<Tool> {
        val toolNames = listOf(
            "todo_list", "todo_add", "todo_update", "todo_delete", "goal_get", "goal_set", "goal_status",
            "plan_get", "plan_set", "plan_step_update", "show_image", "present_file", "search_web", "scrape_web",
            "assistant_list", "assistant_get", "assistant_field_schema", "assistant_model_list", "assistant_binding_options",
            "assistant_create", "assistant_duplicate", "assistant_update", "assistant_binding_remove", "assistant_archive",
            "assistant_disable", "assistant_restore", "assistant_delete", "assistant_history", "assistant_restore_revision",
            "theme_list", "theme_get", "theme_create", "theme_update", "theme_save", "theme_copy", "theme_preview",
            "theme_activate", "theme_delete", "theme_export", "theme_import", "theme_history", "theme_restore",
            "draw_image", "draw_image_show", "worldbook_search", "worldbook_recall_test", "worldbook_read",
            "worldbook_knowledge_list", "worldbook_note_add", "worldbook_note_edit", "worldbook_item_delete",
            "worldbook_rebuild", "worldbook_import_file", "worldbook_job_status", "worldbook_item_chunks",
            "worldbook_retry", "worldbook_manage", "get_time_info", "clipboard_tool", "text_to_speech", "ask_user",
            "get_screen_time", "calendar_query", "calendar_create", "calendar_delete", "calendar_restore", "chart_display",
            "phone_use", "bilibili_video", "bilibili_search", "bilibili_video_get", "bilibili_subtitle_get",
            "bilibili_comments_get", "bilibili_danmaku_get", "bilibili_dynamic_get", "tool_grep", "tool_random",
            "semantic_search", "ui_script_manage", "self_binding_list", "self_binding_remove", "recent_chats",
            "conversation_search", "conversation_read", "memory_read", "memory_write", "memory_str_replace",
            "memory_append", "memory_delete", "memory_list", "workspace_read_file", "workspace_write_file",
            "workspace_edit_file", "workspace_shell", "workspace_shell_output", "workspace_shell_kill",
            "history_list", "history_search", "history_read", "craft_help", "craft_run", "craft_read",
            "use_skill", "spawn_agent", "list_agents", "wait_agent", "send_message", "read_messages",
            "interrupt_agent", "task_create", "task_list", "task_get", "task_update", "task_delete",
            "team_task_create", "team_task_list", "team_task_get", "team_task_update", "wait_run",
        )
        return toolNames.mapIndexed { index, name ->
            val description = "$name reads or updates the current role's enabled resources. Validate arguments and preserve workspace and role scope."
            val schema = InputSchema.Obj(
                properties = buildJsonObject {
                    put("query", property("string", "Search terms or a user request for $name"))
                    put("path", property("string", "Workspace-relative path when $name reads or writes a file"))
                    put("content", property("string", "Content for $name to save or update"))
                    put("limit", property("integer", "Bounded result count for $name"))
                    put("options", buildJsonObject {
                        put("type", "object")
                        put("additionalProperties", false)
                        put("properties", buildJsonObject {
                            put("include_history", property("boolean", "Include relevant history"))
                            put("dry_run", property("boolean", "Preview a write before applying it"))
                        })
                    })
                },
                required = when {
                    name == "ask_user" -> listOf("query")
                    name.contains("write") || name.contains("edit") || name.contains("add") -> listOf("path", "content")
                    else -> listOf("query")
                },
            )
            Tool(
                name = name,
                description = description,
                parameters = { schema },
                systemPrompt = { _, _ ->
                    "Tool $name is enabled for the current role. Use it only for the described operation. " +
                        "Keep all paths workspace-relative, check current settings, and return concise evidence. " +
                        "Do not infer permission from a resource name. Registry position $index."
                },
                execute = { emptyList() },
            )
        }
    }

    private fun property(type: String, description: String) = buildJsonObject {
        put("type", type)
        put("description", description)
    }
}
