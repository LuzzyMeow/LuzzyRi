package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity

private const val KB_CHUNKS_DEFAULT_LIMIT = 20
private const val KB_CHUNKS_MAX_LIMIT = 100
private const val KB_PREVIEW_DEFAULT_CHARS = 6000
private const val KB_PREVIEW_MAX_CHARS = 20_000

private fun JsonObject.stringArg(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.boolArg(name: String, default: Boolean): Boolean =
    (this[name] as? JsonPrimitive)?.booleanOrNull ?: default

private fun JsonObject.intArg(name: String, default: Int): Int =
    (this[name] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: default

private fun JsonObject.stringListArg(name: String): List<String> =
    (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
        ?.filter { it.isNotEmpty() }
        .orEmpty()

internal fun buildKbImportFileTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.IMPORT_FILE,
    description = """
        Import local/workspace files directly into a knowledge library bound to this character and
        queue indexing. Pass a single path or a paths array. Supported: txt, md, csv/tsv, pdf,
        docx, xlsx, pptx, epub, and image files (jpg/jpeg/png/webp). Legacy .doc/.xls/.ppt must be
        converted with Craft to .docx/.xlsx/.pptx first. Paths may be /workspace/... absolute paths,
        workspace-relative paths, upload names, file:// or content:// URIs. Identical content is
        detected by SHA-256 and reused instead of duplicated. Returns source metadata, dedup status
        and the queued item id. Use kb_job_status to check progress and kb_item_chunks to preview
        parsed text or chunks.
    """.trimIndent(),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("base_id", buildJsonObject { put("type", "string") })
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "One file path (/workspace/..., relative, upload name, file:// or content://)")
                })
                put("paths", buildJsonObject {
                    put("type", "array")
                    put("items", buildJsonObject { put("type", "string") })
                    put("description", "Batch of files to import into the same library")
                })
                put("title", buildJsonObject {
                    put("type", "string")
                    put("description", "Optional display title (single-path import only)")
                })
                put("parent_id", buildJsonObject {
                    put("type", "string")
                    put("description", "Optional directory item id inside the library")
                })
            },
            required = listOf("base_id"),
        )
    },
    execute = { args ->
        val obj = args.jsonObject
        val base = findBoundBase(scope, obj.stringArg("base_id"))
            ?: return@Tool errorOutput("The requested library is not bound to this character.")
        val singlePath = obj.stringArg("path")
        val paths = (listOfNotNull(singlePath) + obj.stringListArg("paths"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (paths.isEmpty()) return@Tool errorOutput("path or paths is required")
        val title = obj.stringArg("title")?.takeIf { paths.size == 1 }
        val parentId = obj.stringArg("parent_id")

        var imported = 0
        var duplicates = 0
        var failed = 0
        val results = buildJsonArray {
            paths.forEach { path ->
                val outcome = runCatching { scope.importFile(base, path, title, parentId) }
                outcome.onSuccess { result ->
                    if (result.duplicate) duplicates++ else imported++
                    add(buildJsonObject {
                        put("path", path)
                        put("item_id", result.itemId)
                        put("title", result.title)
                        put("status", result.status)
                        put("duplicate", result.duplicate)
                        put("chunk_count", result.chunkCount)
                        result.mime?.let { put("mime", it) }
                        put("size_bytes", result.sizeBytes)
                        result.relativePath?.let { put("relative_path", it) }
                        result.sourceUri?.let { put("source", it) }
                        result.message?.let { put("message", it) }
                    })
                }.onFailure { error ->
                    failed++
                    add(buildJsonObject {
                        put("path", path)
                        put("error", error.message ?: "Import failed")
                    })
                }
            }
        }
        toolOutput {
            put("base_id", base.id)
            put("library", base.name)
            put("imported", imported)
            put("duplicates", duplicates)
            put("failed", failed)
            put("status", if (failed == paths.size) "failed" else "index_queued")
            put("results", results)
        }
    },
)

internal fun buildKbJobStatusTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.JOB_STATUS,
    description = """
        Inspect knowledge-library indexing status: queued/running phase, progress counters,
        WorkManager state, active generation, embedding model binding validity and fallback,
        available embedding models, item status counts, per-item errors and recent run history.
        Omit base_id to summarize every library bound to this character.
    """.trimIndent(),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("base_id", buildJsonObject { put("type", "string") })
                put("item_id", buildJsonObject {
                    put("type", "string")
                    put("description", "Optional item id to focus on inside the library")
                })
                put("include_items", buildJsonObject {
                    put("type", "boolean")
                    put("description", "Include the full item list (default false)")
                })
            },
        )
    },
    execute = { args ->
        val obj = args.jsonObject
        val accessible = scope.accessibleBases()
        if (accessible.isEmpty()) return@Tool errorOutput(NOT_BOUND_MESSAGE)
        val baseId = obj.stringArg("base_id")
        val includeItems = obj.boolArg("include_items", false)
        if (baseId == null) {
            val statuses = mutableListOf<Pair<me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity, KnowledgeJobStatus>>()
            for (base in accessible) {
                runCatching { statuses += base to scope.jobStatus(base, includeItems = false) }
            }
            return@Tool toolOutput {
                put("libraries", buildJsonArray {
                    statuses.forEach { (base, status) -> add(jobStatusJson(base, status, includeItems = false)) }
                })
            }
        }
        val base = findBoundBase(scope, baseId)
            ?: return@Tool errorOutput("Library $baseId is not available to this character.")
        val status = runCatching { scope.jobStatus(base, includeItems) }.getOrElse { error ->
            return@Tool errorOutput(error.message ?: "Could not read indexing status")
        }
        val itemId = obj.stringArg("item_id")
        val focusItem = itemId?.let { id ->
            status.items?.firstOrNull { it.itemId == id }
                ?: runCatching { scope.items(base.id).firstOrNull { it.id == id } }.getOrNull()?.let(::itemSnapshot)
        }
        if (itemId != null && focusItem == null) {
            return@Tool errorOutput("Item $itemId is not inside library ${base.name}.")
        }
        toolOutput {
            put("base_id", base.id)
            put("library", base.name)
            put("status", jobStatusJson(base, status, includeItems).let { it })
            focusItem?.let { put("item", itemJson(it)) }
        }
    },
)

