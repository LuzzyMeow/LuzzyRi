package me.rerere.rikkahub.ui.pages.extensions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.KnowledgeRepository

class PromptVM(
    private val settingsStore: SettingsStore,
    private val conversationRepository: ConversationRepository,
    private val knowledgeRepository: KnowledgeRepository,
) : ViewModel() {
    val settings = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Lazily, Settings.dummy())

    fun updateSettings(fn: (Settings) -> Settings) {
        viewModelScope.launch {
            settingsStore.update(fn)
        }
    }

    /**
     * 应用世界书改动并同步旧会话：只同步仍沿用旧绑定的会话，不覆盖用户单独修改过的绑定。
     * 删除的世界书同时取消索引任务并删除知识内容与目录文件，避免重启迁移再次补建。
     */
    fun updateLorebooksWithSync(transform: (Settings) -> Settings) {
        viewModelScope.launch {
            var previousLorebooks: List<Lorebook> = emptyList()
            var previousAssistants: List<Assistant> = emptyList()
            settingsStore.update { before ->
                previousLorebooks = before.lorebooks
                previousAssistants = before.assistants
                transform(before)
            }
            val latest = settingsStore.awaitLoaded()
            val beforeById = previousAssistants.associateBy { it.id }
            val afterById = latest.assistants.associateBy { it.id }
            (beforeById.keys + afterById.keys).forEach { assistantId ->
                val before = beforeById[assistantId]?.lorebookIds.orEmpty()
                val after = afterById[assistantId]?.lorebookIds.orEmpty()
                if (before != after) {
                    withContext(Dispatchers.Default) {
                        conversationRepository.syncAssistantInjectionBindings(
                            assistantId = assistantId,
                            previousModeInjectionIds = beforeById[assistantId]?.modeInjectionIds.orEmpty(),
                            newModeInjectionIds = afterById[assistantId]?.modeInjectionIds.orEmpty(),
                            previousLorebookIds = before,
                            newLorebookIds = after,
                        )
                    }
                }
            }
            if (previousLorebooks != latest.lorebooks) {
                val remainingIds = latest.lorebooks.mapTo(mutableSetOf()) { it.id.toString() }
                val removedIds = previousLorebooks.map { it.id.toString() }.filter { it !in remainingIds }
                if (removedIds.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        removedIds.forEach { baseId ->
                            knowledgeRepository.deleteBase(baseId)
                        }
                    }
                }
            }
        }
    }
}
