package me.rerere.ai.provider

import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.providers.openai.OpenAIProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.uuid.Uuid

/**
 * 逐密钥模型发现：每个启用的 Key 单独拉取，失败只影响自己那一组，合并结果按 modelId 去重。
 */
class ProviderKeyModelsTest {
    private val providerId = Uuid.parse("3de58b04-7ac6-4f25-8880-2e2638aeb1d6")

    private fun key(id: String, secret: String, enabled: Boolean = true) = ProviderKeyEntry(
        id = Uuid.parse(id),
        key = secret,
        enabled = enabled,
    )

    private val firstKey = key("11111111-1111-1111-1111-111111111111", "sk-first-ab12")
    private val secondKey = key("22222222-2222-2222-2222-222222222222", "sk-second-cd34")
    private val thirdKey = key("33333333-3333-3333-3333-333333333333", "sk-third-ef56")

    /** 按 Authorization 头返回不同的响应：401 用来验证单 Key 失败不影响其他 Key。 */
    private class FakeModelsClient(
        private val respond: (authorization: String?) -> Pair<Int, String>,
    ) {
        val calls = AtomicInteger(0)
        val seenKeys = mutableListOf<String?>()

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request: Request = chain.request()
                val authorization = request.header("Authorization")
                synchronized(seenKeys) {
                    calls.incrementAndGet()
                    seenKeys += authorization
                }
                val (code, body) = respond(authorization)
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Unauthorized")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
    }

    private fun modelsBody(vararg ids: String): String =
        """{"data":[${ids.joinToString(",") { """{"id":"$it"}""" }}]}"""

    private fun setting(vararg entries: ProviderKeyEntry) = ProviderSetting.OpenAI(
        id = providerId,
        name = "STA1N API",
        baseUrl = "https://sta1n.ai/v1",
        keyEntries = entries.toList(),
    )

    @Test
    fun `each key is queried separately and failures are attributed to their own group`() = runBlocking {
        val fake = FakeModelsClient { authorization ->
            when (authorization) {
                "Bearer ${secondKey.key}" -> 401 to """{"error":"invalid api key"}"""
                "Bearer ${firstKey.key}" -> 200 to modelsBody("gpt-4o", "gpt-4o-mini")
                else -> 200 to modelsBody("claude-3-5-sonnet")
            }
        }
        val provider = OpenAIProvider(client = fake.client)

        val groups = provider.listModelsByKey(setting(firstKey, secondKey, thirdKey))

        // 3 个 Key 各发一次请求，顺序与 keyEntries 一致
        assertEquals(3, groups.size)
        assertEquals(3, fake.calls.get())
        assertEquals(
            listOf(firstKey.id, secondKey.id, thirdKey.id),
            groups.map { it.keyId },
        )

        // 失败条目：error 非空、models 为空
        val failed = groups[1]
        assertNotNull(failed.error)
        assertTrue(failed.error!!.contains("401"))
        assertTrue(failed.models.isEmpty())

        // 其余两条正常
        assertNull(groups[0].error)
        assertEquals(listOf("gpt-4o", "gpt-4o-mini"), groups[0].models.map { it.modelId })
        assertNull(groups[2].error)
        assertEquals(listOf("claude-3-5-sonnet"), groups[2].models.map { it.modelId })
    }

    @Test
    fun `labels expose the key index and only the last four characters`() = runBlocking {
        val fake = FakeModelsClient { 200 to modelsBody("m") }
        val provider = OpenAIProvider(client = fake.client)

        val groups = provider.listModelsByKey(setting(firstKey, secondKey))

        assertEquals("密钥 1 · …ab12", groups[0].label)
        assertEquals("密钥 2 · …cd34", groups[1].label)
        groups.forEach { group ->
            assertTrue("label must not leak the full key: ${group.label}", !group.label.contains("sk-"))
        }
    }