internal fun buildKbItemChunksTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.ITEM_CHUNKS,
    description = """
        Inspect parsed text and chunk layout for one knowledge item: returns chunk ordinals,
        headings, token estimates, offsets and text slices from the active index generation.
        If the item has not been indexed yet it returns a parser preview (and any parse error)
        so the user can diagnose format/OCR/parse problems. Use kb_read for the complete text.
    """.trimIndent(),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("item_id", buildJsonObject { put("type", "string") })
                put("base_id", buildJsonObject { put("type", "string") })
                put("offset", buildJsonObject {
                    put("type", "integer")
                    put("description", "0-based chunk offset (default 0)")
                })
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "Chunks to return, 1-$KB_CHUNKS_MAX_LIMIT (default $KB_CHUNKS_DEFAULT_LIMIT)")
                })
                put("include_text", buildJsonObject {
                    put("type", "boolean")
                    put("description", "Include chunk text (default true)")
                })
                put("preview_chars", buildJsonObject {
                    put("type", "integer")
                    put("description", "Parser preview character limit when not indexed (default $KB_PREVIEW_DEFAULT_CHARS)")
                })
            },
            required = listOf("item_id"),
        )
    },
    execute = { args ->
        val obj = args.jsonObject
        val itemId = obj.stringArg("item_id") ?: return@Tool errorOutput("item_id is required")
        val accessible = scope.accessibleBases()
        if (accessible.isEmpty()) return@Tool errorOutput(NOT_BOUND_MESSAGE)
        val requestedBase = obj.stringArg("base_id")
        val base = if (requestedBase != null) {
            findBoundBase(scope, requestedBase)
                ?: return@Tool errorOutput("Library $requestedBase is not available to this character.")
        } else {
            var found: me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity? = null
            for (candidate in accessible) {
                if (scope.items(candidate.id).any { it.id == itemId }) {
                    found = candidate
                    break
                }
            }
            found ?: return@Tool errorOutput(
                "Item $itemId is not in any library this character can read."
            )
        }
        val item = scope.items(base.id).firstOrNull { it.id == itemId }
            ?: return@Tool errorOutput("Item $itemId is not inside library ${base.name}.")
        val offset = obj.intArg("offset", 0).coerceAtLeast(0)
        val limit = obj.intArg("limit", KB_CHUNKS_DEFAULT_LIMIT).coerceIn(1, KB_CHUNKS_MAX_LIMIT)
        val includeText = obj.boolArg("include_text", true)
        val previewChars = obj.intArg("preview_chars", KB_PREVIEW_DEFAULT_CHARS)
            .coerceIn(200, KB_PREVIEW_MAX_CHARS)
        val view = runCatching {
            scope.itemChunks(base, item, offset, limit, includeText, previewChars)
        }.getOrElse { error ->
            return@Tool errorOutput(error.message ?: "Could not inspect item chunks")
        }
        toolOutput {
            put("base_id", base.id)
            put("library", base.name)
            put("item_id", view.item.itemId)
            put("title", view.item.title)
            put("type", view.item.type)
            put("status", view.item.status)
            put("generation", view.generation)
            put("indexed", view.indexed)
            put("total_chunks", view.totalChunks)
            put("offset", view.offset)
            put("limit", view.limit)
            view.item.errorMessage?.takeIf { it.isNotBlank() }?.let { put("error", it) }
            put("chunks", buildJsonArray {
                view.chunks.forEach { chunk ->
                    add(buildJsonObject {
                        put("chunk_id", chunk.chunkId)
                        put("ordinal", chunk.ordinal)
                        chunk.heading?.takeIf { it.isNotBlank() }?.let { put("heading", it) }
                        put("token_estimate", chunk.tokenEstimate)
                        put("start_offset", chunk.startOffset)
                        put("end_offset", chunk.endOffset)
                        put("content_hash", chunk.contentHash)
                        chunk.text?.let { put("text", it) }
                    })
                }
            })
            view.previewText?.let { put("preview_text", it) }
            view.previewError?.let { put("preview_error", it) }
            if (view.previewTruncated) put("preview_truncated", true)
        }
    },
)

