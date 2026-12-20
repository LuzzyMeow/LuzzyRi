package me.rerere.rikkahub.data.subagents

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SubAgentTeamDao {
    @Query("SELECT * FROM subagent_team WHERE conversation_id = :conversationId LIMIT 1") suspend fun findByConversation(conversationId: String): SubAgentTeamEntity?
    @Query("SELECT * FROM subagent_team WHERE id = :teamId LIMIT 1") suspend fun findById(teamId: String): SubAgentTeamEntity?
    @Query("SELECT * FROM subagent_team WHERE conversation_id = :conversationId LIMIT 1") fun observeByConversation(conversationId: String): Flow<SubAgentTeamEntity?>
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(team: SubAgentTeamEntity)
    @Update suspend fun update(team: SubAgentTeamEntity)
    @Query("DELETE FROM subagent_team WHERE id = :teamId") suspend fun delete(teamId: String)
}

@Dao
interface SubAgentRunDao {
    @Query("SELECT * FROM subagent_run WHERE team_id = :teamId ORDER BY created_at ASC") fun observeByTeam(teamId: String): Flow<List<SubAgentRunEntity>>
    @Query("SELECT * FROM subagent_run WHERE team_id = :teamId ORDER BY created_at ASC") suspend fun listByTeam(teamId: String): List<SubAgentRunEntity>
    @Query("SELECT * FROM subagent_run WHERE id = :runId LIMIT 1") suspend fun findById(runId: String): SubAgentRunEntity?
    @Query("SELECT * FROM subagent_run WHERE id = :runId LIMIT 1") fun observeById(runId: String): Flow<SubAgentRunEntity?>
    @Query("SELECT * FROM subagent_run WHERE status IN ('queued', 'provisioning', 'running', 'waiting')") suspend fun listActive(): List<SubAgentRunEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(run: SubAgentRunEntity)
    @Update suspend fun update(run: SubAgentRunEntity)
}

@Dao
interface SubAgentMessageDao {
    @Query("SELECT * FROM subagent_message WHERE team_id = :teamId ORDER BY created_at ASC") fun observeByTeam(teamId: String): Flow<List<SubAgentMessageEntity>>
    @Query("SELECT * FROM subagent_message WHERE team_id = :teamId ORDER BY created_at ASC") suspend fun listByTeam(teamId: String): List<SubAgentMessageEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(message: SubAgentMessageEntity)
    @Query("UPDATE subagent_message SET status = :status, delivered_at = :deliveredAt WHERE id = :messageId") suspend fun markDelivered(messageId: String, status: String = MessageStatus.DELIVERED, deliveredAt: Long = System.currentTimeMillis())
    @Query("UPDATE subagent_message SET status = :status, read_at = :readAt WHERE id = :messageId") suspend fun markRead(messageId: String, status: String = MessageStatus.READ, readAt: Long = System.currentTimeMillis())
}

@Dao
interface SubAgentTaskDao {
    @Query("SELECT * FROM subagent_task WHERE team_id = :teamId ORDER BY created_at ASC") fun observeByTeam(teamId: String): Flow<List<SubAgentTaskEntity>>
    @Query("SELECT * FROM subagent_task WHERE team_id = :teamId AND status != 'deleted' ORDER BY created_at ASC") suspend fun listActiveByTeam(teamId: String): List<SubAgentTaskEntity>
    @Query("SELECT * FROM subagent_task WHERE id = :taskId LIMIT 1") suspend fun findById(taskId: String): SubAgentTaskEntity?
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(task: SubAgentTaskEntity)
    @Query("UPDATE subagent_task SET revision = :nextRevision, subject = :subject, description = :description, status = :status, owner_run_id = :ownerRunId, owner_name = :ownerName, blocked_by_json = :blockedByJson, write_scopes_json = :writeScopesJson, result_summary = :resultSummary, error_message = :errorMessage, updated_at = :updatedAt, completed_at = :completedAt WHERE id = :taskId AND revision = :expectedRevision")
    suspend fun updateCas(taskId: String, expectedRevision: Long, nextRevision: Long, subject: String, description: String, status: String, ownerRunId: String?, ownerName: String?, blockedByJson: String, writeScopesJson: String, resultSummary: String?, errorMessage: String?, updatedAt: Long, completedAt: Long?): Int
}
