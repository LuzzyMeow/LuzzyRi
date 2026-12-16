package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.ToolChoiceMode
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本地推理（llama.cpp）在聊天链路里的工具裁剪：不声明工具、不强制工具策略、不写工具说明段。
 * 远端供应商的行为必须完全不变。
 */
class ChatRequestFactoryLocalTest {
    private val localProvider = ProviderSetting.OpenAI(
        name = "本地模型 (llama.cpp)",
        backend = ProviderBackend.LOCAL_LLAMA_CPP,
    )
    private val remoteProvider = ProviderSetting.OpenAI(
        name = "远端 OpenAI 兼容站",
        baseUrl = "https://example.com/v1",
        backend = ProviderBackend.REMOTE,
    )

    private val requiredAssistant = Assistant(toolCallStrategy = ToolChoiceMode.REQUIRED)
    private val userMessages = listOf(
        UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("你好"))),
    )

    private fun tool(name: String) = Tool(
        name = name,
        description = "test tool $name",
        systemPrompt = { _, _ -> "PROMPT:$name" },
        execute = { emptyList() },
    )

    private val tools = listOf(tool("todo_list"), tool("show_image"))

    // (a) 本地 backend + assistant.toolCallStrategy=REQUIRED → AUTO
    @Test
    fun localInferenceIgnoresRequiredToolStrategy() {
        assertTrue(isLocalInference(localProvider))
        assertEquals(
            ToolChoiceMode.AUTO,
            toolChoiceForStep(
                assistant = requiredAssistant,
                messages = userMessages,
                applyStrategy = true,
                localInference = isLocalInference(localProvider),
            ),
        )
    }

    // (b) 远程 backend + REQUIRED → 保持 REQUIRED
    @Test
    fun remoteProviderKeepsRequiredToolStrategy() {
        assertFalse(isLocalInference(remoteProvider))
        assertEquals(
            ToolChoiceMode.REQUIRED,
            toolChoiceForStep(
                assistant = requiredAssistant,
                messages = userMessages,
                applyStrategy = true,
                localInference = isLocalInference(remoteProvider),
            ),
        )
        // 远程续行仍然按原规则降级为 AUTO
        val continuing = userMessages + UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Tool(toolCallId = "call-1", toolName = "todo_list", input = "{}")),
        )
        assertEquals(
            ToolChoiceMode.AUTO,
            toolChoiceForStep(
                assistant = requiredAssistant,
                messages = continuing,
                applyStrategy = true,
                localInference = isLocalInference(remoteProvider),
            ),
        )
    }

    // (c) 本地 backend 时 tools 为空、系统提示词不含工具段
    @Test
    fun localInferenceDropsToolsAndTheirSystemPrompts() {
        val local = isLocalInference(localProvider)
        assertTrue(toolsForStep(tools, local).isEmpty())
        assertTrue(toolSystemPrompts(tools, Model(), userMessages, local).isEmpty())

        val remote = isLocalInference(remoteProvider)
        assertEquals(tools, toolsForStep(tools, remote))
        assertEquals(
            listOf("PROMPT:todo_list", "PROMPT:show_image"),
            toolSystemPrompts(tools, Model(), userMessages, remote),
        )
    }

    @Test
    fun onlyLocalLlamaCppBackendCountsAsLocalInference() {
        assertTrue(isLocalInference(localProvider))
        assertFalse(isLocalInference(remoteProvider))
        // 其它协议没有本地 backend，一律按远端处理
        assertFalse(isLocalInference(ProviderSetting.Google()))
        assertFalse(isLocalInference(ProviderSetting.Claude()))
    }

    @Test
    fun helperRequestsStayAutoForLocalInference() {
        assertEquals(
            ToolChoiceMode.AUTO,
            toolChoiceForStep(
                assistant = requiredAssistant,
                messages = userMessages,
                applyStrategy = false,
                localInference = true,
            ),
        )
    }
}
