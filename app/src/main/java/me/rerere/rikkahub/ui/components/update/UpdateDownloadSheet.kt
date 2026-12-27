package me.rerere.rikkahub.ui.components.update

import androidx.compose.foundation.layout.FlowRow
import me.rerere.rikkahub.ui.components.ui.ReadingSheet
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.ContextCompat
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.components.ui.permission.NotificationPermissionCard
import me.rerere.rikkahub.ui.components.ui.permission.rememberNotificationPermissionState
import me.rerere.rikkahub.utils.UpdateDownload
import me.rerere.rikkahub.utils.update.AppUpdateDownloader
import me.rerere.rikkahub.utils.update.UpdateDownloadUiState
import me.rerere.rikkahub.utils.update.UpdateFormatters
import me.rerere.rikkahub.utils.update.UpdateInstallResult
import me.rerere.ui.toast.ToastType

/**
 * 应用内下载页。下载任务运行在 AppScope，关闭弹窗不会中断；退出进程后由 `.part`
 * 与持久化元数据恢复，再次打开会从已有字节处续传。
 */
@Composable
fun UpdateDownloadSheet(
    manager: AppUpdateDownloader,
    download: UpdateDownload,
    startOnOpen: Boolean = true,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val state by manager.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    var canInstall by remember { mutableStateOf(manager.canInstall(context)) }
    val notificationPermission = rememberNotificationPermissionState()
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Start after the platform decision so the very first progress notification is visible.
        // A denial still permits the user to use the download controls in this sheet.
        manager.start(download)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canInstall = manager.canInstall(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(download, startOnOpen) {
        if (!startOnOpen) return@LaunchedEffect
        // Android 13+ 需要运行时通知权限，否则前台下载服务无法在通知栏显示进度。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            manager.start(download)
        }
    }

    val install = {
        when (val result = manager.install(context)) {
            UpdateInstallResult.Launched -> Unit
            UpdateInstallResult.PermissionRequired -> {
                manager.openInstallPermissionSettings(context)
                toaster.show(
                    context.getString(R.string.luzzy_update_sheet_install_permission_required),
                    type = ToastType.Info,
                )
            }
            UpdateInstallResult.NotReady -> toaster.show(
                context.getString(R.string.luzzy_update_sheet_not_ready),
                type = ToastType.Info,
            )
            UpdateInstallResult.MissingFile -> toaster.show(
                context.getString(R.string.luzzy_update_sheet_missing_file),
                type = ToastType.Error,
            )
            is UpdateInstallResult.Failed -> toaster.show(
                context.getString(R.string.luzzy_update_sheet_install_failed, result.message),
                type = ToastType.Error,
            )
        }
    }

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    ReadingSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(
                    R.string.luzzy_update_sheet_title,
                    download.versionName.ifBlank { download.name },
                ),
                style = MaterialTheme.typography.headlineSmall,
            )
            InfoLine(
                text = stringResource(R.string.luzzy_update_sheet_file_name, download.name),
            )
            InfoLine(
                text = stringResource(
                    R.string.luzzy_update_sheet_source,
                    sourceOf(state, download),
                ),
            )
            val sizeText = when {
                download.sizeBytes > 0L -> UpdateFormatters.byteSize(download.sizeBytes)
                else -> download.size
            }
            if (sizeText.isNotBlank()) {
                InfoLine(
                    text = stringResource(R.string.luzzy_update_sheet_size, sizeText),
                )
            }
            HorizontalDivider()

            if (notificationPermission != null) {
                val granted = notificationPermission.permissionStates.values.any {
                    it == me.rerere.rikkahub.ui.components.ui.permission.PermissionStatus.Granted
                }
                if (!granted) {
                    NotificationPermissionCard(permissionState = notificationPermission)
                }
            }

            when (val current = state) {
                UpdateDownloadUiState.Restoring -> PreparingUpdate()
                UpdateDownloadUiState.Idle -> {
                    PreparingUpdate()
                    TextButton(onClick = { manager.start(download) }) {
                        Text(stringResource(R.string.luzzy_update_sheet_resume))
                    }
                }
                is UpdateDownloadUiState.Downloading -> {
                    if (!current.update.sameAsset(download)) {
                        PreparingUpdate()
                    } else {
                        ProgressBlock(
                            bytesDownloaded = current.bytesDownloaded,
                            totalBytes = current.totalBytes,
                        )
                        Text(
                            text = stringResource(
                                R.string.luzzy_update_sheet_speed,
                                UpdateFormatters.speed(current.speedBytesPerSecond),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (current.segmentCount > 1) {
                            Text(
                                text = stringResource(
                                    R.string.luzzy_update_sheet_segments,
                                    current.segmentCount,
                                    sourceOf(state, download),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (current.resumedFromBytes > 0L) {
                            Text(
                                text = stringResource(
                                    R.string.luzzy_update_sheet_resumed,
                                    UpdateFormatters.byteSize(current.resumedFromBytes),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = manager::pause) {
                                Text(stringResource(R.string.luzzy_update_sheet_pause))
                            }
                            TextButton(onClick = manager::cancel) {
                                Text(stringResource(R.string.luzzy_update_sheet_cancel))
                            }
                        }
                    }
                }
                is UpdateDownloadUiState.Paused -> {
                    if (!current.update.sameAsset(download)) {
                        PreparingUpdate()
                    } else {
                        ProgressBlock(
                            bytesDownloaded = current.bytesDownloaded,
                            totalBytes = current.totalBytes,
                        )
                        Text(
                            text = stringResource(R.string.luzzy_update_sheet_paused),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { manager.start(download) }) {
                                Text(stringResource(R.string.luzzy_update_sheet_resume))
                            }
                            TextButton(onClick = manager::cancel) {
                                Text(stringResource(R.string.luzzy_update_sheet_cancel))
                            }
                        }
                    }
                }
                is UpdateDownloadUiState.Verifying -> {
                    if (!current.update.sameAsset(download)) {
                        PreparingUpdate()
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(stringResource(R.string.luzzy_update_sheet_verifying))
                        }
                        Text(
                            text = stringResource(
                                R.string.luzzy_update_sheet_progress,
                                UpdateFormatters.byteSize(current.bytesDownloaded),
                                UpdateFormatters.byteSize(current.totalBytes),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                is UpdateDownloadUiState.Completed -> {
                    if (!current.update.sameAsset(download)) {
                        PreparingUpdate()
                    } else {
                        Text(
                            text = stringResource(R.string.luzzy_update_sheet_completed),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        VerificationText(
                            sizeVerified = current.sizeVerified,
                            sha256Verified = current.sha256Verified,
                        )
                        if (!canInstall) {
                            Text(
                                text = stringResource(
                                    R.string.luzzy_update_sheet_install_permission_required
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            TextButton(onClick = {
                                manager.openInstallPermissionSettings(context)
                            }) {
                                Text(stringResource(R.string.luzzy_update_sheet_open_settings))
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = install) {
                                Text(stringResource(R.string.luzzy_update_sheet_install))
                            }
                            TextButton(onClick = onDismissRequest) {
                                Text(stringResource(R.string.luzzy_update_sheet_close))
                            }
                        }
                    }
                }
                is UpdateDownloadUiState.Failed -> {
                    if (!current.update.sameAsset(download)) {
                        PreparingUpdate()
                    } else {
                        Text(
                            text = stringResource(
                                R.string.luzzy_update_sheet_download_failed,
                                current.message,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (current.corrupt) {
                            Text(
                                text = stringResource(R.string.luzzy_update_sheet_corrupt),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            ProgressBlock(
                                bytesDownloaded = current.bytesDownloaded,
                                totalBytes = current.totalBytes,
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { manager.retry(download) }) {
                                Text(
                                    stringResource(
                                        if (current.corrupt) R.string.luzzy_update_sheet_corrupt_retry
                                        else R.string.luzzy_update_sheet_retry
                                    )
                                )
                            }
                            TextButton(onClick = onDismissRequest) {
                                Text(stringResource(R.string.luzzy_update_sheet_close))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PreparingUpdate() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
        )
        Text(stringResource(R.string.luzzy_update_sheet_preparing))
    }
}

@Composable
private fun ProgressBlock(bytesDownloaded: Long, totalBytes: Long) {
    if (totalBytes > 0L) {
        LinearProgressIndicator(
            progress = {
                (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(
                R.string.luzzy_update_sheet_progress,
                UpdateFormatters.byteSize(bytesDownloaded),
                UpdateFormatters.byteSize(totalBytes),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(
            text = stringResource(
                R.string.luzzy_update_sheet_progress_unknown_total,
                UpdateFormatters.byteSize(bytesDownloaded),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun VerificationText(sizeVerified: Boolean, sha256Verified: Boolean) {
    val text = when {
        sha256Verified -> stringResource(R.string.luzzy_update_sheet_verified_sha256)
        sizeVerified -> stringResource(R.string.luzzy_update_sheet_verified_size_only)
        else -> stringResource(R.string.luzzy_update_sheet_corrupt)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (sha256Verified || sizeVerified) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.error
        },
    )
}

private fun sourceOf(state: UpdateDownloadUiState, download: UpdateDownload): String {
    val activeSource = when (state) {
        is UpdateDownloadUiState.Downloading -> state.source
        is UpdateDownloadUiState.Paused -> state.source
        is UpdateDownloadUiState.Verifying -> state.source
        is UpdateDownloadUiState.Completed -> state.source
        is UpdateDownloadUiState.Failed -> state.source
        else -> ""
    }
    return activeSource.ifBlank {
        download.source.ifBlank { "GitHub" }
    }
}
