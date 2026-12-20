package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeNoteEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallDiagnosis
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallHit

/** 知识库工具名称，供注册和 UI 共用。 */
object KnowledgeToolNames {
    const val SEARCH = "kb_search"
    const val RECALL_TEST = "kb_recall_test"
    const val READ = "kb_read"
    const val LIST = "kb_list"
    const val ADD_NOTE = "kb_note_add"
    const val EDIT_NOTE = "kb_note_edit"
    const val DELETE_ITEM = "kb_item_delete"
    const val REBUILD = "kb_rebuild"
    const val IMPORT_FILE = "kb_import_file"
    const val JOB_STATUS = "kb_job_status"
    const val ITEM_CHUNKS = "kb_item_chunks"
    const val RETRY = "kb_retry"
    const val LIBRARY_MANAGE = "kb_library_manage"

    val ALL = setOf(
        SEARCH, RECALL_TEST, READ, LIST, ADD_NOTE, EDIT_NOTE, DELETE_ITEM, REBUILD,
        IMPORT_FILE, JOB_STATUS, ITEM_CHUNKS, RETRY, LIBRARY_MANAGE,
    )
}

/**
 * 世界书与知识库合并后的对外工具名。
 *
 * 仍沿用原 KnowledgeBase 实现，但 UI/模型侧只展示一套“世界书 · …”工具；
 * 权限统一来自 assistant.lorebookIds，不再从 knowledge_base_assistant 读取新绑定。
 */
object WorldbookKnowledgeToolNames {
    const val SEARCH = "worldbook_search"
    const val RECALL_TEST = "worldbook_recall_test"
    const val READ = "worldbook_read"
    const val LIST = "worldbook_knowledge_list"
    const val ADD_NOTE = "worldbook_note_add"
    const val EDIT_NOTE = "worldbook_note_edit"
    const val DELETE_ITEM = "worldbook_item_delete"
    const val REBUILD = "worldbook_rebuild"
    const val IMPORT_FILE = "worldbook_import_file"
    const val JOB_STATUS = "worldbook_job_status"
    const val ITEM_CHUNKS = "worldbook_item_chunks"
    const val RETRY = "worldbook_retry"
    const val MANAGE = "worldbook_manage"

    val ALL = setOf(
        SEARCH, RECALL_TEST, READ, LIST, ADD_NOTE, EDIT_NOTE, DELETE_ITEM, REBUILD,
        IMPORT_FILE, JOB_STATUS, ITEM_CHUNKS, RETRY, MANAGE,
    )

    private val legacyToNew = mapOf(
        KnowledgeToolNames.SEARCH to SEARCH,
        KnowledgeToolNames.RECALL_TEST to RECALL_TEST,
        KnowledgeToolNames.READ to READ,
        KnowledgeToolNames.LIST to LIST,
        KnowledgeToolNames.ADD_NOTE to ADD_NOTE,
        KnowledgeToolNames.EDIT_NOTE to EDIT_NOTE,
        KnowledgeToolNames.DELETE_ITEM to DELETE_ITEM,
        KnowledgeToolNames.REBUILD to REBUILD,
        KnowledgeToolNames.IMPORT_FILE to IMPORT_FILE,
        KnowledgeToolNames.JOB_STATUS to JOB_STATUS,
        KnowledgeToolNames.ITEM_CHUNKS to ITEM_CHUNKS,
        KnowledgeToolNames.RETRY to RETRY,
        KnowledgeToolNames.LIBRARY_MANAGE to MANAGE,
    )

    fun fromLegacyOrNew(name: String): String = legacyToNew[name] ?: name
}

private fun String.worldbookKnowledgeDescription(): String = this
    .replace("knowledge base", "worldbook knowledge content")
    .replace("library", "worldbook")
    .replace("Libraries", "Worldbooks")
    .replace("libraries", "worldbooks")
    .replace("kb_list", WorldbookKnowledgeToolNames.LIST)
    .replace("kb_read", WorldbookKnowledgeToolNames.READ)
    .replace("kb_search", WorldbookKnowledgeToolNames.SEARCH)
    .replace("kb_job_status", WorldbookKnowledgeToolNames.JOB_STATUS)
    .replace("kb_item_chunks", WorldbookKnowledgeToolNames.ITEM_CHUNKS)
    .replace("kb_rebuild", WorldbookKnowledgeToolNames.REBUILD)
    .replace("kb_retry", WorldbookKnowledgeToolNames.RETRY)
    .replace("kb_recall_test", WorldbookKnowledgeToolNames.RECALL_TEST)
    .replace("kb_note_add", WorldbookKnowledgeToolNames.ADD_NOTE)
    .replace("kb_note_edit", WorldbookKnowledgeToolNames.EDIT_NOTE)
    .replace("kb_item_delete", WorldbookKnowledgeToolNames.DELETE_ITEM)
    .replace("kb_import_file", WorldbookKnowledgeToolNames.IMPORT_FILE)
    .replace("kb_library_manage", WorldbookKnowledgeToolNames.MANAGE)

