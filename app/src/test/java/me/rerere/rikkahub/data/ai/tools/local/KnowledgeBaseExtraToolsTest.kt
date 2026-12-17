package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeBaseExtraToolsTest {

    private fun base(id: String = "b1", name: String = "Library") = KnowledgeBaseEntity(
        id = id,
        name = name,
        dimensions = 1024,
        generation = 2,
        itemCount = 2,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun item(id: String, baseId: String = "b1", status: String = KnowledgeItemEntity.STATUS_FAILED) =
        KnowledgeItemEntity(
            id = id,
            baseId = baseId,
            type = KnowledgeItemEntity.TYPE_FILE,
            title = "$id.md",
            status = status,
            createdAt = 1L,
            updatedAt = 1L,
        )

    private class ExtraScope(
        private val bases: MutableList<KnowledgeBaseEntity> = mutableListOf(),
        private val itemsByBase: MutableMap<String, MutableList<KnowledgeItemEntity>> = mutableMapOf(),
    ) : KnowledgeBaseScope {
        val imported = mutableListOf<Pair<String, String>>()
        val retries = mutableListOf<List<String>?>()
        val rebuiltItems = mutableListOf<String>()
        val managed = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        var importOutcome: (String) -> KnowledgeImportOutcome = { path ->
            KnowledgeImportOutcome(
                itemId = "new-1",
                title = path.substringAfterLast('/'),
                status = KnowledgeItemEntity.STATUS_IDLE,
                duplicate = false,
                chunkCount = 0,
                mime = "text/markdown",
                sizeBytes = 12,
                relativePath = "knowledge/b1/new-1/a.md",
                sourceUri = path,
            )
        }
        var status: KnowledgeJobStatus = KnowledgeJobStatus(
            baseId = "b1",
            baseName = "Library",
            baseStatus = "indexing",
            activeGeneration = 2,
            stagedGeneration = 3,
            dimensions = 1024,
            chunkCount = 5,
            itemCount = 2,
            embeddingModelId = "missing-model",
            embeddingModelResolvedId = "gemini-embedding-2",
            embeddingModelLabel = "Google / Gemini Embedding 2",
            embeddingModelValid = false,
            embeddingFallbackUsed = true,
            embeddingMessage = "Configured model is invalid; fallback in use",
            availableModels = emptyList(),
            run = KnowledgeIndexRunSnapshot(
                id = "run-1",
                generation = 3,
                phase = "parse",
                state = "embedding",
                totalItems = 2,
                doneItems = 1,
                failedItems = 0,
                currentItemId = "i2",
                errorMessage = null,
                startedAt = 10L,
                finishedAt = null,
            ),
            recentRuns = emptyList(),
            workState = "RUNNING",
            itemStatusCounts = mapOf("completed" to 1, "embedding" to 1),
            items = null,
        )
        var chunkView: KnowledgeItemChunksView? = null
        var manageHandler: (String, String?, String?, String?, Boolean) -> KnowledgeLibraryManageResult =
            { action, baseId, name, _, _ ->
                KnowledgeLibraryManageResult(action = action, baseId = baseId, name = name, bound = action != "unbind")
            }

        override suspend fun accessibleBases(): List<KnowledgeBaseEntity> = bases
        override suspend fun recall(base: KnowledgeBaseEntity, query: String, topK: Int): List<KnowledgeRecallHit> = emptyList()
        override suspend fun chunks(itemId: String, generation: Int): List<String> = emptyList()
        override suspend fun items(baseId: String): List<KnowledgeItemEntity> = itemsByBase[baseId].orEmpty()

        override suspend fun importFile(
            base: KnowledgeBaseEntity,
            path: String,
            title: String?,
            parentId: String?,
        ): KnowledgeImportOutcome {
            imported += base.id to path
            return importOutcome(path)
        }

        override suspend fun jobStatus(base: KnowledgeBaseEntity, includeItems: Boolean): KnowledgeJobStatus =
            if (includeItems) status.copy(items = itemsByBase[base.id].orEmpty().map(::itemSnapshot)) else status

        override suspend fun itemChunks(
            base: KnowledgeBaseEntity,
            item: KnowledgeItemEntity,
            offset: Int,
            limit: Int,
            includeText: Boolean,
            previewChars: Int,
        ): KnowledgeItemChunksView = chunkView ?: KnowledgeItemChunksView(
            item = itemSnapshot(item),
            generation = base.generation,
            indexed = true,
            totalChunks = 2,
            offset = offset,
            limit = limit,
            chunks = listOf(
                KnowledgeChunkView(
                    chunkId = "c0",
                    ordinal = 0,
                    heading = "Intro",
                    text = if (includeText) "hello" else null,
                    tokenEstimate = 2,
                    startOffset = 0,
                    endOffset = 5,
                    contentHash = "h0",
                )
            ),
        )

        override suspend fun retry(base: KnowledgeBaseEntity, itemIds: List<String>?): List<String> {
            retries += itemIds
            return itemIds ?: emptyList()
        }

        override suspend fun rebuildItem(base: KnowledgeBaseEntity, itemId: String) {
            rebuiltItems += itemId
        }

        override suspend fun deleteItems(base: KnowledgeBaseEntity, itemIds: List<String>): List<String> {
            deleted += itemIds
            return itemIds
        }

        override suspend fun manageLibrary(
            action: String,
            baseId: String?,
            name: String?,
            groupId: String?,
            bindSelf: Boolean,
        ): KnowledgeLibraryManageResult {
            if (action in setOf("rename", "delete", "unbind")) {
                val id = baseId?.trim().orEmpty()
                require(id.isNotEmpty() && bases.any { it.id == id }) {
                    "The requested library is not bound to this character."
                }
            }
            managed += action
            return manageHandler(action, baseId, name, groupId, bindSelf)
        }
    }

    private suspend fun Tool.call(args: JsonObject): JsonObject {
        val text = execute(args).filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun tool(scope: KnowledgeBaseScope, name: String): Tool =
        buildKnowledgeBaseTools(scope).single { it.name == name }

    @Test
    fun `kb_import_file imports a batch and reports duplicates and failures`() = runBlocking {
        val scope = ExtraScope(mutableListOf(base()), mutableMapOf("b1" to mutableListOf()))
        scope.importOutcome = { path ->
            when {
                path.contains("dup") -> KnowledgeImportOutcome(
                    "existing", "dup.md", "completed", true, 2, "text/markdown", 30,
                    "knowledge/b1/existing/dup.md", path,
                )
                path.contains("missing") -> error("File not found: $path")
                else -> KnowledgeImportOutcome(
                    "new-1", "a.md", "idle", false, 0, "text/markdown", 12,
                    "knowledge/b1/new-1/a.md", path,
                )
            }
        }
        val out = tool(scope, KnowledgeToolNames.IMPORT_FILE).call(
            buildJsonObject {
                put("base_id", "b1")
                put("paths", kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("/workspace/a.md"))
                    add(kotlinx.serialization.json.JsonPrimitive("/workspace/dup.md"))
                    add(kotlinx.serialization.json.JsonPrimitive("/workspace/missing.pdf"))
                })
            }
        )
        assertEquals(1, out["imported"]!!.jsonPrimitive.int)
        assertEquals(1, out["duplicates"]!!.jsonPrimitive.int)
        assertEquals(1, out["failed"]!!.jsonPrimitive.int)
        assertEquals(3, out["results"]!!.jsonArray.size)
    }

    @Test
    fun `kb_job_status returns progress embedding validity and items`() = runBlocking {
        val scope = ExtraScope(
            mutableListOf(base()),
            mutableMapOf("b1" to mutableListOf(item("i1", status = "completed"), item("i2", status = "embedding"))),
        )
        val out = tool(scope, KnowledgeToolNames.JOB_STATUS).call(
            buildJsonObject {
                put("base_id", "b1")
                put("include_items", true)
            }
        )
        val status = out["status"]!!.jsonObject
        assertEquals("embedding", status["phase"]!!.jsonPrimitive.content)
        assertEquals("RUNNING", status["work_state"]!!.jsonPrimitive.content)
        assertFalse(status["embedding_model_valid"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(status["embedding_fallback_used"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(50, status["run"]!!.jsonObject["progress_percent"]!!.jsonPrimitive.int)
        assertEquals(2, status["items"]!!.jsonArray.size)
        assertEquals("i2", status["items"]!!.jsonArray[1].jsonObject["item_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `kb_item_chunks returns chunk layout and honors include_text`() = runBlocking {
        val scope = ExtraScope(
            mutableListOf(base()),
            mutableMapOf("b1" to mutableListOf(item("i1", status = "completed"))),
        )
        val out = tool(scope, KnowledgeToolNames.ITEM_CHUNKS).call(
            buildJsonObject {
                put("item_id", "i1")
                put("include_text", false)
            }
        )
        assertTrue(out["indexed"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(2, out["total_chunks"]!!.jsonPrimitive.int)
        val chunk = out["chunks"]!!.jsonArray.single().jsonObject
        assertEquals("Intro", chunk["heading"]!!.jsonPrimitive.content)
        assertEquals(null, chunk["text"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `kb_item_chunks surfaces parser preview when not indexed`() = runBlocking {
        val scope = ExtraScope(
            mutableListOf(base()),
            mutableMapOf("b1" to mutableListOf(item("i1", status = "failed"))),
        )
        scope.chunkView = KnowledgeItemChunksView(
            item = itemSnapshot(item("i1")),
            generation = 2,
            indexed = false,
            totalChunks = 0,
            offset = 0,
            limit = 20,
            chunks = emptyList(),
            previewText = "parsed preview",
            previewTruncated = true,
        )
        val out = tool(scope, KnowledgeToolNames.ITEM_CHUNKS).call(buildJsonObject { put("item_id", "i1") })
        assertFalse(out["indexed"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("parsed preview", out["preview_text"]!!.jsonPrimitive.content)
        assertTrue(out["preview_truncated"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `kb_retry resets specified items and returns queued job`() = runBlocking {
        val scope = ExtraScope(mutableListOf(base()), mutableMapOf("b1" to mutableListOf(item("i1"))))
        val out = tool(scope, KnowledgeToolNames.RETRY).call(
            buildJsonObject {
                put("base_id", "b1")
                put("item_id", "i1")
            }
        )
        assertEquals("index_queued", out["status"]!!.jsonPrimitive.content)
        assertEquals(listOf("i1"), scope.retries.single())
        assertEquals(1, out["reset_count"]!!.jsonPrimitive.int)
        assertNotNull(out["job"])
    }

    @Test
    fun `kb_item_delete and kb_rebuild support batches`() = runBlocking {
        val scope = ExtraScope(mutableListOf(base()), mutableMapOf("b1" to mutableListOf(item("i1"), item("i2"))))
        val delete = tool(scope, KnowledgeToolNames.DELETE_ITEM)
        val deleteOut = delete.call(
            buildJsonObject {
                put("base_id", "b1")
                put("item_ids", kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("i1"))
                    add(kotlinx.serialization.json.JsonPrimitive("i2"))
                })
            }
        )
        assertEquals(2, deleteOut["deleted_count"]!!.jsonPrimitive.int)
        assertEquals(listOf("i1", "i2"), scope.deleted)
        tool(scope, KnowledgeToolNames.REBUILD).call(
            buildJsonObject {
                put("base_id", "b1")
                put("item_ids", kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("i1"))
                    add(kotlinx.serialization.json.JsonPrimitive("i2"))
                })
            }
        )
        assertEquals(listOf("i1", "i2"), scope.rebuiltItems)
    }

    @Test
    fun `kb_library_manage dispatches actions and gates destructive ones`() = runBlocking {
        val scope = ExtraScope(mutableListOf(base()), mutableMapOf("b1" to mutableListOf(item("i1"))))
        val tool = tool(scope, KnowledgeToolNames.LIBRARY_MANAGE)
        assertFalse(tool.needsApproval(buildJsonObject { put("action", "list") }))
        assertTrue(tool.needsApproval(buildJsonObject { put("action", "delete") }))
        assertTrue(tool.needsApproval(buildJsonObject { put("action", "bind") }))
        scope.manageHandler = { action, baseId, name, _, _ ->
            KnowledgeLibraryManageResult(
                action = action,
                baseId = baseId ?: "created",
                name = name ?: "New",
                libraries = if (action == "list") listOf(
                    KnowledgeLibrarySummary("b1", "Library", true, "idle", 1, 2, 1024, null, 1L)
                ) else emptyList(),
            )
        }
        val listOut = tool.call(buildJsonObject { put("action", "list") })
        assertEquals(1, listOut["libraries"]!!.jsonArray.size)
        assertEquals("b1", listOut["libraries"]!!.jsonArray[0].jsonObject["base_id"]!!.jsonPrimitive.content)
        val createOut = tool.call(buildJsonObject { put("action", "create"); put("name", "New") })
        assertEquals("created", createOut["base_id"]!!.jsonPrimitive.content)
        assertEquals(listOf("list", "create"), scope.managed)
    }

    @Test
    fun `new tools reject libraries outside the character binding`() = runBlocking {
        val scope = ExtraScope(mutableListOf(base("other")), mutableMapOf())
        assertTrue(
            tool(scope, KnowledgeToolNames.IMPORT_FILE)
                .call(buildJsonObject { put("base_id", "b1"); put("path", "/workspace/a.md") })["error"]
                .toString().contains("not bound")
        )
        assertTrue(
            tool(scope, KnowledgeToolNames.RETRY)
                .call(buildJsonObject { put("base_id", "b1") })["error"].toString().contains("not bound")
        )
        assertTrue(
            tool(scope, KnowledgeToolNames.LIBRARY_MANAGE)
                .call(buildJsonObject { put("action", "rename"); put("base_id", "b1"); put("name", "x") })["error"]
                .toString().contains("not bound")
        )
    }
}
