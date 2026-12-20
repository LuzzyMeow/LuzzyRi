package me.rerere.rikkahub.data.knowledge

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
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
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [KnowledgeItemIndexer] 的条目状态机，对齐 `docs/knowledge-base-design.md` §5.3：
 *
 * ```
 * parsing → chunking → embedding → completed
 * ```
 *
 * 重点验证三件事：
 * 1. 三个阶段都会真的落库（[KnowledgeIndexRecovery.markInterrupted] 的条目级分支因此才不是死代码）；
 * 2. **中间态不写 `indexedGeneration`**——否则 [KnowledgeIndexPlanner.plan] 的「同代次已完成即跳过」
 *    会把中途失败的条目误判成已完成（P1-B），而它的 chunk 已被删掉，于是永远缺索引；
 * 3. 失败路径落到 `failed` 且不改 `indexedGeneration`。
 *
 * 用内存假 DAO + 假 [KnowledgeEmbeddingRequester]，不需要 Android Context、不需要真实 Provider。
 */
class KnowledgeItemIndexerTest {

    companion object {
        private const val BASE_ID = "base-1"
        private const val ITEM_ID = "item-1"
        private const val GENERATION = 7
        private const val DIMENSIONS = 4

        /** 足够长的笔记正文，确保越过 `MIN_INDEXABLE_TEXT_LENGTH`。 */
        private val NOTE_TEXT = buildString {
            repeat(12) { append("知识库索引管线的第 $it 段正文内容。\n\n") }
        }
    }

    private val baseDao = FakeIndexerBaseDao()
    private val itemDao = FakeIndexerItemDao()
    private val noteDao = FakeIndexerNoteDao()
    private val snapshotDao = FakeIndexerSnapshotDao()
    private val chunkDao = FakeIndexerChunkDao()
    private val embeddingDao = FakeIndexerEmbeddingDao()

    private val filesRoot: File =
        File(System.getProperty("java.io.tmpdir"), "kb-indexer-test-${UUID.randomUUID()}").apply { mkdirs() }

    private val repository = KnowledgeRepository(
        filesRoot = filesRoot,
        groupDao = FakeIndexerGroupDao(),
        baseDao = baseDao,
        bindingDao = FakeIndexerBindingDao(),
        itemDao = itemDao,
        noteDao = noteDao,
        urlSnapshotDao = snapshotDao,
        chunkDao = chunkDao,
        embeddingDao = embeddingDao,
        indexRunDao = FakeIndexerRunDao(),
    )

    private val resolved = ResolvedEmbeddingModel(
        providerSetting = ProviderSetting.OpenAI(name = "test-provider"),
        model = Model(modelId = "test-embedding", displayName = "test-embedding", type = ModelType.EMBEDDING),
    )

    @After
    fun tearDown() {
        filesRoot.deleteRecursively()
    }

    // ------------------------------------------------------------------ 造数据

