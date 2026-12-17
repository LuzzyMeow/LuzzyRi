package me.rerere.rikkahub.data.datastore

import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.Model
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultProvidersTest {
    @Test
    fun legacyLocalProvidersAreRemovedWithoutReplacingRemoteProviders() {
        val remote = ProviderSetting.OpenAI(name = "Remote", apiKey = "example", models = listOf(Model(modelId = "remote")))
        val oldBuiltIn = ProviderSetting.OpenAI(id = LEGACY_LOCAL_MODEL_PROVIDER_ID)
        val oldLocal = ProviderSetting.OpenAI(
            backend = ProviderBackend.LOCAL_LLAMA_CPP,
            models = listOf(Model(modelId = "local")),
        )
        val settings = Settings(
            providers = listOf(remote, oldBuiltIn, oldLocal),
            chatModelId = oldLocal.models.single().id,
        )
        val first = settings.normalized(phoneUseSupported = false)
        val second = first.normalized(phoneUseSupported = false)
        assertFalse(first.providers.any { it.id == oldBuiltIn.id || it.id == oldLocal.id })
        assertEquals(remote, first.providers.first { it.id == remote.id })
        assertEquals(remote.models.single(), first.getGlobalChatModel())
        assertEquals(first.providers, second.providers)
    }

    @Test
    fun `empty provider list gets the built-in aggregators`() {
        val providers = Settings(providers = emptyList()).normalized().providers

        val sta1n = providers.first { it.id == STA1N_PROVIDER_ID } as ProviderSetting.OpenAI
        assertEquals("STA1N API🍪", sta1n.name)
        assertEquals("https://sta1n.ai/v1", sta1n.baseUrl)
        assertTrue(sta1n.builtIn)
        assertTrue(providers.any { it.id == SSLL_PROVIDER_ID })
        assertTrue(providers.any { it.id == DEEPSEEK_PROVIDER_ID })
    }
}
