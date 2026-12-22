package me.rerere.rikkahub.ui.components.message.tools

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import me.rerere.ai.ui.DiffMetadata
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.metadataAs
import me.rerere.common.http.jsonObjectOrNull
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Book02
import me.rerere.hugeicons.stroke.Code
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.FileEdit
import me.rerere.hugeicons.stroke.FileZip
import me.rerere.hugeicons.stroke.Image01
import me.rerere.hugeicons.stroke.JavaScript
import me.rerere.hugeicons.stroke.MusicNote03
import me.rerere.hugeicons.stroke.Pdf01
import me.rerere.hugeicons.stroke.Presentation01
import me.rerere.hugeicons.stroke.Table01
import me.rerere.hugeicons.stroke.WebDesign01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.tools.WorkspaceFileWriteToolNames
import me.rerere.rikkahub.data.ai.tools.resolveEffectiveToolCall
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.context.LocalWorkspaceId
import me.rerere.rikkahub.utils.jsonPrimitiveOrNull
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.richtext.DiffAddedColor
import me.rerere.ui.richtext.DiffRemovedColor
import me.rerere.ui.richtext.DiffView
import me.rerere.ui.richtext.parseDiffStats
import me.rerere.workspace.WorkspaceStorageArea
import org.koin.compose.koinInject

private const val PATH_MAX_CHARS = 44

/** 单条消息内某个文件（可能被多次写入/编辑）的聚合信息 */
internal data class FileEditEntry(
    val path: String,
    val additions: Int,
    val deletions: Int,
    val diff: String?,
    /** 写回内容；[existedBefore] 为 false 时无意义 */
    val beforeContent: String?,
    /** 撤销时是否写回原文；false 表示该文件是本轮新写入的，撤销即删除 */
    val existedBefore: Boolean,
    /** 是否具备撤销所需的数据（旧消息缺少 beforeContent 时为 false） */
    val undoable: Boolean,
) {
    val fileName: String get() = path.substringAfterLast('/')
    val directory: String get() = path.substringBeforeLast('/', missingDelimiterValue = "")
}

private sealed interface UndoState {
    data object Idle : UndoState
    data object Running : UndoState
    data class Done(val count: Int) : UndoState
    data class Failed(val reason: String) : UndoState
}

/**
 * 把属于同一条助手消息的 workspace_write_file / workspace_edit_file 调用聚合为文件条目。
 *
 * 同一个文件在一轮里被多次改动时按路径合并：增删行数累加，撤销以第一次改动前的状态为准。
 */
internal fun buildFileEditEntries(tools: List<UIMessagePart.Tool>): List<FileEditEntry> {
    val grouped = LinkedHashMap<String, MutableList<UIMessagePart.Tool>>()
    tools.filter { resolveEffectiveToolCall(it).toolName in WorkspaceFileWriteToolNames && it.isExecuted }
        .forEach { originalTool ->
            val effectiveToolCall = resolveEffectiveToolCall(originalTool)
            val tool = originalTool.copy(toolName = effectiveToolCall.toolName, input = effectiveToolCall.arguments.toString())
            val path = effectiveToolCall.arguments.jsonObjectOrNull
                ?.get("path")?.jsonPrimitiveOrNull?.contentOrNull
                ?: return@forEach
            grouped.getOrPut(path) { mutableListOf() }.add(tool)
        }
    return grouped.map { (path, calls) -> fileEditEntryOf(path, calls) }
}

private fun fileEditEntryOf(path: String, calls: List<UIMessagePart.Tool>): FileEditEntry {
    val metas = calls.map { tool -> tool.output.firstOrNull()?.metadataAs<DiffMetadata>() }
    var additions = 0
    var deletions = 0
    metas.forEach { meta ->
        val diff = meta?.diff ?: return@forEach
        val stats = parseDiffStats(diff)
        additions += stats.additions
        deletions += stats.deletions
    }
    val diff = metas.mapNotNull { it?.diff }.joinToString("\n").ifBlank { null }
    // 撤销必须回到第一次改动之前的状态, 所以只认第一次调用携带的 beforeContent
    val firstCall = calls.first()
    val firstMeta = metas.first()
    val firstHasMetadata = firstCall.output.firstOrNull()?.metadata != null
    val existedBefore = firstMeta?.beforeContent != null
    val undoable = when {
        !firstHasMetadata -> false
        existedBefore -> true
        // 写入前文件不存在: beforeContent 为 null, 撤销即删除
        resolveEffectiveToolCall(firstCall).toolName == "workspace_write_file" -> true
        // 旧数据里的 workspace_edit_file 只有 diff, 无法判断原文件是否存在
        else -> false
    }
    return FileEditEntry(
        path = path,
        additions = additions,
        deletions = deletions,
        diff = diff,
        beforeContent = firstMeta?.beforeContent,
        existedBefore = existedBefore,
        undoable = undoable,
    )
}

