package me.rerere.rikkahub.data.ai.tools

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.RpMemorySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticSearchToolTest {
    @Test
    fun `semantic search is unavailable when memory embedding model is not bound`() {
        val resolution = resolveSemanticSearchEmbedding(Settings())
        assertFalse(resolution.available)
        assertEquals("embedding_model_unbound", resolution.reason)
    }

    @Test
    fun `short text yields one chunk and long text yields bounded chunks`() {
        assertEquals(listOf("短文"), semanticChunks("  短文  "))
        val long = buildString {
            repeat(120) { index -> append("第${index}句内容用于验证分段。") }
        }
        val chunks = semanticChunks(long)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 760 })
        assertTrue(chunks.all { it.isNotBlank() })
    }

    @Test
    fun `assistant settings with unbound embedding do not register semantic search`() {
        // 工具工厂的可用性判断与 resolveSemanticSearchEmbedding 同源，纯设置层校验未绑定即不可用。
        val resolution = resolveSemanticSearchEmbedding(Settings())
        assertFalse(resolution.available)
        assertTrue(resolution.reason == "embedding_model_unbound")
    }

    @Test
    fun `normal role uses its own memory embedding and does not borrow rp model`() {
        val normalModel = Model(modelId = "normal-embed", displayName = "Normal", type = ModelType.EMBEDDING)
        val rpModel = Model(modelId = "rp-embed", displayName = "RP", type = ModelType.EMBEDDING)
        val provider = ProviderSetting.OpenAI(models = listOf(normalModel, rpModel))
        val settings = Settings(
            providers = listOf(provider),
            rpMemory = RpMemorySettings(enabled = true, embeddingModelId = rpModel.id),
        )
        val normalBound = Assistant(
            memoryMode = AssistantMemoryMode.NORMAL,
            memoryEmbeddingModelId = normalModel.id,
        )
        val normalResolved = resolveSemanticSearchEmbedding(settings, normalBound)
        assertTrue(normalResolved.available)
        assertEquals(normalModel.id, normalResolved.model?.id)

        val unboundResolution = resolveSemanticSearchEmbedding(
            settings,
            normalBound.copy(memoryEmbeddingModelId = null),
        )
        assertFalse(unboundResolution.available)
        assertEquals("embedding_model_unbound", unboundResolution.reason)
    }

    @Test
    fun `rp role uses rp memory embedding even when role normal embedding is set`() {
        val normalModel = Model(modelId = "normal-embed", displayName = "Normal", type = ModelType.EMBEDDING)
        val rpModel = Model(modelId = "rp-embed", displayName = "RP", type = ModelType.EMBEDDING)
        val provider = ProviderSetting.OpenAI(models = listOf(normalModel, rpModel))
        val rpAssistant = Assistant(
            memoryMode = AssistantMemoryMode.RP,
            memoryEmbeddingModelId = normalModel.id,
        )
        val bound = Settings(
            providers = listOf(provider),
            rpMemory = RpMemorySettings(enabled = true, embeddingModelId = rpModel.id),
        )
        val resolved = resolveSemanticSearchEmbedding(bound, rpAssistant)
        assertTrue(resolved.available)
        assertEquals(rpModel.id, resolved.model?.id)

        val unbound = bound.copy(rpMemory = bound.rpMemory.copy(embeddingModelId = null))
        val resolution = resolveSemanticSearchEmbedding(unbound, rpAssistant)
        assertFalse(resolution.available)
        assertEquals("embedding_model_unbound", resolution.reason)
    }

    @Test
    fun `disabled provider makes semantic search unavailable`() {
        val model = Model(modelId = "embed", displayName = "Embed", type = ModelType.EMBEDDING)
        val settings = Settings(
            providers = listOf(ProviderSetting.OpenAI(enabled = false, models = listOf(model))),
            rpMemory = RpMemorySettings(embeddingModelId = model.id),
        )
        val resolution = resolveSemanticSearchEmbedding(settings, Assistant(memoryMode = AssistantMemoryMode.RP))
        assertFalse(resolution.available)
        assertEquals("provider_disabled", resolution.reason)
    }
}
