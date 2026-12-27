package me.rerere.rikkahub.ui.pages.trpg

import me.rerere.rikkahub.ui.components.ui.ReadingMenu
import androidx.activity.compose.BackHandler
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.currentWindowDpSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Book02
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.GitFork
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.hugeicons.stroke.Refresh03
import me.rerere.hugeicons.stroke.UserCircle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.datastore.getGlobalChatModel
import me.rerere.rikkahub.data.db.entity.TrpgMemoryEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.trpg.domain.ProjectionV1
import me.rerere.rikkahub.data.trpg.domain.SaveStateV1
import me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1
import me.rerere.rikkahub.data.trpg.repository.TrpgCommittedTurnView
import me.rerere.rikkahub.data.trpg.repository.TrpgContentRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgPublicResultView
import me.rerere.rikkahub.data.trpg.repository.TrpgSaveSummary
import me.rerere.rikkahub.data.trpg.runtime.TrpgGameCoordinator
import me.rerere.rikkahub.data.trpg.runtime.TrpgGameUiState
import me.rerere.rikkahub.data.trpg.runtime.TrpgRuntimeException
import me.rerere.rikkahub.data.trpg.runtime.matchPlayerInput
import me.rerere.rikkahub.ui.components.ai.ChatInput
import me.rerere.rikkahub.ui.components.message.ChatMessage
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.hooks.ImeLazyListAutoScroller
import me.rerere.rikkahub.ui.pages.chat.AssistantBackground
import me.rerere.rikkahub.ui.pages.chat.ChatAdaptiveDrawerScaffold
import me.rerere.rikkahub.ui.pages.chat.ChatMessageListContainer
import me.rerere.rikkahub.ui.pages.chat.ChatPageTopBar
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject
import java.util.UUID
import kotlin.time.Instant
import kotlin.uuid.Uuid

private val trpgPageJson = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = false
    isLenient = false
    encodeDefaults = true
    explicitNulls = true
}

private data class TrpgChatEntry(
    val key: String,
    val node: MessageNode,
)

/**
 * TRPG 游戏页直接沿用聊天页的信息架构：同一套抽屉、背景、顶栏、消息气泡、滚动行为与 ChatInput。
 * 规则面板收进「冒险手记」底部面板，主屏只保留故事对话与可执行行动，避免另造一套仪表盘界面。
 */
