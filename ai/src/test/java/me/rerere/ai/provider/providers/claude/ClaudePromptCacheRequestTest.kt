package me.rerere.ai.provider.providers.claude

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.ClaudePromptCacheTtl
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ClaudePromptCacheRequestTest {
    private lateinit var provider: ClaudeProvider

    @Before
    fun setUp() {
        provider = ClaudeProvider(OkHttpClient())
    }

    private fun buildRequest(
        providerSetting: ProviderSetting.Claude,
        messages: List<UIMessage>,
        params: TextGenerationParams,
        stream: Boolean = false
    ): JsonObject {
        val method = ClaudeProvider::class.java.getDeclaredMethod(
            "buildMessageRequest",
            ProviderSetting.Claude::class.java,
            List::class.java,
            TextGenerationParams::class.java,
            Boolean::class.javaPrimitiveType!!
        )
        method.isAccessible = true
        return method.invoke(provider, providerSetting, messages, params, stream) as JsonObject
    }

    private fun dummyTool(): Tool {
        return Tool(
            name = "dummy_tool",
            description = "dummy",
            parameters = { InputSchema.Obj(properties = JsonObject(emptyMap())) },
            execute = { emptyList() }
        )
    }

    @Test
    fun `promptCaching=false should not add cache_control anywhere`() {
        val providerSetting = ProviderSetting.Claude(promptCaching = false)
        val messages = listOf(
            UIMessage.system("system prompt"),
            UIMessage.user("hello")
        )
        val params = TextGenerationParams(
            model = Model(modelId = "claude-test", abilities = listOf(ModelAbility.TOOL)),
            tools = listOf(dummyTool())
        )

        val request = buildRequest(providerSetting, messages, params)

        // system should not have cache_control
        val system = request["system"]?.jsonArray
        assertNotNull(system)
        assertTrue(system!!.isNotEmpty())
        assertNull(system.last().jsonObject["cache_control"])

        // tools should not have cache_control
        val tools = request["tools"]?.jsonArray
        assertNotNull(tools)
        assertTrue(tools!!.isNotEmpty())
        assertNull(tools.last().jsonObject["cache_control"])

        // messages should not have cache_control
        val msgs = request["messages"]!!.jsonArray
        msgs.forEach { msg ->
            val content = msg.jsonObject["content"]?.jsonArray
            content?.forEach { block ->
                assertNull(block.jsonObject["cache_control"])
            }
        }
    }

    @Test
    fun `forced tool name maps to named tool choice`() {
        val body = buildRequest(
            providerSetting = ProviderSetting.Claude(promptCaching = false),
            messages = listOf(UIMessage.user("hello")),
            params = TextGenerationParams(
                model = Model(modelId = "claude-test", abilities = listOf(ModelAbility.TOOL)),
                tools = listOf(dummyTool()),
                forcedToolName = "output_reply",
            ),
        )

        val toolChoice = body["tool_choice"]!!.jsonObject
        assertEquals("tool", toolChoice["type"]!!.jsonPrimitive.content)
        assertEquals("output_reply", toolChoice["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `promptCaching=true should add cache_control to last system block and last tool`() {
        val providerSetting = ProviderSetting.Claude(promptCaching = true)
        val messages = listOf(
            UIMessage.system("system prompt"),
            UIMessage.user("hello")
        )
        val params = TextGenerationParams(
            model = Model(modelId = "claude-test", abilities = listOf(ModelAbility.TOOL)),
            tools = listOf(dummyTool())
        )

        val request = buildRequest(providerSetting, messages, params)

        // system should have cache_control
        val system = request["system"]!!.jsonArray
        val systemCacheControl = system.last().jsonObject["cache_control"]!!.jsonObject
        assertEquals("ephemeral", systemCacheControl["type"]!!.jsonPrimitive.content)
        assertNull(systemCacheControl["ttl"])

        // tools should have cache_control
        val tools = request["tools"]!!.jsonArray
        val toolsCacheControl = tools.last().jsonObject["cache_control"]!!.jsonObject
        assertEquals("ephemeral", toolsCacheControl["type"]!!.jsonPrimitive.content)
        assertNull(toolsCacheControl["ttl"])
    }

    @Test
    fun `promptCaching=true without system should add cache_control to last tool`() {
        val providerSetting = ProviderSetting.Claude(promptCaching = true)
        val messages = listOf(UIMessage.user("hello"))
        val params = TextGenerationParams(
            model = Model(modelId = "claude-test", abilities = listOf(ModelAbility.TOOL)),
            tools = listOf(dummyTool())
        )

        val request = buildRequest(providerSetting, messages, params)

        assertNull(request["system"])

        val tools = request["tools"]!!.jsonArray
        val cacheControl = tools.last().jsonObject["cache_control"]!!.jsonObject
        assertEquals("ephemeral", cacheControl["type"]!!.jsonPrimitive.content)
        assertNull(cacheControl["ttl"])
    }

    @Test
    fun `promptCaching=true with one hour ttl should add ttl to cache_control`() {
        val providerSetting = ProviderSetting.Claude(
            promptCaching = true,
            promptCacheTtl = ClaudePromptCacheTtl.ONE_HOUR
        )
        val messages = listOf(
            UIMessage.system("system prompt"),
            UIMessage.user("first question"),
            UIMessage.assistant("first answer"),
            UIMessage.user("second question")
        )
        val params = TextGenerationParams(
            model = Model(modelId = "claude-test", abilities = listOf(ModelAbility.TOOL)),
            tools = listOf(dummyTool())
        )

        val request = buildRequest(providerSetting, messages, params)

        val systemCacheControl = request["system"]!!.jsonArray.last().jsonObject["cache_control"]!!.jsonObject
        assertEquals("ephemeral", systemCacheControl["type"]!!.jsonPrimitive.content)
        assertEquals("1h", systemCacheControl["ttl"]!!.jsonPrimitive.content)

        val toolCacheControl = request["tools"]!!.jsonArray.last().jsonObject["cache_control"]!!.jsonObject
        assertEquals("ephemeral", toolCacheControl["type"]!!.jsonPrimitive.content)
        assertEquals("1h", toolCacheControl["ttl"]!!.jsonPrimitive.content)

        val messagesJson = request["messages"]!!.jsonArray
        val firstUserMessage = messagesJson.first { msg ->
            msg.jsonObject["role"]?.jsonPrimitive?.content == "user"
        }.jsonObject
        val messageCacheControl = firstUserMessage["content"]!!
            .jsonArray
            .last()
            .jsonObject["cache_control"]!!
            .jsonObject
        assertEquals("ephemeral", messageCacheControl["type"]!!.jsonPrimitive.content)
        assertEquals("1h", messageCacheControl["ttl"]!!.jsonPrimitive.content)
    }

    @Test
    fun `promptCaching=true should add cache_control to second-to-last real user message`() {
        val providerSetting = ProviderSetting.Claude(promptCaching = true)
        val messages = listOf(
            UIMessage.system("system prompt"),
            UIMessage.user("first question"),
            UIMessage.assistant("first answer"),
            UIMessage.user("second question"),
            UIMessage.assistant("second answer"),
            UIMessage.user("third question")
        )
        val params = TextGenerationParams(
            model = Model(modelId = "claude-test", abilities = emptyList()),
            tools = emptyList()
        )

        val request = buildRequest(providerSetting, messages, params)
        val msgs = request["messages"]!!.jsonArray

        // Find all real user messages (not tool_result)
        val userMsgIndices = msgs.mapIndexedNotNull { index, msg ->
            val obj = msg.jsonObject
            if (obj["role"]?.jsonPrimitive?.content == "user") {
                val content = obj["content"]?.jsonArray
                val isToolResult = content?.any {
                    it.jsonObject["type"]?.jsonPrimitive?.content == "tool_result"
                } == true
                if (!isToolResult) index else null
            } else null
        }

        // Should have 3 real user messages
        assertEquals(3, userMsgIndices.size)

        // Second-to-last (index 1 in userMsgIndices) should have cache_control
        val targetMsg = msgs[userMsgIndices[1]].jsonObject
        val content = targetMsg["content"]!!.jsonArray
        val cacheControl = content.last().jsonObject["cache_control"]!!.jsonObject
        assertEquals("ephemeral", cacheControl["type"]!!.jsonPrimitive.content)

        // Last user message should NOT have cache_control
        val lastMsg = msgs[userMsgIndices[2]].jsonObject
        val lastContent = lastMsg["content"]!!.jsonArray
        assertNull(lastContent.last().jsonObject["cache_control"])

        // First user message should NOT have cache_control
        val firstMsg = msgs[userMsgIndices[0]].jsonObject
        val firstContent = firstMsg["content"]!!.jsonArray
        assertNull(firstContent.last().jsonObject["cache_control"])
    }

    @Test
    fun `promptCaching=true with only one user message should not add cache_control to messages`() {
        val providerSetting = ProviderSetting.Claude(promptCaching = true)
        val messages = listOf(
            UIMessage.system("system prompt"),
            UIMessage.user("only question")
        )
        val params = TextGenerationParams(
            model = Model(modelId = "claude-test", abilities = emptyList()),
            tools = emptyList()
        )

        val request = buildRequest(providerSetting, messages, params)
        val msgs = request["messages"]!!.jsonArray

        // Only one user message, so no cache_control on messages
        msgs.forEach { msg ->
            val content = msg.jsonObject["content"]?.jsonArray
            content?.forEach { block ->
                assertNull(block.jsonObject["cache_control"])
            }
        }
    }

    @Test
    fun `promptCaching uses at most four cache control breakpoints`() {
        val providerSetting = ProviderSetting.Claude(promptCaching = true)
        val messages = listOf(
            UIMessage.system("system prompt"),
            UIMessage.user("first question"),
            UIMessage.assistant("first answer"),
            UIMessage.user("second question"),
            UIMessage.assistant("second answer"),
            UIMessage.user("third question"),
        )
        val params = TextGenerationParams(
            model = Model(modelId = "claude-test", abilities = listOf(ModelAbility.TOOL)),
            tools = listOf(dummyTool()),
        )

        val request = buildRequest(providerSetting, messages, params)
        val count = countCacheControl(request)

        assertEquals(4, count)
        assertTrue(count <= 4)
        assertNotNull(request["cache_control"])
        assertNotNull(request["system"]!!.jsonArray.last().jsonObject["cache_control"])
        assertNotNull(request["tools"]!!.jsonArray.last().jsonObject["cache_control"])
    }

    @Test
    fun `consecutive Claude requests keep stable system and tools prefix`() {
        val providerSetting = ProviderSetting.Claude(promptCaching = true)
        val params = TextGenerationParams(
            model = Model(modelId = "claude-test", abilities = listOf(ModelAbility.TOOL)),
            tools = listOf(dummyTool()),
        )
        val turn1 = listOf(
            UIMessage.system("system prompt"),
            UIMessage.user("first question"),
            UIMessage.assistant("first answer"),
            UIMessage.user("second question"),
        )
        val turn2 = turn1 + listOf(
            UIMessage.assistant("second answer"),
            UIMessage.user("third question"),
        )

        val request1 = buildRequest(providerSetting, turn1, params)
        val request2 = buildRequest(providerSetting, turn2, params)

        assertEquals(request1["system"], request2["system"])
        assertEquals(request1["tools"], request2["tools"])
        val messages1 = stripCacheControl(request1["messages"]!!).jsonArray
        val messages2 = stripCacheControl(request2["messages"]!!).jsonArray
        assertEquals(messages1.size + 2, messages2.size)
        messages1.forEachIndexed { index, message ->
            assertEquals("message prefix changed at $index", message, messages2[index])
        }
    }

    @Test
    fun `synthetic user messages are not chosen for message cache breakpoint`() {
        val providerSetting = ProviderSetting.Claude(promptCaching = true)
        val params = TextGenerationParams(
            model = Model(modelId = "claude-test", abilities = emptyList()),
            tools = emptyList(),
        )
        val messages = listOf(
            UIMessage.system("system prompt"),
            UIMessage.user("first question"),
            UIMessage.user("<time_reminder>now</time_reminder>").copy(isSynthetic = true),
            UIMessage.assistant("first answer"),
            UIMessage.user("second question"),
        )

        val request = buildRequest(providerSetting, messages, params)
        val msgs = request["messages"]!!.jsonArray
        // JSON 下标：0 真实用户，1 合成提醒，2 助手，3 真实用户
        val firstQuestion = msgs[0].jsonObject["content"]!!.jsonArray
        val synthetic = msgs[1].jsonObject["content"]!!.jsonArray
        val lastQuestion = msgs[3].jsonObject["content"]!!.jsonArray

        assertNotNull(firstQuestion.last().jsonObject["cache_control"])
        assertNull(synthetic.last().jsonObject["cache_control"])
        assertNull(lastQuestion.last().jsonObject["cache_control"])
    }

    private fun countCacheControl(element: JsonElement): Int = when (element) {
        is JsonObject -> {
            (if (element.containsKey("cache_control")) 1 else 0) +
                element.values.sumOf(::countCacheControl)
        }
        is JsonArray -> element.sumOf(::countCacheControl)
        else -> 0
    }

    private fun stripCacheControl(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> buildJsonObject {
            element.forEach { (key, value) ->
                if (key != "cache_control") put(key, stripCacheControl(value))
            }
        }
        is JsonArray -> buildJsonArray {
            element.forEach { add(stripCacheControl(it)) }
        }
        else -> element
    }
}
