package me.rerere.rikkahub.data.knowledge

import java.io.File
import java.util.Base64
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
import me.rerere.rikkahub.data.db.entity.KnowledgeEmbeddingRow
import me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeNoteEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeUrlSnapshotEntity
import me.rerere.rikkahub.data.model.quantizeEmbedding
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * [KnowledgeRecallTester] 的行为，对齐 `docs/knowledge-base-design.md` §6.3 / §6.5：
 * 排序、threshold 过滤、topK 截断、`scoreKind == "cosine"`、空库返回空。
 *
 * 用内存假 DAO + 假 [KnowledgeEmbeddingGateway]，所以不需要 Android Context、不需要真实 Provider。
 */
class KnowledgeRecallTesterTest {

    companion object {
        private const val BASE_ID = "base-1"
                private const val GENERATION = 3
        private const val DIMENSIONS = 4
    }

    private val baseDao = FakeBaseDao()
    private val itemDao = FakeItemDao()
    private val embeddingDao = FakeEmbeddingDao()
    private val store = FakeStore()

    private val repository = KnowledgeRepository(
        filesRoot = File(System.getProperty("java.io.tmpdir"), "kb-recall-test-${UUID.randomUUID()}"),
        groupDao = FakeGroupDao(),
        baseDao = baseDao,
        bindingDao = FakeBindingDao(),
        itemDao = itemDao,
        noteDao = FakeNoteDao(),
        urlSnapshotDao = FakeSnapshotDao(),
        chunkDao = FakeChunkDao(),
        embeddingDao = embeddingDao,
        indexRunDao = FakeRunDao(),
    )

    private val resolved = ResolvedEmbeddingModel(
        providerSetting = ProviderSetting.OpenAI(name = "test-provider"),
        model = Model(modelId = "embedding-model", displayName = "embedding-model", type = ModelType.EMBEDDING),
    )

    /** 查询向量固定为 e0，各条候选与它的夹角决定分数。 */
    private val queryVector = listOf(1f, 0f, 0f, 0f)

    private fun gateway(
        resolve: ResolvedEmbeddingModel? = resolved,
        query: List<Float> = queryVector,
    ) = object : KnowledgeEmbeddingGateway {
        override suspend fun resolveForBase(base: KnowledgeBaseEntity): ResolvedEmbeddingModel? = resolve

        override suspend fun requestEmbeddings(
            resolved: ResolvedEmbeddingModel,
            inputs: List<String>,
        ): List<List<Float>> = inputs.map { query }
    }

    private fun tester(gateway: KnowledgeEmbeddingGateway = gateway()) =
        KnowledgeRecallTester(repository, gateway, embeddingDao, itemDao)

    // ------------------------------------------------------------------ 建数据

    private fun seedBase(dimensions: Int = DIMENSIONS, generation: Int = GENERATION) {
        baseDao.rows.value = listOf(
            KnowledgeBaseEntity(
                id = BASE_ID,
                name = "测试库",
                embeddingModelId = resolved.modelId,
                dimensions = dimensions,
                status = KnowledgeBaseEntity.STATUS_IDLE,
                generation = generation,
                createdAt = 1L,
                updatedAt = 1L,
            )
        )
    }

    private fun seedItem(id: String, title: String) {
        itemDao.rows.value = itemDao.rows.value + KnowledgeItemEntity(
            id = id,
            baseId = BASE_ID,
            type = KnowledgeItemEntity.TYPE_NOTE,
            title = title,
            status = KnowledgeItemEntity.STATUS_COMPLETED,
            createdAt = 1L,
            updatedAt = 1L,
        )
    }

    /** 写入一条 chunk + 它的量化向量；[vector] 会先做单位化，方便按角度算分数。 */
    private fun seedChunk(
        chunkId: String,
        itemId: String,
        ordinal: Int,
        vector: List<Float>,
        text: String = "text-$chunkId",
        heading: String? = null,
        generation: Int = GENERATION,
        modelId: String = resolved.modelId,
    ) {
        val chunk = KnowledgeChunkEntity(
            id = chunkId,
            itemId = itemId,
            baseId = BASE_ID,
            ordinal = ordinal,
            text = text,
            tokenEstimate = 4,
            heading = heading,
            contentHash = "hash-$chunkId",
            generation = generation,
            createdAt = 1L,
        )
        store.chunks.value = store.chunks.value + chunk
        val packed = quantizeEmbedding(vector) ?: error("vector must be quantizable")
        store.embeddings.value = store.embeddings.value + KnowledgeEmbeddingEntity(
            chunkId = chunkId,
            modelId = modelId,
            dimensions = packed.third,
            vectorQ = packed.first,
            scale = packed.second,
            contentHash = chunk.contentHash,
            updatedAt = 1L,
        )
    }

