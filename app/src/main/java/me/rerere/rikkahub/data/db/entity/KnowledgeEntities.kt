package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 知识库的数据模型（P1），字段与索引逐条对齐 `docs/knowledge-base-design.md` §3.2。
 *
 * 与 `memory_embeddings` 的边界：知识库的向量、分块、召回入口全部独立，不复用普通模式记忆的任何表。
 * 大字段（笔记正文）单独放 [KnowledgeNoteEntity]，列表查询不会把它读出来。
 */

/** 知识库分组（文件夹）。删除分组时库不删，`knowledge_base.group_id` 置空落到「未分组」。 */
@Entity(
    tableName = "knowledge_base_group",
    indices = [Index("sort_order")],
)
data class KnowledgeBaseGroupEntity(
    @PrimaryKey
    @ColumnInfo("id")
    val id: String,
    @ColumnInfo("name")
    val name: String,
    @ColumnInfo("sort_order", defaultValue = "0")
    val sortOrder: Int = 0,
    @ColumnInfo("created_at")
    val createdAt: Long,
    @ColumnInfo("updated_at")
    val updatedAt: Long,
)

/**
 * 一个知识库。`generation` 是当前有效索引代次：重建索引时新代次的 chunk 写完后才切换，
 * 旧代次的 chunk / embedding 在同一个事务里删除（见 [me.rerere.rikkahub.data.db.dao.KnowledgeBaseDao.switchGeneration]）。
 *
 * `item_count` 是冗余计数，列表页不再聚合；由 [me.rerere.rikkahub.data.repository.KnowledgeRepository] 在条目增删后刷新。
 */
