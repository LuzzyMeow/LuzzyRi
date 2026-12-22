package me.rerere.rikkahub.ui.pages.group

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.groups.groupOpeningCandidates
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.uuid.Uuid

class GroupConversationEntryTest {
    private fun openingMember(): Assistant = Assistant(
        name = "Opening member",
        presetMessages = listOf(
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(UIMessagePart.Text("opening")),
            ),
        ),
    )

    @Test
    fun `new chat routes groups through the shared launcher and roles to plain new chat`() {
        val role = Assistant(name = "Role")
        val groupWithoutOpening = Assistant(
            name = "Plain group",
            isGroup = true,
            groupMemberIds = listOf(role.id),
        )
        val member = openingMember()
        val groupWithOpening = Assistant(
            name = "Opening group",
            isGroup = true,
            groupMemberIds = listOf(member.id),
        )

        assertEquals(NewChatDestination.OpenPlainNewChat, newChatDestinationFor(role))
        assertEquals(
            NewChatDestination.LaunchGroup(groupWithoutOpening),
            newChatDestinationFor(groupWithoutOpening),
        )
        assertEquals(
            NewChatDestination.LaunchGroup(groupWithOpening),
            newChatDestinationFor(groupWithOpening),
        )
    }

    @Test
    fun `assistant selection opens latest conversation before launching group or plain new chat`() {
        val role = Assistant(name = "Role")
        val group = Assistant(name = "Group", isGroup = true)
        val latestId = Uuid.random()

        assertEquals(
            AssistantSelectionDestination.OpenConversation(latestId),
            assistantSelectionDestination(role, latestId),
        )
        assertEquals(
            AssistantSelectionDestination.OpenConversation(latestId),
            assistantSelectionDestination(group, latestId),
        )
        assertEquals(
            AssistantSelectionDestination.LaunchGroup(group),
            assistantSelectionDestination(group, latestConversationId = null),
        )
        assertEquals(
            AssistantSelectionDestination.OpenPlainNewChat,
            assistantSelectionDestination(role, latestConversationId = null),
        )
    }

    @Test
    fun `group launcher requires opening picker only when candidates exist`() {
        val member = openingMember()
        val plainMember = Assistant(name = "Plain member")
        val withOpening = Assistant(
            name = "Opening group",
            isGroup = true,
            groupMemberIds = listOf(member.id, plainMember.id),
        )
        val withoutOpening = Assistant(
            name = "Plain group",
            isGroup = true,
            groupMemberIds = listOf(plainMember.id),
        )

        val openingCandidates = groupOpeningCandidates(withOpening, listOf(member, plainMember))
        val noCandidates = groupOpeningCandidates(withoutOpening, listOf(plainMember))

        assertEquals(GroupConversationLaunchMode.SelectOpening, groupConversationLaunchMode(openingCandidates))
        assertEquals(GroupConversationLaunchMode.CreateEmpty, groupConversationLaunchMode(noCandidates))
    }

    @Test
    fun `share new conversation picks opening only for groups with candidates`() {
        val member = openingMember()
        val plainMember = Assistant(name = "Plain member")
        val withOpening = Assistant(
            name = "Opening group",
            isGroup = true,
            groupMemberIds = listOf(member.id),
        )
        val withoutOpening = Assistant(
            name = "Plain group",
            isGroup = true,
            groupMemberIds = listOf(plainMember.id),
        )
        val settings = Settings(assistants = listOf(withOpening, withoutOpening, member, plainMember))

        assertEquals(true, shouldPickOpeningBeforeShare(withOpening, settings))
        assertEquals(false, shouldPickOpeningBeforeShare(withoutOpening, settings))
        assertEquals(false, shouldPickOpeningBeforeShare(member, settings))
    }

    @Test
    fun `cold start launches opening picker when group conversation is missing`() {
        val member = openingMember()
        val group = Assistant(
            name = "Opening group",
            isGroup = true,
            groupMemberIds = listOf(member.id),
        )
        val settings = Settings(assistants = listOf(group, member))
        val startId = Uuid.random()

        assertEquals(
            ColdStartDestination.LaunchGroupOpening(group, startId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = false,
                hasDraft = false,
                conversationExists = false,
                conversationAssistantId = null,
                latestConversationId = null,
                pendingOwnerId = null,
                currentAssistant = group,
                settings = settings,
            ),
        )
    }

    @Test
    fun `cold start gate blocks chat pages while resolution or opening selection is active`() {
        assertEquals(
            false,
            shouldRenderChatPageForColdStart(
                coldStartResolved = false,
                openingSelectionActive = false,
            ),
        )
        assertEquals(
            false,
            shouldRenderChatPageForColdStart(
                coldStartResolved = true,
                openingSelectionActive = true,
            ),
        )
        assertEquals(
            true,
            shouldRenderChatPageForColdStart(
                coldStartResolved = true,
                openingSelectionActive = false,
            ),
        )
    }

    @Test
    fun `cold start keeps plain roles and groups without openings on legacy new chat`() {
        val role = Assistant(name = "Role")
        val plainMember = Assistant(name = "Plain member")
        val plainGroup = Assistant(
            name = "Plain group",
            isGroup = true,
            groupMemberIds = listOf(plainMember.id),
        )
        val settings = Settings(assistants = listOf(role, plainGroup, plainMember))
        val startId = Uuid.random()

        assertEquals(
            ColdStartDestination.OpenConversation(startId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = false,
                hasDraft = false,
                conversationExists = false,
                conversationAssistantId = null,
                latestConversationId = null,
                pendingOwnerId = null,
                currentAssistant = role,
                settings = settings,
            ),
        )
        assertEquals(
            ColdStartDestination.OpenConversation(startId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = false,
                hasDraft = false,
                conversationExists = false,
                conversationAssistantId = null,
                latestConversationId = null,
                pendingOwnerId = null,
                currentAssistant = plainGroup,
                settings = settings,
            ),
        )
    }

    @Test
    fun `cold start preserves latest conversation and existing preferred conversation`() {
        val member = openingMember()
        val group = Assistant(
            name = "Opening group",
            isGroup = true,
            groupMemberIds = listOf(member.id),
        )
        val settings = Settings(assistants = listOf(group, member))
        val startId = Uuid.random()
        val latestId = Uuid.random()

        assertEquals(
            ColdStartDestination.OpenConversation(latestId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = false,
                hasDraft = false,
                conversationExists = false,
                conversationAssistantId = null,
                latestConversationId = latestId,
                pendingOwnerId = null,
                currentAssistant = group,
                settings = settings,
            ),
        )
        assertEquals(
            ColdStartDestination.OpenConversation(startId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = false,
                hasDraft = false,
                conversationExists = true,
                conversationAssistantId = group.id,
                latestConversationId = null,
                pendingOwnerId = null,
                currentAssistant = group,
                settings = settings,
            ),
        )
        assertEquals(
            ColdStartDestination.OpenConversation(startId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = false,
                hasDraft = true,
                conversationExists = true,
                conversationAssistantId = group.id,
                latestConversationId = latestId,
                pendingOwnerId = null,
                currentAssistant = group,
                settings = settings,
            ),
        )
    }

    @Test
    fun coldStartOpeningUsesFreshIdWhenPreferredIdBelongsToAnotherAssistant() {
        val groupId = Uuid.random()
        val otherAssistantId = Uuid.random()
        val startId = Uuid.random()

        assertEquals(
            startId,
            coldStartOpeningConversationId(
                startConversationId = startId,
                groupId = groupId,
                existingConversationAssistantId = null,
            ),
        )
        assertEquals(
            null,
            coldStartOpeningConversationId(
                startConversationId = startId,
                groupId = groupId,
                existingConversationAssistantId = otherAssistantId,
            ),
        )
    }

    @Test
    fun coldStartIgnoresPreferredConversationOwnedByAnotherAssistant() {
        val member = openingMember()
        val group = Assistant(
            name = "Opening group",
            isGroup = true,
            groupMemberIds = listOf(member.id),
        )
        val otherAssistant = Assistant(name = "Other assistant")
        val settings = Settings(assistants = listOf(group, member, otherAssistant))
        val startId = Uuid.random()

        assertEquals(
            ColdStartDestination.LaunchGroupOpening(group, startId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = false,
                hasDraft = false,
                conversationExists = true,
                conversationAssistantId = otherAssistant.id,
                latestConversationId = null,
                pendingOwnerId = null,
                currentAssistant = group,
                settings = settings,
            ),
        )
    }

    @Test
    fun `cold start draft with missing group conversation launches picker reusing the conversation id`() {
        val member = openingMember()
        val group = Assistant(
            name = "Opening group",
            isGroup = true,
            groupMemberIds = listOf(member.id),
        )
        val settings = Settings(assistants = listOf(group, member))
        val startId = Uuid.random()
        val latestId = Uuid.random()

        assertEquals(
            ColdStartDestination.LaunchGroupOpening(group, startId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = false,
                hasDraft = true,
                conversationExists = false,
                conversationAssistantId = null,
                latestConversationId = latestId,
                pendingOwnerId = null,
                currentAssistant = group,
                settings = settings,
            ),
        )
    }

    @Test
    fun `cold start honors explicit conversation without launching opening picker`() {
        val member = openingMember()
        val group = Assistant(
            name = "Opening group",
            isGroup = true,
            groupMemberIds = listOf(member.id),
        )
        val settings = Settings(assistants = listOf(group, member))
        val startId = Uuid.random()

        assertEquals(
            ColdStartDestination.OpenConversation(startId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = true,
                hasDraft = false,
                conversationExists = false,
                conversationAssistantId = null,
                latestConversationId = null,
                pendingOwnerId = null,
                currentAssistant = group,
                settings = settings,
            ),
        )
    }

    @Test
    fun `cold start uses pending share owner assistant for opening selection`() {
        val member = openingMember()
        val ownerGroup = Assistant(
            name = "Share target group",
            isGroup = true,
            groupMemberIds = listOf(member.id),
        )
        val role = Assistant(name = "Current role")
        val settings = Settings(assistants = listOf(role, ownerGroup, member))
        val startId = Uuid.random()

        assertEquals(
            ColdStartDestination.LaunchGroupOpening(ownerGroup, startId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = false,
                hasDraft = true,
                conversationExists = false,
                conversationAssistantId = null,
                latestConversationId = null,
                pendingOwnerId = ownerGroup.id,
                currentAssistant = role,
                settings = settings,
            ),
        )
        // Deleted pending owner keeps the legacy deleted-target error path instead of
        // launching the picker for the current assistant.
        assertEquals(
            ColdStartDestination.OpenConversation(startId),
            resolveColdStartDestination(
                startConversationId = startId,
                hasExplicitConversation = false,
                hasDraft = true,
                conversationExists = false,
                conversationAssistantId = null,
                latestConversationId = null,
                pendingOwnerId = Uuid.random(),
                currentAssistant = ownerGroup,
                settings = settings,
            ),
        )
    }
}
