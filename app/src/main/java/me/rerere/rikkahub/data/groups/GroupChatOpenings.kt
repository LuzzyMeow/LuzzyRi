package me.rerere.rikkahub.data.groups

import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import kotlin.uuid.Uuid

/** A selectable member opening for a new group conversation. */
data class GroupOpeningCandidate(
    val memberId: Uuid,
    val memberName: String,
    val memberAvatarUrl: String?,
    val presetMessages: List<UIMessage>,
) {
    val messages: List<UIMessage> get() = presetMessages

    /** Copies message records while preserving their original parts and adding author snapshots. */
    fun messagesWithAuthorSnapshot(): List<UIMessage> = presetMessages.map { message ->
        message.copy(
            authorAssistantId = memberId,
            authorName = memberName.ifBlank { "成员" },
            authorAvatarUrl = memberAvatarUrl,
        )
    }
}

/** Returns opening candidates in the exact member order stored by the group. */
fun groupOpeningCandidates(
    group: Assistant,
    members: List<Assistant>,
): List<GroupOpeningCandidate> = group.groupMemberIds().mapNotNull { memberId ->
    val member = members.firstOrNull { it.id == memberId } ?: return@mapNotNull null
    if (member.presetMessages.isEmpty()) return@mapNotNull null
    GroupOpeningCandidate(
        memberId = member.id,
        memberName = member.name,
        memberAvatarUrl = (member.avatar as? Avatar.Image)?.url,
        presetMessages = member.presetMessages,
    )
}

/** Resolve a group's members before delegating to the pure candidate selector. */
fun Settings.groupOpeningCandidates(group: Assistant): List<GroupOpeningCandidate> =
    groupOpeningCandidates(
        group = group,
        members = group.groupMemberIds().mapNotNull { id -> assistants.firstOrNull { it.id == id } },
    )

/** Requires an explicit candidate when any member has an opening. */
fun selectGroupOpeningCandidate(
    candidates: List<GroupOpeningCandidate>,
    selectedMemberId: Uuid?,
): GroupOpeningCandidate? {
    if (candidates.isEmpty()) {
        require(selectedMemberId == null) { "群聊没有可用开场角色" }
        return null
    }
    val selectedId = requireNotNull(selectedMemberId) { "新建群聊前必须选择开场角色" }
    return candidates.firstOrNull { it.memberId == selectedId }
        ?: error("所选角色没有可用的群聊开场")
}
