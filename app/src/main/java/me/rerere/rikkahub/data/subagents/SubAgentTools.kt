package me.rerere.rikkahub.data.subagents

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart

private fun schema(vararg fields: Triple<String, String, Boolean>): InputSchema.Obj = InputSchema.Obj(
    properties = buildJsonObject {
        fields.forEach { (name, type, _) ->
            put(name, buildJsonObject { put("type", type) })
        }
    },
    required = fields.filter { it.third }.map { it.first }.ifEmpty { null },
)

private fun JsonElement.requiredText(name: String): String = jsonObject[name]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
    ?: error("缺少参数: " + name)

private fun JsonElement.optionalText(name: String): String? = jsonObject[name]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
private fun JsonElement.optionalLong(name: String): Long? = jsonObject[name]?.jsonPrimitive?.longOrNull
private fun JsonElement.optionalBool(name: String): Boolean? = jsonObject[name]?.jsonPrimitive?.booleanOrNull
private fun JsonElement.optionalList(name: String): List<String> =
    (jsonObject[name] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()

private fun tool(name: String, description: String, input: InputSchema, execute: suspend (JsonElement) -> String) = Tool(
    name = name,
    description = description,
    parameters = { input },
    execute = { args -> listOf(UIMessagePart.Text(execute(args))) },
)

fun buildSubAgentTools(
    conversationId: String,
    assistantId: String,
    coordinator: SubAgentCoordinator,
    defaultWorkspaceCwd: String? = null,
): List<Tool> = listOf(
    tool(
        "spawn_agent",
        "派遣独立子代理。调用后立即返回 run_id，使用 wait_agent 获取结果。",
        schema(
            Triple("name", "string", true), Triple("prompt", "string", true), Triple("context_mode", "string", false),
            Triple("model", "string", false), Triple("agentType", "string", false),
            Triple("workspace_cwd", "string", false),
        ),
    ) { input ->
        val run = coordinator.spawn(
            SpawnAgentRequest(
                conversationId = conversationId,
                assistantId = assistantId,
                name = input.requiredText("name"),
                prompt = input.requiredText("prompt"),
                contextMode = input.optionalText("context_mode") ?: "fresh",
                modelId = input.optionalText("model"),
                agentType = input.optionalText("agentType"),
                workspaceCwd = input.optionalText("workspace_cwd") ?: defaultWorkspaceCwd,
            )
        )
        subAgentJson.encodeToString(run)
    },
    tool("list_agents", "列出当前 Team 的子代理及运行状态。", schema()) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        subAgentJson.encodeToString(coordinator.listAgentViews(team.id))
    },
    tool("wait_agent", "等待一个子代理完成，返回最终结果。", schema(Triple("run_id", "string", true), Triple("timeout_ms", "integer", false))) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        subAgentJson.encodeToString(coordinator.waitForRun(team.id, input.requiredText("run_id"), input.optionalLong("timeout_ms") ?: 10 * 60 * 1000L))
    },
    tool("send_message", "向一个子代理发送点对点消息，或向 Team 广播消息。", schema(Triple("message", "string", true), Triple("agent", "string", false), Triple("channel", "string", false), Triple("reply_to", "string", false))) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        val target = input.optionalText("agent")
        val channel = input.optionalText("channel")?.lowercase()
            ?: if (target == null) MessageChannel.BROADCAST else MessageChannel.DIRECT
        val targetRun = target?.let { coordinator.resolveRun(team.id, it)?.id ?: error("找不到目标 Agent") }
        val replyTo = input.optionalText("reply_to")
        subAgentJson.encodeToString(coordinator.sendMessage(SendAgentMessageRequest(team.id, SUB_AGENT_LEAD_RUN_ID, targetRun, channel, input.requiredText("message"), replyTo)))
    },
    tool("read_messages", "读取团队群聊和发给主代理的消息，可按未读筛选并标记已读。", schema(
        Triple("limit", "integer", false), Triple("unread_only", "boolean", false), Triple("mark_read", "boolean", false),
    )) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        val limit = (input.optionalLong("limit") ?: 20L).coerceIn(1L, 100L).toInt()
        val unreadOnly = input.optionalBool("unread_only") ?: false
        val markRead = input.optionalBool("mark_read") ?: true
        val views = coordinator.listMessageViews(team.id, unreadOnly = unreadOnly, limit = limit)
        if (markRead) {
            coordinator.markMessagesRead(
                team.id,
                views.filter { it.senderRunId != SUB_AGENT_LEAD_RUN_ID && it.readAt == null }.map { it.id }
            )
        }
        subAgentJson.encodeToString(views)
    },
    tool("interrupt_agent", "中断一个正在运行的子代理。", schema(Triple("run_id", "string", true))) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        coordinator.interrupt(team.id, input.requiredText("run_id"))
        "{\"interrupted\":true}"
    },
    tool("task_create", "在共享任务板创建任务。", schema(Triple("subject", "string", true), Triple("description", "string", true), Triple("blocked_by", "array", false), Triple("write_scopes", "array", false))) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        subAgentJson.encodeToString(coordinator.createTask(TaskCreateRequest(team.id, SUB_AGENT_LEAD_RUN_ID, input.requiredText("subject"), input.optionalText("description").orEmpty(), input.optionalList("blocked_by"), input.optionalList("write_scopes"))))
    },
    tool("task_list", "读取共享任务板。", schema()) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        subAgentJson.encodeToString(coordinator.listTasks(team.id))
    },
    tool("task_get", "读取一个任务及其依赖和写入范围。", schema(Triple("task_id", "string", true))) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        subAgentJson.encodeToString(coordinator.getTask(team.id, input.requiredText("task_id")))
    },
    tool("task_update", "以 expected_revision 更新任务状态。支持 claim、release、edit、set_dependencies、complete、reopen、reassign、delete。", schema(
        Triple("task_id", "string", true), Triple("expected_revision", "integer", true), Triple("action", "string", true), Triple("subject", "string", false), Triple("description", "string", false), Triple("blocked_by", "array", false), Triple("write_scopes", "array", false), Triple("owner_run_id", "string", false), Triple("owner_name", "string", false), Triple("result_summary", "string", false), Triple("error_message", "string", false),
    )) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        subAgentJson.encodeToString(
            coordinator.updateTask(
                TaskUpdateRequest(
                    taskId = input.requiredText("task_id"),
                    expectedRevision = input.jsonObject["expected_revision"]?.jsonPrimitive?.long ?: error("缺少参数: expected_revision"),
                    action = input.requiredText("action"),
                    teamId = team.id,
                    subject = input.optionalText("subject"), description = input.optionalText("description"), blockedBy = input.optionalList("blocked_by").takeIf { input.jsonObject.containsKey("blocked_by") }, writeScopes = input.optionalList("write_scopes").takeIf { input.jsonObject.containsKey("write_scopes") }, ownerRunId = input.optionalText("owner_run_id"), ownerName = input.optionalText("owner_name"), resultSummary = input.optionalText("result_summary"), errorMessage = input.optionalText("error_message"),
                    actorRunId = SUB_AGENT_LEAD_RUN_ID,
                )
            )
        )
    },
    tool("task_delete", "以 expected_revision 删除任务并保留历史墓碑。", schema(Triple("task_id", "string", true), Triple("expected_revision", "integer", true))) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        subAgentJson.encodeToString(coordinator.updateTask(TaskUpdateRequest(input.requiredText("task_id"), input.jsonObject["expected_revision"]?.jsonPrimitive?.long ?: error("缺少参数: expected_revision"), "delete", teamId = team.id, actorRunId = SUB_AGENT_LEAD_RUN_ID)))
    },
)

