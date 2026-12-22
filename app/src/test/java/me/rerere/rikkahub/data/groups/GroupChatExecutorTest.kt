package me.rerere.rikkahub.data.groups

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.EmbeddingGenerationResult
import me.rerere.ai.provider.ImageEditParams
import me.rerere.ai.provider.ImageGenerationParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.ImageGenerationItem
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupChatExecutorTest {
    @Test
    fun member_agent_flow_moves_upstream_off_collector_thread_and_preserves_order_and_cancellation() = runTest {
        val collectorThread = Thread.currentThread().name
        val upstreamThread = flow { emit(Thread.currentThread().name) }
            .onGroupMemberDispatcher()
            .single()
        assertNotEquals(collectorThread, upstreamThread)

        assertEquals(
            listOf("first", "second"),
            flow { emit("first"); emit("second") }.onGroupMemberDispatcher().toList(),
        )

        val started = CompletableDeferred<Unit>()
        val finalized = CompletableDeferred<Unit>()
        val job = launch {
            flow<Unit> {
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    finalized.complete(Unit)
                }
            }.onGroupMemberDispatcher().collect { }
        }
        started.await()
        job.cancelAndJoin()
        finalized.await()
    }

    @Test
    fun self_decide_tools_are_added_to_the_effective_agent_request_without_duplicates() {
        val discover = tool("discover_tools")
        val askUser = tool("ask_user")
        val speak = tool("group_speak")
        val pass = tool("group_pass")
        val request = agentRequest(
            tools = listOf(discover, askUser, speak),
            exposedTools = listOf(discover, askUser, pass),
        )

        val updated = request.withGroupDecisionTools(listOf(speak, pass))

        assertEquals(listOf("discover_tools", "ask_user", "group_speak", "group_pass"), updated.exposedTools?.map { it.name })
        assertEquals(1, updated.exposedTools?.count { it.name == "group_speak" })
        assertEquals(1, updated.exposedTools?.count { it.name == "group_pass" })
        assertEquals(1, updated.tools.count { it.name == "group_speak" })
        assertEquals(1, updated.tools.count { it.name == "group_pass" })
    }

    @Test
    fun self_decide_tools_preserve_full_registry_mode_when_exposed_tools_is_null() {
        val speak = tool("group_speak")
        val pass = tool("group_pass")
        val request = agentRequest(tools = emptyList(), exposedTools = null)

        val updated = request.withGroupDecisionTools(listOf(speak, pass))

        assertEquals(null, updated.exposedTools)
        assertEquals(listOf("group_speak", "group_pass"), updated.tools.map { it.name })
    }

    @Test
    fun history_rounds_default_and_clamp_to_supported_range() {
        assertEquals(20, Assistant(isGroup = true).groupHistoryRounds)
        assertEquals(20, effectiveGroupHistoryRounds(0))
        assertEquals(20, effectiveGroupHistoryRounds(-4))
        assertEquals(1, effectiveGroupHistoryRounds(1))
        assertEquals(200, effectiveGroupHistoryRounds(201))
    }

    @Test
    fun pass_and_blank_member_reply_do_not_create_a_message() {
        assertFalse(groupReplyShouldBeAppended(spoken = false, text = "PASS"))
        assertFalse(groupReplyShouldBeAppended(spoken = true, text = "  \n"))
        assertTrue(groupReplyShouldBeAppended(spoken = true, text = "member speech"))
    }

    @Test
    fun old_assistant_json_decodes_with_new_defaults() {
        val decoded = Json.decodeFromString<Assistant>("{}")

        assertEquals(20, decoded.groupHistoryRounds)
        assertFalse(decoded.agentTeamDefaultMigrationDone)
    }

    @Test
    fun new_assistant_fields_round_trip() {
        val source = Assistant(
            isGroup = true,
            groupHistoryRounds = 7,
            agentTeamDefaultMigrationDone = true,
        )

        val decoded = Json.decodeFromString<Assistant>(Json.encodeToString(source))

        assertEquals(7, decoded.groupHistoryRounds)
        assertTrue(decoded.agentTeamDefaultMigrationDone)
    }

    @Test
    fun resume_cursor_skips_a_member_reply_that_was_already_appended() {
        val userNode = MessageNode(messages = listOf(UIMessage.user("start")), selectIndex = 0)
        val memberId = kotlin.uuid.Uuid.random()
        val committedReply = UIMessage(
            role = me.rerere.ai.core.MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("already committed")),
            authorAssistantId = memberId,
        )
        val conversation = Conversation(
            assistantId = kotlin.uuid.Uuid.random(),
            messageNodes = listOf(userNode, MessageNode(messages = listOf(committedReply), selectIndex = 0)),
        )

        assertTrue(groupReplyWasAlreadyAppended(conversation, userNode.id, memberId, priorRepliesByMember = 0))
        assertFalse(groupReplyWasAlreadyAppended(conversation, userNode.id, memberId, priorRepliesByMember = 1))
    }

    private fun tool(name: String) = Tool(name = name, description = name, execute = { emptyList() })

    private fun agentRequest(tools: List<Tool>, exposedTools: List<Tool>?) = AgentRequest(
        provider = object : Provider<ProviderSetting> {
            override suspend fun listModels(providerSetting: ProviderSetting): List<Model> = emptyList()
            override suspend fun generateText(
                providerSetting: ProviderSetting,
                messages: List<UIMessage>,
                params: TextGenerationParams,
            ): TextGenerationResult = error("test provider")
            override suspend fun streamText(
                providerSetting: ProviderSetting,
                messages: List<UIMessage>,
                params: TextGenerationParams,
            ): Flow<StreamChunk> = emptyFlow()
            override suspend fun generateEmbedding(
                providerSetting: ProviderSetting,
                params: EmbeddingGenerationParams,
            ): EmbeddingGenerationResult = error("test provider")
            override suspend fun generateImage(
                providerSetting: ProviderSetting,
                params: ImageGenerationParams,
            ): Flow<ImageGenerationItem> = emptyFlow()
            override suspend fun editImage(
                providerSetting: ProviderSetting,
                params: ImageEditParams,
            ): Flow<ImageGenerationItem> = emptyFlow()
        },
        providerSetting = ProviderSetting.OpenAI(),
        messages = emptyList(),
        tools = tools,
        exposedTools = exposedTools,
    )
}
