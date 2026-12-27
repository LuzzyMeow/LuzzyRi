package me.rerere.rikkahub

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import me.rerere.rikkahub.ui.components.LuzzyLaunchExperience
import me.rerere.rikkahub.ui.components.ui.UpdateAvailableDialog
import me.rerere.rikkahub.ui.components.ui.KeepScreenOn
import me.rerere.rikkahub.service.ChatService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import me.rerere.rikkahub.service.UpdateDownloadForegroundService
import me.rerere.rikkahub.utils.update.UpdateDownloadUiState
import me.rerere.rikkahub.utils.update.downloadOrNull
import me.rerere.rikkahub.ui.components.update.UpdateDownloadSheet
import me.rerere.rikkahub.utils.UpdateChecker
import me.rerere.rikkahub.utils.UpdateDownload
import me.rerere.rikkahub.ui.pages.bilibili.BilibiliLoginPage
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import me.rerere.ui.toast.Toaster
import me.rerere.ui.toast.rememberToasterState
import kotlinx.serialization.Serializable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker
import me.rerere.rikkahub.data.db.MigrationState
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.files.chatDraftStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.activity.SafeModeActivity
import me.rerere.rikkahub.ui.components.ui.TTSController
import me.rerere.rikkahub.ui.context.LocalASRState
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalSharedTransitionScope
import me.rerere.rikkahub.ui.context.LocalTTSState
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.ui.hooks.rememberCustomAsrState
import me.rerere.rikkahub.ui.hooks.rememberCustomTtsState
import me.rerere.rikkahub.ui.pages.assistant.AssistantPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantBasicPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantDetailPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantLocalToolPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantMcpPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantMemoryPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantPromptPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantRequestPage
import me.rerere.rikkahub.ui.pages.backup.BackupPage
import me.rerere.rikkahub.ui.pages.chat.ChatPage
import me.rerere.rikkahub.ui.pages.extensions.PromptPage
import me.rerere.rikkahub.ui.pages.extensions.QuickMessagesPage
import me.rerere.rikkahub.ui.pages.extensions.UiScriptPage
import me.rerere.rikkahub.ui.pages.extensions.skills.SkillDetailPage
import me.rerere.rikkahub.ui.pages.memory.MemoryFilePage
import me.rerere.rikkahub.ui.pages.extensions.skills.SkillsPage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspacePage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceDetailPage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceFileEditorPage
import me.rerere.rikkahub.ui.pages.preview.FilePreviewPage
import me.rerere.rikkahub.ui.pages.preview.PreviewSource
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceSshEditorPage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceTerminalPage
import me.rerere.rikkahub.ui.pages.group.GroupChatListPage
import me.rerere.rikkahub.ui.pages.group.ColdStartDestination
import me.rerere.rikkahub.ui.pages.group.GroupChatConversationLauncher
import me.rerere.rikkahub.ui.pages.group.GroupDetailPage
import me.rerere.rikkahub.ui.pages.group.detail.GroupBasicPage
import me.rerere.rikkahub.ui.pages.group.detail.GroupMembersPage
import me.rerere.rikkahub.ui.pages.group.detail.GroupMemoryPage
import me.rerere.rikkahub.ui.pages.group.detail.GroupPromptPage
import me.rerere.rikkahub.ui.pages.group.effectiveAssistantForNewConversation
import me.rerere.rikkahub.ui.pages.group.coldStartOpeningConversationId
import me.rerere.rikkahub.ui.pages.group.groupRequiresOpeningSelection
import me.rerere.rikkahub.ui.pages.group.resolveColdStartDestination
import me.rerere.rikkahub.ui.pages.group.shouldRenderChatPageForColdStart
import me.rerere.workspace.WorkspaceStorageArea
import me.rerere.rikkahub.ui.pages.favorite.FavoritePage
import me.rerere.rikkahub.ui.pages.history.HistoryPage
import me.rerere.rikkahub.ui.pages.log.LogPage
import me.rerere.rikkahub.ui.pages.mediacreation.ImageStudioPage
import me.rerere.rikkahub.ui.pages.search.SearchPage
import me.rerere.rikkahub.ui.pages.setting.SettingAboutPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesThemePage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesNotificationPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesGeneralPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesNetworkPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesUIPage
import me.rerere.rikkahub.ui.pages.setting.SettingThemePage
import me.rerere.rikkahub.ui.pages.setting.SettingFilesPage
import me.rerere.rikkahub.ui.pages.setting.SettingMcpDetailPage
import me.rerere.rikkahub.ui.pages.setting.SettingMcpPage
import me.rerere.rikkahub.ui.pages.setting.MemorySettingsPage
import me.rerere.rikkahub.ui.pages.setting.SettingModelPage
import me.rerere.rikkahub.ui.pages.setting.SettingPage
import me.rerere.rikkahub.ui.pages.setting.SettingProviderDetailPage
import me.rerere.rikkahub.ui.pages.setting.SettingProviderPage
import me.rerere.rikkahub.ui.pages.setting.SettingSearchDetailPage
import me.rerere.rikkahub.ui.pages.setting.SettingSearchPage
import me.rerere.rikkahub.ui.pages.setting.SettingSpeechPage
import me.rerere.rikkahub.ui.pages.setting.SettingSubAgentPage
import me.rerere.rikkahub.ui.pages.share.handler.ShareHandlerPage
import me.rerere.rikkahub.ui.pages.stats.StatsPage
import me.rerere.rikkahub.ui.pages.translator.TranslatorPage
import me.rerere.rikkahub.ui.pages.trpg.TrpgGamePage
import me.rerere.rikkahub.ui.pages.trpg.TrpgHomePage
import me.rerere.rikkahub.ui.pages.trpg.TrpgNewSavePage
import me.rerere.rikkahub.ui.pages.trpg.TrpgPcNewPage
import me.rerere.rikkahub.ui.pages.trpg.TrpgPcPage
import me.rerere.rikkahub.ui.pages.trpg.TrpgPcsPage
import me.rerere.rikkahub.ui.pages.trpg.TrpgStoriesPage
import me.rerere.rikkahub.ui.pages.trpg.TrpgStoryEditPage
import me.rerere.rikkahub.ui.pages.webview.WebViewPage
import me.rerere.rikkahub.ui.theme.RikkahubTheme
import me.rerere.rikkahub.utils.CrashHandler
import me.rerere.rikkahub.utils.openUsageAccessSettings
import okhttp3.OkHttpClient
import org.koin.android.ext.android.inject
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

