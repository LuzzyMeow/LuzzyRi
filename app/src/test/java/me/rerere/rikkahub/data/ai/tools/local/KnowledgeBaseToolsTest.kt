package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 知识库工具（`kb_search` / `kb_read` / `kb_list`）的行为校验。
 *
 * 重点不是召回算法（那是 `KnowledgeRecallTester` 的事，这里全部用假 scope），而是**作用域强制**：
 * 工具只能看见构造时绑定的那个角色能访问的库，越权必须返回可读错误而不是空结果。
 *
 * 用假 [KnowledgeBaseScope] 代替真实 Repository + 嵌入模型，因此全部是纯 JVM 单测。
 */
class KnowledgeBaseToolsTest {

    // ---- 假数据 ----

    private fun base(
        id: String,
        name: String,
        generation: Int = 1,
        dimensions: Int = 4,
        itemCount: Int = 1,
        topK: Int = KB_SEARCH_MAX_TOP_K,
        threshold: Float = 0f,
    ) =
        KnowledgeBaseEntity(
            id = id,
            name = name,
            dimensions = dimensions,
            generation = generation,
            itemCount = itemCount,
            topK = topK,
            threshold = threshold,
            createdAt = 1L,
            updatedAt = 1L,
        )

    private fun item(id: String, baseId: String, title: String, type: String = KnowledgeItemEntity.TYPE_NOTE) =
        KnowledgeItemEntity(
            id = id,
            baseId = baseId,
            type = type,
            title = title,
            createdAt = 1L,
            updatedAt = 1L,
        )

    private fun hit(
        itemId: String,
        title: String,
        text: String,
        score: Float,
        ordinal: Int = 0,
        heading: String? = null,
    ) = KnowledgeRecallHit(
        chunkId = "chunk-$itemId-$ordinal",
        itemId = itemId,
        itemTitle = title,
        ordinal = ordinal,
        heading = heading,
        text = text,
        score = score,
        scoreKind = "cosine",
    )

    private class FakeScope(
        private val bases: List<KnowledgeBaseEntity>,
        private val itemsByBase: Map<String, List<KnowledgeItemEntity>> = emptyMap(),
        private val chunksByItem: Map<String, List<String>> = emptyMap(),
        private val hitsByBase: Map<String, List<KnowledgeRecallHit>> = emptyMap(),
        private val failingBases: Set<String> = emptySet(),
    ) : KnowledgeBaseScope {
        /** 实际被召回的库 id，按调用顺序。 */
        val recalled = mutableListOf<String>()
        val recallTopKs = mutableListOf<Int>()
        val recallThresholds = mutableListOf<Float>()
        val itemLookups = mutableListOf<String>()
        val addedNoteBases = mutableListOf<String>()
        val editedNoteIds = mutableListOf<String>()
        val rebuildRequests = mutableListOf<Pair<String, String?>>()
        val deletedItems = mutableListOf<Pair<String, String>>()

        override suspend fun accessibleBases(): List<KnowledgeBaseEntity> = bases

        override suspend fun recall(
            base: KnowledgeBaseEntity,
            query: String,
            topK: Int,
        ): List<KnowledgeRecallHit> {
            recalled += base.id
            recallTopKs += topK
            recallThresholds += base.threshold
            if (base.id in failingBases) error("embedding model missing")
            return hitsByBase[base.id].orEmpty().take(topK)
        }

        override suspend fun chunks(itemId: String, generation: Int): List<String> =
            chunksByItem[itemId].orEmpty()

        override suspend fun items(baseId: String): List<KnowledgeItemEntity> {
            itemLookups += baseId
            return itemsByBase[baseId].orEmpty()
        }

        override suspend fun addNote(base: KnowledgeBaseEntity, title: String, markdown: String): String {
            addedNoteBases += base.id
            return "new-note"
        }

        override suspend fun editNote(base: KnowledgeBaseEntity, itemId: String, title: String?, markdown: String) {
            editedNoteIds += itemId
        }

        override suspend fun rebuildLibrary(base: KnowledgeBaseEntity) {
            rebuildRequests += base.id to null
        }

        override suspend fun deleteItem(base: KnowledgeBaseEntity, itemId: String) {
            deletedItems += base.id to itemId
        }

        override suspend fun rebuildItem(base: KnowledgeBaseEntity, itemId: String) {
            rebuildRequests += base.id to itemId
        }
    }