@Entity(
    tableName = "knowledge_base",
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeBaseGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["group_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("group_id"), Index("updated_at")],
)
data class KnowledgeBaseEntity(
    @PrimaryKey
    @ColumnInfo("id")
    val id: String,
    @ColumnInfo("name")
    val name: String,
    @ColumnInfo("group_id")
    val groupId: String? = null,
    @ColumnInfo("embedding_model_id")
    val embeddingModelId: String? = null,
    @ColumnInfo("embedding_provider_id")
    val embeddingProviderId: String? = null,
    @ColumnInfo("dimensions", defaultValue = "0")
    val dimensions: Int = 0,
    @ColumnInfo("chunk_size", defaultValue = "1024")
    val chunkSize: Int = DEFAULT_CHUNK_SIZE,
    @ColumnInfo("chunk_overlap", defaultValue = "200")
    val chunkOverlap: Int = DEFAULT_CHUNK_OVERLAP,
    @ColumnInfo("chunk_strategy", defaultValue = CHUNK_STRATEGY_STRUCTURED)
    val chunkStrategy: String = CHUNK_STRATEGY_STRUCTURED,
    @ColumnInfo("chunk_separator", defaultValue = DEFAULT_CHUNK_SEPARATOR)
    val chunkSeparator: String = DEFAULT_CHUNK_SEPARATOR,
    @ColumnInfo("top_k", defaultValue = "6")
    val topK: Int = DEFAULT_TOP_K,
    @ColumnInfo("threshold", defaultValue = "0.0")
    val threshold: Float = 0f,
    @ColumnInfo("hybrid_search", defaultValue = "0")
    val hybridSearch: Boolean = false,
    @ColumnInfo("status", defaultValue = STATUS_IDLE)
    val status: String = STATUS_IDLE,
    @ColumnInfo("generation", defaultValue = "0")
    val generation: Int = 0,
    @ColumnInfo("item_count", defaultValue = "0")
    val itemCount: Int = 0,
    @ColumnInfo("created_at")
    val createdAt: Long,
    @ColumnInfo("updated_at")
    val updatedAt: Long,
) {
    companion object {
        const val STATUS_IDLE = "idle"
        const val STATUS_INDEXING = "indexing"
        const val STATUS_FAILED = "failed"

        const val CHUNK_STRATEGY_STRUCTURED = "structured"
        const val CHUNK_STRATEGY_DELIMITER = "delimiter"

        const val DEFAULT_CHUNK_SIZE = 1024
        const val DEFAULT_CHUNK_OVERLAP = 200
        const val DEFAULT_CHUNK_SEPARATOR = "\n\n"
        const val DEFAULT_TOP_K = 6
    }
}

/**
 * 条目：文件 / 笔记 / 链接 / 目录。
 *
 * `parent_id` 自引用，NULL 表示库根；删除目录条目时子条目由外键 CASCADE 一并删除。
 * 目录条目本身不产生 chunk，只做容器。正文不在这张表里（见 [KnowledgeNoteEntity]），所以列表查询可以放心 `SELECT *`。
 */
@Entity(
    tableName = "knowledge_item",
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeBaseEntity::class,
            parentColumns = ["id"],
            childColumns = ["base_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = KnowledgeItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["parent_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("base_id", "parent_id"),
        Index("base_id", "content_hash"),
        Index("base_id", "status"),
        Index("parent_id"),
    ],
)
data class KnowledgeItemEntity(
    @PrimaryKey
    @ColumnInfo("id")
    val id: String,
    @ColumnInfo("base_id")
    val baseId: String,
    @ColumnInfo("parent_id")
    val parentId: String? = null,
    @ColumnInfo("type")
    val type: String,
    @ColumnInfo("title")
    val title: String,
    @ColumnInfo("source_uri")
    val sourceUri: String? = null,
    @ColumnInfo("relative_path")
    val relativePath: String? = null,
    @ColumnInfo("mime")
    val mime: String? = null,
    @ColumnInfo("size_bytes", defaultValue = "0")
    val sizeBytes: Long = 0L,
    @ColumnInfo("content_hash")
    val contentHash: String? = null,
    @ColumnInfo("status", defaultValue = STATUS_IDLE)
    val status: String = STATUS_IDLE,
    @ColumnInfo("error_code")
    val errorCode: String? = null,
    @ColumnInfo("error_message")
    val errorMessage: String? = null,
    @ColumnInfo("chunk_count", defaultValue = "0")
    val chunkCount: Int = 0,
    @ColumnInfo("indexed_generation", defaultValue = "0")
    val indexedGeneration: Int = 0,
    @ColumnInfo("sort_order", defaultValue = "0")
    val sortOrder: Int = 0,
    @ColumnInfo("created_at")
    val createdAt: Long,
    @ColumnInfo("updated_at")
    val updatedAt: Long,
) {
    companion object {
        const val TYPE_FILE = "file"
        const val TYPE_NOTE = "note"
        const val TYPE_URL = "url"
        const val TYPE_DIRECTORY = "directory"

        const val STATUS_IDLE = "idle"
        const val STATUS_PARSING = "parsing"
        const val STATUS_CHUNKING = "chunking"
        const val STATUS_EMBEDDING = "embedding"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_FAILED = "failed"
        const val STATUS_DELETING = "deleting"
    }
}

/**
 * 笔记正文，与条目一对零一。单独成表，避免条目列表查询把大字段读进内存。
 * 正文上限见 [MAX_MARKDOWN_LENGTH]，由 UI 层在保存前校验。
 */
@Entity(
    tableName = "knowledge_note",
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["item_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class KnowledgeNoteEntity(
    @PrimaryKey
    @ColumnInfo("item_id")
    val itemId: String,
    @ColumnInfo("markdown")
    val markdown: String,
    @ColumnInfo("updated_at")
    val updatedAt: Long,
) {
    companion object {
        /** 与 Cherry 对齐的正文上限。 */
        const val MAX_MARKDOWN_LENGTH = 1_000_000
    }
}

/** 链接条目抓取到的快照，与条目一对零一。 */
@Entity(
    tableName = "knowledge_url_snapshot",
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["item_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class KnowledgeUrlSnapshotEntity(
    @PrimaryKey
    @ColumnInfo("item_id")
    val itemId: String,
    @ColumnInfo("url")
    val url: String,
    @ColumnInfo("title")
    val title: String? = null,
    @ColumnInfo("markdown_path")
    val markdownPath: String? = null,
    @ColumnInfo("content_hash")
    val contentHash: String? = null,
    @ColumnInfo("fetched_at")
    val fetchedAt: Long? = null,
    @ColumnInfo("http_status")
    val httpStatus: Int? = null,
    @ColumnInfo("failure_reason")
    val failureReason: String? = null,
)

/**
 * 分块。`base_id` 是冗余列，便于按库扫描/删除而不 JOIN。
 * `generation` 标记所属索引代次，重建索引时新旧代次并存，提交后旧代次整体删除。
 *
 * 唯一索引必须带 `generation`：同一 `(item_id, ordinal)` 在重建时会同时存在于旧代次与新代次，
 * 唯一性只在「同一个代次内」成立。写成 `(item_id, ordinal)` 会逼着写入方先删掉旧代次的 chunk，
 * 而旧代次在 `switchGeneration` 提交前必须一直可检索（见 `KnowledgeIndexWorker` 的类注释）。
 * `(item_id, generation, ordinal)` 的最左前缀已能服务 `WHERE item_id = ?`，不再单独建 `item_id` 索引。
 */
@Entity(
    tableName = "knowledge_chunk",
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["item_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["item_id", "generation", "ordinal"], unique = true),
        Index("base_id", "generation"),
        Index("base_id", "content_hash"),
    ],
)
data class KnowledgeChunkEntity(
    @PrimaryKey
    @ColumnInfo("id")
    val id: String,
    @ColumnInfo("item_id")
    val itemId: String,
    @ColumnInfo("base_id")
    val baseId: String,
    @ColumnInfo("ordinal")
    val ordinal: Int,
    @ColumnInfo("text")
    val text: String,
    @ColumnInfo("token_estimate")
    val tokenEstimate: Int,
    @ColumnInfo("start_offset", defaultValue = "0")
    val startOffset: Int = 0,
    @ColumnInfo("end_offset", defaultValue = "0")
    val endOffset: Int = 0,
    @ColumnInfo("heading")
    val heading: String? = null,
    @ColumnInfo("content_hash")
    val contentHash: String,
    @ColumnInfo("generation", defaultValue = "0")
    val generation: Int = 0,
    @ColumnInfo("created_at")
    val createdAt: Long,
)

/**
 * 分块向量。字段形状与 `memory_embeddings` 几乎一致是故意的，可直接复用同一套 Int8 量化/反量化，
 * 但表、DAO、召回入口全部独立（见设计文档 §4 的隔离要求）。
 */
@Entity(
    tableName = "knowledge_embedding",
    primaryKeys = ["chunk_id", "model_id"],
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeChunkEntity::class,
            parentColumns = ["id"],
            childColumns = ["chunk_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("model_id"), Index("model_id", "content_hash")],
)
data class KnowledgeEmbeddingEntity(
    @ColumnInfo("chunk_id")
    val chunkId: String,
    @ColumnInfo("model_id")
    val modelId: String,
    @ColumnInfo("dimensions")
    val dimensions: Int,
    @ColumnInfo("vector_q")
    val vectorQ: String,
    @ColumnInfo("scale")
    val scale: Float,
    @ColumnInfo("content_hash")
    val contentHash: String,
    @ColumnInfo("updated_at")
    val updatedAt: Long,
)

/** 索引任务的进度持久化，进程被杀后可按 [KnowledgeIndexRunEntity.phase] 续跑。 */
@Entity(
    tableName = "knowledge_index_run",
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeBaseEntity::class,
            parentColumns = ["id"],
            childColumns = ["base_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("base_id", "generation")],
)
data class KnowledgeIndexRunEntity(
    @PrimaryKey
    @ColumnInfo("id")
    val id: String,
    @ColumnInfo("base_id")
    val baseId: String,
    @ColumnInfo("generation")
    val generation: Int,
    @ColumnInfo("phase")
    val phase: String,
    @ColumnInfo("total_items", defaultValue = "0")
    val totalItems: Int = 0,
    @ColumnInfo("done_items", defaultValue = "0")
    val doneItems: Int = 0,
    @ColumnInfo("failed_items", defaultValue = "0")
    val failedItems: Int = 0,
    @ColumnInfo("current_item_id")
    val currentItemId: String? = null,
    @ColumnInfo("cancel_requested", defaultValue = "0")
    val cancelRequested: Boolean = false,
    @ColumnInfo("started_at")
    val startedAt: Long,
    @ColumnInfo("finished_at")
    val finishedAt: Long? = null,
    @ColumnInfo("error_message")
    val errorMessage: String? = null,
) {
    companion object {
        const val PHASE_PREPARE = "prepare"
        const val PHASE_PARSE = "parse"
        const val PHASE_CHUNK = "chunk"
        const val PHASE_EMBED = "embed"
        const val PHASE_COMMIT = "commit"
    }
}

/**
 * 知识库 ↔ 角色绑定（多对多）。
 *
 * 为什么用关联表而不是 `knowledge_base.assistant_ids` JSON 列：
 * - 工具侧每次调用都要「按 assistantId 查它能访问哪些库」，关联表一条 `WHERE assistant_id = ?` 就够，
 *   JSON 列只能全表扫再在内存里解析；
 * - 反过来「这个库绑了哪些角色」在知识库设置页要展示，同样是一次索引查找；
 * - 角色被删除时清理由一次 `DELETE WHERE assistant_id = ?` 完成，不需要读-改-写 JSON。
 *
 * `assistant_id` **没有外键**：角色存在 DataStore 的设置 JSON 里（`Settings.assistants`），
 * 不在数据库里，没有可引用的父表。孤儿行由 `KnowledgeRepository.pruneAssistantBindings()`
 * 在应用启动时按当前角色列表清理。
 *
 * `base_id` 有外键 + CASCADE：删库时绑定自动消失。
 */
@Entity(
    tableName = "knowledge_base_assistant",
    primaryKeys = ["base_id", "assistant_id"],
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeBaseEntity::class,
            parentColumns = ["id"],
            childColumns = ["base_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("assistant_id")],
)
data class KnowledgeBaseAssistantEntity(
    @ColumnInfo("base_id")
    val baseId: String,
    @ColumnInfo("assistant_id")
    val assistantId: String,
    @ColumnInfo("created_at")
    val createdAt: Long,
)

/** 向量 + 它所属分块的正文，召回时直接拿文本，不用再查一次 chunk。 */
data class KnowledgeEmbeddingRow(
    @Embedded
    val embedding: KnowledgeEmbeddingEntity,
    @ColumnInfo("text")
    val text: String,
    @ColumnInfo("item_id")
    val itemId: String,
    @ColumnInfo("base_id")
    val baseId: String,
    @ColumnInfo("ordinal")
    val ordinal: Int,
    @ColumnInfo("heading")
    val heading: String?,
)