    private fun base(chunkSize: Int = 1024) = KnowledgeBaseEntity(
        id = BASE_ID,
        name = "测试库",
        embeddingModelId = resolved.modelId,
        embeddingProviderId = resolved.providerId,
        dimensions = DIMENSIONS,
        chunkSize = chunkSize,
        chunkOverlap = 0,
        status = KnowledgeBaseEntity.STATUS_INDEXING,
        generation = GENERATION - 1,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun item(
        type: String = KnowledgeItemEntity.TYPE_NOTE,
        status: String = KnowledgeItemEntity.STATUS_IDLE,
        indexedGeneration: Int = 0,
        relativePath: String? = null,
    ) = KnowledgeItemEntity(
        id = ITEM_ID,
        baseId = BASE_ID,
        type = type,
        title = "条目",
        relativePath = relativePath,
        status = status,
        indexedGeneration = indexedGeneration,
        createdAt = 1L,
        updatedAt = 1L,
    )

    /** 每次 `embed` 都成功的 requester（按批大小给向量）。 */
    private fun okRequester() = KnowledgeEmbeddingRequester { _, inputs ->
        inputs.mapIndexed { index, _ -> unitVector(index) }
    }

    private fun unitVector(seed: Int): List<Float> {
        val raw = List(DIMENSIONS) { 1f + (it % 3) * 0.1f + seed * 0.01f }
        val norm = kotlin.math.sqrt(raw.sumOf { (it * it).toDouble() }).toFloat()
        return raw.map { it / norm }
    }

    private fun indexer(requester: KnowledgeEmbeddingRequester = okRequester()) = KnowledgeItemIndexer(
        repository = repository,
        parser = KnowledgeParser(),
        chunker = KnowledgeChunker(),
        embedder = KnowledgeEmbedder(requester),
    )

    /** 记录每次 `updateItem` 之后的 `(status, indexedGeneration)`，就是落库的状态序列。 */
    private fun statusTrail(): List<Pair<String, Int>> =
        itemDao.trail.map { it.status to it.indexedGeneration }

    // ------------------------------------------------------------------ 成功路径

    @Test
    fun `media slices all belong to one item and are committed together`() = runTest {
        val target = item(type = KnowledgeItemEntity.TYPE_FILE, relativePath = "poster.png").copy(title = "poster.png")
        itemDao.rows.value = listOf(target)
        val model = ResolvedEmbeddingModel(ProviderSetting.Google(), Model(modelId = "gemini-embedding-2", type = ModelType.EMBEDDING))
        val indexer = KnowledgeItemIndexer(repository, KnowledgeParser(), chunker = KnowledgeChunker(),
            embedder = KnowledgeEmbedder(okRequester()), mediaEmbedder = KnowledgeMediaEmbedder { _, _, _, emit ->
                repeat(3) { emit("Tile $it", unitVector(it)) }
            })

        assertEquals(KnowledgeItemIndexer.Outcome.Completed, indexer.indexItem(base(), model, GENERATION, target, DIMENSIONS))
        assertEquals(listOf(0, 1, 2), chunkDao.rows.value.map { it.ordinal })
        assertTrue(chunkDao.rows.value.all { it.itemId == target.id && it.generation == GENERATION })
        assertEquals(chunkDao.rows.value.map { it.id }, embeddingDao.rows.value.map { it.chunkId })
        assertEquals(3, itemDao.rows.value.single().chunkCount)
    }

    @Test
    fun `a failed media slice discards staging and preserves the previous generation`() = runTest {
        val target = item(type = KnowledgeItemEntity.TYPE_FILE, relativePath = "poster.png", indexedGeneration = GENERATION - 1)
            .copy(title = "poster.png", chunkCount = 1)
        itemDao.rows.value = listOf(target)
        val model = ResolvedEmbeddingModel(ProviderSetting.Google(), Model(modelId = "gemini-embedding-2", type = ModelType.EMBEDDING))
        val indexer = KnowledgeItemIndexer(repository, KnowledgeParser(), chunker = KnowledgeChunker(),
            embedder = KnowledgeEmbedder(okRequester()), mediaEmbedder = KnowledgeMediaEmbedder { _, _, _, emit ->
                emit("Tile 1", unitVector(1))
                emit("Tile 2", listOf(1f))
            })

        assertEquals(KnowledgeItemIndexer.Outcome.Failed(KnowledgeErrorCode.EMBEDDING_DIMENSION_MISMATCH),
            indexer.indexItem(base(), model, GENERATION, target, DIMENSIONS))
        assertTrue(chunkDao.rows.value.isEmpty())
        assertEquals(GENERATION - 1, itemDao.rows.value.single().indexedGeneration)
        assertEquals(1, itemDao.rows.value.single().chunkCount)
    }

    @Test
    fun `note item walks parsing chunking embedding completed`() = runTest {
        noteDao.rows.value = mapOf(ITEM_ID to KnowledgeNoteEntity(ITEM_ID, NOTE_TEXT, 1L))
        val target = item()
        itemDao.rows.value = listOf(target)

        val outcome = indexer().indexItem(
            base = base(),
            resolved = resolved,
            generation = GENERATION,
            item = target,
            expectedDimensions = DIMENSIONS,
        )

        assertEquals(KnowledgeItemIndexer.Outcome.Completed, outcome)
        assertEquals(
            listOf(
                KnowledgeItemEntity.STATUS_PARSING to 0,
                KnowledgeItemEntity.STATUS_CHUNKING to 0,
                KnowledgeItemEntity.STATUS_EMBEDDING to 0,
                KnowledgeItemEntity.STATUS_COMPLETED to GENERATION,
            ),
            statusTrail(),
        )
        // 落库的最终状态就是 completed + 目标代次。
        val stored = itemDao.rows.value.single()
        assertEquals(KnowledgeItemEntity.STATUS_COMPLETED, stored.status)
        assertEquals(GENERATION, stored.indexedGeneration)
        assertEquals(null, stored.errorCode)
        assertTrue(stored.chunkCount > 0)
    }

    @Test
    fun `intermediate states keep the previous indexed generation`() = runTest {
        noteDao.rows.value = mapOf(ITEM_ID to KnowledgeNoteEntity(ITEM_ID, NOTE_TEXT, 1L))
        // 旧代次已经建过索引：中间态必须保住这个引用，不能提前写成目标代次。
        val target = item(status = KnowledgeItemEntity.STATUS_COMPLETED, indexedGeneration = GENERATION - 1)
        itemDao.rows.value = listOf(target)

        indexer().indexItem(
            base = base(),
            resolved = resolved,
            generation = GENERATION,
            item = target,
            expectedDimensions = DIMENSIONS,
        )

        val intermediate = statusTrail().dropLast(1)
        assertEquals(3, intermediate.size)
        intermediate.forEach { (status, generation) ->
            assertEquals("中间态不该写目标代次（$status）", GENERATION - 1, generation)
        }
        assertEquals(GENERATION, statusTrail().last().second)
    }

    @Test
    fun `intermediate states clear a stale error message`() = runTest {
        noteDao.rows.value = mapOf(ITEM_ID to KnowledgeNoteEntity(ITEM_ID, NOTE_TEXT, 1L))
        val target = item(status = KnowledgeItemEntity.STATUS_FAILED).copy(
            errorCode = KnowledgeErrorCode.PARSE_FAILED.code,
            errorMessage = "上次失败",
        )
        itemDao.rows.value = listOf(target)

        indexer().indexItem(
            base = base(),
            resolved = resolved,
            generation = GENERATION,
            item = target,
            expectedDimensions = DIMENSIONS,
        )

        // 进入中间态时错误字段已清空，行内副标题不会继续显示旧原因。
        val afterParsing = itemDao.trail.first()
        assertEquals(KnowledgeItemEntity.STATUS_PARSING, afterParsing.status)
        assertEquals(null, afterParsing.errorCode)
        assertEquals(null, afterParsing.errorMessage)
    }

    // ------------------------------------------------------- 本地嵌入的 token 收敛

    /** 本地 llama.cpp 后端：索引前必须做 token 级二次收敛。 */
    private val localResolved = ResolvedEmbeddingModel(
        providerSetting = ProviderSetting.OpenAI(
            name = "local-llama",
            backend = me.rerere.ai.provider.ProviderBackend.LOCAL_LLAMA_CPP,
        ),
        model = Model(modelId = "qwen3-embedding-0.6b-gguf", displayName = "local", type = ModelType.EMBEDDING),
    )

    @Test
    fun `local embedding refines chunks under the token ceiling`() = runTest {
        // PDF 场景：一整段没有任何换行的密集中文正文，库配置 8192（远超本地模型的 1024 上限）。
        val dense = buildString { repeat(3000) { append('文') } }
        noteDao.rows.value = mapOf(ITEM_ID to KnowledgeNoteEntity(ITEM_ID, dense, 1L))
        val target = item()
        itemDao.rows.value = listOf(target)

        val outcome = indexer().indexItem(
            base = base(chunkSize = 8192),
            resolved = localResolved,
            generation = GENERATION,
            item = target,
            expectedDimensions = DIMENSIONS,
        )

        assertEquals(KnowledgeItemIndexer.Outcome.Completed, outcome)
        val chunks = chunkDao.rows.value.sortedBy { it.ordinal }
        assertTrue("must be split into several chunks", chunks.size > 1)
        val ceiling = LocalEmbeddingTokenLimit.guardTokens()
        chunks.forEach {
            assertTrue("chunk tokenEstimate ${it.tokenEstimate} must be <= $ceiling", it.tokenEstimate <= ceiling)
            // 偏移仍能定位回原文。
            assertEquals(it.text, dense.substring(it.startOffset, it.endOffset))
        }
        // ordinal 连续。
        chunks.forEachIndexed { index, chunk -> assertEquals(index, chunk.ordinal) }
    }

    @Test
    fun `remote embedding does not apply the local refinement`() = runTest {
        val dense = buildString { repeat(3000) { append('文') } }
        noteDao.rows.value = mapOf(ITEM_ID to KnowledgeNoteEntity(ITEM_ID, dense, 1L))
        val target = item()
        itemDao.rows.value = listOf(target)

        val outcome = indexer().indexItem(
            base = base(chunkSize = 8192),
            resolved = resolved, // REMOTE
            generation = GENERATION,
            item = target,
            expectedDimensions = DIMENSIONS,
        )

        assertEquals(KnowledgeItemIndexer.Outcome.Completed, outcome)
        val chunks = chunkDao.rows.value
        // 远程不做二次收敛：分块保持 chunker 的 8192 预算，块数明显少于本地路径。
        assertTrue("remote path must keep large chunks", chunks.any { it.tokenEstimate > LocalEmbeddingTokenLimit.guardTokens() })
    }

    // ------------------------------------------------------------------ 失败路径

    @Test
    fun `too short note fails at parsing without touching the generation`() = runTest {
        noteDao.rows.value = mapOf(ITEM_ID to KnowledgeNoteEntity(ITEM_ID, "太短", 1L))
        val target = item(status = KnowledgeItemEntity.STATUS_COMPLETED, indexedGeneration = GENERATION - 1)
        itemDao.rows.value = listOf(target)

        val outcome = indexer().indexItem(
            base = base(),
            resolved = resolved,
            generation = GENERATION,
            item = target,
            expectedDimensions = DIMENSIONS,
        )

        assertEquals(KnowledgeItemIndexer.Outcome.Failed(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT), outcome)
        assertEquals(
            listOf(
                KnowledgeItemEntity.STATUS_PARSING to GENERATION - 1,
                KnowledgeItemEntity.STATUS_FAILED to GENERATION - 1,
            ),
            statusTrail(),
        )
        assertEquals(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT.code, itemDao.rows.value.single().errorCode)
    }

    @Test
    fun `missing file fails at parsing`() = runTest {
        val target = item(
            type = KnowledgeItemEntity.TYPE_FILE,
            relativePath = "knowledge/$BASE_ID/$ITEM_ID/missing.md",
        )
        itemDao.rows.value = listOf(target)

        val outcome = indexer().indexItem(
            base = base(),
            resolved = resolved,
            generation = GENERATION,
            item = target,
            expectedDimensions = DIMENSIONS,
        )

        assertTrue(outcome is KnowledgeItemIndexer.Outcome.Failed)
        assertEquals(KnowledgeItemEntity.STATUS_PARSING, statusTrail().first().first)
        assertEquals(KnowledgeItemEntity.STATUS_FAILED, statusTrail().last().first)
    }

    @Test
    fun `embedding failure ends in failed and drops this generation chunks`() = runTest {
        noteDao.rows.value = mapOf(ITEM_ID to KnowledgeNoteEntity(ITEM_ID, NOTE_TEXT, 1L))
        val target = item()
        itemDao.rows.value = listOf(target)

        // 维度与库声明不一致 → 条目级失败（重试同一条也不会变好）。
        val wrongDimension = KnowledgeEmbeddingRequester { _, inputs -> inputs.map { listOf(1f, 0f) } }
        val outcome = indexer(wrongDimension).indexItem(
            base = base(),
            resolved = resolved,
            generation = GENERATION,
            item = target,
            expectedDimensions = DIMENSIONS,
        )

        assertEquals(
            KnowledgeItemIndexer.Outcome.Failed(KnowledgeErrorCode.EMBEDDING_DIMENSION_MISMATCH),
            outcome,
        )
        assertEquals(
            listOf(
                KnowledgeItemEntity.STATUS_PARSING,
                KnowledgeItemEntity.STATUS_CHUNKING,
                KnowledgeItemEntity.STATUS_EMBEDDING,
                KnowledgeItemEntity.STATUS_FAILED,
            ),
            statusTrail().map { it.first },
        )
        assertEquals(0, itemDao.rows.value.single().indexedGeneration)
        // 本代次写入的分块被清掉，不留没有向量的孤儿 chunk。
        assertEquals(emptyList<KnowledgeChunkEntity>(), chunkDao.rows.value)
        assertEquals(emptyList<KnowledgeEmbeddingEntity>(), embeddingDao.rows.value)
    }

    // ------------------------------------------------------------------ 与 Planner 的配合

    @Test
    fun `failed item is not skipped by the planner for the same generation`() = runTest {
        noteDao.rows.value = mapOf(ITEM_ID to KnowledgeNoteEntity(ITEM_ID, "太短", 1L))
        val target = item()
        itemDao.rows.value = listOf(target)

        indexer().indexItem(
            base = base(),
            resolved = resolved,
            generation = GENERATION,
            item = target,
            expectedDimensions = DIMENSIONS,
        )

        // 代次没提交（`base.generation` 仍是旧值），下一轮算出的目标代次同号；
        // 失败的条目必须仍是候选，否则它永远不会有索引（P1-B）。
        val plan = KnowledgeIndexPlanner.plan(itemDao.rows.value, targetGeneration = GENERATION)
        assertEquals(listOf(ITEM_ID), plan.items.map { it.id })
    }

    @Test
    fun `completed item is skipped by the planner for the same generation`() = runTest {
        noteDao.rows.value = mapOf(ITEM_ID to KnowledgeNoteEntity(ITEM_ID, NOTE_TEXT, 1L))
        val target = item()
        itemDao.rows.value = listOf(target)

        indexer().indexItem(
            base = base(),
            resolved = resolved,
            generation = GENERATION,
            item = target,
            expectedDimensions = DIMENSIONS,
        )

        val plan = KnowledgeIndexPlanner.plan(itemDao.rows.value, targetGeneration = GENERATION)
        assertTrue(plan.items.isEmpty())
    }

    // ------------------------------------------------------------------ 恢复路径

    @Test
    fun `recovery turns an interrupted item into failed and keeps its generation`() = runTest {
        // 进程在 embedding 阶段被杀：条目停在中间态，代次仍是旧值。
        val stuck = item(status = KnowledgeItemEntity.STATUS_EMBEDDING, indexedGeneration = GENERATION - 1)
        itemDao.rows.value = listOf(stuck)

        val touched = KnowledgeIndexRecovery.markInterrupted(itemDao, BASE_ID)

        assertEquals(1, touched)
        val recovered = itemDao.rows.value.single()
        assertEquals(KnowledgeItemEntity.STATUS_FAILED, recovered.status)
        assertEquals(KnowledgeErrorCode.INDEXING_INTERRUPTED.code, recovered.errorCode)
        assertEquals("索引中断，可重试", recovered.errorMessage)
        // 旧代次引用保住：如果那一代次的分块还在，召回仍然能用。
        assertEquals(GENERATION - 1, recovered.indexedGeneration)
    }

    @Test
    fun `recovery is a no-op when nothing sits in an intermediate state`() = runTest {
        itemDao.rows.value = listOf(
            item(status = KnowledgeItemEntity.STATUS_IDLE),
            item(status = KnowledgeItemEntity.STATUS_COMPLETED, indexedGeneration = 3),
        )

        assertEquals(0, KnowledgeIndexRecovery.markInterrupted(itemDao, BASE_ID))
    }

    @Test
    fun `recovery handles all three intermediate states`() = runTest {
        KnowledgeIndexRecovery.INTERRUPTED_STATUSES.forEach { status ->
            itemDao.rows.value = listOf(item(status = status))

            assertEquals("状态 $status 应被恢复", 1, KnowledgeIndexRecovery.markInterrupted(itemDao, BASE_ID))
            assertEquals(KnowledgeItemEntity.STATUS_FAILED, itemDao.rows.value.single().status)
        }
    }

    @Test
    fun `abort recovery clears the item left in an intermediate state`() = runTest {
        // `abort()` 走的就是这条路径：discardGeneration 只回滚 `indexed_generation == 本轮代次` 的条目，
        // 而中间态刻意不写目标代次，所以必须再跑一次中间态恢复，否则 UI 永远显示「向量化中」。
        val completedThisRun = item().copy(
            id = "item-done",
            status = KnowledgeItemEntity.STATUS_COMPLETED,
            indexedGeneration = GENERATION,
        )
        val stuck = item(status = KnowledgeItemEntity.STATUS_EMBEDDING, indexedGeneration = GENERATION - 1)
        itemDao.rows.value = listOf(completedThisRun, stuck)
        baseDao.rows.value = listOf(base().copy(generation = GENERATION - 1))

        // 中止清理：先放弃未提交代次，再恢复中间态。
        repository.discardGeneration(BASE_ID, GENERATION)
        KnowledgeIndexRecovery.markInterrupted(itemDao, BASE_ID)

        val byId = itemDao.rows.value.associateBy { it.id }
        // 本轮已完成的条目退回 idle，等下一轮重做。
        assertEquals(KnowledgeItemEntity.STATUS_IDLE, byId.getValue("item-done").status)
        assertEquals(0, byId.getValue("item-done").indexedGeneration)
        // 停在中间态的条目变成可重试的失败，不再显示「向量化中」。
        assertEquals(KnowledgeItemEntity.STATUS_FAILED, byId.getValue(ITEM_ID).status)
        assertEquals(KnowledgeErrorCode.INDEXING_INTERRUPTED.code, byId.getValue(ITEM_ID).errorCode)
    }
}

// ---------------------------------------------------------------------- 假 DAO
//
// 只实现本测试用到的语义：条目状态落库、分块按 (item, generation) 删除、向量按 chunk 关联。
// 真实的外键 CASCADE 由 Room 保证，这里不模拟。

private class FakeIndexerGroupDao : KnowledgeBaseGroupDao {
    override fun listFlow(): Flow<List<KnowledgeBaseGroupEntity>> = MutableStateFlow(emptyList())