private const val TAG = "RouteActivity"
private const val ACTION_TRANSLATE = "me.rerere.rikkahub.action.TRANSLATE"
private const val EXTRA_CONVERSATION_ID = "conversationId"

/**
 * 更新检查的进程内状态：
 * - 每次检查都重新请求 releases API：冷启动立即检查，从后台回到前台超过冷却期也会重新检查；
 * - 同一版本在当前进程里只提示一次，用户点“稍后/关闭”后旋转或切回不重复弹窗；
 * - 出现更高版本时会重新提示。当前弹窗与忽略状态由 UpdateChecker 统一持有，
 *   启动检查与关于页手动检查共用同一状态，避免同时弹出两个更新窗口。
 */
private const val UPDATE_FOREGROUND_CHECK_COOLDOWN_MILLIS = 60_000L
private var lastUpdateForegroundCheckAtMillis = 0L
private var updateCheckInProcess = false

internal fun shouldQueueIntentUntilNavigationReady(action: String?, hasConversationId: Boolean): Boolean =
    hasConversationId ||
        action == ACTION_TRANSLATE ||
        action == Intent.ACTION_SEND ||
        action == Intent.ACTION_SEND_MULTIPLE ||
        action == Intent.ACTION_PROCESS_TEXT

private fun Intent.sharedUris(): List<Uri> = buildList {
    fun addUri(uri: Uri?) {
        // 文件候选只接受 content/file；http(s) 链接属于分享文本，不是待复制文件。
        if (uri != null && (uri.scheme == "content" || uri.scheme == "file") && uri !in this) {
            add(uri)
        }
    }

    fun addExtra(value: Any?) {
        when (value) {
            is Uri -> addUri(value)
            is String -> addUri(runCatching { value.toUri() }.getOrNull())
            is Iterable<*> -> value.forEach(::addExtra)
            is Array<*> -> value.forEach(::addExtra)
        }
    }

    // Some senders only set the data URI (and rely on the read grant attached to it). Ignore
    // http(s) data URIs here: those are share text/link targets, not files to copy.
    data?.takeIf { it.scheme == "content" || it.scheme == "file" }?.let(::addUri)
    clipData?.let { clip ->
        for (index in 0 until clip.itemCount) addUri(clip.getItemAt(index).uri)
    }
    addExtra(extras?.get(Intent.EXTRA_STREAM))
}

private fun Intent.sharedText(): String = buildList {
    fun addText(value: CharSequence?) {
        value?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let { add(it) }
    }

    addText(getCharSequenceExtra(Intent.EXTRA_TEXT))
    clipData?.let { clip ->
        for (index in 0 until clip.itemCount) {
            val item = clip.getItemAt(index)
            addText(item.text)
            item.uri?.takeIf { it.scheme == "http" || it.scheme == "https" }?.let { add(it.toString()) }
        }
    }
    data?.takeIf { it.scheme == "http" || it.scheme == "https" }?.let { add(it.toString()) }
}.distinct().joinToString("\n")

/** 打开指定会话的聊天页 */
fun conversationIntent(context: Context, conversationId: String): Intent =
    Intent(context, RouteActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_CONVERSATION_ID, conversationId)
    }

class RouteActivity : ComponentActivity() {
    private val okHttpClient by inject<OkHttpClient>()
    private val settingsStore by inject<SettingsStore>()
    private var explicitConversationId: String? = null
    private val updateChecker by inject<UpdateChecker>()
    private var showDownloadRequested by mutableStateOf(false)
    private var navStack: MutableList<NavKey>? = null
    private val pendingIntents = ArrayDeque<Intent>()

