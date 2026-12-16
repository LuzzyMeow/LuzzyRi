package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.providers.local.LocalSamplingSettings
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Download04
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.datastore.refreshLocalProviderModels
import me.rerere.rikkahub.data.localmodels.LocalModelCatalog
import me.rerere.rikkahub.data.localmodels.LocalModelDownloadManager
import me.rerere.rikkahub.data.localmodels.LocalModelEntry
import me.rerere.rikkahub.data.localmodels.LocalModelKind
import me.rerere.rikkahub.data.localmodels.LlamaCppEngineVersion
import me.rerere.rikkahub.data.localmodels.LlamaCppReleaseChecker
import me.rerere.rikkahub.data.localmodels.LlamaCppUpdateStatus
import me.rerere.rikkahub.data.localmodels.RemoteModelCatalog
import me.rerere.rikkahub.data.localmodels.RemoteModelSummary
import me.rerere.rikkahub.data.localmodels.RemoteSearchResult
import me.rerere.rikkahub.data.localmodels.hasLocalInference
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.nav.BackButton
import okhttp3.OkHttpClient
import org.koin.compose.koinInject

internal enum class ModelHubTab { DISCOVER, ON_DEVICE }

internal enum class ModelHubSort(val apiValue: String) {
    RECOMMENDED("downloads"),
    LATEST("lastModified"),
}

/** 需要常驻在下载入口 Badge 上的阶段。 */
private val ACTIVE_DOWNLOAD_PHASES = setOf(
    LocalModelDownloadManager.Phase.DOWNLOADING,
    LocalModelDownloadManager.Phase.VERIFYING,
    LocalModelDownloadManager.Phase.PAUSED,
)