fun buildSubAgentWorkerTools(
    request: SubAgentExecutionRequest,
    collaboration: SubAgentCollaboration,
    store: SubAgentStore,
): List<Tool> = listOf(
    tool(
        "team_send_message",
        "给主代理、另一个子代理或整个团队发送消息。target 为空时向全队广播，target=lead 表示发给主代理。",
        schema(
            Triple("message", "string", true),
            Triple("to", "string", false),
            Triple("channel", "string", false),
            Triple("reply_to", "string", false),
        ),
    ) { input ->
        val targetText = input.optionalText("to")
        val channel = input.optionalText("channel")?.lowercase()
            ?: if (targetText == null) MessageChannel.BROADCAST else MessageChannel.DIRECT
        val targetId = when {
            targetText == null -> null
            targetText == "lead" || targetText == SUB_AGENT_LEAD_RUN_ID -> SUB_AGENT_LEAD_RUN_ID
            targetText == request.name || targetText == request.runId -> request.runId
            else -> collaboration.resolveRun(request.teamId, targetText)?.id
                ?: error("找不到目标 Agent: $targetText")
        }
        subAgentJson.encodeToString(
            collaboration.sendMessage(
                SendAgentMessageRequest(
                    teamId = request.teamId,
                    senderRunId = request.runId,
                    targetRunId = targetId,
                    channel = channel,
                    content = input.requiredText("message"),
                    replyToId = input.optionalText("reply_to"),
                )
            )
        )
    },
    tool(
        "team_read_messages",
        "读取发给你的私信和全队广播消息，也可标记已读。",
        schema(Triple("limit", "integer", false), Triple("unread_only", "boolean", false), Triple("mark_read", "boolean", false)),
    ) { input ->
        val limit = (input.optionalLong("limit") ?: 20L).coerceIn(1L, 100L).toInt()
        val unreadOnly = input.optionalBool("unread_only") ?: false
        val markRead = input.optionalBool("mark_read") ?: true
        val views = collaboration.messageViews(
            teamId = request.teamId,
            visibleToRunId = request.runId,
            unreadOnly = unreadOnly,
            limit = limit,
        )
        if (markRead) {
            collaboration.markMessagesRead(
                request.teamId,
                views.filter { it.senderRunId != request.runId && it.readAt == null }.map { it.id }
            )
        }
        subAgentJson.encodeToString(views)
    },
    tool("team_list_agents", "列出当前团队的所有成员、状态和结果摘要。", schema()) { _ ->
        subAgentJson.encodeToString(collaboration.listAgentViews(request.teamId))
    },
    tool("team_list_tasks", "读取共享任务板，查看任务状态、负责人、依赖和写入范围。", schema()) { _ ->
        subAgentJson.encodeToString(collaboration.listTasks(request.teamId))
    },
    tool("team_get_task", "读取一个共享任务的完整信息。", schema(Triple("task_id", "string", true))) { input ->
        subAgentJson.encodeToString(collaboration.getTask(request.teamId, input.requiredText("task_id")))
    },
    tool(
        "team_create_task",
        "在共享任务板创建任务。可声明 blocked_by 依赖和 write_scopes 写入范围。",
        schema(
            Triple("subject", "string", true),
            Triple("description", "string", false),
            Triple("blocked_by", "array", false),
            Triple("write_scopes", "array", false),
        ),
    ) { input ->
        subAgentJson.encodeToString(
            collaboration.createTask(
                TaskCreateRequest(
                    teamId = request.teamId,
                    createdByRunId = request.runId,
                    subject = input.requiredText("subject"),
                    description = input.optionalText("description").orEmpty(),
                    blockedBy = input.optionalList("blocked_by"),
                    writeScopes = input.optionalList("write_scopes"),
                )
            )
        )
    },
    tool(
        "team_update_task",
        "以 expected_revision 更新共享任务。支持 claim、release、complete、reopen、edit、set_dependencies、reassign、delete。",
        schema(
            Triple("task_id", "string", true),
            Triple("expected_revision", "integer", true),
            Triple("action", "string", true),
            Triple("subject", "string", false),
            Triple("description", "string", false),
            Triple("blocked_by", "array", false),
            Triple("write_scopes", "array", false),
            Triple("owner_run_id", "string", false),
            Triple("owner_name", "string", false),
            Triple("result_summary", "string", false),
            Triple("error_message", "string", false),
        ),
    ) { input ->
        subAgentJson.encodeToString(
            collaboration.updateTask(
                TaskUpdateRequest(
                    taskId = input.requiredText("task_id"),
                    expectedRevision = input.jsonObject["expected_revision"]?.jsonPrimitive?.long
                        ?: error("缺少参数: expected_revision"),
                    action = input.requiredText("action"),
                    teamId = request.teamId,
                    subject = input.optionalText("subject"),
                    description = input.optionalText("description"),
                    blockedBy = input.optionalList("blocked_by").takeIf { input.jsonObject.containsKey("blocked_by") },
                    writeScopes = input.optionalList("write_scopes").takeIf { input.jsonObject.containsKey("write_scopes") },
                    ownerRunId = input.optionalText("owner_run_id"),
                    ownerName = input.optionalText("owner_name"),
                    resultSummary = input.optionalText("result_summary"),
                    errorMessage = input.optionalText("error_message"),
                    actorRunId = request.runId,
                )
            )
        )
    },
)