internal fun buildKbRetryTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.RETRY,
    description = """
        Retry failed/idle knowledge items and re-queue indexing. Pass item_id/item_ids to retry
        specific items, or omit them to reset every failed item in the library (when none failed,
        the library is queued so idle items are picked up). Returns the list of reset item ids and
        the refreshed embedding-model/job status.
    """.trimIndent(),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("base_id", buildJsonObject { put("type", "string") })
                put("item_id", buildJsonObject { put("type", "string") })
                put("item_ids", buildJsonObject {
                    put("type", "array")
                    put("items", buildJsonObject { put("type", "string") })
                })
            },
            required = listOf("base_id"),
        )
    },
    execute = { args ->
        val obj = args.jsonObject
        val base = findBoundBase(scope, obj.stringArg("base_id"))
            ?: return@Tool errorOutput("The requested library is not bound to this character.")
        val ids = (listOfNotNull(obj.stringArg("item_id")) + obj.stringListArg("item_ids"))
            .distinct()
            .takeIf { it.isNotEmpty() }
        val reset = runCatching { scope.retry(base, ids) }.getOrElse { error ->
            return@Tool errorOutput(error.message ?: "Could not queue retry")
        }
        val status = runCatching { scope.jobStatus(base, includeItems = false) }.getOrNull()
        toolOutput {
            put("base_id", base.id)
            put("library", base.name)
            put("status", "index_queued")
            put("reset_count", reset.size)
            put("reset_item_ids", buildJsonArray { reset.forEach { add(JsonPrimitive(it)) } })
            status?.let { put("job", jobStatusJson(base, it, includeItems = false)) }
        }
    },
)