/**
 * 模型中心 · 本地模型页。
 *
 * 这里只做状态装配与事件分发：列表、工具条、详情、下载面板分别在
 * [ModelHubLists]、[ModelHubToolbar]、[LocalModelHubDetail]、[LocalModelDownloadsSheet]，
 * 进度渲染与阶段映射在 [ModelHubDownloadUi]。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalModelsPage() {
    val manager: LocalModelDownloadManager = koinInject()
    val settingsStore = koinInject<SettingsStore>()
    val providerManager = koinInject<ProviderManager>()
    val client = koinInject<OkHttpClient>()
    val catalog = remember(client) { RemoteModelCatalog(client) }
    val states by manager.states.collectAsStateWithLifecycle()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var tab by rememberSaveable { mutableStateOf(ModelHubTab.DISCOVER) }
    var query by rememberSaveable { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(ModelHubSort.RECOMMENDED) }
    var remoteRefresh by remember { mutableIntStateOf(0) }
    var dataRevision by remember { mutableIntStateOf(0) }
    var detailRefresh by remember { mutableIntStateOf(0) }

    var remoteListState by remember { mutableStateOf<RemoteListState>(RemoteListState.Loading) }
    var detailState by remember { mutableStateOf<RemoteDetailState>(RemoteDetailState.Idle) }
    var installedEntries by remember { mutableStateOf<List<LocalModelEntry>>(emptyList()) }

    var selectedRemoteId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedLocalId by rememberSaveable { mutableStateOf<String?>(null) }
    var showRemoteSheet by remember { mutableStateOf(false) }
    var showLocalSheet by remember { mutableStateOf(false) }
    var showDownloads by remember { mutableStateOf(false) }
    var downloadedEntries by remember { mutableStateOf<Map<String, LocalModelEntry>>(emptyMap()) }

    // 搜索源与下载源已合并为同一份设置（settings.localModelPreferredSource，沿用原 DataStore key，
    // 旧值按枚举 name 读取、未知值回退 HF_MIRROR）。用户选哪个源搜索，就在哪个站下载。
    val source = settings.localModelPreferredSource
    // 本地 Provider 里的 Model 列表：采样参数存在这些 Model 上（Model.localSampling）。
    val localModels = remember(settings.providers) {
        settings.providers.filterIsInstance<ProviderSetting.OpenAI>()
            .filter { it.backend == ProviderBackend.LOCAL_LLAMA_CPP }
            .flatMap { it.models }
    }
    val writeLocalSampling: (LocalModelEntry, LocalSamplingSettings) -> Unit =
        { entry, sampling ->
            val incoming = sampling.normalized()
            scope.launch {
                settingsStore.update { current ->
                    current.copy(
                        providers = current.providers.map { provider ->
                            if (provider !is ProviderSetting.OpenAI || provider.backend != ProviderBackend.LOCAL_LLAMA_CPP) {
                                provider
                            } else {
                                provider.copy(
                                    models = provider.models.map { model ->
                                        if (model.modelId == entry.id) {
                                            // 自动填入只允许写入尚未自定义的模型：即使用户在异步识别完成前刚好手动改了值，
                                            // 这里在原子更新内基于最新存储判断，用户手动值永远不会被推荐值覆盖。
                                            val existing = model.localSampling.normalized()
                                            val next = if (incoming.isAutoFilled && existing.isCustomized) {
                                                existing
                                            } else {
                                                incoming
                                            }
                                            if (next == model.localSampling) model else model.copy(localSampling = next)
                                        } else {
                                            model
                                        }
                                    }
                                )
                            }
                        }
                    )
                }
            }
        }
    val isWide = LocalConfiguration.current.screenWidthDp >= ModelHub.WIDE_BREAKPOINT_DP

    // 旋转到宽屏时用分栏代替底部弹层；关闭弹层避免同时出现两套详情。
    LaunchedEffect(isWide) {
        if (isWide) {
            showRemoteSheet = false
            showLocalSheet = false
        }
    }

    // 搜索输入 300ms 防抖；每次按键都重启计时，只有停下来才真正查询。
    LaunchedEffect(query) {
        delay(300)
        debouncedQuery = query
    }

    // 每次安装/删除后重新扫描已安装列表，并同步 Provider 的本地模型列表，
    // 让「发现」页下载的 remote-* 条目也能被 LocalModelProvider 列出。
    LaunchedEffect(dataRevision) {
        val result = withContext(Dispatchers.IO) {
            val legacy = LocalModelCatalog.downloadable.filter {
                manager.fileOf(it).isFile && !manager.isInstalled(it)
            }
            var claimed = false
            legacy.forEach { entry ->
                if (manager.verifyExistingFile(entry)) claimed = true
            }
            val installed = LocalModelCatalog.models
                .filter { it.verified && manager.isInstalled(it) }
                .sortedBy { it.displayName.lowercase() }
            claimed to installed
        }
        installedEntries = result.second
        settingsStore.refreshLocalProviderModels(providerManager)
        if (result.first) dataRevision += 1
    }

    // 远程搜索：序号令牌丢弃过期结果，避免慢请求覆盖新关键词的结果。
    LaunchedEffect(tab, debouncedQuery, sort, source, remoteRefresh) {
        if (tab != ModelHubTab.DISCOVER) return@LaunchedEffect
        remoteListState = RemoteListState.Loading
        val result = withContext(Dispatchers.IO) {
            catalog.searchResult(debouncedQuery.trim(), sort.apiValue, source)
        }
        remoteListState = when (result) {
            is RemoteSearchResult.Ready -> RemoteListState.Ready(result.items)
            is RemoteSearchResult.Failed -> RemoteListState.Error(result.message)
            // 目前所有源都支持搜索，这里只做扩展位的兜底。
            RemoteSearchResult.SourceUnsupported -> RemoteListState.Error(null)
        }
    }

    // 详情：切换模型时重置文件选择与来源探测（键是 detail.id，见下面的 remember）。
    LaunchedEffect(selectedRemoteId, detailRefresh, source) {
        val id = selectedRemoteId
        if (id == null) {
            detailState = RemoteDetailState.Idle
            return@LaunchedEffect
        }
        detailState = RemoteDetailState.Loading
        detailState = withContext(Dispatchers.IO) {
            catalog.detail(id, source)?.let { RemoteDetailState.Ready(it) }
                ?: RemoteDetailState.Failed
        }
    }

    val detail = (detailState as? RemoteDetailState.Ready)?.detail
    var selectedFileName by remember(detail?.id) {
        mutableStateOf(detail?.ggufFiles?.firstOrNull()?.fileName)
    }
    val selectedFile = detail?.ggufFiles?.firstOrNull { it.fileName == selectedFileName }
        ?: detail?.ggufFiles?.firstOrNull()

    var modelScopeProbe by remember(detail?.id) { mutableStateOf(SourceProbe.PROBING) }
    LaunchedEffect(detail?.id) {
        val id = detail?.id ?: return@LaunchedEffect
        modelScopeProbe = SourceProbe.PROBING
        modelScopeProbe = if (withContext(Dispatchers.IO) { catalog.probeModelScope(id) }) {
            SourceProbe.AVAILABLE
        } else {
            SourceProbe.UNAVAILABLE
        }
    }

    val remoteEntry = remember(detail, selectedFile, modelScopeProbe) {
        if (detail != null && selectedFile != null) {
            buildRemoteEntry(detail, selectedFile, modelScopeProbe == SourceProbe.AVAILABLE)
        } else {
            null
        }
    }
    val remoteInstalled by produceState(false, remoteEntry, dataRevision) {
        value = withContext(Dispatchers.IO) {
            remoteEntry?.let { manager.isInstalled(it) } ?: false
        }
    }
    val remoteDownloadState = remoteEntry?.let { states[it.id] }
    val selectedLocal = remember(selectedLocalId, installedEntries) {
        installedEntries.firstOrNull { it.id == selectedLocalId }
    }

    val knownEntries = remember(downloadedEntries) {
        LocalModelCatalog.models.associateBy { it.id } + downloadedEntries
    }
    // 「发现」卡片按远端仓库名取状态：下载管理器用的是 entry id，两者必须在这里换键，
    // 否则 states[summary.id] 永远取不到值，卡片内联进度条不会渲染。
    val downloadStatesByRepository = remember(states, knownEntries) {
        pickRepositoryDownloadStates(states, knownEntries)
    }
    val downloadTasks = remember(states, knownEntries) {
        states.mapNotNull { (id, state) -> knownEntries[id]?.let { ModelDownloadTask(it, state) } }
            .sortedWith(compareBy({ phaseOrder(it.state.phase) }, { it.entry.displayName.lowercase() }))
    }
    val activeDownloadCount = remember(states) {
        states.values.count { it.phase in ACTIVE_DOWNLOAD_PHASES }
    }

    // 下载一律带上当前选择的下载源；失败会按 orderFor() 自动回退，不影响用户选择。
    val downloadModel: (LocalModelEntry) -> Unit = { entry ->
        downloadedEntries = downloadedEntries + (entry.id to entry)
        scope.launch {
            manager.download(entry, source)
            dataRevision += 1
        }
    }
    val pauseModel: (LocalModelEntry) -> Unit = { entry -> manager.pause(entry) }
    val deleteModel: (LocalModelEntry) -> Unit = { entry ->
        manager.delete(entry)
        downloadedEntries = downloadedEntries - entry.id
        dataRevision += 1
    }
    val deleteLocal: (LocalModelEntry) -> Unit = { entry ->
        manager.delete(entry)
        if (selectedLocalId == entry.id) selectedLocalId = null
        if (showLocalSheet) showLocalSheet = false
        dataRevision += 1
    }

    val onSelectRemote: (RemoteModelSummary) -> Unit = { summary ->
        if (selectedRemoteId != summary.id) {
            selectedRemoteId = summary.id
            detailState = RemoteDetailState.Loading
            detailRefresh += 1
        }
        if (!isWide) showRemoteSheet = true
    }
    val onSelectLocal: (LocalModelEntry) -> Unit = { entry ->
        selectedLocalId = entry.id
        if (!isWide) showLocalSheet = true
    }

    // 设为当前聊天模型：先同步 Provider 模型列表，再按 modelId 匹配。
    val chatModelAppliedText = stringResource(R.string.model_hub_set_chat_model_done)
    val chatModelNotFoundText = stringResource(R.string.model_hub_set_chat_model_not_found)
    val setAsChatModel: (LocalModelEntry) -> Unit = { entry ->
        scope.launch {
            val result = applyLocalChatModel(
                entry = entry,
                settingsStore = settingsStore,
                providerManager = providerManager,
            )
            snackbarHostState.showSnackbar(
                if (result == LocalModelApplyResult.Applied) chatModelAppliedText else chatModelNotFoundText
            )
        }
    }

    val embeddingModelAppliedText = stringResource(R.string.model_hub_set_embedding_model_done)
    val embeddingModelNotFoundText = stringResource(R.string.model_hub_set_embedding_model_not_found)
    val setAsEmbeddingModel: (LocalModelEntry) -> Unit = { entry ->
        scope.launch {
            val result = applyLocalEmbeddingModel(
                entry = entry,
                settingsStore = settingsStore,
                providerManager = providerManager,
            )
            snackbarHostState.showSnackbar(
                if (result == LocalModelApplyResult.Applied) {
                    embeddingModelAppliedText
                } else {
                    embeddingModelNotFoundText
                }
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.model_hub_title)) },
                navigationIcon = { BackButton() },
                actions = {
                    IconButton(onClick = { showDownloads = true }) {
                        BadgedBox(
                            badge = {
                                if (activeDownloadCount > 0) {
                                    Badge { Text(activeDownloadCount.toString()) }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = HugeIcons.Download04,
                                contentDescription = stringResource(R.string.model_hub_downloads),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                ModelHubTab.entries.forEachIndexed { index, item ->
                    SegmentedButton(
                        selected = tab == item,
                        onClick = { tab = item },
                        shape = SegmentedButtonDefaults.itemShape(index, ModelHubTab.entries.size),
                    ) {
                        Text(
                            stringResource(
                                if (item == ModelHubTab.DISCOVER) {
                                    R.string.model_hub_tab_discover
                                } else {
                                    R.string.model_hub_tab_on_device
                                }
                            )
                        )
                    }
                }
            }
            ModelHubToolbar(
                tab = tab,
                query = query,
                onQueryChange = { query = it },
                sort = sort,
                onSortChange = { sort = it },
                source = source,
                onSourceChange = { picked ->
                    scope.launch { settingsStore.update { it.copy(localModelPreferredSource = picked) } }
                },
                searching = tab == ModelHubTab.DISCOVER &&
                    remoteListState is RemoteListState.Loading &&
                    debouncedQuery == query,
            )
            // 引擎版本条目（独立区块）：只在「本机」Tab 显示，告知内置 llama.cpp 版本并检查镜像更新。
            if (tab == ModelHubTab.ON_DEVICE) {
                LocalEngineVersionCard(modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (isWide) {
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    Surface(
                        modifier = Modifier
                            .weight(ModelHub.LIST_WEIGHT)
                            .fillMaxSize(),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        HubListPane(
                            tab = tab,
                            remoteListState = remoteListState,
                            installedEntries = installedEntries,
                            filter = debouncedQuery,
                            selectedRemoteId = selectedRemoteId,
                            selectedLocalId = selectedLocalId,
                            downloadStatesByRepository = downloadStatesByRepository,
                            onSelectRemote = onSelectRemote,
                            onSelectLocal = onSelectLocal,
                            onRetry = { remoteRefresh += 1 },
                            catalog = catalog,
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .weight(ModelHub.DETAIL_WEIGHT)
                            .fillMaxSize(),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        HubDetailPane(
                            tab = tab,
                            detailState = detailState,
                            selectedRemoteId = selectedRemoteId,
                            selectedFile = selectedFile,
                            onSelectFile = { selectedFileName = it.fileName },
                            modelScopeProbe = modelScopeProbe,
                            remoteEntry = remoteEntry,
                            remoteDownloadState = remoteDownloadState,
                            remoteInstalled = remoteInstalled,
                            downloadSource = source,
                            selectedLocal = selectedLocal,
                            installPath = selectedLocal?.let { manager.fileOf(it).absolutePath },
                            localSampling = selectedLocal?.let { entry ->
                                localModels.firstOrNull { it.modelId == entry.id }?.localSampling?.normalized()
                            },
                            onSamplingChange = { updated ->
                                selectedLocal?.let { writeLocalSampling(it, updated) }
                            },
                            onDownload = downloadModel,
                            onPause = pauseModel,
                            onDelete = deleteModel,
                            onDeleteLocal = deleteLocal,
                            onSetChatModel = setAsChatModel,
                            onSetEmbeddingModel = setAsEmbeddingModel,
                            onRetry = { detailRefresh += 1 },
                            onClearSelection = {
                                selectedRemoteId = null
                                selectedLocalId = null
                            },
                            catalog = catalog,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    HubListPane(
                        tab = tab,
                        remoteListState = remoteListState,
                        installedEntries = installedEntries,
                        filter = debouncedQuery,
                        selectedRemoteId = selectedRemoteId,
                        selectedLocalId = selectedLocalId,
                        downloadStatesByRepository = downloadStatesByRepository,
                        onSelectRemote = onSelectRemote,
                        onSelectLocal = onSelectLocal,
                        onRetry = { remoteRefresh += 1 },
                        catalog = catalog,
                    )
                }
            }
        }
    }

    // 详情 Sheet 与下载 Sheet 互斥：打开其一时关掉另一个。
    if (showRemoteSheet) {
        val sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
        ModalBottomSheet(
            onDismissRequest = { showRemoteSheet = false },
            sheetState = sheetState,
        ) {
            RemoteModelDetailPanel(
                state = detailState,
                selectedFile = selectedFile,
                onSelectFile = { selectedFileName = it.fileName },
                modelScopeProbe = modelScopeProbe,
                entry = remoteEntry,
                downloadState = remoteDownloadState,
                installed = remoteInstalled,
                downloadSource = source,
                onDownload = downloadModel,
                onPause = pauseModel,
                onDelete = deleteModel,
                onSetChatModel = setAsChatModel,
                onRetry = { detailRefresh += 1 },
                catalog = catalog,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.9f),
            )
        }
    }

    if (showLocalSheet && selectedLocal != null) {
        val sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
        ModalBottomSheet(
            onDismissRequest = { showLocalSheet = false },
            sheetState = sheetState,
        ) {
            LocalModelDetailPanel(
                entry = selectedLocal,
                installPath = manager.fileOf(selectedLocal).absolutePath,
                catalog = catalog,
                onDelete = { deleteLocal(selectedLocal) },
                onSetChatModel = { setAsChatModel(selectedLocal) },
                onSetEmbeddingModel = { setAsEmbeddingModel(selectedLocal) },
                sampling = localModels.firstOrNull { it.modelId == selectedLocal.id }?.localSampling?.normalized(),
                onSamplingChange = { updated -> writeLocalSampling(selectedLocal, updated) },
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.85f),
            )
        }
    }

    if (showDownloads) {
        LocalModelDownloadsSheet(
            tasks = downloadTasks,
            catalog = catalog,
            downloadSource = source,
            onDismiss = { showDownloads = false },
            onPause = pauseModel,
            onResume = downloadModel,
            onDelete = deleteModel,
        )
    }
}

/*
 * ---------------------------------------------------------------------------------------------
 * 以下为「本地模型 4 项」任务独立追加的区块（引擎版本条目），不改动上方既有页面结构。
 * ---------------------------------------------------------------------------------------------
 */

