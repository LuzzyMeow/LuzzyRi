package me.rerere.rikkahub.data.knowledge

import kotlinx.coroutines.test.runTest
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class WorldbookKnowledgeMigrationTest {
    private fun base(
        id: String,
        name: String,
        modelId: String? = null,
        topK: Int = 6,
        threshold: Float = 0.25f,
    ) = KnowledgeBaseEntity(
        id = id,
        name = name,
        embeddingModelId = modelId,
        embeddingProviderId = "provider-1",
        topK = topK,
        threshold = threshold,
        createdAt = 1L,
        updatedAt = 1L,
    )

    @Test
    fun `knowledge bases become worldbooks with matching defaults`() = runTest {
        val baseId = "11111111-1111-4111-8111-111111111111"
        val modelId = "22222222-2222-4222-8222-222222222222"
        var savedBooks = emptyList<Lorebook>()
        val result = WorldbookKnowledgeMigration.run(
            bases = listOf(base(baseId, "设定集", modelId, topK = 5, threshold = 0.4f)),
            bindings = emptyList(),
            lorebooks = emptyList(),
            assistants = emptyList(),
            updateLorebooks = { savedBooks = it },
            updateAssistants = {},
        )

        assertEquals(1, result.createdLorebooks)
        val book = savedBooks.single()
        assertEquals(Uuid.parse(baseId), book.id)
        assertEquals("设定集", book.name)
        assertEquals(Uuid.parse(modelId), book.knowledgeEmbeddingModelId)
        assertEquals(5, book.knowledgeTopK)
        assertEquals(0.4f, book.knowledgeThreshold)
        assertTrue(book.enabled)
        assertTrue(book.knowledgeRecallEnabled)
    }

    @Test
    fun `non uuid base id gets stable worldbook id across runs`() = runTest {
        val base = base("legacy-base", "旧库")
        val id1 = worldbookIdForKnowledgeBase(base.id)
        val id2 = worldbookIdForKnowledgeBase(base.id)
        assertEquals(id1, id2)
        assertNotNull(id1)
    }

    @Test
    fun `binding migration includes built-in assistant and only adds missing lorebooks`() = runTest {
        val baseId = "33333333-3333-4333-8333-333333333333"
        val builtIn = Assistant(id = DefaultAssistantTestId, name = "鹿溪", isBuiltIn = true)
        val custom = Assistant(id = Uuid.random(), name = "角色", lorebookIds = setOf(Uuid.parse(baseId)))
        var updated = emptyList<Assistant>()
        val result = WorldbookKnowledgeMigration.run(
            bases = listOf(base(baseId, "资料")),
            bindings = listOf(
                builtIn.id.toString() to baseId,
                custom.id.toString() to baseId,
            ),
            lorebooks = emptyList(),
            assistants = listOf(builtIn, custom),
            updateLorebooks = {},
            updateAssistants = { updated = it },
        )

        assertEquals(2, result.migratedBindings)
        val migratedBuiltIn = updated.first { it.id == builtIn.id }
        assertEquals(setOf(Uuid.parse(baseId)), migratedBuiltIn.lorebookIds)
        assertTrue("迁移不改内置角色锁定字段", migratedBuiltIn.isBuiltIn)
        assertEquals(setOf(Uuid.parse(baseId)), updated.first { it.id == custom.id }.lorebookIds)
    }

    @Test
    fun `migration is idempotent for lorebooks and bindings`() = runTest {
        val baseId = "44444444-4444-4444-8444-444444444444"
        val assistant = Assistant(id = Uuid.random(), name = "角色")
        val firstBooks = mutableListOf<Lorebook>()
        val firstAssistants = mutableListOf<Assistant>()
        WorldbookKnowledgeMigration.run(
            bases = listOf(base(baseId, "资料")),
            bindings = listOf(assistant.id.toString() to baseId),
            lorebooks = emptyList(),
            assistants = listOf(assistant),
            updateLorebooks = { firstBooks += it },
            updateAssistants = { firstAssistants += it },
        )
        var secondUpdateCalled = false
        val second = WorldbookKnowledgeMigration.run(
            bases = listOf(base(baseId, "资料")),
            bindings = listOf(assistant.id.toString() to baseId),
            lorebooks = firstBooks.toList(),
            assistants = firstAssistants.toList(),
            updateLorebooks = { secondUpdateCalled = true },
            updateAssistants = { secondUpdateCalled = true },
        )

        assertEquals(0, second.createdLorebooks)
        assertTrue(!secondUpdateCalled)
    }

    private companion object {
        val DefaultAssistantTestId: Uuid = Uuid.parse("0950e2dc-9bd5-4801-afa3-aa887aa36b4e")
    }
}
