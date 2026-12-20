package me.rerere.rikkahub.data.subagents

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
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
    fun spawnWithoutNameUsesStableSiblingNames() = runTest {
        val store = FakeSubAgentStore()
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("done")
        }, CoroutineScope(StandardTestDispatcher(testScheduler)))
        val first = coordinator.spawn(SpawnAgentRequest("conversation", "assistant", prompt = "first"))
        val second = coordinator.spawn(SpawnAgentRequest("conversation", "assistant", prompt = "second"))
        assertEquals("agent-1", first.name)
        assertEquals("agent-2", second.name)
    }

    @Test
    fun `task update uses revision compare and set`() = runTest {
        val store = FakeSubAgentStore()
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("")
        }, this)
        coordinator.ensureTeam("conversation", "assistant")
        val task = coordinator.createTask(TaskCreateRequest("team", "lead", "check", "check files"))
        val claimed = coordinator.updateTask(TaskUpdateRequest(
            task.id, 1, "claim", ownerRunId = SUB_AGENT_LEAD_RUN_ID,
            ownerName = "lead", actorRunId = SUB_AGENT_LEAD_RUN_ID,
        ))
        assertEquals(TaskStatus.IN_PROGRESS, claimed.task.status)
        assertTrue(runCatching {
            coordinator.updateTask(TaskUpdateRequest(task.id, 1, "release", actorRunId = SUB_AGENT_LEAD_RUN_ID))
        }.isFailure)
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
        val first = coordinator.createTask(TaskCreateRequest(team.id, SUB_AGENT_LEAD_RUN_ID, "first", "details"))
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
                description = "details",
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
                        actorRunId = SUB_AGENT_LEAD_RUN_ID,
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
                    actorRunId = SUB_AGENT_LEAD_RUN_ID,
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
        val releaseRuns = CompletableDeferred<Unit>()
        val executor = object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest): SubAgentExecutionResult {
                releaseRuns.await()
                return SubAgentExecutionResult("ok")
            }
        }
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val coordinator = SubAgentCoordinator(store, executor, scope)
        val team = coordinator.ensureTeam("conversation-limit", "assistant")
        // 默认 maxActiveSubagents=8，排队和运行中的子代理都计入活跃容量。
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
        assertEquals(8, outcomes.count { it.isSuccess })
        assertEquals(8, store.listRuns(team.id).size)
        releaseRuns.complete(Unit)
        advanceUntilIdle()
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

    @Test
    fun taskUpdatesRequireOwnerOrLeadAndOnlyLeadCanReassign() = runTest {
        val store = FakeSubAgentStore()
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("")
        }, this)
        val team = coordinator.ensureTeam("conversation-auth", "assistant")
        val workerOne = store.insertAndReturn(SubAgentRunEntity(
            id = "worker-one", teamId = team.id, name = "worker-one", displayName = "worker-one",
            contextMode = "fresh", prompt = "work", createdAt = 1L, updatedAt = 1L,
        ))
        val workerTwo = store.insertAndReturn(SubAgentRunEntity(
            id = "worker-two", teamId = team.id, name = "worker-two", displayName = "worker-two",
            contextMode = "fresh", prompt = "work", createdAt = 2L, updatedAt = 2L,
        ))
        val task = coordinator.createTask(TaskCreateRequest(team.id, SUB_AGENT_LEAD_RUN_ID, "task", "details"))
        val claimed = coordinator.updateTask(TaskUpdateRequest(
            taskId = task.id, expectedRevision = task.revision, action = "claim", teamId = team.id,
            actorRunId = workerOne.id,
        ))
        assertEquals(workerOne.id, claimed.task.ownerRunId)
        assertTrue(runCatching {
            coordinator.updateTask(TaskUpdateRequest(
                taskId = task.id, expectedRevision = claimed.task.revision, action = "complete",
                teamId = team.id, actorRunId = workerTwo.id,
            ))
        }.isFailure)
        assertTrue(runCatching {
            coordinator.updateTask(TaskUpdateRequest(
                taskId = task.id, expectedRevision = claimed.task.revision, action = "reassign",
                teamId = team.id, ownerRunId = workerTwo.id, actorRunId = workerOne.id,
            ))
        }.isFailure)
        val completed = coordinator.updateTask(TaskUpdateRequest(
            taskId = task.id, expectedRevision = claimed.task.revision, action = "complete",
            teamId = team.id, actorRunId = workerOne.id,
        ))
        val reopened = coordinator.updateTask(TaskUpdateRequest(
            taskId = task.id, expectedRevision = completed.task.revision, action = "reopen",
            teamId = team.id, actorRunId = SUB_AGENT_LEAD_RUN_ID,
        ))
        val reassigned = coordinator.updateTask(TaskUpdateRequest(
            taskId = task.id, expectedRevision = reopened.task.revision, action = "reassign",
            teamId = team.id, ownerRunId = workerTwo.id, ownerName = "worker-two",
            actorRunId = SUB_AGENT_LEAD_RUN_ID,
        ))
        assertEquals(TaskStatus.IN_PROGRESS, reassigned.task.status)
        val unassigned = coordinator.updateTask(TaskUpdateRequest(
            taskId = task.id, expectedRevision = reassigned.task.revision, action = "reassign",
            teamId = team.id, actorRunId = SUB_AGENT_LEAD_RUN_ID,
        ))
        assertEquals(TaskStatus.PENDING, unassigned.task.status)
        assertEquals(null, unassigned.task.ownerRunId)
    }

    @Test
    fun dependentTasksBlockDeletionAndInvalidWriteScopesAreRejected() = runTest {
        val store = FakeSubAgentStore()
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("")
        }, this)
        val team = coordinator.ensureTeam("conversation-dag", "assistant")
        val first = coordinator.createTask(TaskCreateRequest(team.id, SUB_AGENT_LEAD_RUN_ID, "first", "details"))
        val second = coordinator.createTask(TaskCreateRequest(
            team.id, SUB_AGENT_LEAD_RUN_ID, "second", "details", blockedBy = listOf(first.id),
        ))
        assertTrue(runCatching {
            coordinator.updateTask(TaskUpdateRequest(
                taskId = first.id, expectedRevision = first.revision, action = "delete",
                teamId = team.id, actorRunId = SUB_AGENT_LEAD_RUN_ID,
            ))
        }.isFailure)
        coordinator.updateTask(TaskUpdateRequest(
            taskId = second.id, expectedRevision = second.revision, action = "delete",
            teamId = team.id, actorRunId = SUB_AGENT_LEAD_RUN_ID,
        ))
        coordinator.updateTask(TaskUpdateRequest(
            taskId = first.id, expectedRevision = first.revision, action = "delete",
            teamId = team.id, actorRunId = SUB_AGENT_LEAD_RUN_ID,
        ))
        assertTrue(runCatching {
            coordinator.createTask(TaskCreateRequest(
                team.id, SUB_AGENT_LEAD_RUN_ID, "bad", "details", writeScopes = listOf("../outside"),
            ))
        }.isFailure)
    }

    @Test
    fun taskBoardStopsAt256ActiveTasks() = runTest {
        val store = FakeSubAgentStore()
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest) = SubAgentExecutionResult("")
        }, this)
        val team = coordinator.ensureTeam("conversation-task-limit", "assistant")
        repeat(256) { index ->
            coordinator.createTask(
                TaskCreateRequest(team.id, SUB_AGENT_LEAD_RUN_ID, "task " + index, "details"),
            )
        }
        assertTrue(
            runCatching {
                coordinator.createTask(TaskCreateRequest(team.id, SUB_AGENT_LEAD_RUN_ID, "over limit", "details"))
            }.isFailure,
        )
    }

    @Test
    fun `interrupt persists cancelled status and releases active slot`() = runTest {
        val store = FakeSubAgentStore()
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest): SubAgentExecutionResult {
                awaitCancellation()
            }
        }, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val run = coordinator.spawn(SpawnAgentRequest("conversation-cancel", "assistant", name = "worker", prompt = "wait"))
        coordinator.interrupt(store.findRun(run.id)!!.teamId, run.id)
        // 等待调度器和 NonCancellable 落库完成
        advanceUntilIdle()
        val stored = store.findRun(run.id)
        assertEquals(RunStatus.CANCELLED, stored?.status)
        assertTrue(stored?.finishedAt != null)
    }

    @Test
    fun `send message wakes terminal subagent with a followup run`() = runTest {
        val store = FakeSubAgentStore()
        var executions = 0
        val coordinator = SubAgentCoordinator(store, object : SubAgentExecutor {
            override suspend fun execute(request: SubAgentExecutionRequest): SubAgentExecutionResult {
                executions += 1
                if (executions == 1) return SubAgentExecutionResult("first result")
                assertEquals("first result", request.resumeContext?.lastOrNull()?.toText())
                return SubAgentExecutionResult("second result")
            }
        }, CoroutineScope(StandardDevDispatcherForTest(testScheduler)))
        val team = coordinator.ensureTeam("conversation-followup", "assistant")
        val first = coordinator.spawn(SpawnAgentRequest("conversation-followup", "assistant", name = "worker", prompt = "first"))
        advanceUntilIdle()
        assertEquals(RunStatus.COMPLETED, store.findRun(first.id)?.status)
        coordinator.sendMessage(SendAgentMessageRequest(team.id, SUB_AGENT_LEAD_RUN_ID, first.id, MessageChannel.DIRECT, "follow up"))
        advanceUntilIdle()
        val runs = store.listRuns(team.id)
        assertEquals(2, runs.size)
        assertTrue(runs.any { it.id != first.id && it.resultText == "second result" })
        assertEquals("first result", store.findRun(first.id)?.resultText)
    }
}

private fun StandardDevDispatcherForTest(scheduler: kotlinx.coroutines.test.TestCoroutineScheduler) =
    StandardTestDispatcher(scheduler)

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
