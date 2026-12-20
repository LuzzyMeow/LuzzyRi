package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeNoteEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeIndexRecovery
import me.rerere.rikkahub.data.knowledge.KnowledgeParseResult
import me.rerere.rikkahub.data.knowledge.KnowledgeParser
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallDiagnosis
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallHit
import me.rerere.rikkahub.data.knowledge.extensionOf
import me.rerere.rikkahub.data.knowledge.kindOf
import me.rerere.rikkahub.data.knowledge.knowledgeImageMime
import me.rerere.rikkahub.data.knowledge.userMessage
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlin.uuid.Uuid

/**
 * [KnowledgeBaseScope] 的生产实现：把一个**角色**和知识库数据层绑在一起。
 *
 * 作用域在这里就定死了——`assistantId` 是构造参数，工具拿不到它，也就没法换角色。
 * 每次调用都重新查一遍 `accessibleBases()`，所以用户在设置页解绑后，下一次工具调用立刻失效，
 * 不需要重启会话或重新建工具。
 */
class KnowledgeBaseToolScope(
    private val repository: KnowledgeRepository,
    private val assistantId: String,
    private val recall: suspend (baseId: String, query: String, topK: Int, threshold: Float) -> List<KnowledgeRecallHit>,
    private val accessibleBaseIdsProvider: (suspend () -> Set<String>?)? = null,
    private val updateWorldbookBinding: (suspend (baseId: String, bound: Boolean) -> Boolean)? = null,
    private val enqueueIndex: suspend (baseId: String, itemId: String?) -> Unit = { _, _ -> },
    private val diagnoseRecall: (suspend (String) -> KnowledgeRecallDiagnosis?)? = null,
    private val importFileResolver: KnowledgeImportFileResolver? = null,
    private val queryWorkState: suspend (String) -> String? = { null },
) : KnowledgeBaseScope {

    override suspend fun accessibleBases(): List<KnowledgeBaseEntity> {
        if (assistantId.isBlank()) return emptyList()
        val explicit = accessibleBaseIdsProvider?.invoke()
        if (explicit != null) {
            return explicit.mapNotNull { repository.getBase(it) }
                .sortedByDescending { it.updatedAt }
        }
        return repository.accessibleBases(assistantId)
    }

    override suspend fun recall(
        base: KnowledgeBaseEntity,
        query: String,
        topK: Int,
    ): List<KnowledgeRecallHit> {
        if (!isBound(base.id)) {
            error("Worldbook knowledge content ${base.id} is not available to this character")
        }
        val configuredTopK = base.topK.coerceIn(1, KB_SEARCH_MAX_TOP_K)
        val configuredThreshold = base.threshold.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        return recall(base.id, query, minOf(topK, configuredTopK), configuredThreshold)
    }

    override suspend fun chunks(itemId: String, generation: Int): List<String> {
        val item = repository.getItem(itemId) ?: return emptyList()
        requireBound(item.baseId)
        return repository.listChunksForItem(itemId, generation).map { it.text }
    }

    override suspend fun items(baseId: String): List<KnowledgeItemEntity> {
        requireBound(baseId)
        return repository.listItems(baseId)
    }

    override suspend fun addNote(base: KnowledgeBaseEntity, title: String, markdown: String): String {
        requireBound(base.id)
        ensureEmbeddingConfigured(base)
        require(markdown.length <= KnowledgeNoteEntity.MAX_MARKDOWN_LENGTH) {
            "Markdown exceeds the note size limit"
        }
        val now = System.currentTimeMillis()
        val itemId = Uuid.random().toString()
        val item = KnowledgeItemEntity(
            id = itemId,
            baseId = base.id,
            type = KnowledgeItemEntity.TYPE_NOTE,
            title = title.trim(),
            sizeBytes = markdown.toByteArray(StandardCharsets.UTF_8).size.toLong(),
            createdAt = now,
            updatedAt = now,
        )
        repository.createNoteItem(item, markdown)
        enqueueIndex(base.id, itemId)
        return itemId
    }

    override suspend fun editNote(
        base: KnowledgeBaseEntity,
        itemId: String,
        title: String?,
        markdown: String,
    ) {
        requireBound(base.id)
        ensureEmbeddingConfigured(base)
        require(markdown.length <= KnowledgeNoteEntity.MAX_MARKDOWN_LENGTH) {
            "Markdown exceeds the note size limit"
        }
        val item = repository.getItem(itemId) ?: error("Note $itemId was not found")
        require(item.baseId == base.id) { "Note $itemId is outside the selected library" }
        require(item.type == KnowledgeItemEntity.TYPE_NOTE) { "Only Markdown notes can be edited with this tool" }
        val updated = item.copy(
            title = title?.trim()?.takeIf { it.isNotBlank() } ?: item.title,
            sizeBytes = markdown.toByteArray(StandardCharsets.UTF_8).size.toLong(),
            status = KnowledgeItemEntity.STATUS_IDLE,
            errorCode = null,
            errorMessage = null,
        )
        repository.updateNoteItem(updated, markdown)
        enqueueIndex(base.id, itemId)
    }

    override suspend fun deleteItem(base: KnowledgeBaseEntity, itemId: String) {
        requireBound(base.id)
        val item = repository.getItem(itemId) ?: error("Item $itemId was not found")
        require(item.baseId == base.id) { "Item $itemId is outside the selected library" }
        require(item.type != KnowledgeItemEntity.TYPE_DIRECTORY) {
            "Directories cannot be deleted with this tool"
        }
        repository.deleteItem(itemId)
    }

    override suspend fun rebuildLibrary(base: KnowledgeBaseEntity) {
        requireBound(base.id)
        ensureEmbeddingConfigured(base)
        enqueueIndex(base.id, null)
    }

    override suspend fun rebuildItem(base: KnowledgeBaseEntity, itemId: String) {
        requireBound(base.id)
        ensureEmbeddingConfigured(base)
        val item = repository.getItem(itemId) ?: error("Item $itemId was not found")
        require(item.baseId == base.id) { "Item $itemId is outside the selected library" }
        require(item.type != KnowledgeItemEntity.TYPE_DIRECTORY) { "Directories cannot be indexed" }
        enqueueIndex(base.id, itemId)
    }

    override suspend fun importFile(
        base: KnowledgeBaseEntity,
        path: String,
        title: String?,
        parentId: String?,
    ): KnowledgeImportOutcome {
        requireBound(base.id)
        ensureEmbeddingConfigured(base)
        val resolver = importFileResolver ?: error("Knowledge file import is not available")
        val cleanPath = path.trim()
        require(cleanPath.isNotEmpty()) { "path is required" }
        val source = resolver.resolve(cleanPath)
            ?: error(
                "File not found: $cleanPath. Use an absolute /workspace path, a workspace-relative path, " +
                    "an upload file name, file:// or content:// URI."
            )
        require(source.file.isFile) { "Not a readable file: $cleanPath" }
        val size = source.file.length()
        require(size <= me.rerere.rikkahub.data.knowledge.MAX_SOURCE_FILE_BYTES) {
            "File exceeds the ${me.rerere.rikkahub.data.knowledge.MAX_SOURCE_FILE_BYTES / (1024 * 1024)} MB import limit"
        }
        val displayName = source.displayName.trim().ifBlank { source.file.name }
            .substringAfterLast('/').substringAfterLast('\\')
        val extension = extensionOf(displayName)
        val imageMime = knowledgeImageMime(displayName)
        when (kindOf(displayName)) {
            me.rerere.rikkahub.data.knowledge.KnowledgeFileKind.LEGACY_OFFICE -> error(
                "旧版 Office 格式（.$extension）不能直接解析；请先用 Craft 另存为 .docx/.xlsx/.pptx 后重新导入"
            )
            me.rerere.rikkahub.data.knowledge.KnowledgeFileKind.UNSUPPORTED -> {
                require(imageMime != null) {
                    "Unsupported file format${if (extension.isNotBlank()) " .$extension" else ""}. " +
                        "Supported: txt, md, csv/tsv, pdf, docx, xlsx, pptx, epub, jpg/jpeg/png/webp"
                }
            }
            else -> Unit
        }
        val parent = parentId?.trim()?.takeIf { it.isNotEmpty() }?.let { id ->
            val item = repository.getItem(id) ?: error("Parent directory $id was not found")
            require(item.baseId == base.id) { "Parent directory $id is outside the selected library" }
            require(item.type == KnowledgeItemEntity.TYPE_DIRECTORY) { "parent_id must reference a directory item" }
            item
        }
        val contentHash = withContext(Dispatchers.IO) { sha256File(source.file) }
        val existing = repository.findByContentHash(base.id, contentHash)
        if (existing != null) {
            var status = existing.status
            var message = "Identical content already exists in this library; reused the existing item."
            if (existing.status == KnowledgeItemEntity.STATUS_FAILED ||
                existing.status == KnowledgeItemEntity.STATUS_IDLE
            ) {
                repository.updateItem(
                    existing.copy(
                        status = KnowledgeItemEntity.STATUS_IDLE,
                        errorCode = null,
                        errorMessage = null,
                    )
                )
                enqueueIndex(base.id, existing.id)
                status = KnowledgeItemEntity.STATUS_IDLE
                message = "Identical content already exists; re-queued the existing item for indexing."
            }
            return KnowledgeImportOutcome(
                itemId = existing.id,
                title = existing.title,
                status = status,
                duplicate = true,
                chunkCount = existing.chunkCount,
                mime = existing.mime,
                sizeBytes = existing.sizeBytes,
                relativePath = existing.relativePath,
                sourceUri = existing.sourceUri,
                message = message,
            )
        }

        val now = System.currentTimeMillis()
        val itemId = Uuid.random().toString()
        val safeName = sanitizeFileName(displayName).ifBlank { "imported-file" }
        val itemDir = repository.itemDir(base.id, itemId)
        withContext(Dispatchers.IO) {
            check(itemDir.isDirectory || itemDir.mkdirs()) { "Could not create knowledge item directory" }
            val target = File(itemDir, safeName)
            source.file.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
        val relativePath = repository.relativeItemPath(base.id, itemId) + "/" + safeName
        val mime = source.mime?.trim()?.takeIf { it.isNotEmpty() && it != "application/octet-stream" }
            ?: mimeForFile(displayName, imageMime)
        val item = KnowledgeItemEntity(
            id = itemId,
            baseId = base.id,
            parentId = parent?.id,
            type = KnowledgeItemEntity.TYPE_FILE,
            title = title?.trim()?.takeIf { it.isNotEmpty() } ?: displayName,
            sourceUri = source.sourceUri ?: cleanPath,
            relativePath = relativePath,
            mime = mime,
            sizeBytes = size,
            contentHash = contentHash,
            status = KnowledgeItemEntity.STATUS_IDLE,
            createdAt = now,
            updatedAt = now,
        )
        repository.createItem(item)
        enqueueIndex(base.id, itemId)
        return KnowledgeImportOutcome(
            itemId = itemId,
            title = item.title,
            status = KnowledgeItemEntity.STATUS_IDLE,
            duplicate = false,
            chunkCount = 0,
            mime = mime,
            sizeBytes = size,
            relativePath = relativePath,
            sourceUri = item.sourceUri,
            message = "Imported and queued for indexing. Use worldbook_job_status to follow progress.",
        )
    }

    override suspend fun jobStatus(base: KnowledgeBaseEntity, includeItems: Boolean): KnowledgeJobStatus {
        requireBound(base.id)
        val fresh = repository.getBase(base.id) ?: base
        val diagnosis = runCatching { diagnoseRecall?.invoke(fresh.id) }.getOrNull()
        val allItems = repository.listItems(fresh.id)
        val nonDirectory = allItems.filter { it.type != KnowledgeItemEntity.TYPE_DIRECTORY }
        val runs = repository.listIndexRuns(fresh.id).map(::runSnapshot)
        val active = runs.firstOrNull { it.finishedAt == null }
        val latest = active ?: runs.firstOrNull()
        val workState = runCatching { queryWorkState(fresh.id) }.getOrNull()
        val chunkCount = runCatching { repository.countChunks(fresh.id, fresh.generation) }.getOrDefault(0)
        val currentItem = active?.currentItemId?.let { id -> allItems.firstOrNull { it.id == id } }
        val state = when {
            active != null -> when {
                workState == "ENQUEUED" && active.phase == "prepare" -> "queued"
                currentItem != null -> itemStatusPhase(currentItem.status)
                else -> runPhaseState(active.phase)
            }
            fresh.status == "indexing" -> "indexing"
            fresh.status == "failed" -> "failed"
            latest?.errorMessage != null && latest.finishedAt != null -> "failed"
            latest != null && latest.failedItems > 0 -> "completed_with_errors"
            latest != null && latest.finishedAt != null -> "indexed"
            workState == "ENQUEUED" || workState == "RUNNING" -> "queued"
            fresh.generation > 0 -> "indexed"
            else -> fresh.status
        }
        val run = latest?.copy(state = state)
        val modelMismatch = diagnosis != null &&
            diagnosis.resolvedModelId != null &&
            fresh.embeddingModelId != diagnosis.resolvedModelId
        val embeddingMessage = when {
            diagnosis == null -> null
            modelMismatch -> diagnosis.reason
            !diagnosis.configuredModelValid && diagnosis.configuredModelId != null -> diagnosis.reason
            diagnosis.resolvedModelId == null -> diagnosis.reason ?: "No usable embedding model is configured."
            diagnosis.usedFallback -> diagnosis.reason
            else -> null
        }
        return KnowledgeJobStatus(
            baseId = fresh.id,
            baseName = fresh.name,
            baseStatus = fresh.status,
            activeGeneration = fresh.generation,
            stagedGeneration = active?.generation,
            dimensions = fresh.dimensions,
            chunkCount = chunkCount,
            itemCount = nonDirectory.size,
            embeddingModelId = fresh.embeddingModelId,
            embeddingModelResolvedId = diagnosis?.resolvedModelId,
            embeddingModelLabel = diagnosis?.resolvedModelLabel,
            embeddingModelValid = diagnosis?.configuredModelValid ?: (fresh.embeddingModelId != null),
            embeddingFallbackUsed = diagnosis?.usedFallback ?: false,
            embeddingMessage = embeddingMessage,
            availableModels = diagnosis?.availableModels.orEmpty(),
            run = run,
            recentRuns = runs.take(5),
            workState = workState,
            itemStatusCounts = nonDirectory.groupingBy { it.status }.eachCount(),
            items = if (includeItems) nonDirectory.map(::itemSnapshot) else null,
        )
    }

    override suspend fun itemChunks(
        base: KnowledgeBaseEntity,
        item: KnowledgeItemEntity,
        offset: Int,
        limit: Int,
        includeText: Boolean,
        previewChars: Int,
    ): KnowledgeItemChunksView {
        requireBound(base.id)
        require(item.baseId == base.id) { "Item ${item.id} is outside the selected library" }
        val freshBase = repository.getBase(base.id) ?: base
        val generation = freshBase.generation
        val chunks = repository.listChunksForItem(item.id, generation)
        if (chunks.isNotEmpty()) {
            val page = chunks.sortedBy { it.ordinal }.drop(offset).take(limit)
            return KnowledgeItemChunksView(
                item = itemSnapshot(item),
                generation = generation,
                indexed = true,
                totalChunks = chunks.size,
                offset = offset,
                limit = limit,
                chunks = page.map { chunk ->
                    KnowledgeChunkView(
                        chunkId = chunk.id,
                        ordinal = chunk.ordinal,
                        heading = chunk.heading,
                        text = if (includeText) chunk.text else null,
                        tokenEstimate = chunk.tokenEstimate,
                        startOffset = chunk.startOffset,
                        endOffset = chunk.endOffset,
                        contentHash = chunk.contentHash,
                    )
                },
            )
        }
        val parser = KnowledgeParser()
        var previewText: String? = null
        var previewError: String? = null
        when (item.type) {
            KnowledgeItemEntity.TYPE_FILE -> {
                val relativePath = item.relativePath
                if (relativePath == null) {
                    previewError = "条目缺少 relative_path"
                } else if (knowledgeImageMime(item.title) != null) {
                    previewError = "图片条目在索引时通过 Gemini 多模态嵌入或本地 OCR 解析；可先调用 worldbook_job_status 查看索引进度"
                } else {
                    val file = repository.resolve(relativePath)
                    when (val parsed = parser.parse(file, item.title)) {
                        is KnowledgeParseResult.Success -> previewText = parsed.text
                        is KnowledgeParseResult.Failure -> previewError = parsed.code.userMessage(parsed.message)
                    }
                }
            }
            KnowledgeItemEntity.TYPE_NOTE -> {
                previewText = repository.getNote(item.id)
                if (previewText.isNullOrBlank()) previewError = "笔记正文为空"
            }
            KnowledgeItemEntity.TYPE_URL -> {
                val snapshot = repository.getUrlSnapshot(item.id)
                val markdownPath = snapshot?.markdownPath
                if (markdownPath == null) {
                    previewError = snapshot?.failureReason ?: "链接尚未抓取"
                } else {
                    when (val parsed = parser.parse(repository.resolve(markdownPath), "snapshot.md")) {
                        is KnowledgeParseResult.Success -> previewText = parsed.text
                        is KnowledgeParseResult.Failure -> previewError = parsed.code.userMessage(parsed.message)
                    }
                }
            }
            KnowledgeItemEntity.TYPE_DIRECTORY -> previewError = "目录条目不参与索引"
            else -> previewError = "未知条目类型：${item.type}"
        }
        val fullPreview = previewText
        val truncated = fullPreview != null && fullPreview.length > previewChars
        return KnowledgeItemChunksView(
            item = itemSnapshot(item),
            generation = generation,
            indexed = false,
            totalChunks = chunks.size,
            offset = offset,
            limit = limit,
            chunks = emptyList(),
            previewText = fullPreview?.let { if (truncated) it.take(previewChars) else it },
            previewError = previewError,
            previewTruncated = truncated,
        )
    }

    override suspend fun retry(base: KnowledgeBaseEntity, itemIds: List<String>?): List<String> {
        requireBound(base.id)
        ensureEmbeddingConfigured(base)
        val allItems = repository.listItems(base.id).filter { it.type != KnowledgeItemEntity.TYPE_DIRECTORY }
        val targets = if (itemIds != null) {
            itemIds.map { id ->
                allItems.firstOrNull { it.id == id } ?: error("Item $id was not found in library ${base.name}")
            }
        } else {
            allItems.filter {
                it.status == KnowledgeItemEntity.STATUS_FAILED ||
                    it.status in KnowledgeIndexRecovery.INTERRUPTED_STATUSES
            }.ifEmpty {
                allItems.filter { it.status == KnowledgeItemEntity.STATUS_IDLE }
            }
        }
        targets.forEach { item ->
            repository.updateItem(
                item.copy(
                    status = KnowledgeItemEntity.STATUS_IDLE,
                    errorCode = null,
                    errorMessage = null,
                )
            )
        }
        if (targets.size == 1) {
            enqueueIndex(base.id, targets.first().id)
        } else {
            enqueueIndex(base.id, null)
        }
        return targets.map { it.id }
    }

    override suspend fun deleteItems(base: KnowledgeBaseEntity, itemIds: List<String>): List<String> {
        requireBound(base.id)
        val deleted = mutableListOf<String>()
        var firstError: Throwable? = null
        for (id in itemIds) {
            runCatching {
                val item = repository.getItem(id) ?: error("Item $id was not found")
                require(item.baseId == base.id) { "Item $id is outside the selected library" }
                require(item.type != KnowledgeItemEntity.TYPE_DIRECTORY) {
                    "Directories cannot be deleted with this tool"
                }
                repository.deleteItem(id)
            }.onSuccess {
                deleted += id
            }.onFailure { error ->
                if (firstError == null) firstError = error
            }
        }
        if (deleted.isEmpty() && firstError != null) throw firstError!!
        return deleted
    }

    override suspend fun manageLibrary(
        action: String,
        baseId: String?,
        name: String?,
        groupId: String?,
        bindSelf: Boolean,
    ): KnowledgeLibraryManageResult {
        fun summary(base: KnowledgeBaseEntity, bound: Boolean) = KnowledgeLibrarySummary(
            baseId = base.id,
            name = base.name,
            bound = bound,
            status = base.status,
            itemCount = base.itemCount,
            generation = base.generation,
            dimensions = base.dimensions,
            embeddingModelId = base.embeddingModelId,
            updatedAt = base.updatedAt,
        )
        val bindingUpdater = updateWorldbookBinding
        return when (action) {
            "list" -> {
                val boundIds = accessibleBases().mapTo(hashSetOf()) { it.id }
                val all = repository.basesFlow().first()
                KnowledgeLibraryManageResult(
                    action = action,
                    libraries = all.map { summary(it, it.id in boundIds) },
                )
            }
            "create" -> {
                if (bindingUpdater != null) {
                    error("Worldbook knowledge content follows its worldbook; create a worldbook first.")
                }
                val cleanName = name?.trim().orEmpty()
                require(cleanName.isNotEmpty()) { "name is required to create a library" }
                val cleanGroup = groupId?.trim()?.takeIf { it.isNotEmpty() }
                if (cleanGroup != null) {
                    val groups = repository.groupsFlow().first()
                    require(groups.any { it.id == cleanGroup }) {
                        "Group $cleanGroup was not found. Omit group_id to create an ungrouped library."
                    }
                }
                val id = repository.createBase(cleanName, cleanGroup)
                val shouldBind = bindSelf && assistantId.isNotBlank()
                if (shouldBind) repository.bindAssistant(id, assistantId)
                KnowledgeLibraryManageResult(
                    action = action,
                    baseId = id,
                    name = cleanName,
                    bound = shouldBind,
                    message = if (shouldBind) {
                        "Library created and bound to this character."
                    } else {
                        "Library created without binding."
                    },
                )
            }
            "rename" -> {
                if (bindingUpdater != null) {
                    error("Rename the worldbook itself instead of its knowledge content.")
                }
                val base = requireManageBase(baseId)
                val cleanName = name?.trim().orEmpty()
                require(cleanName.isNotEmpty()) { "name is required to rename a library" }
                repository.renameBase(base.id, cleanName)
                KnowledgeLibraryManageResult(
                    action = action,
                    baseId = base.id,
                    name = cleanName,
                    bound = true,
                    message = "Library renamed.",
                )
            }
            "delete" -> {
                val base = requireManageBase(baseId)
                repository.deleteBase(base.id)
                KnowledgeLibraryManageResult(
                    action = action,
                    baseId = base.id,
                    name = base.name,
                    bound = false,
                    deleted = true,
                    message = if (bindingUpdater != null) {
                        "Worldbook knowledge content deleted with its items and index."
                    } else {
                        "Library deleted with its items and index."
                    },
                )
            }
            "bind" -> {
                val id = baseId?.trim().orEmpty()
                require(id.isNotEmpty()) { "base_id is required" }
                val base = repository.getBase(id) ?: error("Library $id was not found")
                if (assistantId.isBlank()) error("This character has no stable id and cannot be bound")
                val updated = if (bindingUpdater != null) {
                    bindingUpdater(base.id, true)
                } else {
                    repository.bindAssistant(base.id, assistantId)
                    true
                }
                require(updated) { "Worldbook $id was not found or cannot be bound to this character" }
                KnowledgeLibraryManageResult(
                    action = action,
                    baseId = base.id,
                    name = base.name,
                    bound = true,
                    message = if (bindingUpdater != null) {
                        "Worldbook knowledge content bound to this character."
                    } else {
                        "Library bound to this character."
                    },
                )
            }
            "unbind" -> {
                val base = requireManageBase(baseId)
                val updated = if (bindingUpdater != null) {
                    bindingUpdater(base.id, false)
                } else {
                    repository.unbindAssistant(base.id, assistantId)
                    true
                }
                require(updated) { "Worldbook ${base.id} could not be unbound from this character" }
                KnowledgeLibraryManageResult(
                    action = action,
                    baseId = base.id,
                    name = base.name,
                    bound = false,
                    message = if (bindingUpdater != null) {
                        "Worldbook knowledge content unbound from this character."
                    } else {
                        "Library unbound from this character."
                    },
                )
            }
            else -> error("Unsupported library action: $action")
        }
    }

    override suspend fun diagnose(baseId: String): KnowledgeRecallDiagnosis? =
        diagnoseRecall?.invoke(baseId)

    private suspend fun requireManageBase(baseId: String?): KnowledgeBaseEntity {
        val id = baseId?.trim().orEmpty()
        require(id.isNotEmpty()) { "base_id is required" }
        requireBound(id)
        return repository.getBase(id) ?: error("Library $id was not found")
    }

    private suspend fun requireBound(baseId: String) {
        if (assistantId.isBlank() || !isBound(baseId)) {
            error("Worldbook knowledge content $baseId is not available to this character")
        }
    }

    private suspend fun isBound(baseId: String): Boolean {
        val explicit = accessibleBaseIdsProvider?.invoke()
        if (explicit != null) return baseId in explicit
        return baseId in repository.accessibleBaseIds(assistantId)
    }

    private suspend fun ensureEmbeddingConfigured(base: KnowledgeBaseEntity) {
        val diagnosis = runCatching { diagnoseRecall?.invoke(base.id) }.getOrNull() ?: return
        if (diagnosis.resolvedModelId == null) {
            val available = diagnosis.availableModels
                .joinToString("; ") { "${it.modelId} (${it.label()})" }
                .ifBlank { "none" }
            error(
                buildString {
                    append("No usable embedding model is configured for this library. ")
                    diagnosis.reason?.takeIf { it.isNotBlank() }?.let { append(it).append(' ') }
                    append("Available embedding models: $available")
                }
            )
        }
    }

    private fun runSnapshot(run: me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity): KnowledgeIndexRunSnapshot {
        val state = when {
            run.finishedAt != null && !run.errorMessage.isNullOrBlank() -> "failed"
            run.finishedAt != null && run.failedItems > 0 -> "completed_with_errors"
            run.finishedAt != null -> "indexed"
            run.phase == me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity.PHASE_PREPARE -> "queued"
            else -> runPhaseState(run.phase)
        }
        return KnowledgeIndexRunSnapshot(
            id = run.id,
            generation = run.generation,
            phase = run.phase,
            state = state,
            totalItems = run.totalItems,
            doneItems = run.doneItems,
            failedItems = run.failedItems,
            currentItemId = run.currentItemId,
            errorMessage = run.errorMessage,
            startedAt = run.startedAt,
            finishedAt = run.finishedAt,
        )
    }

    private fun runPhaseState(phase: String): String = when (phase) {
        me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity.PHASE_PREPARE -> "queued"
        me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity.PHASE_PARSE -> "parsing"
        me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity.PHASE_CHUNK -> "chunking"
        me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity.PHASE_EMBED -> "embedding"
        me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity.PHASE_COMMIT -> "indexing"
        else -> phase
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sanitizeFileName(name: String): String {
        val cleaned = name.map { ch ->
            if (ch.isISOControl() || ch in "/\\:*?\"<>|") '_' else ch
        }.joinToString("").trim('.', ' ')
        return cleaned.take(120)
    }

    private fun mimeForFile(fileName: String, imageMime: String?): String = imageMime ?: when (extensionOf(fileName)) {
        "txt", "text" -> "text/plain"
        "md", "markdown" -> "text/markdown"
        "csv", "tsv" -> "text/csv"
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "epub" -> "application/epub+zip"
        else -> "application/octet-stream"
    }
}
