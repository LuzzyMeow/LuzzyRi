package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.ui.components.RikkaConfirmDialog
import kotlin.uuid.Uuid

/** 建卡和导卡先选记忆类别，创建后不可再改；默认助手等内置角色不经过这里。 */
@Composable
internal fun MemoryChoiceDialog(
    show: Boolean,
    selected: AssistantMemoryMode?,
    onSelect: (AssistantMemoryMode) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    RikkaConfirmDialog(
        show = show,
        title = stringResource(R.string.luzzy_memory_choose_title),
        confirmText = stringResource(R.string.luzzy_memory_choose_confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = { if (selected != null) onConfirm() },
        onDismiss = onDismiss,
        confirmEnabled = selected != null,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(R.string.luzzy_memory_choose_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MemoryChoiceOption(
                mode = AssistantMemoryMode.RP,
                title = stringResource(R.string.luzzy_memory_choose_rp_title),
                detail = stringResource(R.string.luzzy_memory_choose_rp_desc),
                selected = selected == AssistantMemoryMode.RP,
                onClick = { onSelect(AssistantMemoryMode.RP) },
            )
            MemoryChoiceOption(
                mode = AssistantMemoryMode.NORMAL,
                title = stringResource(R.string.luzzy_memory_choose_normal_title),
                detail = stringResource(R.string.luzzy_memory_choose_normal_desc),
                selected = selected == AssistantMemoryMode.NORMAL,
                onClick = { onSelect(AssistantMemoryMode.NORMAL) },
            )
        }
    }
}

@Composable
private fun MemoryChoiceOption(
    mode: AssistantMemoryMode,
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh
            )
            .border(
                width = 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outlineVariant,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun BatchMemoryChoiceDialog(
    show: Boolean,
    items: List<PendingAssistantImport>,
    failures: List<AssistantImportFailure>,
    importing: Boolean,
    onSelectMode: (Uuid, AssistantMemoryMode) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val allChosen = items.isNotEmpty() && items.all { it.memoryMode != null }
    RikkaConfirmDialog(
        show = show,
        title = stringResource(R.string.luzzyri_v250_import_queue_title),
        confirmText = stringResource(R.string.luzzyri_v250_import_queue_confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmEnabled = allChosen && !importing,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.luzzyri_v250_import_queue_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            items.forEach { item ->
                PendingImportChoiceCard(
                    item = item,
                    importing = importing,
                    onSelectMode = onSelectMode,
                )
            }
            if (failures.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.luzzyri_v250_import_failed_files, failures.size),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                failures.forEach { failure ->
                    Text(
                        text = stringResource(
                            R.string.luzzyri_v250_import_failure_line,
                            failure.fileName,
                            failure.reason,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingImportChoiceCard(
    item: PendingAssistantImport,
    importing: Boolean,
    onSelectMode: (Uuid, AssistantMemoryMode) -> Unit,
) {
    val assistant = item.result.assistant
    val sourceLabel = stringResource(
        when (item.source) {
            AssistantImportSource.PNG_CARD -> R.string.luzzyri_v250_import_source_png
            AssistantImportSource.JSON_CARD -> R.string.assistant_importer_import_tavern_json
            AssistantImportSource.CHARX -> R.string.luzzyri_v250_import_source_charx
            AssistantImportSource.PLAIN_IMAGE -> R.string.luzzyri_v250_import_source_image
        }
    )
    val details = buildList {
        add(sourceLabel)
        item.fileName?.takeIf { it.isNotBlank() }?.let { add(it) }
        if (item.result.lorebooks.isNotEmpty()) {
            add(stringResource(R.string.luzzyri_v250_import_worldbooks, item.result.lorebooks.size))
        }
        if (item.result.uiScript != null) {
            add(stringResource(R.string.luzzyri_v250_import_ui_scripts, 1))
        }
    }.joinToString(" · ")

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                UIAvatar(
                    name = assistant.name,
                    value = assistant.avatar,
                    modifier = Modifier.size(42.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = assistant.name.ifBlank {
                            stringResource(R.string.assistant_page_default_assistant)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = item.memoryMode == AssistantMemoryMode.RP,
                    onClick = { onSelectMode(item.id, AssistantMemoryMode.RP) },
                    enabled = !importing,
                    label = { Text(stringResource(R.string.luzzyri_v250_import_memory_rp_short)) },
                )
                FilterChip(
                    selected = item.memoryMode == AssistantMemoryMode.NORMAL,
                    onClick = { onSelectMode(item.id, AssistantMemoryMode.NORMAL) },
                    enabled = !importing,
                    label = { Text(stringResource(R.string.luzzyri_v250_import_memory_normal_short)) },
                )
            }
        }
    }
}
