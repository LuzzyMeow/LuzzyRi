package me.rerere.rikkahub.data.subagents

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(
    tableName = "subagent_team",
    indices = [Index(value = ["conversation_id"], unique = true)],
)
data class SubAgentTeamEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    @ColumnInfo(name = "assistant_id") val assistantId: String,
    val enabled: Boolean = true,
    val status: String = TeamStatus.ACTIVE,
    @ColumnInfo(name = "max_concurrent_runs") val maxConcurrentRuns: Int = 2,
    @ColumnInfo(name = "max_total_runs") val maxTotalRuns: Int = 8,
    @ColumnInfo(name = "max_depth") val maxDepth: Int = 1,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    val revision: Long = 0,
)

@Serializable
@Entity(
    tableName = "subagent_run",
    foreignKeys = [ForeignKey(entity = SubAgentTeamEntity::class, parentColumns = ["id"], childColumns = ["team_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("team_id"), Index("parent_run_id"), Index("status"), Index("created_at")],
)
data class SubAgentRunEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "team_id") val teamId: String,
    @ColumnInfo(name = "parent_run_id") val parentRunId: String? = null,
    val name: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    val role: String? = null,
    @ColumnInfo(name = "context_mode") val contextMode: String,
    @ColumnInfo(name = "model_id") val modelId: String? = null,
    @ColumnInfo(name = "provider_id") val providerId: String? = null,
    @ColumnInfo(name = "reasoning_effort") val reasoningEffort: String? = null,
    @ColumnInfo(name = "task_description") val taskDescription: String? = null,
    @ColumnInfo(name = "agent_type") val agentType: String? = null,
    @ColumnInfo(name = "workspace_cwd") val workspaceCwd: String? = null,
    val depth: Int = 0,
    val status: String = RunStatus.QUEUED,
    val prompt: String,
    @ColumnInfo(name = "result_text") val resultText: String? = null,
    val diagnostic: String? = null,
    @ColumnInfo(name = "stop_reason") val stopReason: String? = null,
    @ColumnInfo(name = "error_code") val errorCode: String? = null,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "max_steps") val maxSteps: Int = 64,
    @ColumnInfo(name = "timeout_ms") val timeoutMs: Long = 10 * 60 * 1000L,
    @ColumnInfo(name = "token_budget") val tokenBudget: Long? = null,
    @ColumnInfo(name = "used_tokens") val usedTokens: Long? = null,
    @ColumnInfo(name = "started_at") val startedAt: Long? = null,
    @ColumnInfo(name = "finished_at") val finishedAt: Long? = null,
    @ColumnInfo(name = "cancel_requested_at") val cancelRequestedAt: Long? = null,
    @ColumnInfo(name = "completed_context_json") val completedContextJson: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    val revision: Long = 0,
)

@Serializable
@Entity(
    tableName = "subagent_message",
    foreignKeys = [ForeignKey(entity = SubAgentTeamEntity::class, parentColumns = ["id"], childColumns = ["team_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("team_id", "created_at"), Index("target_run_id", "status")],
)
data class SubAgentMessageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "team_id") val teamId: String,
    @ColumnInfo(name = "sender_run_id") val senderRunId: String,
    @ColumnInfo(name = "target_run_id") val targetRunId: String? = null,
    val channel: String,
    @ColumnInfo(name = "reply_to_id") val replyToId: String? = null,
    @ColumnInfo(name = "content_json") val contentJson: String,
    val status: String = MessageStatus.QUEUED,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "delivered_at") val deliveredAt: Long? = null,
    @ColumnInfo(name = "read_at") val readAt: Long? = null,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
)

@Serializable
@Entity(
    tableName = "subagent_task",
    foreignKeys = [ForeignKey(entity = SubAgentTeamEntity::class, parentColumns = ["id"], childColumns = ["team_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("team_id", "status"), Index("owner_run_id"), Index("created_at")],
)
data class SubAgentTaskEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "team_id") val teamId: String,
    val revision: Long = 1,
    val subject: String,
    val description: String,
    val status: String = TaskStatus.PENDING,
    @ColumnInfo(name = "owner_run_id") val ownerRunId: String? = null,
    @ColumnInfo(name = "owner_name") val ownerName: String? = null,
    @ColumnInfo(name = "blocked_by_json") val blockedByJson: String = "[]",
    @ColumnInfo(name = "write_scopes_json") val writeScopesJson: String = "[]",
    @ColumnInfo(name = "result_summary") val resultSummary: String? = null,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "created_by_run_id") val createdByRunId: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
)

object TeamStatus { const val ACTIVE = "active"; const val PAUSED = "paused" }

object RunStatus {
    const val QUEUED = "queued"
    const val PROVISIONING = "provisioning"
    const val RUNNING = "running"
    const val WAITING = "waiting"
    const val COMPLETED = "completed"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"
    const val TIMED_OUT = "timed_out"
    const val INTERRUPTED = "interrupted"
    fun terminal(value: String) = value in setOf(COMPLETED, FAILED, CANCELLED, TIMED_OUT, INTERRUPTED)
}

object MessageChannel { const val DIRECT = "direct"; const val BROADCAST = "broadcast"; const val COMPLETION = "completion"; const val SYSTEM = "system" }
object MessageStatus { const val QUEUED = "queued"; const val DELIVERED = "delivered"; const val READ = "read"; const val FAILED = "failed" }
object TaskStatus { const val PENDING = "pending"; const val IN_PROGRESS = "in_progress"; const val COMPLETED = "completed"; const val DELETED = "deleted" }

@Serializable
data class SubAgentTaskView(
    val task: SubAgentTaskEntity,
    val blockedBy: List<String>,
    val writeScopes: List<String>,
    val ready: Boolean,
    val writeScopeWarnings: List<String>,
)

@Serializable
data class SubAgentAgentView(
    val id: String,
    val name: String,
    val displayName: String,
    val role: String?,
    val status: String,
    val depth: Int,
    val errorMessage: String?,
    val description: String? = null,
    val providerId: String? = null,
    val modelId: String? = null,
)

@Serializable
data class SubAgentMessageView(
    val id: String,
    val teamId: String,
    val senderRunId: String,
    val senderName: String,
    val targetRunId: String?,
    val channel: String,
    val content: String,
    val status: String,
    val createdAt: Long,
    val readAt: Long?,
)

@Serializable
data class SubAgentInboxWaitResult(
    val timedOut: Boolean,
    val messages: List<SubAgentMessageView>,
)
