package me.rerere.rikkahub.data.subagents

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.db.AppDatabase

interface SubAgentStore {
    suspend fun findTeamByConversation(conversationId: String): SubAgentTeamEntity?
    suspend fun findTeamById(teamId: String): SubAgentTeamEntity?
    fun observeTeamByConversation(conversationId: String): Flow<SubAgentTeamEntity?>
    suspend fun insertTeam(team: SubAgentTeamEntity)
    suspend fun deleteTeam(teamId: String)
    suspend fun listRuns(teamId: String): List<SubAgentRunEntity>
    fun observeRuns(teamId: String): Flow<List<SubAgentRunEntity>>
    suspend fun findRun(runId: String): SubAgentRunEntity?
    fun observeRun(runId: String): Flow<SubAgentRunEntity?>
    suspend fun listActiveRuns(): List<SubAgentRunEntity>
    suspend fun insertRun(run: SubAgentRunEntity)
    suspend fun updateRun(run: SubAgentRunEntity)
    fun observeMessages(teamId: String): Flow<List<SubAgentMessageEntity>>
    suspend fun listMessages(teamId: String): List<SubAgentMessageEntity>
    suspend fun insertMessage(message: SubAgentMessageEntity)
    suspend fun markMessageRead(messageId: String)
    suspend fun listTasks(teamId: String): List<SubAgentTaskEntity>
    fun observeTasks(teamId: String): Flow<List<SubAgentTaskEntity>>
    suspend fun findTask(taskId: String): SubAgentTaskEntity?
    suspend fun insertTask(task: SubAgentTaskEntity)
    suspend fun updateTaskCas(previous: SubAgentTaskEntity, next: SubAgentTaskEntity): Boolean
}

class SubAgentRepository(private val database: AppDatabase) : SubAgentStore {
    private val teams get() = database.subAgentTeamDao()
    private val runs get() = database.subAgentRunDao()
    private val messages get() = database.subAgentMessageDao()
    private val tasks get() = database.subAgentTaskDao()

    override suspend fun findTeamByConversation(conversationId: String) = teams.findByConversation(conversationId)
    override suspend fun findTeamById(teamId: String) = teams.findById(teamId)
    override fun observeTeamByConversation(conversationId: String) = teams.observeByConversation(conversationId)
    override suspend fun insertTeam(team: SubAgentTeamEntity) = teams.insert(team)
    override suspend fun deleteTeam(teamId: String) = teams.delete(teamId)
    override suspend fun listRuns(teamId: String) = runs.listByTeam(teamId)
    override fun observeRuns(teamId: String) = runs.observeByTeam(teamId)
    override suspend fun findRun(runId: String) = runs.findById(runId)
    override fun observeRun(runId: String) = runs.observeById(runId)
    override suspend fun listActiveRuns() = runs.listActive()
    override suspend fun insertRun(run: SubAgentRunEntity) = runs.insert(run)
    override suspend fun updateRun(run: SubAgentRunEntity) = runs.update(run)
    override fun observeMessages(teamId: String) = messages.observeByTeam(teamId)
    override suspend fun listMessages(teamId: String) = messages.listByTeam(teamId)
    override suspend fun insertMessage(message: SubAgentMessageEntity) = messages.insert(message)
    override suspend fun markMessageRead(messageId: String) = messages.markRead(messageId = messageId)
    override suspend fun listTasks(teamId: String) = tasks.listActiveByTeam(teamId)
    override fun observeTasks(teamId: String) = tasks.observeByTeam(teamId)
    override suspend fun findTask(taskId: String) = tasks.findById(taskId)
    override suspend fun insertTask(task: SubAgentTaskEntity) = tasks.insert(task)
    override suspend fun updateTaskCas(previous: SubAgentTaskEntity, next: SubAgentTaskEntity): Boolean = tasks.updateCas(
        taskId = previous.id,
        expectedRevision = previous.revision,
        nextRevision = next.revision,
        subject = next.subject,
        description = next.description,
        status = next.status,
        ownerRunId = next.ownerRunId,
        ownerName = next.ownerName,
        blockedByJson = next.blockedByJson,
        writeScopesJson = next.writeScopesJson,
        resultSummary = next.resultSummary,
        errorMessage = next.errorMessage,
        updatedAt = next.updatedAt,
        completedAt = next.completedAt,
    ) == 1
}

internal val subAgentJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

internal fun decodeSubAgentMessageContent(contentJson: String): String =
    runCatching { subAgentJson.parseToJsonElement(contentJson).jsonPrimitive.contentOrNull }
        .getOrNull()
        ?: contentJson.trim('"')
