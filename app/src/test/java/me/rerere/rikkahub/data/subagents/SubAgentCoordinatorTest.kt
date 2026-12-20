package me.rerere.rikkahub.data.subagents

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubAgentCoordinatorTest {
    @Test
    fun `spawn runs through fake executor and records completion message`() = runTest {
        val store = FakeSubAgentStore()
        val executor = object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("done")
        }
        val coordinator = SubAgentCoordinator(store, executor, CoroutineScope(StandardTestDispatcher(testScheduler)))
        val run = coordinator.spawn(SpawnAgentRequest("conversation", "assistant", name = "reviewer", prompt = "review"))
        advanceUntilIdle()
        assertEquals(RunStatus.COMPLETED, store.findRun(run.id)?.status)
        assertEquals(1, store.messages.size)
        assertEquals("done", store.findRun(run.id)?.resultText)
    }

    @Test
    fun `task update uses revision compare and set`() = runTest {
        val store = FakeSubAgentStore()
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("")
        }, this)
        coordinator.ensureTeam("conversation", "assistant")
        val task = coordinator.createTask(TaskCreateRequest("team", "lead", "check", "check files"))
        val claimed = coordinator.updateTask(TaskUpdateRequest(task.id, 1, "claim", ownerRunId = "lead", ownerName = "lead"))
        assertEquals(TaskStatus.IN_PROGRESS, claimed.task.status)
        assertTrue(runCatching { coordinator.updateTask(TaskUpdateRequest(task.id, 1, "release")) }.isFailure)
    }

    @Test
    fun `broadcast and direct messages require a valid target`() = runTest {
        val store = FakeSubAgentStore()
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("ok")
        }, this)
        val team = coordinator.ensureTeam("conversation", "assistant")
        val broadcast = coordinator.sendMessage(
            SendAgentMessageRequest(
                teamId = team.id,
                senderRunId = SUB_AGENT_LEAD_RUN_ID,
                channel = MessageChannel.BROADCAST,
                content = "hello team",
            )
        )
        val views = coordinator.listMessageViews(team.id)
        assertTrue(views.any { it.id == broadcast.id && it.content == "hello team" })
        assertTrue(
            runCatching {
                coordinator.sendMessage(
                    SendAgentMessageRequest(
                        teamId = team.id,
                        senderRunId = "worker",
                        channel = MessageChannel.DIRECT,
                        content = "private",
                    )
                )
            }.isFailure
        )
    }

    @Test
    fun `claim assigns actor and blocked tasks cannot be claimed`() = runTest {
        val store = FakeSubAgentStore()
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("")
        }, this)
        val team = coordinator.ensureTeam("conversation", "assistant")
        val first = coordinator.createTask(TaskCreateRequest(team.id, SUB_AGENT_LEAD_RUN_ID, "first", ""))
        val claimed = coordinator.updateTask(
            TaskUpdateRequest(
                taskId = first.id,
                expectedRevision = first.revision,
                action = "claim",
                teamId = team.id,
                actorRunId = SUB_AGENT_LEAD_RUN_ID,
            )
        )
        assertEquals(TaskStatus.IN_PROGRESS, claimed.task.status)
        assertEquals(SUB_AGENT_LEAD_RUN_ID, claimed.task.ownerRunId)

        val second = coordinator.createTask(
            TaskCreateRequest(
                teamId = team.id,
                createdByRunId = SUB_AGENT_LEAD_RUN_ID,
                subject = "second",
                description = "",
                blockedBy = listOf(first.id),
            )
        )
        val view = coordinator.listTasks(team.id).first { it.task.id == second.id }
        assertFalse(view.ready)
        assertTrue(
            runCatching {
                coordinator.updateTask(
                    TaskUpdateRequest(
                        taskId = second.id,
                        expectedRevision = second.revision,
                        action = "claim",
                        teamId = team.id,
                        actorRunId = "worker-1",
                    )
                )
            }.isFailure
        )
    }

    @Test
    fun `worker tools use subagent identity for messages and tasks`() = runTest {
        val store = FakeSubAgentStore()
        val collaboration = SubAgentCollaboration(store)
        val team = collaboration.ensureTeam("conversation", "assistant")
        val run = SubAgentRunEntity(
            id = "run-1",
            teamId = team.id,
            name = "worker",
            displayName = "worker",
            contextMode = "fresh",
            prompt = "inspect",
            createdAt = 1L,
            updatedAt = 1L,
        )
        store.insertRun(run)
        val task = collaboration.createTask(
            TaskCreateRequest(team.id, SUB_AGENT_LEAD_RUN_ID, "analyze", "read files")
        )
        val tools = buildSubAgentWorkerTools(
            request = SubAgentExecutionRequest(
                teamId = team.id,
                runId = run.id,
                conversationId = "conversation",
                name = "worker",
                prompt = "inspect",
                contextMode = "fresh",
            ),
            collaboration = collaboration,
            store = store,
        )
        tools.first { it.name == "team_send_message" }.execute(
            buildJsonObject {
                put("message", "need context")
                put("to", "lead")
            }
        )
        val message = store.listMessages(team.id).last()
        assertEquals(run.id, message.senderRunId)
        assertEquals(SUB_AGENT_LEAD_RUN_ID, message.targetRunId)
        assertEquals(MessageChannel.DIRECT, message.channel)

        tools.first { it.name == "team_update_task" }.execute(
            buildJsonObject {
                put("task_id", task.id)
                put("expected_revision", task.revision)
                put("action", "claim")
            }
        )
        val claimed = store.findTask(task.id) ?: error("task missing")
        assertEquals(TaskStatus.IN_PROGRESS, claimed.status)
        assertEquals(run.id, claimed.ownerRunId)
        assertEquals("worker", claimed.ownerName)
    }

    @Test
    fun `cross team wait interrupt and task operations are rejected`() = runTest {
        val store = FakeSubAgentStore()
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("")
        }, this)
        val teamA = coordinator.ensureTeam("conversation-a", "assistant")
        val teamB = coordinator.ensureTeam("conversation-b", "assistant")
        val runB = store.insertAndReturn(SubAgentRunEntity(
            id = "run-b",
            teamId = teamB.id,
            name = "worker",
            displayName = "worker",
            contextMode = "fresh",
            prompt = "inspect",
            status = RunStatus.COMPLETED,
            createdAt = 1L,
            updatedAt = 1L,
        ))
        val taskB = coordinator.createTask(TaskCreateRequest(teamB.id, SUB_AGENT_LEAD_RUN_ID, "secret", "private"))

        assertTrue(runCatching { coordinator.waitForRun(teamA.id, runB.id) }.isFailure)
        assertTrue(runCatching { coordinator.interrupt(teamA.id, runB.id) }.isFailure)
        assertTrue(runCatching { coordinator.getTask(teamA.id, taskB.id) }.isFailure)
        assertTrue(runCatching {
            coordinator.updateTask(
                TaskUpdateRequest(
                    taskId = taskB.id,
                    expectedRevision = taskB.revision,
                    action = "complete",
                    teamId = teamA.id,
                    actorRunId = SUB_AGENT_LEAD_RUN_ID,
                )
            )
        }.isFailure)
        assertTrue(runCatching {
            coordinator.updateTask(
                TaskUpdateRequest(
                    taskId = taskB.id,
                    expectedRevision = taskB.revision,
                    action = "claim",
                    teamId = teamB.id,
                    actorRunId = SUB_AGENT_LEAD_RUN_ID,
                )
            )
        }.isSuccess)
        val claimedRevision = taskB.revision + 1
        assertTrue(runCatching {
            coordinator.updateTask(
                TaskUpdateRequest(
                    taskId = taskB.id,
                    expectedRevision = claimedRevision,
                    action = "complete",
                )
            )
        }.isSuccess)
        assertTrue(runCatching {
            coordinator.updateTask(
                TaskUpdateRequest(
                    taskId = taskB.id,
                    expectedRevision = claimedRevision + 1,
                    action = "complete",
                    actorRunId = "foreign-run",
                )
            )
        }.isFailure)
        assertEquals(TaskStatus.COMPLETED, coordinator.listTasks(teamB.id).single().task.status)
    }

    @Test
    fun `deleting conversation cancels active subagents and removes team rows`() = runTest {
        val store = FakeSubAgentStore()
        var cancelled = false
        val executor = object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest): SubAgentExecutionResult {
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
        }
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val coordinator = SubAgentCoordinator(store, executor, scope)
        val team = coordinator.ensureTeam("conversation-delete", "assistant")
        coordinator.createTask(TaskCreateRequest(team.id, SUB_AGENT_LEAD_RUN_ID, "task", "desc"))
        val run = coordinator.spawn(
            SpawnAgentRequest("conversation-delete", "assistant", name = "worker", prompt = "wait")
        )
        assertEquals(RunStatus.RUNNING, store.findRun(run.id)?.status)

        coordinator.deleteConversation("conversation-delete")

        assertTrue(cancelled)
        assertEquals(null, store.findTeamByConversation("conversation-delete"))
        assertTrue(store.listRuns(team.id).isEmpty())
        assertTrue(store.listTasks(team.id).isEmpty())
        assertTrue(store.messages.none { it.teamId == team.id })
    }

    @Test
    fun `concurrent spawns cannot exceed team total limit`() = runTest {
        val store = FakeSubAgentStore()
        val executor = object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("ok")
        }
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val coordinator = SubAgentCoordinator(store, executor, scope)
        val team = coordinator.ensureTeam("conversation-limit", "assistant")
        // 默认 maxTotalRuns=8，这里直接通过并发 12 次验证互斥检查不会超卖。
        val outcomes = (1..12).map { index ->
            async {
                runCatching {
                    coordinator.spawn(
                        SpawnAgentRequest(
                            conversationId = "conversation-limit",
                            assistantId = "assistant",
                            name = "worker-$index",
                            prompt = "task $index",
                        )
                    )
                }
            }
        }.awaitAll()
        advanceUntilIdle()
        assertEquals(8, outcomes.count { it.isSuccess })
        assertEquals(8, store.listRuns(team.id).size)
    }

    @Test
    fun `ensureTeam is idempotent under concurrent calls`() = runTest {
        val store = FakeSubAgentStore()
        val collaboration = SubAgentCollaboration(store)
        val teams = List(16) {
            async(kotlinx.coroutines.Dispatchers.Default) {
                collaboration.ensureTeam("same-conversation", "assistant")
            }
        }.awaitAll()
        assertTrue(teams.all { it.id == teams.first().id })
        assertEquals(1, store.teamCount())
    }
}