/**
 * llama.cpp 引擎版本与更新检查条目。
 *
 * **如实说明无法热更新**：llama.cpp 通过 CMake `add_subdirectory` + `BUILD_SHARED_LIBS OFF`
 * 静态编进 `libllamacpp_jni.so`，与 App 原生库是同一个二进制文件，App 内没有任何替换途径。
 * 因此这里只展示：
 * - 内置版本（[LlamaCppEngineVersion]，真值来自 `ai/src/main/cpp/UPSTREAM.md`，有单测防漂移）；
 * - 镜像（GitCode，官方 GitHub 在获取子模块时不可达）上最新 release tag 的比对结果；
 * - 若有新版本或同名 tag 被重打，明确提示「需要更新 App 版本」，不提供假升级按钮。
 * 检查失败显示失败原因，绝不显示成「已是最新」。
 */
@Composable
internal fun LocalEngineVersionCard(modifier: Modifier = Modifier) {
    val client: OkHttpClient = koinInject()
    val checker = remember(client) { LlamaCppReleaseChecker(client) }
    var status by remember { mutableStateOf<LlamaCppUpdateStatus?>(null) }
    var checking by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        checking = true
        status = checker.check()
        checking = false
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.model_hub_engine_title),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                if (!checking) {
                    TextButton(onClick = { attempt += 1 }) {
                        Text(stringResource(R.string.model_hub_engine_check_again))
                    }
                }
            }
            Text(
                text = stringResource(
                    R.string.model_hub_engine_installed,
                    LlamaCppEngineVersion.TAG,
                    LlamaCppEngineVersion.shortCommit,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val current = status
            Text(
                text = when {
                    checking || current == null -> stringResource(R.string.model_hub_engine_checking)
                    current is LlamaCppUpdateStatus.UpToDate ->
                        stringResource(R.string.model_hub_engine_up_to_date, current.latestTag)
                    current is LlamaCppUpdateStatus.UpdateAvailable && current.tagRepointed ->
                        stringResource(
                            R.string.model_hub_engine_tag_repointed,
                            current.latestTag,
                            current.latestCommit.take(12),
                            LlamaCppEngineVersion.shortCommit,
                        )
                    current is LlamaCppUpdateStatus.UpdateAvailable ->
                        stringResource(R.string.model_hub_engine_update_available, current.latestTag)
                    current is LlamaCppUpdateStatus.Failed ->
                        stringResource(R.string.model_hub_engine_check_failed, current.message)
                    else -> ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (current is LlamaCppUpdateStatus.Failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}
