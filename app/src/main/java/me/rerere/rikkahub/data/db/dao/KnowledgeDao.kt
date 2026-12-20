package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseAssistantEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseGroupEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeChunkEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeEmbeddingEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeEmbeddingRow
import me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeNoteEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeUrlSnapshotEntity

/*
 * 知识库 DAO（P1）。按聚合拆成多个接口，每个接口只做数据访问，不做业务判断；
 * 「删除旧代次 + 切换 generation」这类需要原子性的组合操作放在
 * `KnowledgeRepository` 里用一次事务完成。
 *
 * FTS 预留（P2 接入点）：`knowledge_chunk_fts`（FTS5 虚表）与 `knowledge_chunk_fts_rowid`
 * （rowid 映射表）在 P1 **不建**。P2 接入时按 `docs/knowledge-base-design.md` §3.2 的建表语句，
 * 在 `AppDatabaseFactory.onOpen` 里照 `createMessageFtsTables` 的模式创建；写入/删除
 * 由本文件新增的 DAO 方法配合 `MessageFtsManager` 的顺序执行（先查 rowid 映射，再删虚表行，
 * 最后删映射行）。P1 的检索只走向量，不需要虚表。
 */

@Dao
interface KnowledgeBaseGroupDao {
    @Query("SELECT * FROM knowledge_base_group ORDER BY sort_order ASC, created_at ASC")
    fun listFlow(): Flow<List<KnowledgeBaseGroupEntity>>

    @Query("SELECT * FROM knowledge_base_group WHERE id = :id")
    suspend fun getById(id: String): KnowledgeBaseGroupEntity?

    @Query("SELECT COALESCE(MAX(sort_order), -1) FROM knowledge_base_group")
    suspend fun maxSortOrder(): Int

    @Upsert
    suspend fun upsert(group: KnowledgeBaseGroupEntity)