private class FakeSubAgentStore : SubAgentStore {
    private val teams = mutableMapOf<String, SubAgentTeamEntity>()
    private val runs = MutableStateFlow<Map<String, SubAgentRunEntity>>(emptyMap())
    private val tasks = MutableStateFlow<Map<String, SubAgentTaskEntity>>(emptyMap())
    val messages = mutableListOf<SubAgentMessageEntity>()

    override suspend fun findTeamByConversation(conversationId: String) = teams.values.firstOrNull { it.conversationId == conversationId }
    override suspend fun findTeamById(teamId: String) = teams[teamId]
    override fun observeTeamByConversation(conversationId: String): Flow<SubAgentTeamEntity?> = MutableStateFlow(teams.values.firstOrNull { it.conversationId == conversationId })
    override suspend fun insertTeam(team: SubAgentTeamEntity) { teams[team.id] = team }
    fun teamCount(): Int = teams.size
    override suspend fun deleteTeam(teamId: String) {
        teams.remove(teamId)
        runs.value = runs.value.filterValues { it.teamId != teamId }
        tasks.value = tasks.value.filterValues { it.teamId != teamId }
        messages.removeAll { it.teamId == teamId }
    }
    override suspend fun listRuns(teamId: String) = runs.value.values.filter { it.teamId == teamId }
    override fun observeRuns(teamId: String): Flow<List<SubAgentRunEntity>> = runs.map { it.values.filter { run -> run.teamId == teamId } }
    override suspend fun findRun(runId: String) = runs.value[runId]
    override fun observeRun(runId: String) = runs.map { it[runId] }
    override suspend fun listActiveRuns() = runs.value.values.filter { !RunStatus.terminal(it.status) }
    override suspend fun insertRun(run: SubAgentRunEntity) { runs.value = runs.value + (run.id to run) }
    suspend fun insertAndReturn(run: SubAgentRunEntity): SubAgentRunEntity {
        runs.value = runs.value + (run.id to run)
        return run
    }
    override suspend fun updateRun(run: SubAgentRunEntity) { runs.value = runs.value + (run.id to run) }
    override fun observeMessages(teamId: String) = MutableStateFlow(messages.filter { it.teamId == teamId })
    override suspend fun listMessages(teamId: String) = messages.filter { it.teamId == teamId }
    override suspend fun insertMessage(message: SubAgentMessageEntity) { messages += message }
    override suspend fun markMessageRead(messageId: String) {
        val index = messages.indexOfFirst { it.id == messageId }
        if (index >= 0) {
            messages[index] = messages[index].copy(
                status = MessageStatus.READ,
                readAt = System.currentTimeMillis(),
            )
        }
    }
    override suspend fun listTasks(teamId: String) = tasks.value.values.filter { it.teamId == teamId && it.status != TaskStatus.DELETED }
    override fun observeTasks(teamId: String) = tasks.map { it.values.filter { task -> task.teamId == teamId } }
    override suspend fun findTask(taskId: String) = tasks.value[taskId]
    override suspend fun insertTask(task: SubAgentTaskEntity) { tasks.value = tasks.value + (task.id to task) }
    override suspend fun updateTaskCas(previous: SubAgentTaskEntity, next: SubAgentTaskEntity): Boolean {
        if (tasks.value[previous.id]?.revision != previous.revision) return false
        tasks.value = tasks.value + (next.id to next)
        return true
    }
}
