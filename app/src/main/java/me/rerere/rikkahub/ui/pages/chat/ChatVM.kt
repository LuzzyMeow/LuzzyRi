package me.rerere.rikkahub.ui.pages.chat

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.analytics.FirebaseAnalytics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isEmptyInputMessage
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.groups.GroupMemberRoute
import me.rerere.rikkahub.data.groups.withGroupMemberRoute
import me.rerere.rikkahub.data.files.ChatDraft
import me.rerere.rikkahub.data.files.ChatDraftAttachment
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.protectedMediaReferencedBySettings
import me.rerere.rikkahub.data.files.appendDraftText
import me.rerere.rikkahub.data.files.chatDraftStore
import me.rerere.rikkahub.data.files.clearChatDraftContent
import me.rerere.rikkahub.data.files.toChatDraftAttachment
import me.rerere.rikkahub.data.files.toMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.NodeFavoriteTarget
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.RpMemoryEntry
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.data.repository.RpMemoryRepository
import me.rerere.rikkahub.service.BackgroundShellManager
import me.rerere.rikkahub.service.BackgroundShellTask
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.service.SessionActivity
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.utils.UiState
import me.rerere.rikkahub.utils.UpdateChecker
import me.rerere.rikkahub.web.ApiException
import java.util.Locale
import kotlin.uuid.Uuid

private const val TAG = "ChatVM"