internal fun buildKbLibraryManageTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.LIBRARY_MANAGE,
    description = """
        Manage knowledge libraries for this character: list all libraries with binding state,
        create a new library (and bind it to this character by default), rename, delete, bind an
        existing library to this character, or unbind it. Deleting a library removes its items and
        index. Write actions require explicit user intent; use display names when talking to the user.
    """.trimIndent(),
    needsApproval = { args ->
        (args.jsonObject["action"] as? JsonPrimitive)?.contentOrNull in setOf("delete", "unbind", "bind")
    },
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("enum", buildJsonArray {
                        listOf("list", "create", "rename", "delete", "bind", "unbind").forEach { add(JsonPrimitive(it)) }
                    })
                    put("description", "list | create | rename | delete | bind | unbind")
                })
                put("base_id", buildJsonObject {
                    put("type", "string")
                    put("description", "Target library id (required for rename/delete/bind/unbind)")
                })
                put("name", buildJsonObject {
                    put("type", "string")
                    put("description", "Library name (required for create/rename)")
                })
                put("group_id", buildJsonObject {
                    put("type", "string")
                    put("description", "Optional group id for create")
                })
                put("bind_self", buildJsonObject {
                    put("type", "boolean")
                    put("description", "When creating, bind the new library to this character (default true)")
                })
            },
            required = listOf("action"),
        )
    },
    execute = { args ->
        val obj = args.jsonObject
        val action = obj.stringArg("action")?.lowercase()
            ?: return@Tool errorOutput("action is required")
        val allowed = setOf("list", "create", "rename", "delete", "bind", "unbind")
        if (action !in allowed) {
            return@Tool errorOutput("Unknown action $action; allowed: ${allowed.joinToString(", ")}")
        }
        val result = runCatching {
            scope.manageLibrary(
                action = action,
                baseId = obj.stringArg("base_id"),
                name = obj.stringArg("name"),
                groupId = obj.stringArg("group_id"),
                bindSelf = obj.boolArg("bind_self", true),
            )
        }.getOrElse { error ->
            return@Tool errorOutput(error.message ?: "Library action failed")
        }
        toolOutput {
            put("action", result.action)
            result.baseId?.let { put("base_id", it) }
            result.name?.let { put("name", it) }
            put("bound", result.bound)
            put("deleted", result.deleted)
            result.message?.let { put("message", it) }
            if (result.libraries.isNotEmpty() || action == "list") {
                put("libraries", buildJsonArray {
                    result.libraries.forEach { library ->
                        add(buildJsonObject {
                            put("base_id", library.baseId)
                            put("name", library.name)
                            put("bound", library.bound)
                            put("status", library.status)
                            put("item_count", library.itemCount)
                            put("generation", library.generation)
                            put("dimensions", library.dimensions)
                            library.embeddingModelId?.let { put("embedding_model_id", it) }
                            put("updated_at", library.updatedAt)
                        })
                    }
                })
            }
        }
    },
)

