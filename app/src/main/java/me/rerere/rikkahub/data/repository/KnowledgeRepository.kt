package me.rerere.rikkahub.data.repository

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseDao
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseAssistantDao
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseGroupDao
import me.rerere.rikkahub.data.db.dao.KnowledgeChunkDao
import me.rerere.rikkahub.data.db.dao.KnowledgeEmbeddingDao
import me.rerere.rikkahub.data.db.dao.KnowledgeIndexRunDao
import me.rerere.rikkahub.data.db.dao.KnowledgeItemDao
import me.rerere.rikkahub.data.db.dao.KnowledgeNoteDao
import me.rerere.rikkahub.data.db.dao.KnowledgeUrlSnapshotDao
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseAssistantEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseGroupEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeChunkEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeEmbeddingEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeNoteEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeUrlSnapshotEntity
import java.io.File
import kotlin.uuid.Uuid

/**
 * 知识库的库、条目、正文、分块与向量的读写入口。
 *
 * 数据层与磁盘的边界：数据库是唯一事实来源，`files/knowledge/<baseId>/<itemId>/` 只放原始文件与快照。
 * 删除时**数据库优先**——磁盘删除失败只记日志，不能让数据库删除跟着失败（否则会出现「库已经没了但记录还在」）。
 *
 * 与普通模式记忆的边界：不读写 `memory_embeddings`、`memory_fact_sources` 等任何记忆表。
 */
