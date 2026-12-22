package me.rerere.rikkahub.ui.pages.assistant

import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.protectedMediaReferencedBySettings
import me.rerere.rikkahub.data.groups.groupMemberIds
import me.rerere.rikkahub.data.groups.withGroupMembers
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.OrphanedBindings
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.RpMemoryRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantImportBatch
import me.rerere.rikkahub.ui.pages.assistant.detail.withImportBatch

class AssistantVM(
    private val context: android.content.Context,
    private val settingsStore: SettingsStore,
    private val memoryRepository: MemoryRepository,
    private val rpMemoryRepository: RpMemoryRepository,
    private val chatService: ChatService,
    private val filesManager: FilesManager,
    private val appScope: AppScope,
) : ViewModel() {
    val settings: StateFlow<Settings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, Settings.dummy())

    val rpMemoryCounts = rpMemoryRepository.observeCountsByAssistant()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun updateSettings(fn: (Settings) -> Settings) {
        viewModelScope.launch {
            settingsStore.update(fn)
        }
    }

    fun addAssistant(assistant: Assistant) {
        viewModelScope.launch {
            settingsStore.update { it.copy(assistants = it.assistants.plus(assistant)) }
        }
    }

    fun importAssistants(
        batch: AssistantImportBatch,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        viewModelScope.launch {
            val result: Result<Unit> = try {
                settingsStore.update { it.withImportBatch(batch) }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            onResult(result)
        }
    }

    fun removeGroup(
        group: Assistant,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        if (!group.isGroup) {
            onResult(Result.failure(IllegalArgumentException("Not a group chat")))
            return
        }
        appScope.launch {
            val result: Result<Unit> = try {
                chatService.deleteConversationsOfAssistant(group.id)
                settingsStore.update { current -> current.withoutGroup(group.id) }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            onResult(result)
        }
    }

    fun removeAssistant(assistant: Assistant, deleteUiScripts: Boolean = false, deleteLorebooks: Boolean = false) {
        if (assistant.isBuiltIn) return
        // 助手从列表移除后用户无法再次触发清理，放到应用级作用域里，离开页面也要跑完
        appScope.launch {
            // 在同一次更新里按最新列表检查，连续删除时不会把最后一个助手也删掉
            var removed: Assistant? = null
            settingsStore.update { settings ->
                val target = settings.assistants.find { it.id == assistant.id }
                if (target == null || settings.assistants.size <= 1) return@update settings
                removed = target
                settings.copy(
                    assistants = settings.assistants
                        .filter { it.id != target.id }
                        .map { assistant ->
                            if (assistant.isGroup && target.id in assistant.groupMemberIds()) {
                                assistant.withGroupMembers(assistant.groupMemberIds() - target.id)
                            } else {
                                assistant
                            }
                        },
                )
            }
            // 只有真的删掉了才清理关联数据
            val target = removed ?: return@launch
            if (deleteUiScripts || deleteLorebooks) {
                deleteOrphanedBindings(
                    target = target,
                    deleteUiScripts = deleteUiScripts,
                    deleteLorebooks = deleteLorebooks,
                )
            }
            cleanupAssistantFiles(target)
            memoryRepository.deleteFilesOfAssistant(target.id.toString())
            chatService.deleteConversationsOfAssistant(target.id)
        }
    }

    private suspend fun deleteOrphanedBindings(
        target: Assistant,
        deleteUiScripts: Boolean,
        deleteLorebooks: Boolean,
    ) {
        val settings = settingsStore.settingsFlow.value
        val others = settings.assistants.filterNot { it.id == target.id }
        val scriptIds = if (deleteUiScripts) exclusiveBindingIds(target.uiScriptIds, others) { it.uiScriptIds } else emptySet()
        val lorebookIds = if (deleteLorebooks) exclusiveBindingIds(target.lorebookIds, others) { it.lorebookIds } else emptySet()
        if (scriptIds.isEmpty() && lorebookIds.isEmpty()) return
        settingsStore.update { current ->
            current.copy(
                uiScripts = current.uiScripts.filterNot { it.id in scriptIds },
                lorebooks = current.lorebooks.filterNot { it.id in lorebookIds },
            )
        }
        if (scriptIds.isNotEmpty()) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                scriptIds.forEach { scriptId ->
                    me.rerere.rikkahub.data.ai.uiscript.CharxAssetStore.invalidate(scriptId)
                    me.rerere.rikkahub.data.ai.uiscript.UiScriptFolders.scriptDir(context, scriptId)
                        .deleteRecursively()
                }
            }
        }
    }

    private fun exclusiveBindingIds(
        target: Set<kotlin.uuid.Uuid>,
        others: List<Assistant>,
        selector: (Assistant) -> Set<kotlin.uuid.Uuid>,
    ): Set<kotlin.uuid.Uuid> {
        return target - others.flatMapTo(HashSet()) { selector(it) }
    }

    private suspend fun cleanupAssistantFiles(assistant: Assistant) {
        val latest = settingsStore.awaitLoaded().let { settings ->
            settings.copy(assistants = settings.assistants.filterNot { it.id == assistant.id })
        }
        val referenced = protectedMediaReferencedBySettings(latest)
        val urls = listOfNotNull(
            (assistant.avatar as? Avatar.Image)?.url,
            assistant.background,
        ).filter { it.isNotBlank() }.distinct()
        val legacyUris = mutableListOf<android.net.Uri>()
        urls.forEach { url ->
            if (filesManager.isProtectedMediaUrl(url)) {
                if (url !in referenced) filesManager.deleteProtectedMedia(url)
            } else {
                legacyUris += url.toUri()
            }
        }
        if (legacyUris.isNotEmpty()) {
            filesManager.deleteChatFiles(legacyUris)
        }
    }

    fun copyAssistant(assistant: Assistant, copyMemories: Boolean = false) {
        viewModelScope.launch {
            val copiedAssistant = assistant.copy(
                id = kotlin.uuid.Uuid.random(),
                name = "${assistant.name} (Clone)",
                avatar = if (assistant.avatar is Avatar.Image) Avatar.Dummy else assistant.avatar,
                isBuiltIn = false,
                defaultEmbeddingPicked = false,
                builtInSkillsSeen = emptySet(),
                memoryModeChosen = true,
            )
            settingsStore.update { it.copy(assistants = it.assistants.plus(copiedAssistant)) }
            if (copyMemories) {
                memoryRepository.copyFiles(
                    fromAssistantId = assistant.id.toString(),
                    toAssistantId = copiedAssistant.id.toString(),
                )
            }
        }
    }

    fun getMemories(assistant: Assistant) = memoryRepository.getFilesFlow(assistant.memoryId)

    suspend fun selectForNewChat(assistant: Assistant) = settingsStore.selectAssistant(assistant.id)
}

internal fun Settings.withoutGroup(groupId: kotlin.uuid.Uuid): Settings {
    if (assistants.none { it.id == groupId && it.isGroup }) return this
    val remaining = assistants.filterNot { it.id == groupId }
    return copy(
        assistants = remaining,
        assistantId = if (assistantId == groupId) {
            remaining.firstOrNull()?.id ?: assistantId
        } else {
            assistantId
        },
    )
}
