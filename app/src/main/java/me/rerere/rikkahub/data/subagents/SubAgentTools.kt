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
import kotlinx.serialization.json.JsonPrimitive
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

private data class ParameterField(
    val name: String,
    val type: String,
    val required: Boolean = false,
    val description: String? = null,
    val enumValues: List<String>? = null,
    val itemType: String? = null,
)

private fun dshSchema(vararg fields: ParameterField): InputSchema.Obj = InputSchema.Obj(
    properties = buildJsonObject {
        fields.forEach { field ->
            put(field.name, buildJsonObject {
                put("type", field.type)
                field.description?.let { put("description", it) }
                field.enumValues?.let { values -> put("enum", JsonArray(values.map { JsonPrimitive(it) })) }
                field.itemType?.let { itemType -> put("items", buildJsonObject { put("type", itemType) }) }
            })
        }
    },
    required = fields.filter { it.required }.map { it.name }.ifEmpty { null },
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
): List<Tool> {
    val tools = listOf(
    tool(
        "spawn_agent",
        "派遣独立子代理。调用后立即返回子代理身份。用 wait_agent 等待收件箱，用 wait_run 等待指定子代理完成。",
        dshSchema(
            ParameterField("description", "string", description = "3–5 词任务标签"),
            ParameterField("name", "string", description = "可选名称，1–32 位小写字母/数字/连字符"),
            ParameterField("prompt", "string", required = true),
            ParameterField("context_mode", "string", enumValues = listOf("fresh", "fork")),
            ParameterField("provider", "string"),
            ParameterField("model", "string"),
            ParameterField("reasoning_effort", "string", enumValues = listOf("none", "auto", "low", "medium", "high", "xhigh", "max")),
            ParameterField("agent_preset", "string"),
            ParameterField("agentType", "string"),
            ParameterField("workspace_cwd", "string"),
            ParameterField("max_steps", "integer", description = "可选最大步数 1–256，默认 64"),
            ParameterField("timeout_ms", "integer", description = "可选超时毫秒 10000–3600000，默认 600000"),
            ParameterField("token_budget", "integer", description = "可选累计 token 预算，超过后以 max_tokens 停止"),
        ),
    ) { input ->
        val run = coordinator.spawn(
            SpawnAgentRequest(
                conversationId = conversationId,
                assistantId = assistantId,
                name = input.optionalText("name"),
                prompt = input.requiredText("prompt"),
                contextMode = input.optionalText("context_mode") ?: "fresh",
                description = input.optionalText("description"),
                providerId = input.optionalText("provider"),
                modelId = input.optionalText("model"),
                reasoningEffort = input.optionalText("reasoning_effort"),
                agentPreset = input.optionalText("agent_preset"),
                agentType = input.optionalText("agentType"),
                workspaceCwd = input.optionalText("workspace_cwd") ?: defaultWorkspaceCwd,
                maxSteps = input.optionalLong("max_steps")?.toInt(),
                timeoutMs = input.optionalLong("timeout_ms"),
                tokenBudget = input.optionalLong("token_budget"),
            )
        )
        subAgentJson.encodeToString(run)
    },
    tool("list_agents", "列出当前 Team 的子代理及运行状态和共享容量。", schema()) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        val runs = coordinator.listRuns(team.id)
        val views = coordinator.listAgentViews(team.id)
        buildJsonObject {
            put("running", JsonPrimitive(runs.count { !RunStatus.terminal(it.status) }))
            put("limit", JsonPrimitive(coordinator.maxActiveSubagents()))
            put("agents", JsonArray(views.map { view ->
                buildJsonObject {
                    put("name", JsonPrimitive(view.name))
                    put(
                        "status",
                        JsonPrimitive(if (view.id == SUB_AGENT_LEAD_RUN_ID || !RunStatus.terminal(view.status)) "running" else "inactive"),
                    )
                    view.description?.let { put("description", JsonPrimitive(it)) }
                }
            }))
        }.toString()
    },
    tool("wait_agent", "等待当前 Agent 的下一条收件箱消息。可选 run_id 用于兼容等待指定子代理完成。", schema(Triple("run_id", "string", false), Triple("timeout_ms", "integer", false))) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        val timeoutMs = input.optionalLong("timeout_ms") ?: 30_000L
        require(timeoutMs in 10_000L..3_600_000L) { "timeout_ms 必须在 10000 到 3600000 之间" }
        val runId = input.optionalText("run_id")
        if (runId != null) {
            subAgentJson.encodeToString(coordinator.waitForRun(team.id, runId, timeoutMs))
        } else {
            subAgentJson.encodeToString(coordinator.waitForInbox(team.id, SUB_AGENT_LEAD_RUN_ID, timeoutMs))
        }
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
    tool("interrupt_agent", "中断一个正在运行的后代子代理。", schema(Triple("agent", "string", false), Triple("run_id", "string", false))) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        val target = input.optionalText("agent") ?: input.requiredText("run_id")
        val runId = if (target == "lead") SUB_AGENT_LEAD_RUN_ID
        else coordinator.resolveRun(team.id, target)?.id ?: error("找不到目标 Agent：" + target)
        coordinator.interrupt(team.id, runId)
        "{\"interrupted\":true}"
    },
    tool("task_create", "在共享任务板创建任务。", schema(Triple("subject", "string", true), Triple("description", "string", true), Triple("blocked_by", "array", false), Triple("write_scopes", "array", false))) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        subAgentJson.encodeToString(coordinator.createTask(TaskCreateRequest(team.id, SUB_AGENT_LEAD_RUN_ID, input.requiredText("subject"), input.optionalText("description").orEmpty(), input.optionalList("blocked_by"), input.optionalList("write_scopes"))))
    },
    tool("task_list", "读取共享任务板。", dshSchema(
        ParameterField("status", "string", description = "pending、in_progress 或 completed", enumValues = listOf("pending", "in_progress", "completed")),
        ParameterField("owner", "string"), ParameterField("unowned", "boolean"),
        ParameterField("ready", "boolean"), ParameterField("cursor", "integer"), ParameterField("limit", "integer"),
    )) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        val tasks = coordinator.listTasks(team.id)
        val ownerFilter = input.optionalText("owner")
        val unownedFilter = input.optionalBool("unowned")
        require(ownerFilter == null || unownedFilter == null) { "owner 和 unowned 不能同时使用" }
        val statusFilter = input.optionalText("status")
        require(statusFilter == null || statusFilter in setOf(TaskStatus.PENDING, TaskStatus.IN_PROGRESS, TaskStatus.COMPLETED)) {
            "status 必须是 pending、in_progress 或 completed"
        }
        val readyFilter = input.optionalBool("ready")
        val cursor = input.optionalLong("cursor") ?: 0L
        val limit = input.optionalLong("limit") ?: 50L
        require(cursor >= 0L) { "cursor 必须不小于 0" }
        require(limit in 1L..100L) { "limit 必须在 1 到 100 之间" }
        val resolvedOwner = ownerFilter?.let {
            if (it == "lead") SUB_AGENT_LEAD_RUN_ID
            else coordinator.resolveRun(team.id, it)?.id ?: error("找不到任务负责人：" + it)
        }
        val filtered = tasks.filter { view ->
            (statusFilter == null || view.task.status == statusFilter) &&
                (resolvedOwner == null || view.task.ownerRunId == resolvedOwner) &&
                (unownedFilter == null || (view.task.ownerRunId == null) == unownedFilter) &&
                (readyFilter == null || view.ready == readyFilter)
        }
        val page = filtered.drop(cursor.coerceAtMost(filtered.size.toLong()).toInt()).take(limit.toInt())
        buildJsonObject {
            put(
                "tasks",
                subAgentJson.encodeToJsonElement(
                    kotlinx.serialization.builtins.ListSerializer(SubAgentTaskView.serializer()),
                    page,
                ),
            )
            if (cursor + limit < filtered.size.toLong()) put("nextCursor", JsonPrimitive(cursor + limit))
        }.toString()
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
    val aliases = listOf(
        "spawn_agent" to "subagent",
        "task_create" to "team_task_create",
        "task_list" to "team_task_list",
        "task_get" to "team_task_get",
    ).map { (source, alias) -> tools.first { it.name == source }.copy(name = alias) }
    val dshUpdate = tool(
        "team_task_update",
        "以最新 revision 对共享任务执行 CAS action。",
        dshSchema(
            ParameterField("task_id", "string", required = true),
            ParameterField("expected_revision", "integer", required = true),
            ParameterField("action", "string", required = true,
                enumValues = listOf("claim", "release", "edit", "set_dependencies", "complete", "reopen", "reassign", "delete")),
            ParameterField("subject", "string"), ParameterField("description", "string"),
            ParameterField("blocked_by", "array", itemType = "string"),
            ParameterField("write_scopes", "array", itemType = "string"),
            ParameterField("owner", "string"),
        ),
    ) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        val ownerName = input.optionalText("owner")
        val ownerId = ownerName?.let {
            if (it == "lead") SUB_AGENT_LEAD_RUN_ID
            else coordinator.resolveRun(team.id, it)?.id ?: error("找不到负责人 Agent：" + it)
        }
        subAgentJson.encodeToString(
            coordinator.updateTask(
                TaskUpdateRequest(
                    taskId = input.requiredText("task_id"),
                    expectedRevision = input.jsonObject["expected_revision"]?.jsonPrimitive?.long
                        ?: error("缺少参数: expected_revision"),
                    action = input.requiredText("action"),
                    teamId = team.id,
                    subject = input.optionalText("subject"),
                    description = input.optionalText("description"),
                    blockedBy = input.optionalList("blocked_by").takeIf { input.jsonObject.containsKey("blocked_by") },
                    writeScopes = input.optionalList("write_scopes").takeIf { input.jsonObject.containsKey("write_scopes") },
                    ownerRunId = ownerId,
                    ownerName = ownerName,
                    actorRunId = SUB_AGENT_LEAD_RUN_ID,
                ),
            ),
        )
    }
    val waitRun = tool(
        "wait_run",
        "等待指定子代理运行结束并返回最终结果。",
        schema(Triple("run_id", "string", true), Triple("timeout_ms", "integer", false)),
    ) { input ->
        val team = coordinator.ensureTeam(conversationId, assistantId)
        val timeoutMs = input.optionalLong("timeout_ms") ?: 10 * 60 * 1000L
        require(timeoutMs in 10_000L..3_600_000L) { "timeout_ms 必须在 10000 到 3600000 之间" }
        subAgentJson.encodeToString(coordinator.waitForRun(team.id, input.requiredText("run_id"), timeoutMs))
    }
    return tools + aliases + dshUpdate + waitRun
}