    override suspend fun getById(id: String): KnowledgeBaseGroupEntity? = null

    override suspend fun maxSortOrder(): Int = -1

    override suspend fun upsert(group: KnowledgeBaseGroupEntity) = Unit

    override suspend fun updateName(id: String, name: String, updatedAt: Long) = Unit

    override suspend fun updateSortOrder(id: String, sortOrder: Int, updatedAt: Long) = Unit

    override suspend fun delete(id: String) = Unit
}

private class FakeIndexerBindingDao : KnowledgeBaseAssistantDao {
    override suspend fun listBaseIdsByAssistant(assistantId: String) = emptyList<String>()
    override suspend fun listBasesByAssistant(assistantId: String) = emptyList<KnowledgeBaseEntity>()
    override suspend fun listAssistantIdsByBase(baseId: String) = emptyList<String>()
    override fun listAllFlow(): Flow<List<KnowledgeBaseAssistantEntity>> = MutableStateFlow(emptyList())
    override suspend fun listAll() = emptyList<KnowledgeBaseAssistantEntity>()
    override suspend fun upsertAll(bindings: List<KnowledgeBaseAssistantEntity>) = Unit
    override suspend fun delete(baseId: String, assistantId: String) = Unit
    override suspend fun deleteByBase(baseId: String) = Unit
    override suspend fun deleteNotInAssistants(assistantIds: List<String>) = Unit
    override suspend fun clearAll() = Unit
}

private class FakeIndexerBaseDao : KnowledgeBaseDao {
    val rows = MutableStateFlow<List<KnowledgeBaseEntity>>(emptyList())