class ChatVM(
    id: String,
    private val context: Application,
    private val settingsStore: SettingsStore,
    private val chatService: ChatService,
    val updateChecker: UpdateChecker,
    private val analytics: FirebaseAnalytics,
    private val filesManager: FilesManager,
    private val favoriteRepository: FavoriteRepository,
    private val backgroundShellManager: BackgroundShellManager,
    memoryRepository: RpMemoryRepository,
) : ViewModel() {
    private val _conversationId: Uuid = Uuid.parse(id)
    val conversation: StateFlow<Conversation> = chatService.getConversationFlow(_conversationId)
    val conversationLoaded: StateFlow<Boolean> = chatService.getConversationInitializedFlow(_conversationId)
    val memoryEntries: StateFlow<List<RpMemoryEntry>> = memoryRepository
        .observeForConversation(_conversationId.toString())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 聊天输入状态 - 保存在 ViewModel 中避免 TransactionTooLargeException
    val inputState = ChatInputState()
    private var initialContentConsumed = false
    private var lastPersistedDraft = ChatDraft()
    private val draftAttachmentMetadata = mutableMapOf<String, ChatDraftAttachment>()
    private var pendingExternalDraft: ChatDraft? = null
    private var pendingExternalFullDraft: ChatDraft? = null

    val voiceSession = VoiceSessionController(viewModelScope, context::getString) {
        chatService.enqueueVoiceMessage(_conversationId, it)
    }

    // 异步任务 (从ChatService获取，响应式)
    val conversationJob: StateFlow<Job?> =
        chatService
            .getGenerationJobStateFlow(_conversationId)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val sessionActivity: StateFlow<SessionActivity?> =
        chatService
            .getActivityFlow(_conversationId)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val processingStatus: StateFlow<String?> =
        chatService
            .getProcessingStatusFlow(_conversationId)

    val conversationJobs = chatService
        .getConversationJobs()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    init {
        val storedDraft = context.chatDraftStore().read(_conversationId).normalized()
        lastPersistedDraft = storedDraft
        storedDraft.attachments.associateByTo(draftAttachmentMetadata) { it.url }
        storedDraft.text.takeIf(String::isNotBlank)?.let(inputState::setMessageText)
        if (storedDraft.attachments.isNotEmpty()) {
            inputState.messageContent = storedDraft.attachments.map { it.toMessagePart() }
        }
        observeDraft()
        // 添加对话引用
        chatService.addConversationReference(_conversationId)

        // 初始化对话
        viewModelScope.launch {
            runCatching { chatService.initializeConversation(_conversationId) }
                .onFailure { error ->
                    chatService.addError(
                        error = error,
                        conversationId = _conversationId,
                        title = context.getString(R.string.error_title_operation),
                    )
                }
        }

        // 记住对话ID, 方便下次启动恢复
        context.writeStringPreference("lastConversationId", _conversationId.toString())
    }

    override fun onCleared() {
        flushDraft()
        voiceSession.stop()
        super.onCleared()
        // 移除对话引用
        chatService.removeConversationReference(_conversationId)
    }

    fun consumeInitialContent(): Boolean {
        if (initialContentConsumed) return false
        initialContentConsumed = true
        return inputState.isEmpty() && !inputState.isEditing()
    }

    fun flushDraft() {
        // 若外部草稿已暂存而编辑态刚好退出，先把增量合并进输入框再落盘，
        // 避免 ON_STOP 用不含外部增量的旧快照覆盖草稿存储。
        if (!inputState.isEditing()) applyPendingExternalDraft()
        persistDraft(buildDraftSnapshot())
    }

    fun clearDraftAfterSend() {
        // 新会话归属还要留给 ChatService 的 newConversation 读取，
        // 等会话真正落库后再释放待发送槽位。
        context.clearChatDraftContent(_conversationId)
        lastPersistedDraft = ChatDraft()
        pendingExternalDraft = null
        pendingExternalFullDraft = null
        draftAttachmentMetadata.clear()
    }

    /**
     * 外部分享会在另一个页面直接追加草稿。返回聊天页时，当前 ViewModel
     * 可能已经存在（同一待发送会话被重复打开），需要把新增的文本和附件
     * 合并进输入框，而不是只依赖 init 时读取一次。
     */
    fun syncDraftFromStore() {
        val stored = context.chatDraftStore().read(_conversationId).normalized()
        if (stored == lastPersistedDraft) return
        if (inputState.isEditing()) {
            // 编辑旧消息时不直接改输入框，先暂存外部新增内容，退出编辑后再合并。
            val delta = externalDraftDelta(lastPersistedDraft, stored)
            pendingExternalDraft = mergeExternalDrafts(pendingExternalDraft, delta)
            pendingExternalFullDraft = stored
            lastPersistedDraft = stored
            return
        }

        val currentUrls = inputState.messageContent
            .mapNotNull { it.attachmentUrlOrNull() }
            .toSet()
        val newAttachments = stored.attachments.filterNot { it.url in currentUrls }
        if (newAttachments.isNotEmpty()) {
            inputState.messageContent =
                inputState.messageContent + newAttachments.map { it.toMessagePart() }
            newAttachments.forEach { draftAttachmentMetadata[it.url] = it }
        }

        val previousText = lastPersistedDraft.text
        if (stored.text != previousText) {
            val currentText = inputState.textContent.text.toString()
            if (currentText == previousText) {
                inputState.setMessageText(stored.text)
            } else {
                val appended = stored.text.removePrefix(previousText).removePrefix("\n")
                if (appended.isNotBlank()) inputState.appendText(appended)
            }
        }
        lastPersistedDraft = stored
    }

    private fun applyPendingExternalDraft() {
        val pending = pendingExternalDraft ?: return
        val fullDraft = pendingExternalFullDraft
        pendingExternalDraft = null
        pendingExternalFullDraft = null
        // 退出编辑且输入框为空时，恢复完整草稿（原草稿 + 外部增量），
        // 不能用增量覆盖掉编辑前已存在的草稿内容。
        if (fullDraft != null &&
            inputState.textContent.text.isBlank() &&
            inputState.messageContent.isEmpty()
        ) {
            if (fullDraft.text.isNotBlank()) inputState.setMessageText(fullDraft.text)
            if (fullDraft.attachments.isNotEmpty()) {
                inputState.messageContent = fullDraft.attachments.map { it.toMessagePart() }
                draftAttachmentMetadata.clear()
                fullDraft.attachments.forEach { draftAttachmentMetadata[it.url] = it }
            }
            persistDraft(fullDraft)
            return
        }
        val currentUrls = inputState.messageContent
            .mapNotNull { it.attachmentUrlOrNull() }
            .toSet()
        val newAttachments = pending.attachments.filterNot { it.url in currentUrls }
        if (newAttachments.isNotEmpty()) {
            inputState.messageContent =
                inputState.messageContent + newAttachments.map { it.toMessagePart() }
            newAttachments.forEach { draftAttachmentMetadata[it.url] = it }
        }
        if (pending.text.isNotBlank()) {
            if (inputState.textContent.text.isBlank()) {
                inputState.setMessageText(pending.text)
            } else {
                inputState.appendText(pending.text)
            }
        }
        persistDraft(buildDraftSnapshot())
    }

    private fun externalDraftDelta(previous: ChatDraft, stored: ChatDraft): ChatDraft {
        val previousUrls = previous.attachments.mapTo(mutableSetOf()) { it.url }
        val newAttachments = stored.attachments.filterNot { it.url in previousUrls }
        val appendedText = if (stored.text.startsWith(previous.text)) {
            stored.text.removePrefix(previous.text).removePrefix("\n")
        } else {
            ""
        }
        return ChatDraft(text = appendedText, attachments = newAttachments).normalized()
    }

    private fun mergeExternalDrafts(existing: ChatDraft?, delta: ChatDraft): ChatDraft {
        val base = existing ?: ChatDraft()
        val urls = base.attachments.mapTo(mutableSetOf()) { it.url }
        return ChatDraft(
            text = appendDraftText(base.text, delta.text),
            attachments = base.attachments + delta.attachments.filterNot { it.url in urls },
        ).normalized()
    }

    private fun buildDraftSnapshot(): ChatDraft? {
        if (inputState.isEditing()) return null
        val attachments = inputState.messageContent.mapNotNull { part ->
            val url = part.attachmentUrlOrNull() ?: return@mapNotNull null
            val existing = draftAttachmentMetadata[url]?.takeIf { it.url == url }
            part.toChatDraftAttachment(existing)
        }
        return ChatDraft(
            text = inputState.textContent.text.toString(),
            attachments = attachments,
        ).normalized()
    }

    private fun persistDraft(snapshot: ChatDraft?) {
        if (snapshot == null || snapshot == lastPersistedDraft) return
        context.chatDraftStore().write(_conversationId, snapshot)
        lastPersistedDraft = snapshot
        draftAttachmentMetadata.clear()
        snapshot.attachments.forEach { draftAttachmentMetadata[it.url] = it }
    }

    private fun UIMessagePart.attachmentUrlOrNull(): String? = when (this) {
        is UIMessagePart.Image -> url
        is UIMessagePart.Video -> url
        is UIMessagePart.Audio -> url
        is UIMessagePart.Document -> url
        else -> null
    }

    @OptIn(FlowPreview::class)
    private fun observeDraft() = viewModelScope.launch {
        launch {
            chatService.conversationDeletedFlow.collect { id ->
                if (id == _conversationId) inputState.clearInput()
            }
        }
        launch {
            snapshotFlow { inputState.isEditing() }
                .distinctUntilChanged()
                .collect { editing -> if (!editing) applyPendingExternalDraft() }
        }
        snapshotFlow { buildDraftSnapshot() }
            .distinctUntilChanged()
            .debounce(300)
            .collect(::persistDraft)
    }

    // 用户设置
    val settings: StateFlow<Settings> =
        settingsStore.settingsFlow.stateIn(viewModelScope, SharingStarted.Eagerly, Settings.dummy())

    // 流式输出时会话每个 chunk 都在变，助手和模型只取决于下面这几个字段
    private val configuredConversation = conversation.distinctUntilChanged { old, new ->
        old.assistantId == new.assistantId && old.config == new.config &&
            old.modeInjectionIds == new.modeInjectionIds && old.lorebookIds == new.lorebookIds
    }

    // 会话视角下的助手：会话开始后，模型、思考级别、搜索等以会话上固定的配置为准
    val assistant: StateFlow<Assistant> = combine(settings, configuredConversation) { settings, conversation ->
        settings.getAssistantOf(conversation)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, settings.value.getAssistantOf(conversation.value))

    // 当前模型
    val currentChatModel: StateFlow<Model?> = combine(settings, configuredConversation) { settings, conversation ->
        settings.getChatModelOf(conversation)
    }.stateIn(viewModelScope, SharingStarted.Lazily, settings.value.getChatModelOf(conversation.value))

    // 错误状态
    val errors: StateFlow<List<ChatError>> = chatService.errors

    fun dismissError(id: Uuid) = chatService.dismissError(id)

    fun clearAllErrors() = chatService.clearAllErrors()

    val messageQueue = chatService.getInboxFlow(_conversationId)
    val groupLiveState = chatService.groupLiveState()
    val groupLatestRun = chatService.observeGroupRun(_conversationId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun stopGroupChat() = chatService.stopGroupChat(_conversationId)
    fun resumeGroupChat() = chatService.resumeGroupChat(_conversationId)

    fun removeQueuedMessage(id: Uuid) = chatService.removeInboxItem(_conversationId, id)

    fun beginEditQueuedMessage(id: Uuid) = chatService.beginEditQueuedMessage(_conversationId, id)

    fun finishEditQueuedMessage(id: Uuid, parts: List<UIMessagePart>?) =
        chatService.finishEditQueuedMessage(_conversationId, id, parts)

    fun resumeMessageQueue() = chatService.resumeInbox(_conversationId)

    // 这个会话启动的后台命令，按启动时间排序
    val backgroundTasks: StateFlow<List<BackgroundShellTask>> = backgroundShellManager.tasks
        .map { tasks -> tasks.values.filter { it.conversationId == _conversationId }.sortedBy { it.startedAt } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun stopBackgroundTask(id: String) = backgroundShellManager.stop(id)

    // 生成完成
    val generationDoneFlow: SharedFlow<Uuid> = chatService.generationDoneFlow

    // MCP管理器
    val mcpManager = chatService.mcpManager

    // 更新设置
    fun updateSettings(fn: (Settings) -> Settings): Job {
        return viewModelScope.launch {
            var oldSettings: Settings? = null
            var newSettings: Settings? = null
            settingsStore.update { old ->
                fn(old).also { new ->
                    oldSettings = old
                    newSettings = new
                }
            }
            // 检查用户头像是否有变化，如果有则删除旧头像
            checkUserAvatarDelete(oldSettings ?: return@launch, newSettings ?: return@launch)
        }
    }

    // 检查用户头像删除
    private fun checkUserAvatarDelete(oldSettings: Settings, newSettings: Settings) {
        val oldAvatar = oldSettings.displaySetting.userAvatar
        val newAvatar = newSettings.displaySetting.userAvatar

        if (oldAvatar is Avatar.Image && oldAvatar != newAvatar) {
            if (filesManager.isProtectedMediaUrl(oldAvatar.url)) {
                if (oldAvatar.url !in protectedMediaReferencedBySettings(newSettings)) {
                    filesManager.deleteProtectedMedia(oldAvatar.url)
                }
            } else {
                filesManager.deleteChatFiles(listOf(oldAvatar.url.toUri()))
            }
        }
    }

    // 聊天页对助手的修改：新会话直接改助手，会话开始后只改当前会话
    fun updateAssistant(assistant: Assistant) {
        viewModelScope.launch {
            chatService.updateChatAssistant(_conversationId) { assistant }
        }
    }

    // 新会话开始前归入抽屉里选中的文件夹
    suspend fun updateDraftFolder(folderId: Uuid?) {
        chatService.updateDraftConversationFolder(_conversationId, folderId)
    }

    // 设置聊天模型
    fun setChatModel(model: Model) {
        viewModelScope.launch {
            chatService.updateChatAssistant(_conversationId) { it.copy(chatModelId = model.id) }
        }
    }

    fun setGroupMemberRoute(groupId: Uuid, route: GroupMemberRoute) {
        updateSettings { current ->
            current.copy(
                assistants = current.assistants.map { assistant ->
                    if (assistant.id == groupId && assistant.isGroup) {
                        assistant.withGroupMemberRoute(route)
                    } else {
                        assistant
                    }
                },
            )
        }
    }

    // Update checker
    val updateState = settingsStore.settingsFlow
        .map { settings ->
            !BuildConfig.IS_PLAY_STORE &&
                !settings.init &&
                settings.displaySetting.updateCheckDisabledUntilEpochMillis <= System.currentTimeMillis()
        }
        .distinctUntilChanged()
        .flatMapLatest { enabled ->
            if (enabled) updateChecker.updateState else flowOf(UiState.Loading)
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000),
            UiState.Loading,
        )

    /**
     * 处理消息发送
     *
     * @param content 消息内容
     * @param answer 是否触发消息生成，如果为false，则仅添加消息到消息列表中
     */
    fun handleMessageSend(content: List<UIMessagePart>,answer: Boolean = true) {
        if (content.isEmptyInputMessage() && !answer) return
        analytics.logEvent("ai_send_message", null)

        chatService.sendMessage(_conversationId, content, answer)
    }

    fun handleMessageEdit(parts: List<UIMessagePart>, messageId: Uuid) {
        if (parts.isEmptyInputMessage()) return
        analytics.logEvent("ai_edit_message", null)

        viewModelScope.launch {
            chatService.editMessage(_conversationId, messageId, parts)
        }
    }

    fun handleCompressContext(additionalPrompt: String, keepRecentMessages: Int) {
        viewModelScope.launch {
            chatService.compressConversation(_conversationId, additionalPrompt, keepRecentMessages).onFailure {
                chatService.addError(
                    it,
                    _conversationId,
                    title = context.getString(R.string.error_title_compress_conversation)
                )
            }
        }
    }

    suspend fun forkMessage(message: UIMessage): Conversation {
        return chatService.forkConversationAtMessage(_conversationId, message.id)
    }

    fun deleteMessage(message: UIMessage) {
        viewModelScope.launch {
            chatService.deleteMessage(_conversationId, message)
        }
    }

    fun showDeleteBlockedWhileGeneratingError() {
        chatService.addError(
            error = IllegalStateException("请先停止生成再删除消息"),
            conversationId = _conversationId,
            title = context.getString(R.string.error_title_operation)
        )
    }

    fun regenerateAtMessage(message: UIMessage) {
        analytics.logEvent("ai_regenerate_at_message", null)
        chatService.regenerateAtMessage(_conversationId, message.id)
    }

    fun handleToolApproval(
        toolCallId: String,
        approved: Boolean,
        reason: String = ""
    ) {
        analytics.logEvent("ai_tool_approval", null)
        chatService.handleToolApproval(_conversationId, toolCallId, approved, reason)
    }

    fun handleToolAnswer(
        toolCallId: String,
        answer: String,
    ) {
        analytics.logEvent("ai_tool_answer", null)
        chatService.handleToolApproval(_conversationId, toolCallId, approved = true, answer = answer)
    }

    fun stopGeneration() {
        viewModelScope.launch {
            chatService.stopGeneration(_conversationId)
        }
    }

    fun updateTitle(title: String) {
        viewModelScope.launch {
            chatService.updateTitle(_conversationId, title)
        }
    }

    fun deleteConversation(conversation: Conversation): Job =
        viewModelScope.launch {
            try {
                chatService.deleteConversation(conversation.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "deleteConversation failed: ${conversation.id}", e)
                chatService.addError(
                    error = e,
                    conversationId = conversation.id,
                    title = context.getString(R.string.error_title_operation),
                )
            }
        }

    fun updatePinnedStatus(conversation: Conversation) {
        viewModelScope.launch {
            chatService.toggleConversationPinned(conversation.id)
        }
    }

    fun moveConversationToAssistant(conversation: Conversation, targetAssistantId: Uuid) {
        viewModelScope.launch {
            chatService.moveConversationToAssistant(conversation.id, targetAssistantId)
            if (conversation.id == _conversationId) {
                settingsStore.selectAssistant(targetAssistantId)
            }
        }
    }

    fun translateMessage(message: UIMessage, targetLanguage: Locale) {
        chatService.translateMessage(_conversationId, message, targetLanguage)
    }

    fun generateTitle(conversation: Conversation, force: Boolean = false) {
        viewModelScope.launch {
            chatService.generateTitle(conversation.id, force)
        }
    }

    fun clearTranslationField(messageId: Uuid) {
        viewModelScope.launch {
            chatService.clearTranslationField(_conversationId, messageId)
        }
    }

    fun selectMessageNode(nodeId: Uuid, selectIndex: Int) {
        viewModelScope.launch {
            try {
                chatService.selectMessageNode(_conversationId, nodeId, selectIndex)
            } catch (e: ApiException) {
                // 界面上的分支已经过时（比如刚被清理掉），切换不了就算了
                Log.w(TAG, "selectMessageNode: ${e.message}")
            }
        }
    }

    fun updateConversationSystemPrompt(systemPrompt: String?) {
        viewModelScope.launch {
            chatService.updateConversationSystemPrompt(_conversationId, systemPrompt)
        }
    }

    fun updateWorkspaceCwd(workspaceCwd: String?) {
        viewModelScope.launch {
            chatService.updateWorkspaceCwd(_conversationId, workspaceCwd)
        }
    }

    fun toggleMessageFavorite(node: MessageNode) {
        viewModelScope.launch {
            val currentlyFavorited = favoriteRepository.isNodeFavorited(_conversationId, node.id)
            if (currentlyFavorited) {
                favoriteRepository.removeNodeFavorite(_conversationId, node.id)
            } else {
                favoriteRepository.addNodeFavorite(
                    NodeFavoriteTarget(
                        conversationId = _conversationId,
                        conversationTitle = conversation.value.title,
                        nodeId = node.id,
                        node = node
                    )
                )
            }

            chatService.setNodeFavorite(_conversationId, node.id, favorite = !currentlyFavorited)
        }
    }

}