    @Test
    fun `disabled and blank keys are not queried`() = runBlocking {
        val blank = ProviderKeyEntry(id = Uuid.random(), key = "  ")
        val disabled = key("44444444-4444-4444-4444-444444444444", "sk-disabled-9999", enabled = false)
        val fake = FakeModelsClient { 200 to modelsBody("m") }
        val provider = OpenAIProvider(client = fake.client)

        val groups = provider.listModelsByKey(setting(firstKey, disabled, blank))

        assertEquals(1, groups.size)
        assertEquals(firstKey.id, groups.single().keyId)
        assertEquals(1, fake.calls.get())
        // 序号取完整 keyEntries 中的位置，和设置页的「密钥 N」一致
        assertEquals("密钥 1 · …ab12", groups.single().label)
    }

    @Test
    fun `models are deduplicated within a key`() = runBlocking {
        val fake = FakeModelsClient { 200 to modelsBody("gpt-4o", "gpt-4o", "gpt-4o-mini") }
        val provider = OpenAIProvider(client = fake.client)

        val groups = provider.listModelsByKey(setting(firstKey))

        assertEquals(listOf("gpt-4o", "gpt-4o-mini"), groups.single().models.map { it.modelId })
    }

    @Test
    fun `error text is truncated to keep group results small`() = runBlocking {
        val huge = "x".repeat(5_000)
        val fake = FakeModelsClient { 500 to """{"error":"$huge"}""" }
        val provider = OpenAIProvider(client = fake.client)

        val groups = provider.listModelsByKey(setting(firstKey))

        val error = groups.single().error
        assertNotNull(error)
        assertTrue("error must be truncated, was ${error!!.length}", error.length <= PROVIDER_KEY_ERROR_MAX_LENGTH)
        assertTrue(error.startsWith("Failed to get models: 500"))
    }

    @Test
    fun `listModels merges every successful group and deduplicates by modelId`() = runBlocking {
        val fake = FakeModelsClient { authorization ->
            when (authorization) {
                "Bearer ${firstKey.key}" -> 200 to modelsBody("gpt-4o", "shared-model")
                "Bearer ${secondKey.key}" -> 401 to """{"error":"invalid api key"}"""
                else -> 200 to modelsBody("shared-model", "claude-3-5-sonnet")
            }
        }
        val provider = OpenAIProvider(client = fake.client)

        val models = provider.listModels(setting(firstKey, secondKey, thirdKey))

        assertEquals(
            listOf("gpt-4o", "shared-model", "claude-3-5-sonnet"),
            models.map { it.modelId },
        )
    }

    @Test
    fun `listModels throws when every key fails`() = runBlocking {
        val fake = FakeModelsClient { 401 to """{"error":"invalid api key"}""" }
        val provider = OpenAIProvider(client = fake.client)

        val failure = runCatching { provider.listModels(setting(firstKey, secondKey)) }.exceptionOrNull()

        assertNotNull(failure)
        assertTrue(failure!!.message!!.contains("401"))
    }

    @Test
    fun `listModels keeps the legacy single api key path`() = runBlocking {
        val fake = FakeModelsClient { 200 to modelsBody("legacy-model") }
        val provider = OpenAIProvider(client = fake.client)

        val models = provider.listModels(
            ProviderSetting.OpenAI(
                id = providerId,
                baseUrl = "https://api.openai.com/v1",
                apiKey = "sk-legacy",
                keyEntries = emptyList(),
            )
        )

        assertEquals(listOf("legacy-model"), models.map { it.modelId })
        assertTrue(fake.seenKeys.single()!!.startsWith("Bearer sk-legacy"))
    }

    @Test
    fun `merge helper ignores failed groups`() {
        val ok = ProviderKeyModelGroup(
            keyId = firstKey.id,
            label = "密钥 1",
            models = listOf(Model(modelId = "a"), Model(modelId = "b")),
        )
        val failed = ProviderKeyModelGroup(
            keyId = secondKey.id,
            label = "密钥 2",
            models = emptyList(),
            error = "boom",
        )

        assertEquals(listOf("a", "b"), listOf(ok, failed).mergeModels().map { it.modelId })
    }
}
