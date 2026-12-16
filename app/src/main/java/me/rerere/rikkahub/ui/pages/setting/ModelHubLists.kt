package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert02
import me.rerere.rikkahub.R
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.datastore.refreshLocalProviderModels
import me.rerere.rikkahub.data.localmodels.LocalModelDownloadManager
import me.rerere.rikkahub.data.localmodels.LocalModelEntry
import me.rerere.rikkahub.data.localmodels.LocalModelSource
import me.rerere.rikkahub.data.localmodels.RemoteModelCatalog
import me.rerere.rikkahub.data.localmodels.RemoteModelFile
import me.rerere.rikkahub.data.localmodels.RemoteModelSummary
import me.rerere.rikkahub.data.localmodels.totalByteSize

/** 列表卡片选中态描边宽度；1dp 的 primary 描边是顾问指定的选中样式。 */
private val SelectedBorderWidth = 1.dp

/**
 * 发现页列表状态。
 *
 * 必须区分三种“没有内容”的情况，否则用户看不出该重试还是该换关键词：
 * - [Ready] 且 `items` 为空 = 该源能搜，但确实没有匹配；
 * - [Error] = 请求失败，可以重试；
 * - 该源不支持搜索的情况由 [LocalModelsPage] 直接渲染成说明文案，不会走到这里。
 */
internal sealed interface RemoteListState {
    data object Loading : RemoteListState
    data class Ready(val items: List<RemoteModelSummary>) : RemoteListState
    data class Error(val message: String?) : RemoteListState
}

/**
 * 作者头像。
 *
 * 依次尝试 [RemoteModelCatalog.authorAvatarCandidates] 给出的候选 URL。接口返回的 `avatarUrl`
 * 一律指向国内不可达的 `cdn-avatars.huggingface.co`，catalog 已把同路径的
 * `cdn-avatars.hf-mirror.com` 镜像排在首位，因此正常情况下第一个候选即可加载成功；
 * 全部失败时回退「首字母圆章」，不再用应用图标裁切。
 */
@Composable
internal fun ModelAvatar(
    author: String,
    catalog: RemoteModelCatalog,
    size: Dp,
    modifier: Modifier = Modifier,
    /**
     * 结果自带的头像地址（目前只有 ModelScope 的 `Avatar` 字段提供）。
     * 非空时直接用它，不再走 HF 的作者头像接口与镜像改写——ModelScope 的头像主机
     * `resouces.modelscope.cn` 国内可直连（域名就是少一个 r）。
     */
    avatarUrl: String? = null,
) {
    var attempt by remember(author, avatarUrl) { mutableIntStateOf(0) }
    val candidates by produceState<List<String>>(initialValue = emptyList(), author, catalog, avatarUrl) {
        value = if (!avatarUrl.isNullOrBlank()) {
            listOf(avatarUrl)
        } else if (author.isBlank()) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) { catalog.authorAvatarCandidates(author) }
        }
    }
    val url = candidates.getOrNull(attempt)
    if (url == null) {
        ModelAvatarFallback(author = author, size = size, modifier = modifier)
    } else {
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onError = {
                // 换下一个候选；全部用完时 url == null 自然回退到首字母圆章。
                if (attempt < candidates.lastIndex) attempt += 1
            },
            modifier = modifier
                .size(size)
                .clip(CircleShape),
        )
    }
}

