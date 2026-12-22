package me.rerere.rikkahub.data.groups

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.GroupSpeakingMode
import me.rerere.rikkahub.ui.pages.group.groupOpeningPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class GroupChatModelsTest {
    @Test
    fun explicit_valid_group_route_wins_and_preserves_member_order() {
        val memberModel = Model(modelId = "member-model", displayName = "Member model")
        val groupModel = Model(modelId = "group-model", displayName = "Group model")
        val provider = ProviderSetting.OpenAI(name = "Provider", models = listOf(memberModel, groupModel))
        val first = Assistant(name = "First", chatModelId = memberModel.id)
        val second = Assistant(name = "Second", chatModelId = memberModel.id)
        val group = Assistant(isGroup = true)
            .withGroupMembers(listOf(first.id, second.id))
            .withGroupMemberRoute(GroupMemberRoute(second.id, provider.id, groupModel.id))
        val settings = Settings(assistants = listOf(group, first, second), providers = listOf(provider))

        assertEquals(listOf(first.id, second.id), group.groupMemberRoutes().map { it.memberId })
        assertEquals(groupModel.id, settings.groupMemberModel(group.groupMemberRoutes().last())?.id)
        assertEquals(
            groupModel.id,
            settings.effectiveGroupMemberAssistant(group, second).chatModelId,
        )
    }

    @Test
    fun invalid_group_route_falls_back_to_the_member_model() {
        val memberModel = Model(modelId = "member-model")
        val provider = ProviderSetting.OpenAI(name = "Provider", models = listOf(memberModel))
        val member = Assistant(chatModelId = memberModel.id)
        val group = Assistant(isGroup = true)
            .withGroupMembers(listOf(member.id))
            .withGroupMemberRoute(GroupMemberRoute(member.id, Uuid.random(), Uuid.random()))
        val settings = Settings(assistants = listOf(group, member), providers = listOf(provider))

        assertEquals(memberModel.id, settings.groupMemberModel(group.groupMemberRoutes().single())?.id)
        assertEquals(memberModel.id, settings.effectiveGroupMemberAssistant(group, member).chatModelId)
    }

    @Test
    fun group_route_with_wrong_provider_falls_back_to_the_member_model() {
        val memberModel = Model(modelId = "member-model")
        val groupModel = Model(modelId = "group-model")
        val provider = ProviderSetting.OpenAI(name = "Provider", models = listOf(memberModel, groupModel))
        val member = Assistant(chatModelId = memberModel.id)
        val group = Assistant(isGroup = true)
            .withGroupMembers(listOf(member.id))
            .withGroupMemberRoute(GroupMemberRoute(member.id, Uuid.random(), groupModel.id))
        val settings = Settings(assistants = listOf(group, member), providers = listOf(provider))

        assertEquals(memberModel.id, settings.groupMemberModel(group.groupMemberRoutes().single())?.id)
    }

    @Test
    fun missing_member_model_falls_back_to_configured_global_chat_model() {
        val globalModel = Model(modelId = "global-model")
        val firstAvailableModel = Model(modelId = "first-available")
        val provider = ProviderSetting.OpenAI(
            name = "Provider",
            models = listOf(firstAvailableModel, globalModel),
        )
        val member = Assistant(chatModelId = Uuid.random())
        val group = Assistant(isGroup = true).withGroupMembers(listOf(member.id))
        val settings = Settings(
            assistants = listOf(group, member),
            providers = listOf(provider),
            chatModelId = globalModel.id,
        )

        assertEquals(globalModel.id, settings.groupMemberModel(group.groupMemberRoutes().single())?.id)
    }

    @Test
    fun invalid_global_chat_model_falls_back_to_first_available_chat_model() {
        val firstAvailableModel = Model(modelId = "first-available")
        val provider = ProviderSetting.OpenAI(name = "Provider", models = listOf(firstAvailableModel))
        val member = Assistant(chatModelId = Uuid.random())
        val group = Assistant(isGroup = true).withGroupMembers(listOf(member.id))
        val settings = Settings(
            assistants = listOf(group, member),
            providers = listOf(provider),
            chatModelId = Uuid.random(),
        )

        assertEquals(firstAvailableModel.id, settings.groupMemberModel(group.groupMemberRoutes().single())?.id)
        assertTrue(settings.groupMembersHaveChatModels(group))
    }

    @Test
    fun resetting_a_member_route_follows_the_member_model_again() {
        val memberModel = Model(modelId = "member-model")
        val groupModel = Model(modelId = "group-model")
        val provider = ProviderSetting.OpenAI(name = "Provider", models = listOf(memberModel, groupModel))
        val member = Assistant(chatModelId = memberModel.id)
        val group = Assistant(isGroup = true)
            .withGroupMembers(listOf(member.id))
            .withGroupMemberRoute(GroupMemberRoute(member.id, provider.id, groupModel.id))
        val reset = group.withGroupMemberRoute(GroupMemberRoute(member.id))
        val settings = Settings(assistants = listOf(reset, member), providers = listOf(provider))

        assertEquals(null, reset.groupMemberRoutes().single().modelId)
        assertEquals(memberModel.id, settings.groupMemberModel(reset.groupMemberRoutes().single())?.id)
    }

    @Test
    fun group_members_without_resolved_chat_models_are_reported_as_unavailable() {
        val first = Assistant(name = "First")
        val second = Assistant(name = "Second")
        val group = Assistant(isGroup = true).withGroupMembers(listOf(first.id, second.id))
        val settings = Settings(assistants = listOf(group, first, second))

        assertFalse(settings.groupMembersHaveChatModels(group))
    }

    @Test
    fun opening_preview_identifies_html_and_media_without_losing_text() {
        val member = Assistant(
            name = "Opening member",
            avatar = Avatar.Image("file:///avatar.png"),
            presetMessages = listOf(
                UIMessage(
                    role = MessageRole.ASSISTANT,
                    parts = listOf(
                        UIMessagePart.Text("<p>Hello <b>there</b></p>"),
                        UIMessagePart.Image("file:///opening.png"),
                    ),
                ),
            ),
        )
        val group = Assistant(isGroup = true).withGroupMembers(listOf(member.id))

        val preview = groupOpeningPreview(groupOpeningCandidates(group, listOf(member)).single())

        assertEquals("Hello there", preview.text)
        assertTrue(preview.hasHtml)
        assertTrue(preview.hasImage)
    }

    @Test
    fun `group members round trip through assistant storage`() {
        val first = Uuid.random()
        val second = Uuid.random()
        val group = Assistant(isGroup = true, name = "测试群").withGroupMembers(listOf(first, second, first))
        assertEquals(listOf(first, second), group.groupMemberIds())
        assertTrue(group.presetMessages.isEmpty())
        assertEquals(listOf(first, second), group.groupMemberIds)

        val withRoute = group.withGroupMemberRoute(GroupMemberRoute(first))
        val routes = withRoute.groupMemberRoutes()
        assertEquals(listOf(first, second), routes.map { it.memberId })
    }

    @Test
    fun `legacy group member markers migrate out of preset messages`() {
        val first = Uuid.random()
        val second = Uuid.random()
        val legacy = Assistant(
            isGroup = true,
            presetMessages = listOf(first, second).map { id ->
                UIMessage(
                    role = MessageRole.USER,
                    parts = listOf(UIMessagePart.Text("$GROUP_MEMBER_PREFIX$id")),
                )
            },
        )

        val migrated = legacy.migrateLegacyGroupStorage()

        assertEquals(listOf(first, second), migrated.groupMemberIds)
        assertTrue(migrated.presetMessages.isEmpty())
        assertEquals(listOf(first, second), legacy.groupMemberIds())
    }

    @Test
    fun `group memory is always rp session memory`() {
        val group = Assistant(
            isGroup = true,
            memoryMode = AssistantMemoryMode.NORMAL,
            enableMemory = true,
            useGlobalMemory = true,
        ).withEffectiveGroupMemoryMode()
        assertEquals(AssistantMemoryMode.RP, group.memoryMode)
        assertFalse(group.enableMemory)
        assertFalse(group.useGlobalMemory)
        assertTrue(group.memoryModeChosen)
    }

    @Test
    fun `sequential plan repeats members in order for configured rounds`() {
        val a = Uuid.random()
        val b = Uuid.random()
        val plan = GroupSpeakerSequence.plan(
            memberIds = listOf(a, b),
            mode = GroupSpeakingMode.SEQUENTIAL,
            roundLimit = 2,
            userText = "hello",
            displayNames = mapOf(a to "A", b to "B"),
        )
        assertEquals(listOf(a, b, a, b), plan)
        val encoded = GroupSpeakerSequence.encode(plan)
        assertEquals(plan, GroupSpeakerSequence.decode(encoded))
    }

    @Test
    fun `self decide plan prioritizes mentioned members then falls back to order`() {
        val a = Uuid.random()
        val b = Uuid.random()
        val c = Uuid.random()
        val plan = GroupSpeakerSequence.plan(
            memberIds = listOf(a, b, c),
            mode = GroupSpeakingMode.SELF_DECIDE,
            roundLimit = 1,
            userText = "@C 你怎么看",
            displayNames = mapOf(a to "A", b to "B", c to "C"),
        )
        assertEquals(listOf(c, a, b), plan)
    }

    @Test
    fun `effective group member keeps own prompt and identity while applying group tool limit`() {
        val member = Assistant(
            name = "成员",
            systemPrompt = "我的角色设定",
            localTools = listOf(
                me.rerere.rikkahub.data.ai.tools.local.LocalToolOption.TimeInfo,
                me.rerere.rikkahub.data.ai.tools.local.LocalToolOption.RpGrep,
            ),
        )
        val group = Assistant(
            isGroup = true,
            systemPrompt = "共享提示词",
            localTools = listOf(me.rerere.rikkahub.data.ai.tools.local.LocalToolOption.TimeInfo),
        ).withGroupMembers(listOf(member.id, Uuid.random()))
        val settings = me.rerere.rikkahub.data.datastore.Settings(assistants = listOf(member, group))
        val effective = settings.effectiveGroupMemberAssistant(group, member)
        assertTrue(effective.systemPrompt.contains("共享提示词"))
        assertTrue(effective.systemPrompt.contains("我的角色设定"))
        assertEquals(member.avatar, effective.avatar)
        assertEquals(member.lorebookIds, effective.lorebookIds)
        assertEquals(member.uiScriptIds, effective.uiScriptIds)
        assertEquals(
            listOf(me.rerere.rikkahub.data.ai.tools.local.LocalToolOption.TimeInfo),
            effective.localTools,
        )
    }

    @Test
    fun `summary falls back to persisted run only for same conversation`() {
        val entity = GroupChatRunEntity(
            id = "r1",
            conversationId = "c1",
            groupId = "g1",
            userNodeId = "u1",
            status = GroupRunStatus.RUNNING,
            speakingMode = GroupSpeakingMode.SEQUENTIAL.name,
            speakerSequenceJson = GroupSpeakerSequence.encode(listOf(Uuid.random())),
            cursor = 0,
            createdAt = 1,
            updatedAt = 1,
        )
        val live = GroupChatLiveState()
        val summary = me.rerere.rikkahub.ui.pages.group.buildGroupSummary("c1", live, entity)
        assertEquals("r1", summary.runId)
        assertFalse(summary.isRunning)
        assertTrue(summary.isCancelled.not())
        assertTrue(me.rerere.rikkahub.ui.pages.group.buildGroupSummary("c2", live, entity).runId.isBlank())
    }

    @Test
    fun `group tool switches are authoritative inside the group only`() {
        val member = Assistant(
            name = "成员",
            localTools = emptyList(),
        )
        val group = Assistant(
            isGroup = true,
            localTools = listOf(me.rerere.rikkahub.data.ai.tools.local.LocalToolOption.RpGrep),
        ).withGroupMembers(listOf(member.id, Uuid.random()))
        val settings = me.rerere.rikkahub.data.datastore.Settings(assistants = listOf(member, group))

        val effective = settings.effectiveGroupMemberAssistant(group, member)

        assertEquals(
            listOf(me.rerere.rikkahub.data.ai.tools.local.LocalToolOption.RpGrep),
            effective.localTools,
        )
        assertTrue(member.localTools.isEmpty())
    }

    @Test
    fun `group member customization is cleared in group but member copy stays intact`() {
        val body = me.rerere.ai.provider.CustomBody(key = "member", value = kotlinx.serialization.json.JsonPrimitive("1"))
        val header = me.rerere.ai.provider.CustomHeader(name = "X-Test", value = "1")
        val member = Assistant(
            name = "成员",
            customHeaders = listOf(header),
            customBodies = listOf(body),
            workspaceId = Uuid.random(),
        )
        val groupWorkspace = Uuid.random()
        val group = Assistant(
            isGroup = true,
            workspaceId = groupWorkspace,
            customHeaders = listOf(header),
        ).withGroupMembers(listOf(member.id, Uuid.random()))
        val settings = me.rerere.rikkahub.data.datastore.Settings(assistants = listOf(member, group))

        val effective = settings.effectiveGroupMemberAssistant(group, member)

        assertTrue(effective.customHeaders.isEmpty())
        assertTrue(effective.customBodies.isEmpty())
        assertEquals(groupWorkspace, effective.workspaceId)
        assertEquals(listOf(header), member.customHeaders)
        assertEquals(listOf(body), member.customBodies)
    }

    @Test
    fun `removing a member prunes its stored model route`() {
        val first = Uuid.random()
        val second = Uuid.random()
        val third = Uuid.random()
        val group = Assistant(isGroup = true)
            .withGroupMembers(listOf(first, second))
            .withGroupMemberRoute(GroupMemberRoute(first, Uuid.random(), Uuid.random()))

        val pruned = group.withGroupMembers(listOf(second, third))

        assertEquals(listOf(second, third), pruned.groupMemberIds())
        assertTrue(pruned.withGroupMemberRoute(GroupMemberRoute(second)).groupMemberRoutes().size == 2)
        assertTrue(pruned.groupMemberRoutes().none { it.memberId == first })
    }

    @Test
    fun `group ui scripts merge member bindings in order`() {
        val firstScript = Uuid.random()
        val secondScript = Uuid.random()
        val first = Assistant(name = "A", uiScriptIds = setOf(firstScript))
        val second = Assistant(name = "B", uiScriptIds = setOf(secondScript, firstScript))
        val group = Assistant(isGroup = true).withGroupMembers(listOf(first.id, second.id))
        val settings = me.rerere.rikkahub.data.datastore.Settings(
            assistants = listOf(first, second, group),
            uiScripts = listOf(
                me.rerere.rikkahub.data.model.UiScript(id = firstScript, name = "first"),
                me.rerere.rikkahub.data.model.UiScript(id = secondScript, name = "second"),
            ),
            uiScriptSettings = me.rerere.rikkahub.data.model.UiScriptSettings(enabled = true),
        )

        assertEquals(
            listOf(firstScript, secondScript),
            settings.groupEffectiveUiScripts(group).map { it.id },
        )
    }
}
