package me.rerere.rikkahub.data.subagents

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

const val SUB_AGENT_LEAD_RUN_ID = "lead"

/**
 * 主代理、子代理与人工界面共用的团队协作逻辑。
 *
 * 消息发送和任务板 revision 校验都放在同一个单例里，避免调度器和子代理执行器
 * 各自维护一份锁而产生并发覆盖。
 */
class SubAgentCollaboration(
    private val store: SubAgentStore,
) {
    private val teamLocks = ConcurrentHashMap<String, Mutex>()
    private val teamCreateMutex = Mutex()

    private suspend fun <T> withTeamLock(teamId: String, block: suspend () -> T): T =
        teamLocks.computeIfAbsent(teamId) { Mutex() }.withLock { block() }

    suspend fun ensureTeam(conversationId: String, assistantId: String): SubAgentTeamEntity =
        teamCreateMutex.withLock {
            store.findTeamByConversation(conversationId) ?: run {
                val team = SubAgentTeamEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    assistantId = assistantId,
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                )
                try {
                    store.insertTeam(team)
                    team
                } catch (error: Throwable) {
                    // 唯一键冲突说明已有 Team；重新读取，绝不能覆盖并级联清空已有运行数据。
                    store.findTeamByConversation(conversationId) ?: throw error
                }
            }
        }

    fun observeTaskViews(teamId: String) = store.observeTasks(teamId).map { tasks ->
        val active = tasks.filter { it.status != TaskStatus.DELETED }
        active.map { viewTask(it, active) }
    }

    suspend fun resolveRun(teamId: String, nameOrId: String): SubAgentRunEntity? {
        val query = nameOrId.trim()
        if (query.isEmpty()) return null
        return store.findRun(query)?.takeIf { it.teamId == teamId }
            ?: store.listRuns(teamId).firstOrNull { it.name == query || it.displayName == query }
    }

    suspend fun listAgentViews(teamId: String): List<SubAgentAgentView> = store.listRuns(teamId).map {
        SubAgentAgentView(it.id, it.name, it.displayName, it.role, it.status, it.depth, it.errorMessage)
    }

    suspend fun listMessages(teamId: String): List<SubAgentMessageEntity> = store.listMessages(teamId)

    suspend fun messageViews(
        teamId: String,
        visibleToRunId: String? = null,
        unreadOnly: Boolean = false,
        limit: Int = 50,
    ): List<SubAgentMessageView> {
        val runs = store.listRuns(teamId).associateBy { it.id }
        return store.listMessages(teamId)
            .filter { message ->
                if (visibleToRunId == null) {
                    true
                } else {
                    message.channel == MessageChannel.BROADCAST ||
                        message.channel == MessageChannel.SYSTEM ||
                        message.targetRunId == visibleToRunId
                }
            }
            .filter { message ->
                !unreadOnly ||
                    (message.readAt == null &&
                        message.senderRunId != visibleToRunId &&
                        (visibleToRunId != null || message.senderRunId != SUB_AGENT_LEAD_RUN_ID))
            }
            .takeLast(limit.coerceIn(1, 100))
            .map { message ->
                SubAgentMessageView(
                    id = message.id,
                    teamId = message.teamId,
                    senderRunId = message.senderRunId,
                    senderName = when (message.senderRunId) {
                        SUB_AGENT_LEAD_RUN_ID -> "主代理"
                        else -> runs[message.senderRunId]?.displayName
                            ?: runs[message.senderRunId]?.name
                            ?: message.senderRunId
                    },
                    targetRunId = message.targetRunId,
                    channel = message.channel,
                    content = decodeSubAgentMessageContent(message.contentJson),
                    status = message.status,
                    createdAt = message.createdAt,
                    readAt = message.readAt,
                )
            }
    }

    suspend fun markMessagesRead(teamId: String, messageIds: Collection<String>) {
        val allowed = store.listMessages(teamId).filter { it.teamId == teamId }.mapTo(HashSet()) { it.id }
        messageIds.filter { it in allowed }.forEach { store.markMessageRead(it) }
    }

    suspend fun sendMessage(request: SendAgentMessageRequest): SubAgentMessageEntity {
        require(request.content.isNotBlank()) { "消息不能为空" }
        require(request.channel == MessageChannel.DIRECT || request.channel == MessageChannel.BROADCAST) {
            "只支持 direct 或 broadcast 消息"
        }
        // sender 必须属于当前 Team；lead 是每个 Team 的合成身份。
        if (request.senderRunId != SUB_AGENT_LEAD_RUN_ID) {
            require(store.findRun(request.senderRunId)?.teamId == request.teamId) {
                "发送者 Agent 不属于当前 Team"
            }
        }
        if (request.channel == MessageChannel.DIRECT) {
            val target = request.targetRunId
            require(!target.isNullOrBlank()) { "direct 消息需要目标 Agent" }
            if (target != SUB_AGENT_LEAD_RUN_ID) {
                require(store.findRun(target)?.teamId == request.teamId) { "目标 Agent 不属于当前 Team" }
            }
        }
        request.replyToId?.takeIf { it.isNotBlank() }?.let { replyTo ->
            require(store.listMessages(request.teamId).any { it.id == replyTo }) {
                "reply_to 消息不属于当前 Team"
            }
        }
        val targetRunId = request.targetRunId?.takeIf {
            request.channel == MessageChannel.DIRECT
        }
        return SubAgentMessageEntity(
            id = UUID.randomUUID().toString(),
            teamId = request.teamId,
            senderRunId = request.senderRunId,
            targetRunId = targetRunId,
            channel = request.channel,
            replyToId = request.replyToId,
            contentJson = subAgentJson.encodeToString(JsonPrimitive(request.content.take(16_000))),
            createdAt = System.currentTimeMillis(),
        ).also { store.insertMessage(it) }
    }

    suspend fun markTeamMessagesRead(teamId: String, runId: String? = null): Int {
        val unread = store.listMessages(teamId).filter { message ->
            message.readAt == null &&
                message.senderRunId != SUB_AGENT_LEAD_RUN_ID &&
                message.channel != MessageChannel.COMPLETION &&
                (runId == null || message.senderRunId != runId)
        }
        unread.forEach { store.markMessageRead(it.id) }
        return unread.size
    }

    suspend fun createTask(request: TaskCreateRequest): SubAgentTaskEntity = withTeamLock(request.teamId) {
        require(request.subject.isNotBlank()) { "任务标题不能为空" }
        val current = store.listTasks(request.teamId)
        require(request.blockedBy.distinct().size == request.blockedBy.size) { "任务依赖不能重复" }
        require(request.blockedBy.all { id -> current.any { it.id == id } }) { "任务依赖不存在" }
        val task = SubAgentTaskEntity(
            id = "task-" + UUID.randomUUID(),
            teamId = request.teamId,
            subject = request.subject.trim().take(200),
            description = request.description.trim().take(16_384),
            blockedByJson = encodeList(request.blockedBy),
            writeScopesJson = encodeList(request.writeScopes.map(::normalizeScope).filter { it.isNotEmpty() }.distinct()),
            createdByRunId = request.createdByRunId,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
        )
        assertDag(current + task)
        store.insertTask(task)
        task
    }

    suspend fun listTasks(teamId: String): List<SubAgentTaskView> {
        val tasks = store.listTasks(teamId)
        return tasks.map { viewTask(it, tasks) }
    }

    suspend fun getTask(teamId: String, taskId: String): SubAgentTaskView {
        val task = store.findTask(taskId) ?: error("找不到任务")
        require(task.teamId == teamId) { "任务不属于当前 Team" }
        return viewTask(task, store.listTasks(task.teamId))
    }

    suspend fun updateTask(request: TaskUpdateRequest): SubAgentTaskView = withTeamLock(
        store.findTask(request.taskId)?.teamId ?: error("找不到任务")
    ) {
        val current = store.findTask(request.taskId) ?: error("找不到任务")
        require(request.teamId == null || request.teamId == current.teamId) {
            "任务不属于当前 Team"
        }
        if (request.actorRunId != null && request.actorRunId != SUB_AGENT_LEAD_RUN_ID) {
            require(store.findRun(request.actorRunId)?.teamId == current.teamId) {
                "执行者 Agent 不属于当前 Team"
            }
        }
        // 子代理不能把任务改派/指派给其他 Team 的 run。
        request.ownerRunId?.takeIf { it != SUB_AGENT_LEAD_RUN_ID }?.let { owner ->
            require(store.findRun(owner)?.teamId == current.teamId) {
                "负责人 Agent 不属于当前 Team"
            }
        }
        request.blockedBy?.forEach { dependency ->
            require(store.findTask(dependency)?.teamId == current.teamId) {
                "依赖任务不属于当前 Team"
            }
        }
        require(current.revision == request.expectedRevision) { "任务 revision 已变化，请重新读取后再更新" }
        require(current.status != TaskStatus.DELETED) { "任务已经删除" }
        val all = store.listTasks(current.teamId)
        val blockedBy = request.blockedBy ?: decodeList(current.blockedByJson)
        require(blockedBy.none { it == current.id }) { "任务不能依赖自己" }
        require(blockedBy.distinct().size == blockedBy.size) { "任务依赖不能重复" }
        require(blockedBy.all { id -> all.any { it.id == id && it.status != TaskStatus.DELETED } }) { "任务依赖不存在" }
        val nextStatus = when (request.action) {
            "claim" -> {
                require(current.status == TaskStatus.PENDING) { "只有待处理任务可以认领" }
                require(blockedBy.all { id -> all.first { it.id == id }.status == TaskStatus.COMPLETED }) {
                    "前置任务尚未完成"
                }
                TaskStatus.IN_PROGRESS
            }
            "release" -> {
                require(current.status == TaskStatus.IN_PROGRESS) { "只有进行中任务可以释放" }
                TaskStatus.PENDING
            }
            "complete" -> {
                require(current.status == TaskStatus.IN_PROGRESS) { "只有进行中任务可以完成" }
                TaskStatus.COMPLETED
            }
            "reopen" -> {
                require(current.status == TaskStatus.COMPLETED) { "只有已完成任务可以重新打开" }
                TaskStatus.PENDING
            }
            "delete" -> TaskStatus.DELETED
            "edit", "set_dependencies", "reassign" -> current.status
            else -> error("不支持的任务操作")
        }
        require(request.subject == null || request.subject.isNotBlank()) { "任务标题不能为空" }
        val ownerCleared = request.action in setOf("release", "reopen", "delete")
        val requestedOwner = when {
            ownerCleared -> null
            request.ownerRunId != null -> request.ownerRunId
            request.action == "claim" -> request.actorRunId ?: current.ownerRunId
            else -> current.ownerRunId
        }
        val ownerChanged = requestedOwner != current.ownerRunId
        val resolvedOwnerName = when {
            requestedOwner == null -> null
            !ownerChanged && request.ownerName == null -> current.ownerName
            request.ownerName != null -> request.ownerName
            else -> store.findRun(requestedOwner)?.displayName ?: requestedOwner
        }
        val next = current.copy(
            revision = current.revision + 1,
            subject = request.subject?.trim()?.take(200) ?: current.subject,
            description = request.description?.trim()?.take(16_384) ?: current.description,
            status = nextStatus,
            ownerRunId = requestedOwner,
            ownerName = resolvedOwnerName,
            blockedByJson = encodeList(blockedBy),
            writeScopesJson = encodeList(
                (request.writeScopes ?: decodeList(current.writeScopesJson))
                    .map(::normalizeScope)
                    .filter { it.isNotEmpty() }
                    .distinct()
            ),
            resultSummary = request.resultSummary ?: current.resultSummary,
            errorMessage = request.errorMessage ?: current.errorMessage,
            updatedAt = System.currentTimeMillis(),
            completedAt = if (nextStatus == TaskStatus.COMPLETED) {
                if (current.status == TaskStatus.COMPLETED) current.completedAt else System.currentTimeMillis()
            } else {
                null
            },
        )
        assertDag(all.filter { it.id != current.id } + next)
        check(store.updateTaskCas(current, next)) { "任务 revision 已变化，请重新读取后再更新" }
        viewTask(next, all.filter { it.id != current.id } + next)
    }

    private fun viewTask(task: SubAgentTaskEntity, all: List<SubAgentTaskEntity>): SubAgentTaskView {
        val blockedBy = decodeList(task.blockedByJson)
        val scopes = decodeList(task.writeScopesJson)
        val ready = blockedBy.all { id -> all.firstOrNull { it.id == id }?.status == TaskStatus.COMPLETED }
        val warnings = if (task.status == TaskStatus.IN_PROGRESS) {
            all.filter { it.id != task.id && it.status == TaskStatus.IN_PROGRESS }
                .flatMap { other ->
                    val otherScopes = decodeList(other.writeScopesJson)
                    if (scopes.any { left -> otherScopes.any { right -> scopesOverlap(left, right) } }) {
                        listOf(other.subject)
                    } else {
                        emptyList()
                    }
                }
        } else {
            emptyList()
        }
        return SubAgentTaskView(task, blockedBy, scopes, ready, warnings)
    }

    private fun assertDag(tasks: List<SubAgentTaskEntity>) {
        val edges = tasks.associate { it.id to decodeList(it.blockedByJson) }
        fun visit(id: String, path: Set<String>) {
            require(id !in path) { "任务依赖存在环" }
            edges[id].orEmpty().forEach { visit(it, path + id) }
        }
        edges.keys.forEach { visit(it, emptySet()) }
    }

    private fun encodeList(values: List<String>): String = subAgentJson.encodeToString(buildJsonArray {
        values.forEach { add(JsonPrimitive(it)) }
    })

    private fun decodeList(value: String): List<String> =
        runCatching { subAgentJson.parseToJsonElement(value).jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }
            .getOrDefault(emptyList())

    private fun normalizeScope(value: String): String =
        value.trim().replace('\\', '/').trim('/').lowercase()

    private fun scopesOverlap(left: String, right: String): Boolean =
        left == right || left.startsWith(right + "/") || right.startsWith(left + "/")
}
