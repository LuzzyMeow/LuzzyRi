package me.rerere.rikkahub.data.knowledge

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderSetting
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeEmbeddingSupportTest {
    @Test
    fun `unsupported OpenAI endpoints and retired local backend are excluded`() {
        assertFalse(supportsKnowledgeEmbeddings(ProviderSetting.OpenAI(baseUrl = "https://api2.ssll.asia/v1")))
        assertFalse(supportsKnowledgeEmbeddings(ProviderSetting.OpenAI(baseUrl = "https://api.deepseek.com/v1")))
        assertFalse(supportsKnowledgeEmbeddings(ProviderSetting.OpenAI(backend = ProviderBackend.LOCAL_LLAMA_CPP)))
        assertTrue(supportsKnowledgeEmbeddings(ProviderSetting.OpenAI()))
    }

    @Test
    fun `only Gemini embedding 2 enables binary indexing`() {
        val provider = ProviderSetting.Google(apiKey = "test")
        val model = Model(modelId = "gemini-embedding-2", type = ModelType.EMBEDDING)
        assertTrue(supportsKnowledgeEmbeddings(provider))
        assertFalse(supportsKnowledgeEmbeddings(provider.copy(vertexAI = true)))
        assertTrue(supportsKnowledgeModel(provider, model))
        assertFalse(supportsKnowledgeModel(provider, model.copy(modelId = "unrecognized-embedding")))
        assertTrue(ResolvedEmbeddingModel(provider, model).supportsMedia())
        assertFalse(ResolvedEmbeddingModel(provider, model.copy(modelId = "gemini-embedding-001")).supportsMedia())
    }
}