    @Query("UPDATE knowledge_base_group SET name = :name, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateName(id: String, name: String, updatedAt: Long)

    @Query("UPDATE knowledge_base_group SET sort_order = :sortOrder, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateSortOrder(id: String, sortOrder: Int, updatedAt: Long)

    /** 删除分组。库不删：`knowledge_base.group_id` 由外键 ON DELETE SET NULL 置空。 */
    @Query("DELETE FROM knowledge_base_group WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface KnowledgeBaseDao {
    /** `item_count` 是冗余列，随 `SELECT *` 一起带出，列表页不用再聚合。 */
    @Query("SELECT * FROM knowledge_base ORDER BY updated_at DESC")
    fun listFlow(): Flow<List<KnowledgeBaseEntity>>

    @Query("SELECT * FROM knowledge_base WHERE group_id = :groupId ORDER BY updated_at DESC")
    fun listFlowByGroup(groupId: String): Flow<List<KnowledgeBaseEntity>>

    @Query("SELECT * FROM knowledge_base WHERE id = :id")
    suspend fun getById(id: String): KnowledgeBaseEntity?

    @Upsert
    suspend fun upsert(base: KnowledgeBaseEntity)

    @Query("UPDATE knowledge_base SET name = :name, updated_at = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, name: String, updatedAt: Long)

    @Query("UPDATE knowledge_base SET group_id = :groupId, updated_at = :updatedAt WHERE id = :id")
    suspend fun move(id: String, groupId: String?, updatedAt: Long)

    @Query("""
        UPDATE knowledge_base SET chunk_size = :chunkSize, chunk_overlap = :chunkOverlap,
            chunk_strategy = :chunkStrategy, chunk_separator = :chunkSeparator, top_k = :topK,
            threshold = :threshold, hybrid_search = :hybridSearch, updated_at = :updatedAt
        WHERE id = :id
    """)
    suspend fun updateRagSettings(
        id: String, chunkSize: Int, chunkOverlap: Int, chunkStrategy: String,
        chunkSeparator: String, topK: Int, threshold: Float, hybridSearch: Boolean, updatedAt: Long,
    ): Int

    @Query("""
        UPDATE knowledge_base SET embedding_model_id = :modelId, embedding_provider_id = :providerId,
            dimensions = :dimensions WHERE id = :id
    """)
    suspend fun updateEmbeddingBinding(id: String, modelId: String, providerId: String, dimensions: Int)

    @Query("""
        SELECT EXISTS(SELECT 1 FROM knowledge_chunk c JOIN knowledge_embedding e ON e.chunk_id = c.id
        WHERE c.base_id = :baseId AND c.generation = :generation
          AND (e.model_id != :modelId OR e.dimensions != :dimensions))
    """)
    suspend fun hasIncompatibleStagedEmbeddings(baseId: String, generation: Int, modelId: String, dimensions: Int): Boolean

    @Upsert
    suspend fun writeIndexRun(run: KnowledgeIndexRunEntity)

    @Transaction
    suspend fun finishIndex(
        run: KnowledgeIndexRunEntity, itemId: String?, modelId: String, providerId: String, dimensions: Int,
    ) {
        val now = checkNotNull(run.finishedAt)
        val base = checkNotNull(getById(run.baseId))
        check(run.generation == base.generation + 1) { "索引代次已变更" }
        if (itemId == null) switchGeneration(run.baseId, run.generation, now)
        else switchItemGeneration(run.baseId, itemId, run.generation, now)
        updateEmbeddingBinding(run.baseId, modelId, providerId, dimensions)
        updateStatus(run.baseId, KnowledgeBaseEntity.STATUS_IDLE, now)
        writeIndexRun(run)
    }

    @Query("UPDATE knowledge_base SET status = :status, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, updatedAt: Long)

    @Query("UPDATE knowledge_base SET item_count = :itemCount, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateItemCount(id: String, itemCount: Int, updatedAt: Long)

    @Query("UPDATE knowledge_base SET generation = :generation, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateGeneration(id: String, generation: Int, updatedAt: Long)

    @Query("DELETE FROM knowledge_base WHERE id = :id")
    suspend fun delete(id: String)

    /**
     * 提交新代次：切换 `knowledge_base.generation` 并删除其它代次的 chunk（向量随外键 CASCADE 一起删）。
     *
     * 必须在**同一个事务**里完成，否则中途失败会留下「已切换但旧代次还在」或「旧代次已删但未切换」的坏状态。
     * 用 `@Transaction` 的默认实现方法而不是 `RoomDatabase.withTransaction`，这样组合逻辑留在数据层，
     * Repository 与单测都不需要持有真实的 `RoomDatabase` 实例。
     */
    @Transaction
    suspend fun switchGeneration(baseId: String, generation: Int, updatedAt: Long) {
        deleteStaleChunks(baseId, generation)
        updateGeneration(baseId, generation, updatedAt)
    }

    @Query("DELETE FROM knowledge_chunk WHERE base_id = :baseId AND generation != :generation")
    suspend fun deleteStaleChunks(baseId: String, generation: Int)

    /** Atomically replace one item's active chunks while retaining the rest of the library generation. */
    @Transaction
    suspend fun switchItemGeneration(baseId: String, itemId: String, generation: Int, updatedAt: Long) {
        val activeGeneration = getById(baseId)?.generation ?: return
        check(getChunkCountForItemGeneration(itemId, generation) > 0) { "条目的暂存索引不存在" }
        deleteItemChunksExceptGeneration(itemId, generation)
        moveItemChunksToGeneration(itemId, generation, activeGeneration)
        markItemIndexed(itemId, activeGeneration, updatedAt)
        updateStatus(baseId, KnowledgeBaseEntity.STATUS_IDLE, updatedAt)
    }

    @Query("DELETE FROM knowledge_chunk WHERE item_id = :itemId AND generation != :generation")
    suspend fun deleteItemChunksExceptGeneration(itemId: String, generation: Int)

    @Query("SELECT COUNT(*) FROM knowledge_chunk WHERE item_id = :itemId AND generation = :generation")
    suspend fun getChunkCountForItemGeneration(itemId: String, generation: Int): Int

    @Query("DELETE FROM knowledge_chunk WHERE item_id = :itemId")
    suspend fun deleteChunksForItem(itemId: String)

    @Query("DELETE FROM knowledge_item WHERE id = :itemId")
    suspend fun deleteItem(itemId: String)

    @Query("UPDATE knowledge_chunk SET generation = :activeGeneration WHERE item_id = :itemId AND generation = :generation")
    suspend fun moveItemChunksToGeneration(itemId: String, generation: Int, activeGeneration: Int)

    @Query("UPDATE knowledge_item SET status = 'completed', indexed_generation = :activeGeneration, updated_at = :updatedAt WHERE id = :itemId")
    suspend fun markItemIndexed(itemId: String, activeGeneration: Int, updatedAt: Long)
}

@Dao
interface KnowledgeItemDao {
    @Query("SELECT * FROM knowledge_item WHERE base_id = :baseId AND parent_id IS NULL ORDER BY sort_order ASC, created_at ASC")
    fun listRootFlow(baseId: String): Flow<List<KnowledgeItemEntity>>

    @Query("SELECT * FROM knowledge_item WHERE base_id = :baseId AND parent_id = :parentId ORDER BY sort_order ASC, created_at ASC")
    fun listChildFlow(baseId: String, parentId: String): Flow<List<KnowledgeItemEntity>>

    @Query("SELECT * FROM knowledge_item WHERE base_id = :baseId ORDER BY sort_order ASC, created_at ASC")
    fun listByBaseFlow(baseId: String): Flow<List<KnowledgeItemEntity>>

    /** 一次性取整库条目，供知识库工具（`kb_list` / `kb_read`）用，不走 Flow。 */
    @Query("SELECT * FROM knowledge_item WHERE base_id = :baseId ORDER BY sort_order ASC, created_at ASC")
    suspend fun listByBase(baseId: String): List<KnowledgeItemEntity>

    @Query("SELECT * FROM knowledge_item WHERE id = :id")
    suspend fun getById(id: String): KnowledgeItemEntity?

    @Query("SELECT * FROM knowledge_item WHERE base_id = :baseId AND status IN (:statuses)")
    suspend fun listByStatus(baseId: String, statuses: List<String>): List<KnowledgeItemEntity>

    /** 同库去重：同一 `content_hash` 视为同一份内容。 */
    @Query("SELECT * FROM knowledge_item WHERE base_id = :baseId AND content_hash = :contentHash LIMIT 1")
    suspend fun findByContentHash(baseId: String, contentHash: String): KnowledgeItemEntity?

    @Query("SELECT COUNT(*) FROM knowledge_item WHERE base_id = :baseId")
    suspend fun countByBase(baseId: String): Int

    @Upsert
    suspend fun upsert(item: KnowledgeItemEntity)

    @Upsert
    suspend fun upsertNoteEntity(note: KnowledgeNoteEntity)

    @Transaction
    suspend fun upsertNoteBundle(item: KnowledgeItemEntity, note: KnowledgeNoteEntity) {
        upsert(item)
        upsertNoteEntity(note)
    }

    @Upsert
    suspend fun upsertAll(items: List<KnowledgeItemEntity>)

    @Query("UPDATE knowledge_item SET status = :status, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, updatedAt: Long)

    @Query(
        """
        UPDATE knowledge_item SET status = :status,
            chunk_count = :chunkCount,
            indexed_generation = :indexedGeneration,
            error_code = :errorCode,
            error_message = :errorMessage,
            updated_at = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun updateProgress(
        id: String,
        status: String,
        chunkCount: Int,
        indexedGeneration: Int,
        errorCode: String?,
        errorMessage: String?,
        updatedAt: Long,
    )

    @Query("DELETE FROM knowledge_item WHERE id = :id")
    suspend fun delete(id: String)

    @Query("""
        DELETE FROM knowledge_item
        WHERE id = :itemId AND base_id = :baseId AND type != :directoryType
          AND EXISTS (SELECT 1 FROM knowledge_base_assistant
                      WHERE base_id = :baseId AND assistant_id = :assistantId)
    """)
    suspend fun deleteBoundItem(itemId: String, baseId: String, assistantId: String, directoryType: String): Int

    @Query("DELETE FROM knowledge_item WHERE id IN (:ids)")
    suspend fun deleteAll(ids: List<String>)

    @Query("DELETE FROM knowledge_item WHERE base_id = :baseId AND parent_id = :parentId")
    suspend fun deleteChildren(baseId: String, parentId: String)

    /**
     * 某库中「本轮代次写过的」条目：`indexed_generation = :generation` 精确命中本轮已完成的条目，
     * 旧代次里已完成的条目 `indexed_generation` 更小，不会被误伤。
     *
     * 用于放弃未提交代次时回滚它们的进度（见 [KnowledgeRepository.discardGeneration]）。
     */
    @Query("SELECT * FROM knowledge_item WHERE base_id = :baseId AND indexed_generation = :generation")
    suspend fun listByIndexedGeneration(baseId: String, generation: Int): List<KnowledgeItemEntity>
}

@Dao
interface KnowledgeNoteDao {
    @Upsert
    suspend fun upsert(note: KnowledgeNoteEntity)

    @Query("SELECT * FROM knowledge_note WHERE item_id = :itemId")
    suspend fun getByItemId(itemId: String): KnowledgeNoteEntity?

    @Query("DELETE FROM knowledge_note WHERE item_id = :itemId")
    suspend fun delete(itemId: String)
}

@Dao
interface KnowledgeUrlSnapshotDao {
    @Upsert
    suspend fun upsert(snapshot: KnowledgeUrlSnapshotEntity)

    @Query("SELECT * FROM knowledge_url_snapshot WHERE item_id = :itemId")
    suspend fun getByItemId(itemId: String): KnowledgeUrlSnapshotEntity?

    @Query("DELETE FROM knowledge_url_snapshot WHERE item_id = :itemId")
    suspend fun delete(itemId: String)
}

@Dao
interface KnowledgeChunkDao {
    @Insert
    suspend fun insertAll(chunks: List<KnowledgeChunkEntity>)

    @Query("SELECT * FROM knowledge_chunk WHERE base_id = :baseId AND generation = :generation ORDER BY item_id ASC, ordinal ASC")
    suspend fun listByBaseGeneration(baseId: String, generation: Int): List<KnowledgeChunkEntity>

    @Query("SELECT * FROM knowledge_chunk WHERE item_id = :itemId ORDER BY ordinal ASC")
    suspend fun listByItem(itemId: String): List<KnowledgeChunkEntity>

    /** 读取某条目**当前代次**的全部分块，`kb_read` 拼回正文用。 */
    @Query("SELECT * FROM knowledge_chunk WHERE item_id = :itemId AND generation = :generation ORDER BY ordinal ASC")
    suspend fun listByItemAndGeneration(itemId: String, generation: Int): List<KnowledgeChunkEntity>

    @Query("SELECT COUNT(*) FROM knowledge_chunk WHERE base_id = :baseId AND generation = :generation")
    suspend fun countByBase(baseId: String, generation: Int): Int

    /**
     * 删某条目在**某一代次**里的分块（向量由外键 CASCADE 一起删掉）。
     *
     * 删除条目自身的分块走 `knowledge_item` 的外键 CASCADE；这里只做「同一代次内重写」，
     * 所以刻意**没有**按 `item_id` 全代次删除的入口：重建时旧代次的 chunk 必须留到
     * `switchGeneration` 提交，按 item 全删会让旧索引残缺（P1-A）。
     */
    @Query("DELETE FROM knowledge_chunk WHERE item_id = :itemId AND generation = :generation")
    suspend fun deleteByItemAndGeneration(itemId: String, generation: Int)

    /** 删除该库某个代次的全部 chunk；向量由外键 CASCADE 一起删掉。 */
    @Query("DELETE FROM knowledge_chunk WHERE base_id = :baseId AND generation = :generation")
    suspend fun deleteByBaseGeneration(baseId: String, generation: Int)

    /** 提交新代次后清理旧代次：保留 `:generation`，其余全删（向量 CASCADE）。 */
    @Query("DELETE FROM knowledge_chunk WHERE base_id = :baseId AND generation != :generation")
    suspend fun deleteByBaseExceptGeneration(baseId: String, generation: Int)

    @Query("DELETE FROM knowledge_chunk WHERE base_id = :baseId")
    suspend fun deleteByBase(baseId: String)
}

@Dao
interface KnowledgeEmbeddingDao {
    @Insert
    suspend fun insertAll(embeddings: List<KnowledgeEmbeddingEntity>)

    /** 召回用：一次 JOIN 把分块正文带出来，避免逐条再查 chunk。 */
    @Query(
        """
        SELECT e.chunk_id AS chunk_id,
            e.model_id AS model_id,
            e.dimensions AS dimensions,
            e.vector_q AS vector_q,
            e.scale AS scale,
            e.content_hash AS content_hash,
            e.updated_at AS updated_at,
            c.text AS text,
            c.item_id AS item_id,
            c.base_id AS base_id,
            c.ordinal AS ordinal,
            c.heading AS heading
        FROM knowledge_embedding e
        INNER JOIN knowledge_chunk c ON c.id = e.chunk_id
        WHERE c.base_id = :baseId AND c.generation = :generation AND e.model_id = :modelId
        ORDER BY c.item_id ASC, c.ordinal ASC
        """
    )
    suspend fun listByBase(baseId: String, generation: Int, modelId: String): List<KnowledgeEmbeddingRow>

    @Query("SELECT COUNT(*) FROM knowledge_embedding WHERE chunk_id IN (SELECT id FROM knowledge_chunk WHERE base_id = :baseId AND generation = :generation)")
    suspend fun countByBase(baseId: String, generation: Int): Int

    @Query("DELETE FROM knowledge_embedding WHERE chunk_id IN (:chunkIds)")
    suspend fun deleteByChunkIds(chunkIds: List<String>)

    @Query("DELETE FROM knowledge_embedding WHERE chunk_id IN (SELECT id FROM knowledge_chunk WHERE base_id = :baseId AND generation = :generation)")
    suspend fun deleteByBaseGeneration(baseId: String, generation: Int)
}

@Dao
interface KnowledgeIndexRunDao {
    @Upsert
    suspend fun upsert(run: KnowledgeIndexRunEntity)

    /** 该库当前未结束的任务（`finished_at IS NULL`），用于进程重启后续跑。 */
    @Query("SELECT * FROM knowledge_index_run WHERE base_id = :baseId AND finished_at IS NULL ORDER BY started_at DESC LIMIT 1")
    suspend fun getActiveByBase(baseId: String): KnowledgeIndexRunEntity?

    @Query("SELECT * FROM knowledge_index_run WHERE base_id = :baseId ORDER BY started_at DESC")
    suspend fun listByBase(baseId: String): List<KnowledgeIndexRunEntity>

    @Query("DELETE FROM knowledge_index_run WHERE base_id = :baseId")
    suspend fun deleteByBase(baseId: String)
}

/**
 * 知识库 ↔ 角色绑定（多对多）。
 *
 * 工具侧的作用域强制就落在 [listBaseIdsByAssistant] 上：`kb_*` 工具只接受
 * `KnowledgeRepository.accessibleBases(assistantId)` 返回的库，其余一律拒绝。
 */
@Dao
interface KnowledgeBaseAssistantDao {
    /** 该角色可访问的库 id。工具与 UI 过滤共用这一条查询。 */
    @Query("SELECT base_id FROM knowledge_base_assistant WHERE assistant_id = :assistantId")
    suspend fun listBaseIdsByAssistant(assistantId: String): List<String>

    /**
     * 某角色可访问的库。工具的作用域强制只认这一条查询的结果，不再在内存里二次过滤。
     *
     * 走 `knowledge_base_assistant.assistant_id` 索引 JOIN 回主表，排序与列表页一致。
     */
    @Query(
        """
        SELECT b.* FROM knowledge_base b
        INNER JOIN knowledge_base_assistant a ON a.base_id = b.id
        WHERE a.assistant_id = :assistantId
        ORDER BY b.updated_at DESC
        """
    )
    suspend fun listBasesByAssistant(assistantId: String): List<KnowledgeBaseEntity>

    @Query("SELECT assistant_id FROM knowledge_base_assistant WHERE base_id = :baseId ORDER BY created_at ASC")
    suspend fun listAssistantIdsByBase(baseId: String): List<String>

    @Query("SELECT * FROM knowledge_base_assistant ORDER BY created_at ASC")
    fun listAllFlow(): Flow<List<KnowledgeBaseAssistantEntity>>

    @Upsert
    suspend fun upsertAll(bindings: List<KnowledgeBaseAssistantEntity>)

    @Query("DELETE FROM knowledge_base_assistant WHERE base_id = :baseId AND assistant_id = :assistantId")
    suspend fun delete(baseId: String, assistantId: String)

    @Query("DELETE FROM knowledge_base_assistant WHERE base_id = :baseId")
    suspend fun deleteByBase(baseId: String)

    /** 角色被删除后清理孤儿绑定；[assistantIds] 是当前仍然存在的角色。 */
    @Query("DELETE FROM knowledge_base_assistant WHERE assistant_id NOT IN (:assistantIds)")
    suspend fun deleteNotInAssistants(assistantIds: List<String>)

    /** 启动迁移用的一次性快照，避免 Flow 首值等待。 */
    @Query("SELECT * FROM knowledge_base_assistant ORDER BY created_at ASC")
    suspend fun listAll(): List<KnowledgeBaseAssistantEntity>

    /** 旧绑定已迁入角色 lorebookIds 后清空，防止后续解绑被启动迁移重新写回。 */
    @Query("DELETE FROM knowledge_base_assistant")
    suspend fun clearAll()
}
