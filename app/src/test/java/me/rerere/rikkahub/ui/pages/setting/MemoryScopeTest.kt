package me.rerere.rikkahub.ui.pages.setting

import kotlin.uuid.Uuid
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.RpMemoryEntry
import me.rerere.rikkahub.data.model.RpMemorySettings
import me.rerere.rikkahub.ui.pages.memory.resolveFileRecall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryScopeTest {
    private val embed = Model(modelId = "local-test-a", displayName = "A", type = ModelType.EMBEDDING)
    private val other = Model(modelId = "local-test-b", displayName = "B", type = ModelType.EMBEDDING)
    private val normal = Assistant(memoryMode = AssistantMemoryMode.NORMAL, memoryEmbeddingModelId = embed.id)
    private val rp = Assistant(memoryMode = AssistantMemoryMode.RP, memoryEmbeddingModelId = other.id)
    private val owner = rp.id.toString()
    private val chat = Conversation(assistantId = rp.id, messageNodes = emptyList())
    private val pin = chat.id.toString()
    private val entry = RpMemoryEntry(
        assistantId = owner, conversationId = pin, memoryNo = 1, turn = 1, summary = "test",
    )
    private val settings = Settings(
        assistants = listOf(normal, rp),
        providers = listOf(ProviderSetting.OpenAI(models = listOf(other, embed))),
        rpMemory = RpMemorySettings(embeddingModelId = other.id),
    )

    @Test
    fun fileTestUsesOnlyTheOwnersNormalBinding() {
        assertEquals(embed.id, resolveFileRecall(settings, normal.id.toString())?.model?.id)
        assertNull(resolveFileRecall(settings, owner))
        assertNull(resolveFileRecall(settings, Uuid.random().toString()))
        assertNull(resolveFileRecall(settings, "__global__"))
    }

    @Test
    fun fileTestDoesNotUseTheFirstAvailableModelForInvalidBindings() {
        listOf(null, Uuid.random()).forEach { id ->
            val next = settings.copy(assistants = listOf(normal.copy(memoryEmbeddingModelId = id), rp))
            assertNull(resolveFileRecall(next, normal.id.toString()))
        }
        val disabled = settings.copy(providers = listOf(
            ProviderSetting.OpenAI(models = listOf(other)),
            ProviderSetting.OpenAI(enabled = false, models = listOf(embed)),
        ))
        assertNull(resolveFileRecall(disabled, normal.id.toString()))
        val wrongType = settings.copy(providers = listOf(
            ProviderSetting.OpenAI(models = listOf(embed.copy(type = ModelType.CHAT))),
        ))
        assertNull(resolveFileRecall(wrongType, normal.id.toString()))
    }

    @Test
    fun missingOrSwitchedConversationCannotWidenAnOperation() {
        assertNull(resolveRpMemoryTarget(settings, owner, pin, null))
        assertNull(resolveRpMemoryTarget(settings, owner, "", chat))
        assertNull(resolveRpMemoryTarget(settings, owner, pin, chat.copy(id = Uuid.random())))
        assertNull(resolveRpMemoryTarget(settings, owner, pin, chat.copy(assistantId = normal.id)))
        assertNull(resolveRpMemoryTarget(settings.copy(assistants = emptyList()), owner, pin, chat))
    }

    @Test
    fun aPinnedConversationRejectsOtherMemoriesEvenWithinTheSameRole() {
        val scope = checkNotNull(resolveRpMemoryTarget(settings, owner, pin, chat))
        assertEquals(chat.id, scope.conversationId)
        assertTrue(scope.owns(entry))
        assertFalse(scope.owns(entry.copy(conversationId = Uuid.random().toString())))
        assertFalse(scope.owns(entry.copy(assistantId = normal.id.toString())))
    }

    @Test
    fun onlyAnExplicitRpOwnerCanUseRoleWideOperations() {
        assertNull(resolveRpMemoryTarget(settings, null, null, null))
        assertNull(resolveRpMemoryTarget(settings, normal.id.toString(), null, null))
        val scope = checkNotNull(resolveRpMemoryTarget(settings, owner, null, null))
        assertEquals(rp.id, scope.assistantId)
        assertNull(scope.conversationId)
        assertTrue(scope.owns(entry.copy(conversationId = Uuid.random().toString())))
        assertFalse(scope.owns(entry.copy(assistantId = normal.id.toString())))
    }
}
