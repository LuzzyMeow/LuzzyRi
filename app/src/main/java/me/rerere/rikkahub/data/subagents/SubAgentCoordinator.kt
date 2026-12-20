package me.rerere.rikkahub.data.subagents

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class SpawnAgentRequest(
    val conversationId: String,
    val assistantId: String,
    val parentRunId: String? = null,
    val name: String,
    val prompt: String,
    val contextMode: String = "fresh",
    val modelId: String? = null,
    val agentType: String? = null,
    val workspaceCwd: String? = null,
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
    val semaphore: Semaphore = Semaphore(2),
    val jobs: MutableMap<String, Job> = ConcurrentHashMap(),
)

class SubAgentCoordinator(
    private val store: SubAgentStore,
    private val executor: SubAgentExecutor,
    private val appScope: CoroutineScope,
    private val collaboration: SubAgentCollaboration = SubAgentCollaboration(store),
) {
    private val runtimes = ConcurrentHashMap<String, TeamRuntime>()
    private val spawnCleanupMutex = Mutex()
    private val mailboxBaselines = ConcurrentHashMap<String, Set<String>>()

    suspend fun recoverInterruptedRuns() {
        store.listActiveRuns().forEach { run ->
            if (run.status == RunStatus.QUEUED) schedule(run) else store.updateRun(
                run.copy(status = RunStatus.INTERRUPTED, stopReason = "process_interrupted", finishedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis())
            )
        }
    }

    suspend fun ensureTeam(conversationId: String, assistantId: String): SubAgentTeamEntity =
        collaboration.ensureTeam(conversationId, assistantId)

    fun observeTeam(conversationId: String) = store.observeTeamByConversation(conversationId)
    fun observeRuns(teamId: String) = store.observeRuns(teamId)
    fun observeMessages(teamId: String) = store.observeMessages(teamId)
    fun observeTasks(teamId: String) = store.observeTasks(teamId)
    fun observeTaskViews(teamId: String) = collaboration.observeTaskViews(teamId)
    fun observeRun(runId: String) = store.observeRun(runId)
    suspend fun listRuns(teamId: String): List<SubAgentRunEntity> = store.listRuns(teamId)

    suspend fun listAgentViews(teamId: String): List<SubAgentAgentView> = collaboration.listAgentViews(teamId)

    suspend fun resolveRun(teamId: String, nameOrId: String): SubAgentRunEntity? =
        collaboration.resolveRun(teamId, nameOrId)

    suspend fun spawn(request: SpawnAgentRequest): SubAgentRunEntity {
        require(request.name.matches(Regex("[a-z][a-z0-9-]{0,31}"))) { "子代理名称必须是小写字母、数字或连字符" }
        require(request.name != "lead") { "lead 是主 Agent 保留名称" }
        require(request.contextMode == "fresh" || request.contextMode == "fork") { "context_mode 必须是 fresh 或 fork" }
        require(request.prompt.isNotBlank()) { "prompt 不能为空" }
        return spawnCleanupMutex.withLock {
            val team = ensureTeam(request.conversationId, request.assistantId)
            val existing = store.listRuns(team.id)
            require(existing.size < team.maxTotalRuns) { "已达到子代理总运行上限" }
            require(existing.none { it.name == request.name && !RunStatus.terminal(it.status) }) { "子代理名称已被占用" }
            val parent = request.parentRunId?.let { store.findRun(it) }
            require(parent == null || parent.teamId == team.id) { "父子代理不属于同一个 Team" }
            val depth = (parent?.depth ?: 0) + 1
            require(depth <= team.maxDepth) { "超过子代理深度上限" }
            runtimes.computeIfAbsent(team.id) { TeamRuntime(semaphore = Semaphore(team.maxConcurrentRuns)) }
            val now = System.currentTimeMillis()
            val run = SubAgentRunEntity(
                id = UUID.randomUUID().toString(),
                teamId = team.id,
                parentRunId = request.parentRunId,
                name = request.name,
                displayName = request.name,
                role = request.agentType,
                contextMode = request.contextMode,
                modelId = request.modelId,
                agentType = request.agentType,
                workspaceCwd = request.workspaceCwd,
                depth = depth,
                prompt = if (request.contextMode == "fork" && parent?.resultText != null) {
                    "父代理已完成的上下文摘要:\n" + parent.resultText.take(8_000) + "\n\n当前任务:\n" + request.prompt
                } else {
                    request.prompt
                }.take(32_000),
                createdAt = now,
                updatedAt = now,
            )
            store.insertRun(run)
            val baseline = runCatching { store.listMessages(team.id).map { it.id }.toSet() }
                .getOrDefault(emptySet())
            mailboxBaselines[run.id] = baseline
            schedule(run)
            run
        }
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
        val job = appScope.launch { runtime.semaphore.withPermit { executeRun(run) } }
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
                        mailboxBaseline = mailboxBaseline,
                        modelId = initial.modelId,
                        maxSteps = initial.maxSteps,
                        tokenBudget = initial.tokenBudget,
                    )
                )
            }
            store.updateRun(initial.copy(status = result.stopReason, resultText = result.text, diagnostic = result.diagnostic, stopReason = result.stopReason, usedTokens = result.usedTokens, startedAt = starting.startedAt, finishedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
            store.insertMessage(
                SubAgentMessageEntity(
                    id = UUID.randomUUID().toString(),
                    teamId = initial.teamId,
                    senderRunId = initial.id,
                    targetRunId = initial.parentRunId,
                    channel = MessageChannel.COMPLETION,
                    contentJson = subAgentJson.encodeToString(JsonPrimitive(result.text)),
                    createdAt = System.currentTimeMillis(),
                )
            )
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            store.updateRun(initial.copy(status = RunStatus.TIMED_OUT, stopReason = "timeout", finishedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
        } catch (error: CancellationException) {
            store.updateRun(initial.copy(status = RunStatus.CANCELLED, stopReason = "cancelled", finishedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
            throw error
        } catch (error: Throwable) {
            store.updateRun(initial.copy(status = RunStatus.FAILED, stopReason = "error", errorMessage = error.message?.take(4096), finishedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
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

    suspend fun interrupt(teamId: String, runId: String) {
        val run = store.findRun(runId) ?: error("找不到子代理")
        require(run.teamId == teamId) { "子代理不属于当前 Team" }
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

    suspend fun sendMessage(request: SendAgentMessageRequest): SubAgentMessageEntity =
        collaboration.sendMessage(request)

    suspend fun createTask(request: TaskCreateRequest): SubAgentTaskEntity =
        collaboration.createTask(request)

    suspend fun listTasks(teamId: String): List<SubAgentTaskView> =
        collaboration.listTasks(teamId)

    suspend fun getTask(teamId: String, taskId: String): SubAgentTaskView =
        collaboration.getTask(teamId, taskId)

    suspend fun updateTask(request: TaskUpdateRequest): SubAgentTaskView =
        collaboration.updateTask(request)
}
