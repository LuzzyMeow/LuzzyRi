package me.rerere.rikkahub

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import me.rerere.rikkahub.ui.components.LuzzyLaunchExperience
import me.rerere.rikkahub.ui.components.ui.UpdateAvailableDialog
import me.rerere.rikkahub.utils.UpdateChecker
import me.rerere.rikkahub.utils.UpdateInfo
import me.rerere.rikkahub.ui.pages.bilibili.BilibiliLoginPage
import androidx.core.net.toUri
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
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker
import me.rerere.rikkahub.data.db.MigrationState
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.files.readChatDraft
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
import me.rerere.rikkahub.ui.pages.knowledge.KnowledgeBaseDetailPage
import me.rerere.rikkahub.ui.pages.knowledge.KnowledgeBaseListPage
import me.rerere.rikkahub.ui.pages.knowledge.KnowledgeNoteViewerPage
import me.rerere.rikkahub.ui.pages.note.NoteEditorPage
import me.rerere.rikkahub.ui.pages.note.NoteListPage
import me.rerere.workspace.WorkspaceStorageArea
import me.rerere.rikkahub.ui.pages.favorite.FavoritePage
import me.rerere.rikkahub.ui.pages.history.HistoryPage
import me.rerere.rikkahub.ui.pages.log.LogPage
import me.rerere.rikkahub.ui.pages.search.SearchPage
import me.rerere.rikkahub.ui.pages.setting.SettingAboutPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesThemePage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesNotificationPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesGeneralPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesNetworkPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesUIPage
import me.rerere.rikkahub.ui.pages.setting.SettingThemePage
import me.rerere.rikkahub.ui.pages.setting.SettingDonatePage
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
import me.rerere.rikkahub.ui.pages.setting.SettingWebPage
import me.rerere.rikkahub.ui.pages.quickstart.QuickStartPage
import me.rerere.rikkahub.ui.pages.share.handler.ShareHandlerPage
import me.rerere.rikkahub.ui.pages.stats.StatsPage
import me.rerere.rikkahub.ui.pages.translator.TranslatorPage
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

/** 弹窗“忽略”暂停更新的时长，与设置页的暂停更新语义一致（到期后自动重新检查）。 */
private const val UPDATE_IGNORE_MILLIS = 24L * 60 * 60 * 1000

/** 更新提示在每次进程生命周期里只检查一次，避免旋转屏幕或恢复 Activity 时重复请求 GitHub。 */
private var updatePromptedInProcess = false

