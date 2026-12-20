package me.rerere.rikkahub.data.knowledge

import kotlinx.coroutines.test.runTest
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.RpMemorySettings
import me.rerere.rikkahub.data.model.Lorebook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class WorldbookEmbeddingSpaceTest {
    @Test
    fun `disabled worldbook is not recalled and retriever is never called`() = runTest {
        var called = false
        val service = WorldbookKnowledgeRecallService(
            WorldbookKnowledgeRetriever { book, _, _, _, _ ->
                called = true
                emptyList()
            }
        )
        val book = Lorebook(
            id = Uuid.random(),
            name = "关闭召回",
            knowledgeRecallEnabled = false,
        )
        val result = service.recallForBooks(listOf(book), null, "查询")
        assertTrue(result.hits.isEmpty())
        assertTrue(!called)
    }

    @Test
    fun `memory embedding resolution follows rp and normal memory settings without gemini fallback`() {
        val rpModel = Uuid.random()
        val assistantModel = Uuid.random()
        val rpSettings = Settings(rpMemory = RpMemorySettings(enabled = true, embeddingModelId = rpModel))
        assertEquals(
            rpModel,
            resolveWorldbookMemoryEmbeddingModelId(
                rpSettings,
                Assistant(memoryMode = AssistantMemoryMode.RP, memoryEmbeddingModelId = assistantModel),
            ),
        )
        assertEquals(
            rpModel,
            resolveWorldbookMemoryEmbeddingModelId(
                rpSettings,
                Assistant(memoryMode = AssistantMemoryMode.NORMAL, memoryEmbeddingModelId = assistantModel),
            ),
        )
        assertEquals(
            assistantModel,
            resolveWorldbookMemoryEmbeddingModelId(
                Settings(rpMemory = RpMemorySettings(enabled = true, embeddingModelId = null)),
                Assistant(memoryMode = AssistantMemoryMode.NORMAL, memoryEmbeddingModelId = assistantModel),
            ),
        )
        assertEquals(
            null,
            resolveWorldbookMemoryEmbeddingModelId(
                Settings(rpMemory = RpMemorySettings(enabled = true, embeddingModelId = null)),
                Assistant(memoryMode = AssistantMemoryMode.RP, memoryEmbeddingModelId = null),
            ),
        )
        assertEquals(
            null,
            resolveWorldbookMemoryEmbeddingModelId(
                Settings(rpMemory = RpMemorySettings(enabled = false, embeddingModelId = rpModel)),
                Assistant(memoryMode = AssistantMemoryMode.RP, memoryEmbeddingModelId = assistantModel),
            ),
        )
        assertEquals(
            assistantModel,
            resolveWorldbookMemoryEmbeddingModelId(
                Settings(rpMemory = RpMemorySettings(enabled = false, embeddingModelId = rpModel)),
                Assistant(memoryMode = AssistantMemoryMode.NORMAL, memoryEmbeddingModelId = assistantModel),
            ),
        )
    }

    @Test
    fun `explicit worldbook embedding model is retained for index space selection`() {
        val explicit = Uuid.random()
        val book = Lorebook(id = Uuid.random(), name = "显式模型", knowledgeEmbeddingModelId = explicit)
        assertEquals(explicit, book.knowledgeEmbeddingModelId)
    }

    @Test
    fun `worldbook follows memory embedding model by default`() {
        val memoryModel = Model(
            modelId = "gemini-embedding-2",
            displayName = "Gemini Embedding 2",
            type = ModelType.EMBEDDING,
        )
        val provider = ProviderSetting.OpenAI(
            name = "Memory Provider",
            apiKey = "test",
            models = listOf(memoryModel),
        )
        val settings = Settings(
            providers = listOf(provider),
            rpMemory = RpMemorySettings(enabled = true, embeddingModelId = memoryModel.id),
        )
        val book = Lorebook(id = Uuid.random(), name = "跟随记忆")

        val resolution = resolveWorldbookEmbeddingSelection(book, null, settings)

        assertEquals(memoryModel.id.toString(), resolution.resolved?.modelId)
        assertTrue(resolution.configuredModelValid)
        assertFalse(resolution.usedFallback)
        assertNull(resolution.message)
    }

    @Test
    fun `stale explicit worldbook model falls back to memory embedding model`() {
        val memoryModel = Model(
            modelId = "gemini-embedding-2",
            displayName = "Gemini Embedding 2",
            type = ModelType.EMBEDDING,
        )
        val provider = ProviderSetting.OpenAI(
            name = "Memory Provider",
            apiKey = "test",
            models = listOf(memoryModel),
        )
        val stale = Uuid.random()
        val settings = Settings(
            providers = listOf(provider),
            rpMemory = RpMemorySettings(enabled = true, embeddingModelId = memoryModel.id),
        )
        val book = Lorebook(
            id = Uuid.random(),
            name = "迁移世界书",
            knowledgeEmbeddingModelId = stale,
        )

        val resolution = resolveWorldbookEmbeddingSelection(book, null, settings)

        assertEquals(memoryModel.id.toString(), resolution.resolved?.modelId)
        assertEquals(stale.toString(), resolution.configuredModelId)
        assertFalse(resolution.configuredModelValid)
        assertTrue(resolution.usedFallback)
        assertTrue(resolution.message.orEmpty().contains("回退"))
    }

    @Test
    fun `worldbook without memory embedding binding stays unresolved`() {
        val settings = Settings(
            providers = emptyList(),
            rpMemory = RpMemorySettings(enabled = true, embeddingModelId = null),
        )
        val book = Lorebook(id = Uuid.random(), name = "未绑定")

        val resolution = resolveWorldbookEmbeddingSelection(book, null, settings)

        assertNull(resolution.resolved)
        assertFalse(resolution.configuredModelValid)
        assertTrue(resolution.message.orEmpty().contains("记忆设置"))
    }
}