    override fun listFlow(): Flow<List<KnowledgeBaseEntity>> = rows

    override fun listFlowByGroup(groupId: String): Flow<List<KnowledgeBaseEntity>> =
        rows.map { all -> all.filter { it.groupId == groupId } }

    override suspend fun getById(id: String): KnowledgeBaseEntity? = rows.value.find { it.id == id }

    override suspend fun upsert(base: KnowledgeBaseEntity) {
        rows.value = rows.value.filterNot { it.id == base.id } + base
    }

    override suspend fun rename(id: String, name: String, updatedAt: Long) = Unit

    override suspend fun move(id: String, groupId: String?, updatedAt: Long) = Unit

    override suspend fun updateRagSettings(
        id: String, chunkSize: Int, chunkOverlap: Int, chunkStrategy: String,
        chunkSeparator: String, topK: Int, threshold: Float, hybridSearch: Boolean, updatedAt: Long,
    ): Int = 1

    override suspend fun updateEmbeddingBinding(id: String, modelId: String, providerId: String, dimensions: Int) = Unit

    override suspend fun hasIncompatibleStagedEmbeddings(baseId: String, generation: Int, modelId: String, dimensions: Int) = false

    override suspend fun writeIndexRun(run: KnowledgeIndexRunEntity) = Unit

