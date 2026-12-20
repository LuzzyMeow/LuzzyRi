package me.rerere.rikkahub.data.knowledge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseDao
import me.rerere.rikkahub.data.db.dao.KnowledgeEmbeddingDao
import me.rerere.rikkahub.data.db.dao.KnowledgeItemDao
import me.rerere.rikkahub.data.db.entity.KnowledgeEmbeddingRow
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.cosineSimilarity
import me.rerere.rikkahub.data.repository.KnowledgeRepository

/** 召回测试的一条命中（`docs/knowledge-base-design.md` §6.5）。 */
data class KnowledgeRecallHit(
    val chunkId: String,
    val itemId: String,
    val itemTitle: String,
    val ordinal: Int,
    val heading: String?,
    val text: String,
    val score: Float,
    /** `cosine` / `rrf`，UI 要能区分量纲（§6.5）。P1 只会产出 `cosine`。 */
    val scoreKind: String,
)

/** Read-only diagnostics for a library's recall readiness. */
data class KnowledgeRecallDiagnosis(
    val baseExists: Boolean,
    val baseName: String? = null,
    val configuredModelId: String? = null,
    val resolvedModelId: String? = null,
    val resolvedModelLabel: String? = null,
    val configuredModelValid: Boolean = false,
    val usedFallback: Boolean = false,
    val dimensions: Int = 0,
    val generation: Int = 0,
    val vectorCount: Int = 0,
    val availableModels: List<AvailableEmbeddingModel> = emptyList(),
    val reason: String? = null,
) {
    val ready: Boolean get() = baseExists && reason == null
}

/**
 * 知识库召回测试（P1 纯向量内存余弦，§6.3 / §6.5）。
 *
 * 严格只读：不写库、不写记忆、不产生审计节点、不创建聊天 UI 节点。
 * 与 `MemoryFileRecall.runMemoryRecallTest()` 完全独立，不共用函数（§6.5 明确要求）。
 *
 * 依赖形状：库级配置走 [repository]（`getBase` 拿到 `generation` / `dimensions` / 模型 ID），
 * 向量与条目标题直接走两个只读 DAO——`KnowledgeRepository` 目前没有「按库取 embedding 行」的公开方法，
 * 而本次改动不允许修改已有文件，因此不从 Repository 上开新口子。
 */
