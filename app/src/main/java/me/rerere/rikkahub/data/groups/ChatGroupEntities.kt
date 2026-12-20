package me.rerere.rikkahub.data.groups

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 群聊运行状态（持久化 cursor 以支持进程恢复与“继续”）。
 *
 * 群聊成员、共享提示词、工具/模型/工作区等配置保存在 Settings.assistants 的 `isGroup=true` 记录中，
 * 与角色同级；成员发言消息保存在会话节点中并带作者快照。本表只存运行态。
 */
@Entity(
    tableName = "group_chat_run",
    indices = [
        Index(value = ["conversation_id"]),
        Index(value = ["status"]),
    ],
)
data class GroupChatRunEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    @ColumnInfo(name = "group_id") val groupId: String,
    @ColumnInfo(name = "user_node_id") val userNodeId: String,
    val status: String,
    @ColumnInfo(name = "speaking_mode") val speakingMode: String,
    @ColumnInfo(name = "speaker_sequence_json") val speakerSequenceJson: String,
    val cursor: Int = 0,
    @ColumnInfo(name = "round_index") val roundIndex: Int = 0,
    @ColumnInfo(name = "speaker_index") val speakerIndex: Int = 0,
    @ColumnInfo(name = "guard_count") val guardCount: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

object GroupRunStatus {
    const val RUNNING = "running"
    const val CANCELLED = "cancelled"
    const val COMPLETED = "completed"
    const val FAILED = "failed"
}