    override suspend fun updateStatus(id: String, status: String, updatedAt: Long) {
        rows.value = rows.value.map { if (it.id == id) it.copy(status = status, updatedAt = updatedAt) else it }
    }

    override suspend fun updateItemCount(id: String, itemCount: Int, updatedAt: Long) {
        rows.value = rows.value.map { if (it.id == id) it.copy(itemCount = itemCount, updatedAt = updatedAt) else it }
    }

    override suspend fun updateGeneration(id: String, generation: Int, updatedAt: Long) {
        rows.value = rows.value.map {
            if (it.id == id) it.copy(generation = generation, updatedAt = updatedAt) else it
        }
    }

    override suspend fun delete(id: String) {
        rows.value = rows.value.filterNot { it.id == id }
    }

    override suspend fun deleteStaleChunks(baseId: String, generation: Int) = Unit
    override suspend fun deleteItemChunksExceptGeneration(itemId: String, generation: Int) = Unit
    override suspend fun getChunkCountForItemGeneration(itemId: String, generation: Int): Int = 0
    override suspend fun deleteChunksForItem(itemId: String) = Unit
    override suspend fun deleteItem(itemId: String) = Unit
    override suspend fun moveItemChunksToGeneration(itemId: String, generation: Int, activeGeneration: Int) = Unit
    override suspend fun markItemIndexed(itemId: String, activeGeneration: Int, updatedAt: Long) = Unit
}

private class FakeIndexerItemDao : KnowledgeItemDao {
    override suspend fun deleteBoundItem(itemId: String, baseId: String, assistantId: String, directoryType: String): Int =
        error("Unexpected role-scoped delete in this test")

