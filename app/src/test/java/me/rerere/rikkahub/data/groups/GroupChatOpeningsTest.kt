package me.rerere.rikkahub.data.groups

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class GroupChatOpeningsTest {
    @Test
    fun candidates_follow_group_member_order_and_skip_members_without_openings() {
        val first = Assistant(name = "First")
        val second = Assistant(
            name = "Second",
            avatar = Avatar.Image("file:///second.png"),
            presetMessages = listOf(
                UIMessage(
                    role = MessageRole.ASSISTANT,
                    parts = listOf(
                        UIMessagePart.Text("<div class=\"scene\">hello</div>"),
                        UIMessagePart.Image("file:///scene.png"),
                    ),
                )
            ),
        )
        val third = Assistant(
            name = "Third",
            presetMessages = listOf(UIMessage.user("third opening")),
        )
        val missingId = Uuid.random()
        val group = Assistant(
            isGroup = true,
            groupMemberIds = listOf(third.id, missingId, second.id, first.id),
        )

        val candidates = groupOpeningCandidates(group, listOf(first, second, third))

        assertEquals(listOf(third.id, second.id), candidates.map { it.memberId })
        assertEquals(listOf("Third", "Second"), candidates.map { it.memberName })
        assertEquals("file:///second.png", candidates.last().memberAvatarUrl)
    }

    @Test
    fun opening_messages_preserve_original_parts_and_add_member_snapshot() {
        val member = Assistant(
            name = "Opening member",
            avatar = Avatar.Image("file:///avatar.png"),
            presetMessages = listOf(
                UIMessage(
                    role = MessageRole.ASSISTANT,
                    parts = listOf(UIMessagePart.Text("<article>opening</article>"), UIMessagePart.Image("file:///opening.png")),
                ),
                UIMessage.user("reply from the user"),
            ),
        )
        val group = Assistant(isGroup = true, groupMemberIds = listOf(member.id))
        val candidate = groupOpeningCandidates(group, listOf(member)).single()

        val messages = candidate.messagesWithAuthorSnapshot()

        assertEquals(member.presetMessages.map { it.parts }, messages.map { it.parts })
        assertEquals(member.presetMessages.map { it.role }, messages.map { it.role })
        assertTrue(messages.all { it.authorAssistantId == member.id })
        assertTrue(messages.all { it.authorName == member.name })
        assertTrue(messages.all { it.authorAvatarUrl == "file:///avatar.png" })
    }

    @Test
    fun settings_extension_resolves_group_members_in_order() {
        val first = Assistant(name = "First", presetMessages = listOf(UIMessage.user("first")))
        val second = Assistant(name = "Second", presetMessages = listOf(UIMessage.user("second")))
        val group = Assistant(isGroup = true, groupMemberIds = listOf(second.id, first.id))
        val settings = Settings(assistants = listOf(group, first, second))

        assertEquals(
            listOf(second.id, first.id),
            settings.groupOpeningCandidates(group).map { it.memberId },
        )
    }

    @Test
    fun opening_selection_requires_a_valid_choice_when_candidates_exist() {
        val first = GroupOpeningCandidate(Uuid.random(), "First", null, listOf(UIMessage.user("first")))
        val second = GroupOpeningCandidate(Uuid.random(), "Second", null, listOf(UIMessage.user("second")))
        val candidates = listOf(first, second)

        assertEquals(first, selectGroupOpeningCandidate(candidates, first.memberId))
        assertTrue(runCatching { selectGroupOpeningCandidate(candidates, null) }.isFailure)
        assertTrue(runCatching { selectGroupOpeningCandidate(candidates, Uuid.random()) }.isFailure)
    }

    @Test
    fun groups_without_openings_accept_only_null_and_start_empty() {
        val member = Assistant(name = "No opening")
        val group = Assistant(isGroup = true, groupMemberIds = listOf(member.id))

        assertTrue(groupOpeningCandidates(group, listOf(member)).isEmpty())
        assertNull(selectGroupOpeningCandidate(emptyList(), null))
        assertTrue(runCatching { selectGroupOpeningCandidate(emptyList(), Uuid.random()) }.isFailure)
    }
}