/**
 * 聊天页的文件编辑聚合卡片: 头部为文件数、合计增删、撤销/查看变更/收起, 展开后逐文件列出。
 */
@Composable
internal fun FileEditSummaryCard(
    tools: List<UIMessagePart.Tool>,
    modifier: Modifier = Modifier,
) {
    val entries = remember(tools) { buildFileEditEntries(tools) }
    if (entries.isEmpty()) return

    val workspaceId = LocalWorkspaceId.current
    val repository: WorkspaceRepository = koinInject()
    val scope = rememberCoroutineScope()

    var expanded by remember { mutableStateOf(true) }
    var showUndoConfirm by remember { mutableStateOf(false) }
    var showAllChanges by remember { mutableStateOf(false) }
    var selectedEntry by remember { mutableStateOf<FileEditEntry?>(null) }
    var undoState by remember { mutableStateOf<UndoState>(UndoState.Idle) }

    val additions = remember(entries) { entries.sumOf { it.additions } }
    val deletions = remember(entries) { entries.sumOf { it.deletions } }
    val canUndo = workspaceId != null &&
        undoState !is UndoState.Running &&
        undoState !is UndoState.Done &&
        entries.all { it.undoable }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "fileEditChevron",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.file_edit_edited_files, entries.size),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "+$additions",
                style = MaterialTheme.typography.labelMedium,
                color = DiffAddedColor,
            )
            Text(
                text = "-$deletions",
                style = MaterialTheme.typography.labelMedium,
                color = DiffRemovedColor,
            )
            TextButton(
                onClick = { showUndoConfirm = true },
                enabled = canUndo,
                modifier = Modifier.heightIn(min = 32.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.file_edit_undo),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            TextButton(
                onClick = { showAllChanges = true },
                modifier = Modifier.heightIn(min = 32.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.file_edit_view_changes),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            IconButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = HugeIcons.ArrowDown01,
                    contentDescription = stringResource(
                        if (expanded) R.string.file_edit_collapse else R.string.file_edit_expand
                    ),
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(chevronRotation),
                )
            }
        }

        val statusText = when (val state = undoState) {
            is UndoState.Done -> stringResource(R.string.file_edit_undo_done, state.count)
            is UndoState.Failed -> stringResource(R.string.file_edit_undo_failed, state.reason)
            else -> null
        }
        if (statusText != null) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = if (undoState is UndoState.Failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
            )
        } else if (!entries.all { it.undoable }) {
            Text(
                text = stringResource(R.string.file_edit_undo_unavailable),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(bottom = 4.dp)) {
                entries.fastForEach { entry ->
                    FileEditRow(
                        entry = entry,
                        onClick = { selectedEntry = entry },
                    )
                }
            }
        }
    }

    if (showUndoConfirm) {
        RikkaConfirmDialog(
            show = true,
            title = stringResource(R.string.file_edit_undo_confirm_title),
            confirmText = stringResource(R.string.file_edit_undo),
            dismissText = stringResource(android.R.string.cancel),
            onConfirm = {
                showUndoConfirm = false
                val id = workspaceId
                if (id == null) {
                    undoState = UndoState.Failed("workspace unavailable")
                } else {
                    undoState = UndoState.Running
                    scope.launch {
                        undoState = runCatching {
                            undoFileEdits(repository, id, entries)
                        }.fold(
                            onSuccess = { UndoState.Done(entries.size) },
                            onFailure = { UndoState.Failed(it.message ?: it.toString()) },
                        )
                    }
                }
            },
            onDismiss = { showUndoConfirm = false },
            text = {
                Text(stringResource(R.string.file_edit_undo_confirm_message, entries.size))
            },
        )
    }

    selectedEntry?.let { entry ->
        ModalBottomSheet(onDismissRequest = { selectedEntry = null }) {
            FileEditDiffContent(
                title = entry.fileName,
                subtitle = entry.path,
                entries = listOf(entry),
            )
        }
    }

    if (showAllChanges) {
        ModalBottomSheet(onDismissRequest = { showAllChanges = false }) {
            FileEditDiffContent(
                title = stringResource(R.string.file_edit_changes_title),
                subtitle = null,
                entries = entries,
            )
        }
    }
}

