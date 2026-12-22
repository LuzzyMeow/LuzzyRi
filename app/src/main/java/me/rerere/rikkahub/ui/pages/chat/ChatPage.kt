package me.rerere.rikkahub.ui.pages.chat

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.currentWindowDpSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.ai.uiscript.activeUiScriptsOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.toast.ToastType
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.LeftToRightListBullet
import me.rerere.hugeicons.stroke.Menu03
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.hugeicons.stroke.Share04
import me.rerere.hugeicons.stroke.UserGroup
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getSelectedASRProvider
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.ChatFileCopy
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.getStoredAssistantOf
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.service.BackgroundShellStatus
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.SessionActivity
import me.rerere.rikkahub.ui.components.ai.BackgroundTasksSheet
import me.rerere.rikkahub.ui.components.ai.ChatAttachmentPickerActions
import me.rerere.rikkahub.ui.components.ai.ChatInput
import me.rerere.rikkahub.ui.components.ai.ChatTopBarCapsule
import me.rerere.rikkahub.ui.components.ai.FilesPicker
import me.rerere.rikkahub.ui.components.ai.completion.WorkspaceCompletionProvider
import me.rerere.rikkahub.ui.components.ai.rememberChatAttachmentPickerActions
import me.rerere.rikkahub.ui.components.richtext.LocalChatBackgroundColor
import me.rerere.rikkahub.ui.components.richtext.rememberChatBackgroundColor
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.hooks.EditStateContent
import me.rerere.rikkahub.ui.hooks.useEditState
import me.rerere.rikkahub.utils.base64Decode
import me.rerere.rikkahub.utils.chatAttachmentPart
import me.rerere.rikkahub.utils.navigateToChatPage
import java.io.File
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import me.rerere.rikkahub.data.subagents.MessageChannel
import me.rerere.rikkahub.data.subagents.SUB_AGENT_LEAD_RUN_ID
import me.rerere.rikkahub.data.subagents.SendAgentMessageRequest
import me.rerere.rikkahub.data.subagents.SubAgentCoordinator
import me.rerere.rikkahub.data.subagents.TaskCreateRequest
import me.rerere.rikkahub.data.subagents.TaskUpdateRequest
import me.rerere.rikkahub.ui.components.subagent.SubAgentTeamPanel
import me.rerere.rikkahub.ui.components.subagent.SubAgentTeamSummaryBar
import me.rerere.rikkahub.ui.pages.group.GroupChatSummaryBar
import me.rerere.rikkahub.ui.pages.group.GroupChatConversationLauncher
import me.rerere.rikkahub.ui.pages.group.GroupModelPickerSheet
import me.rerere.rikkahub.ui.pages.group.NewChatDestination
import me.rerere.rikkahub.ui.pages.group.buildGroupSummary
import me.rerere.rikkahub.ui.pages.group.newChatDestinationFor
import me.rerere.rikkahub.data.groups.GroupChatLiveState
import me.rerere.rikkahub.data.groups.GroupRunStatus
import me.rerere.rikkahub.data.groups.groupEffectiveUiScripts
import me.rerere.rikkahub.data.groups.groupMembersHaveChatModels
import me.rerere.rikkahub.data.groups.GroupMemberRoute
import me.rerere.rikkahub.data.groups.groupMemberModel
import me.rerere.rikkahub.data.groups.groupMembers
import me.rerere.rikkahub.data.groups.groupMemberRoutes
import me.rerere.rikkahub.data.ai.compaction.CompactionProfiles
import me.rerere.rikkahub.data.ai.tools.AgentWorkState
import me.rerere.rikkahub.data.ai.tools.AgentWorkStore
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.uuid.Uuid

private const val INITIAL_VISIBLE_MESSAGES = 50
private const val OLDER_MESSAGE_PAGE = 30

