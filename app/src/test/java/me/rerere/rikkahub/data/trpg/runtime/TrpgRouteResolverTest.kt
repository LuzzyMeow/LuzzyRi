package me.rerere.rikkahub.data.trpg.runtime

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderKeyEntry
import me.rerere.ai.provider.ProviderProtocol
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class TrpgRouteResolverTest {
    @Test
    fun `resolves only enabled OpenAI Chat keys and a safe endpoint`() {
        val modelId = Uuid.random()
        val chatKeyId = Uuid.random()
        val responseKeyId = Uuid.random()
        val provider = ProviderSetting.OpenAI(
            id = Uuid.random(),
            enabled = true,
            name = "Aggregator",
            models = listOf(
                Model(
                    id = modelId,
                    modelId = "chat-model",
                    type = ModelType.CHAT,
                    contextLength = 100_000,
                )
            ),
            baseUrl = "https://api.example.com/v1/",
            chatCompletionsPath = "/chat/completions",
            keyEntries = listOf(
                ProviderKeyEntry(id = chatKeyId, key = "chat-secret", protocol = ProviderProtocol.OPENAI_CHAT),
                ProviderKeyEntry(id = responseKeyId, key = "response-secret", protocol = ProviderProtocol.OPENAI_RESPONSES),
                ProviderKeyEntry(id = Uuid.random(), key = "disabled-secret", protocol = ProviderProtocol.OPENAI_CHAT, enabled = false),
            ),
        )
        val settings = Settings(providers = listOf(provider))
        val resolved = TrpgRouteResolver.resolve(settings, modelId, verifiedAt = 123)
        assertEquals("https://api.example.com/v1/chat/completions", resolved.snapshot.endpoint)
        assertEquals(listOf(chatKeyId.toString()), resolved.snapshot.allowedKeyIds)
        assertEquals("chat-secret", resolved.apiKeyFor(chatKeyId.toString()))
        assertEquals(16_384, resolved.snapshot.contextWindow)
        assertEquals(123L, resolved.snapshot.verifiedAt)
        assertFalse(resolved.routeHashHex.isEmpty())
        assertTrue(!resolved.toString().contains("chat-secret"))
        assertTrue(!resolved.toString().contains("response-secret"))

        val unsupported = runCatching {
            resolved.apiKeyFor(responseKeyId.toString())
        }.exceptionOrNull() as? TrpgRuntimeException
        assertEquals("KEY_NOT_ALLOWED", unsupported?.code)
        val stable = TrpgRouteResolver.resolve(settings, modelId, verifiedAt = 123)
        assertEquals(resolved.routeHashHex, stable.routeHashHex)
        val later = TrpgRouteResolver.resolve(settings, modelId, verifiedAt = 456)
        assertEquals(
            "route identity hash must not depend on verification timestamp",
            resolved.routeHashHex,
            later.routeHashHex,
        )
    }

    @Test
    fun `rejects legacy Responses-only OpenAI providers`() {
        val modelId = Uuid.random()
        val provider = ProviderSetting.OpenAI(
            id = Uuid.random(),
            enabled = true,
            models = listOf(Model(id = modelId, modelId = "chat-model", type = ModelType.CHAT)),
            apiKey = "legacy-secret",
            useResponseApi = true,
        )
        val error = runCatching {
            TrpgRouteResolver.resolve(Settings(providers = listOf(provider)), modelId, verifiedAt = 1)
        }.exceptionOrNull() as? TrpgRuntimeException
        assertEquals("ROUTE_PROTOCOL_UNSUPPORTED", error?.code)
    }

    @Test
    fun `rejects missing model and empty credentials`() {
        val modelId = Uuid.random()
        val empty = ProviderSetting.OpenAI(
            id = Uuid.random(),
            enabled = true,
            models = listOf(Model(id = modelId, modelId = "chat-model", type = ModelType.CHAT)),
            apiKey = "",
        )
        val error = runCatching {
            TrpgRouteResolver.resolve(Settings(providers = listOf(empty)), modelId, verifiedAt = 1)
        }.exceptionOrNull() as? TrpgRuntimeException
        assertEquals("MODEL_UNAVAILABLE", error?.code)

        val missing = runCatching {
            TrpgRouteResolver.resolve(Settings(providers = listOf(empty)), Uuid.random(), verifiedAt = 1)
        }.exceptionOrNull() as? TrpgRuntimeException
        assertEquals("MODEL_UNAVAILABLE", missing?.code)
    }
}