class KnowledgeRecallTester(
    private val repository: KnowledgeRepository,
    private val resolver: KnowledgeEmbeddingGateway,
    private val embeddingDao: KnowledgeEmbeddingDao,
    private val itemDao: KnowledgeItemDao,
    private val baseDao: KnowledgeBaseDao? = null,
) {
    companion object {
        private const val TAG = "KnowledgeRecallTester"

        /** §6.3：超过这个规模就该分批流式打分；这里直接按批载入，避免后期返工。 */
        const val SCORE_BATCH_SIZE = 2000

        /** P1 只有纯向量余弦，量纲固定。 */
        const val SCORE_KIND_COSINE = "cosine"
    }

    /**
     * Explain why recall may fail without touching the network. Used by the recall sheet and by
     * `kb_search` / `kb_recall_test` diagnostics.
     */
    suspend fun diagnose(baseId: String): KnowledgeRecallDiagnosis = withContext(Dispatchers.IO) {
        val base = repository.getBase(baseId) ?: return@withContext KnowledgeRecallDiagnosis(
            baseExists = false,
            reason = "Library not found",
        )
        val resolution = resolver.resolveForBaseDetailed(base)
        val resolved = resolution.resolved
        val vectorCount = if (base.generation > 0) {
            runCatching { embeddingDao.countByBase(baseId, base.generation) }.getOrDefault(0)
        } else 0
        val reason = when {
            resolved == null -> resolution.message ?: "No usable embedding model is configured."
            base.dimensions <= 0 -> "This library has no indexed vectors yet. Rebuild or import an item first."
            vectorCount <= 0 -> "The active index generation has no vectors. Rebuild the library index."
            !resolution.configuredModelValid || resolution.usedFallback -> {
                "The library's embedding model binding is invalid; using ${resolved.modelId} as fallback. " +
                    "Rebuild the library index to switch vector spaces."
            }
            else -> null
        }
        KnowledgeRecallDiagnosis(
            baseExists = true,
            baseName = base.name,
            configuredModelId = base.embeddingModelId,
            resolvedModelId = resolved?.modelId,
            resolvedModelLabel = resolved?.let {
                "${it.providerSetting.name} / ${it.model.displayName.ifBlank { it.model.modelId }}"
            },
            configuredModelValid = resolution.configuredModelValid,
            usedFallback = resolution.usedFallback,
            dimensions = base.dimensions,
            generation = base.generation,
            vectorCount = vectorCount,
            availableModels = resolution.available,
            reason = reason,
        )
    }

    /**
     * 世界书专用诊断：按世界书绑定与记忆设置解析模型，不自动切换到 Gemini 首选。
     */
    suspend fun diagnoseForWorldbook(
        book: Lorebook,
        assistant: Assistant? = null,
    ): KnowledgeRecallDiagnosis = withContext(Dispatchers.IO) {
        val baseId = book.id.toString()
        val base = repository.getBase(baseId) ?: return@withContext KnowledgeRecallDiagnosis(
            baseExists = false,
            reason = "世界书「${book.name}」尚未建立知识内容库（base 不存在）",
        )
        val resolution = resolver.resolveForWorldbook(book, assistant)
        val resolved = resolution.resolved
        val vectorCount = if (base.generation > 0) {
            runCatching { embeddingDao.countByBase(baseId, base.generation) }.getOrDefault(0)
        } else 0
        val reason = when {
            resolved == null -> resolution.message ?: "没有可用的嵌入模型"
            base.dimensions <= 0 -> "世界书知识内容尚未建立索引"
            vectorCount <= 0 -> "当前索引代次没有向量，请重建索引"
            base.embeddingModelId != resolved.modelId -> {
                "当前索引向量空间与解析出的嵌入模型不一致（索引模型 ${base.embeddingModelId ?: "未知"}，当前 ${resolved.modelId}）；请重建索引"
            }
            !resolution.configuredModelValid -> resolution.message ?: "嵌入模型绑定无效"
            else -> null
        }
        KnowledgeRecallDiagnosis(
            baseExists = true,
            baseName = base.name,
            configuredModelId = resolution.configuredModelId,
            resolvedModelId = resolved?.modelId,
            resolvedModelLabel = resolved?.let {
                "${it.providerSetting.name} / ${it.model.displayName.ifBlank { it.model.modelId }}"
            },
            configuredModelValid = resolution.configuredModelValid,
            usedFallback = resolution.usedFallback,
            dimensions = base.dimensions,
            generation = base.generation,
            vectorCount = vectorCount,
            availableModels = resolution.available,
            reason = reason,
        )
    }

    /**
     * 世界书召回：使用与世界书/记忆设置一致的模型空间，并在需要时把解析结果同步到 knowledge_base。
     */
    suspend fun testForWorldbook(
        book: Lorebook,
        assistant: Assistant? = null,
        query: String,
        topK: Int = book.knowledgeTopK,
        threshold: Float = book.knowledgeThreshold,
        syncBinding: Boolean = true,
        onModelChanged: suspend (ResolvedEmbeddingModel) -> Unit = {},
    ): List<KnowledgeRecallHit> = withContext(Dispatchers.IO) {
        val baseId = book.id.toString()
        if (query.isBlank() || topK <= 0) return@withContext emptyList()
        val base = repository.getBase(baseId) ?: return@withContext emptyList()
        val resolution = resolver.resolveForWorldbook(book, assistant)
        val resolved = resolution.resolved ?: run {
            Logging.log(TAG, "世界书 $baseId 没有可用嵌入模型：${resolution.message}")
            return@withContext emptyList()
        }
        if (base.embeddingModelId != resolved.modelId) {
            // 向量空间按模型区分：先同步 knowledge_base 绑定，再触发重建；绝不混用旧向量。
            Logging.log(TAG, "世界书 $baseId 需要重建索引：索引模型=${base.embeddingModelId}，当前=${resolved.modelId}")
            if (syncBinding) {
                runCatching {
                    repository.syncWorldbookEmbeddingBinding(baseId, resolved.modelId, resolved.providerId)
                }.onFailure { Logging.log(TAG, "同步世界书嵌入绑定失败：${it.message}") }
                if (base.dimensions > 0 || base.generation > 0) {
                    runCatching { onModelChanged(resolved) }
                }
            }
            return@withContext emptyList()
        }
        if (base.dimensions <= 0 || base.generation <= 0) return@withContext emptyList()
        if (syncBinding && base.embeddingProviderId != resolved.providerId) {
            runCatching {
                repository.updateEmbeddingBinding(baseId, resolved.modelId, resolved.providerId, base.dimensions)
            }
        }
        val queryVector = runCatching {
            resolver.requestEmbeddings(resolved, listOf(query)).firstOrNull()?.toFloatArray()
        }.onFailure {
            Logging.log(TAG, "世界书查询向量化失败：${it.message}")
        }.getOrNull() ?: return@withContext emptyList()
        if (queryVector.isEmpty() || queryVector.size != base.dimensions) return@withContext emptyList()
        val rows = embeddingDao.listByBase(baseId, base.generation, resolved.modelId)
        if (rows.isEmpty()) return@withContext emptyList()
        val scored = ArrayList<ScoredRow>(rows.size)
        rows.chunked(SCORE_BATCH_SIZE).forEach { batch ->
            batch.forEach { row ->
                val vector = decodeVector(row)
                if (vector.isEmpty() || vector.size != queryVector.size) return@forEach
                val score = cosineSimilarity(queryVector, vector)
                if (!score.isFinite() || score < 0f) return@forEach
                if (threshold > 0f && score < threshold) return@forEach
                scored += ScoredRow(row = row, score = score)
            }
        }
        scored.sortedWith(
            compareByDescending<ScoredRow> { it.score }
                .thenBy { it.row.itemId }
                .thenBy { it.row.ordinal }
        ).take(topK).map { it.toRecallHit() }
    }

    /**
     * 用 [query] 在 [baseId] 里做一次向量召回。
     *
     * @param threshold 作用于最终分数；`0`（默认）表示不过滤（§6.3）。
     * @return 按分数降序、最多 [topK] 条；库未配置嵌入模型 / 维度为 0 / 无向量时返回空列表，不抛异常。
     */
    suspend fun test(
        baseId: String,
        query: String,
        topK: Int = 6,
        threshold: Float = 0f,
    ): List<KnowledgeRecallHit> = withContext(Dispatchers.IO) {
        if (query.isBlank() || topK <= 0) return@withContext emptyList()

        val base = repository.getBase(baseId) ?: return@withContext emptyList()
        // §6.5：dimensions == 0 表示库里没有可用向量，直接返回空（不抛异常）。
        if (base.dimensions <= 0) return@withContext emptyList()

        val resolved = resolver.resolveForBase(base) ?: run {
            Logging.log(TAG, "库 $baseId 没有可用的嵌入模型，跳过召回测试")
            return@withContext emptyList()
        }

        val queryVector = runCatching {
            resolver.requestEmbeddings(resolved, listOf(query)).firstOrNull()?.toFloatArray()
        }.onFailure {
            Logging.log(TAG, "查询向量化失败：${it.message}")
        }.getOrNull() ?: return@withContext emptyList()

        if (queryVector.isEmpty() || queryVector.size != base.dimensions) return@withContext emptyList()

        val rows = embeddingDao.listByBase(baseId, base.generation, resolved.modelId)
        if (rows.isEmpty()) return@withContext emptyList()

        val scored = ArrayList<ScoredRow>(rows.size)
        rows.chunked(SCORE_BATCH_SIZE).forEach { batch ->
            batch.forEach { row ->
                val vector = decodeVector(row)
                if (vector.isEmpty() || vector.size != queryVector.size) return@forEach
                val score = cosineSimilarity(queryVector, vector)
                // cosineSimilarity 在维度不符 / 零向量时返回 -1，那不是有效分数。
                if (!score.isFinite() || score < 0f) return@forEach
                if (threshold > 0f && score < threshold) return@forEach
                scored += ScoredRow(row = row, score = score)
            }
        }

        scored
            .sortedWith(
                compareByDescending<ScoredRow> { it.score }
                    .thenBy { it.row.itemId }
                    .thenBy { it.row.ordinal }
            )
            .take(topK)
            .map { hit -> hit.toRecallHit() }
    }

    private data class ScoredRow(
        val row: KnowledgeEmbeddingRow,
        val score: Float,
    )

    private suspend fun ScoredRow.toRecallHit(): KnowledgeRecallHit = KnowledgeRecallHit(
        chunkId = row.embedding.chunkId,
        itemId = row.itemId,
        // 标题只用于展示，查不到时给空串而不是失败。
        itemTitle = runCatching { itemDao.getById(row.itemId)?.title }.getOrNull().orEmpty(),
        ordinal = row.ordinal,
        heading = row.heading,
        text = row.text,
        score = score,
        scoreKind = SCORE_KIND_COSINE,
    )

    /**
     * 反量化一条存储的向量。
     *
     * 校验语义与 `RpMemory.dequantizeEmbedding` 一致（scale 必须有限且 > 0、字节数必须等于维度），
     * 但那个函数以 `RpMemoryEntry` 为入参，这里读的是 `KnowledgeEmbeddingEntity`，无法复用。
     */
    private fun decodeVector(row: KnowledgeEmbeddingRow): FloatArray {
        val embedding = row.embedding
        if (embedding.dimensions <= 0) return FloatArray(0)
        if (!embedding.scale.isFinite() || embedding.scale <= 0f) return FloatArray(0)
        return runCatching {
            val bytes = java.util.Base64.getDecoder().decode(embedding.vectorQ)
            if (bytes.size != embedding.dimensions) return FloatArray(0)
            FloatArray(bytes.size) { index -> bytes[index] * embedding.scale }
                .takeIf { values -> values.all { it.isFinite() } } ?: FloatArray(0)
        }.getOrDefault(FloatArray(0))
    }
}
