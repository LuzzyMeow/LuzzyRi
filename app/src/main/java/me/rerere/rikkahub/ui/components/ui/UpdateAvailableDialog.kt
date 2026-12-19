package me.rerere.rikkahub.ui.components.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.utils.update.ReleaseNotesFormatter
import me.rerere.rikkahub.utils.update.UpdateFormatters

/**
 * 启动检测到更高版本时提示一次。
 *
 * Release body 先转纯文本再交给 Compose Text，不渲染未过滤 HTML/Markdown 结构；
 * 长说明默认折叠，避免弹窗被 GitHub 更新日志撑满。
 */
@Composable
fun UpdateAvailableDialog(
    version: String,
    changelog: String,
    onDownload: () -> Unit,
    onIgnore: () -> Unit,
    onDismissRequest: () -> Unit,
    sizeText: String = "",
    publishedAt: String = "",
    source: String = "",
) {
    val plainNotes = remember(changelog) {
        ReleaseNotesFormatter.toPlainText(changelog)
    }
    val preview = remember(plainNotes) {
        ReleaseNotesFormatter.preview(plainNotes)
    }
    val published = remember(publishedAt) {
        UpdateFormatters.publishedAt(publishedAt)
    }
    var expanded by remember(changelog) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(
                text = stringResource(R.string.luzzy_update_dialog_title, version),
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (sizeText.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.luzzy_update_dialog_size, sizeText),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (published.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.luzzy_update_dialog_published, published),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (source.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.luzzy_update_dialog_source, source),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(R.string.luzzy_update_dialog_changelog),
                    style = MaterialTheme.typography.labelLarge,
                )
                if (plainNotes.isEmpty()) {
                    Text(
                        text = stringResource(R.string.luzzy_update_dialog_empty_changelog),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = if (expanded) plainNotes else preview.text,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (preview.truncated) {
                        TextButton(onClick = { expanded = !expanded }) {
                            Text(
                                text = stringResource(
                                    if (expanded) R.string.luzzy_update_dialog_collapse
                                    else R.string.luzzy_update_dialog_expand
                                )
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDownload) {
                Text(stringResource(R.string.luzzy_update_dialog_update_now))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = onIgnore) {
                    Text(stringResource(R.string.luzzy_update_dialog_ignore_version))
                }
                TextButton(onClick = onDismissRequest) {
                    Text(stringResource(R.string.luzzy_update_dialog_later))
                }
            }
        },
    )
}