@Composable
fun TrpgGamePage(saveId: String) {
    val coordinator: TrpgGameCoordinator = koinInject()
    val contentRepository: TrpgContentRepository = koinInject()
    val settingsStore: SettingsStore = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val states by coordinator.states.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val hazeState = rememberHazeState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val ui = states[saveId] ?: TrpgGameUiState(saveId = saveId)
    val inputState = remember(saveId) { ChatInputState() }

    var summary by remember(saveId) { mutableStateOf<TrpgSaveSummary?>(null) }
    var state by remember(saveId) { mutableStateOf<SaveStateV1?>(null) }
    var projection by remember(saveId) { mutableStateOf<ProjectionV1?>(null) }
    var saves by remember(saveId) { mutableStateOf<List<TrpgSaveSummary>>(emptyList()) }
    var memories by remember(saveId) { mutableStateOf<List<TrpgMemoryEntity>>(emptyList()) }
    var memoryNote by remember(saveId) { mutableStateOf("") }
    var selectedTab by remember(saveId) { mutableStateOf(TrpgPanelTab.OVERVIEW) }
    val context = LocalContext.current
    val modelPrefs = remember { context.applicationContext.getSharedPreferences("trpg_game_ui", Context.MODE_PRIVATE) }
    var selectedModelId by remember(saveId) { mutableStateOf(modelPrefs.getString("model_$saveId", null)) }
    var showAdventureSheet by remember(saveId) { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmClearMemory by remember { mutableStateOf(false) }
    var scrollTick by remember { mutableIntStateOf(0) }
    var submitting by remember(saveId) { mutableStateOf(false) }
    var submitJob by remember(saveId) { mutableStateOf<Job?>(null) }

    val windowAdaptiveInfo = currentWindowDpSize()
    val isBigScreen = windowAdaptiveInfo.width > windowAdaptiveInfo.height && windowAdaptiveInfo.width >= 1100.dp
    val clearMemoryDone = stringResource(R.string.trpg_clear_memory_done)
    val freeActionUnsupported = stringResource(R.string.trpg_free_action_unsupported)

    LaunchedEffect(saveId) {
        coordinator.refresh(saveId)
        coordinator.resumeOrRecover(saveId)
        runCatching {
            saves = contentRepository.listSaves()
            memories = contentRepository.getMemory(saveId)
        }
    }
    LaunchedEffect(ui.save) {
        val loaded = ui.save
        summary = loaded
        if (loaded != null) {
            state = runCatching {
                trpgPageJson.decodeFromString(SaveStateV1.serializer(), loaded.save.stateJson)
            }.getOrNull()
            projection = runCatching {
                trpgPageJson.decodeFromString(ProjectionV1.serializer(), loaded.save.activeProjectionJson)
            }.getOrNull()
            runCatching { saves = contentRepository.listSaves() }
        }
    }
    LaunchedEffect(showAdventureSheet, selectedTab) {
        if (showAdventureSheet && selectedTab == TrpgPanelTab.MEMORY) {
            runCatching { memories = contentRepository.getMemory(saveId) }
        }
    }
    LaunchedEffect(isBigScreen) {
        if (isBigScreen && drawerState.isOpen) drawerState.close()
    }
    BackHandler(enabled = !isBigScreen && drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    val currentAssistant = remember(settings.assistants, settings.assistantId) {
        settings.getCurrentAssistant()
    }
    val composerAssistant = remember(currentAssistant) {
        currentAssistant.copy(
            isGroup = false,
            quickMessageIds = emptySet(),
        )
    }
    val selectedModel = remember(selectedModelId, settings.providers) {
        selectedModelId
            ?.let { raw -> runCatching { Uuid.parse(raw) }.getOrNull() }
            ?.let { id -> settings.findModelById(id) }
    }
    val chatModel = selectedModel ?: remember(settings.providers, settings.chatModelId) {
        settings.getGlobalChatModel()
    }
    val effectiveSelectedModelId = if (selectedModel != null) selectedModelId else null
    val narratorAssistant = remember(summary?.storyTitle) {
        Assistant(
            name = summary?.storyTitle?.takeIf { it.isNotBlank() }
                ?: "旁白",
            avatar = Avatar.Dummy,
            useAssistantAvatar = true,
        )
    }

    val opening = summary?.definition?.opening
    val chatEntries = remember(
        saveId,
        opening,
        summary?.definition?.storyCardId,
        summary?.save?.createdAt,
        summary?.save?.forkFromSeq,
        ui.turns,
        ui.generating,
        ui.pendingActionLabel,
        state?.terminal?.endingId,
    ) {
        buildTrpgChatEntries(
            saveId = saveId,
            opening = opening,
            openingAt = summary?.save?.createdAt ?: System.currentTimeMillis(),
            turns = ui.turns,
            generating = ui.generating,
            pendingActionLabel = ui.pendingActionLabel,
            endingId = state?.terminal?.endingId,
            story = summary?.definition,
            forkFromSeq = summary?.save?.forkFromSeq,
        )
    }
    val listScrolledUnderTopBar by remember(listState) {
        derivedStateOf { listState.canScrollBackward }
    }

    var lastScrolledCount by remember(saveId) { mutableIntStateOf(-1) }
    LaunchedEffect(chatEntries.size, ui.generating, scrollTick) {
        if (chatEntries.isEmpty() && !ui.generating) return@LaunchedEffect
        if (lastScrolledCount == chatEntries.size && !ui.generating && scrollTick == 0) return@LaunchedEffect
        lastScrolledCount = chatEntries.size
        delay(80)
        val target = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
        runCatching { listState.animateScrollToItem(target) }
    }

    fun refreshSave() {
        scope.launch {
            coordinator.refresh(saveId)
            coordinator.resumeOrRecover(saveId)
        }
    }

    fun continueTurn() {
        if (submitting || ui.generating || ui.activeTurnId == null) return
        submitting = true
        submitJob = scope.launch {
            try {
                try {
                    coordinator.continueActiveTurn(
                        saveId = saveId,
                        settings = settings,
                        selectedModelId = effectiveSelectedModelId,
                    )
                    scrollTick += 1
                } catch (e: CancellationException) {
                    throw e
                } catch (throwable: Throwable) {
                    val message = (throwable as? TrpgRuntimeException)?.code
                        ?: throwable.message
                        ?: "RUNTIME_ERROR"
                    toaster.show(message, type = ToastType.Error)
                }
            } finally {
                submitting = false
            }
        }
    }

    fun discardActiveTurn() {
        if (submitting || ui.generating) return
        submitting = true
        scope.launch {
            try {
                try {
                    coordinator.cancelTurn(saveId)
                    submitJob?.cancel()
                    submitJob = null
                } catch (e: CancellationException) {
                    throw e
                } catch (throwable: Throwable) {
                    toaster.show(
                        (throwable as? TrpgRuntimeException)?.code ?: throwable.message ?: "CANCEL_FAILED",
                        type = ToastType.Error,
                    )
                }
            } finally {
                submitting = false
            }
        }
    }

    fun loadOlderTurns() {
        scope.launch {
            runCatching { coordinator.loadOlderTurns(saveId) }
        }
    }

    fun submitOption(optionId: String, customText: String? = null, restoreTextOnFailure: String? = null) {
        if (submitting || ui.generating || ui.isTerminal || ui.activeTurnId != null) return
        submitting = true
        submitJob = scope.launch {
            try {
                try {
                    coordinator.submitChoice(
                        saveId = saveId,
                        optionId = optionId,
                        settings = settings,
                        selectedModelId = effectiveSelectedModelId,
                        customText = customText,
                    )
                    scrollTick += 1
                } catch (e: CancellationException) {
                    throw e
                } catch (throwable: Throwable) {
                    if (restoreTextOnFailure != null && inputState.isEmpty()) {
                        inputState.setMessageText(restoreTextOnFailure)
                    }
                    val message = (throwable as? TrpgRuntimeException)?.code
                        ?: throwable.message
                        ?: "RUNTIME_ERROR"
                    toaster.show(message, type = ToastType.Error)
                }
            } finally {
                submitting = false
            }
        }
    }

    fun submitCustomInput() {
        if (submitting || ui.options.isEmpty() || ui.generating || ui.isTerminal || ui.activeTurnId != null) return
        val text = inputState.getContents()
            .filterIsInstance<UIMessagePart.Text>()
            .joinToString("\n") { it.text }
            .trim()
        if (text.isBlank()) return
        val matched = ui.options.matchPlayerInput(text)
        if (matched == null) {
            toaster.show(
                freeActionUnsupported,
                type = ToastType.Warning,
            )
            return
        }
        inputState.clearInput()
        submitOption(
            optionId = matched.optionId,
            customText = text,
            restoreTextOnFailure = text,
        )
    }

    val drawerContent: @Composable () -> Unit = {
        TrpgGameDrawerContent(
            currentSaveId = saveId,
            saves = saves,
            settings = settings,
            onSelectSave = { nextId ->
                scope.launch { drawerState.close() }
                if (nextId != saveId) navController.navigate(Screen.TrpgGame(nextId))
            },
            onNewSave = {
                scope.launch { drawerState.close() }
                navController.navigate(Screen.TrpgNewSave)
            },
            onHome = {
                scope.launch { drawerState.close() }
                navController.navigate(Screen.TrpgHome) { popUpTo(Screen.TrpgHome) { inclusive = true } }
            },
            onStories = {
                scope.launch { drawerState.close() }
                navController.navigate(Screen.TrpgStories)
            },
            onPcs = {
                scope.launch { drawerState.close() }
                navController.navigate(Screen.TrpgPcs)
            },
        )
    }

    ChatAdaptiveDrawerScaffold(
        display = settings.displaySetting,
        hazeState = hazeState,
        bigScreen = isBigScreen,
        drawerState = drawerState,
        drawerContent = drawerContent,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize(),
        ) {
            AssistantBackground(setting = settings, modifier = Modifier.fillMaxSize().hazeSource(hazeState))
            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    ChatPageTopBar(
                        settings = settings,
                        hazeState = hazeState,
                        showCapsuleBackground = listScrolledUnderTopBar,
                        bigScreen = isBigScreen,
                        drawerState = drawerState,
                        title = summary?.storyTitle ?: stringResource(R.string.trpg_title),
                        subtitle = state?.let { currentState ->
                            listOfNotNull(
                                summary?.pcName?.takeIf { it.isNotBlank() },
                                stringResource(R.string.trpg_game_turn_meta, currentState.playNo),
                            ).joinToString(" · ")
                        } ?: stringResource(R.string.trpg_loading),
                        onTitleClick = { if (state != null) showAdventureSheet = true },
                        actions = {
                            IconButton(
                                onClick = { showAdventureSheet = true },
                                enabled = state != null,
                            ) {
                                Icon(
                                    imageVector = HugeIcons.Book02,
                                    contentDescription = stringResource(R.string.trpg_adventure_sheet),
                                )
                            }
                            Box {
                                IconButton(onClick = { showMenu = true }) {
                                    Icon(
                                        imageVector = HugeIcons.MoreVertical,
                                        contentDescription = stringResource(R.string.trpg_more),
                                    )
                                }
                                ReadingMenu(
                                    expanded = showMenu,
                                    onDismissRequest = { showMenu = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.trpg_refresh)) },
                                        leadingIcon = { Icon(HugeIcons.Refresh03, contentDescription = null) },
                                        onClick = {
                                            showMenu = false
                                            refreshSave()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.trpg_fork_save)) },
                                        leadingIcon = { Icon(HugeIcons.GitFork, contentDescription = null) },
                                        enabled = !ui.generating && !ui.isTerminal && ui.activeTurnId == null,
                                        onClick = {
                                            showMenu = false
                                            scope.launch {
                                                runCatching { coordinator.forkSave(saveId) }
                                                    .onSuccess { newId ->
                                                        saves = contentRepository.listSaves()
                                                        navController.navigate(Screen.TrpgGame(newId))
                                                    }
                                                    .onFailure {
                                                        toaster.show(
                                                            (it as? TrpgRuntimeException)?.code ?: it.message ?: "FORK_FAILED",
                                                            type = ToastType.Error,
                                                        )
                                                    }
                                            }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.trpg_clear_memory)) },
                                        leadingIcon = { Icon(HugeIcons.Cancel01, contentDescription = null) },
                                        onClick = {
                                            showMenu = false
                                            confirmClearMemory = true
                                        },
                                    )
                                    summary?.save?.pcId?.let { pcId ->
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.trpg_open_pc)) },
                                            leadingIcon = { Icon(HugeIcons.UserCircle, contentDescription = null) },
                                            onClick = {
                                                showMenu = false
                                                navController.navigate(Screen.TrpgPc(pcId))
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.trpg_delete_save)) },
                                        leadingIcon = { Icon(HugeIcons.Delete01, contentDescription = null) },
                                        onClick = {
                                            showMenu = false
                                            confirmDelete = true
                                        },
                                    )
                                }
                            }
                        },
                    )
                },
                bottomBar = {
                    if (state != null) {
                        ChatInput(
                            state = inputState,
                            loading = ui.generating,
                            settings = settings,
                            assistant = composerAssistant,
                            chatModel = chatModel,
                            hazeState = hazeState,
                            onUpdateChatModel = { model ->
                                selectedModelId = model.id.toString()
                                modelPrefs.edit().putString("model_$saveId", selectedModelId).apply()
                            },
                            onUpdateAssistant = {},
                            onMoreClick = { showAdventureSheet = true },
                            onCancelClick = {
                                scope.launch {
                                    runCatching { coordinator.cancelTurn(saveId) }
                                    submitJob?.cancel()
                                    submitJob = null
                                    delay(150)
                                    runCatching { coordinator.cancelTurn(saveId) }
                                }
                            },
                            onSendClick = { submitCustomInput() },
                            onLongSendClick = { submitCustomInput() },
                            enabled = !ui.generating && !ui.isTerminal && ui.activeTurnId == null,
                            placeholder = if (ui.isTerminal) {
                                stringResource(R.string.trpg_ending_placeholder)
                            } else {
                                stringResource(R.string.trpg_custom_action_hint)
                            },
                            leadingContent = {
                                if (!ui.generating && !ui.isTerminal && ui.activeTurnId == null) {
                                    TrpgChoiceStrip(
                                        options = ui.options,
                                        enabled = true,
                                        onChoose = { optionId -> submitOption(optionId) },
                                    )
                                }
                            },
                            moreIcon = HugeIcons.Book02,
                            moreContentDescription = stringResource(R.string.trpg_adventure_sheet),
                            showQuickMessages = false,
                            showReasoningButton = false,
                        )
                    }
                },
            ) { innerPadding ->
                val currentState = state
                if (currentState == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (ui.errorCode != null) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.trpg_error_title),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = ui.errorCode ?: "",
                                    color = MaterialTheme.colorScheme.error,
                                )
                                TextButton(onClick = ::refreshSave) {
                                    Text(stringResource(R.string.trpg_retry))
                                }
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ContainedLoadingIndicator()
                                Text(
                                    text = stringResource(R.string.trpg_loading),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                    return@Scaffold
                }

                ImeLazyListAutoScroller(lazyListState = listState)
                val lastEntryIndex = chatEntries.lastIndex
                ChatMessageListContainer(
                    settings = settings,
                    innerPadding = innerPadding,
                    listState = listState,
                    hazeState = hazeState,
                ) {
                    if (ui.hasOlderTurns) {
                        item(key = "load-older", contentType = "load-older") {
                            TextButton(onClick = ::loadOlderTurns, enabled = !ui.loadingOlderTurns) {
                                Text(stringResource(R.string.trpg_load_older_turns))
                            }
                        }
                    }
                    itemsIndexed(
                        items = chatEntries,
                        key = { _, entry -> entry.key },
                        contentType = { _, entry ->
                            val message = entry.node.currentMessage
                            if (message.role == MessageRole.USER && message.isNoticeOnly) "notice" else message.role.name
                        },
                    ) { index, entry ->
                        ChatMessage(
                            node = entry.node,
                            model = null,
                            assistant = if (entry.node.currentMessage.role == MessageRole.ASSISTANT) {
                                narratorAssistant
                            } else {
                                null
                            },
                            loading = false,
                            lastMessage = index == lastEntryIndex && !ui.generating,
                            onFork = {},
                            onRegenerate = {},
                            onEdit = {},
                            onShare = {},
                            onDelete = {},
                            onUpdate = {},
                            allowRegenerate = false,
                            allowEdit = false,
                            allowFork = false,
                            allowShare = false,
                            allowDelete = false,
                        )
                    }
                    if (ui.generating) {
                        item(key = "generating", contentType = "loading") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            ) {
                                ContainedLoadingIndicator(modifier = Modifier.size(28.dp))
                                Text(
                                    text = stringResource(R.string.trpg_generating),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (ui.activeTurnId != null && !ui.generating) {
                        item(key = "active-turn", contentType = "active-turn") {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.trpg_active_turn_title),
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        Text(
                                            text = stringResource(
                                                R.string.trpg_active_turn_phase,
                                                (ui.activeTurnPhase ?: ui.activeTurnId.take(8)).let(::turnPhaseDisplayName),
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    TextButton(onClick = ::continueTurn) {
                                        Text(stringResource(R.string.trpg_continue_turn))
                                    }
                                    TextButton(onClick = ::discardActiveTurn) {
                                        Text(stringResource(R.string.trpg_discard_turn))
                                    }
                                }
                            }
                        }
                    }
                    if (ui.errorCode != null) {
                        item(key = "error", contentType = "error") {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.trpg_error_title),
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        Text(
                                            text = ui.errorCode,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    TextButton(
                                        onClick = if (ui.activeTurnId != null) ::continueTurn else ::refreshSave,
                                    ) {
                                        Text(stringResource(R.string.trpg_retry))
                                    }
                                }
                            }
                        }
                    }
                    item(key = "bottom-space", contentType = "spacer") {
                        Spacer(Modifier.fillMaxWidth().height(5.dp))
                    }
                }
            }
        }
    }

    if (showAdventureSheet) {
        state?.let { currentState ->
            TrpgAdventureSheet(
                summary = summary,
                state = currentState,
                projection = projection,
                story = summary?.definition,
                turns = ui.turns,
                hasEarlier = ui.hasOlderTurns,
                loadingEarlier = ui.loadingOlderTurns,
                onLoadEarlier = ::loadOlderTurns,
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
                memories = memories,
                memoryNote = memoryNote,
                onMemoryNoteChange = { memoryNote = it },
                onAddMemory = {
                    val text = memoryNote.trim()
                    if (text.isNotBlank()) {
                        scope.launch {
                            runCatching { coordinator.addMemoryNote(saveId, text) }
                                .onSuccess {
                                    memoryNote = ""
                                    memories = contentRepository.getMemory(saveId)
                                }
                                .onFailure {
                                    toaster.show(
                                        (it as? TrpgRuntimeException)?.code ?: it.message ?: "MEMORY_FAILED",
                                        type = ToastType.Error,
                                    )
                                }
                        }
                    }
                },
                onOpenPc = { pcId ->
                    showAdventureSheet = false
                    navController.navigate(Screen.TrpgPc(pcId))
                },
                onDismiss = { showAdventureSheet = false },
            )
        }
    }

    RikkaConfirmDialog(
        show = confirmDelete,
        title = stringResource(R.string.trpg_delete_save),
        confirmText = stringResource(R.string.trpg_delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            confirmDelete = false
            scope.launch {
                runCatching { contentRepository.deleteSave(saveId) }
                    .onSuccess {
                        saves = contentRepository.listSaves()
                        navController.popBackStack()
                    }
                    .onFailure {
                        toaster.show(
                            (it as? TrpgRuntimeException)?.code ?: it.message ?: "DELETE_FAILED",
                            type = ToastType.Error,
                        )
                    }
            }
        },
        onDismiss = { confirmDelete = false },
        text = { Text(stringResource(R.string.trpg_delete_save_confirm)) },
    )

    RikkaConfirmDialog(
        show = confirmClearMemory,
        title = stringResource(R.string.trpg_clear_memory_title),
        confirmText = stringResource(R.string.trpg_clear_memory_confirm_action),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            confirmClearMemory = false
            scope.launch {
                runCatching { contentRepository.clearMemory(saveId) }
                    .onSuccess {
                        memories = emptyList()
                        toaster.show(clearMemoryDone)
                    }
                    .onFailure {
                        toaster.show(
                            (it as? TrpgRuntimeException)?.code ?: it.message ?: "CLEAR_MEMORY_FAILED",
                            type = ToastType.Error,
                        )
                    }
            }
        },
        onDismiss = { confirmClearMemory = false },
        text = { Text(stringResource(R.string.trpg_clear_memory_confirm)) },
    )
}