    private suspend fun Tool.call(args: JsonObject): JsonObject {
        val parts = execute(args)
        val text = parts.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun tool(scope: KnowledgeBaseScope, name: String): Tool =
        buildKnowledgeBaseTools(scope).single { it.name == name }

    @Test
    fun `deletion needs approval and still checks the current binding on execution`() = runBlocking {
        val boundBases = mutableListOf(base("qa-library", "Fictional library"))
        val scope = FakeScope(boundBases)
        val delete = tool(scope, KnowledgeToolNames.DELETE_ITEM)
        val args = buildJsonObject {
            put("base_id", "qa-library")
            put("item_id", "qa-item")
        }
        assertTrue(delete.needsApproval(args))
        assertEquals("deleted", delete.call(args)["status"]?.jsonPrimitive?.content)
        boundBases.clear()
        assertNotNull(delete.call(args)["error"])
        assertEquals(listOf("qa-library" to "qa-item"), scope.deletedItems)
    }

    // ---- 注册与参数 ----

    @Test
    fun `注册知识库工具且名称固定`() {
        val tools = buildKnowledgeBaseTools(FakeScope(emptyList()))
        assertEquals(
            listOf(
                KnowledgeToolNames.SEARCH,
                KnowledgeToolNames.RECALL_TEST,
                KnowledgeToolNames.READ,
                KnowledgeToolNames.LIST,
                KnowledgeToolNames.ADD_NOTE,
                KnowledgeToolNames.EDIT_NOTE,
                KnowledgeToolNames.DELETE_ITEM,
                KnowledgeToolNames.REBUILD,
                KnowledgeToolNames.IMPORT_FILE,
                KnowledgeToolNames.JOB_STATUS,
                KnowledgeToolNames.ITEM_CHUNKS,
                KnowledgeToolNames.RETRY,
                KnowledgeToolNames.LIBRARY_MANAGE,
            ),
            tools.map { it.name },
        )
        assertEquals(
            setOf(
                "kb_search", "kb_recall_test", "kb_read", "kb_list",
                "kb_note_add", "kb_note_edit", "kb_item_delete", "kb_rebuild",
                "kb_import_file", "kb_job_status", "kb_item_chunks", "kb_retry", "kb_library_manage",
            ),
            KnowledgeToolNames.ALL,
        )
    }

    @Test
    fun `kb_search 必填 query，kb_read 必填 item_id，kb_list 无必填`() {
        val scope = FakeScope(emptyList())
        val search = tool(scope, "kb_search").parameters() as InputSchema.Obj
        assertEquals(listOf("query"), search.required)
        assertTrue("kb_search 应有 top_k 与 base_id 可选参数", search.properties.containsKey("top_k"))
        assertTrue(search.properties.containsKey("base_id"))
        val recallTest = tool(scope, KnowledgeToolNames.RECALL_TEST).parameters() as InputSchema.Obj
        assertEquals(listOf("query"), recallTest.required)

        val read = tool(scope, "kb_read").parameters() as InputSchema.Obj
        assertEquals(listOf("item_id"), read.required)
        assertTrue(read.properties.containsKey("chunk_ordinal"))

        val list = tool(scope, "kb_list").parameters() as InputSchema.Obj
        assertTrue("kb_list 没有必填参数", list.required.isNullOrEmpty())

        val addNote = tool(scope, KnowledgeToolNames.ADD_NOTE).parameters() as InputSchema.Obj
        assertEquals(listOf("base_id", "title", "markdown"), addNote.required)
        val editNote = tool(scope, KnowledgeToolNames.EDIT_NOTE).parameters() as InputSchema.Obj
        assertEquals(listOf("base_id", "item_id", "markdown"), editNote.required)
        val rebuild = tool(scope, KnowledgeToolNames.REBUILD).parameters() as InputSchema.Obj
        assertEquals(listOf("base_id"), rebuild.required)
    }

    @Test
    fun `工具描述说明这是用户自己的知识库而非互联网`() {
        val scope = FakeScope(emptyList())
        val search = tool(scope, "kb_search").description
        assertTrue("描述应说明是用户自己的私有知识库", search.contains("private knowledge base"))
        assertTrue("描述应说明不是互联网/网页搜索", search.contains("NOT the internet"))
        val read = tool(scope, "kb_read").description
        assertTrue(read.contains("own knowledge base"))
    }

    @Test
    fun `knowledge_base 序列化名为 knowledge_base 且默认不进全量工具表`() {
        val encoded = Json.encodeToString(LocalToolOption.serializer(), LocalToolOption.KnowledgeBase)
        // 与其它 sealed 子类一致：kotlinx 给密封类带上类型判别器，形如 {"type":"<serialName>"}。
        assertEquals("""{"type":"knowledge_base"}""", encoded)
        val decoded = Json.decodeFromString(LocalToolOption.serializer(), encoded)
        assertEquals(LocalToolOption.KnowledgeBase, decoded)
        // 鹿溪专属固定工具独立于通用工具列表。
        assertFalse(LocalToolOption.KnowledgeBase in ALL_LOCAL_TOOL_OPTIONS)
        assertFalse(LocalToolOption.KnowledgeBase in FIXED_SYSTEM_TOOLS)
        val worldbook = Json.encodeToString(LocalToolOption.serializer(), LocalToolOption.Worldbook)
        assertEquals("""{"type":"worldbook"}""", worldbook)
        assertEquals(LocalToolOption.Worldbook, Json.decodeFromString(LocalToolOption.serializer(), worldbook))
        assertTrue(LocalToolCatalog.specs.any { it.option == LocalToolOption.Worldbook })
        assertTrue(LocalToolCatalog.specs.none { it.option == LocalToolOption.KnowledgeBase })
    }

    // ---- 作用域：未绑定 ----

    @Test
    fun `未绑定任何库时三个工具都返回可读错误而不是空结果`() = runBlocking {
        val scope = FakeScope(emptyList())
        val searchOut = tool(scope, "kb_search").call(buildJsonObject { put("query", "年假") })
        assertEquals(NOT_BOUND_MESSAGE, searchOut["error"]?.jsonPrimitive?.content)
        assertNull("不应返回空的 hits 数组来伪装成没有命中", searchOut["hits"])

        val listOut = tool(scope, "kb_list").call(buildJsonObject {})
        assertEquals(NOT_BOUND_MESSAGE, listOut["error"]?.jsonPrimitive?.content)

        val readOut = tool(scope, "kb_read").call(buildJsonObject { put("item_id", "i1") })
        assertEquals(NOT_BOUND_MESSAGE, readOut["error"]?.jsonPrimitive?.content)

        val recallOut = tool(scope, KnowledgeToolNames.RECALL_TEST).call(buildJsonObject { put("query", "x") })
        assertEquals(NOT_BOUND_MESSAGE, recallOut["error"]?.jsonPrimitive?.content)
        val addNoteOut = tool(scope, KnowledgeToolNames.ADD_NOTE).call(buildJsonObject {
            put("base_id", "missing")
            put("title", "note")
            put("markdown", "body")
        })
        assertTrue(addNoteOut["error"]!!.jsonPrimitive.content.contains("not bound"))
        val rebuildOut = tool(scope, KnowledgeToolNames.REBUILD).call(buildJsonObject { put("base_id", "missing") })
        assertTrue(rebuildOut["error"]!!.jsonPrimitive.content.contains("not bound"))

        assertTrue("没有可访问的库时不应发起任何召回", scope.recalled.isEmpty())
    }

    // ---- kb_search ----

    @Test
    fun `kb_search 只在可访问的库里召回并按分数合并排序`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("b1", "技术笔记"), base("b2", "生活笔记")),
            hitsByBase = mapOf(
                "b1" to listOf(hit("i1", "部署手册", "先用 gradle 再 aa", 0.62f)),
                "b2" to listOf(hit("i2", "旅行清单", "带伞", 0.91f), hit("i3", "菜谱", "番茄炒蛋", 0.30f)),
            ),
        )
        val out = tool(scope, "kb_search").call(buildJsonObject { put("query", "番茄炒蛋"); put("top_k", 2) })

        assertEquals(listOf("b1", "b2"), scope.recalled)
        val hits = out["hits"]!!.jsonArray
        assertEquals("应只返回 top_k 条", 2, hits.size)
        assertEquals("分数最高的应排在最前", "i2", hits[0].jsonObject["item_id"]!!.jsonPrimitive.content)
        assertEquals("生活笔记", hits[0].jsonObject["library"]!!.jsonPrimitive.content)
        assertEquals("b2", hits[0].jsonObject["base_id"]!!.jsonPrimitive.content)
        assertEquals("次高", "i1", hits[1].jsonObject["item_id"]!!.jsonPrimitive.content)
        assertEquals("b1", hits[1].jsonObject["base_id"]!!.jsonPrimitive.content)
        assertNotNull(out["libraries_searched"])
        assertEquals(2, out["libraries_searched"]!!.jsonArray.size)
    }

    @Test
    fun `kb_search 传入未绑定的 base_id 返回可读错误且不发起召回`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("b1", "技术笔记")),
            hitsByBase = mapOf("b1" to listOf(hit("i1", "x", "y", 0.9f))),
        )
        val out = tool(scope, "kb_search").call(buildJsonObject {
            put("query", "x")
            put("base_id", "b-other-assistant")
        })
        val error = out["error"]?.jsonPrimitive?.content.orEmpty()
        assertTrue("错误应指明该库不可用：$error", error.contains("not available to this character"))
        assertTrue("错误应引导模型调用 kb_list：$error", error.contains("kb_list"))
        assertNull("越权不应返回空 hits", out["hits"])
        assertTrue("越权请求不应触达任何库的召回", scope.recalled.isEmpty())
    }

    @Test
    fun `kb_search 指定自身可访问的 base_id 时只搜那个库`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("b1", "技术笔记"), base("b2", "生活笔记")),
            hitsByBase = mapOf(
                "b1" to listOf(hit("i1", "部署手册", "gradle", 0.5f)),
                "b2" to listOf(hit("i2", "旅行清单", "gradle", 0.9f)),
            ),
        )
        val out = tool(scope, "kb_search").call(buildJsonObject {
            put("query", "gradle")
            put("base_id", "b2")
        })
        assertEquals(listOf("b2"), scope.recalled)
        val hits = out["hits"]!!.jsonArray
        assertEquals(1, hits.size)
        assertEquals("i2", hits[0].jsonObject["item_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `kb_search 缺少或空白 query 返回错误`() = runBlocking {
        val scope = FakeScope(listOf(base("b1", "库")))
        val missing = tool(scope, "kb_search").call(buildJsonObject {})
        assertEquals("query is required", missing["error"]?.jsonPrimitive?.content)
        val blank = tool(scope, "kb_search").call(buildJsonObject { put("query", "   ") })
        assertEquals("query is required", blank["error"]?.jsonPrimitive?.content)
        assertTrue(scope.recalled.isEmpty())
    }

    @Test
    fun `kb_search 的 top_k 会被压到合法范围，非法值回退默认 6`() = runBlocking {
        val many = (1..30).map { n -> hit("i$n", "t$n", "text", 1f - n / 100f) }
        val scope = FakeScope(listOf(base("b1", "库")), hitsByBase = mapOf("b1" to many))

        val huge = tool(scope, "kb_search").call(buildJsonObject { put("query", "x"); put("top_k", 999) })
        assertEquals(KB_SEARCH_MAX_TOP_K, huge["hits"]!!.jsonArray.size)
        assertEquals(KB_SEARCH_MAX_TOP_K, scope.recallTopKs.last())

        val zero = tool(scope, "kb_search").call(buildJsonObject { put("query", "x"); put("top_k", 0) })
        assertEquals(1, zero["hits"]!!.jsonArray.size)
        assertEquals(1, scope.recallTopKs.last())

        val negative = tool(scope, "kb_search").call(buildJsonObject { put("query", "x"); put("top_k", -3) })
        assertEquals(1, negative["hits"]!!.jsonArray.size)

        val garbage = tool(scope, "kb_search").call(buildJsonObject { put("query", "x"); put("top_k", "lots") })
        assertEquals(KB_SEARCH_DEFAULT_TOP_K, scope.recallTopKs.last())
        assertEquals(KB_SEARCH_DEFAULT_TOP_K, garbage["hits"]!!.jsonArray.size)
    }

    @Test
    fun `kb_search 没有命中时给出明确提示而不是编造`() = runBlocking {
        val scope = FakeScope(listOf(base("b1", "库")), hitsByBase = mapOf("b1" to emptyList()))
        val out = tool(scope, "kb_search").call(buildJsonObject { put("query", "不存在的东西") })
        assertEquals(0, out["hits"]!!.jsonArray.size)
        assertTrue(out["message"]!!.jsonPrimitive.content.contains("Do not invent an answer"))
        assertNull(out["error"])
    }

    @Test
    fun `kb_search 单个库召回失败不影响其它库，并在 errors 里报告`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("bad", "没配嵌入的库"), base("good", "正常库")),
            hitsByBase = mapOf("good" to listOf(hit("i9", "正常条目", "内容", 0.8f))),
            failingBases = setOf("bad"),
        )
        val out = tool(scope, "kb_search").call(buildJsonObject { put("query", "x") })
        val hits = out["hits"]!!.jsonArray
        assertEquals(1, hits.size)
        assertEquals("i9", hits[0].jsonObject["item_id"]!!.jsonPrimitive.content)
        val errors = out["errors"]!!.jsonArray
        assertEquals(1, errors.size)
        assertEquals("没配嵌入的库", errors[0].jsonObject["library"]!!.jsonPrimitive.content)
        assertTrue(errors[0].jsonObject["reason"]!!.jsonPrimitive.content.contains("embedding model missing"))
    }

    @Test
    fun `kb_search 所有库都失败时 errors 有内容且 message 说明原因`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("bad", "坏库")),
            failingBases = setOf("bad"),
        )
        val out = tool(scope, "kb_search").call(buildJsonObject { put("query", "x") })
        assertEquals(0, out["hits"]!!.jsonArray.size)
        assertEquals(1, out["errors"]!!.jsonArray.size)
        assertTrue(out["message"]!!.jsonPrimitive.content.contains("reported an error"))
    }

    @Test
    fun noteAndRebuildActionsUseTheSelectedBoundLibrary() = runBlocking {
        val scope = FakeScope(bases = listOf(base("b1", "notes")))
        val added = tool(scope, KnowledgeToolNames.ADD_NOTE).call(buildJsonObject {
            put("base_id", "b1")
            put("title", "Title")
            put("markdown", "Body")
        })
        assertEquals("new-note", added["item_id"]!!.jsonPrimitive.content)
        assertEquals(listOf("b1"), scope.addedNoteBases)

        tool(scope, KnowledgeToolNames.EDIT_NOTE).call(buildJsonObject {
            put("base_id", "b1")
            put("item_id", "new-note")
            put("markdown", "Updated body")
        })
        assertEquals(listOf("new-note"), scope.editedNoteIds)

        tool(scope, KnowledgeToolNames.REBUILD).call(buildJsonObject {
            put("base_id", "b1")
            put("item_id", "new-note")
        })
        assertEquals(listOf("b1" to "new-note"), scope.rebuildRequests)
    }

    // ---- kb_read ----

    @Test
    fun kbSearchAppliesLibraryThresholdAndTopKCap() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("b1", "configured", topK = 3, threshold = 0.72f)),
        )
        tool(scope, "kb_search").call(buildJsonObject {
            put("query", "x")
            put("top_k", 12)
        })

        assertEquals(listOf(3), scope.recallTopKs)
        assertEquals(listOf(0.72f), scope.recallThresholds)
    }

    @Test
    fun `kb_read 读取已绑定的整篇条目并拼回当前代次分块`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("b1", "技术笔记", generation = 2)),
            itemsByBase = mapOf("b1" to listOf(item("i1", "b1", "部署手册"))),
            chunksByItem = mapOf("i1" to listOf("第一段", "第二段", "第三段")),
        )
        val out = tool(scope, "kb_read").call(buildJsonObject { put("item_id", "i1") })
        assertEquals("i1", out["item_id"]!!.jsonPrimitive.content)
        assertEquals("部署手册", out["title"]!!.jsonPrimitive.content)
        assertEquals("技术笔记", out["library"]!!.jsonPrimitive.content)
        assertEquals(3, out["chunk_count"]!!.jsonPrimitive.content.toInt())
        assertEquals("第一段\n\n第二段\n\n第三段", out["text"]!!.jsonPrimitive.content)
        assertNull("未截断时不应有 truncated", out["truncated"])
    }

    @Test
    fun `kb_read 指定 chunk_ordinal 只返回那个分块`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("b1", "技术笔记")),
            itemsByBase = mapOf("b1" to listOf(item("i1", "b1", "部署手册"))),
            chunksByItem = mapOf("i1" to listOf("第零段", "第一段", "第二段")),
        )
        val out = tool(scope, "kb_read").call(buildJsonObject { put("item_id", "i1"); put("chunk_ordinal", 1) })
        assertEquals("第一段", out["text"]!!.jsonPrimitive.content)
        assertEquals(1, out["chunk_ordinal"]!!.jsonPrimitive.content.toInt())
        assertEquals(3, out["chunk_count"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `kb_read 的 chunk_ordinal 越界返回可读错误`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("b1", "技术笔记")),
            itemsByBase = mapOf("b1" to listOf(item("i1", "b1", "部署手册"))),
            chunksByItem = mapOf("i1" to listOf("只有一段")),
        )
        val out = tool(scope, "kb_read").call(buildJsonObject { put("item_id", "i1"); put("chunk_ordinal", 5) })
        val error = out["error"]!!.jsonPrimitive.content
        assertTrue(error.contains("out of range"))
        assertTrue(error.contains("1 chunks"))
        assertNull(out["text"])
    }

    @Test
    fun `kb_read 越权读取未绑定库的条目被拒绝`() = runBlocking {
        // 角色只绑了 b1；i-other 属于 b-other。条目 id 即使被猜中也不能读。
        val scope = FakeScope(
            bases = listOf(base("b1", "技术笔记")),
            itemsByBase = mapOf(
                "b1" to listOf(item("i1", "b1", "部署手册")),
                "b-other" to listOf(item("i-other", "b-other", "别人的私密笔记")),
            ),
            chunksByItem = mapOf("i-other" to listOf("机密内容")),
        )
        val out = tool(scope, "kb_read").call(buildJsonObject { put("item_id", "i-other") })
        val error = out["error"]!!.jsonPrimitive.content
        assertTrue("应明确说明条目不在可读范围内：$error", error.contains("not in any library this character can read"))
        assertNull("越权读取不应返回任何正文", out["text"])
        assertTrue("越权读取不应触碰未绑定的库", "b-other" !in scope.itemLookups)
    }

    @Test
    fun `kb_read 缺少 item_id 返回错误`() = runBlocking {
        val scope = FakeScope(listOf(base("b1", "库")))
        val out = tool(scope, "kb_read").call(buildJsonObject {})
        assertEquals("item_id is required", out["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `kb_read 条目在当前代次没有正文时给出可操作提示`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("b1", "技术笔记", generation = 2)),
            itemsByBase = mapOf("b1" to listOf(item("i1", "b1", "部署手册"))),
            chunksByItem = emptyMap(),
        )
        val out = tool(scope, "kb_read").call(buildJsonObject { put("item_id", "i1") })
        assertEquals("i1", out["item_id"]!!.jsonPrimitive.content)
        assertTrue(out["message"]!!.jsonPrimitive.content.contains("rebuild the library index"))
        assertNull(out["text"])
        assertNull(out["error"])
    }

    @Test
    fun `kb_read 超长正文会被截断并标记 truncated`() = runBlocking {
        val long = "字".repeat(KB_READ_MAX_CHARS + 500)
        val scope = FakeScope(
            bases = listOf(base("b1", "库")),
            itemsByBase = mapOf("b1" to listOf(item("i1", "b1", "长文"))),
            chunksByItem = mapOf("i1" to listOf(long)),
        )
        val out = tool(scope, "kb_read").call(buildJsonObject { put("item_id", "i1") })
        assertEquals(true, out["truncated"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(KB_READ_MAX_CHARS, out["text"]!!.jsonPrimitive.content.length)
    }

    // ---- kb_list ----

    @Test
    fun `kb_list 只列出该角色可访问的库`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(
                base("b1", "技术笔记", generation = 1, dimensions = 768, itemCount = 3),
                base("b2", "未建索引的库", generation = 0, dimensions = 0, itemCount = 0),
            ),
        )
        val out = tool(scope, "kb_list").call(buildJsonObject {})
        val libraries = out["libraries"]!!.jsonArray
        assertEquals(2, libraries.size)
        assertEquals("b1", libraries[0].jsonObject["base_id"]!!.jsonPrimitive.content)
        assertEquals("技术笔记", libraries[0].jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals(3, libraries[0].jsonObject["item_count"]!!.jsonPrimitive.content.toInt())
        assertEquals(true, libraries[0].jsonObject["indexed"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("b2", libraries[1].jsonObject["base_id"]!!.jsonPrimitive.content)
        assertEquals(false, libraries[1].jsonObject["indexed"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `kb_list 指定库时列出条目并跳过目录容器`() = runBlocking {
        val scope = FakeScope(
            bases = listOf(base("b1", "技术笔记", itemCount = 3)),
            itemsByBase = mapOf(
                "b1" to listOf(
                    item("dir", "b1", "一个目录", type = KnowledgeItemEntity.TYPE_DIRECTORY),
                    item("i1", "b1", "部署手册"),
                    item("i2", "b1", "排错记录"),
                ),
            ),
        )
        val out = tool(scope, "kb_list").call(buildJsonObject { put("base_id", "b1") })
        assertEquals("b1", out["base_id"]!!.jsonPrimitive.content)
        assertEquals(2, out["item_count"]!!.jsonPrimitive.content.toInt())
        val items = out["items"]!!.jsonArray
        assertEquals(2, items.size)
        assertTrue(items.all { it.jsonObject["type"]!!.jsonPrimitive.content != KnowledgeItemEntity.TYPE_DIRECTORY })
        assertEquals("i1", items[0].jsonObject["item_id"]!!.jsonPrimitive.content)
        assertEquals("排错记录", items[1].jsonObject["title"]!!.jsonPrimitive.content)
    }

    @Test
    fun `kb_list 指定未绑定的库返回可读错误`() = runBlocking {
        val scope = FakeScope(bases = listOf(base("b1", "技术笔记")))
        val out = tool(scope, "kb_list").call(buildJsonObject { put("base_id", "b-other") })
        assertTrue(out["error"]!!.jsonPrimitive.content.contains("not available to this character"))
        assertNull(out["items"])
        assertTrue("越权列举不应触碰未绑定库", scope.itemLookups.isEmpty())
    }
}
