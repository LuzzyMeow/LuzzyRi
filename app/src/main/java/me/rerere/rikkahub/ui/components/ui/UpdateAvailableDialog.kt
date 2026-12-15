package me.rerere.rikkahub.ui.components.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R

/**
 * 启动检测到更高版本时提示一次。
 *
 * 更新说明来自 GitHub release body，仅作纯文本展示并截断，避免把未受信任的远端内容当 Markdown 结构渲染。
 */
@Composable
fun UpdateAvailableDialog(
    version: String,
    changelog: String,
    onDownload: () -> Unit,
    onIgnore: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val preview = remember(changelog) { changelog.trim().take(MAX_CHANGELOG_CHARS) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(
                text = stringResource(R.string.update_dialog_title, version),
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = stringResource(R.string.update_dialog_changelog),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.height(8.dp))
                if (preview.isEmpty()) {
                    Text(
                        text = stringResource(R.string.update_dialog_empty_changelog),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDownload) {
                Text(stringResource(R.string.update_dialog_download))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onIgnore) {
                    Text(stringResource(R.string.update_dialog_ignore))
                }
                TextButton(onClick = onDismissRequest) {
                    Text(stringResource(R.string.update_dialog_cancel))
                }
            }
        },
    )
}

/** 更新说明最多显示的字符数。 */
private const val MAX_CHANGELOG_CHARS = 600