private fun buildTrpgChatEntries(
    saveId: String,
    opening: String?,
    openingAt: Long,
    turns: List<TrpgCommittedTurnView>,
    generating: Boolean,
    pendingActionLabel: String?,
    endingId: String?,
    story: StoryDefinitionV1?,
    forkFromSeq: Int?,
): List<TrpgChatEntry> {
    val entries = mutableListOf<TrpgChatEntry>()
    if (forkFromSeq != null) {
        entries += chatEntry(
            key = "$saveId-fork-origin",
            role = MessageRole.USER,
            parts = listOf(
                UIMessagePart.Notice(
                    title = "分支存档",
                    text = "从父存档第 $forkFromSeq 次提交的状态继续；父档历史保留在原存档中。",
                )
            ),
            at = epochMillisToLocalDateTime(openingAt),
        )
    }
    if (!opening.isNullOrBlank()) {
        entries += chatEntry(
            key = "$saveId-opening",
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text(opening)),
            at = epochMillisToLocalDateTime(openingAt),
        )
    }
    turns.forEach { turn ->
        val at = epochMillisToLocalDateTime(turn.createdAt)
        val actionText = turn.result.actionText.ifBlank {
            turn.result.facts
                .firstOrNull { it.startsWith("行动：") }
                ?.removePrefix("行动：")
                .orEmpty()
        }
        if (actionText.isNotBlank()) {
            entries += chatEntry(
                key = "$saveId-turn-${turn.sequence}-user",
                role = MessageRole.USER,
                parts = listOf(UIMessagePart.Text(actionText)),
                at = at,
            )
        }
        val resolutionTitle = resolutionTitle(turn.result, story)
        if (resolutionTitle.isNotBlank()) {
            val details = turn.result.facts.joinToString("\n").ifBlank { resolutionTitle }
            entries += chatEntry(
                key = "$saveId-turn-${turn.sequence}-resolution",
                role = MessageRole.USER,
                parts = listOf(UIMessagePart.Notice(title = resolutionTitle, text = details)),
                at = at,
            )
        }
        val narration = turn.result.narration.ifBlank {
            turn.result.facts.joinToString("\n")
        }
        if (narration.isNotBlank()) {
            entries += chatEntry(
                key = "$saveId-turn-${turn.sequence}-gm",
                role = MessageRole.ASSISTANT,
                parts = listOf(UIMessagePart.Text(narration)),
                at = at,
            )
        }
    }
    if (generating && !pendingActionLabel.isNullOrBlank()) {
        entries += chatEntry(
            key = "$saveId-pending-action",
            role = MessageRole.USER,
            parts = listOf(UIMessagePart.Text(pendingActionLabel)),
            at = epochMillisToLocalDateTime(System.currentTimeMillis()),
        )
    }
    if (!endingId.isNullOrBlank()) {
        entries += chatEntry(
            key = "$saveId-ending",
            role = MessageRole.USER,
            parts = listOf(
                UIMessagePart.Notice(
                    title = "故事结局已达成 · ${endingDisplayName(endingId)}",
                    text = "结局：${endingDisplayName(endingId)}",
                )
            ),
            at = epochMillisToLocalDateTime(System.currentTimeMillis()),
        )
    }
    return entries
}