    // ------------------------------------------------------------------ 排序

    @Test
    fun `hits are sorted by cosine score descending`() = runTest {
        seedBase()
        seedItem("item-1", "条目一")
        // 与 e0 的余弦：1.0 / 0.707 / 0.0
        seedChunk("c-exact", "item-1", 0, listOf(1f, 0f, 0f, 0f))
        seedChunk("c-diag", "item-1", 1, listOf(1f, 1f, 0f, 0f))
        seedChunk("c-orth", "item-1", 2, listOf(0f, 1f, 0f, 0f))

        val hits = tester().test(BASE_ID, "query", topK = 10)

        assertEquals(listOf("c-exact", "c-diag", "c-orth"), hits.map { it.chunkId })
        assertEquals(1.0f, hits[0].score, 0.02f)
        assertEquals(0.707f, hits[1].score, 0.02f)
        assertEquals(0.0f, hits[2].score, 0.02f)
    }

    @Test
    fun `hit carries item title ordinal heading and text`() = runTest {
        seedBase()
        seedItem("item-1", "我的笔记")
        seedChunk(
            chunkId = "c1",
            itemId = "item-1",
            ordinal = 7,
            vector = listOf(1f, 0f, 0f, 0f),
            text = "分块正文",
            heading = "第一章",
        )

        val hit = tester().test(BASE_ID, "query").single()

        assertEquals("c1", hit.chunkId)
        assertEquals("item-1", hit.itemId)
        assertEquals("我的笔记", hit.itemTitle)
        assertEquals(7, hit.ordinal)
        assertEquals("第一章", hit.heading)
        assertEquals("分块正文", hit.text)
    }