@Composable
private fun FileEditRow(
    entry: FileEditEntry,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = fileEditIconFor(entry.fileName),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.fileName,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.directory.isNotEmpty()) {
                Text(
                    text = middleEllipsis(entry.directory, PATH_MAX_CHARS),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        Text(
            text = "+${entry.additions}",
            style = MaterialTheme.typography.labelSmall,
            color = DiffAddedColor,
        )
        Text(
            text = "-${entry.deletions}",
            style = MaterialTheme.typography.labelSmall,
            color = DiffRemovedColor,
        )
        Icon(
            imageVector = HugeIcons.ArrowRight01,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 底部弹层的 diff 内容: 支持单文件或多文件合并展示 */
@Composable
private fun FileEditDiffContent(
    title: String,
    subtitle: String?,
    entries: List<FileEditEntry>,
) {
    Column(
        modifier = Modifier
            .fillMaxHeight(0.8f)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        entries.fastForEach { entry ->
            if (subtitle != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "+${entry.additions}",
                        style = MaterialTheme.typography.labelSmall,
                        color = DiffAddedColor,
                    )
                    Text(
                        text = "-${entry.deletions}",
                        style = MaterialTheme.typography.labelSmall,
                        color = DiffRemovedColor,
                    )
                }
            } else {
                Text(
                    text = entry.path,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val diff = entry.diff
            if (diff == null) {
                Text(
                    text = stringResource(R.string.file_edit_no_changes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                DiffView(diff = diff, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * 撤销本轮消息内的文件改动: 有 beforeContent 写回原文, 本轮新建的文件删除。
 * 写回复用 [WorkspaceRepository.writeAbsoluteText], 删除复用 [WorkspaceRepository.deleteFile]。
 */
private suspend fun undoFileEdits(
    repository: WorkspaceRepository,
    workspaceId: String,
    entries: List<FileEditEntry>,
) {
    entries.forEach { entry ->
        if (entry.existedBefore) {
            val content = entry.beforeContent
                ?: error("missing before content: ${entry.path}")
            repository.writeAbsoluteText(workspaceId, entry.path, content, overwrite = true)
        } else {
            deleteAbsoluteFile(repository, workspaceId, entry.path)
        }
    }
}

private suspend fun deleteAbsoluteFile(
    repository: WorkspaceRepository,
    workspaceId: String,
    path: String,
) {
    val layout = repository.layout(workspaceId) ?: error("workspace unavailable")
    val filesRoot = layout.workspaceDir.trimEnd('/')
    val deleted = if (path == filesRoot || path.startsWith("$filesRoot/")) {
        repository.deleteFile(
            id = workspaceId,
            area = WorkspaceStorageArea.FILES,
            path = path.removePrefix(filesRoot).trimStart('/'),
            recursive = false,
        )
    } else {
        repository.deleteFile(
            id = workspaceId,
            area = WorkspaceStorageArea.LINUX,
            path = path.trimStart('/'),
            recursive = false,
        )
    }
    check(deleted) { "cannot delete ${path}" }
}

/** 按扩展名选择文件图标 */
internal fun fileEditIconFor(fileName: String): ImageVector =
    when (fileName.substringAfterLast('.', "").lowercase()) {
        "js", "mjs", "cjs", "jsx", "ts", "tsx", "mts", "cts" -> HugeIcons.JavaScript
        "json", "jsonc", "yml", "yaml", "toml", "ini", "conf", "env" -> HugeIcons.Code
        "kt", "kts", "java", "py", "rb", "go", "rs", "c", "h", "cpp", "hpp", "cs", "php", "sh" -> HugeIcons.Code
        "md", "mdx", "txt", "rst", "log" -> HugeIcons.Book02
        "html", "htm", "css", "scss", "less", "vue", "svelte" -> HugeIcons.WebDesign01
        "csv", "tsv", "xls", "xlsx", "ods" -> HugeIcons.Table01
        "pdf" -> HugeIcons.Pdf01
        "ppt", "pptx", "odp", "key" -> HugeIcons.Presentation01
        "png", "jpg", "jpeg", "gif", "webp", "svg", "bmp" -> HugeIcons.Image01
        "mp3", "wav", "ogg", "flac", "m4a" -> HugeIcons.MusicNote03
        "zip", "gz", "tar", "rar", "7z", "xz" -> HugeIcons.FileZip
        "diff", "patch" -> HugeIcons.FileEdit
        else -> HugeIcons.File02
    }

/** 路径等长文本的中间截断: 保留头部与尾部, 中间用省略号替代 */
internal fun middleEllipsis(text: String, maxChars: Int): String {
    if (maxChars <= 1 || text.length <= maxChars) return text
    if (maxChars <= 4) return text.take(maxChars)
    val head = ((maxChars - 1) * 6) / 10
    val tail = maxChars - 1 - head
    return text.take(head) + "…" + text.takeLast(tail)
}