/** 单次 `kb_search` 最多返回多少条命中；`topK` 参数再大也压到这个上限。 */
internal const val KB_SEARCH_MAX_TOP_K = 20

/** 单次 `kb_search` 默认条数，与知识库的 `DEFAULT_TOP_K` 保持一致。 */
internal const val KB_SEARCH_DEFAULT_TOP_K = 6

/** `kb_read` 单次最多吐多少字符，防止一个超大条目的全文把上下文塞满。 */
internal const val KB_READ_MAX_CHARS = 16_000

/** `kb_list` 单个库最多列多少条目，超出时提示还有更多。 */
internal const val KB_LIST_MAX_ITEMS = 200

/**
 * 知识库工具的作用域来源。
 *
 * 抽象成接口只为一件事：让单测不必构造需要 `Context` 的 `KnowledgeEmbeddingResolver`。
 * 生产实现是 [KnowledgeBaseToolScope] 的唯一构造方式——把 `KnowledgeRepository` 与召回器绑到**一个角色**上。
 */
interface KnowledgeBaseScope {
    /** 该角色可访问的库；空列表表示没有绑定任何库。 */
    suspend fun accessibleBases(): List<KnowledgeBaseEntity>

    /** 在指定库上做一次召回。越权库由调用方拦截，不会传进来。 */
    suspend fun recall(base: KnowledgeBaseEntity, query: String, topK: Int): List<KnowledgeRecallHit>

    /** 某条目在当前代次下的分块正文，按 ordinal 升序。 */
    suspend fun chunks(itemId: String, generation: Int): List<String>

    /** 某库的条目（不含目录容器的正文）。 */
    suspend fun items(baseId: String): List<KnowledgeItemEntity>

    suspend fun addNote(base: KnowledgeBaseEntity, title: String, markdown: String): String =
        error("Knowledge note editing is unavailable")

    suspend fun editNote(base: KnowledgeBaseEntity, itemId: String, title: String?, markdown: String): Unit =
        error("Knowledge note editing is unavailable")

    suspend fun deleteItem(base: KnowledgeBaseEntity, itemId: String): Unit =
        error("Knowledge item deletion is unavailable")

    suspend fun rebuildLibrary(base: KnowledgeBaseEntity): Unit = error("Knowledge indexing is unavailable")

    suspend fun rebuildItem(base: KnowledgeBaseEntity, itemId: String): Unit = error("Knowledge indexing is unavailable")

    suspend fun importFile(
        base: KnowledgeBaseEntity,
        path: String,
        title: String?,
        parentId: String?,
    ): KnowledgeImportOutcome = error("Knowledge file import is unavailable")

    suspend fun jobStatus(base: KnowledgeBaseEntity, includeItems: Boolean): KnowledgeJobStatus =
        error("Knowledge job status is unavailable")

    suspend fun itemChunks(
        base: KnowledgeBaseEntity,
        item: KnowledgeItemEntity,
        offset: Int,
        limit: Int,
        includeText: Boolean,
        previewChars: Int,
    ): KnowledgeItemChunksView = error("Knowledge chunk inspection is unavailable")

    suspend fun retry(
        base: KnowledgeBaseEntity,
        itemIds: List<String>?,
    ): List<String> = error("Knowledge retry is unavailable")

    suspend fun manageLibrary(
        action: String,
        baseId: String?,
        name: String?,
        groupId: String?,
        bindSelf: Boolean,
    ): KnowledgeLibraryManageResult = error("Knowledge library management is unavailable")

    suspend fun deleteItems(base: KnowledgeBaseEntity, itemIds: List<String>): List<String> =
        itemIds.map { itemId ->
            deleteItem(base, itemId)
            itemId
        }

