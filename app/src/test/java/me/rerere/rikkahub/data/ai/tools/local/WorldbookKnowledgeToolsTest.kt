package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.normalized
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallHit
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldbookKnowledgeToolsTest {
    private fun base(id: String) = KnowledgeBaseEntity(
        id = id,
        name = "世界书知识",
        dimensions = 4,
        generation = 1,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private class Scope(
        private val bases: List<KnowledgeBaseEntity>,
    ) : KnowledgeBaseScope {
        val recalled = mutableListOf<String>()
        override suspend fun accessibleBases(): List<KnowledgeBaseEntity> = bases
        override suspend fun recall(base: KnowledgeBaseEntity, query: String, topK: Int): List<KnowledgeRecallHit> {
            recalled += base.id
            return listOf(
                KnowledgeRecallHit(
                    chunkId = "c1",
                    itemId = "i1",
                    itemTitle = "条目",
                    ordinal = 0,
                    heading = "节",
                    text = "正文",
                    score = 0.9f,
                    scoreKind = "cosine",
                )
            )
        }
        override suspend fun chunks(itemId: String, generation: Int): List<String> = emptyList()
        override suspend fun items(baseId: String): List<KnowledgeItemEntity> = emptyList()
    }

    private suspend fun Tool.call(args: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonObject {
        val text = execute(args).filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }
        return Json.parseToJsonElement(text).jsonObject
    }

    @Test
    fun `worldbook knowledge tools register one merged set with expected names`() {
        val tools = buildWorldbookKnowledgeTools(Scope(emptyList()))
        assertEquals(WorldbookKnowledgeToolNames.ALL, tools.map { it.name }.toSet())
        assertTrue(tools.any { it.name == "worldbook_search" })
        assertTrue(tools.any { it.name == "worldbook_read" })
        assertTrue(tools.any { it.name == "worldbook_recall_test" })
        assertTrue(tools.all { it.description.contains("世界书") })
        assertFalse(tools.any { it.name.startsWith("kb_") })
    }

    @Test
    fun `worldbook knowledge search is limited to bound bases`() = runBlocking {
        val scope = Scope(listOf(base("b1")))
        val tool = buildWorldbookKnowledgeTools(scope).single { it.name == WorldbookKnowledgeToolNames.SEARCH }
        val blocked = tool.call(buildJsonObject { put("query", "x"); put("base_id", "other") })
        assertTrue(blocked["error"]!!.jsonPrimitive.content.contains("not available"))
        assertTrue(scope.recalled.isEmpty())
        val ok = tool.call(buildJsonObject { put("query", "x") })
        assertTrue(ok["hits"]!!.toString().contains("b1"))
        assertEquals(listOf("b1"), scope.recalled)
    }

    @Test
    fun `worldbook option serializes and old knowledge_base remains decodable`() {
        val worldbook = Json.encodeToString(LocalToolOption.serializer(), LocalToolOption.Worldbook)
        assertEquals("""{"type":"worldbook"}""", worldbook)
        val old = Json.encodeToString(LocalToolOption.serializer(), LocalToolOption.KnowledgeBase)
        assertEquals("""{"type":"knowledge_base"}""", old)
        assertFalse(LocalToolOption.KnowledgeBase in ALL_LOCAL_TOOL_OPTIONS)
        assertFalse(LocalToolOption.KnowledgeBase in FIXED_SYSTEM_TOOLS)
        assertTrue(LocalToolCatalog.specs.any { it.option == LocalToolOption.Worldbook })
        assertTrue(LocalToolCatalog.specs.none { it.option == LocalToolOption.KnowledgeBase })
    }

    @Test
    fun `settings normalization maps legacy knowledge_base tool to worldbook`() {
        val legacy = Assistant(name = "旧角色", localTools = listOf(LocalToolOption.KnowledgeBase))
        val normalized = Settings(assistants = listOf(legacy)).normalized(false).assistants.single()
        assertTrue(LocalToolOption.Worldbook in normalized.localTools)
        assertFalse(LocalToolOption.KnowledgeBase in normalized.localTools)
    }
}