@Composable
fun ChatPage(
    id: Uuid,
    text: String?,
    files: List<Uri>,
    nodeId: Uuid? = null,
    fileNames: List<String> = emptyList(),
    fileMimes: List<String> = emptyList(),
) {
    val vm: ChatVM = koinViewModel(
        parameters = {
            parametersOf(id.toString())
        }
    )
    val filesManager: FilesManager = koinInject()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val toaster = LocalToaster.current

    val setting by vm.settings.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val conversationLoaded by vm.conversationLoaded.collectAsStateWithLifecycle()
    val loadingJob by vm.conversationJob.collectAsStateWithLifecycle()
    val processingStatus by vm.processingStatus.collectAsStateWithLifecycle()
    val currentChatModel by vm.currentChatModel.collectAsStateWithLifecycle()
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val groupMembersHaveModels = !assistant.isGroup || setting.groupMembersHaveChatModels(assistant)
    val missingGroupModelsMessage = stringResource(R.string.luzzyri_v250_group_models_missing)
    val errors by vm.errors.collectAsStateWithLifecycle()
    val memoryEntries by vm.memoryEntries.collectAsStateWithLifecycle()
    var showFirstUserSetup by rememberSaveable { mutableStateOf(false) }
    var showGroupModelPicker by rememberSaveable { mutableStateOf(false) }

    if (showGroupModelPicker && assistant.isGroup) {
        GroupModelPickerSheet(
            group = assistant,
            settings = setting,
            onRouteUpdate = { route -> vm.setGroupMemberRoute(assistant.id, route) },
            onDismiss = { showGroupModelPicker = false },
        )
    }

    LaunchedEffect(setting.init, conversationLoaded) {
        if (setting.init || !conversationLoaded) {
            return@LaunchedEffect
        }
        if (!setting.displaySetting.userSetupShown) {
            showFirstUserSetup = true
            vm.updateSettings { current ->
                current.copy(
                    displaySetting = current.displaySetting.copy(userSetupShown = true)
                )
            }
        }
    }

    // 新会话发出第一条消息前，跟随抽屉当前选中的文件夹（#2133）
    val drawerVm: ChatDrawerVM = koinViewModel(viewModelStoreOwner = LocalContext.current as ComponentActivity)
    val selectedFolderId by drawerVm.selectedFolderId.collectAsStateWithLifecycle()
    LaunchedEffect(selectedFolderId) {
        vm.updateDraftFolder(selectedFolderId)
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    // Handle back press when drawer is open
    BackHandler(enabled = drawerState.isOpen) {
        scope.launch {
            drawerState.close()
        }
    }

    // Clear input focus so popup transitions cannot reopen the keyboard.
    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) {
            focusManager.clearFocus(force = true)
            softwareKeyboardController?.hide()
        }
    }

    val windowAdaptiveInfo = currentWindowDpSize()
    val isBigScreen =
        windowAdaptiveInfo.width > windowAdaptiveInfo.height && windowAdaptiveInfo.width >= 1100.dp

    // 进入大屏（永久抽屉）模式时重置抽屉状态为关闭，
    // 避免从横屏旋转回竖屏后，模态抽屉残留为打开状态且无法关闭（#1304）
    LaunchedEffect(isBigScreen) {
        if (isBigScreen && drawerState.isOpen) {
            drawerState.close()
        }
    }

    val startVoiceMode = rememberVoiceModeStarter(vm, setting)

    val inputState = vm.inputState
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        vm.flushDraft()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.syncDraftFromStore()
    }

    // 初始化输入状态（处理传入的 files 和 text 参数）
    var consumedInitialUris by rememberSaveable(id.toString()) { mutableStateOf(emptyList<String>()) }
    val latestFiles by rememberUpdatedState(files)
    val latestText by rememberUpdatedState(text)
    val latestFileNames by rememberUpdatedState(fileNames)
    val latestFileMimes by rememberUpdatedState(fileMimes)
    LaunchedEffect(id) {
        snapshotFlow {
            InitialChatFiles(
                files = latestFiles,
                text = latestText,
                names = latestFileNames,
                mimes = latestFileMimes,
            )
        }.collect { request ->
            val requestedFiles = request.files
            val requestedText = request.text
            val isInitialContent = vm.consumeInitialContent()
            if (isInitialContent) requestedText?.base64Decode()?.let { decodedText ->
                if (decodedText.isNotEmpty()) {
                    inputState.setMessageText(decodedText)
                }
            }
            val newFiles = requestedFiles.mapIndexedNotNull { index, uri ->
                if (uri.toString() in consumedInitialUris) null else index to uri
            }
            if (newFiles.isEmpty()) return@collect

            val copies = withContext(Dispatchers.IO) {
                val alreadyUploaded = mutableListOf<ChatFileCopy>()
                val pending = mutableListOf<Uri>()
                val uploadRoot = runCatching { filesManager.uploadDirectory().canonicalPath }.getOrNull()
                newFiles.forEach { (index, uri) ->
                    val path = uri.path
                    val file = if (uri.scheme == "file" && path != null) File(path) else null
                    val name = request.names.getOrNull(index)?.takeIf { it.isNotBlank() }
                    val mime = request.mimes.getOrNull(index)?.takeIf { it.isNotBlank() }
                    val insideUpload = file != null && file.isFile && uploadRoot != null &&
                        runCatching {
                            file.canonicalPath.startsWith(uploadRoot + File.separator)
                        }.getOrDefault(false)
                    if (insideUpload && name != null && mime != null) {
                        alreadyUploaded += ChatFileCopy(
                            sourceUri = uri,
                            uri = uri,
                            fileName = name,
                            mimeType = mime,
                        )
                    } else {
                        pending += uri
                    }
                }
                alreadyUploaded + filesManager.createChatFileCopies(pending)
            }
            val parts = copies.map { copy ->
                chatAttachmentPart(
                    url = copy.uri.toString(),
                    fileName = copy.fileName,
                    mimeType = copy.mimeType,
                )
            }
            if (parts.isNotEmpty()) {
                inputState.messageContent = inputState.messageContent + parts
            }
            val copiedSourceUris = copies.mapTo(mutableSetOf()) { it.sourceUri.toString() }
            consumedInitialUris = consumedInitialUris + copiedSourceUris

            val failedUris = newFiles.map { it.second }.filterNot { it.toString() in copiedSourceUris }
            if (failedUris.isNotEmpty()) {
                val failedNames = withContext(Dispatchers.IO) {
                    failedUris.map { uri ->
                        filesManager.getFileNameFromUri(uri) ?: uri.toString()
                    }
                }
                failedNames.forEach { fileName ->
                    toaster.show(
                        context.getString(R.string.chat_input_file_read_failed, fileName),
                        type = ToastType.Error,
                    )
                }
            }
        }
    }

    val chatListState = rememberLazyListState()
    var visibleMessageStart by rememberSaveable(conversation.id.toString()) {
        mutableStateOf<Int?>(null)
    }
    var pendingWindowAnchor by remember { mutableStateOf<Triple<Int, Int, Int>?>(null) }
    val defaultVisibleStart = remember(conversation.id, conversation.messageNodes.size, nodeId) {
        val targetIndex = nodeId?.let { target ->
            conversation.messageNodes.indexOfFirst { it.id == target }
        } ?: -1
        when {
            targetIndex >= 0 -> (targetIndex - 5).coerceAtLeast(0)
            else -> (conversation.messageNodes.size - INITIAL_VISIBLE_MESSAGES).coerceAtLeast(0)
        }
    }
    val visibleMessageStartValue = visibleMessageStart
        ?.coerceIn(0, conversation.messageNodes.size.coerceAtLeast(0))
        ?: defaultVisibleStart
    val historyProjectionCache = remember { HistoryProjectionCache() }
    val historyProjection = remember(conversation, visibleMessageStartValue) {
        historyProjectionCache.update(conversation, visibleMessageStartValue)
    }
    val visibleMessageNodes = historyProjection.visibleNodes
    val visibleConversation = historyProjection.visibleConversation
    val memoryMessages = historyProjection.memoryMessages

    fun loadOlderMessages() {
        val currentStart = visibleMessageStartValue
        if (currentStart <= 0 || pendingWindowAnchor != null) return
        pendingWindowAnchor = Triple(
            currentStart,
            chatListState.firstVisibleItemIndex,
            chatListState.firstVisibleItemScrollOffset,
        )
        visibleMessageStart = (currentStart - OLDER_MESSAGE_PAGE).coerceAtLeast(0)
    }

    LaunchedEffect(visibleMessageNodes.size, pendingWindowAnchor) {
        val anchor = pendingWindowAnchor ?: return@LaunchedEffect
        val added = anchor.first - visibleMessageStartValue
        if (added > 0) {
            chatListState.scrollToItem(anchor.second + added, anchor.third)
        }
        pendingWindowAnchor = null
    }

    LaunchedEffect(conversationLoaded, conversation.messageNodes.size, nodeId) {
        if (!conversationLoaded) return@LaunchedEffect
        if (visibleMessageStart == null) {
            visibleMessageStart = defaultVisibleStart
        }
    }

    var chatListInitialized by rememberSaveable(conversation.id.toString()) { mutableStateOf(false) }
    LaunchedEffect(nodeId, conversation.id, visibleMessageNodes.size) {
        if (!chatListInitialized && visibleMessageNodes.isNotEmpty()) {
            chatListInitialized = true
            if (nodeId != null) {
                val index = visibleMessageNodes.indexOfFirst { it.id == nodeId }
                if (index >= 0) {
                    chatListState.scrollToItem(index)
                }
            } else {
                chatListState.requestScrollToItem(visibleMessageNodes.size + 10)
                if (setting.displaySetting.enableAutoScroll) {
                    repeat(10) { attempt ->
                        delay(if (attempt == 0) 150 else 350)
                        if (chatListState.isScrollInProgress) return@LaunchedEffect
                        chatListState.scrollToItem(visibleMessageNodes.size + 10)
                    }
                }
            }
        }
    }

    when {
        isBigScreen -> {
            PermanentNavigationDrawer(
                drawerContent = {
                    ChatDrawerContent(
                        navController = navController,
                        current = conversation,
                        vm = vm,
                        settings = setting
                    )
                }
            ) {
                ChatPageContent(
                    onStartVoiceMode = startVoiceMode,
                    inputState = inputState,
                    loadingJob = loadingJob,
                    conversationLoaded = conversationLoaded,
                    processingStatus = processingStatus,
                    setting = setting,
                    conversation = conversation,
                    visibleConversation = visibleConversation,
                    memoryMessages = memoryMessages,
                    hasOlderMessages = visibleMessageStartValue > 0,
                    onLoadOlderMessages = ::loadOlderMessages,
                    drawerState = drawerState,
                    navController = navController,
                    vm = vm,
                    chatListState = chatListState,
                    assistant = assistant,
                    currentChatModel = currentChatModel,
                    groupMembersHaveModels = groupMembersHaveModels,
                    missingGroupModelsMessage = missingGroupModelsMessage,
                    onOpenGroupModels = { showGroupModelPicker = true },
                    bigScreen = true,
                    memoryEntries = memoryEntries,
                    errors = errors,
                    onDismissError = { vm.dismissError(it) },
                    onClearAllErrors = { vm.clearAllErrors() },
                )
            }
        }

        else -> {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ChatDrawerContent(
                        navController = navController,
                        current = conversation,
                        vm = vm,
                        settings = setting
                    )
                }
            ) {
                ChatPageContent(
                    onStartVoiceMode = startVoiceMode,
                    inputState = inputState,
                    loadingJob = loadingJob,
                    conversationLoaded = conversationLoaded,
                    processingStatus = processingStatus,
                    setting = setting,
                    conversation = conversation,
                    visibleConversation = visibleConversation,
                    memoryMessages = memoryMessages,
                    hasOlderMessages = visibleMessageStartValue > 0,
                    onLoadOlderMessages = ::loadOlderMessages,
                    drawerState = drawerState,
                    navController = navController,
                    vm = vm,
                    chatListState = chatListState,
                    assistant = assistant,
                    currentChatModel = currentChatModel,
                    groupMembersHaveModels = groupMembersHaveModels,
                    missingGroupModelsMessage = missingGroupModelsMessage,
                    onOpenGroupModels = { showGroupModelPicker = true },
                    bigScreen = false,
                    memoryEntries = memoryEntries,
                    errors = errors,
                    onDismissError = { vm.dismissError(it) },
                    onClearAllErrors = { vm.clearAllErrors() },
                )
            }
            BackHandler(drawerState.isOpen) {
                scope.launch { drawerState.close() }
            }
        }
    }

    if (showFirstUserSetup) {
        UserSettingsDialog(
            settings = setting.displaySetting,
            firstSetup = true,
            imageInputSupported = if (assistant.isGroup) {
                null
            } else {
                currentChatModel?.inputModalities?.contains(Modality.IMAGE)
            },
            onDismiss = { showFirstUserSetup = false },
            onSave = { displaySetting ->
                vm.updateSettings {
                    it.copy(displaySetting = displaySetting.copy(userSetupShown = true))
                }
                showFirstUserSetup = false
            },
        )
    }
}

