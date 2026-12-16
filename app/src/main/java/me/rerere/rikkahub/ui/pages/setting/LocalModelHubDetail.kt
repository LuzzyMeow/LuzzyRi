package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.providers.local.LocalSamplingSettings
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.localmodels.LocalModelCatalog
import me.rerere.rikkahub.data.localmodels.LocalModelDownloadManager
import me.rerere.rikkahub.data.localmodels.LocalModelEntry
import me.rerere.rikkahub.data.localmodels.LocalModelKind
import me.rerere.rikkahub.data.localmodels.LocalModelSamplingAdvisor
import me.rerere.rikkahub.data.localmodels.LocalModelSamplingRecommendation
import me.rerere.rikkahub.data.localmodels.LocalSamplingRecommendationSource
import me.rerere.rikkahub.data.localmodels.LocalModelSource
import me.rerere.rikkahub.data.localmodels.RemoteModelCatalog
import me.rerere.rikkahub.data.localmodels.RemoteModelDetail
import me.rerere.rikkahub.data.localmodels.RemoteModelFile
import me.rerere.rikkahub.data.localmodels.totalByteSize
import me.rerere.rikkahub.data.localmodels.urlFor
import java.io.File
import java.util.Locale

/** 详情页右侧/底部面板的加载状态，列表与详情都由页面统一持有。 */
internal sealed interface RemoteDetailState {
    data object Idle : RemoteDetailState
    data object Loading : RemoteDetailState
    data class Ready(val detail: RemoteModelDetail) : RemoteDetailState
    data object Failed : RemoteDetailState
}

/** ModelScope 仓库探测结果：hf-mirror 与 HuggingFace 是 HF 同仓库，不用探测。 */
internal enum class SourceProbe { PROBING, AVAILABLE, UNAVAILABLE }

internal object ModelHub {
    const val WIDE_BREAKPOINT_DP = 720

    /** 列表 0.45 / 详情 0.55 的左右分栏比例。 */
    const val LIST_WEIGHT = 0.45f
    const val DETAIL_WEIGHT = 0.55f
}

internal fun formatModelBytes(bytes: Long): String = when {
    bytes <= 0L -> "—"
    bytes >= 1_000_000_000L -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    else -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
}

internal fun formatModelCount(count: Long): String = when {
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
    count >= 1_000L -> String.format(Locale.US, "%.1fk", count / 1_000.0)
    else -> count.toString()
}

/** 远端更新时间只取日期部分，保留 ISO 时间串原样，不在列表里做时区换算。 */
internal fun formatModelDate(value: String?): String? =
    value?.takeIf { it.isNotBlank() }?.take(10)

private val QUANT_PATTERNS = listOf(
    Regex("(?i)(?:^|[-_.])(UD-Q[0-9]+_[A-Z0-9]+(?:_[A-Z0-9]+)?)(?=[-_.]|$)"),
    Regex("(?i)(?:^|[-_.])(IQ[0-9]+_[A-Z0-9]+)(?=[-_.]|$)"),
    Regex("(?i)(?:^|[-_.])(Q[0-9]+_[A-Z0-9]+(?:_[A-Z0-9]+)?)(?=[-_.]|$)"),
)

/** 从 GGUF 文件名解析量化标签（Q4_K_M / Q8_0 / UD-Q4_K_M…），解析失败返回 null。 */
internal fun quantLabelOf(fileName: String): String? =
    QUANT_PATTERNS.firstNotNullOfOrNull { pattern ->
        pattern.find(fileName)?.groupValues?.getOrNull(1)?.uppercase()
    }

/**
 * 把远程详情里的一个 GGUF 文件构造成可下载/可校验的 [LocalModelEntry]。
 * 目录里已有同仓库、同文件名、同 SHA-256 的条目时优先复用目录条目，
 * 这样从“发现”安装的目录模型也会出现在“本机”列表并参与 Provider 同步。
 *
 * revision / huggingFaceRevision 是仓库分支或提交（用于拼 resolve URL），
 * sha256 是文件内容哈希（下载完成后校验用），两者不可混用；仓库 revision
 * 缺失时回退 main，文件 SHA-256 或体积缺失时返回 null，页面据此禁用下载。
 */
