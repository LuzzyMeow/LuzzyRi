package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.localmodels.LocalModelDownloadManager
import me.rerere.rikkahub.data.localmodels.LocalModelEntry
import me.rerere.rikkahub.data.localmodels.LocalModelSource
import me.rerere.rikkahub.data.localmodels.RemoteModelCatalog

internal data class ModelDownloadTask(
    val entry: LocalModelEntry,
    val state: LocalModelDownloadManager.DownloadState,
)

@Composable
internal fun LocalModelDownloadsSheet(
    tasks: List<ModelDownloadTask>,
    catalog: RemoteModelCatalog,
    downloadSource: LocalModelSource,
    onDismiss: () -> Unit,
    onPause: (LocalModelEntry) -> Unit,
    onResume: (LocalModelEntry) -> Unit,
    onDelete: (LocalModelEntry) -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.72f)
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.model_hub_downloads),
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.size(8.dp))
            if (tasks.isEmpty()) {
                Text(
                    text = stringResource(R.string.model_hub_no_downloads),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Text(
                    text = stringResource(R.string.model_hub_no_downloads_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            } else {
                Text(
                    text = stringResource(
                        R.string.model_hub_preferred_source_value,
                        stringResource(downloadSource.labelRes()),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(tasks, key = { it.entry.id }) { task ->
                        DownloadTaskCard(
                            task = task,
                            catalog = catalog,
                            onPause = { onPause(task.entry) },
                            onResume = { onResume(task.entry) },
                            onDelete = { onDelete(task.entry) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadTaskCard(
    task: ModelDownloadTask,
    catalog: RemoteModelCatalog,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
) {
    val state = task.state
    val ui = downloadUiState(state)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ModelAvatar(
                    author = task.entry.repository.substringBefore('/'),
                    catalog = catalog,
                    size = 28.dp,
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                ) {
                    Text(
                        text = task.entry.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(ui.phase.labelRes()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // 详情面板与下载任务卡共用同一套进度渲染（百分比 + 已下载/总量 + 暂停）。
            if (ui.isActive) {
                HubDownloadProgress(
                    state = state,
                    onPause = if (ui.canPause) onPause else null,
                )
            } else if (ui.showError) {
                Text(
                    text = stringResource(R.string.model_hub_download_failed, state.error.orEmpty()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (ui.canResume) {
                    Button(onClick = onResume, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.model_hub_resume))
                    }
                } else if (ui.phase == HubDownloadPhase.FAILED) {
                    Button(onClick = onResume, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.model_hub_retry))
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (ui.canDelete || ui.phase == HubDownloadPhase.INSTALLED) {
                    ConfirmDeleteButton(
                        label = stringResource(R.string.delete),
                        modelName = task.entry.displayName,
                        onConfirm = onDelete,
                    )
                }
            }
        }
    }
}