private data class InitialChatFiles(
    val files: List<Uri>,
    val text: String?,
    val names: List<String>,
    val mimes: List<String>,
)

@Composable
private fun ConversationLoadingPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // 和消息列表里的生成指示器用同一种，切换会话时不会换样式
            ContainedLoadingIndicator()
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.luzzy_chat_loading_conversation),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ChatPageContent(
    onStartVoiceMode: () -> Unit,
    inputState: ChatInputState,
    loadingJob: Job?,
    conversationLoaded: Boolean,
    processingStatus: String? = null,
    setting: Settings,
    bigScreen: Boolean,
    conversation: Conversation,
    visibleConversation: Conversation,
    memoryMessages: Map<String, UIMessage>,
    hasOlderMessages: Boolean,
    onLoadOlderMessages: () -> Unit,
    drawerState: DrawerState,
    navController: Navigator,
    vm: ChatVM,
    chatListState: LazyListState,
    assistant: Assistant,
    currentChatModel: Model?,
    groupMembersHaveModels: Boolean,
    missingGroupModelsMessage: String,
    onOpenGroupModels: () -> Unit,
    memoryEntries: List<me.rerere.rikkahub.data.model.RpMemoryEntry>,
    errors: List<ChatError>,
    onDismissError: (Uuid) -> Unit,
    onClearAllErrors: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val attachmentModels = remember(setting, assistant, currentChatModel) {
        if (assistant.isGroup) {
            setting.groupMembers(assistant).mapNotNull { member ->
                val route = assistant.groupMemberRoutes().firstOrNull { it.memberId == member.id }
                    ?: GroupMemberRoute(member.id)
                setting.groupMemberModel(route)
            }
        } else {
            listOfNotNull(currentChatModel)
        }
    }
    val attachmentInputModalities = attachmentModels
        .takeIf { it.isNotEmpty() }
        ?.flatMap { it.inputModalities }
        ?.distinct()
    val supportsNativeVideo = attachmentModels.any {
        it.findProvider(setting.providers) is ProviderSetting.Google
    }
    val workspaceRepository: WorkspaceRepository = koinInject()
    val subAgentCoordinator: SubAgentCoordinator = koinInject()
    val sessionActivity by vm.sessionActivity.collectAsStateWithLifecycle()
    val groupLive by vm.groupLiveState.collectAsStateWithLifecycle()
    val groupRun by vm.groupLatestRun.collectAsStateWithLifecycle()
    val groupSummary = remember(groupLive, groupRun, conversation.id) {
        buildGroupSummary(conversation.id.toString(), groupLive, groupRun)
    }
    val inputLoading = loadingJob != null || groupSummary.isRunning

    var previewMode by rememberSaveable { mutableStateOf(false) }
    val selectionState = rememberChatSelectionState()
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var groupConversationTarget by remember { mutableStateOf<Assistant?>(null) }
    var groupConversationAfterDelete by remember { mutableStateOf(false) }
    val hazeState = rememberHazeState()
    var showFilesSheet by remember { mutableStateOf(false) }
    val subAgentTeam by remember(conversation.id) {
        subAgentCoordinator.observeTeam(conversation.id.toString())
    }.collectAsStateWithLifecycle(initialValue = null)
    val subAgentRuns by remember(subAgentTeam?.id) {
        subAgentTeam?.id?.let { subAgentCoordinator.observeRuns(it) } ?: flowOf(emptyList())
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val subAgentMessages by remember(subAgentTeam?.id) {
        subAgentTeam?.id?.let { subAgentCoordinator.observeMessages(it) } ?: flowOf(emptyList())
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val subAgentTasks by remember(subAgentTeam?.id) {
        subAgentTeam?.id?.let { subAgentCoordinator.observeTaskViews(it) } ?: flowOf(emptyList())
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    var showSubAgentTeamPanel by rememberSaveable(conversation.id) { mutableStateOf(false) }
    val agentWorkStore: AgentWorkStore = koinInject()
    val agentWork by remember(conversation.id) {
        agentWorkStore.observe(conversation.id.toString())
    }.collectAsStateWithLifecycle(initialValue = AgentWorkState())
    var showAgentWorkSheet by rememberSaveable(conversation.id) { mutableStateOf(false) }
    val attachmentPickerActions = rememberChatAttachmentPickerActions(
        inputState = inputState,
        setting = setting,
        onAttachmentAdded = { showFilesSheet = false },
        inputModalities = attachmentInputModalities,
        supportsNativeVideo = supportsNativeVideo,
    )

    val completionProviders = remember(assistant.workspaceId, conversation.workspaceCwd, workspaceRepository) {
        assistant.workspaceId?.let { workspaceId ->
            listOf(
                WorkspaceCompletionProvider(
                    workspaceId = workspaceId.toString(),
                    repository = workspaceRepository,
                    currentCwd = conversation.workspaceCwd,
                )
            )
        }.orEmpty()
    }

    // 列表滚到标题栏下面时才显示胶囊背景，空页面或在顶部时按钮直接浮在背景上
    // 概览页有自己的列表，切过去后跟着它判断
    val previewListState = rememberLazyListState()
    val chatScrollAnchor = remember { ChatScrollAnchorState() }
    val listScrolledUnderTopBar by remember(chatListState, previewListState) {
        derivedStateOf {
            if (previewMode) previewListState.canScrollBackward else chatListState.canScrollBackward
        }
    }

    TTSAutoPlay(vm = vm, setting = setting, conversation = conversation)

    BackHandler(previewMode) {
        previewMode = false
    }

    // 稳定标识只看启用集合，脚本内容变化不改变这个 key
    val activeUiScriptIds = remember(setting.uiScripts, setting.uiScriptSettings, assistant, setting.assistants) {
        setting.groupEffectiveUiScripts(assistant).map { it.id }
    }
    val activeUiScripts = setting.uiScripts.filter { it.id in activeUiScriptIds }
    val chatBackgroundColor = rememberChatBackgroundColor(assistant)
    UiScriptRuntime(
        scripts = activeUiScripts,
        settings = setting.uiScriptSettings,
        conversation = conversation,
        onSendText = { text ->
            vm.handleMessageSend(listOf(UIMessagePart.Text(text)))
        },
        onAlert = { message -> toaster.show(message) },
    ) {
    CompositionLocalProvider(LocalChatBackgroundColor provides chatBackgroundColor) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize()
        ) {
        AssistantBackground(setting = setting, modifier = Modifier.hazeSource(hazeState))
        Crossfade(
            targetState = activeUiScripts,
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "uiScriptBackground",
        ) { scripts ->
            if (scripts.isEmpty()) {
                Box(Modifier.fillMaxSize())
            } else {
                UiScriptBackground(scripts = scripts, settings = setting.uiScriptSettings)
            }
        }
        Scaffold(
            topBar = {
                TopBar(
                    settings = setting,
                    chatModel = currentChatModel,
                    conversation = conversation,
                    conversationLoaded = conversationLoaded,
                    bigScreen = bigScreen,
                    drawerState = drawerState,
                    hazeState = hazeState,
                    showCapsuleBackground = listScrolledUnderTopBar,
                    showTeamEntry = false,
                    onOpenTeam = {},
                    onNewChat = {
                        when (val destination = newChatDestinationFor(assistant)) {
                            is NewChatDestination.LaunchGroup -> {
                                groupConversationAfterDelete = false
                                groupConversationTarget = destination.group
                            }
                            NewChatDestination.OpenPlainNewChat -> navigateToChatPage(navController)
                        }
                    },
                    onShowOverview = {
                        selectionState.selecting = false
                        previewMode = true
                    },
                    onExport = {
                        // 跟消息上的分享一样进入多选，默认全选，用户可以再挑
                        previewMode = false
                        selectionState.start(conversation.messageNodes.map { it.id })
                    },
                    onDelete = {
                        showDeleteConfirm = true
                    },
                    onUpdateTitle = {
                        vm.updateTitle(it)
                    }
                )
            },
            bottomBar = {
                val messageQueue by vm.messageQueue.collectAsStateWithLifecycle()
                val voiceState by vm.voiceSession.state.collectAsStateWithLifecycle()
                val backgroundTasks by vm.backgroundTasks.collectAsStateWithLifecycle()
                var showBackgroundTasks by remember { mutableStateOf(false) }
                if (showBackgroundTasks) {
                    BackgroundTasksSheet(
                        tasks = backgroundTasks,
                        onStop = vm::stopBackgroundTask,
                        onDismiss = { showBackgroundTasks = false },
                    )
                }
                Column {
                    AgentWorkSummaryBar(
                        state = agentWork,
                        onClick = { showAgentWorkSheet = true },
                    )
                    if (subAgentRuns.isNotEmpty() || subAgentTasks.isNotEmpty() || subAgentMessages.isNotEmpty()) {
                        SubAgentTeamSummaryBar(
                            runs = subAgentRuns,
                            tasks = subAgentTasks,
                            unreadMessages = subAgentMessages.count { message ->
                                message.senderRunId != "lead" &&
                                    message.channel != MessageChannel.COMPLETION &&
                                    message.readAt == null
                            },
                            onClick = { showSubAgentTeamPanel = true },
                        )
                    }
                    GroupChatSummaryBar(
                        state = groupSummary,
                        onCancel = { vm.stopGroupChat() },
                        onResume = { vm.resumeGroupChat() },
                    )
                    ChatInput(
                    onStartVoiceMode = onStartVoiceMode,
                    voiceState = voiceState,
                    onStopVoiceMode = vm.voiceSession::stop,
                    state = inputState,
                    messageQueue = messageQueue,
                    onRemoveQueuedMessage = vm::removeQueuedMessage,
                    onBeginEditQueuedMessage = vm::beginEditQueuedMessage,
                    onFinishEditQueuedMessage = vm::finishEditQueuedMessage,
                    onResumeMessageQueue = vm::resumeMessageQueue,
                    runningBackgroundTasks = backgroundTasks.count { it.status == BackgroundShellStatus.RUNNING },
                    onShowBackgroundTasks = { showBackgroundTasks = true },
                    loading = inputLoading,
                    settings = setting,
                    assistant = assistant,
                    chatModel = currentChatModel,
                    hazeState = hazeState,
                    completionProviders = completionProviders,
                    onCancelClick = {
                        vm.stopGeneration()
                    },
                    onSendClick = {
                        if (assistant.isGroup && !groupMembersHaveModels) {
                            toaster.show(missingGroupModelsMessage, type = ToastType.Error)
                            return@ChatInput
                        }
                        if (!assistant.isGroup && currentChatModel == null) {
                            toaster.show("请先选择模型", type = ToastType.Error)
                            return@ChatInput
                        }
                        val wasEditing = inputState.isEditing()
                        if (wasEditing) {
                            vm.handleMessageEdit(
                                parts = inputState.getContents(),
                                messageId = inputState.editingMessage!!,
                            )
                        } else {
                            chatScrollAnchor.followLatest()
                            vm.handleMessageSend(inputState.getContents())
                        }
                        inputState.clearInput()
                        if (!wasEditing) vm.clearDraftAfterSend()
                    },
                    onLongSendClick = {
                        if (assistant.isGroup && !groupMembersHaveModels) {
                            toaster.show(missingGroupModelsMessage, type = ToastType.Error)
                            return@ChatInput
                        }
                        val wasEditing = inputState.isEditing()
                        if (wasEditing) {
                            vm.handleMessageEdit(
                                parts = inputState.getContents(),
                                messageId = inputState.editingMessage!!,
                            )
                        } else {
                            chatScrollAnchor.followLatest()
                            vm.handleMessageSend(content = inputState.getContents(), answer = false)
                        }
                        inputState.clearInput()
                        if (!wasEditing) vm.clearDraftAfterSend()
                    },
                    onUpdateChatModel = vm::setChatModel,
                    onOpenGroupModels = onOpenGroupModels,
                    onUpdateAssistant = vm::updateAssistant,
                    onMoreClick = {
                        showFilesSheet = true
                    },
                )
                }
            },
            containerColor = Color.Transparent,
        ) { innerPadding ->
            val showStudio = conversationLoaded && conversation.messageNodes.isEmpty() &&
                !inputLoading && errors.isEmpty() && !previewMode
            if (showStudio) {
                ChatStudioHome(
                    navController = navController,
                    assistant = assistant,
                    workspaceRepository = workspaceRepository,
                    needsModelSetup = if (assistant.isGroup) !groupMembersHaveModels else currentChatModel == null,
                    modifier = Modifier.padding(innerPadding),
                ) {
                    if (assistant.allowConversationSystemPrompt) {
                        ConversationSystemPromptButton(
                            customSystemPrompt = conversation.customSystemPrompt,
                            onSystemPromptChange = vm::updateConversationSystemPrompt,
                        )
                    }
                }
            } else if (conversationLoaded) {
            ChatList(
                innerPadding = innerPadding,
                conversation = visibleConversation,
                state = chatListState,
                previewListState = previewListState,
                selectionState = selectionState,
                scrollAnchor = chatScrollAnchor,
                loading = inputLoading,
                compressing = sessionActivity == SessionActivity.Compressing,
                processingStatus = processingStatus,
                previewMode = previewMode,
                onPreviewModeChange = { previewMode = it },
                settings = setting,
                memoryEntries = memoryEntries,
                memoryMessages = memoryMessages,
                hasOlderMessages = hasOlderMessages,
                onLoadOlderMessages = onLoadOlderMessages,
                hazeState = hazeState,
                errors = errors,
                onDismissError = onDismissError,
                onClearAllErrors = onClearAllErrors,
                onRegenerate = {
                    chatScrollAnchor.anchorTurnOf(conversation.messageNodes, it.id)
                    vm.regenerateAtMessage(it)
                },
                onEdit = {
                    inputState.editingMessage = it.id
                    inputState.setContents(it.parts)
                },
                onForkMessage = {
                    scope.launch {
                        val fork = vm.forkMessage(message = it)
                        navigateToChatPage(navController, chatId = fork.id)
                    }
                },
                onDelete = {
                    if (inputLoading) {
                        vm.showDeleteBlockedWhileGeneratingError()
                    } else {
                        vm.deleteMessage(it)
                    }
                },
                onUpdateMessage = { newNode ->
                    vm.selectMessageNode(newNode.id, newNode.selectIndex)
                },
                onClickSuggestion = { suggestion ->
                    inputState.editingMessage = null
                    inputState.setMessageText(suggestion)
                },
                onTranslate = { message, locale ->
                    vm.translateMessage(message, locale)
                },
                onClearTranslation = { message ->
                    vm.clearTranslationField(message.id)
                },
                onJumpToMessage = { index ->
                    previewMode = false
                    scope.launch {
                        chatListState.requestScrollToItem(index)
                    }
                },
                onToolApproval = { toolCallId, approved, reason ->
                    vm.handleToolApproval(toolCallId, approved, reason)
                },
                onToolAnswer = { toolCallId, answer ->
                    vm.handleToolAnswer(toolCallId, answer)
                },
                onToggleFavorite = { node ->
                    vm.toggleMessageFavorite(node)
                },
                onConversationSystemPromptChange = { newPrompt ->
                    vm.updateConversationSystemPrompt(newPrompt)
                },
            )
            } else {
                ConversationLoadingPlaceholder(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
        }

        RikkaConfirmDialog(
            show = showDeleteConfirm,
            title = stringResource(R.string.confirm_delete),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = {
                showDeleteConfirm = false
                val deletedAssistant = assistant
                scope.launch {
                    vm.deleteConversation(conversation).join()
                    when (val destination = newChatDestinationFor(deletedAssistant)) {
                        is NewChatDestination.LaunchGroup -> {
                            groupConversationAfterDelete = true
                            groupConversationTarget = destination.group
                        }
                        NewChatDestination.OpenPlainNewChat -> navigateToChatPage(navController)
                    }
                }
            },
            onDismiss = { showDeleteConfirm = false },
            text = { Text(stringResource(R.string.chat_page_delete_conversation_confirm)) },
        )

        if (showFilesSheet) {
            ChatFilesPickerSheet(
                inputState = inputState,
                setting = setting,
                conversation = conversation,
                assistant = assistant,
                chatModel = currentChatModel,
                inputModalities = attachmentInputModalities,
                supportsNativeVideo = supportsNativeVideo,
                vm = vm,
                attachmentPickerActions = attachmentPickerActions,
                onStartVoiceMode = onStartVoiceMode,
                onDismiss = { showFilesSheet = false },
            )
        }

        if (showAgentWorkSheet) {
            AgentWorkSheet(
                state = agentWork,
                onDismiss = { showAgentWorkSheet = false },
            )
        }

        if (showSubAgentTeamPanel) {
            SubAgentTeamPanel(
                runs = subAgentRuns,
                messages = subAgentMessages,
                tasks = subAgentTasks,
                onDismiss = { showSubAgentTeamPanel = false },
                onSendMessage = { text, targetRunId ->
                    val team = subAgentCoordinator.ensureTeam(
                        conversation.id.toString(),
                        conversation.assistantId.toString(),
                    )
                    subAgentCoordinator.sendMessage(
                        SendAgentMessageRequest(
                            teamId = team.id,
                            senderRunId = SUB_AGENT_LEAD_RUN_ID,
                            targetRunId = targetRunId,
                            channel = if (targetRunId == null) {
                                MessageChannel.BROADCAST
                            } else {
                                MessageChannel.DIRECT
                            },
                            content = text,
                        )
                    )
                },
                onInterrupt = { runId ->
                    subAgentTeam?.id?.let { teamId -> subAgentCoordinator.interrupt(teamId, runId) }
                },
                onCreateTask = { subject, description, scopes ->
                    val team = subAgentCoordinator.ensureTeam(
                        conversation.id.toString(),
                        conversation.assistantId.toString(),
                    )
                    subAgentCoordinator.createTask(
                        TaskCreateRequest(
                            teamId = team.id,
                            createdByRunId = SUB_AGENT_LEAD_RUN_ID,
                            subject = subject,
                            description = description,
                            writeScopes = scopes,
                        )
                    )
                },
                onTaskAction = { view, action ->
                    if (view.task.teamId == subAgentTeam?.id) {
                        subAgentCoordinator.updateTask(
                            TaskUpdateRequest(
                                taskId = view.task.id,
                                expectedRevision = view.task.revision,
                                action = action,
                                teamId = subAgentTeam?.id,
                                actorRunId = SUB_AGENT_LEAD_RUN_ID,
                            )
                        )
                    }
                },
                onTaskEdit = { view, subject, description, scopes ->
                    if (view.task.teamId == subAgentTeam?.id) {
                        subAgentCoordinator.updateTask(
                            TaskUpdateRequest(
                                taskId = view.task.id,
                                expectedRevision = view.task.revision,
                                action = "edit",
                                teamId = subAgentTeam?.id,
                                subject = subject,
                                description = description,
                                writeScopes = scopes,
                                actorRunId = SUB_AGENT_LEAD_RUN_ID,
                            )
                        )
                    }
                },
                onTaskDependencies = { view, blockedBy ->
                    if (view.task.teamId == subAgentTeam?.id) {
                        subAgentCoordinator.updateTask(
                            TaskUpdateRequest(
                                taskId = view.task.id,
                                expectedRevision = view.task.revision,
                                action = "set_dependencies",
                                teamId = subAgentTeam?.id,
                                blockedBy = blockedBy,
                                actorRunId = SUB_AGENT_LEAD_RUN_ID,
                            )
                        )
                    }
                },
                onTaskReassign = { view, ownerRunId ->
                    if (view.task.teamId == subAgentTeam?.id && ownerRunId != null) {
                        subAgentCoordinator.updateTask(
                            TaskUpdateRequest(
                                taskId = view.task.id,
                                expectedRevision = view.task.revision,
                                action = "reassign",
                                teamId = subAgentTeam?.id,
                                ownerRunId = ownerRunId,
                                actorRunId = SUB_AGENT_LEAD_RUN_ID,
                            )
                        )
                    }
                },
                onMarkRead = {
                    subAgentTeam?.id?.let { subAgentCoordinator.markTeamMessagesRead(it) }
                },
            )
        }

        GroupChatConversationLauncher(
            group = groupConversationTarget,
            settings = setting,
            visible = groupConversationTarget != null,
            onDismiss = {
                val afterDelete = groupConversationAfterDelete
                groupConversationTarget = null
                groupConversationAfterDelete = false
                if (afterDelete) {
                    navController.clearAndNavigate(Screen.Assistant)
                }
            },
            onCreated = { conversationId ->
                groupConversationTarget = null
                groupConversationAfterDelete = false
                navigateToChatPage(navController, chatId = conversationId)
            },
        )

        }
    }
    }
}

@Composable
private fun ChatFilesPickerSheet(
    inputState: ChatInputState,
    setting: Settings,
    conversation: Conversation,
    assistant: Assistant,
    chatModel: Model?,
    inputModalities: List<Modality>?,
    supportsNativeVideo: Boolean,
    vm: ChatVM,
    attachmentPickerActions: ChatAttachmentPickerActions,
    onStartVoiceMode: () -> Unit,
    onDismiss: () -> Unit,
) {
    val voiceState by vm.voiceSession.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var showCompressDialog by remember { mutableStateOf(false) }

    fun dismissAll() {
        showCompressDialog = false
        onDismiss()
    }

    val filesSheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        sheetState = filesSheetState,
        onDismissRequest = { dismissAll() },
    ) {
        FilesPicker(
            conversation = conversation,
            state = inputState,
            assistant = assistant,
            chatModel = chatModel,
            inputModalities = inputModalities,
            supportsNativeVideo = supportsNativeVideo,
            mcpManager = vm.mcpManager,
            onCompressContext = vm::handleCompressContext,
            onUpdateAssistant = vm::updateAssistant,
            onUpdateWorkspaceCwd = vm::updateWorkspaceCwd,
            showCompressDialog = showCompressDialog,
            onShowCompressDialogChange = { showCompressDialog = it },
            onDismiss = { dismissAll() },
            onTakePic = attachmentPickerActions.onTakePicture,
            onPickImage = attachmentPickerActions.onPickImage,
            onPickVideo = attachmentPickerActions.onPickVideo,
            onPickAudio = attachmentPickerActions.onPickAudio,
            onPickFile = attachmentPickerActions.onPickFile,
            onSketch = attachmentPickerActions.onSketch,
            onStartVoiceMode = if (
                setting.getSelectedASRProvider()?.supportsServerVadVoiceMode == true &&
                voiceState.phase == VoicePhase.Off
            ) {
                {
                    dismissAll()
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    onStartVoiceMode()
                }
            } else null,
        )
    }
}

@Composable
private fun TopBar(
    settings: Settings,
    chatModel: Model?,
    conversation: Conversation,
    conversationLoaded: Boolean,
    drawerState: DrawerState,
    bigScreen: Boolean,
    hazeState: HazeState,
    showCapsuleBackground: Boolean,
    showTeamEntry: Boolean,
    onOpenTeam: () -> Unit,
    onNewChat: () -> Unit,
    onShowOverview: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onUpdateTitle: (String) -> Unit
) {
    val assistantName = settings.getStoredAssistantOf(conversation).name
        .ifBlank { stringResource(R.string.assistant_page_default_assistant) }
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val titleState = useEditState<String> {
        onUpdateTitle(it)
    }
    // WebView 消息面板不会跟随 Compose 的顶部渐隐，列表滚入顶栏下时用整条顶栏背景挡住内容，
    // 避免 AndroidView 文本与标题、按钮相互叠压。
    val topBarContainerColor by animateColorAsState(
        targetValue = if (showCapsuleBackground) MaterialTheme.colorScheme.surface else Color.Transparent,
        label = "ChatTopBarContainerColor",
    )

    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = topBarContainerColor),
        navigationIcon = {
            if (!bigScreen) {
                ChatTopBarCapsule(
                    hazeState = hazeState,
                    displaySetting = settings.displaySetting,
                    showBackground = showCapsuleBackground,
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                ) {
                    IconButton(
                        onClick = {
                            scope.launch { drawerState.open() }
                        }
                    ) {
                        Icon(HugeIcons.Menu03, stringResource(R.string.studio_sidebar_open))
                    }
                }
            }
        },
        title = {
            val editTitleWarning = stringResource(R.string.chat_page_edit_title_warning)
            Surface(
                onClick = {
                    if (conversation.messageNodes.isNotEmpty()) {
                        titleState.open(conversation.title)
                    } else {
                        toaster.show(editTitleWarning, type = ToastType.Warning)
                    }
                },
                color = Color.Transparent,
            ) {
                Column {
                    Text(
                        text = if (conversationLoaded) {
                            conversation.title.ifBlank { stringResource(R.string.chat_page_new_chat) }
                        } else {
                            stringResource(R.string.luzzy_chat_loading_conversation)
                        },
                        maxLines = 1,
                        style = MaterialTheme.typography.titleMedium,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = chatModel?.displayName?.let { "$assistantName · $it" } ?: assistantName,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        },
        actions = {
            ChatTopBarCapsule(
                hazeState = hazeState,
                displaySetting = settings.displaySetting,
                showBackground = showCapsuleBackground,
                modifier = Modifier.padding(start = 4.dp, end = 8.dp),
            ) {
                IconButton(
                    onClick = {
                        onNewChat()
                    }
                ) {
                    Icon(HugeIcons.MessageAdd01, stringResource(R.string.chat_page_new_chat))
                }
                if (showTeamEntry) {
                    IconButton(onClick = onOpenTeam) {
                        Icon(HugeIcons.UserGroup, stringResource(R.string.subagent_open_team))
                    }
                }
                ChatPageMenu(
                    enabled = conversation.messageNodes.isNotEmpty(),
                    onShowOverview = onShowOverview,
                    onExport = onExport,
                    onDelete = onDelete,
                )
            }
        },
    )
    titleState.EditStateContent { title, onUpdate ->
        AlertDialog(
            onDismissRequest = {
                titleState.dismiss()
            },
            title = {
                Text(stringResource(R.string.chat_page_edit_title))
            },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = onUpdate,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        titleState.confirm()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_save))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        titleState.dismiss()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_cancel))
                }
            }
        )
    }
}

