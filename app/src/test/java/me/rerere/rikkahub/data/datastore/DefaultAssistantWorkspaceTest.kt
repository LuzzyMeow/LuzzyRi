package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.data.model.effectiveWorkspaceId
import me.rerere.rikkahub.data.model.isWorkspaceLocked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 内置默认助手的工作区绑定：规范化后必须始终等于默认工作区实体 id，
 * 且与资源是否就绪无关；非内置助手不得被绑到默认工作区。
 */
class DefaultAssistantWorkspaceTest {
    private fun builtIn(workspaceId: Uuid?): Assistant = Assistant(
        id = DefaultAssistant.id,
        name = DefaultAssistant.NAME,
        isBuiltIn = true,
        workspaceId = workspaceId,
    )

    @Test
    fun builtInAssistantKeepsDefaultWorkspaceWhenAssetsAreNotReady() {
        DefaultAssistant.assetsReady = false
        val normalized = Settings(
            assistants = listOf(builtIn(workspaceId = DefaultAssistant.workspaceUuid)),
        ).normalized(phoneUseSupported = true)

        assertEquals(DefaultAssistant.workspaceUuid, normalized.assistants.single().workspaceId)
    }

    @Test
    fun builtInAssistantIsReboundToDefaultWorkspaceWhenUnbound() {
        // 「+」面板曾显示未绑定：历史数据里内置助手可能没有 workspaceId
        DefaultAssistant.assetsReady = false
        val normalized = Settings(
            assistants = listOf(builtIn(workspaceId = null)),
        ).normalized(phoneUseSupported = true)

        assertEquals(DefaultAssistant.workspaceUuid, normalized.assistants.single().workspaceId)
    }

    @Test
    fun builtInAssistantIsReboundWhenBoundToAnotherWorkspace() {
        DefaultAssistant.assetsReady = false
        val other = Uuid.random()
        val normalized = Settings(
            assistants = listOf(builtIn(workspaceId = other)),
        ).normalized(phoneUseSupported = true)

        assertEquals(DefaultAssistant.workspaceUuid, normalized.assistants.single().workspaceId)
        assertNotEquals(other, normalized.assistants.single().workspaceId)
    }

    @Test
    fun nonBuiltInAssistantIsNotBoundToDefaultWorkspace() {
        val normalized = Settings(
            assistants = listOf(
                Assistant(
                    id = Uuid.random(),
                    name = "自定义角色",
                    isBuiltIn = false,
                    workspaceId = DefaultAssistant.workspaceUuid,
                ),
            ),
        ).normalized(phoneUseSupported = true)

        assertNull(normalized.assistants.single().workspaceId)
    }

    @Test
    fun nonBuiltInAssistantKeepsItsOwnWorkspace() {
        val own = Uuid.random()
        val normalized = Settings(
            assistants = listOf(
                Assistant(
                    id = Uuid.random(),
                    name = "自定义角色",
                    isBuiltIn = false,
                    workspaceId = own,
                ),
            ),
        ).normalized(phoneUseSupported = true)

        assertEquals(own, normalized.assistants.single().workspaceId)
    }

    @Test
    fun workspaceEntryIsLockedOnlyForBuiltInAssistant() {
        assertTrue(isWorkspaceLocked(builtIn(workspaceId = DefaultAssistant.workspaceUuid)))
        assertFalse(
            isWorkspaceLocked(
                Assistant(id = Uuid.random(), name = "自定义角色", isBuiltIn = false),
            ),
        )
    }

    @Test
    fun workspaceUuidFollowsTheWorkspaceIdField() {
        // 初始化器会把 workspaceId 换成工作区实体的真实 id，强类型形式要跟着变
        val original = DefaultAssistant.workspaceId
        try {
            val runtimeId = Uuid.random().toString()
            DefaultAssistant.workspaceId = runtimeId
            assertEquals(Uuid.parse(runtimeId), DefaultAssistant.workspaceUuid)
        } finally {
            DefaultAssistant.workspaceId = original
        }
    }

    @Test
    fun builtInAssistantFallsBackToDefaultWorkspaceWhenTheViewIsUnbound() {
        // 会话视角下 workspaceId 会被会话快照覆盖，旧会话可能存着 null
        assertEquals(
            DefaultAssistant.workspaceUuid,
            builtIn(workspaceId = null).effectiveWorkspaceId(),
        )
        assertEquals(
            DefaultAssistant.workspaceUuid,
            builtIn(workspaceId = Uuid.random()).effectiveWorkspaceId(),
        )
    }

    @Test
    fun nonBuiltInAssistantKeepsItsOwnEffectiveWorkspace() {
        val own = Uuid.random()
        val assistant = Assistant(id = Uuid.random(), name = "自定义角色", isBuiltIn = false, workspaceId = own)
        assertEquals(own, assistant.effectiveWorkspaceId())
        assertNull(
            Assistant(id = Uuid.random(), name = "自定义角色", isBuiltIn = false).effectiveWorkspaceId(),
        )
    }
}