internal fun jobStatusJson(
    base: me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity,
    status: KnowledgeJobStatus,
    includeItems: Boolean,
): JsonObject = buildJsonObject {
    put("base_id", status.baseId)
    put("library", status.baseName)
    put("base_status", status.baseStatus)
    put("active_generation", status.activeGeneration)
    status.stagedGeneration?.let { put("staged_generation", it) }
    put("dimensions", status.dimensions)
    put("chunk_count", status.chunkCount)
    put("item_count", status.itemCount)
    put("embedding_model_id", status.embeddingModelId ?: "")
    status.embeddingModelResolvedId?.let { put("resolved_embedding_model_id", it) }
    status.embeddingModelLabel?.let { put("resolved_embedding_model", it) }
    put("embedding_model_valid", status.embeddingModelValid)
    put("embedding_fallback_used", status.embeddingFallbackUsed)
    status.embeddingMessage?.let { put("embedding_message", it) }
    put("available_embedding_models", buildJsonArray {
        status.availableModels.forEach { model ->
            add(buildJsonObject {
                put("model_id", model.modelId)
                put("provider_id", model.providerId)
                put("provider", model.providerName)
                put("name", model.modelName)
                put("model_key", model.modelKey)
                put("supports_media", model.supportsMedia)
            })
        }
    })
    put("work_state", status.workState ?: "UNKNOWN")
    put("phase", status.run?.state ?: when (status.baseStatus) {
        "indexing" -> "indexing"
        else -> status.baseStatus
    })
    put("item_status_counts", buildJsonObject {
        status.itemStatusCounts.forEach { (key, value) -> put(key, value) }
    })
    status.run?.let { run ->
        put("run", buildJsonObject {
            put("id", run.id)
            put("generation", run.generation)
            put("phase", run.phase)
            put("state", run.state)
            put("total_items", run.totalItems)
            put("done_items", run.doneItems)
            put("failed_items", run.failedItems)
            put("progress_percent", run.progressPercent)
            run.currentItemId?.let { put("current_item_id", it) }
            run.errorMessage?.let { put("error", it) }
            put("started_at", run.startedAt)
            run.finishedAt?.let { put("finished_at", it) }
        })
    }
    if (status.recentRuns.isNotEmpty()) {
        put("recent_runs", buildJsonArray {
            status.recentRuns.forEach { run ->
                add(buildJsonObject {
                    put("id", run.id)
                    put("generation", run.generation)
                    put("phase", run.phase)
                    put("state", run.state)
                    put("total_items", run.totalItems)
                    put("done_items", run.doneItems)
                    put("failed_items", run.failedItems)
                    run.errorMessage?.let { put("error", it) }
                    put("started_at", run.startedAt)
                    run.finishedAt?.let { put("finished_at", it) }
                })
            }
        })
    }
    if (includeItems && status.items != null) {
        put("items", buildJsonArray {
            status.items.forEach { add(itemJson(it)) }
        })
    }
}

internal fun itemSnapshot(item: KnowledgeItemEntity): KnowledgeItemSnapshot = KnowledgeItemSnapshot(
    itemId = item.id,
    title = item.title,
    type = item.type,
    status = item.status,
    phase = itemStatusPhase(item.status),
    chunkCount = item.chunkCount,
    indexedGeneration = item.indexedGeneration,
    errorCode = item.errorCode,
    errorMessage = item.errorMessage,
    mime = item.mime,
    sizeBytes = item.sizeBytes,
    sourceUri = item.sourceUri,
    relativePath = item.relativePath,
    parentId = item.parentId,
    updatedAt = item.updatedAt,
)

internal fun itemStatusPhase(status: String): String = when (status) {
    KnowledgeItemEntity.STATUS_IDLE -> "queued"
    KnowledgeItemEntity.STATUS_PARSING -> "parsing"
    KnowledgeItemEntity.STATUS_CHUNKING -> "chunking"
    KnowledgeItemEntity.STATUS_EMBEDDING -> "embedding"
    KnowledgeItemEntity.STATUS_COMPLETED -> "indexed"
    KnowledgeItemEntity.STATUS_FAILED -> "failed"
    else -> status
}

internal fun itemJson(item: KnowledgeItemSnapshot): JsonObject = buildJsonObject {
    put("item_id", item.itemId)
    put("title", item.title)
    put("type", item.type)
    put("status", item.status)
    put("phase", item.phase)
    put("chunk_count", item.chunkCount)
    put("indexed_generation", item.indexedGeneration)
    item.errorCode?.let { put("error_code", it) }
    item.errorMessage?.let { put("error", it) }
    item.mime?.let { put("mime", it) }
    put("size_bytes", item.sizeBytes)
    item.sourceUri?.let { put("source", it) }
    item.relativePath?.let { put("relative_path", it) }
    item.parentId?.let { put("parent_id", it) }
    put("updated_at", item.updatedAt)
}