// 顶栏右侧的会话菜单；空对话没有内容可概览、导出或删除，菜单项全部置灰
@Composable
private fun ChatPageMenu(
    enabled: Boolean,
    onShowOverview: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    @Composable
    fun MenuItem(
        text: String,
        icon: ImageVector,
        index: Int,
        count: Int,
        destructive: Boolean = false,
        enabledOverride: Boolean? = null,
        onClick: () -> Unit,
    ) {
        DropdownMenuItem(
            text = { Text(text) },
            onClick = {
                expanded = false
                onClick()
            },
            shape = MenuDefaults.itemShape(index = index, count = count).shape,
            leadingIcon = { Icon(icon, contentDescription = null) },
            enabled = enabledOverride ?: enabled,
            colors = if (destructive) {
                val errorColor = MaterialTheme.colorScheme.error
                MenuDefaults.itemColors(textColor = errorColor, leadingIconColor = errorColor)
            } else {
                MenuDefaults.itemColors()
            },
        )
    }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(HugeIcons.MoreVertical, stringResource(R.string.more_options))
        }
        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 0, count = 2)) {
                MenuItem(
                    text = stringResource(R.string.chat_page_conversation_map),
                    icon = HugeIcons.LeftToRightListBullet,
                    index = 0,
                    count = 2,
                    onClick = onShowOverview,
                )
                MenuItem(
                    text = stringResource(R.string.export_title),
                    icon = HugeIcons.Share04,
                    index = 1,
                    count = 2,
                    onClick = onExport,
                )
            }
            Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 1, count = 2)) {
                MenuItem(
                    text = stringResource(R.string.delete),
                    icon = HugeIcons.Delete01,
                    index = 0,
                    count = 1,
                    destructive = true,
                    onClick = onDelete,
                )
            }
        }
    }
}