    suspend fun diagnose(baseId: String): KnowledgeRecallDiagnosis? = null
}

/**
 * 作用域强制落在 [KnowledgeBaseScope] 上：`assistantId` 在构造时固定，
 * 所有库都必须先出现在 `accessibleBases()` 里。越权请求（传了不属于本角色的 `baseId`）返回可读错误，
 * 而不是静默返回空结果——空结果会让模型以为「库里没有」，错误会让它知道该换个问法或告诉用户去绑定。
 */
internal fun buildKnowledgeBaseTools(scope: KnowledgeBaseScope): List<Tool> = listOf(
    buildKbSearchTool(scope),
    buildKbRecallTestTool(scope),
    buildKbReadTool(scope),
    buildKbListTool(scope),
    buildKbAddNoteTool(scope),
    buildKbEditNoteTool(scope),
    buildKbDeleteItemTool(scope),
    buildKbRebuildTool(scope),
    buildKbImportFileTool(scope),
    buildKbJobStatusTool(scope),
    buildKbItemChunksTool(scope),
    buildKbRetryTool(scope),
    buildKbLibraryManageTool(scope),
)

/** 只注册一套世界书知识工具（显示名由中文描述中的“世界书”语义承担）。 */
internal fun buildWorldbookKnowledgeTools(scope: KnowledgeBaseScope): List<Tool> =
    buildKnowledgeBaseTools(scope).map { tool ->
        val renamed = WorldbookKnowledgeToolNames.fromLegacyOrNew(tool.name)
        if (renamed == WorldbookKnowledgeToolNames.MANAGE) {
            tool.copy(
                name = renamed,
                description = "世界书 · 知识内容管理（list/delete/bind/unbind）：列出世界书知识内容状态、删除知识内容，" +
                    "或调整当前角色与世界书知识内容的绑定；世界书本身仍通过 worldbook_create / worldbook_update 管理。",
                parameters = {
                    InputSchema.Obj(
                        properties = buildJsonObject {
                            put("action", buildJsonObject {
                                put("type", "string")
                                put("enum", buildJsonArray {
                                    listOf("list", "delete", "bind", "unbind").forEach { add(JsonPrimitive(it)) }
                                })
                                put("description", "list | delete | bind | unbind")
                            })
                            put("base_id", buildJsonObject {
                                put("type", "string")
                                put("description", "Worldbook id (required for delete/bind/unbind)")
                            })
                        },
                        required = listOf("action"),
                    )
                },
            )
        } else {
            tool.copy(
                name = renamed,
                description = "世界书 · 知识内容工具（含世界书条目 + 文件知识检索/召回）。" +
                    tool.description.worldbookKnowledgeDescription(),
                parameters = {
                    when (val schema = tool.parameters()) {
                        is InputSchema.Obj -> InputSchema.Obj(
                            properties = JsonObject(
                                schema.properties.mapValues { (_, value) ->
                                    val property = value as? JsonObject ?: return@mapValues value
                                    val description = (property["description"] as? JsonPrimitive)
                                        ?.contentOrNull
                                        ?: return@mapValues value
                                    JsonObject(
                                        property + (
                                            "description" to JsonPrimitive(
                                                description.worldbookKnowledgeDescription()
                                            )
                                        )
                                    )
                                }
                            ),
                            required = schema.required,
                        )
                        else -> schema
                    }
                },
            )
        }
    }