internal fun buildRemoteEntry(
    detail: RemoteModelDetail,
    file: RemoteModelFile,
    modelScopeAvailable: Boolean,
): LocalModelEntry? {
    val sha = file.sha256?.takeIf { it.isNotBlank() } ?: return null
    val size = file.byteSize?.takeIf { it > 0L } ?: return null
    LocalModelCatalog.models.firstOrNull {
        it.repository == detail.id && it.fileName == file.fileName && it.sha256.equals(sha, ignoreCase = true)
    }?.let { return it }

    val quant = file.quantLabel ?: quantLabelOf(file.fileName)
    val safeName = file.fileName
        .substringBeforeLast('.')
        .replace(Regex("[^A-Za-z0-9._-]"), "-")
        .lowercase()
    val id = "remote-$safeName-${sha.take(12)}"
    val displayName = if (quant.isNullOrBlank()) detail.name else "${detail.name} ($quant)"
    val repositoryRevision = detail.revision?.takeIf { it.isNotBlank() } ?: "main"
    return LocalModelEntry(
        id = id,
        displayName = displayName,
        description = "${detail.author}/${detail.name}",
        repository = detail.id,
        revision = repositoryRevision,
        fileName = file.fileName,
        sha256 = sha,
        byteSize = size,
        license = detail.license ?: "unknown",
        languages = emptyList(),
        tags = detail.tags,
        kind = inferRemoteKind(detail),
        verified = true,
        modelScopeRepository = if (modelScopeAvailable) detail.id else null,
        modelScopeRevision = "master",
        huggingFaceRevision = repositoryRevision,
    )
}

/**
 * 远端条目的类型跟随目录里同一仓库的声明。
 *
 * 类型是仓库的属性而不是某个量化文件的属性：`Qwen/Qwen3-Embedding-0.6B-GGUF` 的所有量化都是
 * 嵌入模型。原实现一律按 [LocalModelKind.CHAT] 构造，导致从「发现」页下载非目录命中的量化版本
 * 后拿不到「设为记忆向量模型」入口（只有 repository + fileName + sha256 三者全等才命中目录条目）。
 * 目录里没有这个仓库时仍按聊天模型处理，因为发现页下载的绝大多数是聊天模型。
 */
internal fun inferRemoteKind(detail: RemoteModelDetail): LocalModelKind =
    LocalModelCatalog.models.firstOrNull { it.repository == detail.id }?.kind
        ?: LocalModelKind.CHAT

/**
 * 远端模型详情面板。宽屏右栏与窄屏底部弹层共用这一份实现，只由调用方传 modifier。
 */
@Composable
internal fun RemoteModelDetailPanel(
    state: RemoteDetailState,
    selectedFile: RemoteModelFile?,
    onSelectFile: (RemoteModelFile) -> Unit,
    modelScopeProbe: SourceProbe,
    entry: LocalModelEntry?,
    downloadState: LocalModelDownloadManager.DownloadState?,
    installed: Boolean,
    downloadSource: LocalModelSource,
    onDownload: (LocalModelEntry) -> Unit,
    onPause: (LocalModelEntry) -> Unit,
    onDelete: (LocalModelEntry) -> Unit,
    onSetChatModel: (LocalModelEntry) -> Unit,
    onRetry: () -> Unit,
    catalog: RemoteModelCatalog,
    modifier: Modifier = Modifier,
) {
    when (state) {
        RemoteDetailState.Idle -> HubPlaceholder(
            title = stringResource(R.string.model_hub_detail_empty),
            hint = stringResource(R.string.model_hub_detail_empty_hint),
            modifier = modifier,
        )
        RemoteDetailState.Loading -> Box(modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        RemoteDetailState.Failed -> Column(
            modifier = modifier.padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.model_hub_detail_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.model_hub_retry))
            }
        }
        is RemoteDetailState.Ready -> RemoteModelDetailContent(
            detail = state.detail,
            selectedFile = selectedFile,
            onSelectFile = onSelectFile,
            modelScopeProbe = modelScopeProbe,
            entry = entry,
            downloadState = downloadState,
            installed = installed,
            downloadSource = downloadSource,
            onDownload = onDownload,
            onPause = onPause,
            onDelete = onDelete,
            onSetChatModel = onSetChatModel,
            catalog = catalog,
            modifier = modifier,
        )
    }
}

