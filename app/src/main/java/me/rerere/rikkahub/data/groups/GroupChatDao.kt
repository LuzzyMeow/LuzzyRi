package me.rerere.rikkahub.data.groups

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface GroupChatRunDao {
    @Query("SELECT * FROM group_chat_run WHERE conversation_id = :conversationId ORDER BY created_at DESC LIMIT 1")
    fun observeLatest(conversationId: String): Flow<GroupChatRunEntity?>

    @Query("SELECT * FROM group_chat_run WHERE conversation_id = :conversationId AND status = 'running' ORDER BY created_at DESC LIMIT 1")
    suspend fun findRunning(conversationId: String): GroupChatRunEntity?

    @Query("SELECT * FROM group_chat_run WHERE conversation_id = :conversationId ORDER BY created_at DESC LIMIT 1")
    suspend fun findLatest(conversationId: String): GroupChatRunEntity?

    @Query("SELECT * FROM group_chat_run WHERE id = :runId LIMIT 1")
    suspend fun findById(runId: String): GroupChatRunEntity?

    @Query("UPDATE group_chat_run SET cursor = :cursor, round_index = :roundIndex, speaker_index = :speakerIndex, guard_count = :guardCount, status = :status, last_error = :error, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateProgress(
        id: String,
        cursor: Int,
        roundIndex: Int,
        speakerIndex: Int,
        guardCount: Int,
        status: String,
        error: String?,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("SELECT * FROM group_chat_run WHERE status = 'running'")
    suspend fun listRunning(): List<GroupChatRunEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(run: GroupChatRunEntity)

    @Query("UPDATE group_chat_run SET status = :status, last_error = :error, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, error: String?, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE group_chat_run SET cursor = :cursor, status = :status, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateRegeneration(id: String, cursor: Int, status: String, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM group_chat_run WHERE conversation_id = :conversationId")
    suspend fun deleteByConversation(conversationId: String)
}
