package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.stableOrder
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.util.KeyRoulette
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PromptCacheRequestTest {
    private val chatApi = ChatCompletionsAPI(OkHttpClient(), KeyRoulette.default())
    private val responseApi = ResponseAPI(OkHttpClient())

    private fun buildChatCompletionRequest(
        baseUrl: String,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): JsonObject {
        val setting = ProviderSetting.OpenAI(baseUrl = baseUrl)
        val method = ChatCompletionsAPI::class.java.getDeclaredMethod(
            "buildChatCompletionRequest",
            List::class.java,
            TextGenerationParams::class.java,
            ProviderSetting.OpenAI::class.java,
            Boolean::class.javaPrimitiveType,
        )
        method.isAccessible = true
        return method.invoke(chatApi, messages, params, setting, false) as JsonObject
    }

    @Test
    fun `official OpenAI chat completions sends stable prompt cache key and append-only prefix`() {
        val model = Model(
            modelId = "gpt-test",
            abilities = listOf(ModelAbility.TOOL),
        )
        val tool = ToolFixture.tool()
        val params = TextGenerationParams(
            model = model,
            tools = listOf(tool),
            sessionId = "conversation-7",
        )
        val turn1 = listOf(
            UIMessage.system("你是稳定的系统提示"),
            UIMessage.user("第一轮问题"),
        )
        val turn2 = turn1 + listOf(
            UIMessage.assistant("第一轮回答"),
            UIMessage.user("第二轮问题"),
        )

        val request1 = buildChatCompletionRequest("https://api.openai.com/v1", turn1, params)
        val request2 = buildChatCompletionRequest("https://api.openai.com/v1", turn2, params)

        assertEquals("conversation-7", request1["prompt_cache_key"]?.jsonPrimitive?.content)
        assertEquals(
            request1["prompt_cache_key"]?.jsonPrimitive?.content,
            request2["prompt_cache_key"]?.jsonPrimitive?.content,
        )
        assertNull(request1["session_id"])
        assertEquals(
            "different conversations must not share a cache key",
            "conversation-8",
            buildChatCompletionRequest(
                "https://api.openai.com/v1",
                turn1,
                params.copy(sessionId = "conversation-8"),
            )["prompt_cache_key"]?.jsonPrimitive?.content,
        )

        val messages1 = request1["messages"]!!.jsonArray
        val messages2 = request2["messages"]!!.jsonArray
        assertEquals(messages1.size + 2, messages2.size)
        messages1.forEachIndexed { index, message ->
            assertEquals("message prefix changed at $index", message, messages2[index])
        }
        assertEquals(
            request1["tools"]!!.jsonArray.take(request1["tools"]!!.jsonArray.size),
            request2["tools"]!!.jsonArray.take(request1["tools"]!!.jsonArray.size),
        )
        assertEquals(
            request1["messages"]!!.jsonArray.first().jsonObject["content"],
            request2["messages"]!!.jsonArray.first().jsonObject["content"],
        )
    }

    @Test
    fun `non official OpenAI compatible hosts do not receive prompt cache key`() {
        val model = Model(modelId = "test", abilities = listOf(ModelAbility.TOOL))
        val params = TextGenerationParams(
            model = model,
            sessionId = "conversation-7",
        )
        val messages = listOf(UIMessage.system("system"), UIMessage.user("hello"))

        val openRouter = buildChatCompletionRequest("https://openrouter.ai/api/v1", messages, params)
        assertEquals("conversation-7", openRouter["session_id"]?.jsonPrimitive?.content)
        assertFalse(openRouter.containsKey("prompt_cache_key"))

        val deepSeek = buildChatCompletionRequest("https://api.deepseek.com/v1", messages, params)
        assertFalse(deepSeek.containsKey("prompt_cache_key"))
        assertFalse(deepSeek.containsKey("session_id"))

        val custom = buildChatCompletionRequest("https://gateway.example/v1", messages, params)
        assertFalse(custom.containsKey("prompt_cache_key"))
        assertFalse(custom.containsKey("session_id"))

        val noSession = buildChatCompletionRequest(
            "https://api.openai.com/v1",
            messages,
            params.copy(sessionId = null),
        )
        assertFalse(noSession.containsKey("prompt_cache_key"))
    }

    @Test
    fun `response API prompt cache key and built-in tool order stay stable`() {
        val modelWithShuffledTools = Model(
            modelId = "gpt-test",
            abilities = listOf(ModelAbility.TOOL),
            tools = hashSetOf(BuiltInTools.ImageGeneration, BuiltInTools.Search),
        )
        val params = TextGenerationParams(
            model = modelWithShuffledTools,
            tools = listOf(ToolFixture.tool()),
            sessionId = "conversation-9",
        )
        val capabilities = resolveResponseProviderCapabilities("api.openai.com")
        val turn1 = listOf(UIMessage.system("system"), UIMessage.user("first"))
        val turn2 = turn1 + listOf(UIMessage.assistant("answer"), UIMessage.user("second"))

        val request1 = responseApi.buildRequestBody(capabilities, turn1, params, false)
        val request2 = responseApi.buildRequestBody(capabilities, turn2, params, false)

        assertEquals("conversation-9", request1["prompt_cache_key"]?.jsonPrimitive?.content)
        assertEquals(
            request1["prompt_cache_key"]?.jsonPrimitive?.content,
            request2["prompt_cache_key"]?.jsonPrimitive?.content,
        )
        val input1 = request1["input"]!!.jsonArray
        val input2 = request2["input"]!!.jsonArray
        assertEquals(input1.size + 2, input2.size)
        input1.forEachIndexed { index, item ->
            assertEquals("input prefix changed at $index", item, input2[index])
        }
        assertEquals(request1["tools"], request2["tools"])
        val toolTypes = request1["tools"]!!.jsonArray.map { it.jsonObject["type"]?.jsonPrimitive?.content }
        assertEquals(listOf("function", "web_search", "image_generation"), toolTypes)
    }

    @Test
    fun `response API sends prompt cache key only to capable hosts`() {
        val params = TextGenerationParams(
            model = Model(modelId = "gpt-test"),
            sessionId = "conversation-10",
        )
        val turn = listOf(UIMessage.system("system"), UIMessage.user("hello"))

        val official = responseApi.buildRequestBody(
            resolveResponseProviderCapabilities("api.openai.com"),
            turn,
            params,
            stream = false,
        )
        assertEquals("conversation-10", official["prompt_cache_key"]?.jsonPrimitive?.content)

        val custom = responseApi.buildRequestBody(
            resolveResponseProviderCapabilities("api.example.com"),
            turn,
            params,
            stream = false,
        )
        assertNull(custom["prompt_cache_key"])

        val ark = responseApi.buildRequestBody(
            resolveResponseProviderCapabilities("ark.cn-beijing.volces.com"),
            turn,
            params,
            stream = false,
        )
        assertNull(ark["prompt_cache_key"])
    }

    @Test
    fun `built-in tool serialization order does not depend on set iteration order`() {
        val expected = listOf(
            BuiltInTools.Search,
            BuiltInTools.UrlContext,
            BuiltInTools.ImageGeneration,
        )
        assertEquals(
            expected,
            hashSetOf(BuiltInTools.ImageGeneration, BuiltInTools.UrlContext, BuiltInTools.Search).stableOrder(),
        )
        assertEquals(
            expected,
            linkedSetOf(BuiltInTools.UrlContext, BuiltInTools.Search, BuiltInTools.ImageGeneration).stableOrder(),
        )
    }
}

private object ToolFixture {
    fun tool() = me.rerere.ai.core.Tool(
        name = "get_time",
        description = "Get time",
        parameters = { me.rerere.ai.core.InputSchema.Obj(properties = JsonObject(emptyMap())) },
        execute = { emptyList() },
    )
}