private fun resolutionTitle(result: TrpgPublicResultView, story: StoryDefinitionV1?): String = buildList {
    result.rollSummary?.takeIf { it.isNotBlank() }?.let { add(it) }
    result.changes.forEach { add(localizeChange(it)) }
    result.openedChapter?.let { add("进入章节 ${chapterDisplayName(story, it)}") }
    result.closedChapter?.let { add("结束章节 ${chapterDisplayName(story, it)}") }
    result.endingId?.let { add("结局 ${endingDisplayName(it)}") }
}.joinToString(" · ")

private fun localizeChange(raw: String): String {
    val parts = raw.trim().split(" ")
    if (parts.size != 3) return raw
    return "${resourceDisplayName(parts[0])} ${parts[1]} → ${parts[2]}"
}

private fun chatEntry(
    key: String,
    role: MessageRole,
    parts: List<UIMessagePart>,
    at: LocalDateTime,
): TrpgChatEntry {
    val nodeId = stableUuid("$key:node")
    val messageId = stableUuid("$key:message")
    return TrpgChatEntry(
        key = key,
        node = MessageNode(
            id = nodeId,
            messages = listOf(
                UIMessage(
                    id = messageId,
                    role = role,
                    parts = parts,
                    createdAt = at,
                )
            ),
        ),
    )
}

private fun stableUuid(seed: String): Uuid =
    Uuid.parse(UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString())

private fun epochMillisToLocalDateTime(millis: Long): LocalDateTime =
    Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault())
