package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.ui.components.ui.ReadingDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.RpMemoryEntry
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.RpMemoryRepository
import me.rerere.rikkahub.ui.pages.setting.HighlightFontSettingsContent
import org.koin.compose.koinInject

@Composable
internal fun QuickRoleMemoryDialog(
    assistant: Assistant,
    conversationId: String,
    conversationTitle: String,
    onDismiss: () -> Unit,
) {
    val rpRepository = koinInject<RpMemoryRepository>()
    val memoryRepository = koinInject<MemoryRepository>()
    val rpEntriesFlow = remember(conversationId) {
        rpRepository.observeForConversation(conversationId)
    }
    val normalFilesFlow = remember(assistant.id) {
        memoryRepository.getFilesFlow(assistant.id.toString())
    }
    val rpEntries by rpEntriesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val normalFiles by normalFilesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var selectedDetail by remember { mutableStateOf<String?>(null) }
    val isRpMode = assistant.memoryMode == AssistantMemoryMode.RP

    ReadingDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) } +
                    " · " + stringResource(
                    if (isRpMode) R.string.luzzy_memory_mode_rp else R.string.luzzy_memory_mode_normal,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (isRpMode) conversationTitle else stringResource(R.string.assistant_page_tab_memory),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (isRpMode) {
                    if (rpEntries.isEmpty()) {
                        Text(stringResource(R.string.luzzy_memory_current_empty))
                    } else {
                        rpEntries.forEach { entry ->
                            RpMemoryQuickRow(entry) { selectedDetail = entry.summary }
                        }
                    }
                } else if (normalFiles.isEmpty()) {
                    Text(stringResource(R.string.luzzy_memory_empty))
                } else {
                    normalFiles.forEach { file ->
                        NormalMemoryQuickRow(file) {
                            selectedDetail = file.displayBody.ifBlank { file.description }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )

    selectedDetail?.let { detail ->
        ReadingDialog(
            onDismissRequest = { selectedDetail = null },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(detail)
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedDetail = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun RpMemoryQuickRow(entry: RpMemoryEntry, onClick: () -> Unit) {
    val turn = stringResource(R.string.luzzy_memory_turn, entry.turnStart, entry.turnEnd)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "M" + entry.memoryNo + " · " + turn,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(entry.summary, maxLines = 3, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun NormalMemoryQuickRow(file: MemoryFile, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(file.title, style = MaterialTheme.typography.titleSmall)
        if (file.description.isNotBlank()) {
            Text(file.description, style = MaterialTheme.typography.bodySmall)
        }
        Text(file.displayBody.take(240), maxLines = 3, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun QuickHighlightSettingsDialog(
    displaySetting: DisplaySetting,
    onUpdate: (DisplaySetting) -> Unit,
    onDismiss: () -> Unit,
) {
    ReadingDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_page_menu_highlight_font)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                HighlightFontSettingsContent(displaySetting, onUpdate)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