private fun buildKbSearchTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.SEARCH,
    description = """
        Search the user's own private knowledge base (documents, notes and saved web pages the user
        imported into LuzzyRi). This is NOT the internet and NOT web search: results only come from
        files the user deliberately added, and only from the libraries this character is bound to.
        Returns the best-matching passages with the library name, item title, chunk ordinal and a
        similarity score. Use kb_read to read a whole item after finding it here.
        If the user asks something that sounds like it could be in their own documents, prefer this
        over web search. When it returns no hits or a not_bound error, say so plainly instead of
        inventing an answer.
    """.trimIndent(),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("query", buildJsonObject {
                    put("type", "string")
                    put("description", "What to look for, in natural language")
                })
                put("top_k", buildJsonObject {
                    put("type", "integer")
                    put(
                        "description",
                        "How many passages to return, 1-$KB_SEARCH_MAX_TOP_K (default $KB_SEARCH_DEFAULT_TOP_K)"
                    )
                })
                put("base_id", buildJsonObject {
                    put("type", "string")
                    put(
                        "description",
                        "Optional: search only this library. Omit to search every library this " +
                            "character is bound to. Use kb_list to see the ids."
                    )
                })
            },
            required = listOf("query"),
        )
    },
    execute = { args ->
        val obj = args.jsonObject
        val query = (obj["query"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (query.isEmpty()) return@Tool errorOutput("query is required")
        val topK = ((obj["top_k"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
            ?: KB_SEARCH_DEFAULT_TOP_K).coerceIn(1, KB_SEARCH_MAX_TOP_K)
        val requestedBaseId = (obj["base_id"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        val accessible = scope.accessibleBases()
        if (accessible.isEmpty()) return@Tool errorOutput(NOT_BOUND_MESSAGE)

        val targets = if (requestedBaseId == null) {
            accessible
        } else {
            val hit = accessible.firstOrNull { it.id == requestedBaseId }
                ?: return@Tool errorOutput(
                    "Library $requestedBaseId is not available to this character. " +
                        "Call ${KnowledgeToolNames.LIST} to see the libraries it can use."
                )
            listOf(hit)
        }

        // 逐库召回后按分数合并：每个库有自己的阈值与 topK 配置，跨库统一排序才符合「一次问到底」的直觉。
        val merged = mutableListOf<Pair<KnowledgeBaseEntity, KnowledgeRecallHit>>()
        for (base in targets) {
            val hits = runCatching {
                scope.recall(base, query, minOf(topK, base.topK.coerceIn(1, KB_SEARCH_MAX_TOP_K)))
            }.getOrElse { error ->
                // 单个库失败（比如没配嵌入模型）不该拖垮整次检索，但必须让模型知道这个库没查成。
                merged += base to KnowledgeRecallHit(
                    chunkId = "",
                    itemId = "",
                    itemTitle = "",
                    ordinal = -1,
                    heading = null,
                    text = "error: ${error.message ?: "recall failed"}",
                    score = -1f,
                    scoreKind = "error",
                )
                emptyList()
            }
            hits.forEach { merged += base to it }
        }

        val failures = merged.filter { it.second.scoreKind == "error" }
        val real = merged.filter { it.second.scoreKind != "error" }
            .sortedWith(compareByDescending<Pair<KnowledgeBaseEntity, KnowledgeRecallHit>> { it.second.score })
            .take(topK)
        val diagnostics = if (real.isEmpty()) collectDiagnostics(scope, targets) else emptyList()

        toolOutput {
            put("libraries_searched", buildJsonArray { targets.forEach { add(JsonPrimitive(it.name)) } })
            if (real.isEmpty()) {
                put(
                    "message",
                    if (failures.isNotEmpty()) {
                        "No passages could be retrieved. Some libraries reported an error; " +
                            "the user may need to configure an embedding model or rebuild the index."
                    } else {
                        "No passage in the user's knowledge base matched this query. " +
                            "Do not invent an answer from it."
                    }
                )
            }
            put("hits", buildJsonArray {
                real.forEach { (base, hit) ->
                    add(buildJsonObject {
                        put("base_id", base.id)
                        put("library", base.name)
                        put("chunk_id", hit.chunkId)
                        put("item_id", hit.itemId)
                        put("title", hit.itemTitle)
                        put("source_file", hit.itemTitle)
                        put("ordinal", hit.ordinal)
                        hit.heading?.takeIf { it.isNotBlank() }?.let { put("heading", it) }
                        put("score", hit.score)
                        put("text", hit.text)
                    })
                }
            })
            if (failures.isNotEmpty()) {
                put("errors", buildJsonArray {
                    failures.forEach { (base, hit) ->
                        add(buildJsonObject {
                            put("library", base.name)
                            put("reason", hit.text.removePrefix("error: "))
                        })
                    }
                })
            }
            if (diagnostics.isNotEmpty()) {
                put("diagnostics", buildJsonArray {
                    diagnostics.forEach { (base, diagnosis) ->
                        add(diagnoseJson(base, diagnosis))
                    }
                })
            }
        }
    },
)

private fun buildKbRecallTestTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.RECALL_TEST,
    description = "Test vector recall against libraries bound to this character. This is a read-only test and returns scores.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("query", buildJsonObject { put("type", "string") })
                put("base_id", buildJsonObject { put("type", "string") })
                put("top_k", buildJsonObject { put("type", "integer") })
            },
            required = listOf("query"),
        )
    },
    execute = { args ->
        val obj = args.jsonObject
        val query = (obj["query"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (query.isEmpty()) return@Tool errorOutput("query is required")
        val maxHits = ((obj["top_k"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
            ?: KB_SEARCH_DEFAULT_TOP_K).coerceIn(1, KB_SEARCH_MAX_TOP_K)
        val baseId = (obj["base_id"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val accessible = scope.accessibleBases()
        if (accessible.isEmpty()) return@Tool errorOutput(NOT_BOUND_MESSAGE)
        val targets = if (baseId == null) accessible else {
            accessible.filter { it.id == baseId }.ifEmpty {
                return@Tool errorOutput("Library $baseId is not available to this character.")
            }
        }
        val allHits = mutableListOf<Pair<KnowledgeBaseEntity, KnowledgeRecallHit>>()
        val errors = mutableListOf<Pair<String, String>>()
        for (base in targets) {
            val topK = minOf(maxHits, base.topK.coerceIn(1, KB_SEARCH_MAX_TOP_K))
            val hits = runCatching { scope.recall(base, query, topK) }
            hits.onSuccess { found -> allHits += found.map { base to it } }
                .onFailure { error -> errors += base.name to (error.message ?: "recall failed") }
        }
        val ranked = allHits.filter { (base, hit) ->
            val threshold = base.threshold.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
            hit.score >= threshold
        }.sortedByDescending { it.second.score }.take(maxHits)
        val diagnostics = if (ranked.isEmpty()) collectDiagnostics(scope, targets) else emptyList()
        toolOutput {
            put("libraries_tested", buildJsonArray { targets.forEach { add(JsonPrimitive(it.name)) } })
            put("hits", buildJsonArray {
                ranked.forEach { (base, hit) ->
                    add(buildJsonObject {
                        put("base_id", base.id)
                        put("library", base.name)
                        put("chunk_id", hit.chunkId)
                        put("item_id", hit.itemId)
                        put("title", hit.itemTitle)
                        put("source_file", hit.itemTitle)
                        put("ordinal", hit.ordinal)
                        hit.heading?.takeIf { it.isNotBlank() }?.let { put("heading", it) }
                        put("score", hit.score)
                        put("text", hit.text)
                    })
                }
            })
            if (ranked.isEmpty() && errors.isEmpty()) put("message", "No passages met the configured similarity threshold.")
            if (errors.isNotEmpty()) {
                put("errors", buildJsonArray {
                    errors.forEach { (library, reason) ->
                        add(buildJsonObject {
                            put("library", library)
                            put("reason", reason)
                        })
                    }
                })
            }
            if (diagnostics.isNotEmpty()) {
                put("diagnostics", buildJsonArray {
                    diagnostics.forEach { (base, diagnosis) ->
                        add(diagnoseJson(base, diagnosis))
                    }
                })
            }
        }
    },
)

private fun buildKbReadTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.READ,
    description = """
        Read a whole item from the user's own knowledge base. Pass the item_id returned by
        ${KnowledgeToolNames.SEARCH} or ${KnowledgeToolNames.LIST}. Returns the item title, type and
        its full text (assembled from the indexed chunks of the current generation), truncated at
        $KB_READ_MAX_CHARS characters with a "truncated" flag when the item is longer.
        Only items inside libraries this character is bound to can be read.
    """.trimIndent(),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("item_id", buildJsonObject {
                    put("type", "string")
                    put("description", "Item id from kb_search or kb_list")
                })
                put("chunk_ordinal", buildJsonObject {
                    put("type", "integer")
                    put(
                        "description",
                        "Optional: read only this chunk (0-based) instead of the whole item"
                    )
                })
            },
            required = listOf("item_id"),
        )
    },
    execute = { args ->
        val obj = args.jsonObject
        val itemId = (obj["item_id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (itemId.isEmpty()) return@Tool errorOutput("item_id is required")
        val onlyOrdinal = (obj["chunk_ordinal"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

        val accessible = scope.accessibleBases()
        if (accessible.isEmpty()) return@Tool errorOutput(NOT_BOUND_MESSAGE)

        // 只能逐库找：`Sequence.mapNotNull` 的 lambda 不是 suspend，不能直接调 scope.items()。
        var foundBase: KnowledgeBaseEntity? = null
        var foundItem: KnowledgeItemEntity? = null
        for (candidate in accessible) {
            val hit = scope.items(candidate.id).firstOrNull { it.id == itemId }
            if (hit != null) {
                foundBase = candidate
                foundItem = hit
                break
            }
        }
        val base = foundBase
        val item = foundItem
        if (base == null || item == null) {
            return@Tool errorOutput(
                "Item $itemId is not in any library this character can read. " +
                    "Call ${KnowledgeToolNames.LIST} to see what is available."
            )
        }

        val chunks = scope.chunks(itemId, base.generation)
        if (chunks.isEmpty()) {
            return@Tool toolOutput {
                put("item_id", itemId)
                put("library", base.name)
                put("title", item.title)
                put("type", item.type)
                put("status", item.status)
                put("chunk_count", 0)
                item.errorMessage?.takeIf { it.isNotBlank() }?.let { put("error", it) }
                put(
                    "message",
                    "This item has no indexed text in the current index generation. " +
                        "Use kb_job_status / kb_item_chunks to inspect the failure or parser preview, " +
                        "or rebuild the library index with kb_rebuild / kb_retry."
                )
            }
        }

        val selected = if (onlyOrdinal == null) {
            chunks
        } else {
            val single = chunks.getOrNull(onlyOrdinal)
                ?: return@Tool errorOutput(
                    "chunk_ordinal $onlyOrdinal is out of range; this item has ${chunks.size} chunks (0-based)."
                )
            listOf(single)
        }

        val full = selected.joinToString("\n\n")
        val truncated = full.length > KB_READ_MAX_CHARS
        toolOutput {
            put("item_id", itemId)
            put("library", base.name)
            put("title", item.title)
            put("type", item.type)
            put("chunk_count", chunks.size)
            onlyOrdinal?.let { put("chunk_ordinal", it) }
            if (truncated) put("truncated", true)
            put("text", if (truncated) full.take(KB_READ_MAX_CHARS) else full)
        }
    },
)

private fun buildKbListTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.LIST,
    description = """
        List the knowledge libraries this character is bound to, and optionally the items inside one
        of them. Use it to find out what the user has made available before searching, or when
        ${KnowledgeToolNames.SEARCH} returns nothing. Library ids are stable and can be passed to
        ${KnowledgeToolNames.SEARCH} as base_id.
    """.trimIndent(),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("base_id", buildJsonObject {
                    put("type", "string")
                    put("description", "Optional: list the items of this library instead of just the libraries")
                })
            },
        )
    },
    execute = { args ->
        val requestedBaseId = ((args.jsonObject)["base_id"] as? JsonPrimitive)
            ?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        val accessible = scope.accessibleBases()
        if (accessible.isEmpty()) return@Tool errorOutput(NOT_BOUND_MESSAGE)

        if (requestedBaseId == null) {
            return@Tool toolOutput {
                put("libraries", buildJsonArray {
                    accessible.forEach { base ->
                        add(buildJsonObject {
                            put("base_id", base.id)
                            put("name", base.name)
                            put("item_count", base.itemCount)
                            put("indexed", base.dimensions > 0 && base.generation > 0)
                            put("status", base.status)
                            put("generation", base.generation)
                            put("dimensions", base.dimensions)
                            base.embeddingModelId?.let { put("embedding_model_id", it) }
                        })
                    }
                })
            }
        }

        val base = accessible.firstOrNull { it.id == requestedBaseId }
            ?: return@Tool errorOutput(
                "Library $requestedBaseId is not available to this character."
            )
        val items = scope.items(base.id).filter { it.type != KnowledgeItemEntity.TYPE_DIRECTORY }
        val shown = items.take(KB_LIST_MAX_ITEMS)
        toolOutput {
            put("base_id", base.id)
            put("library", base.name)
            put("item_count", items.size)
            if (items.size > shown.size) put("truncated", true)
            put("items", buildJsonArray {
                shown.forEach { item ->
                    add(buildJsonObject {
                        put("item_id", item.id)
                        put("title", item.title)
                        put("type", item.type)
                        put("status", item.status)
                        put("chunk_count", item.chunkCount)
                        item.mime?.takeIf { it.isNotBlank() }?.let { put("mime", it) }
                        put("size_bytes", item.sizeBytes)
                        item.sourceUri?.takeIf { it.isNotBlank() }?.let { put("source", it) }
                        item.relativePath?.takeIf { it.isNotBlank() }?.let { put("relative_path", it) }
                        item.parentId?.let { put("parent_id", it) }
                        put("updated_at", item.updatedAt)
                        item.errorMessage?.takeIf { it.isNotBlank() }?.let { put("error", it) }
                    })
                }
            })
        }
    },
)

private fun buildKbAddNoteTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.ADD_NOTE,
    description = "Create a Markdown note in one of this character's bound libraries and queue its indexing.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("base_id", buildJsonObject { put("type", "string") })
                put("title", buildJsonObject { put("type", "string") })
                put("markdown", buildJsonObject { put("type", "string") })
            },
            required = listOf("base_id", "title", "markdown"),
        )
    },
    execute = { args ->
        val obj = args.jsonObject
        val baseId = (obj["base_id"] as? JsonPrimitive)?.contentOrNull
        val base = findBoundBase(scope, baseId) ?: return@Tool errorOutput("The requested library is not bound to this character.")
        val title = (obj["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val markdown = (obj["markdown"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (title.isBlank()) return@Tool errorOutput("title is required")
        if (markdown.isBlank()) return@Tool errorOutput("markdown is required")
        if (markdown.length > KnowledgeNoteEntity.MAX_MARKDOWN_LENGTH) {
            return@Tool errorOutput("markdown exceeds the 1,000,000 character limit")
        }
        runCatching { scope.addNote(base, title, markdown) }.fold(
            onSuccess = { id -> toolOutput { put("base_id", base.id); put("item_id", id); put("status", "index_queued") } },
            onFailure = { error -> errorOutput(error.message ?: "Could not create note") },
        )
    },
)

private fun buildKbEditNoteTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.EDIT_NOTE,
    description = "Edit the title or Markdown body of a note inside a library bound to this character, then reindex it.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("base_id", buildJsonObject { put("type", "string") })
                put("item_id", buildJsonObject { put("type", "string") })
                put("title", buildJsonObject { put("type", "string") })
                put("markdown", buildJsonObject { put("type", "string") })
            },
            required = listOf("base_id", "item_id", "markdown"),
        )
    },
    execute = { args ->
        val obj = args.jsonObject
        val baseId = (obj["base_id"] as? JsonPrimitive)?.contentOrNull
        val base = findBoundBase(scope, baseId) ?: return@Tool errorOutput("The requested library is not bound to this character.")
        val itemId = (obj["item_id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val title = (obj["title"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val markdown = (obj["markdown"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (itemId.isBlank()) return@Tool errorOutput("item_id is required")
        if (markdown.isBlank()) return@Tool errorOutput("markdown is required")
        if (markdown.length > KnowledgeNoteEntity.MAX_MARKDOWN_LENGTH) {
            return@Tool errorOutput("markdown exceeds the 1,000,000 character limit")
        }
        runCatching { scope.editNote(base, itemId, title, markdown) }.fold(
            onSuccess = { toolOutput { put("base_id", base.id); put("item_id", itemId); put("status", "index_queued") } },
            onFailure = { error -> errorOutput(error.message ?: "Could not edit note") },
        )
    },
)

private fun buildKbRebuildTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.REBUILD,
    description = "Queue vector embedding and index rebuild for a bound library. Pass item_id/item_ids to re-embed specific items (the worker upgrades to a full rebuild when the embedding model changed or no committed generation exists).",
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
        val baseId = (obj["base_id"] as? JsonPrimitive)?.contentOrNull
        val base = findBoundBase(scope, baseId) ?: return@Tool errorOutput("The requested library is not bound to this character.")
        val itemId = (obj["item_id"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val itemIds = (obj["item_ids"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { id -> id.isNotEmpty() } }
            .orEmpty()
            .distinct()
        runCatching {
            when {
                itemId != null -> scope.rebuildItem(base, itemId)
                itemIds.isNotEmpty() -> itemIds.forEach { scope.rebuildItem(base, it) }
                else -> scope.rebuildLibrary(base)
            }
        }.fold(
            onSuccess = {
                toolOutput {
                    put("base_id", base.id)
                    itemId?.let { put("item_id", it) }
                    if (itemIds.isNotEmpty()) put("item_ids", buildJsonArray { itemIds.forEach { add(JsonPrimitive(it)) } })
                    put("status", "index_queued")
                }
            },
            onFailure = { error -> errorOutput(error.message ?: "Could not queue indexing") },
        )
    },
)

private fun buildKbDeleteItemTool(scope: KnowledgeBaseScope): Tool = Tool(
    name = KnowledgeToolNames.DELETE_ITEM,
    description = "Request user approval to remove one or more non-directory items and their indexed data from a library bound to this character. Pass item_id or item_ids. A notebook note imported into the library remains in the notebook.",
    needsApproval = { true },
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
        val baseId = (obj["base_id"] as? JsonPrimitive)?.contentOrNull
        val base = findBoundBase(scope, baseId)
            ?: return@Tool errorOutput("The requested library is not bound to this character.")
        val itemId = (obj["item_id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val itemIds = ((if (itemId.isNotBlank()) listOf(itemId) else emptyList()) +
            (obj["item_ids"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { id -> id.isNotEmpty() } }
                .orEmpty())
            .distinct()
        if (itemIds.isEmpty()) return@Tool errorOutput("item_id or item_ids is required")
        runCatching {
            if (itemIds.size == 1) {
                scope.deleteItem(base, itemIds.first())
                itemIds
            } else {
                scope.deleteItems(base, itemIds)
            }
        }.fold(
            onSuccess = { deleted ->
                toolOutput {
                    put("base_id", base.id)
                    put("item_id", deleted.firstOrNull() ?: itemIds.first())
                    put("item_ids", buildJsonArray { deleted.forEach { add(JsonPrimitive(it)) } })
                    put("deleted_count", deleted.size)
                    put("status", "deleted")
                }
            },
            onFailure = { error -> errorOutput(error.message ?: "Could not delete knowledge item") },
        )
    },
)

internal suspend fun findBoundBase(scope: KnowledgeBaseScope, baseId: String?): KnowledgeBaseEntity? {
    val id = baseId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return scope.accessibleBases().firstOrNull { it.id == id }
}

internal suspend fun collectDiagnostics(
    scope: KnowledgeBaseScope,
    targets: List<KnowledgeBaseEntity>,
): List<Pair<KnowledgeBaseEntity, KnowledgeRecallDiagnosis>> =
    targets.mapNotNull { base ->
        val diagnosis = runCatching { scope.diagnose(base.id) }.getOrNull()
        if (diagnosis != null && !diagnosis.ready && !diagnosis.reason.isNullOrBlank()) base to diagnosis else null
    }

internal fun diagnoseJson(
    base: KnowledgeBaseEntity,
    diagnosis: KnowledgeRecallDiagnosis,
): kotlinx.serialization.json.JsonObject = buildJsonObject {
    put("base_id", base.id)
    put("library", base.name)
    put("reason", diagnosis.reason.orEmpty())
    diagnosis.configuredModelId?.let { put("configured_model_id", it) }
    diagnosis.resolvedModelId?.let { put("resolved_model_id", it) }
    diagnosis.resolvedModelLabel?.let { put("resolved_model_label", it) }
    put("configured_model_valid", diagnosis.configuredModelValid)
    put("used_fallback", diagnosis.usedFallback)
    put("dimensions", diagnosis.dimensions)
    put("generation", diagnosis.generation)
    put("vector_count", diagnosis.vectorCount)
    if (diagnosis.availableModels.isNotEmpty()) {
        put("available_models", buildJsonArray {
            diagnosis.availableModels.forEach { model ->
                add(buildJsonObject {
                    put("model_id", model.modelId)
                    put("provider_id", model.providerId)
                    put("provider", model.providerName)
                    put("name", model.modelName)
                    put("supports_media", model.supportsMedia)
                })
            }
        })
    }
}

/** 没有绑定任何库时的统一错误：模型与用户都能看懂，且不会把它误当成「库里没内容」。 */
internal const val NOT_BOUND_MESSAGE: String =
    "This character is not bound to any worldbook with knowledge content, so there is nothing to search. " +
        "Tell the user to open worldbook settings, bind at least one worldbook to the character, " +
        "and enable the worldbook tool."

internal fun errorOutput(message: String): List<UIMessagePart> = toolOutput { put("error", message) }

internal fun toolOutput(builder: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): List<UIMessagePart> =
    listOf(UIMessagePart.Text(buildJsonObject(builder).toString()))