class KnowledgeRepository(
    /**
     * `context.filesDir`。这里收 `File` 而不是 `Context`，是为了让 JVM 单测能直接指到临时目录，
     * 不必依赖 Robolectric；生产侧用下面接收 `Context` 的次构造函数，路径仍然从 `filesDir` 取，没有硬编码。
     */
    private val filesRoot: File,
    private val groupDao: KnowledgeBaseGroupDao,
    private val baseDao: KnowledgeBaseDao,
    private val bindingDao: KnowledgeBaseAssistantDao,
    private val itemDao: KnowledgeItemDao,
    private val noteDao: KnowledgeNoteDao,
    private val urlSnapshotDao: KnowledgeUrlSnapshotDao,
    private val chunkDao: KnowledgeChunkDao,
    private val embeddingDao: KnowledgeEmbeddingDao,
    private val indexRunDao: KnowledgeIndexRunDao,
) {
    constructor(
        context: Context,
        groupDao: KnowledgeBaseGroupDao,
        baseDao: KnowledgeBaseDao,
        bindingDao: KnowledgeBaseAssistantDao,
        itemDao: KnowledgeItemDao,
        noteDao: KnowledgeNoteDao,
        urlSnapshotDao: KnowledgeUrlSnapshotDao,
        chunkDao: KnowledgeChunkDao,
        embeddingDao: KnowledgeEmbeddingDao,
        indexRunDao: KnowledgeIndexRunDao,
    ) : this(
        filesRoot = context.filesDir,
        groupDao = groupDao,
        baseDao = baseDao,
        bindingDao = bindingDao,
        itemDao = itemDao,
        noteDao = noteDao,
        urlSnapshotDao = urlSnapshotDao,
        chunkDao = chunkDao,
        embeddingDao = embeddingDao,
        indexRunDao = indexRunDao,
    )

    companion object {
        private const val TAG = "KnowledgeRepository"

        /** 知识库私有目录，相对于 `filesDir`。 */
        private const val KNOWLEDGE_DIR = "knowledge"
    }

    // ---- 磁盘路径 ----

    fun baseDir(baseId: String): File = File(File(filesRoot, KNOWLEDGE_DIR), baseId)

    fun itemDir(baseId: String, itemId: String): File = File(baseDir(baseId), itemId)

    /** 条目文件的库内相对路径，写进 `knowledge_item.relative_path`。 */
    fun relativeItemPath(baseId: String, itemId: String): String = "$KNOWLEDGE_DIR/$baseId/$itemId"

    fun resolve(relativePath: String): File = File(filesRoot, relativePath)

    // ---- 分组 ----

    fun groupsFlow(): Flow<List<KnowledgeBaseGroupEntity>> = groupDao.listFlow()

    suspend fun createGroup(name: String): String {
        val id = Uuid.random().toString()
        val now = System.currentTimeMillis()
        groupDao.upsert(
            KnowledgeBaseGroupEntity(
                id = id,
                name = name,
                sortOrder = groupDao.maxSortOrder() + 1,
                createdAt = now,
                updatedAt = now,
            )
        )
        return id
    }

    suspend fun renameGroup(id: String, name: String) {
        groupDao.updateName(id, name, System.currentTimeMillis())
    }

    /** 删除分组。库不删，`knowledge_base.group_id` 由外键 SET NULL 置空。 */
    suspend fun deleteGroup(id: String) {
        groupDao.delete(id)
    }

    suspend fun updateGroupSortOrder(id: String, sortOrder: Int) {
        groupDao.updateSortOrder(id, sortOrder, System.currentTimeMillis())
    }

    // ---- 库 ----

    fun basesFlow(): Flow<List<KnowledgeBaseEntity>> = baseDao.listFlow()

    suspend fun getBase(id: String): KnowledgeBaseEntity? = baseDao.getById(id)

    suspend fun createBase(name: String, groupId: String?): String {
        val id = Uuid.random().toString()
        val now = System.currentTimeMillis()
        baseDao.upsert(
            KnowledgeBaseEntity(
                id = id,
                name = name,
                groupId = groupId,
                createdAt = now,
                updatedAt = now,
            )
        )
        return id
    }

    suspend fun renameBase(id: String, name: String) {
        baseDao.rename(id, name, System.currentTimeMillis())
    }

    suspend fun moveBase(id: String, groupId: String?) {
        baseDao.move(id, groupId, System.currentTimeMillis())
    }

    suspend fun updateRagSettings(base: KnowledgeBaseEntity) {
        check(baseDao.updateRagSettings(
            base.id, base.chunkSize, base.chunkOverlap, base.chunkStrategy, base.chunkSeparator,
            base.topK, base.threshold, base.hybridSearch, System.currentTimeMillis(),
        ) == 1) { "知识库已删除" }
    }

    suspend fun updateEmbeddingBinding(id: String, modelId: String, providerId: String, dimensions: Int) {
        baseDao.updateEmbeddingBinding(id, modelId, providerId, dimensions)
    }

    suspend fun finishIndex(run: KnowledgeIndexRunEntity, itemId: String?, modelId: String, providerId: String, dimensions: Int) {
        baseDao.finishIndex(run, itemId, modelId, providerId, dimensions)
    }

    suspend fun hasIncompatibleStagedEmbeddings(baseId: String, generation: Int, modelId: String, dimensions: Int): Boolean =
        baseDao.hasIncompatibleStagedEmbeddings(baseId, generation, modelId, dimensions)

    suspend fun updateBaseStatus(id: String, status: String) {
        baseDao.updateStatus(id, status, System.currentTimeMillis())
    }

    /** 删除库：先删数据库（条目/分块/向量/任务/角色绑定全部 CASCADE），再清 `files/knowledge/<baseId>/`。 */
    suspend fun deleteBase(id: String) {
        baseDao.delete(id)
        deleteDirQuietly(baseDir(id))
    }

    /** 世界书删除联动：知识库 id 直接取 lorebook.id.toString()。 */
    suspend fun deleteBaseForLorebook(lorebookId: String) {
        deleteBase(lorebookId)
    }

    /** 一次性读取全部知识库（启动迁移 / 世界书知识分区 inspector 用）。 */
    suspend fun listBasesOnce(): List<KnowledgeBaseEntity> = baseDao.listFlow().first()

    /**
     * 确保世界书对应的 knowledge_base 存在；已存在时仅同步基础元数据，不改变条目与索引。
     */
    suspend fun ensureBaseForLorebook(
        baseId: String,
        name: String,
        embeddingModelId: String? = null,
        embeddingProviderId: String? = null,
        topK: Int = KnowledgeBaseEntity.DEFAULT_TOP_K,
        threshold: Float = 0f,
    ): KnowledgeBaseEntity {
        val existing = baseDao.getById(baseId)
        if (existing != null) {
            if (existing.name != name || existing.topK != topK || existing.threshold != threshold) {
                if (existing.name != name) baseDao.rename(baseId, name, System.currentTimeMillis())
                if (existing.topK != topK || existing.threshold != threshold) {
                    baseDao.updateRagSettings(
                        id = baseId,
                        chunkSize = existing.chunkSize,
                        chunkOverlap = existing.chunkOverlap,
                        chunkStrategy = existing.chunkStrategy,
                        chunkSeparator = existing.chunkSeparator,
                        topK = topK,
                        threshold = threshold,
                        hybridSearch = existing.hybridSearch,
                        updatedAt = System.currentTimeMillis(),
                    )
                }
            }
            if (embeddingModelId != null && (existing.embeddingModelId != embeddingModelId ||
                    (embeddingProviderId != null && existing.embeddingProviderId != embeddingProviderId))) {
                val dimensions = if (existing.embeddingModelId == embeddingModelId) {
                    existing.dimensions
                } else {
                    0
                }
                baseDao.updateEmbeddingBinding(
                    id = baseId,
                    modelId = embeddingModelId,
                    providerId = embeddingProviderId ?: existing.embeddingProviderId.orEmpty(),
                    dimensions = dimensions,
                )
            }
            return baseDao.getById(baseId) ?: existing
        }
        val now = System.currentTimeMillis()
        val created = KnowledgeBaseEntity(
            id = baseId,
            name = name.trim().ifEmpty { "世界书" },
            embeddingModelId = embeddingModelId,
            embeddingProviderId = embeddingProviderId,
            topK = topK.coerceIn(1, 20),
            threshold = threshold.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f,
            createdAt = now,
            updatedAt = now,
        )
        baseDao.upsert(created)
        return created
    }

    /** 世界书模型解析结果同步到 knowledge_base，供索引 Worker 与召回使用。 */
    suspend fun syncWorldbookEmbeddingBinding(
        baseId: String,
        worldbookModelId: String?,
        worldbookProviderId: String?,
    ) {
        val base = baseDao.getById(baseId) ?: return
        if (worldbookModelId == null) return
        val modelChanged = base.embeddingModelId != worldbookModelId
        val providerChanged = worldbookProviderId != null && base.embeddingProviderId != worldbookProviderId
        if (!modelChanged && !providerChanged) return
        baseDao.updateEmbeddingBinding(
            baseId,
            worldbookModelId,
            worldbookProviderId ?: base.embeddingProviderId.orEmpty(),
            if (modelChanged) 0 else base.dimensions,
        )
    }

    // ---- 角色绑定 ----

    /** 该角色可访问的库 id 集合。工具的作用域强制只认这个结果。 */
    suspend fun accessibleBaseIds(assistantId: String): Set<String> =
        bindingDao.listBaseIdsByAssistant(assistantId).toSet()

    /** 该角色可访问的库（按 `updated_at DESC`，与列表页一致）。 */
    suspend fun accessibleBases(assistantId: String): List<KnowledgeBaseEntity> =
        bindingDao.listBasesByAssistant(assistantId)

    /** 该库绑定的角色 id，按绑定时间升序。 */
    suspend fun boundAssistantIds(baseId: String): List<String> =
        bindingDao.listAssistantIdsByBase(baseId)

    /** 全部绑定关系（库 id → 角色 id），列表页一次取回后按库分组展示，避免逐库查询。 */
    fun bindingsFlow(): Flow<List<KnowledgeBaseAssistantEntity>> = bindingDao.listAllFlow()

    /** 整体覆盖某库的绑定：先删后写，一步到位。 */
    suspend fun setBoundAssistants(baseId: String, assistantIds: Collection<String>) {
        val now = System.currentTimeMillis()
        bindingDao.deleteByBase(baseId)
        val rows = assistantIds.filter { it.isNotBlank() }.distinct()
            .map { KnowledgeBaseAssistantEntity(baseId = baseId, assistantId = it, createdAt = now) }
        if (rows.isNotEmpty()) bindingDao.upsertAll(rows)
    }

    suspend fun bindAssistant(baseId: String, assistantId: String) {
        if (assistantId.isBlank()) return
        bindingDao.upsertAll(
            listOf(
                KnowledgeBaseAssistantEntity(
                    baseId = baseId,
                    assistantId = assistantId,
                    createdAt = System.currentTimeMillis(),
                )
            )
        )
    }

    suspend fun unbindAssistant(baseId: String, assistantId: String) {
        bindingDao.delete(baseId, assistantId)
    }

    /**
     * 清理已不存在的角色留下的绑定。
     *
     * 角色存在 DataStore 的 JSON 里，删角色不会触发数据库外键，所以启动时按当前角色列表兜一次。
     * [assistantIds] 为空表示一个角色都没有——此时所有绑定都是孤儿。
     */
    suspend fun pruneAssistantBindings(assistantIds: Collection<String>) {
        bindingDao.deleteNotInAssistants(assistantIds.toList())
    }

    suspend fun allAssistantBindingsOnce(): List<KnowledgeBaseAssistantEntity> = bindingDao.listAll()

    /**
     * 以 settings.assistants.lorebookIds 为新绑定事实源，镜像维护旧关联表：
     * - 仅用于兼容仍可能读取 `knowledge_base_assistant` 的旧入口/旧备份逻辑；
     * - 不会反向写回或修改角色的 lorebookIds。
     */
    suspend fun mirrorAssistantLorebookBindings(
        assistantId: String,
        lorebookIds: Collection<String>,
    ) {
        val current = bindingDao.listBaseIdsByAssistant(assistantId).toSet()
        val targets = lorebookIds.filterTo(mutableSetOf()) { baseId -> baseDao.getById(baseId) != null }
        (current - targets).forEach { baseId -> bindingDao.delete(baseId, assistantId) }
        val now = System.currentTimeMillis()
        val toAdd = targets - current
        if (toAdd.isNotEmpty()) {
            bindingDao.upsertAll(
                toAdd.map { baseId -> KnowledgeBaseAssistantEntity(baseId, assistantId, now) }
            )
        }
    }

    // ---- 条目 ----

    /**
     * 根条目（`parentId == null`）与子条目的 Flow。UI 的目录栈按 `parentId` 逐层取，
     * 不需要把整库条目一次读出来。
     */
    fun itemsFlow(baseId: String, parentId: String?): Flow<List<KnowledgeItemEntity>> =
        if (parentId == null) itemDao.listRootFlow(baseId) else itemDao.listChildFlow(baseId, parentId)

    suspend fun getItem(id: String): KnowledgeItemEntity? = itemDao.getById(id)

    /**
     * 一次性取某库的全部条目。
     *
     * 知识库工具（`kb_list` / `kb_read` 的越权校验）需要一次拿全，不像 UI 那样逐层下钻；
     * 库内条目数量受用户手工导入限制，不做分页。
     */
    suspend fun listItems(baseId: String): List<KnowledgeItemEntity> = itemDao.listByBase(baseId)

    suspend fun createItem(item: KnowledgeItemEntity): String {
        itemDao.upsert(item)
        refreshItemCount(item.baseId)
        return item.id
    }

    suspend fun createNoteItem(item: KnowledgeItemEntity, markdown: String): String {
        require(item.type == KnowledgeItemEntity.TYPE_NOTE)
        itemDao.upsertNoteBundle(item, KnowledgeNoteEntity(item.id, markdown, System.currentTimeMillis()))
        refreshItemCount(item.baseId)
        return item.id
    }

    suspend fun updateItem(item: KnowledgeItemEntity) {
        itemDao.upsert(item.copy(updatedAt = System.currentTimeMillis()))
    }

    /** 删除条目：数据库删除（子条目/正文/快照/分块/向量 CASCADE）优先，再清该条目目录。 */
    suspend fun deleteItem(id: String) {
        val item = itemDao.getById(id)
        itemDao.delete(id)
        if (item != null) {
            refreshItemCount(item.baseId)
            deleteDirQuietly(itemDir(item.baseId, id))
        }
    }

    suspend fun deleteBoundItem(itemId: String, baseId: String, assistantId: String): Boolean {
        val deleted = itemDao.deleteBoundItem(itemId, baseId, assistantId, KnowledgeItemEntity.TYPE_DIRECTORY)
        if (deleted == 0) return false
        refreshItemCount(baseId)
        deleteDirQuietly(itemDir(baseId, itemId))
        return true
    }

    suspend fun deleteItems(ids: List<String>) {
        if (ids.isEmpty()) return
        val items = ids.mapNotNull { itemDao.getById(it) }
        itemDao.deleteAll(ids)
        items.map { it.baseId }.distinct().forEach { refreshItemCount(it) }
        items.forEach { deleteDirQuietly(itemDir(it.baseId, it.id)) }
    }

    suspend fun findByContentHash(baseId: String, contentHash: String): KnowledgeItemEntity? =
        itemDao.findByContentHash(baseId, contentHash)

    suspend fun countItems(baseId: String): Int = itemDao.countByBase(baseId)

    // ---- 笔记 ----

    suspend fun upsertNote(itemId: String, markdown: String) {
        noteDao.upsert(
            KnowledgeNoteEntity(
                itemId = itemId,
                markdown = markdown,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun updateNoteItem(item: KnowledgeItemEntity, markdown: String) {
        require(item.type == KnowledgeItemEntity.TYPE_NOTE)
        itemDao.upsertNoteBundle(
            item.copy(updatedAt = System.currentTimeMillis()),
            KnowledgeNoteEntity(item.id, markdown, System.currentTimeMillis()),
        )
    }

    suspend fun getNote(itemId: String): String? = noteDao.getByItemId(itemId)?.markdown

    // ---- 链接快照 ----

    suspend fun upsertUrlSnapshot(snapshot: KnowledgeUrlSnapshotEntity) {
        urlSnapshotDao.upsert(snapshot)
    }

    suspend fun getUrlSnapshot(itemId: String): KnowledgeUrlSnapshotEntity? =
        urlSnapshotDao.getByItemId(itemId)

    // ---- 分块与向量 ----

    suspend fun insertChunks(chunks: List<KnowledgeChunkEntity>) {
        if (chunks.isEmpty()) return
        chunkDao.insertAll(chunks)
    }

    suspend fun insertEmbeddings(embeddings: List<KnowledgeEmbeddingEntity>) {
        if (embeddings.isEmpty()) return
        embeddingDao.insertAll(embeddings)
    }

    /** 只删某条目在**某一代次**里的分块（索引写入路径用；删除条目本身走外键 CASCADE）。 */
    suspend fun deleteChunksByItemAndGeneration(itemId: String, generation: Int) {
        chunkDao.deleteByItemAndGeneration(itemId, generation)
    }

    /**
     * 放弃一个未提交的代次（`abort()` / 取消）：把本轮已完成的条目退回 `idle`，再删掉本轮的分块。
     *
     * 回滚条目是必须的：代次没提交，`knowledge_base.generation` 仍是旧值，下一轮算出的目标代次
     * 与本轮**同号**，[me.rerere.rikkahub.data.knowledge.KnowledgeIndexPlanner] 的「同代次已完成即跳过」
     * 会把本轮做过的条目永久跳过——而它们的 chunk 在这里已被删掉，于是永远缺索引（P1-B）。
     *
     * 回滚的落点分两种：该条目在**在用代次**里仍有分块（重建前就已建好索引）→ 恢复成
     * `completed` 并指回在用代次，别让用户看到「本来好好的条目突然变成未索引」；
     * 否则退回 `idle` 等下一轮重做。
     *
     * 顺序是**先回滚条目、后删分块**：两步不在同一事务里（`@Transaction` 需要真实 `RoomDatabase`，
     * 而 Repository 要能脱离 Room 单测）。这样任一步失败都不会留下「条目声称已完成、chunk 却已被删」
     * 的坏状态。最坏情况是本轮 chunk 残留：代次未提交，召回按 `base.generation` 读不到它们，
     * 且下一轮写入前会用 [deleteChunksByItemAndGeneration] 清掉。
     *
     * `generation` 若已是在用代次（提交成功但收尾写库失败时可能走到这里），不做任何事：
     * 那一代次是**已提交**的数据，删掉就是真丢索引。
     */
    suspend fun discardGeneration(baseId: String, generation: Int) {
        val now = System.currentTimeMillis()
        val activeGeneration = baseDao.getById(baseId)?.generation ?: 0
        if (generation == activeGeneration) {
            Logging.log(TAG, "代次 $generation 已提交，跳过放弃清理（库 $baseId）")
            return
        }
        // 一次取回在用代次的分块，按条目分组，避免逐条目查询。
        val activeChunkCounts = chunkDao.listByBaseGeneration(baseId, activeGeneration)
            .groupingBy { it.itemId }
            .eachCount()
        itemDao.listByIndexedGeneration(baseId, generation).forEach { item ->
            val activeChunks = activeChunkCounts[item.id] ?: 0
            if (activeChunks > 0) {
                itemDao.updateProgress(
                    id = item.id,
                    status = KnowledgeItemEntity.STATUS_COMPLETED,
                    chunkCount = activeChunks,
                    indexedGeneration = activeGeneration,
                    errorCode = null,
                    errorMessage = null,
                    updatedAt = now,
                )
            } else {
                itemDao.updateProgress(
                    id = item.id,
                    status = KnowledgeItemEntity.STATUS_IDLE,
                    chunkCount = 0,
                    indexedGeneration = 0,
                    errorCode = null,
                    errorMessage = null,
                    updatedAt = now,
                )
            }
        }
        chunkDao.deleteByBaseGeneration(baseId, generation)
    }

    suspend fun listChunks(baseId: String, generation: Int): List<KnowledgeChunkEntity> =
        chunkDao.listByBaseGeneration(baseId, generation)

    /** 某条目在当前代次下的分块，按 ordinal 升序。知识库工具拼回正文用。 */
    suspend fun listChunksForItem(itemId: String, generation: Int): List<KnowledgeChunkEntity> =
        chunkDao.listByItemAndGeneration(itemId, generation)

    suspend fun countChunks(baseId: String, generation: Int): Int = chunkDao.countByBase(baseId, generation)

    suspend fun countEmbeddings(baseId: String, generation: Int): Int =
        embeddingDao.countByBase(baseId, generation)

    /**
     * 提交新代次：切换 `knowledge_base.generation` 并删除其它代次的 chunk / embedding。
     * 两步在 [KnowledgeBaseDao.switchGeneration] 的同一个事务里完成。
     */
    suspend fun commitGeneration(baseId: String, generation: Int) {
        baseDao.switchGeneration(baseId, generation, System.currentTimeMillis())
    }

    /** Commit one staged item into the active generation without disturbing other indexed items. */
    suspend fun commitItemGeneration(baseId: String, itemId: String, generation: Int) {
        baseDao.switchItemGeneration(baseId, itemId, generation, System.currentTimeMillis())
    }

    // ---- 索引任务 ----

    suspend fun upsertIndexRun(run: KnowledgeIndexRunEntity) {
        indexRunDao.upsert(run)
    }

    suspend fun getActiveIndexRun(baseId: String): KnowledgeIndexRunEntity? =
        indexRunDao.getActiveByBase(baseId)

    suspend fun listIndexRuns(baseId: String): List<KnowledgeIndexRunEntity> = indexRunDao.listByBase(baseId)

    // ---- 内部 ----

    /** 刷新冗余计数 `knowledge_base.item_count`，列表页就不用再聚合。 */
    private suspend fun refreshItemCount(baseId: String) {
        baseDao.updateItemCount(baseId, itemDao.countByBase(baseId), System.currentTimeMillis())
    }

    /**
     * 磁盘删除。失败只记录，不影响已经提交的数据库删除——数据库是事实来源，
     * 残留文件由 P2 的 `sweepOrphanFiles` 兜底清理。
     */
    private suspend fun deleteDirQuietly(dir: File) {
        withContext(Dispatchers.IO) {
            runCatching { if (dir.exists()) dir.deleteRecursively() }
                .onFailure { Logging.log(TAG, "删除知识库目录失败：${dir.path}（${it.message}）") }
        }
    }
}