    val rows = MutableStateFlow<List<KnowledgeItemEntity>>(emptyList())

    /** 每次 `updateItem`（= `upsert`）之后的快照，用来断言状态序列。 */
    val trail = ArrayList<KnowledgeItemEntity>()

    override fun listRootFlow(baseId: String): Flow<List<KnowledgeItemEntity>> =
        listByBaseFlow(baseId).map { all -> all.filter { it.parentId == null } }

    override fun listChildFlow(baseId: String, parentId: String): Flow<List<KnowledgeItemEntity>> =
        listByBaseFlow(baseId).map { all -> all.filter { it.parentId == parentId } }

    override fun listByBaseFlow(baseId: String): Flow<List<KnowledgeItemEntity>> =
        rows.map { all -> all.filter { it.baseId == baseId } }

    override suspend fun listByBase(baseId: String): List<KnowledgeItemEntity> =
        rows.value.filter { it.baseId == baseId }

    override suspend fun getById(id: String): KnowledgeItemEntity? = rows.value.find { it.id == id }

    override suspend fun listByStatus(baseId: String, statuses: List<String>): List<KnowledgeItemEntity> =
        rows.value.filter { it.baseId == baseId && it.status in statuses }

    override suspend fun findByContentHash(baseId: String, contentHash: String): KnowledgeItemEntity? =
        rows.value.find { it.baseId == baseId && it.contentHash == contentHash }

