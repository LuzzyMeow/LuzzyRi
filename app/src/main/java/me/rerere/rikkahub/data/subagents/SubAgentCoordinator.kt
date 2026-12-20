package me.rerere.rikkahub.data.subagents

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getGlobalChatModel
import me.rerere.ai.ui.UIMessage

data class SpawnAgentRequest(
    val conversationId: String,
    val assistantId: String,
    val parentRunId: String? = null,
    val name: String? = null,
    val prompt: String,
    val contextMode: String = "fresh",
    val description: String? = null,
    val providerId: String? = null,
    val modelId: String? = null,
    val reasoningEffort: String? = null,
    val agentPreset: String? = null,
    val agentType: String? = null,
    val workspaceCwd: String? = null,
    val maxSteps: Int? = null,
    val timeoutMs: Long? = null,
    val tokenBudget: Long? = null,
)

data class SendAgentMessageRequest(
    val teamId: String,
    val senderRunId: String,
    val targetRunId: String? = null,
    val channel: String = MessageChannel.DIRECT,
    val content: String,
    val replyToId: String? = null,
)

data class TaskCreateRequest(
    val teamId: String,
    val createdByRunId: String,
    val subject: String,
    val description: String,
    val blockedBy: List<String> = emptyList(),
    val writeScopes: List<String> = emptyList(),
)

data class TaskUpdateRequest(
    val taskId: String,
    val expectedRevision: Long,
    val action: String,
    val teamId: String? = null,
    val subject: String? = null,
    val description: String? = null,
    val blockedBy: List<String>? = null,
    val writeScopes: List<String>? = null,
    val ownerRunId: String? = null,
    val ownerName: String? = null,
    val resultSummary: String? = null,
    val errorMessage: String? = null,
    val actorRunId: String? = null,
)

private data class TeamRuntime(
    val mutex: Mutex = Mutex(),
    val jobs: MutableMap<String, Job> = ConcurrentHashMap(),
)