    @Test
    fun `scoreKind is cosine`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(1f, 0f, 0f, 0f))

        val hits = tester().test(BASE_ID, "query")

        assertEquals(KnowledgeRecallTester.SCORE_KIND_COSINE, hits.single().scoreKind)
        assertEquals("cosine", hits.single().scoreKind)
    }

    // ------------------------------------------------------------------ threshold

    @Test
    fun `threshold filters out lower scoring hits`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c-high", "item-1", 0, listOf(1f, 0f, 0f, 0f))
        seedChunk("c-low", "item-1", 1, listOf(1f, 3f, 0f, 0f))

        val all = tester().test(BASE_ID, "query", threshold = 0f)
        assertEquals(2, all.size)

        val filtered = tester().test(BASE_ID, "query", threshold = 0.9f)
        assertEquals(listOf("c-high"), filtered.map { it.chunkId })
    }

    @Test
    fun `threshold equal to a score keeps that hit`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(1f, 0f, 0f, 0f))

        val hits = tester().test(BASE_ID, "query", threshold = 0.99f)

        assertEquals(1, hits.size)
    }

    @Test
    fun `threshold above every score yields empty`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(0f, 1f, 0f, 0f))

        assertEquals(emptyList<KnowledgeRecallHit>(), tester().test(BASE_ID, "query", threshold = 0.5f))
    }

    // ------------------------------------------------------------------ topK

    @Test
    fun `topK truncates the sorted list`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(1f, 0f, 0f, 0f))
        seedChunk("c2", "item-1", 1, listOf(1f, 0.2f, 0f, 0f))
        seedChunk("c3", "item-1", 2, listOf(1f, 0.5f, 0f, 0f))

        // 与 e0 的余弦：1.0 > 0.981 (c2) > 0.894 (c3)。
        val hits = tester().test(BASE_ID, "query", topK = 2)

        assertEquals(2, hits.size)
        assertEquals(listOf("c1", "c2"), hits.map { it.chunkId })
    }

    @Test
    fun `topK larger than candidate count returns every hit`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(1f, 0f, 0f, 0f))

        assertEquals(1, tester().test(BASE_ID, "query", topK = 100).size)
    }

    @Test
    fun `non positive topK yields empty`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(1f, 0f, 0f, 0f))

        assertEquals(emptyList<KnowledgeRecallHit>(), tester().test(BASE_ID, "query", topK = 0))
    }

    // ------------------------------------------------------------------ 空库 / 未配置

    @Test
    fun `unknown base yields empty`() = runTest {
        assertEquals(emptyList<KnowledgeRecallHit>(), tester().test("missing-base", "query"))
    }

    @Test
    fun `base with zero dimensions yields empty`() = runTest {
        seedBase(dimensions = 0)
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(1f, 0f, 0f, 0f))

        assertEquals(emptyList<KnowledgeRecallHit>(), tester().test(BASE_ID, "query"))
    }

    @Test
    fun `base without an embedding model yields empty`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(1f, 0f, 0f, 0f))

        val noModel = gateway(resolve = null)

        assertEquals(emptyList<KnowledgeRecallHit>(), tester(noModel).test(BASE_ID, "query"))
    }

    @Test
    fun `worldbook without bound memory embedding is not recalled and provider is not called`() = runTest {
        val baseId = "55555555-5555-4555-8555-555555555555"
        val book = Lorebook(id = Uuid.parse(baseId), name = "未绑定模型的世界书")
        baseDao.rows.value = listOf(
            KnowledgeBaseEntity(
                id = baseId,
                name = book.name,
                embeddingModelId = null,
                dimensions = DIMENSIONS,
                generation = GENERATION,
                createdAt = 1L,
                updatedAt = 1L,
            )
        )
        var embeddingRequests = 0
        val noModel = object : KnowledgeEmbeddingGateway {
            override suspend fun resolveForBase(base: KnowledgeBaseEntity): ResolvedEmbeddingModel? = null
            override suspend fun requestEmbeddings(
                resolved: ResolvedEmbeddingModel,
                inputs: List<String>,
            ): List<List<Float>> {
                embeddingRequests += 1
                return emptyList()
            }
        }

        assertEquals(
            emptyList<KnowledgeRecallHit>(),
            tester(noModel).testForWorldbook(book, null, "query"),
        )
        assertEquals(0, embeddingRequests)
    }

    @Test
    fun `worldbook recall uses resolved worldbook model space`() = runTest {
        val baseId = "66666666-6666-4666-8666-666666666666"
        val book = Lorebook(id = Uuid.parse(baseId), name = "显式模型世界书")
        baseDao.rows.value = listOf(
            KnowledgeBaseEntity(
                id = baseId,
                name = book.name,
                embeddingModelId = resolved.modelId,
                dimensions = DIMENSIONS,
                generation = GENERATION,
                createdAt = 1L,
                updatedAt = 1L,
            )
        )
        itemDao.rows.value = itemDao.rows.value + KnowledgeItemEntity(
            id = "item-wb",
            baseId = baseId,
            type = KnowledgeItemEntity.TYPE_NOTE,
            title = "世界书条目",
            status = KnowledgeItemEntity.STATUS_COMPLETED,
            createdAt = 1L,
            updatedAt = 1L,
        )
        val packed = quantizeEmbedding(queryVector) ?: error("query vector must be quantizable")
        store.chunks.value = store.chunks.value + KnowledgeChunkEntity(
            id = "chunk-wb",
            itemId = "item-wb",
            baseId = baseId,
            ordinal = 0,
            text = "世界书知识正文",
            tokenEstimate = 4,
            contentHash = "hash-wb",
            generation = GENERATION,
            createdAt = 1L,
        )
        store.embeddings.value = store.embeddings.value + KnowledgeEmbeddingEntity(
            chunkId = "chunk-wb",
            modelId = resolved.modelId,
            dimensions = packed.third,
            vectorQ = packed.first,
            scale = packed.second,
            contentHash = "hash-wb",
            updatedAt = 1L,
        )
        val worldbookGateway = object : KnowledgeEmbeddingGateway {
            override suspend fun resolveForBase(base: KnowledgeBaseEntity) = resolved
            override suspend fun resolveForWorldbook(
                book: Lorebook,
                assistant: me.rerere.rikkahub.data.model.Assistant?,
            ): EmbeddingModelResolution = EmbeddingModelResolution(
                resolved = resolved,
                configuredModelId = resolved.modelId,
                configuredModelValid = true,
                usedFallback = false,
                message = null,
                available = emptyList(),
            )
            override suspend fun requestEmbeddings(
                resolved: ResolvedEmbeddingModel,
                inputs: List<String>,
            ): List<List<Float>> = inputs.map { queryVector }
        }

        val hits = tester(worldbookGateway).testForWorldbook(book, null, "query", topK = 4, threshold = 0.3f)

        assertEquals(listOf("chunk-wb"), hits.map { it.chunkId })
        assertEquals("世界书知识正文", hits.single().text)
    }

    @Test
    fun `worldbook model change triggers rebuild without mixing old vectors`() = runTest {
        val baseId = "77777777-7777-4777-8777-777777777777"
        val book = Lorebook(id = Uuid.parse(baseId), name = "切换模型世界书")
        baseDao.rows.value = listOf(
            KnowledgeBaseEntity(
                id = baseId,
                name = book.name,
                embeddingModelId = resolved.modelId,
                dimensions = DIMENSIONS,
                generation = GENERATION,
                createdAt = 1L,
                updatedAt = 1L,
            )
        )
        itemDao.rows.value = itemDao.rows.value + KnowledgeItemEntity(
            id = "item-old",
            baseId = baseId,
            type = KnowledgeItemEntity.TYPE_NOTE,
            title = "旧索引条目",
            status = KnowledgeItemEntity.STATUS_COMPLETED,
            createdAt = 1L,
            updatedAt = 1L,
        )
        val packed = quantizeEmbedding(queryVector) ?: error("query vector must be quantizable")
        store.chunks.value = store.chunks.value + KnowledgeChunkEntity(
            id = "chunk-old",
            itemId = "item-old",
            baseId = baseId,
            ordinal = 0,
            text = "旧向量正文",
            tokenEstimate = 4,
            contentHash = "hash-old",
            generation = GENERATION,
            createdAt = 1L,
        )
        store.embeddings.value = store.embeddings.value + KnowledgeEmbeddingEntity(
            chunkId = "chunk-old",
            modelId = resolved.modelId,
            dimensions = packed.third,
            vectorQ = packed.first,
            scale = packed.second,
            contentHash = "hash-old",
            updatedAt = 1L,
        )
        val newModel = ResolvedEmbeddingModel(
            providerSetting = ProviderSetting.OpenAI(name = "new-provider"),
            model = Model(modelId = "new-embedding-model", displayName = "new", type = ModelType.EMBEDDING),
        )
        var embeddingRequests = 0
        val changedModels = mutableListOf<String>()
        val changedGateway = object : KnowledgeEmbeddingGateway {
            override suspend fun resolveForBase(base: KnowledgeBaseEntity) = newModel
            override suspend fun resolveForWorldbook(
                book: Lorebook,
                assistant: me.rerere.rikkahub.data.model.Assistant?,
            ): EmbeddingModelResolution = EmbeddingModelResolution(
                resolved = newModel,
                configuredModelId = newModel.modelId,
                configuredModelValid = true,
                usedFallback = false,
                message = null,
                available = emptyList(),
            )
            override suspend fun requestEmbeddings(
                resolved: ResolvedEmbeddingModel,
                inputs: List<String>,
            ): List<List<Float>> {
                embeddingRequests += 1
                return inputs.map { queryVector }
            }
        }

        val hits = tester(changedGateway).testForWorldbook(
            book = book,
            assistant = null,
            query = "query",
            onModelChanged = { changedModels += it.modelId },
        )

        assertTrue(hits.isEmpty())
        assertEquals(0, embeddingRequests)
        assertEquals(listOf(newModel.modelId), changedModels)
    }

    @Test
    fun worldbookBatchSharesQueryVectorsPerModelSpaceAndPreservesOrderAndThresholds() = runTest {
        val baseIds = listOf(
            "11111111-1111-4111-8111-111111111111",
            "22222222-2222-4222-8222-222222222222",
            "33333333-3333-4333-8333-333333333333",
        )
        val alternateModel = ResolvedEmbeddingModel(
            providerSetting = ProviderSetting.OpenAI(name = "alternate-provider"),
            model = Model(modelId = "alternate-embedding-model", displayName = "alternate", type = ModelType.EMBEDDING),
        )
        val models = listOf(resolved, resolved, alternateModel)
        val books = baseIds.mapIndexed { index, id -> Lorebook(id = Uuid.parse(id), name = "book-$index") }
        baseDao.rows.value = baseIds.mapIndexed { index, id ->
            KnowledgeBaseEntity(
                id = id,
                name = "base-$index",
                embeddingModelId = models[index].modelId,
                embeddingProviderId = models[index].providerId,
                dimensions = DIMENSIONS,
                generation = GENERATION,
                createdAt = 1L,
                updatedAt = 1L,
            )
        }
        itemDao.rows.value = itemDao.rows.value + baseIds.mapIndexed { index, id ->
            KnowledgeItemEntity(
                id = "item-$index",
                baseId = id,
                type = KnowledgeItemEntity.TYPE_NOTE,
                title = "item-$index",
                status = KnowledgeItemEntity.STATUS_COMPLETED,
                createdAt = 1L,
                updatedAt = 1L,
            )
        }
        val vectors = listOf(
            listOf(1f, 0f, 0f, 0f),
            listOf(1f, 1f, 0f, 0f),
            listOf(1f, 0f, 0f, 0f),
        )
        baseIds.forEachIndexed { index, baseId ->
            val chunkId = "batch-chunk-$index"
            val chunkText = "batch text $index"
            val chunkHash = "batch-hash-$index"
            store.chunks.value = store.chunks.value + KnowledgeChunkEntity(
                id = chunkId,
                itemId = "item-$index",
                baseId = baseId,
                ordinal = index,
                text = chunkText,
                tokenEstimate = 4,
                contentHash = chunkHash,
                generation = GENERATION,
                createdAt = 1L,
            )
            val packed = quantizeEmbedding(vectors[index]) ?: error("vector must be quantizable")
            store.embeddings.value = store.embeddings.value + KnowledgeEmbeddingEntity(
                chunkId = chunkId,
                modelId = models[index].modelId,
                dimensions = packed.third,
                vectorQ = packed.first,
                scale = packed.second,
                contentHash = chunkHash,
                updatedAt = 1L,
            )
        }
        val requestsByModel = java.util.concurrent.CopyOnWriteArrayList<String>()
        val modelsByBook = books.indices.associate { books[it].id.toString() to models[it] }
        val batchGateway = object : KnowledgeEmbeddingGateway {
            override suspend fun resolveForBase(base: KnowledgeBaseEntity) = modelsByBook[base.id]

            override suspend fun resolveForWorldbook(
                book: Lorebook,
                assistant: me.rerere.rikkahub.data.model.Assistant?,
            ): EmbeddingModelResolution {
                val model = checkNotNull(modelsByBook[book.id.toString()])
                return EmbeddingModelResolution(
                    resolved = model,
                    configuredModelId = model.modelId,
                    configuredModelValid = true,
                    usedFallback = false,
                    message = null,
                    available = emptyList(),
                )
            }

            override suspend fun requestEmbeddings(
                resolved: ResolvedEmbeddingModel,
                inputs: List<String>,
            ): List<List<Float>> {
                requestsByModel += resolved.modelId
                return inputs.map { queryVector }
            }
        }

        val outcomes = tester(batchGateway).testForWorldbooks(
            requests = books.map { book -> WorldbookKnowledgeRecallRequest(book, topK = 1, threshold = 0.8f) },
            assistant = null,
            query = "query",
        )

        assertEquals(listOf(1, 0, 1), outcomes.map { it.hits.size })
        assertEquals(listOf(resolved.modelId, alternateModel.modelId).sorted(), requestsByModel.sorted())
        assertEquals(2, requestsByModel.size)
        assertEquals(listOf("batch-chunk-0", "batch-chunk-2"), outcomes.flatMap { it.hits }.map { it.chunkId })
    }

    @Test
    fun `base without embeddings yields empty`() = runTest {
        seedBase()
        seedItem("item-1", "条目")

        assertEquals(emptyList<KnowledgeRecallHit>(), tester().test(BASE_ID, "query"))
    }

    @Test
    fun `blank query yields empty`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(1f, 0f, 0f, 0f))

        assertEquals(emptyList<KnowledgeRecallHit>(), tester().test(BASE_ID, "   "))
    }

    @Test
    fun `query embedding failure yields empty instead of throwing`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(1f, 0f, 0f, 0f))
        val failing = object : KnowledgeEmbeddingGateway {
            override suspend fun resolveForBase(base: KnowledgeBaseEntity) = resolved

            override suspend fun requestEmbeddings(
                resolved: ResolvedEmbeddingModel,
                inputs: List<String>,
            ): List<List<Float>> = throw IllegalStateException("provider down")
        }

        assertEquals(emptyList<KnowledgeRecallHit>(), tester(failing).test(BASE_ID, "query"))
    }

    @Test
    fun `query vector of the wrong size yields empty`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c1", "item-1", 0, listOf(1f, 0f, 0f, 0f))

        val wrongSize = gateway(query = listOf(1f, 0f))

        assertEquals(emptyList<KnowledgeRecallHit>(), tester(wrongSize).test(BASE_ID, "query"))
    }

    // ------------------------------------------------------------------ 代次 / 模型过滤

    @Test
    fun `embeddings from another generation are ignored`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c-old", "item-1", 0, listOf(1f, 0f, 0f, 0f), generation = GENERATION - 1)
        seedChunk("c-new", "item-1", 1, listOf(1f, 0f, 0f, 0f), generation = GENERATION)

        val hits = tester().test(BASE_ID, "query")

        assertEquals(listOf("c-new"), hits.map { it.chunkId })
    }

    @Test
    fun `embeddings from another model are ignored`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c-other-model", "item-1", 0, listOf(1f, 0f, 0f, 0f), modelId = "other-model")
        seedChunk("c-ours", "item-1", 1, listOf(1f, 0f, 0f, 0f))

        val hits = tester().test(BASE_ID, "query")

        assertEquals(listOf("c-ours"), hits.map { it.chunkId })
    }

    // ------------------------------------------------------------------ 坏数据容错

    @Test
    fun `corrupt vector is skipped instead of crashing`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c-good", "item-1", 0, listOf(1f, 0f, 0f, 0f))
        // 维度声明与实际字节数不符的坏行。
        store.embeddings.value = store.embeddings.value + KnowledgeEmbeddingEntity(
            chunkId = "c-broken",
            modelId = resolved.modelId,
            dimensions = 99,
            vectorQ = Base64.getEncoder().encodeToString(ByteArray(2)),
            scale = 0.5f,
            contentHash = "hash-broken",
            updatedAt = 1L,
        )
        store.chunks.value = store.chunks.value + KnowledgeChunkEntity(
            id = "c-broken",
            itemId = "item-1",
            baseId = BASE_ID,
            ordinal = 1,
            text = "broken",
            tokenEstimate = 1,
            contentHash = "hash-broken",
            generation = GENERATION,
            createdAt = 1L,
        )

        val hits = tester().test(BASE_ID, "query", topK = 10)

        assertEquals(listOf("c-good"), hits.map { it.chunkId })
    }

    @Test
    fun `negative cosine is filtered even when threshold is zero`() = runTest {
        seedBase()
        seedItem("item-1", "条目")
        seedChunk("c-opposite", "item-1", 0, listOf(-1f, 0f, 0f, 0f))

        // §6.3：负数会被阈值 0 天然过滤。
        assertEquals(emptyList<KnowledgeRecallHit>(), tester().test(BASE_ID, "query", threshold = 0f))
    }

    @Test
    fun `ties are broken deterministically by item id then ordinal`() = runTest {
        seedBase()
        seedItem("item-a", "A")
        seedItem("item-b", "B")
        seedChunk("c-b0", "item-b", 0, listOf(1f, 0f, 0f, 0f))
        seedChunk("c-a0", "item-a", 0, listOf(1f, 0f, 0f, 0f))
        seedChunk("c-a1", "item-a", 1, listOf(1f, 0f, 0f, 0f))

        val hits = tester().test(BASE_ID, "query", topK = 10)

        assertEquals(listOf("c-a0", "c-a1", "c-b0"), hits.map { it.chunkId })
    }

    // ------------------------------------------------------------------ 假 DAO

    private class FakeStore {
        val chunks = MutableStateFlow<List<KnowledgeChunkEntity>>(emptyList())
        val embeddings = MutableStateFlow<List<KnowledgeEmbeddingEntity>>(emptyList())
    }

    private class FakeGroupDao : KnowledgeBaseGroupDao {
        override fun listFlow(): Flow<List<KnowledgeBaseGroupEntity>> = MutableStateFlow(emptyList())
        override suspend fun getById(id: String) = null
        override suspend fun maxSortOrder() = -1
        override suspend fun upsert(group: KnowledgeBaseGroupEntity) = Unit
        override suspend fun updateName(id: String, name: String, updatedAt: Long) = Unit
        override suspend fun updateSortOrder(id: String, sortOrder: Int, updatedAt: Long) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private class FakeBindingDao : KnowledgeBaseAssistantDao {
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

    private class FakeBaseDao : KnowledgeBaseDao {
        val rows = MutableStateFlow<List<KnowledgeBaseEntity>>(emptyList())

        override fun listFlow(): Flow<List<KnowledgeBaseEntity>> = rows
        override fun listFlowByGroup(groupId: String): Flow<List<KnowledgeBaseEntity>> =
            rows.map { list -> list.filter { it.groupId == groupId } }

        override suspend fun getById(id: String) = rows.value.firstOrNull { it.id == id }
        override suspend fun upsert(base: KnowledgeBaseEntity) = Unit
        override suspend fun rename(id: String, name: String, updatedAt: Long) = Unit

        override suspend fun move(id: String, groupId: String?, updatedAt: Long) = Unit

        override suspend fun updateRagSettings(
            id: String, chunkSize: Int, chunkOverlap: Int, chunkStrategy: String,
            chunkSeparator: String, topK: Int, threshold: Float, hybridSearch: Boolean, updatedAt: Long,
        ): Int = 1

        override suspend fun updateEmbeddingBinding(id: String, modelId: String, providerId: String, dimensions: Int) = Unit

        override suspend fun hasIncompatibleStagedEmbeddings(baseId: String, generation: Int, modelId: String, dimensions: Int) = false

        override suspend fun writeIndexRun(run: KnowledgeIndexRunEntity) = Unit

        override suspend fun updateStatus(id: String, status: String, updatedAt: Long) = Unit
        override suspend fun updateItemCount(id: String, itemCount: Int, updatedAt: Long) = Unit
        override suspend fun updateGeneration(id: String, generation: Int, updatedAt: Long) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun deleteStaleChunks(baseId: String, generation: Int) = Unit
        override suspend fun deleteItemChunksExceptGeneration(itemId: String, generation: Int) = Unit
        override suspend fun getChunkCountForItemGeneration(itemId: String, generation: Int): Int = 0
        override suspend fun deleteChunksForItem(itemId: String) = Unit
        override suspend fun deleteItem(itemId: String) = Unit
        override suspend fun moveItemChunksToGeneration(itemId: String, generation: Int, activeGeneration: Int) = Unit
        override suspend fun markItemIndexed(itemId: String, activeGeneration: Int, updatedAt: Long) = Unit
    }

    private class FakeItemDao : KnowledgeItemDao {
        override suspend fun deleteBoundItem(itemId: String, baseId: String, assistantId: String, directoryType: String): Int =
            error("Unexpected role-scoped delete in this test")

        val rows = MutableStateFlow<List<KnowledgeItemEntity>>(emptyList())

        override fun listRootFlow(baseId: String): Flow<List<KnowledgeItemEntity>> =
            rows.map { list -> list.filter { it.baseId == baseId && it.parentId == null } }

        override fun listChildFlow(baseId: String, parentId: String): Flow<List<KnowledgeItemEntity>> =
            rows.map { list -> list.filter { it.baseId == baseId && it.parentId == parentId } }

        override fun listByBaseFlow(baseId: String): Flow<List<KnowledgeItemEntity>> =
            rows.map { list -> list.filter { it.baseId == baseId } }

        override suspend fun listByBase(baseId: String): List<KnowledgeItemEntity> =
            rows.value.filter { it.baseId == baseId }

        override suspend fun getById(id: String) = rows.value.firstOrNull { it.id == id }
        override suspend fun listByStatus(baseId: String, statuses: List<String>) =
            rows.value.filter { it.baseId == baseId && it.status in statuses }

        override suspend fun findByContentHash(baseId: String, contentHash: String) =
            rows.value.firstOrNull { it.baseId == baseId && it.contentHash == contentHash }

        override suspend fun countByBase(baseId: String) = rows.value.count { it.baseId == baseId }
        override suspend fun upsert(item: KnowledgeItemEntity) = Unit
        override suspend fun upsertNoteEntity(note: KnowledgeNoteEntity) = Unit
        override suspend fun upsertAll(items: List<KnowledgeItemEntity>) = Unit
        override suspend fun updateStatus(id: String, status: String, updatedAt: Long) = Unit

        override suspend fun updateProgress(
            id: String,
            status: String,
            chunkCount: Int,
            indexedGeneration: Int,
            errorCode: String?,
            errorMessage: String?,
            updatedAt: Long,
        ) = Unit

        override suspend fun delete(id: String) = Unit
        override suspend fun deleteAll(ids: List<String>) = Unit
        override suspend fun deleteChildren(baseId: String, parentId: String) = Unit
        override suspend fun listByIndexedGeneration(baseId: String, generation: Int) =
            emptyList<KnowledgeItemEntity>()
    }

    private class FakeNoteDao : KnowledgeNoteDao {
        override suspend fun upsert(note: KnowledgeNoteEntity) = Unit
        override suspend fun getByItemId(itemId: String) = null
        override suspend fun delete(itemId: String) = Unit
    }

    private class FakeSnapshotDao : KnowledgeUrlSnapshotDao {
        override suspend fun upsert(snapshot: KnowledgeUrlSnapshotEntity) = Unit
        override suspend fun getByItemId(itemId: String) = null
        override suspend fun delete(itemId: String) = Unit
    }

    private class FakeChunkDao : KnowledgeChunkDao {
        override suspend fun insertAll(chunks: List<KnowledgeChunkEntity>) = Unit
        override suspend fun listByBaseGeneration(baseId: String, generation: Int) = emptyList<KnowledgeChunkEntity>()
        override suspend fun listByItem(itemId: String) = emptyList<KnowledgeChunkEntity>()
        override suspend fun listByItemAndGeneration(itemId: String, generation: Int) =
            emptyList<KnowledgeChunkEntity>()
        override suspend fun countByBase(baseId: String, generation: Int) = 0
        override suspend fun deleteByItemAndGeneration(itemId: String, generation: Int) = Unit
        override suspend fun deleteByBaseGeneration(baseId: String, generation: Int) = Unit
        override suspend fun deleteByBaseExceptGeneration(baseId: String, generation: Int) = Unit
        override suspend fun deleteByBase(baseId: String) = Unit
    }

    private inner class FakeEmbeddingDao : KnowledgeEmbeddingDao {
        override suspend fun insertAll(embeddings: List<KnowledgeEmbeddingEntity>) = Unit

        override suspend fun listByBase(
            baseId: String,
            generation: Int,
            modelId: String,
        ): List<KnowledgeEmbeddingRow> {
            val chunkById = store.chunks.value
                .filter { it.baseId == baseId && it.generation == generation }
                .associateBy { it.id }
            return store.embeddings.value
                .filter { it.modelId == modelId && it.chunkId in chunkById }
                .map { embedding ->
                    val chunk = chunkById.getValue(embedding.chunkId)
                    KnowledgeEmbeddingRow(
                        embedding = embedding,
                        text = chunk.text,
                        itemId = chunk.itemId,
                        baseId = chunk.baseId,
                        ordinal = chunk.ordinal,
                        heading = chunk.heading,
                    )
                }
        }

        override suspend fun countByBase(baseId: String, generation: Int) = 0
        override suspend fun deleteByChunkIds(chunkIds: List<String>) = Unit
        override suspend fun deleteByBaseGeneration(baseId: String, generation: Int) = Unit
    }

    private class FakeRunDao : KnowledgeIndexRunDao {
        override suspend fun upsert(run: KnowledgeIndexRunEntity) = Unit
        override suspend fun getActiveByBase(baseId: String) = null
        override suspend fun listByBase(baseId: String) = emptyList<KnowledgeIndexRunEntity>()
        override suspend fun deleteByBase(baseId: String) = Unit
    }
}