    override suspend fun countByBase(baseId: String): Int = rows.value.count { it.baseId == baseId }

    override suspend fun upsert(item: KnowledgeItemEntity) {
        rows.value = rows.value.filterNot { it.id == item.id } + item
        trail += item
    }

    override suspend fun upsertNoteEntity(note: KnowledgeNoteEntity) = Unit

    override suspend fun upsertAll(items: List<KnowledgeItemEntity>) {
        val replaced = items.map { it.id }.toSet()
        rows.value = rows.value.filterNot { it.id in replaced } + items
        items.forEach { trail += it }
    }

    override suspend fun updateStatus(id: String, status: String, updatedAt: Long) {
        rows.value = rows.value.map { if (it.id == id) it.copy(status = status, updatedAt = updatedAt) else it }
    }

    override suspend fun updateProgress(
        id: String,
        status: String,
        chunkCount: Int,
        indexedGeneration: Int,
        errorCode: String?,
        errorMessage: String?,
        updatedAt: Long,
    ) {
        rows.value = rows.value.map {
            if (it.id == id) {
                it.copy(
                    status = status,
                    chunkCount = chunkCount,
                    indexedGeneration = indexedGeneration,
                    errorCode = errorCode,
                    errorMessage = errorMessage,
                    updatedAt = updatedAt,
                )
            } else {
                it
            }
        }
    }

    override suspend fun delete(id: String) {
        rows.value = rows.value.filterNot { it.id == id }
    }

    override suspend fun deleteAll(ids: List<String>) {
        rows.value = rows.value.filterNot { it.id in ids }
    }

    override suspend fun deleteChildren(baseId: String, parentId: String) {
        rows.value = rows.value.filterNot { it.baseId == baseId && it.parentId == parentId }
    }

    override suspend fun listByIndexedGeneration(baseId: String, generation: Int): List<KnowledgeItemEntity> =
        rows.value.filter { it.baseId == baseId && it.indexedGeneration == generation }
}

private class FakeIndexerNoteDao : KnowledgeNoteDao {
    val rows = MutableStateFlow<Map<String, KnowledgeNoteEntity>>(emptyMap())