private fun Intent.sharedUris(): List<Uri> = buildList {
    fun addUri(uri: Uri?) {
        if (uri != null && uri.scheme != null && uri !in this) add(uri)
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

/** 打开指定会话的聊天页 */
fun conversationIntent(context: Context, conversationId: String): Intent =
    Intent(context, RouteActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_CONVERSATION_ID, conversationId)
    }

class RouteActivity : ComponentActivity() {
    private val externalShareFiles = mutableStateMapOf<String, List<String>>()
    private val okHttpClient by inject<OkHttpClient>()
    private val settingsStore by inject<SettingsStore>()
    private var explicitConversationId: String? = null
    private val updateChecker by inject<UpdateChecker>()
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
        intent.getStringExtra(EXTRA_CONVERSATION_ID)?.let { explicitConversationId = it }
        val backStack = navStack ?: run {
            // Compose 尚未创建导航栈，待就绪后处理。
            pendingIntents.addLast(intent)
            return
        }
        val destination = when (intent.action) {
            ACTION_TRANSLATE -> Screen.Translator
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> Screen.ShareHandler(
                text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(),
                streamUris = intent.sharedUris().map(Uri::toString),
                chatId = (backStack.lastOrNull() as? Screen.ShareHandler)?.chatId ?: Uuid.random().toString(),
            )
            Intent.ACTION_PROCESS_TEXT -> Screen.ShareHandler(
                text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty(),
                chatId = (backStack.lastOrNull() as? Screen.ShareHandler)?.chatId ?: Uuid.random().toString(),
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
            } else if (destination is Screen.ShareHandler && current is Screen.Chat && current.acceptsExternalShares) {
                externalShareFiles[current.id] =
                    (externalShareFiles[current.id].orEmpty() + destination.streamUris).distinct()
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
        val context = LocalContext.current
        val updateScope = rememberCoroutineScope()
        var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
        // 启动后检测一次更新：Play 版交给商店，用户忽略期间不检查；无更新或检查失败时保持不弹窗
        LaunchedEffect(Unit) {
            if (updatePromptedInProcess) return@LaunchedEffect
            updatePromptedInProcess = true
            if (BuildConfig.IS_PLAY_STORE) return@LaunchedEffect
            val loaded = settingsStore.awaitLoaded()
            if (loaded.displaySetting.updateCheckDisabledUntilEpochMillis > System.currentTimeMillis()) {
                return@LaunchedEffect
            }
            availableUpdate = updateChecker.checkForUpdate()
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

        val startScreen = remember {
            val lastId = readStringPreference("lastConversationId", null)?.let(Uuid::parseOrNull)
            Screen.Chat(id = (lastId ?: Uuid.random()).toString())
        }

        val backStack = rememberNavBackStack(startScreen)
        // Strip retired destinations before NavDisplay resolves a restored back stack.
        remember(backStack) {
            backStack.removeAll { key ->
                key is Screen.ImageGen || key is Screen.MediaCreationSessions ||
                    key is Screen.MediaCreation || key is Screen.SettingLocalModels ||
                    key is Screen.SettingMedia || key is Screen.SettingMediaProviderDetail
            }
            if (backStack.isEmpty()) backStack.add(startScreen)
        }
        LaunchedEffect(Unit) {
            if (explicitConversationId != null) return@LaunchedEffect
            if (backStack.lastOrNull() != startScreen || readChatDraft(Uuid.parse(startScreen.id)) != null) {
                return@LaunchedEffect
            }
            val assistantId = settingsStore.awaitLoaded().assistantId
            val latest = conversationRepository.getLatestConversationWithMessages(assistantId)
                ?: return@LaunchedEffect
            val target = Screen.Chat(latest.id.toString())
            if (backStack.lastOrNull() == startScreen && startScreen != target) {
                backStack.clear()
                backStack.add(target)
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
                                ChatPage(
                                    id = Uuid.parse(key.id),
                                    text = key.text,
                                    files = (key.files + externalShareFiles[key.id].orEmpty())
                                        .distinct()
                                        .map { it.toUri() },
                                    nodeId = key.nodeId?.let { Uuid.parse(it) },
                                    fileNames = key.fileNames,
                                    fileMimes = key.fileMimes,
                                )
                            }

                            entry<Screen.ShareHandler> { key ->
                                ShareHandlerPage(
                                    text = key.text,
                                    files = key.streamUris,
                                    chatId = key.chatId,
                                )
                            }

                            entry<Screen.History> {
                                HistoryPage()
                            }

                            entry<Screen.Favorite> {
                                FavoritePage()
                            }

                            entry<Screen.NoteList> {
                                NoteListPage()
                            }

                            entry<Screen.NoteEditor> { key ->
                                NoteEditorPage(
                                    noteId = key.noteId,
                                    folderId = key.folderId,
                                    initialTitle = key.initialTitle,
                                )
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

                            entry<Screen.SettingCraft> {
                                me.rerere.rikkahub.ui.pages.setting.SettingCraftPage()
                            }

                            entry<Screen.SettingMcpDetail> { key ->
                                SettingMcpDetailPage(id = Uuid.parse(key.serverId))
                            }

                            entry<Screen.SettingDonate> {
                                SettingDonatePage()
                            }

                            entry<Screen.QuickStart> {
                                QuickStartPage()
                            }

                            entry<Screen.SettingFiles> {
                                SettingFilesPage()
                            }

                            entry<Screen.SettingWeb> {
                                SettingWebPage()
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

                            entry<Screen.KnowledgeBaseList> {
                                KnowledgeBaseListPage()
                            }

                            entry<Screen.KnowledgeBaseDetail> { key ->
                                KnowledgeBaseDetailPage(baseId = key.id)
                            }

                            entry<Screen.KnowledgeNoteViewer> { key ->
                                KnowledgeNoteViewerPage(
                                    baseId = key.baseId,
                                    itemId = key.itemId,
                                )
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
                    availableUpdate?.let { update ->
                        UpdateAvailableDialog(
                            version = update.version,
                            changelog = update.changelog,
                            onDownload = {
                                availableUpdate = null
                                update.downloads.firstOrNull()?.let { download ->
                                    updateChecker.downloadUpdate(context, download)
                                }
                            },
                            onIgnore = {
                                availableUpdate = null
                                // 与设置页“暂停更新提醒”一致：写入解禁时间，设置页可立即重新启用
                                updateScope.launch {
                                    settingsStore.update { current ->
                                        current.copy(
                                            displaySetting = current.displaySetting.copy(
                                                updateCheckDisabledUntilEpochMillis =
                                                    System.currentTimeMillis() + UPDATE_IGNORE_MILLIS,
                                            )
                                        )
                                    }
                                }
                            },
                            onDismissRequest = { availableUpdate = null },
                        )
                    }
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
        val chatId: String = Uuid.random().toString(),
    ) : Screen

    @Serializable
    data object History : Screen

    @Serializable
    data object Favorite : Screen

    @Serializable
    data object NoteList : Screen

    @Serializable
    data class NoteEditor(
        val noteId: String? = null,
        val folderId: String? = null,
        val initialTitle: String? = null,
    ) : Screen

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
    data object Setting : Screen

    @Serializable
    data class MemorySettings(val assistantId: String? = null) : Screen

    @Serializable
    data class ConversationMemory(val conversationId: String) : Screen

    @Serializable
    data object Backup : Screen

    // Retired route keys are kept for saved navigation state.
    @Serializable
    data object ImageGen : Screen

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
    data object SettingCraft : Screen

    @Serializable
    data class SettingMcpDetail(val serverId: String) : Screen

    @Serializable
    data object SettingDonate : Screen

    @Serializable
    data object QuickStart : Screen

    @Serializable
    data object SettingFiles : Screen

    @Serializable
    data object SettingWeb : Screen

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

    /** 知识库列表（`docs/knowledge-base-ui.md` §2.2）。 */
    @Serializable
    data object KnowledgeBaseList : Screen

    @Serializable
    data class KnowledgeBaseDetail(val id: String) : Screen

    @Serializable
    data class KnowledgeNoteViewer(
        val baseId: String,
        val itemId: String,
    ) : Screen
}
