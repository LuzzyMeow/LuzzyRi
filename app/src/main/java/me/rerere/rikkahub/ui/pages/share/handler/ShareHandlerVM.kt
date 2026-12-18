package me.rerere.rikkahub.ui.pages.share.handler

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.ChatDraft
import me.rerere.rikkahub.data.files.ChatDraftAttachment
import me.rerere.rikkahub.data.files.DraftAppendResult
import me.rerere.rikkahub.data.files.chatDraftStore
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import kotlin.uuid.Uuid

data class ShareCommitResult(
    val conversationId: Uuid,
    val append: DraftAppendResult,
    val isNewConversation: Boolean,
)

class ShareHandlerVM(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val conversationRepository: ConversationRepository,
) : ViewModel() {
    val settings = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, Settings.dummy())

    private val chosenAssistantId = MutableStateFlow<Uuid?>(null)

    val selectedAssistantId: StateFlow<Uuid?> =
        combine(settings, chosenAssistantId) { currentSettings, chosen ->
            val available = currentSettings.assistants
            chosen?.takeIf { id -> available.any { it.id == id } }
                ?: currentSettings.assistantId.takeIf { id -> available.any { it.id == id } }
                ?: available.firstOrNull()?.id
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val conversations: StateFlow<List<Conversation>> = selectedAssistantId
        .flatMapLatest { assistantId ->
            if (assistantId == null) {
                flowOf(emptyList())
            } else {
                conversationRepository.getConversationsOfAssistant(assistantId)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun selectAssistant(assistantId: Uuid) {
        chosenAssistantId.value = assistantId
    }

    fun pendingNewConversationId(assistantId: Uuid): Uuid? =
        context.chatDraftStore().peekPendingNewConversation(assistantId)

    fun readDraft(conversationId: Uuid): ChatDraft =
        context.chatDraftStore().read(conversationId)

    suspend fun commitShare(
        assistantId: Uuid,
        conversationId: Uuid?,
        text: String,
        attachments: List<ChatDraftAttachment>,
    ): ShareCommitResult {
        val targetId = if (conversationId == null) {
            resolvePendingNewConversation(assistantId)
        } else {
            val conversation = conversationRepository.getConversationById(conversationId)
                ?: error("Conversation not found")
            check(conversation.assistantId == assistantId) {
                "Conversation does not belong to the selected assistant"
            }
            conversationId
        }
        // 先把当前角色落盘，再同步追加草稿；避免追加成功后在挂起切换角色时被取消，
        // 导致页面误以为未提交并删除已写入草稿的上传文件。
        settingsStore.selectAssistant(assistantId)
        val append = context.chatDraftStore().appendShare(
            id = targetId,
            text = text,
            attachments = attachments,
        )
        return ShareCommitResult(
            conversationId = targetId,
            append = append,
            isNewConversation = conversationId == null,
        )
    }

    private suspend fun resolvePendingNewConversation(assistantId: Uuid): Uuid {
        repeat(3) {
            val id = context.chatDraftStore().getOrCreatePendingNewConversation(assistantId)
            if (!conversationRepository.existsConversationById(id)) {
                return id
            }
            context.chatDraftStore().clear(id)
        }
        error("Unable to allocate a new conversation draft")
    }
}