    override suspend fun upsert(note: KnowledgeNoteEntity) {
        rows.value = rows.value + (note.itemId to note)
    }

    override suspend fun getByItemId(itemId: String): KnowledgeNoteEntity? = rows.value[itemId]

    override suspend fun delete(itemId: String) {
        rows.value = rows.value - itemId
    }
}

private class FakeIndexerSnapshotDao : KnowledgeUrlSnapshotDao {
    val rows = MutableStateFlow<Map<String, KnowledgeUrlSnapshotEntity>>(emptyMap())

    override suspend fun upsert(snapshot: KnowledgeUrlSnapshotEntity) {
        rows.value = rows.value + (snapshot.itemId to snapshot)
    }

    override suspend fun getByItemId(itemId: String): KnowledgeUrlSnapshotEntity? = rows.value[itemId]

    override suspend fun delete(itemId: String) {
        rows.value = rows.value - itemId
    }
}

private class FakeIndexerChunkDao : KnowledgeChunkDao {
    val rows = MutableStateFlow<List<KnowledgeChunkEntity>>(emptyList())

    override suspend fun insertAll(chunks: List<KnowledgeChunkEntity>) {
        rows.value = rows.value + chunks
    }

    override suspend fun listByBaseGeneration(baseId: String, generation: Int): List<KnowledgeChunkEntity> =
        rows.value.filter { it.baseId == baseId && it.generation == generation }

    override suspend fun listByItem(itemId: String): List<KnowledgeChunkEntity> =
        rows.value.filter { it.itemId == itemId }.sortedBy { it.ordinal }

    override suspend fun listByItemAndGeneration(itemId: String, generation: Int): List<KnowledgeChunkEntity> =
        rows.value.filter { it.itemId == itemId && it.generation == generation }.sortedBy { it.ordinal }

    override suspend fun countByBase(baseId: String, generation: Int): Int =
        rows.value.count { it.baseId == baseId && it.generation == generation }

    override suspend fun deleteByItemAndGeneration(itemId: String, generation: Int) {
        rows.value = rows.value.filterNot { it.itemId == itemId && it.generation == generation }
    }

    override suspend fun deleteByBaseGeneration(baseId: String, generation: Int) {
        rows.value = rows.value.filterNot { it.baseId == baseId && it.generation == generation }
    }

    override suspend fun deleteByBaseExceptGeneration(baseId: String, generation: Int) {
        rows.value = rows.value.filterNot { it.baseId == baseId && it.generation != generation }
    }

    override suspend fun deleteByBase(baseId: String) {
        rows.value = rows.value.filterNot { it.baseId == baseId }
    }
}

private class FakeIndexerEmbeddingDao : KnowledgeEmbeddingDao {
    val rows = MutableStateFlow<List<KnowledgeEmbeddingEntity>>(emptyList())

    override suspend fun insertAll(embeddings: List<KnowledgeEmbeddingEntity>) {
        rows.value = rows.value + embeddings
    }

    override suspend fun listByBase(
        baseId: String,
        generation: Int,
        modelId: String,
    ): List<me.rerere.rikkahub.data.db.entity.KnowledgeEmbeddingRow> = emptyList()

    override suspend fun countByBase(baseId: String, generation: Int): Int = rows.value.size

    override suspend fun deleteByChunkIds(chunkIds: List<String>) {
        rows.value = rows.value.filterNot { it.chunkId in chunkIds }
    }

    override suspend fun deleteByBaseGeneration(baseId: String, generation: Int) = Unit
}

private class FakeIndexerRunDao : KnowledgeIndexRunDao {
    val rows = MutableStateFlow<List<KnowledgeIndexRunEntity>>(emptyList())

    override suspend fun upsert(run: KnowledgeIndexRunEntity) {
        rows.value = rows.value.filterNot { it.id == run.id } + run
    }

    override suspend fun getActiveByBase(baseId: String): KnowledgeIndexRunEntity? =
        rows.value.filter { it.baseId == baseId && it.finishedAt == null }.maxByOrNull { it.startedAt }

    override suspend fun listByBase(baseId: String): List<KnowledgeIndexRunEntity> =
        rows.value.filter { it.baseId == baseId }.sortedByDescending { it.startedAt }

    override suspend fun deleteByBase(baseId: String) {
        rows.value = rows.value.filterNot { it.baseId == baseId }
    }
}
