package me.rerere.rikkahub.ui.pages.setting

import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.RpMemoryEntry

/** A pinned conversation must never degrade to a role-wide operation. */
internal data class RpMemoryTarget(val assistantId: Uuid, val conversationId: Uuid?) {
    fun owns(entry: RpMemoryEntry): Boolean =
        entry.assistantId == assistantId.toString() &&
            (conversationId == null || entry.conversationId == conversationId.toString())
}

internal fun resolveRpMemoryTarget(
    settings: Settings,
    assistantId: String?,
    pinnedId: String?,
    selected: Conversation?,
): RpMemoryTarget? {
    val role = settings.assistants.firstOrNull { it.id.toString() == assistantId } ?: return null
    if (role.memoryMode != AssistantMemoryMode.RP) return null
    if (pinnedId == null) return RpMemoryTarget(role.id, null)
    if (selected == null || selected.id.toString() != pinnedId || role.id != selected.assistantId) return null
    return RpMemoryTarget(role.id, selected.id)
}