class SubAgentCoordinator(
    private val store: SubAgentStore,
    private val executor: SubAgentExecutor,
    private val appScope: CoroutineScope,
    private val collaboration: SubAgentCollaboration = SubAgentCollaboration(store),
    private val settingsStore: SettingsStore? = null,
) {
    private val runtimes = ConcurrentHashMap<String, TeamRuntime>()
    private val spawnCleanupMutex = Mutex()
    private val mailboxBaselines = ConcurrentHashMap<String, Set<String>>()
    /** 终态 Agent 被 send_message 唤醒时，新 run 通过旧 run 的 prompt + 最终回复续接上下文。 */
    private val resumedFromRun = ConcurrentHashMap<String, String>()

    suspend fun recoverInterruptedRuns() {
        val maxActive = maxActiveSubagents()
        store.listActiveRuns().groupBy { it.teamId }.forEach { (_, teamRuns) ->
            teamRuns.filter { it.status != RunStatus.QUEUED }.forEach { run ->
                store.updateRun(
                    run.copy(
                        status = RunStatus.INTERRUPTED,
                        stopReason = "process_interrupted",
                        finishedAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            }
            val queued = teamRuns.filter { it.status == RunStatus.QUEUED }.sortedBy { it.createdAt }
            queued.take(maxActive).forEach(::schedule)
            queued.drop(maxActive).forEach { run ->
                store.updateRun(
                    run.copy(
                        status = RunStatus.FAILED,
                        stopReason = "activation_limit_reached",
                        errorCode = "ACTIVATION_LIMIT_REACHED",
                        errorMessage = "已达到子代理活跃数量上限 $maxActive",
                        finishedAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    suspend fun ensureTeam(conversationId: String, assistantId: String): SubAgentTeamEntity =
        collaboration.ensureTeam(conversationId, assistantId)

    suspend fun findTeamByConversation(conversationId: String): SubAgentTeamEntity? =
        store.findTeamByConversation(conversationId)

    fun observeTeam(conversationId: String) = store.observeTeamByConversation(conversationId)
    fun observeRuns(teamId: String) = store.observeRuns(teamId)
    fun observeMessages(teamId: String) = store.observeMessages(teamId)
    fun observeTasks(teamId: String) = store.observeTasks(teamId)
    fun observeTaskViews(teamId: String) = collaboration.observeTaskViews(teamId)
    fun observeRun(runId: String) = store.observeRun(runId)
    suspend fun listRuns(teamId: String): List<SubAgentRunEntity> = store.listRuns(teamId)

    suspend fun listAgentViews(teamId: String): List<SubAgentAgentView> = collaboration.listAgentViews(teamId)

    suspend fun maxActiveSubagents(): Int =
        settingsStore?.awaitLoaded()?.subAgentSettings?.normalized()?.maxActiveSubagents
            ?: me.rerere.rikkahub.data.model.SubAgentSettings().maxActiveSubagents

    suspend fun resolveRun(teamId: String, nameOrId: String): SubAgentRunEntity? =
        collaboration.resolveRun(teamId, nameOrId)

    suspend fun spawn(request: SpawnAgentRequest, resumeSourceRunId: String? = null): SubAgentRunEntity {
        require(request.contextMode == "fresh" || request.contextMode == "fork") { "context_mode 必须是 fresh 或 fork" }
        require(request.prompt.isNotBlank()) { "prompt 不能为空" }
        require(request.reasoningEffort == null || request.providerId != null && request.modelId != null) {
            "reasoning_effort 需要同时指定 provider 和 model"
        }
        return spawnCleanupMutex.withLock {
            val appSettings = settingsStore?.awaitLoaded()
            val subSettings = appSettings?.subAgentSettings?.normalized()
                ?: me.rerere.rikkahub.data.model.SubAgentSettings()
            val team = ensureTeam(request.conversationId, request.assistantId)
            val existing = store.listRuns(team.id)
            val activeCount = existing.count { !RunStatus.terminal(it.status) }
            require(activeCount < subSettings.maxActiveSubagents) {
                "已达到子代理活跃数量上限 " + subSettings.maxActiveSubagents
            }
            val parent = request.parentRunId?.let { store.findRun(it) }
            require(parent == null || parent.teamId == team.id) { "父子代理不属于同一个 Team" }
            val depth = (parent?.depth ?: 0) + 1
            require(depth <= subSettings.maxDepth) { "超过子代理深度上限 " + subSettings.maxDepth }
            val name = request.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: nextAgentName(existing.filter { it.parentRunId == request.parentRunId }.map { it.name }.toSet())
            require(name.matches(Regex("[a-z][a-z0-9-]{0,31}"))) { "子代理名称必须是小写字母、数字或连字符" }
            require(name != "lead") { "lead 是主 Agent 保留名称" }
            require(existing.none { it.parentRunId == request.parentRunId && it.name == name }) {
                "子代理名称已被占用"
            }
            val modelSnapshot = appSettings?.let { resolveModelSnapshot(it, request, subSettings, parent) }
            val now = System.currentTimeMillis()
            val run = SubAgentRunEntity(
                id = UUID.randomUUID().toString(),
                teamId = team.id,
                parentRunId = request.parentRunId,
                name = name,
                displayName = name,
                role = request.agentType,
                contextMode = request.contextMode,
                modelId = modelSnapshot?.modelId ?: request.modelId,
                providerId = modelSnapshot?.providerId ?: request.providerId,
                reasoningEffort = modelSnapshot?.reasoningEffort ?: request.reasoningEffort?.lowercase(),
                taskDescription = request.description?.trim()?.takeIf { it.isNotEmpty() },
                agentType = request.agentPreset?.trim()?.takeIf { it.isNotEmpty() }?.let { "preset:" + it }
                    ?: request.agentType,
                completedContextJson = if (request.contextMode == "fork") parent?.completedContextJson else null,
                workspaceCwd = request.workspaceCwd,
                depth = depth,
                maxSteps = (request.maxSteps ?: 64).coerceIn(1, 256),
                timeoutMs = (request.timeoutMs ?: 10 * 60 * 1000L).coerceIn(10_000L, 3_600_000L),
                tokenBudget = request.tokenBudget,
                prompt = request.prompt,
                createdAt = now,
                updatedAt = now,
            )
            store.insertRun(run)
            val baseline = runCatching { store.listMessages(team.id).map { it.id }.toSet() }
                .getOrDefault(emptySet())
            mailboxBaselines[run.id] = baseline
            resumeSourceRunId?.let { source ->
                resumedFromRun[run.id] = source
            }
            schedule(run)
            run
        }
    }

    /**
     * `send_message` 唤醒终态子代理：创建一个同 Team、同名称/路由的后续 run，
     * 以上一次 prompt 与最终结果作为续接上下文，新消息作为本次 prompt；
     * 旧 run 的终态记录与结果保留，便于追溯。
     */
    suspend fun wakeTerminalAgent(
        teamId: String,
        targetRunId: String,
        message: String,
    ): SubAgentRunEntity {
        val previous = store.findRun(targetRunId) ?: error("找不到目标 Agent")
        require(previous.teamId == teamId) { "目标 Agent 不属于当前 Team" }
        require(RunStatus.terminal(previous.status)) { "目标 Agent 仍在运行" }
        val team = store.findTeamById(teamId) ?: error("Team 已删除")
        val existingNames = store.listRuns(teamId).mapTo(mutableSetOf()) { it.name }
        val name = nextAgentName(existingNames)
        return spawn(
            SpawnAgentRequest(
                conversationId = team.conversationId,
                assistantId = team.assistantId,
                parentRunId = previous.parentRunId,
                name = name,
                prompt = message,
                contextMode = "fresh",
                providerId = previous.providerId,
                modelId = previous.modelId,
                reasoningEffort = previous.reasoningEffort,
                agentPreset = previous.agentType?.removePrefix("preset:"),
                agentType = previous.role,
                workspaceCwd = previous.workspaceCwd,
                maxSteps = previous.maxSteps,
                timeoutMs = previous.timeoutMs,
                tokenBudget = previous.tokenBudget,
            ).copy(description = previous.taskDescription),
            resumeSourceRunId = previous.id,
        )
    }

    /**
     * 会话被删除时取消并回收该会话的子代理团队。
     * 先停止所有运行中的 Job，再删除 team；子表通过外键级联清理。
     */
    suspend fun deleteConversation(conversationId: String) = spawnCleanupMutex.withLock {
        val team = store.findTeamByConversation(conversationId) ?: return@withLock
        val runtime = runtimes.remove(team.id)
        val jobs = runtime?.jobs?.values?.toList().orEmpty()
        jobs.forEach { job -> job.cancel(CancellationException("conversation_deleted")) }
        if (jobs.isNotEmpty()) {
            withTimeoutOrNull(2_000L) {
                jobs.forEach { job -> job.join() }
            }
        }
        store.deleteTeam(team.id)
    }

    private fun schedule(run: SubAgentRunEntity) {
        val runtime = runtimes.computeIfAbsent(run.teamId) { TeamRuntime() }
        val job = appScope.launch { executeRun(run) }
        runtime.jobs[run.id] = job
        job.invokeOnCompletion { runtime.jobs.remove(run.id) }
    }

    private suspend fun executeRun(initial: SubAgentRunEntity) {
        val starting = initial.copy(status = RunStatus.PROVISIONING, startedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis())
        store.updateRun(starting)
        try {
            store.updateRun(starting.copy(status = RunStatus.RUNNING, updatedAt = System.currentTimeMillis()))
            val team = store.findTeamById(initial.teamId)
            // 正常派遣有内存基线；进程恢复没有基线时宁可投递全部未读可见消息，也不按时间戳裁掉同毫秒消息。
            val mailboxBaseline = mailboxBaselines.remove(initial.id) ?: emptySet()
            val previousRun = resumedFromRun.remove(initial.id)?.let { store.findRun(it) }
            val resumeContext = previousRun?.let { previous ->
                buildList {
                    add(UIMessage.user(previous.prompt))
                    previous.resultText?.takeIf { it.isNotBlank() }?.let { result ->
                        add(UIMessage.assistant(result))
                    }
                }
            }
            val result = withTimeout(initial.timeoutMs) {
                executor.execute(
                    SubAgentExecutionRequest(
                        teamId = initial.teamId,
                        runId = initial.id,
                        conversationId = team?.conversationId.orEmpty(),
                        assistantId = team?.assistantId.orEmpty(),
                        parentRunId = initial.parentRunId,
                        name = initial.name,
                        role = initial.role,
                        prompt = initial.prompt,
                        contextMode = initial.contextMode,
                        workspaceCwd = initial.workspaceCwd,
                        initialContextSnapshot = initial.completedContextJson,
                        mailboxBaseline = mailboxBaseline,
                        modelId = initial.modelId,
                        providerId = initial.providerId,
                        reasoningEffort = initial.reasoningEffort,
                        agentPreset = initial.agentType?.removePrefix("preset:")
                            ?.takeIf { initial.agentType.startsWith("preset:") },
                        taskDescription = initial.taskDescription,
                        activeLimit = maxActiveSubagents(),
                        saveCompletedContext = { snapshot ->
                            store.findRun(initial.id)?.let { current ->
                                store.updateRun(current.copy(completedContextJson = snapshot, updatedAt = System.currentTimeMillis()))
                            }
                        },
                        waitForInbox = { timeoutMs -> waitForInbox(initial.teamId, initial.id, timeoutMs) },
                        interruptAgent = { targetId -> interrupt(initial.teamId, targetId, initial.id) },
                        spawnChild = { childRequest ->
                            val childTeam = store.findTeamById(initial.teamId) ?: error("子代理 Team 已删除")
                            spawn(childRequest.copy(
                                conversationId = childTeam.conversationId,
                                assistantId = childTeam.assistantId,
                                parentRunId = initial.id,
                            ))
                        },
                        maxSteps = initial.maxSteps,
                        tokenBudget = initial.tokenBudget,
                        resumeContext = resumeContext,
                    )
                )
            }
            val current = store.findRun(initial.id) ?: initial
            store.updateRun(current.copy(status = result.stopReason, resultText = result.text, diagnostic = result.diagnostic, stopReason = result.stopReason, usedTokens = result.usedTokens, startedAt = starting.startedAt, finishedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
            store.insertMessage(
                SubAgentMessageEntity(
                    id = UUID.randomUUID().toString(),
                    teamId = initial.teamId,
                    senderRunId = initial.id,
                    targetRunId = initial.parentRunId ?: SUB_AGENT_LEAD_RUN_ID,
                    channel = MessageChannel.COMPLETION,
                    contentJson = subAgentJson.encodeToString(JsonPrimitive(result.text)),
                    createdAt = System.currentTimeMillis(),
                )
            )
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            val current = store.findRun(initial.id) ?: initial
            store.updateRun(current.copy(status = RunStatus.TIMED_OUT, stopReason = "timeout", finishedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
        } catch (error: CancellationException) {
            withContext(kotlinx.coroutines.NonCancellable) {
                val current = store.findRun(initial.id) ?: initial
                store.updateRun(current.copy(status = RunStatus.CANCELLED, stopReason = "cancelled", finishedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
            }
            throw error
        } catch (error: Throwable) {
            withContext(kotlinx.coroutines.NonCancellable) {
                val current = store.findRun(initial.id) ?: initial
                store.updateRun(current.copy(status = RunStatus.FAILED, stopReason = "error", errorMessage = error.message?.take(4096), finishedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
            }
        }
    }

    suspend fun waitForRun(
        teamId: String,
        runId: String,
        timeoutMs: Long = 10 * 60 * 1000L,
    ): SubAgentRunEntity {
        val current = store.findRun(runId) ?: error("找不到子代理")
        require(current.teamId == teamId) { "子代理不属于当前 Team" }
        if (RunStatus.terminal(current.status)) return current
        return withTimeout(timeoutMs) {
            store.observeRun(runId)
                .filter { it != null && it.teamId == teamId && RunStatus.terminal(it.status) }
                .first()!!
        }
    }

    suspend fun waitForInbox(
        teamId: String,
        recipientRunId: String,
        timeoutMs: Long = 30_000L,
    ): SubAgentInboxWaitResult {
        require(timeoutMs in 10_000L..3_600_000L) { "timeout_ms 必须在 10000 到 3600000 之间" }
        require(recipientRunId == SUB_AGENT_LEAD_RUN_ID || store.findRun(recipientRunId)?.teamId == teamId) {
            "收件箱 Agent 不属于当前 Team"
        }
        val pending = withTimeoutOrNull(timeoutMs) {
            store.observeMessages(teamId).map { messages ->
                messages.filter { message ->
                    message.readAt == null && message.senderRunId != recipientRunId &&
                        (message.targetRunId == recipientRunId || message.channel == MessageChannel.BROADCAST ||
                            message.channel == MessageChannel.SYSTEM)
                }
            }.first { it.isNotEmpty() }
        }
        if (pending == null) return SubAgentInboxWaitResult(timedOut = true, messages = emptyList())
        val views = collaboration.messageViews(teamId, recipientRunId, unreadOnly = true, limit = 100)
        collaboration.markMessagesRead(teamId, pending.map { it.id })
        return SubAgentInboxWaitResult(timedOut = false, messages = views)
    }

    suspend fun interrupt(teamId: String, runId: String, actorRunId: String = SUB_AGENT_LEAD_RUN_ID) {
        val run = store.findRun(runId) ?: error("找不到子代理")
        require(run.teamId == teamId) { "子代理不属于当前 Team" }
        if (actorRunId != SUB_AGENT_LEAD_RUN_ID) {
            require(actorRunId != runId && store.findRun(actorRunId)?.teamId == teamId) {
                "只有主代理或祖先 Agent 可以中断子代理"
            }
            var parentRunId = run.parentRunId
            var isAncestor = false
            val seen = mutableSetOf<String>()
            while (parentRunId != null && seen.add(parentRunId)) {
                if (parentRunId == actorRunId) {
                    isAncestor = true
                    break
                }
                parentRunId = store.findRun(parentRunId)?.parentRunId
            }
            require(isAncestor) { "只有主代理或祖先 Agent 可以中断子代理" }
        }
        if (RunStatus.terminal(run.status)) return
        store.updateRun(run.copy(cancelRequestedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
        runtimes[run.teamId]?.jobs?.get(runId)?.cancel(CancellationException("user_interrupted"))
    }

    suspend fun markTeamMessagesRead(teamId: String, runId: String? = null): Int =
        collaboration.markTeamMessagesRead(teamId, runId)

    suspend fun listMessageViews(
        teamId: String,
        visibleToRunId: String? = null,
        unreadOnly: Boolean = false,
        limit: Int = 50,
    ): List<SubAgentMessageView> = collaboration.messageViews(teamId, visibleToRunId, unreadOnly, limit)

    suspend fun markMessagesRead(teamId: String, messageIds: Collection<String>) =
        collaboration.markMessagesRead(teamId, messageIds)

    suspend fun sendMessage(request: SendAgentMessageRequest): SubAgentMessageEntity {
        val message = collaboration.sendMessage(request)
        val targetId = request.targetRunId
        if (request.channel == MessageChannel.DIRECT && targetId != null && targetId != SUB_AGENT_LEAD_RUN_ID) {
            val target = store.findRun(targetId)
            if (target != null && RunStatus.terminal(target.status)) {
                wakeTerminalAgent(request.teamId, targetId, request.content)
            }
        }
        return message
    }

    suspend fun createTask(request: TaskCreateRequest): SubAgentTaskEntity =
        collaboration.createTask(request)

    suspend fun listTasks(teamId: String): List<SubAgentTaskView> =
        collaboration.listTasks(teamId)

    suspend fun getTask(teamId: String, taskId: String): SubAgentTaskView =
        collaboration.getTask(teamId, taskId)

    suspend fun updateTask(request: TaskUpdateRequest): SubAgentTaskView =
        collaboration.updateTask(request)

    private fun nextAgentName(existing: Set<String>): String {
        var number = 1
        while ("agent-" + number in existing) number++
        return "agent-" + number
    }

    private data class ModelSnapshot(val providerId: String, val modelId: String, val reasoningEffort: String?)

    private fun resolveModelSnapshot(
        settings: me.rerere.rikkahub.data.datastore.Settings,
        request: SpawnAgentRequest,
        subSettings: me.rerere.rikkahub.data.model.SubAgentSettings,
        parent: SubAgentRunEntity?,
    ): ModelSnapshot {
        val explicit = request.providerId != null || request.modelId != null
        require(!explicit || request.providerId != null && request.modelId != null) {
            "显式模型路由需要同时指定 provider 和 model"
        }
        if (explicit) {
            require(subSettings.modelSelectionEnabled) { "当前未允许 Agent 为子代理选择模型" }
            val requested = resolveProviderModel(settings, request.providerId!!, request.modelId!!)
            val route = me.rerere.rikkahub.data.model.SubAgentModelRoute(requested.first.id, requested.second.id)
            require(route in subSettings.allowedModels) { "子代理模型路由不在授权白名单中" }
            return ModelSnapshot(route.providerId.toString(), route.modelId.toString(), parseReasoningEffort(request.reasoningEffort))
        }
        val effort = request.reasoningEffort?.let(::parseReasoningEffort)
        val defaultRoute = subSettings.defaultModel
        if (defaultRoute != null) {
            val model = resolveProviderModel(settings, defaultRoute.providerId.toString(), defaultRoute.modelId.toString())
            return ModelSnapshot(model.first.id.toString(), model.second.id.toString(), effort)
        }
        if (parent?.providerId != null && parent.modelId != null) {
            val model = resolveProviderModel(settings, parent.providerId, parent.modelId)
            return ModelSnapshot(model.first.id.toString(), model.second.id.toString(), effort ?: parent.reasoningEffort)
        }
        val assistant = settings.assistants.firstOrNull { it.id.toString() == request.assistantId }
        val roleModel = assistant?.chatModelId?.let(settings::findModelById)
            ?.takeIf { it.type == me.rerere.ai.provider.ModelType.CHAT }
        val model = roleModel ?: settings.getGlobalChatModel()
            ?: error("没有可用于子代理的聊天模型")
        val provider = model.findProvider(settings.providers) ?: error("找不到模型对应的供应商")
        require(provider.enabled) { "子代理模型提供方当前已禁用：" + provider.id }
        return ModelSnapshot(provider.id.toString(), model.id.toString(), effort)
    }

    private fun resolveProviderModel(
        settings: me.rerere.rikkahub.data.datastore.Settings,
        providerId: String,
        modelId: String,
    ): Pair<me.rerere.ai.provider.ProviderSetting, me.rerere.ai.provider.Model> {
        val provider = settings.providers.firstOrNull { it.id.toString() == providerId }
            ?: error("找不到子代理模型提供方：" + providerId)
        val model = provider.models.firstOrNull {
            (it.id.toString() == modelId || it.modelId == modelId) && it.type == me.rerere.ai.provider.ModelType.CHAT
        } ?: error("找不到提供方 " + providerId + " 下的聊天模型：" + modelId)
        require(provider.enabled) { "子代理模型提供方当前已禁用：" + providerId }
        return provider to model
    }

    private fun parseReasoningEffort(value: String?): String? {
        if (value == null) return null
        val normalized = value.trim().lowercase()
        require(normalized in setOf("none", "off", "auto", "low", "medium", "high", "xhigh", "max")) {
            "reasoning_effort 必须是 none/off/auto/low/medium/high/xhigh/max"
        }
        return if (normalized == "none") "off" else normalized
    }
}
