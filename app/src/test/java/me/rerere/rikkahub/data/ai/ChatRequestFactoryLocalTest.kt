package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.ToolChoiceMode
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import me.rerere.rikkahub.data.ai.tools.DISCOVER_TOOLS_TOOL_NAME
import me.rerere.rikkahub.data.ai.tools.INVOKE_TOOL_TOOL_NAME
import me.rerere.rikkahub.data.ai.tools.LOAD_TOOLS_TOOL_NAME
import me.rerere.rikkahub.data.ai.tools.dynamicToolsVisibleToModel
import me.rerere.rikkahub.data.ai.tools.hasEnabledAgentTeamTool
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.knowledge.toPromptBlock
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

    @Test
    fun normalDynamicModeExposesOnlyMetaToolsAndEagerTools() {
        val registered = listOf(
            tool("todo_list"),
            tool(DISCOVER_TOOLS_TOOL_NAME),
            tool(LOAD_TOOLS_TOOL_NAME),
            tool("ask_user"),
            tool("group_speak"),
            tool(INVOKE_TOOL_TOOL_NAME),
            tool("workspace_read_file"),
            tool("group_pass"),
        )

        assertEquals(
            listOf(DISCOVER_TOOLS_TOOL_NAME, LOAD_TOOLS_TOOL_NAME, INVOKE_TOOL_TOOL_NAME,
                "ask_user", "group_speak", "group_pass"),
            exposedToolsForTurn(Assistant(memoryMode = AssistantMemoryMode.NORMAL), registered, localInference = false)
                .map { it.name },
        )
        assertTrue(
            exposedToolsForTurn(Assistant(memoryMode = AssistantMemoryMode.NORMAL), registered, localInference = true)
                .isEmpty()
        )
        assertTrue(
            exposedToolsForTurn(
                Assistant(memoryMode = AssistantMemoryMode.NORMAL),
                registered,
                localInference = false,
                rpAnalysisPhase = true,
            ).isEmpty()
        )
    }

    @Test
    fun normal_dynamic_system_prompts_only_come_from_model_visible_tools() {
        val registered = listOf(
            tool(DISCOVER_TOOLS_TOOL_NAME),
            tool(LOAD_TOOLS_TOOL_NAME),
            tool(INVOKE_TOOL_TOOL_NAME),
            tool("ask_user"),
            tool("search_web").copy(systemPrompt = { _, _ -> "PROMPT:search_web" }),
            tool("bilibili_video").copy(systemPrompt = { _, _ -> "PROMPT:bilibili_video" }),
        )
        val visible = exposedToolsForTurn(
            assistant = Assistant(memoryMode = AssistantMemoryMode.NORMAL),
            tools = registered,
            localInference = false,
        )

        assertEquals(
            listOf("PROMPT:$DISCOVER_TOOLS_TOOL_NAME", "PROMPT:$LOAD_TOOLS_TOOL_NAME", "PROMPT:$INVOKE_TOOL_TOOL_NAME", "PROMPT:ask_user"),
            toolSystemPrompts(visible, Model(), userMessages, localInference = false),
        )
    }

    @Test
    fun rpModeExposesOriginalToolListWithoutReordering() {
        val registered = listOf(tool("workspace_read_file"), tool("calendar_create"))

        assertEquals(
            registered,
            exposedToolsForTurn(Assistant(memoryMode = AssistantMemoryMode.RP), registered, localInference = false),
        )
        assertEquals(
            registered.map { it.name },
            dynamicToolsVisibleToModel(registered).map { it.name },
        )
    }

    @Test
    fun subagentToolsAndInboxRequireNormalModeAndEnabledTeamTool() {
        val enabledNormal = Assistant(
            memoryMode = AssistantMemoryMode.NORMAL,
            localTools = listOf(LocalToolOption.AgentTeam),
        )
        val disabledNormal = Assistant(memoryMode = AssistantMemoryMode.NORMAL, localTools = emptyList())
        val enabledRp = Assistant(memoryMode = AssistantMemoryMode.RP, localTools = listOf(LocalToolOption.AgentTeam))

        assertTrue(enabledNormal.hasEnabledAgentTeamTool())
        assertFalse(disabledNormal.hasEnabledAgentTeamTool())
        assertFalse(enabledRp.hasEnabledAgentTeamTool())
        assertTrue(shouldConsumeLeadSubAgentInbox(enabledNormal, includeSubAgentInbox = true, rpAnalysisPhase = false))
        assertFalse(shouldConsumeLeadSubAgentInbox(enabledNormal, includeSubAgentInbox = false, rpAnalysisPhase = false))
        assertFalse(shouldConsumeLeadSubAgentInbox(enabledRp, includeSubAgentInbox = true, rpAnalysisPhase = false))
        assertFalse(shouldConsumeLeadSubAgentInbox(enabledNormal, includeSubAgentInbox = true, rpAnalysisPhase = true))
    }

    @Test
    fun worldbook_recall_is_deferred_only_for_rp_enhancement() {
        assertTrue(shouldDeferWorldbookRecall(Assistant(
            memoryMode = AssistantMemoryMode.RP,
            localTools = listOf(LocalToolOption.RpEnhanced),
        )))
        assertFalse(shouldDeferWorldbookRecall(Assistant(memoryMode = AssistantMemoryMode.RP)))
        assertFalse(shouldDeferWorldbookRecall(Assistant(
            memoryMode = AssistantMemoryMode.NORMAL,
            localTools = listOf(LocalToolOption.RpEnhanced),
        )))
    }

    @Test
    fun rp_analysis_does_not_load_worldbook_and_final_step_injects_it_once() = runTest {
        val result = me.rerere.rikkahub.data.knowledge.WorldbookKnowledgeRecallResult(
            hits = listOf(
                me.rerere.rikkahub.data.knowledge.WorldbookKnowledgeHit(
                    bookId = "book-id",
                    bookName = "世界书",
                    itemTitle = "设定",
                    heading = null,
                    ordinal = 0,
                    text = "最终正文可用的知识片段",
                    score = 0.9f,
                ),
            ),
        )
        var recallCalls = 0
        val loader: suspend () -> me.rerere.rikkahub.data.knowledge.WorldbookKnowledgeRecallResult? = {
            recallCalls++
            result
        }
        var state = DeferredWorldbookRecallState(result = null, resolved = false)

        state = state.resolveForStep(analysisPhase = true, loader = loader)
        assertEquals(0, recallCalls)
        state = state.resolveForStep(analysisPhase = false, loader = loader)
        assertEquals(1, recallCalls)
        assertEquals(result, state.result)
        state = state.resolveForStep(analysisPhase = false, loader = loader)
        assertEquals(1, recallCalls)

        val finalMessages = listOf(UIMessage.user("本轮问题"))
            .appendWorldbookKnowledgeBlock(state.result?.toPromptBlock())
        assertTrue(finalMessages.single().toText().contains("<worldbook_knowledge>"))
        assertTrue(finalMessages.single().toText().contains("最终正文可用的知识片段"))
    }

    @Test
    fun independent_recall_branches_start_together_and_cancel_as_one_scope() = runTest {
        val allStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var startedCount = 0
        val results = async {
            runIndependentRecallBranches(
                first = { startedCount++; if (startedCount == 3) allStarted.complete(Unit); release.await(); "rp" },
                second = { startedCount++; if (startedCount == 3) allStarted.complete(Unit); release.await(); "normal" },
                third = { startedCount++; if (startedCount == 3) allStarted.complete(Unit); release.await(); "worldbook" },
            )
        }
        allStarted.await()
        release.complete(Unit)
        assertEquals(Triple("rp", "normal", "worldbook"), results.await())

        val branchesStarted = CompletableDeferred<Unit>()
        val cancelledBranches = java.util.concurrent.atomic.AtomicInteger()
        val cancellationBranchStarts = java.util.concurrent.atomic.AtomicInteger()
        suspend fun awaitBranchCancellation() {
            try {
                if (cancellationBranchStarts.incrementAndGet() == 3) branchesStarted.complete(Unit)
                awaitCancellation()
            } finally {
                cancelledBranches.incrementAndGet()
            }
        }
        val running = launch {
            runIndependentRecallBranches(
                first = { awaitBranchCancellation() },
                second = { awaitBranchCancellation() },
                third = { awaitBranchCancellation() },
            )
        }
        branchesStarted.await()
        running.cancelAndJoin()
        assertEquals(3, cancelledBranches.get())
    }
}