@Composable
private fun RemoteModelDetailContent(
    detail: RemoteModelDetail,
    selectedFile: RemoteModelFile?,
    onSelectFile: (RemoteModelFile) -> Unit,
    modelScopeProbe: SourceProbe,
    entry: LocalModelEntry?,
    downloadState: LocalModelDownloadManager.DownloadState?,
    installed: Boolean,
    downloadSource: LocalModelSource,
    onDownload: (LocalModelEntry) -> Unit,
    onPause: (LocalModelEntry) -> Unit,
    onDelete: (LocalModelEntry) -> Unit,
    onSetChatModel: (LocalModelEntry) -> Unit,
    catalog: RemoteModelCatalog,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DetailHeader(detail, catalog)
            if (detail.tags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    detail.tags.take(12).forEach { tag -> HubTag(tag) }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(
                        R.string.model_hub_license_value,
                        detail.license ?: stringResource(R.string.model_hub_unknown),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val updatedDate = formatModelDate(detail.lastModified)
                Text(
                    text = if (updatedDate != null) {
                        stringResource(R.string.model_hub_updated, updatedDate)
                    } else {
                        stringResource(R.string.model_hub_updated_unknown)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            GgufFileSelector(
                files = detail.ggufFiles,
                selectedFile = selectedFile,
                onSelectFile = onSelectFile,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.model_hub_source_availability),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val selectedEntry = entry
                    LocalModelSource.entries.forEach { source ->
                        SourceChip(
                            label = stringResource(source.labelRes()),
                            state = sourceStateOf(source, selectedEntry, modelScopeProbe),
                            selected = source == downloadSource,
                        )
                    }
                }
            }
            Text(
                text = stringResource(R.string.model_hub_readme),
                style = MaterialTheme.typography.labelLarge,
            )
            // README 是 untrusted 内容：只做纯文本展示，不解析 Markdown / HTML。
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SelectionContainer {
                    Text(
                        text = detail.description.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.model_hub_readme_empty),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        DetailActionBar(
            detail = detail,
            selectedFile = selectedFile,
            entry = entry,
            downloadState = downloadState,
            installed = installed,
            onDownload = onDownload,
            onPause = onPause,
            onDelete = onDelete,
            onSetChatModel = onSetChatModel,
        )
    }
}

/** 该条目在某个源上有没有地址；ModelScope 还要叠加仓库探测结果。 */
private fun sourceStateOf(
    source: LocalModelSource,
    entry: LocalModelEntry?,
    modelScopeProbe: SourceProbe,
): SourceProbe = when {
    entry == null -> SourceProbe.PROBING
    source == LocalModelSource.MODEL_SCOPE && modelScopeProbe != SourceProbe.AVAILABLE ->
        SourceProbe.UNAVAILABLE
    entry.urlFor(source) == null -> SourceProbe.UNAVAILABLE
    else -> SourceProbe.AVAILABLE
}

@Composable
private fun DetailHeader(detail: RemoteModelDetail, catalog: RemoteModelCatalog) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ModelAvatar(
            author = detail.author,
            catalog = catalog,
            size = 40.dp,
            avatarUrl = detail.avatarUrl,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = detail.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.model_hub_by_author, detail.author),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(
                    R.string.model_hub_stats,
                    formatModelCount(detail.downloads),
                    formatModelCount(detail.likes),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GgufFileSelector(
    files: List<RemoteModelFile>,
    selectedFile: RemoteModelFile?,
    onSelectFile: (RemoteModelFile) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.model_hub_files),
            style = MaterialTheme.typography.labelLarge,
        )
        if (files.isEmpty()) {
            Text(
                text = stringResource(R.string.model_hub_no_gguf_files),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Box {
                OutlinedButton(
                    onClick = { expanded = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedFile?.fileName
                                ?: stringResource(R.string.model_hub_select_file),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val size = selectedFile?.byteSize
                        Text(
                            text = if (size != null && size > 0L) {
                                formatModelBytes(size)
                            } else {
                                stringResource(R.string.model_hub_file_size_unknown)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    files.forEach { file ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = file.fileName,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val size = file.byteSize
                                    Text(
                                        text = if (size != null && size > 0L) {
                                            formatModelBytes(size)
                                        } else {
                                            stringResource(R.string.model_hub_file_size_unknown)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            onClick = {
                                expanded = false
                                onSelectFile(file)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceChip(label: String, state: SourceProbe, selected: Boolean) {
    val container = when {
        selected -> MaterialTheme.colorScheme.secondaryContainer
        state == SourceProbe.AVAILABLE -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val content = when (state) {
        SourceProbe.AVAILABLE -> MaterialTheme.colorScheme.onSecondaryContainer
        SourceProbe.PROBING -> MaterialTheme.colorScheme.onSurfaceVariant
        SourceProbe.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    }
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(50)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = label, style = MaterialTheme.typography.labelSmall)
            val suffix = when (state) {
                SourceProbe.AVAILABLE -> null
                SourceProbe.PROBING -> stringResource(R.string.model_hub_source_probing)
                SourceProbe.UNAVAILABLE -> stringResource(R.string.model_hub_source_unavailable)
            }
            if (suffix != null) {
                Text(text = suffix, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun HubTag(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun DetailActionBar(
    detail: RemoteModelDetail,
    selectedFile: RemoteModelFile?,
    entry: LocalModelEntry?,
    downloadState: LocalModelDownloadManager.DownloadState?,
    installed: Boolean,
    onDownload: (LocalModelEntry) -> Unit,
    onPause: (LocalModelEntry) -> Unit,
    onDelete: (LocalModelEntry) -> Unit,
    onSetChatModel: (LocalModelEntry) -> Unit,
) {
    val ui = downloadUiState(downloadState)
    // 下载必须同时具备文件 SHA-256 与正数 byteSize：前者用于落盘校验，后者用于长度校验。
    val fileHash = selectedFile?.sha256?.takeIf { it.isNotBlank() }
    val fileSize = selectedFile?.byteSize?.takeIf { it > 0L }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (detail.ggufFiles.isEmpty()) {
            Text(
                text = stringResource(R.string.model_hub_no_gguf_files),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else if (entry == null) {
            Text(
                text = when {
                    fileHash == null -> stringResource(R.string.model_hub_missing_sha)
                    fileSize == null -> stringResource(R.string.model_hub_missing_size)
                    else -> stringResource(R.string.model_hub_missing_sha)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.model_hub_download))
            }
        } else {
            val model = entry
            when {
                installed || ui.phase == HubDownloadPhase.INSTALLED -> {
                    Text(
                        text = stringResource(R.string.model_hub_installed),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    // 只有聊天模型能设为当前聊天模型；嵌入模型只用于记忆召回。
                    if (model.kind == LocalModelKind.CHAT) {
                        Button(
                            onClick = { onSetChatModel(model) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.model_hub_set_chat_model))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(
                                if (model.kind == LocalModelKind.CHAT) {
                                    R.string.model_hub_chat_picker_hint
                                } else {
                                    R.string.local_models_installed_embedding_hint
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        ConfirmDeleteButton(
                            label = stringResource(R.string.delete),
                            modelName = model.displayName,
                            onConfirm = { onDelete(model) },
                        )
                    }
                }
                ui.isActive -> HubDownloadProgress(
                    state = downloadState ?: LocalModelDownloadManager.DownloadState(),
                    onPause = if (ui.canPause) ({ onPause(model) }) else null,
                )
                else -> {
                    if (ui.showError) {
                        Text(
                            text = stringResource(
                                R.string.model_hub_download_failed,
                                downloadState?.error.orEmpty(),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = { onDownload(model) }, modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(
                                    if (ui.showError) R.string.model_hub_retry else R.string.model_hub_download,
                                )
                            )
                        }
                        if (ui.canDelete) {
                            ConfirmDeleteButton(
                                label = stringResource(R.string.delete),
                                modelName = model.displayName,
                                onConfirm = { onDelete(model) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 删除入口：二次确认。
 *
 * 已安装的模型动辄几个 GB，误触后要重新下载，所以删除一律走对话框确认。
 */
@Composable
internal fun ConfirmDeleteButton(
    label: String,
    modelName: String,
    onConfirm: () -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    TextButton(onClick = { showDialog = true }) {
        Text(label)
    }
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(stringResource(R.string.model_hub_delete_confirm_title)) },
            text = { Text(stringResource(R.string.model_hub_delete_confirm_message, modelName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDialog = false
                        onConfirm()
                    },
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/**
 * 本机（已安装）模型详情面板。宽屏右栏与窄屏底部弹层共用这一份实现。
 *
 * CHAT 模型提供「设为当前聊天模型」；EMBEDDING 模型只说明它用于记忆召回。
 */
@Composable
internal fun LocalModelDetailPanel(
    entry: LocalModelEntry,
    installPath: String,
    catalog: RemoteModelCatalog,
    onDelete: () -> Unit,
    onSetChatModel: () -> Unit,
    onSetEmbeddingModel: () -> Unit,
    modifier: Modifier = Modifier,
    /** 该模型当前保存的采样参数；null 表示 settings 里还没有对应模型（尚未刷新到本地 Provider）。 */
    sampling: LocalSamplingSettings? = null,
    onSamplingChange: (LocalSamplingSettings) -> Unit = {},
) {
    val normalizedSampling = sampling?.normalized()
    // 只读 GGUF 头部；进程内缓存按 entryId + 路径 + mtime/长度 失效，重组/旋转不重复解析。
    // 结果带上查询 key：切换模型时 produceState 可能短暂保留上一个模型的值，绝不能把它写给新模型。
    val recommendationKey = "${entry.id}|${entry.kind}|$installPath"
    val recommendationState by produceState<Pair<String, LocalModelSamplingRecommendation?>>(
        initialValue = "" to null,
        entry.id,
        installPath,
        entry.kind,
    ) {
        val loaded = if (entry.kind == LocalModelKind.CHAT) {
            withContext(Dispatchers.IO) {
                LocalModelSamplingAdvisor.recommendCached(entry.id, File(installPath))
            }
        } else {
            null
        }
        value = recommendationKey to loaded
    }
    val recommendationValue = recommendationState.takeIf { it.first == recommendationKey }?.second
    // 未自定义（全空，或当前值本身就是上次自动填入）时自动写回推荐值；用户手动改过的一律不覆盖。
    // 写入仍走页面的 onSamplingChange → writeLocalSampling 链路，那里会在原子更新时再次校验是否已被用户自定义。
    LaunchedEffect(entry.kind, entry.id, recommendationValue, normalizedSampling) {
        if (entry.kind != LocalModelKind.CHAT) return@LaunchedEffect
        val recommended = recommendationValue?.settings ?: return@LaunchedEffect
        val current = normalizedSampling ?: return@LaunchedEffect
        if (current.autoFillSuppressed) return@LaunchedEffect
        if (current.isCustomized) return@LaunchedEffect
        val target = recommended.copy(autoFilled = true).normalized()
        if (target.isAutoFilled && target != current) {
            onSamplingChange(target)
        }
    }
    val samplingSourceHint: String? = when {
        entry.kind != LocalModelKind.CHAT || recommendationValue == null -> null
        normalizedSampling?.isAutoFilled == true -> when (recommendationValue.source) {
            LocalSamplingRecommendationSource.GGUF_METADATA ->
                stringResource(R.string.model_sampling_source_gguf)
            LocalSamplingRecommendationSource.MODEL_FAMILY ->
                stringResource(
                    R.string.model_sampling_source_family,
                    recommendationValue.familyLabel ?: recommendationValue.source.name,
                )
            LocalSamplingRecommendationSource.NONE -> null
        }
        normalizedSampling?.isCustomized == true ->
            stringResource(R.string.model_sampling_source_custom)
        else -> null
    }
    Column(modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.model_hub_local_detail_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ModelAvatar(
                    author = entry.repository.substringBefore('/'),
                    catalog = catalog,
                    size = 40.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = entry.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(entry.kind.labelRes()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            LocalInfoLine(
                label = stringResource(R.string.model_hub_quant),
                value = quantLabelOf(entry.fileName) ?: entry.fileName,
            )
            LocalInfoLine(
                label = stringResource(R.string.model_hub_license),
                value = entry.license,
            )
            LocalInfoLine(
                label = stringResource(R.string.model_hub_size),
                value = formatModelBytes(entry.totalByteSize()),
            )
            LocalInfoLine(
                label = stringResource(R.string.model_hub_install_path),
                value = installPath,
                mono = true,
            )
            LocalInfoLine(
                label = stringResource(R.string.model_hub_sha256),
                value = entry.sha256,
                mono = true,
            )
            // 采样参数只对能真正推理的聊天模型展示；嵌入模型不采样，展示出来就是假控件。
            if (entry.kind == LocalModelKind.CHAT && sampling != null) {
                LocalModelSamplingSection(
                    entryId = entry.id,
                    sampling = sampling,
                    onSamplingChange = onSamplingChange,
                    sourceHint = samplingSourceHint,
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(entry.kind.installedHintRes()),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 四类本地模型的「设为…」入口都放在本地模型页：聊天与嵌入有本地推理实现，
            // 图像没有本地引擎，给出原因而不是假装可设置。
            when {
                entry.kind == LocalModelKind.CHAT -> {
                    Button(onClick = onSetChatModel, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.model_hub_set_chat_model))
                    }
                    Text(
                        text = stringResource(R.string.model_hub_set_chat_model_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                entry.kind == LocalModelKind.EMBEDDING -> {
                    Button(onClick = onSetEmbeddingModel, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.model_hub_set_embedding_model))
                    }
                    Text(
                        text = stringResource(R.string.model_hub_set_embedding_model_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> Text(
                    text = stringResource(R.string.local_models_no_inference_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                ConfirmDeleteButton(
                    label = stringResource(R.string.delete),
                    modelName = entry.displayName,
                    onConfirm = onDelete,
                )
            }
        }
    }
}

@Composable
private fun LocalInfoLine(label: String, value: String, mono: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = if (mono) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodySmall
            },
        )
    }
}