fun buildSubAgentWorkerTools(
    request: SubAgentExecutionRequest,
    collaboration: SubAgentCollaboration,
    store: SubAgentStore,
): List<Tool> {
    val tools = listOf(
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
            Triple("description", "string", true),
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
                    description = input.requiredText("description"),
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
    val aliases = listOf(
        "team_get_task" to "team_task_get",
    ).map { (source, alias) -> tools.first { it.name == source }.copy(name = alias) }
    val listAgents = tool("list_agents", "列出整棵子代理树及共享活跃容量。", schema()) { _ ->
        val runs = store.listRuns(request.teamId)
        val members = collaboration.listAgentViews(request.teamId)
        buildJsonObject {
            put("running", JsonPrimitive(runs.count { !RunStatus.terminal(it.status) }))
            put("limit", JsonPrimitive(request.activeLimit))
            put("agents", JsonArray(members.map { member ->
                buildJsonObject {
                    put("name", JsonPrimitive(member.name))
                    put(
                        "status",
                        JsonPrimitive(if (member.id == SUB_AGENT_LEAD_RUN_ID || !RunStatus.terminal(member.status)) "running" else "inactive"),
                    )
                    member.description?.let { put("description", JsonPrimitive(it)) }
                }
            }))
        }.toString()
    }
    val sendMessage = tool(
        "send_message",
        "向同一 subagent 树中的另一个 Agent 发送消息。运行中的目标在下一步接收，空闲目标开始新一轮。",
        dshSchema(
            ParameterField("agent", "string", required = true),
            ParameterField("message", "string", required = true),
        ),
    ) { input ->
        val targetText = input.requiredText("agent")
        val targetId = if (targetText == "lead") SUB_AGENT_LEAD_RUN_ID
        else collaboration.resolveRun(request.teamId, targetText)?.id ?: error("找不到目标 Agent：" + targetText)
        subAgentJson.encodeToString(
            collaboration.sendMessage(
                SendAgentMessageRequest(
                    teamId = request.teamId,
                    senderRunId = request.runId,
                    targetRunId = targetId,
                    channel = MessageChannel.DIRECT,
                    content = input.requiredText("message"),
                ),
            ),
        )
    }
    val listTasks = tool(
        "team_task_list",
        "读取共享任务板，可按状态、负责人、未分配和就绪状态过滤并分页。",
        dshSchema(
            ParameterField("status", "string", description = "pending、in_progress 或 completed", enumValues = listOf("pending", "in_progress", "completed")),
            ParameterField("owner", "string"),
            ParameterField("unowned", "boolean"),
            ParameterField("ready", "boolean"),
            ParameterField("cursor", "integer"),
            ParameterField("limit", "integer"),
        ),
    ) { input ->
        val ownerName = input.optionalText("owner")
        val unowned = input.optionalBool("unowned")
        require(ownerName == null || unowned == null) { "owner 和 unowned 不能同时使用" }
        val status = input.optionalText("status")
        require(status == null || status in setOf(TaskStatus.PENDING, TaskStatus.IN_PROGRESS, TaskStatus.COMPLETED)) {
            "status 必须是 pending、in_progress 或 completed"
        }
        val cursor = input.optionalLong("cursor") ?: 0L
        val limit = input.optionalLong("limit") ?: 50L
        require(cursor >= 0L) { "cursor 必须不小于 0" }
        require(limit in 1L..100L) { "limit 必须在 1 到 100 之间" }
        val ownerId = ownerName?.let {
            if (it == "lead") SUB_AGENT_LEAD_RUN_ID
            else collaboration.resolveRun(request.teamId, it)?.id ?: error("找不到任务负责人：" + it)
        }
        val tasks = collaboration.listTasks(request.teamId).filter { view ->
            (status == null || view.task.status == status) &&
                (ownerId == null || view.task.ownerRunId == ownerId) &&
                (unowned == null || (view.task.ownerRunId == null) == unowned) &&
                (input.optionalBool("ready") == null || view.ready == input.optionalBool("ready"))
        }
        val start = cursor.coerceAtMost(tasks.size.toLong()).toInt()
        val page = tasks.drop(start).take(limit.toInt())
        buildJsonObject {
            put("tasks", subAgentJson.parseToJsonElement(subAgentJson.encodeToString(page)))
            if (cursor + limit < tasks.size.toLong()) put("nextCursor", JsonPrimitive(cursor + limit))
        }.toString()
    }
    val createTask = tool(
        "team_task_create",
        "在共享任务板创建 unowned pending task。",
        dshSchema(
            ParameterField("subject", "string", required = true),
            ParameterField("description", "string", required = true),
            ParameterField("blocked_by", "array", itemType = "string"),
            ParameterField("write_scopes", "array", itemType = "string"),
        ),
    ) { input ->
        subAgentJson.encodeToString(
            collaboration.createTask(
                TaskCreateRequest(
                    teamId = request.teamId,
                    createdByRunId = request.runId,
                    subject = input.requiredText("subject"),
                    description = input.requiredText("description"),
                    blockedBy = input.optionalList("blocked_by"),
                    writeScopes = input.optionalList("write_scopes"),
                ),
            ),
        )
    }
    val updateTask = tool(
        "team_task_update",
        "以 expected_revision 执行 claim、release、edit、set_dependencies、complete、reopen、reassign 或 delete。",
        dshSchema(
            ParameterField("task_id", "string", required = true),
            ParameterField("expected_revision", "integer", required = true),
            ParameterField("action", "string", required = true,
                enumValues = listOf("claim", "release", "edit", "set_dependencies", "complete", "reopen", "reassign", "delete")),
            ParameterField("subject", "string"),
            ParameterField("description", "string"),
            ParameterField("blocked_by", "array", itemType = "string"),
            ParameterField("write_scopes", "array", itemType = "string"),
            ParameterField("owner", "string"),
        ),
    ) { input ->
        val ownerName = input.optionalText("owner")
        val ownerId = ownerName?.let {
            if (it == "lead") SUB_AGENT_LEAD_RUN_ID
            else collaboration.resolveRun(request.teamId, it)?.id ?: error("找不到任务负责人：" + it)
        }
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
                    ownerRunId = ownerId,
                    ownerName = ownerName,
                    actorRunId = request.runId,
                ),
            ),
        )
    }
    val interruptAgent = tool(
        "interrupt_agent",
        "中断自己的后代 Agent 当前轮次。",
        dshSchema(ParameterField("agent", "string", required = true)),
    ) { input ->
        val target = collaboration.resolveRun(request.teamId, input.requiredText("agent"))
            ?: error("找不到目标 Agent")
        val interrupt = request.interruptAgent ?: error("当前运行不支持中断子代理")
        interrupt(target.id)
        "{\"accepted\":true}"
    }
    val waitAgent = tool(
        "wait_agent",
        "等待当前子代理的下一条收件箱消息，完成通知也会作为消息返回。",
        schema(Triple("timeout_ms", "integer", false)),
    ) { input ->
        val timeoutMs = input.optionalLong("timeout_ms") ?: 30_000L
        require(timeoutMs in 10_000L..3_600_000L) { "timeout_ms 必须在 10000 到 3600000 之间" }
        val result = request.waitForInbox?.invoke(timeoutMs)
            ?: error("当前运行不支持等待收件箱")
        subAgentJson.encodeToString(result)
    }
    val spawnChild = request.spawnChild?.let { spawn ->
        tool(
            "subagent",
            "派遣独立子代理。提供自包含 prompt，并用 description 标记任务。",
            schema(
                Triple("description", "string", true), Triple("prompt", "string", true),
                Triple("name", "string", false), Triple("context_mode", "string", false),
                Triple("provider", "string", false), Triple("model", "string", false),
                Triple("reasoning_effort", "string", false), Triple("agent_preset", "string", false),
                Triple("workspace_cwd", "string", false),
            ),
        ) { input ->
            val child = spawn(
                SpawnAgentRequest(
                    conversationId = request.conversationId,
                    assistantId = request.assistantId,
                    parentRunId = request.runId,
                    name = input.optionalText("name"),
                    description = input.requiredText("description"),
                    prompt = input.requiredText("prompt"),
                    contextMode = input.optionalText("context_mode") ?: "fresh",
                    providerId = input.optionalText("provider"),
                    modelId = input.optionalText("model"),
                    reasoningEffort = input.optionalText("reasoning_effort"),
                    agentPreset = input.optionalText("agent_preset"),
                    workspaceCwd = input.optionalText("workspace_cwd") ?: request.workspaceCwd,
                ),
            )
            subAgentJson.encodeToString(child)
        }
    }
    return tools + aliases + listOfNotNull(sendMessage, listAgents, listTasks, createTask, updateTask, waitAgent, interruptAgent, spawnChild)
}
