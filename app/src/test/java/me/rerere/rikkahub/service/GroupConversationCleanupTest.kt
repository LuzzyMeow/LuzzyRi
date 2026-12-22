package me.rerere.rikkahub.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.ui.pages.assistant.withoutGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class GroupConversationCleanupTest {
    private data class GroupFixture(
        val group: Assistant,
        val openingMember: Assistant,
        val plainMember: Assistant,
        val settings: Settings,
    )

    private fun groupFixture(): GroupFixture {
        val openingMember = Assistant(
            name = "Opening member",
            avatar = Avatar.Image("file:///opening-avatar.png"),
            presetMessages = listOf(
                UIMessage(
                    role = MessageRole.ASSISTANT,
                    parts = listOf(
                        UIMessagePart.Text("<div class=\"opening\">hello</div>"),
                        UIMessagePart.Image("file:///opening.png"),
                    ),
                ),
            ),
        )
        val plainMember = Assistant(name = "Plain member")
        val group = Assistant(
            name = "Opening group",
            isGroup = true,
            groupMemberIds = listOf(openingMember.id, plainMember.id),
        )
        return GroupFixture(
            group = group,
            openingMember = openingMember,
            plainMember = plainMember,
            settings = Settings(
                assistantId = group.id,
                assistants = listOf(group, openingMember, plainMember),
            ),
        )
    }

    @Test
    fun `internal reset for current group with opening candidates does not throw`() {
        val fixture = groupFixture()
        val conversationId = Uuid.random()

        val conversation = buildNewConversationDraft(
            conversationId = conversationId,
            settings = fixture.settings,
            pendingOwner = null,
            allowDeletedPendingOwner = true,
            pendingDraftEmpty = true,
            origin = NewConversationOrigin.InternalFallback,
        )

        assertEquals(conversationId, conversation.id)
        assertEquals(fixture.group.id, conversation.assistantId)
        assertTrue(conversation.newConversation)
        assertTrue(conversation.messageNodes.isEmpty())
    }

    @Test
    fun `user new chat for group with opening candidates still requires selection`() {
        val fixture = groupFixture()

        val failure = runCatching {
            buildNewConversationDraft(
                conversationId = Uuid.random(),
                settings = fixture.settings,
                pendingOwner = null,
                allowDeletedPendingOwner = false,
                pendingDraftEmpty = true,
                origin = NewConversationOrigin.UserNewChat,
            )
        }.exceptionOrNull()

        assertTrue(failure is GroupOpeningRequiredException)
        assertEquals(GROUP_OPENING_REQUIRED_MESSAGE, failure?.message)
    }

    @Test
    fun `new group conversation requires explicit opening and preserves selected opening parts`() {
        val fixture = groupFixture()
        val conversationId = Uuid.random()

        val failure = runCatching {
            buildNewGroupConversationDraft(
                conversationId = conversationId,
                settings = fixture.settings,
                group = fixture.group,
                groupOpeningMemberId = null,
            )
        }.exceptionOrNull()

        assertEquals(GROUP_OPENING_REQUIRED_MESSAGE, failure?.message)

        val conversation = buildNewGroupConversationDraft(
            conversationId = conversationId,
            settings = fixture.settings,
            group = fixture.group,
            groupOpeningMemberId = fixture.openingMember.id,
        )
        val opening = conversation.currentMessages.single()

        assertEquals(fixture.group.id, conversation.assistantId)
        assertEquals(fixture.openingMember.id, opening.authorAssistantId)
        assertEquals(fixture.openingMember.name, opening.authorName)
        assertEquals("file:///opening-avatar.png", opening.authorAvatarUrl)
        assertEquals(fixture.openingMember.presetMessages.single().parts, opening.parts)
    }

    @Test
    fun `group without opening candidates can start empty from both creation paths`() {
        val plainMember = Assistant(name = "Plain member")
        val group = Assistant(
            name = "No-opening group",
            isGroup = true,
            groupMemberIds = listOf(plainMember.id),
        )
        val settings = Settings(
            assistantId = group.id,
            assistants = listOf(group, plainMember),
        )

        val explicit = buildNewGroupConversationDraft(
            conversationId = Uuid.random(),
            settings = settings,
            group = group,
            groupOpeningMemberId = null,
        )
        val generic = buildNewConversationDraft(
            conversationId = Uuid.random(),
            settings = settings,
            pendingOwner = null,
            allowDeletedPendingOwner = false,
            pendingDraftEmpty = true,
            origin = NewConversationOrigin.UserNewChat,
        )

        assertTrue(explicit.messageNodes.isEmpty())
        assertEquals(group.id, explicit.assistantId)
        assertTrue(generic.messageNodes.isEmpty())
        assertEquals(group.id, generic.assistantId)
    }

    @Test
    fun `non group assistant keeps preset messages on creation and reset`() {
        val greeting = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("greeting")),
        )
        val assistant = Assistant(name = "Solo", presetMessages = listOf(greeting))
        val settings = Settings(
            assistantId = assistant.id,
            assistants = listOf(assistant),
        )

        val userNewChat = buildNewConversationDraft(
            conversationId = Uuid.random(),
            settings = settings,
            pendingOwner = null,
            allowDeletedPendingOwner = false,
            pendingDraftEmpty = true,
            origin = NewConversationOrigin.UserNewChat,
        )
        val reset = buildNewConversationDraft(
            conversationId = Uuid.random(),
            settings = settings,
            pendingOwner = null,
            allowDeletedPendingOwner = true,
            pendingDraftEmpty = true,
            origin = NewConversationOrigin.InternalFallback,
        )

        assertEquals(listOf(greeting), userNewChat.currentMessages)
        assertEquals(listOf(greeting), reset.currentMessages)
    }

    @Test
    fun `internal delete reset allows deleted pending owner while user new chat keeps share validation`() {
        val assistant = Assistant(name = "Solo")
        val settings = Settings(
            assistantId = assistant.id,
            assistants = listOf(assistant),
        )
        val deletedOwnerId = Uuid.random()
        val conversationId = Uuid.random()

        val reset = buildNewConversationDraft(
            conversationId = conversationId,
            settings = settings,
            pendingOwner = deletedOwnerId,
            allowDeletedPendingOwner = true,
            pendingDraftEmpty = false,
            origin = NewConversationOrigin.InternalFallback,
        )
        val userFailure = runCatching {
            buildNewConversationDraft(
                conversationId = conversationId,
                settings = settings,
                pendingOwner = deletedOwnerId,
                allowDeletedPendingOwner = false,
                pendingDraftEmpty = false,
                origin = NewConversationOrigin.UserNewChat,
            )
        }.exceptionOrNull()

        assertEquals(assistant.id, reset.assistantId)
        assertEquals("分享目标角色已被删除，请重新从外部应用分享", userFailure?.message)
    }

    @Test
    fun `delete reset replaces live session state without re-running group opening`() = runBlocking {
        val fixture = groupFixture()
        val conversationId = Uuid.random()
        val oldConversation = Conversation.ofId(conversationId, assistantId = fixture.group.id)
            .updateCurrentMessages(listOf(UIMessage.user("old message")))
        val store = FakeConversationStore(oldConversation)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val manager = ConversationSessionManager(
            scope = scope,
            store = store,
            createInitialConversation = { Conversation.ofId(it, assistantId = fixture.group.id) },
            onGenerationFinished = { _, _ -> },
        )

        try {
            val session = manager.getOrCreate(conversationId)
            session.initialize(load = { store.persisted })
            val observed = mutableListOf<Conversation>()
            val observer = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.state.collect { observed.add(it) }
            }
            var deletedPrevious: Conversation? = null
            val replacement = buildNewConversationDraft(
                conversationId = conversationId,
                settings = fixture.settings,
                pendingOwner = null,
                allowDeletedPendingOwner = true,
                pendingDraftEmpty = true,
                origin = NewConversationOrigin.InternalFallback,
            )

            session.replace(replacement, existsInDatabase = false) { previous ->
                deletedPrevious = previous
                store.persisted = null
            }
            manager.removeIfIdle(session)
            observer.cancel()

            assertEquals(oldConversation, deletedPrevious)
            assertNull(store.persisted)
            assertNull(manager.get(conversationId))
            assertFalse(session.existsInDatabase)
            assertTrue(session.isInitialized)
            assertTrue(session.state.value.messageNodes.isEmpty())
            assertEquals(fixture.group.id, session.state.value.assistantId)
            assertEquals(replacement, session.state.value)
            assertEquals(replacement, observed.last())
        } finally {
            manager.cleanup()
            scope.cancel()
        }
    }

    @Test
    fun `deleting a group covers persisted loaded and pending conversations once`() {
        val fixture = groupFixture()
        val firstPersisted = Uuid.random()
        val secondPersisted = Uuid.random()
        val loadedOnly = Uuid.random()
        val pendingOnly = Uuid.random()

        val ids = assistantConversationIdsForDeletion(
            persisted = listOf(firstPersisted, secondPersisted),
            loaded = listOf(secondPersisted, loadedOnly),
            pending = listOf(pendingOnly, firstPersisted),
        )

        assertEquals(
            listOf(firstPersisted, secondPersisted, loadedOnly, pendingOnly),
            ids,
        )
        assertEquals(ids.size, ids.toSet().size)
        ids.forEach { id ->
            val replacement = buildNewConversationDraft(
                conversationId = id,
                settings = fixture.settings,
                pendingOwner = null,
                allowDeletedPendingOwner = true,
                pendingDraftEmpty = true,
                origin = NewConversationOrigin.InternalFallback,
            )
            assertEquals(fixture.group.id, replacement.assistantId)
            assertTrue(replacement.messageNodes.isEmpty())
        }
    }

    @Test
    fun `removing current group falls back to a remaining assistant and keeps members`() {
        val fixture = groupFixture()
        val other = Assistant(name = "Other assistant")
        val settings = fixture.settings.copy(
            assistants = fixture.settings.assistants + other,
        )

        val updated = settings.withoutGroup(fixture.group.id)

        assertTrue(updated.assistants.none { it.id == fixture.group.id })
        assertTrue(updated.assistants.any { it.id == fixture.openingMember.id })
        assertTrue(updated.assistants.any { it.id == fixture.plainMember.id })
        assertTrue(updated.assistants.any { it.id == other.id })
        assertEquals(fixture.openingMember.id, updated.assistantId)
    }

    @Test
    fun `removing another group or a non-group keeps current assistant unchanged`() {
        val fixture = groupFixture()
        val otherGroup = Assistant(
            name = "Other group",
            isGroup = true,
            groupMemberIds = listOf(fixture.openingMember.id, fixture.plainMember.id),
        )
        val otherAssistant = Assistant(name = "Other assistant")
        val settings = fixture.settings.copy(
            assistantId = otherAssistant.id,
            assistants = fixture.settings.assistants + otherGroup + otherAssistant,
        )

        val removedOtherGroup = settings.withoutGroup(otherGroup.id)
        val removedNonGroup = settings.withoutGroup(otherAssistant.id)

        assertTrue(removedOtherGroup.assistants.none { it.id == otherGroup.id })
        assertEquals(otherAssistant.id, removedOtherGroup.assistantId)
        assertEquals(settings, removedNonGroup)
    }
}