    // Volume key listener registry — last registered handler wins
    internal val volumeKeyListeners = mutableListOf<(isVolumeUp: Boolean) -> Boolean>()

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val isVolumeUp = when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> true
                KeyEvent.KEYCODE_VOLUME_DOWN -> false
                else -> return super.dispatchKeyEvent(event)
            }
            if (volumeKeyListeners.lastOrNull()?.invoke(isVolumeUp) == true) return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        disableNavigationBarContrast()
        super.onCreate(savedInstanceState)
        if (CrashHandler.hasCrashed(this)) {
            startActivity(Intent(this, SafeModeActivity::class.java))
            finish()
            return
        }
        if (savedInstanceState == null) {
            handleIntent(intent)
        }
        val launchFromHome = intent.action == Intent.ACTION_MAIN &&
            intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        setContent {
            RikkahubTheme {
                setSingletonImageLoaderFactory { context ->
                    ImageLoader.Builder(context)
                        .crossfade(true)
                        .components {
                            add(
                                OkHttpNetworkFetcherFactory(
                                    callFactory = { okHttpClient },
                                    cacheStrategy = { CacheControlCacheStrategy() },
                                )
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                add(AnimatedImageDecoder.Factory())
                            } else {
                                add(GifDecoder.Factory())
                            }
                            add(SvgDecoder.Factory(scaleToDensity = true))
                        }
                        .build()
                }
                LuzzyLaunchExperience(
                    enabled = launchFromHome,
                    restoredActivity = savedInstanceState != null,
                ) {
                    val chatService = koinInject<ChatService>()
                    val rootSettings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
                    val hasActiveGeneration by remember(chatService) {
                        chatService.getConversationJobs().map { it.isNotEmpty() }
                    }.collectAsStateWithLifecycle(initialValue = false)
                    KeepScreenOn(
                        active = hasActiveGeneration && rootSettings.displaySetting.keepScreenOnDuringAgentTask,
                    )
                    AppRoutes()
                }
            }
        }
    }

    private fun disableNavigationBarContrast() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        if (intent.action == UpdateDownloadForegroundService.ACTION_SHOW_DOWNLOAD) {
            // A notification only opens our own restored transfer. Never take a URL from the intent.
            showDownloadRequested = true
            return
        }
        intent.getStringExtra(EXTRA_CONVERSATION_ID)?.let { explicitConversationId = it }
        val backStack = navStack ?: run {
            // Compose 尚未创建导航栈，待就绪后处理。
            if (shouldQueueIntentUntilNavigationReady(
                    action = intent.action,
                    hasConversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID) != null,
                )
            ) {
                pendingIntents.addLast(intent)
            }
            return
        }
        val destination = when (intent.action) {
            ACTION_TRANSLATE -> Screen.Translator
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> Screen.ShareHandler(
                text = intent.sharedText(),
                streamUris = intent.sharedUris().map(Uri::toString),
            )
            Intent.ACTION_PROCESS_TEXT -> Screen.ShareHandler(
                text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty(),
            )
            else -> intent.getStringExtra(EXTRA_CONVERSATION_ID)?.let { Screen.Chat(it) }
        }
        if (destination != null && backStack.lastOrNull() != destination) {
            val current = backStack.lastOrNull()
            if (destination is Screen.ShareHandler && current is Screen.ShareHandler) {
                backStack[backStack.lastIndex] = current.copy(
                    text = listOf(current.text, destination.text)
                        .filter(String::isNotBlank)
                        .joinToString("\n"),
                    streamUris = (current.streamUris + destination.streamUris).distinct(),
                )
            } else {
                backStack.add(destination)
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun AppRoutes() {
        val toastState = rememberToasterState()
        val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
        val tts = rememberCustomTtsState()
        val asr = rememberCustomAsrState()
        val eventBus = koinInject<AppEventBus>()
        val conversationRepository = koinInject<me.rerere.rikkahub.data.repository.ConversationRepository>()
        val lifecycleOwner = LocalLifecycleOwner.current
        val updateScope = rememberCoroutineScope()
        val availableUpdate by updateChecker.activeUpdatePrompt.collectAsStateWithLifecycle()
        var downloadTarget by remember { mutableStateOf<UpdateDownload?>(null) }
        var startDownloadOnOpen by remember { mutableStateOf(false) }
        LaunchedEffect(showDownloadRequested) {
            if (showDownloadRequested) {
                val restored = updateChecker.downloadManager.state.first { it !is UpdateDownloadUiState.Restoring }
                startDownloadOnOpen = false
                downloadTarget = restored.downloadOrNull
                showDownloadRequested = false
            }
        }
        LaunchedEffect(availableUpdate, downloadTarget) {
            val target = downloadTarget ?: return@LaunchedEffect
            availableUpdate?.takeIf { it.downloads.any(target::sameAsset) }?.let(updateChecker::dismissUpdatePrompt)
        }

        // 启动/回到前台时异步检测：Play 版交给商店；失败静默；暂停更新提醒期间仍检测但不弹窗。
        suspend fun runUpdateCheck() {
            if (BuildConfig.IS_PLAY_STORE || updateCheckInProcess) return
            updateCheckInProcess = true
            try {
                val loaded = settingsStore.awaitLoaded()
                if (loaded.init) return
                if (loaded.displaySetting.updateCheckDisabledUntilEpochMillis > System.currentTimeMillis()) {
                    // 暂停“更新提醒”期间不弹窗，但仍执行真实检测，保证每次启动都检查。
                    updateChecker.checkForUpdate()
                    return
                }
                updateChecker.checkForUpdateForStartup()
            } finally {
                updateCheckInProcess = false
            }
        }

        DisposableEffect(lifecycleOwner) {
            fun checkIfDue(force: Boolean) {
                val now = System.currentTimeMillis()
                if (!force && now - lastUpdateForegroundCheckAtMillis < UPDATE_FOREGROUND_CHECK_COOLDOWN_MILLIS) {
                    return
                }
                lastUpdateForegroundCheckAtMillis = now
                updateScope.launch { runUpdateCheck() }
            }
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_START) {
                    checkIfDue(force = false)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            // 首次组合时无需等待 ON_START 回调；冷启动立即检测一次。
            checkIfDue(force = lastUpdateForegroundCheckAtMillis == 0L)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        LaunchedEffect(tts) {
            eventBus.events.collect { event ->
                when (event) {
                    is AppEvent.Speak -> tts.speak(event.text)
                    is AppEvent.OpenUsageAccessSettings -> this@RouteActivity.openUsageAccessSettings()
                    is AppEvent.ChatGenerationUpdate -> Unit // 由 ChatNotificationManager 消费
                    is AppEvent.ChatGenerationEnded -> Unit // 由 ChatNotificationManager 消费
                }
            }
        }
        val migrationState by DatabaseMigrationTracker.state.collectAsStateWithLifecycle()

        val initialConversationId = remember {
            readStringPreference("lastConversationId", null)?.let(Uuid::parseOrNull) ?: Uuid.random()
        }
        val startScreen = remember(initialConversationId) {
            Screen.Chat(id = initialConversationId.toString())
        }

        val backStack = rememberNavBackStack(startScreen)
        // Strip retired destinations before NavDisplay resolves a restored back stack.
        remember(backStack) {
            backStack.removeAll { key ->
                key is Screen.MediaCreationSessions || key is Screen.MediaCreation ||
                    key is Screen.SettingLocalModels ||
                    key is Screen.SettingMedia || key is Screen.SettingMediaProviderDetail
            }
            if (backStack.isEmpty()) backStack.add(startScreen)
        }
        var coldStartResolved by remember {
            mutableStateOf(explicitConversationId != null || pendingIntents.isNotEmpty())
        }
        var coldStartGroup by remember { mutableStateOf<Assistant?>(null) }
        var coldStartGroupConversationId by remember { mutableStateOf<Uuid?>(null) }
        LaunchedEffect(Unit) {
            try {
                if (coldStartResolved) return@LaunchedEffect
                if (explicitConversationId != null || pendingIntents.isNotEmpty()) {
                    coldStartResolved = true
                    return@LaunchedEffect
                }
                val loadedSettings = settingsStore.awaitLoaded()
                val startChatScreen = backStack.lastOrNull() as? Screen.Chat
                    ?: return@LaunchedEffect
                val startId = Uuid.parse(startChatScreen.id)
                val draftStore = chatDraftStore()
                val hasDraft = !draftStore.read(startId).isEmpty
                val pendingOwnerId = draftStore.pendingNewConversationOwner(startId)
                val currentAssistant = loadedSettings.getCurrentAssistant()
                val effectiveAssistant = effectiveAssistantForNewConversation(
                    settings = loadedSettings,
                    pendingOwnerId = pendingOwnerId,
                    hasDraft = hasDraft,
                    currentAssistant = currentAssistant,
                )
                val needsOpeningGate = effectiveAssistant?.let {
                    groupRequiresOpeningSelection(it, loadedSettings)
                } == true
                if (!needsOpeningGate) {
                    // Roles and groups without opening candidates keep the legacy behavior:
                    // show the chat page immediately and redirect to the latest conversation.
                    coldStartResolved = true
                    if (!hasDraft) {
                        val latest = conversationRepository.getLatestConversationWithMessages(currentAssistant.id)
                        if (latest != null && backStack.lastOrNull() == startChatScreen) {
                            val target = Screen.Chat(latest.id.toString())
                            if (target != startChatScreen) {
                                backStack.clear()
                                backStack.add(target)
                            }
                        }
                    }
                    return@LaunchedEffect
                }
                val latest = if (!hasDraft) {
                    conversationRepository.getLatestConversationWithMessages(currentAssistant.id)
                } else {
                    null
                }
                val preferredConversation = if (latest == null) {
                    conversationRepository.getConversationById(startId)
                } else {
                    null
                }
                when (val destination = resolveColdStartDestination(
                    startConversationId = startId,
                    hasExplicitConversation = false,
                    hasDraft = hasDraft,
                    conversationExists = preferredConversation != null,
                    conversationAssistantId = preferredConversation?.assistantId,
                    latestConversationId = latest?.id,
                    pendingOwnerId = pendingOwnerId,
                    currentAssistant = currentAssistant,
                    settings = loadedSettings,
                )) {
                    is ColdStartDestination.OpenConversation -> {
                        if (destination.conversationId != startId && backStack.lastOrNull() == startChatScreen) {
                            backStack.clear()
                            backStack.add(Screen.Chat(destination.conversationId.toString()))
                        }
                    }
                    is ColdStartDestination.LaunchGroupOpening -> {
                        if (backStack.lastOrNull() == startChatScreen) {
                            coldStartGroupConversationId = coldStartOpeningConversationId(
                                startConversationId = destination.conversationId,
                                groupId = destination.group.id,
                                existingConversationAssistantId = preferredConversation?.assistantId,
                            )
                            coldStartGroup = destination.group
                            backStack.clear()
                            backStack.add(Screen.Assistant)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "resolve cold start destination failed", e)
            } finally {
                coldStartResolved = true
            }
        }
        SideEffect {
            navStack = backStack
            while (pendingIntents.isNotEmpty()) {
                handleIntent(pendingIntents.removeFirst())
            }
        }

        SharedTransitionLayout {
            CompositionLocalProvider(
                LocalNavController provides Navigator(backStack),
                LocalSharedTransitionScope provides this,
                LocalSettings provides settings,
                LocalToaster provides toastState,
                LocalTTSState provides tts,
                LocalASRState provides asr,
            ) {
                TTSController()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { testTagsAsResourceId = true }
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    val previewReducedMotion = remember { !android.animation.ValueAnimator.areAnimatorsEnabled() }
                    val previewEnterDuration = if (previewReducedMotion) 0 else 200
                    val previewExitDuration = if (previewReducedMotion) 0 else 120
                    val navDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
                    NavDisplay(
                        backStack = backStack,
                        entryDecorators = listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            rememberViewModelStoreNavEntryDecorator(),
                        ),
                        modifier = Modifier.fillMaxSize(),
                        // 同一帧内连续两次返回时 NavDisplay 的返回状态还没更新，会多回调一次，不加判断会把栈弹空
                        onBack = { if (backStack.size > 1) backStack.removeLastOrNull() },
                        transitionSpec = {
                            val enter = fadeIn(tween(previewEnterDuration))
                            val exit = fadeOut(tween(previewExitDuration))
                            if (backStack.size == 1 || previewReducedMotion) enter togetherWith exit
                            else (enter + slideInHorizontally(tween(previewEnterDuration)) { navDirection * it / 14 }) togetherWith exit
                        },
                        popTransitionSpec = {
                            val exit = fadeOut(tween(previewExitDuration))
                            fadeIn(tween(previewEnterDuration)) togetherWith if (previewReducedMotion) exit
                            else exit + slideOutHorizontally(tween(previewExitDuration)) { navDirection * it / 14 }
                        },
                        predictivePopTransitionSpec = {
                            fadeIn(tween(previewEnterDuration)) togetherWith fadeOut(tween(previewExitDuration))
                        },
                        entryProvider = entryProvider {
                            entry<Screen.Chat>(
                                metadata = NavDisplay.transitionSpec { fadeIn(tween(previewEnterDuration)) togetherWith fadeOut(tween(previewExitDuration)) }
                                    + NavDisplay.popTransitionSpec { fadeIn(tween(previewEnterDuration)) togetherWith fadeOut(tween(previewExitDuration)) }
                            ) { key ->
                                if (!shouldRenderChatPageForColdStart(
                                        coldStartResolved = coldStartResolved,
                                        openingSelectionActive = coldStartGroup != null,
                                    )
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(MaterialTheme.colorScheme.background)
                                    )
                                } else {
                                    ChatPage(
                                        id = Uuid.parse(key.id),
                                        text = key.text,
                                        files = key.files.distinct().map { it.toUri() },
                                        nodeId = key.nodeId?.let { Uuid.parse(it) },
                                        fileNames = key.fileNames,
                                        fileMimes = key.fileMimes,
                                    )
                                }
                            }

                            entry<Screen.ShareHandler> { key ->
                                ShareHandlerPage(
                                    text = key.text,
                                    files = key.streamUris,
                                )
                            }

                            entry<Screen.History> {
                                HistoryPage()
                            }

                            entry<Screen.Favorite> {
                                FavoritePage()
                            }

                            entry<Screen.TrpgHome> {
                                TrpgHomePage()
                            }

                            entry<Screen.TrpgGame> { key ->
                                TrpgGamePage(key.saveId)
                            }

                            entry<Screen.TrpgNewSave> {
                                TrpgNewSavePage()
                            }

                            entry<Screen.TrpgStories> {
                                TrpgStoriesPage()
                            }

                            entry<Screen.TrpgStoryEdit> { key ->
                                TrpgStoryEditPage(key.storyCardId)
                            }

                            entry<Screen.TrpgPcs> {
                                TrpgPcsPage()
                            }

                            entry<Screen.TrpgPcNew> {
                                TrpgPcNewPage()
                            }

                            entry<Screen.TrpgPc> { key ->
                                TrpgPcPage(key.pcId)
                            }

                            entry<Screen.Assistant> {
                                AssistantPage()
                            }

                            entry<Screen.AssistantDetail> { key ->
                                AssistantDetailPage(key.id)
                            }

                            entry<Screen.AssistantBasic> { key ->
                                AssistantBasicPage(key.id)
                            }

                            entry<Screen.AssistantPrompt> { key ->
                                AssistantPromptPage(key.id)
                            }

                            entry<Screen.AssistantMemory> { key ->
                                AssistantMemoryPage(key.id)
                            }

                            entry<Screen.MemoryFile> { key ->
                                MemoryFilePage(memoryId = key.memoryId, path = key.path)
                            }

                            entry<Screen.AssistantRequest> { key ->
                                AssistantRequestPage(key.id)
                            }

                            entry<Screen.AssistantMcp> { key ->
                                AssistantMcpPage(key.id)
                            }

                            entry<Screen.AssistantLocalTool> { key ->
                                AssistantLocalToolPage(key.id)
                            }

                            entry<Screen.BilibiliLogin> {
                                BilibiliLoginPage()
                            }

                            entry<Screen.Translator> {
                                TranslatorPage()
                            }

                            entry<Screen.Setting> {
                                SettingPage()
                            }

                            entry<Screen.MemorySettings> { key ->
                                MemorySettingsPage(initialAssistantId = key.assistantId)
                            }

                            entry<Screen.ConversationMemory> { key ->
                                MemorySettingsPage(initialConversationId = key.conversationId)
                            }

                            entry<Screen.Backup> {
                                BackupPage()
                            }

                            entry<Screen.ImageGen> {
                                ImageStudioPage()
                            }

                            entry<Screen.WebView> { key ->
                                WebViewPage(key.url, key.contentId)
                            }

                            entry<Screen.SettingTheme> {
                                SettingThemePage()
                            }

                            entry<Screen.SettingPreferences> {
                                SettingPreferencesPage()
                            }

                            entry<Screen.SettingPreferencesTheme> {
                                SettingPreferencesThemePage()
                            }

                            entry<Screen.SettingPreferencesNotification> {
                                SettingPreferencesNotificationPage()
                            }

                            entry<Screen.SettingPreferencesGeneral> {
                                SettingPreferencesGeneralPage()
                            }

                            entry<Screen.SettingPreferencesUI> {
                                SettingPreferencesUIPage()
                            }

                            entry<Screen.SettingPreferencesNetwork> {
                                SettingPreferencesNetworkPage()
                            }

                            entry<Screen.SettingProvider> {
                                SettingProviderPage()
                            }

                            entry<Screen.SettingProviderDetail> { key ->
                                val id = Uuid.parse(key.providerId)
                                SettingProviderDetailPage(id = id)
                            }

                            entry<Screen.SettingModels> {
                                SettingModelPage()
                            }

                            entry<Screen.SettingAbout> {
                                SettingAboutPage()
                            }

                            entry<Screen.SettingSearch> {
                                SettingSearchPage()
                            }

                            entry<Screen.SettingSearchDetail> { key ->
                                val id = Uuid.parse(key.serviceId)
                                SettingSearchDetailPage(id)
                            }

                            entry<Screen.SettingSpeech> {
                                SettingSpeechPage()
                            }

                            entry<Screen.SettingMcp> {
                                SettingMcpPage()
                            }

                            entry<Screen.SettingSubAgent> {
                                SettingSubAgentPage()
                            }

                            entry<Screen.SettingCraft> {
                                me.rerere.rikkahub.ui.pages.setting.SettingCraftPage()
                            }

                            entry<Screen.SettingMcpDetail> { key ->
                                SettingMcpDetailPage(id = Uuid.parse(key.serverId))
                            }

                            entry<Screen.SettingFiles> {
                                SettingFilesPage()
                            }

                            entry<Screen.Log> {
                                LogPage()
                            }

                            entry<Screen.SettingUiScripts> {
                                UiScriptPage()
                            }
                            entry<Screen.QuickMessages> {
                                QuickMessagesPage()
                            }

                            entry<Screen.Prompts> { key ->
                                PromptPage(initialTab = key.tab)
                            }

                            entry<Screen.Skills> {
                                SkillsPage()
                            }

                            entry<Screen.Workspaces> {
                                WorkspacePage()
                            }

                            entry<Screen.WorkspaceDetail> { key ->
                                WorkspaceDetailPage(key.id)
                            }

                            entry<Screen.WorkspaceTerminal> { key ->
                                WorkspaceTerminalPage(key.id)
                            }

                            entry<Screen.WorkspaceSshEditor> { key ->
                                WorkspaceSshEditorPage(key.id)
                            }

                            entry<Screen.WorkspaceFileEditor> { key ->
                                WorkspaceFileEditorPage(
                                    id = key.id,
                                    area = WorkspaceStorageArea.valueOf(key.area),
                                    path = key.path,
                                )
                            }

                            entry<Screen.WorkspaceFilePreview>(
                                metadata = NavDisplay.transitionSpec {
                                    fadeIn(tween(previewEnterDuration)) + slideInVertically { if (previewReducedMotion) 0 else it / 24 } togetherWith fadeOut(tween(previewExitDuration))
                                } + NavDisplay.popTransitionSpec {
                                    fadeIn(tween(previewEnterDuration)) togetherWith fadeOut(tween(previewExitDuration)) + slideOutVertically { if (previewReducedMotion) 0 else it / 16 }
                                } + NavDisplay.predictivePopTransitionSpec {
                                    fadeIn(tween(previewEnterDuration)) togetherWith fadeOut(tween(previewExitDuration)) + slideOutVertically { if (previewReducedMotion) 0 else it / 16 }
                                }
                            ) { key ->
                                FilePreviewPage(
                                    source = PreviewSource.Workspace(
                                        id = key.id,
                                        area = WorkspaceStorageArea.valueOf(key.area),
                                        path = key.path,
                                    )
                                )
                            }

                            entry<Screen.LocalFilePreview>(
                                metadata = NavDisplay.transitionSpec {
                                    fadeIn(tween(previewEnterDuration)) + slideInVertically { if (previewReducedMotion) 0 else it / 24 } togetherWith fadeOut(tween(previewExitDuration))
                                } + NavDisplay.popTransitionSpec {
                                    fadeIn(tween(previewEnterDuration)) togetherWith fadeOut(tween(previewExitDuration)) + slideOutVertically { if (previewReducedMotion) 0 else it / 16 }
                                } + NavDisplay.predictivePopTransitionSpec {
                                    fadeIn(tween(previewEnterDuration)) togetherWith fadeOut(tween(previewExitDuration)) + slideOutVertically { if (previewReducedMotion) 0 else it / 16 }
                                }
                            ) { key ->
                                FilePreviewPage(PreviewSource.Local(key.path, key.displayName, key.mime))
                            }

                            entry<Screen.SkillDetail> { key ->
                                SkillDetailPage(skillName = key.skillName)
                            }

                            entry<Screen.MessageSearch> {
                                SearchPage()
                            }

                            entry<Screen.Stats> {
                                StatsPage()
                            }

                            entry<Screen.Groups> {
                                GroupChatListPage()
                            }

                            entry<Screen.GroupDetail> { key ->
                                GroupDetailPage(groupId = key.id)
                            }

                            entry<Screen.GroupBasic> { key ->
                                GroupBasicPage(key.id)
                            }

                            entry<Screen.GroupPrompt> { key ->
                                GroupPromptPage(key.id)
                            }

                            entry<Screen.GroupMemory> { key ->
                                GroupMemoryPage(key.id)
                            }

                            entry<Screen.GroupMembers> { key ->
                                GroupMembersPage(key.id)
                            }
                        }
                    )
                    AnimatedVisibility(
                        visible = migrationState is MigrationState.Migrating,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        val state = migrationState as? MigrationState.Migrating
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = stringResource(R.string.db_migrating),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                if (state != null) {
                                    Text(
                                        text = "v${state.from} → v${state.to}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    availableUpdate?.takeIf { downloadTarget == null && !showDownloadRequested }?.let { update ->
                        UpdateAvailableDialog(
                            version = update.version,
                            changelog = update.changelog,
                            sizeText = update.downloads.firstOrNull()?.size.orEmpty(),
                            publishedAt = update.publishedAt,
                            source = update.source,
                            onDownload = {
                                updateChecker.dismissUpdatePrompt(update)
                                startDownloadOnOpen = true
                                downloadTarget = update.downloads.firstOrNull()
                            },
                            onIgnore = {
                                updateChecker.ignoreVersion(update)
                            },
                            onDismissRequest = {
                                updateChecker.dismissUpdatePrompt(update)
                            },
                        )
                    }
                    downloadTarget?.let { download ->
                        UpdateDownloadSheet(
                            manager = updateChecker.downloadManager,
                            download = download,
                            startOnOpen = startDownloadOnOpen,
                            onDismissRequest = { downloadTarget = null },
                        )
                    }
                    GroupChatConversationLauncher(
                        group = coldStartGroup,
                        settings = settings,
                        visible = coldStartGroup != null,
                        preferredConversationId = coldStartGroupConversationId,
                        onDismiss = {
                            coldStartGroup = null
                            coldStartGroupConversationId = null
                        },
                        onCreated = { conversationId ->
                            coldStartGroup = null
                            coldStartGroupConversationId = null
                            backStack.clear()
                            backStack.add(Screen.Chat(id = conversationId.toString()))
                        },
                    )
                    Toaster(
                        state = toastState,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        }
    }
}

sealed interface Screen : NavKey {
    @Serializable
    data class Chat(
        val id: String,
        val text: String? = null,
        val files: List<String> = emptyList(),
        val fileNames: List<String> = emptyList(),
        val fileMimes: List<String> = emptyList(),
        val nodeId: String? = null,
        val acceptsExternalShares: Boolean = false,
    ) : Screen

    @Serializable
    data class ShareHandler(
        val text: String,
        val streamUris: List<String> = emptyList(),
    ) : Screen

    @Serializable
    data object History : Screen

    @Serializable
    data object Favorite : Screen

    @Serializable
    data object TrpgHome : Screen

    @Serializable
    data class TrpgGame(val saveId: String) : Screen

    @Serializable
    data object TrpgNewSave : Screen

    @Serializable
    data object TrpgStories : Screen

    @Serializable
    data class TrpgStoryEdit(val storyCardId: String) : Screen

    @Serializable
    data object TrpgPcs : Screen

    @Serializable
    data object TrpgPcNew : Screen

    @Serializable
    data class TrpgPc(val pcId: String) : Screen

    @Serializable
    data object Assistant : Screen

    @Serializable
    data class AssistantDetail(val id: String) : Screen

    @Serializable
    data class AssistantBasic(val id: String) : Screen

    @Serializable
    data class AssistantPrompt(val id: String) : Screen

    @Serializable
    data class AssistantMemory(val id: String) : Screen

    /** 记忆库 [memoryId] 里的一个文件，[path] 为 null 时新建 */
    @Serializable
    data class MemoryFile(val memoryId: String, val path: String? = null) : Screen

    @Serializable
    data class AssistantRequest(val id: String) : Screen

    @Serializable
    data class AssistantMcp(val id: String) : Screen

    @Serializable
    data class AssistantLocalTool(val id: String) : Screen

    @Serializable
    data object BilibiliLogin : Screen

    @Serializable
    data object Translator : Screen

    @Serializable
    data object ImageGen : Screen

    @Serializable
    data object Setting : Screen

    @Serializable
    data class MemorySettings(val assistantId: String? = null) : Screen

    @Serializable
    data class ConversationMemory(val conversationId: String) : Screen

    @Serializable
    data object Backup : Screen

    // Retired route keys are kept for saved navigation state.
    @Serializable
    data object MediaCreationSessions : Screen

    @Serializable
    data class MediaCreation(val id: String) : Screen

    @Serializable
    data class WebView(val url: String = "", val contentId: String = "") : Screen

    @Serializable
    data object SettingTheme : Screen

    @Serializable
    data object SettingPreferences : Screen

    @Serializable
    data object SettingPreferencesTheme : Screen

    @Serializable
    data object SettingPreferencesNotification : Screen

    @Serializable
    data object SettingPreferencesGeneral : Screen

    @Serializable
    data object SettingUiScripts : Screen

    @Serializable
    data object SettingPreferencesUI : Screen

    @Serializable
    data object SettingPreferencesNetwork : Screen

    @Serializable
    data object SettingProvider : Screen

    @Serializable
    data class SettingProviderDetail(val providerId: String) : Screen

    @Serializable
    data object SettingModels : Screen

    @Serializable
    data object SettingLocalModels : Screen

    @Serializable
    data object SettingAbout : Screen

    @Serializable
    data object SettingSearch : Screen

    @Serializable
    data class SettingSearchDetail(val serviceId: String) : Screen

    @Serializable
    data object SettingSpeech : Screen

    @Serializable
    data object SettingMedia : Screen

    @Serializable
    data class SettingMediaProviderDetail(val providerId: String) : Screen

    @Serializable
    data object SettingMcp : Screen

    @Serializable
    data object SettingSubAgent : Screen

    @Serializable
    data object SettingCraft : Screen

    @Serializable
    data class SettingMcpDetail(val serverId: String) : Screen

    @Serializable
    data object SettingFiles : Screen

    @Serializable
    data object Log : Screen

    @Serializable
    data object QuickMessages : Screen

    @Serializable
    data class Prompts(val tab: Int = 0) : Screen

    @Serializable
    data object Skills : Screen

    @Serializable
    data object Workspaces : Screen

    @Serializable
    data class WorkspaceDetail(val id: String) : Screen

    @Serializable
    data class WorkspaceTerminal(val id: String) : Screen

    /** [id] 为 null 时新建 */
    @Serializable
    data class WorkspaceSshEditor(val id: String? = null) : Screen

    @Serializable
    data class WorkspaceFileEditor(val id: String, val area: String, val path: String) : Screen

    @Serializable
    data class WorkspaceFilePreview(val id: String, val area: String, val path: String) : Screen

    @Serializable
    data class LocalFilePreview(val path: String, val displayName: String, val mime: String = "") : Screen

    @Serializable
    data class SkillDetail(val skillName: String) : Screen

    @Serializable
    data object MessageSearch : Screen

    @Serializable
    data object Stats : Screen

    @Serializable
    data object Groups : Screen

    @Serializable
    data class GroupDetail(val id: String) : Screen

    @Serializable
    data class GroupBasic(val id: String) : Screen

    @Serializable
    data class GroupPrompt(val id: String) : Screen

    @Serializable
    data class GroupMemory(val id: String) : Screen

    @Serializable
    data class GroupMembers(val id: String) : Screen
}