/** 首字母圆章：作者名首字母 + 主题色圆底，加载失败时的稳定回退。 */
@Composable
private fun ModelAvatarFallback(
    author: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val initial = remember(author) {
        author.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString()
    }
    Surface(
        modifier = modifier.size(size),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = initial ?: "?",
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

/**
 * 发现页列表：加载 / 空 / 失败 + 重试 / 有数据四态。
 *
 * [downloadStatesByRepository] 的 key 是**远端仓库名**（[RemoteModelSummary.id]，如
 * `handy-computer/Qwen3-ASR-0.6B-gguf`），不是 [LocalModelEntry.id]。下载管理器按 entry id
 * 记录状态，从「发现」下载时 entry id 形如 `remote-<safeName>-<sha 前 12 位>`，两者不相等；
 * 由 [pickRepositoryDownloadStates] 在页面层完成这次换键，卡片才能显示内联进度。
 */
@Composable
internal fun DiscoverList(
    state: RemoteListState,
    selectedId: String?,
    onSelect: (RemoteModelSummary) -> Unit,
    onRetry: () -> Unit,
    downloadStatesByRepository: Map<String, LocalModelDownloadManager.DownloadState>,
    catalog: RemoteModelCatalog,
    modifier: Modifier = Modifier,
) {
    when (state) {
        RemoteListState.Loading -> HubLoadingState(modifier)
        is RemoteListState.Error -> HubErrorState(
            message = state.message,
            onRetry = onRetry,
            modifier = modifier,
        )
        is RemoteListState.Ready -> {
            if (state.items.isEmpty()) {
                HubEmptyState(
                    title = stringResource(R.string.model_hub_search_empty),
                    hint = stringResource(R.string.model_hub_search_empty_hint),
                    modifier = modifier,
                )
            } else {
                LazyColumn(
                    modifier = modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.items, key = { it.id }) { summary ->
                        RemoteModelCard(
                            summary = summary,
                            selected = summary.id == selectedId,
                            onClick = { onSelect(summary) },
                            downloadState = downloadStatesByRepository[summary.id],
                            catalog = catalog,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 发现页卡片。
 *
 * [downloadState] 只对「已经点过下载」的条目非空；下载中直接在卡片里内联进度条，
 * 不必打开详情或下载面板就能看到进度。
 */
@Composable
internal fun RemoteModelCard(
    summary: RemoteModelSummary,
    selected: Boolean,
    onClick: () -> Unit,
    downloadState: LocalModelDownloadManager.DownloadState?,
    catalog: RemoteModelCatalog,
) {
    val updatedDate = formatModelDate(summary.updatedAt)
    val stats = stringResource(
        R.string.model_hub_stats,
        formatModelCount(summary.downloads),
        formatModelCount(summary.likes),
    )
    val meta = if (updatedDate != null) {
        "$stats · " + stringResource(R.string.model_hub_updated, updatedDate)
    } else {
        stats
    }
    val ui = downloadUiState(downloadState)
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.selectedBorder() else Modifier),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ModelAvatar(
                    author = summary.author,
                    catalog = catalog,
                    size = 32.dp,
                    avatarUrl = summary.avatarUrl,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = summary.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = summary.author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (ui.isActive) {
                InlineDownloadStrip(state = downloadState, ui = ui)
            }
        }
    }
}

/** 卡片内联进度：下载中 / 暂停 / 校验中。 */
@Composable
private fun InlineDownloadStrip(
    state: LocalModelDownloadManager.DownloadState?,
    ui: HubDownloadUiState,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val progress = ui.progress
        if (progress == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
        val percent = hubProgressPercent(ui.progress)
        Text(
            text = buildString {
                append(stringResource(ui.phase.labelRes()))
                if (percent != null) {
                    append(' ')
                    append(stringResource(R.string.model_hub_progress_percent, percent))
                }
                if (state != null) {
                    append(" · ")
                    append(formatModelBytes(state.downloadedBytes))
                    append(" / ")
                    append(formatModelBytes(state.totalBytes))
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 本机页列表：只有空态与有数据两态（本机数据来自本地扫描，没有网络失败）。 */
@Composable
internal fun InstalledModelList(
    entries: List<LocalModelEntry>,
    filter: String,
    selectedId: String?,
    onSelect: (LocalModelEntry) -> Unit,
    catalog: RemoteModelCatalog,
    modifier: Modifier = Modifier,
) {
    val needle = filter.trim()
    val filtered = remember(entries, needle) {
        if (needle.isEmpty()) {
            entries
        } else {
            entries.filter { entry ->
                entry.displayName.contains(needle, ignoreCase = true) ||
                    entry.repository.contains(needle, ignoreCase = true) ||
                    entry.fileName.contains(needle, ignoreCase = true)
            }
        }
    }
    if (filtered.isEmpty()) {
        HubEmptyState(
            title = stringResource(
                if (needle.isEmpty()) R.string.model_hub_local_empty else R.string.model_hub_search_empty
            ),
            hint = stringResource(
                if (needle.isEmpty()) R.string.model_hub_local_empty_hint else R.string.model_hub_search_empty_hint
            ),
            modifier = modifier,
        )
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(filtered, key = { it.id }) { entry ->
            InstalledModelCard(
                entry = entry,
                selected = entry.id == selectedId,
                onClick = { onSelect(entry) },
                catalog = catalog,
            )
        }
    }
}

@Composable
internal fun InstalledModelCard(
    entry: LocalModelEntry,
    selected: Boolean,
    onClick: () -> Unit,
    catalog: RemoteModelCatalog,
) {
    val kindLabel = stringResource(entry.kind.labelRes())
    val summary = buildString {
        append(quantLabelOf(entry.fileName) ?: entry.fileName)
        append(" · ")
        append(formatModelBytes(entry.totalByteSize()))
        append(" · ")
        append(kindLabel)
    }
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.selectedBorder() else Modifier),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ModelAvatar(
                author = entry.repository.substringBefore('/'),
                catalog = catalog,
                size = 32.dp,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 列表加载态。 */
@Composable
internal fun HubLoadingState(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

/** 列表空态。 */
@Composable
internal fun HubEmptyState(
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 列表错误态：说明原因并给重试入口。 */
@Composable
internal fun HubErrorState(
    message: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = HugeIcons.Alert02,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.model_hub_search_failed),
            style = MaterialTheme.typography.titleSmall,
        )
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onRetry) {
            Text(stringResource(R.string.model_hub_retry))
        }
    }
}

/** 选中卡片 1dp primary 描边。 */
@Composable
private fun Modifier.selectedBorder(): Modifier = this.then(
    Modifier.border(
        width = SelectedBorderWidth,
        color = MaterialTheme.colorScheme.primary,
        shape = RoundedCornerShape(12.dp),
    )
)

/** 无内容占位（详情面板未选中时）。 */
@Composable
internal fun HubPlaceholder(
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (action != null) {
            Spacer(Modifier.height(8.dp))
            action()
        }
    }
}

/** 详情面板底部的「清除选中」入口，宽屏分栏时用。 */
@Composable
internal fun HubClearSelectionButton(onClear: () -> Unit) {
    TextButton(onClick = onClear) {
        Text(stringResource(R.string.model_hub_clear_selection))
    }
}

/**
 * 列表区（宽窄屏共用同一份实现，只由外层决定 modifier）。
 *
 * [downloadStatesByRepository] 按**远端仓库名**索引（见 [DiscoverList] 的说明）；
 * 「本机」Tab 的 [InstalledModelList] 不显示下载进度，因此这里不接收按 entry id 索引的状态表，
 * 避免把两套 key 语义混进同一个参数。
 */
@Composable
internal fun HubListPane(
    tab: ModelHubTab,
    remoteListState: RemoteListState,
    installedEntries: List<LocalModelEntry>,
    filter: String,
    selectedRemoteId: String?,
    selectedLocalId: String?,
    downloadStatesByRepository: Map<String, LocalModelDownloadManager.DownloadState>,
    onSelectRemote: (RemoteModelSummary) -> Unit,
    onSelectLocal: (LocalModelEntry) -> Unit,
    onRetry: () -> Unit,
    catalog: RemoteModelCatalog,
) {
    if (tab == ModelHubTab.DISCOVER) {
        DiscoverList(
            state = remoteListState,
            selectedId = selectedRemoteId,
            onSelect = onSelectRemote,
            onRetry = onRetry,
            downloadStatesByRepository = downloadStatesByRepository,
            catalog = catalog,
        )
    } else {
        InstalledModelList(
            entries = installedEntries,
            filter = filter,
            selectedId = selectedLocalId,
            onSelect = onSelectLocal,
            catalog = catalog,
        )
    }
}

/** 详情区（宽窄屏共用同一份实现，只由外层决定 modifier）。 */
@Composable
internal fun HubDetailPane(
    tab: ModelHubTab,
    detailState: RemoteDetailState,
    selectedRemoteId: String?,
    selectedFile: RemoteModelFile?,
    onSelectFile: (RemoteModelFile) -> Unit,
    modelScopeProbe: SourceProbe,
    remoteEntry: LocalModelEntry?,
    remoteDownloadState: LocalModelDownloadManager.DownloadState?,
    remoteInstalled: Boolean,
    downloadSource: LocalModelSource,
    selectedLocal: LocalModelEntry?,
    installPath: String?,
    onDownload: (LocalModelEntry) -> Unit,
    onPause: (LocalModelEntry) -> Unit,
    onDelete: (LocalModelEntry) -> Unit,
    onDeleteLocal: (LocalModelEntry) -> Unit,
    onSetChatModel: (LocalModelEntry) -> Unit,
    onSetEmbeddingModel: (LocalModelEntry) -> Unit,
    onRetry: () -> Unit,
    onClearSelection: () -> Unit,
    catalog: RemoteModelCatalog,
    modifier: Modifier = Modifier,
    /** 选中本地模型的采样参数（来自 settings 里 LOCAL_LLAMA_CPP Provider 的 Model）。 */
    localSampling: me.rerere.ai.provider.providers.local.LocalSamplingSettings? = null,
    onSamplingChange: (me.rerere.ai.provider.providers.local.LocalSamplingSettings) -> Unit = {},
) {
    Column(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            if (selectedRemoteId != null || selectedLocal != null) {
                HubClearSelectionButton(onClear = onClearSelection)
            }
        }
        if (tab == ModelHubTab.DISCOVER) {
            RemoteModelDetailPanel(
                state = if (selectedRemoteId == null) RemoteDetailState.Idle else detailState,
                selectedFile = selectedFile,
                onSelectFile = onSelectFile,
                modelScopeProbe = modelScopeProbe,
                entry = remoteEntry,
                downloadState = remoteDownloadState,
                installed = remoteInstalled,
                downloadSource = downloadSource,
                onDownload = onDownload,
                onPause = onPause,
                onDelete = onDelete,
                onSetChatModel = onSetChatModel,
                onRetry = onRetry,
                catalog = catalog,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (selectedLocal == null || installPath == null) {
            HubPlaceholder(
                title = stringResource(R.string.model_hub_local_detail_empty),
                hint = stringResource(R.string.model_hub_local_detail_empty_hint),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            LocalModelDetailPanel(
                entry = selectedLocal,
                installPath = installPath,
                catalog = catalog,
                onDelete = { onDeleteLocal(selectedLocal) },
                onSetChatModel = { onSetChatModel(selectedLocal) },
                onSetEmbeddingModel = { onSetEmbeddingModel(selectedLocal) },
                sampling = localSampling,
                onSamplingChange = onSamplingChange,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * 把已安装的本地模型设为「当前聊天模型」。
 *
 * 步骤必须按这个顺序，否则从「发现」页下载的 `remote-*` 条目会匹配不到：
 * 1. [SettingsStore.refreshLocalProviderModels] 让 LocalModelProvider 重新枚举注册表里的条目；
 * 2. 在 `backend == LOCAL_LLAMA_CPP` 的 provider 里按 `modelId` 找 Model；
 * 3. 写入全局 [Settings.chatModelId] 与当前角色的 `chatModelId`。
 *
 * 角色自己固定了别的模型时不会被这里静默覆盖：只在当前角色本来就用全局模型时同步，
 * 其余情况保留角色设置，由提示文案说明。
 */
internal suspend fun applyLocalChatModel(
    entry: LocalModelEntry,
    settingsStore: SettingsStore,
    providerManager: ProviderManager,
): LocalModelApplyResult = applyLocalModel(
    entry = entry,
    expectedType = ModelType.CHAT,
    settingsStore = settingsStore,
    providerManager = providerManager,
)

/**
 * 把已安装的本地嵌入模型设为当前角色的记忆向量模型（[Assistant.memoryEmbeddingModelId]）。
 *
 * 与聊天模型不同，向量模型是角色级设置，不写全局设置；切换对下一个 embedding 请求生效。
 */
internal suspend fun applyLocalEmbeddingModel(
    entry: LocalModelEntry,
    settingsStore: SettingsStore,
    providerManager: ProviderManager,
): LocalModelApplyResult = applyLocalModel(
    entry = entry,
    expectedType = ModelType.EMBEDDING,
    settingsStore = settingsStore,
    providerManager = providerManager,
)

private suspend fun applyLocalModel(
    entry: LocalModelEntry,
    expectedType: ModelType,
    settingsStore: SettingsStore,
    providerManager: ProviderManager,
): LocalModelApplyResult {
    settingsStore.refreshLocalProviderModels(providerManager)
    val settings = settingsStore.settingsFlow.value
    val model = settings.providers
        .filterIsInstance<ProviderSetting.OpenAI>()
        .filter { it.backend == ProviderBackend.LOCAL_LLAMA_CPP }
        .flatMap { it.models }
        .firstOrNull { it.modelId == entry.id && it.type == expectedType }
        ?: return LocalModelApplyResult.NotFound
    return applyLocalModel(model, expectedType, settingsStore)
}

/** 直接写入某个已解析出的本地模型：调用方已经通过选择器拿到了 [Model]（可能来自注册表而非静态目录）。 */
internal suspend fun applyLocalModel(
    model: Model,
    expectedType: ModelType,
    settingsStore: SettingsStore,
): LocalModelApplyResult {
    if (model.type != expectedType) return LocalModelApplyResult.NotFound
    val settings = settingsStore.settingsFlow.value
    val assistant = settings.getCurrentAssistant()
    // IMAGE 目前没有对应的本地角色设置项。必须显式返回 NotFound，
    // 不能把未修改的设置写回去再报 Applied——那会让按钮「点了成功但什么都没变」。
    if (expectedType != ModelType.CHAT && expectedType != ModelType.EMBEDDING) {
        return LocalModelApplyResult.NotFound
    }
    // 只写这一处差异：整份写回会盖掉这期间别处的并发修改（[SettingsStore.update] 的约定）。
    settingsStore.update { latest ->
        when (expectedType) {
            ModelType.CHAT -> latest.copy(
                chatModelId = model.id,
                assistants = latest.assistants.map { current ->
                    if (current.id == assistant.id) current.copy(chatModelId = model.id) else current
                },
            )
            else -> latest.copy(
                assistants = latest.assistants.map { current ->
                    if (current.id == assistant.id) current.copy(memoryEmbeddingModelId = model.id) else current
                },
            )
        }
    }
    return LocalModelApplyResult.Applied
}

/** 本地模型设为某一角色后的结果，由页面翻译成文案。 */
internal enum class LocalModelApplyResult { Applied, NotFound }

/** 下载任务排序：进行中在上，已结束在下。 */
internal fun phaseOrder(phase: LocalModelDownloadManager.Phase): Int = when (phase) {
    LocalModelDownloadManager.Phase.DOWNLOADING -> 0
    LocalModelDownloadManager.Phase.VERIFYING -> 1
    LocalModelDownloadManager.Phase.PAUSED -> 2
    LocalModelDownloadManager.Phase.FAILED -> 3
    LocalModelDownloadManager.Phase.INSTALLED -> 4
    LocalModelDownloadManager.Phase.IDLE -> 5
}

/**
 * 把按 [LocalModelEntry.id] 索引的下载状态表换成按**远端仓库名**索引，供「发现」列表卡片使用。
 *
 * 为什么需要这次换键：`LocalModelDownloadManager` 用 entry id 记录状态，而从「发现」下载时
 * [buildRemoteEntry] 生成的 id 是 `remote-<safeName>-<sha 前 12 位>`（目录里命中时则是目录条目 id），
 * 与 [RemoteModelSummary.id]（远端仓库名）永不相等。直接用 `states[summary.id]` 取不到任何状态，
 * 卡片内联进度条就永远不渲染。这里通过 entry 的 `repository` 字段把两者接上。
 *
 * 同一仓库可能有多个文件（不同量化）各自下载，而一个卡片只能显示一条进度，所以必须确定性地
 * 选出一条：先比 [downloadSelectionPriority]（DOWNLOADING 最优先，其次 VERIFYING、PAUSED、FAILED），
 * 同优先级再比 `downloadedBytes`（大者胜，代表进度更靠前）；两者都相同则比 entry id，
 * 保证结果不依赖 `Map` 的遍历顺序，也不会在多文件时随机跳动。
 *
 * 只保留在 [entries] 里查得到仓库名的状态：查不到的 id 直接丢弃，不产生幽灵 key。
 */
internal fun pickRepositoryDownloadStates(
    states: Map<String, LocalModelDownloadManager.DownloadState>,
    entries: Map<String, LocalModelEntry>,
): Map<String, LocalModelDownloadManager.DownloadState> {
    val picked = HashMap<String, Pair<LocalModelEntry, LocalModelDownloadManager.DownloadState>>()
    for ((id, state) in states) {
        val entry = entries[id] ?: continue
        val repository = entry.repository.takeIf { it.isNotBlank() } ?: continue
        val current = picked[repository]
        if (current == null || isBetterDownloadState(entry, state, current.first, current.second)) {
            picked[repository] = entry to state
        }
    }
    return picked.mapValues { (_, value) -> value.second }
}

/**
 * 同仓库多文件时判断 [candidate] 是否应取代 [incumbent]。
 *
 * 优先级见 [downloadSelectionPriority]；相同时取 `downloadedBytes` 更大者；再相同则取 id 字典序更小者，
 * 让结果与遍历顺序无关。
 */
private fun isBetterDownloadState(
    candidateEntry: LocalModelEntry,
    candidateState: LocalModelDownloadManager.DownloadState,
    incumbentEntry: LocalModelEntry,
    incumbentState: LocalModelDownloadManager.DownloadState,
): Boolean {
    val candidatePriority = downloadSelectionPriority(candidateState)
    val incumbentPriority = downloadSelectionPriority(incumbentState)
    if (candidatePriority != incumbentPriority) return candidatePriority < incumbentPriority
    if (candidateState.downloadedBytes != incumbentState.downloadedBytes) {
        return candidateState.downloadedBytes > incumbentState.downloadedBytes
    }
    return candidateEntry.id < incumbentEntry.id
}

/**
 * 「发现」卡片选择显示哪条进度时的优先级，数值越小越优先。
 *
 * 与 [phaseOrder] 分开：后者是下载面板的任务排序（INSTALLED 排在 FAILED 之后、IDLE 最后），
 * 这里是卡片上「该显示谁的进度」，只关心还在推进或用户需要知道的那一条。
 * `downloading` 兜底与 [downloadUiState] 一致：状态刚发布时 phase 可能还是 IDLE。
 */
private fun downloadSelectionPriority(state: LocalModelDownloadManager.DownloadState): Int = when {
    state.phase == LocalModelDownloadManager.Phase.DOWNLOADING -> 0
    state.phase == LocalModelDownloadManager.Phase.VERIFYING -> 1
    state.phase == LocalModelDownloadManager.Phase.PAUSED -> 2
    state.phase == LocalModelDownloadManager.Phase.FAILED -> 3
    state.downloading -> 0
    else -> 4
}
