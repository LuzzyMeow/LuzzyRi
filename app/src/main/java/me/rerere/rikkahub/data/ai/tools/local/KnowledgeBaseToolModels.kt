package me.rerere.rikkahub.data.ai.tools.local

import me.rerere.rikkahub.data.knowledge.AvailableEmbeddingModel
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallDiagnosis
import java.io.File

/** A source file resolved from a workspace path / upload / content URI. */
data class KnowledgeImportSource(
    val file: File,
    val displayName: String,
    val mime: String? = null,
    val sourceUri: String? = null,
)

fun interface KnowledgeImportFileResolver {
    suspend fun resolve(path: String): KnowledgeImportSource?
}

/** Result of importing one file into a bound library. */
data class KnowledgeImportOutcome(
    val itemId: String,
    val title: String,
    val status: String,
    val duplicate: Boolean,
    val chunkCount: Int,
    val mime: String?,
    val sizeBytes: Long,
    val relativePath: String?,
    val sourceUri: String?,
    val message: String? = null,
)

data class KnowledgeIndexRunSnapshot(
    val id: String,
    val generation: Int,
    val phase: String,
    val state: String,
    val totalItems: Int,
    val doneItems: Int,
    val failedItems: Int,
    val currentItemId: String?,
    val errorMessage: String?,
    val startedAt: Long,
    val finishedAt: Long?,
) {
    val progressPercent: Int
        get() = if (totalItems <= 0) 0 else ((doneItems + failedItems) * 100 / totalItems).coerceIn(0, 100)
}

data class KnowledgeItemSnapshot(
    val itemId: String,
    val title: String,
    val type: String,
    val status: String,
    val phase: String,
    val chunkCount: Int,
    val indexedGeneration: Int,
    val errorCode: String?,
    val errorMessage: String?,
    val mime: String?,
    val sizeBytes: Long,
    val sourceUri: String?,
    val relativePath: String?,
    val parentId: String?,
    val updatedAt: Long,
)

data class KnowledgeJobStatus(
    val baseId: String,
    val baseName: String,
    val baseStatus: String,
    val activeGeneration: Int,
    val stagedGeneration: Int?,
    val dimensions: Int,
    val chunkCount: Int,
    val itemCount: Int,
    val embeddingModelId: String?,
    val embeddingModelResolvedId: String?,
    val embeddingModelLabel: String?,
    val embeddingModelValid: Boolean,
    val embeddingFallbackUsed: Boolean,
    val embeddingMessage: String?,
    val availableModels: List<AvailableEmbeddingModel>,
    val run: KnowledgeIndexRunSnapshot?,
    val recentRuns: List<KnowledgeIndexRunSnapshot>,
    val workState: String?,
    val itemStatusCounts: Map<String, Int>,
    val items: List<KnowledgeItemSnapshot>? = null,
)

data class KnowledgeChunkView(
    val chunkId: String,
    val ordinal: Int,
    val heading: String?,
    val text: String?,
    val tokenEstimate: Int,
    val startOffset: Int,
    val endOffset: Int,
    val contentHash: String,
)

data class KnowledgeItemChunksView(
    val item: KnowledgeItemSnapshot,
    val generation: Int,
    val indexed: Boolean,
    val totalChunks: Int,
    val offset: Int,
    val limit: Int,
    val chunks: List<KnowledgeChunkView>,
    val previewText: String? = null,
    val previewError: String? = null,
    val previewTruncated: Boolean = false,
)

data class KnowledgeLibrarySummary(
    val baseId: String,
    val name: String,
    val bound: Boolean,
    val status: String,
    val itemCount: Int,
    val generation: Int,
    val dimensions: Int,
    val embeddingModelId: String?,
    val updatedAt: Long,
)

data class KnowledgeLibraryManageResult(
    val action: String,
    val baseId: String? = null,
    val name: String? = null,
    val bound: Boolean = false,
    val deleted: Boolean = false,
    val libraries: List<KnowledgeLibrarySummary> = emptyList(),
    val message: String? = null,
)
