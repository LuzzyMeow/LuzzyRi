package me.rerere.rikkahub.data.ai.tools

import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

class ChatToolFactorySnapshotTest {
    @Test
    fun dynamic_resolution_keeps_conversation_scopes_and_applies_live_tool_permissions() {
        val assistantId = Uuid.random()
        val snapshotWorkspace = Uuid.random()
        val liveWorkspace = Uuid.random()
        val retainedMcp = Uuid.random()
        val removedMcp = Uuid.random()
        val newlyBoundMcp = Uuid.random()
        val retainedBook = Uuid.random()
        val removedBook = Uuid.random()
        val newlyBoundBook = Uuid.random()
        val snapshot = Assistant(
            id = assistantId,
            memoryMode = AssistantMemoryMode.NORMAL,
            workspaceId = snapshotWorkspace,
            mcpServers = setOf(retainedMcp, removedMcp),
            lorebookIds = setOf(retainedBook, removedBook),
            boundSkills = setOf("retained-skill", "removed-skill"),
            enabledSkills = setOf("retained-skill", "removed-skill"),
            localTools = listOf(LocalToolOption.PhoneUse, LocalToolOption.Worldbook),
            enableMemory = true,
            enableRecentChatsReference = true,
        )
        val current = Assistant(
            id = assistantId,
            memoryMode = AssistantMemoryMode.NORMAL,
            workspaceId = liveWorkspace,
            mcpServers = setOf(retainedMcp, newlyBoundMcp),
            lorebookIds = setOf(retainedBook, newlyBoundBook),
            boundSkills = setOf("retained-skill", "new-skill"),
            enabledSkills = setOf("retained-skill", "new-skill"),
            localTools = listOf(LocalToolOption.Worldbook),
            enableMemory = false,
            enableRecentChatsReference = false,
        )

        val resolved = snapshot.withDynamicToolAuthorizationFrom(current)

        assertEquals(snapshotWorkspace, resolved?.workspaceId)
        assertEquals(setOf(retainedMcp), resolved?.mcpServers)
        assertEquals(setOf(retainedBook), resolved?.lorebookIds)
        assertEquals(setOf("retained-skill"), resolved?.enabledSkills)
        assertEquals(listOf(LocalToolOption.Worldbook), resolved?.localTools)
        assertEquals(false, resolved?.enableMemory)
        assertEquals(false, resolved?.enableRecentChatsReference)
    }

    @Test
    fun dynamic_resolution_stops_if_current_role_leaves_normal_mode() {
        val snapshot = Assistant(memoryMode = AssistantMemoryMode.NORMAL)
        val current = snapshot.copy(memoryMode = AssistantMemoryMode.RP)

        assertNull(snapshot.withDynamicToolAuthorizationFrom(current))
    }
}
