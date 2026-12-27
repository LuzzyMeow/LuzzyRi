package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.FlowRow
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.ui.FormScopeTitle
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.components.ui.ReadingDialog
import me.rerere.rikkahub.data.datastore.resolvedChatModelId
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.ai.provider.ModelType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.computeRpMemoryCompression
import me.rerere.rikkahub.data.model.RpMemoryEntry
import me.rerere.rikkahub.data.model.RpMemoryRecallTrace
import me.rerere.rikkahub.data.model.RpMemoryMode
import me.rerere.rikkahub.data.repository.rpMemoryStats
import me.rerere.rikkahub.ui.components.ai.ModelField
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.ui.components.Select
import kotlin.math.roundToInt

@Composable
internal fun RpMemoryContent(
    vm: MemorySettingsVM,
    modifier: Modifier = Modifier,
    initialConversationId: String? = null,
    header: (LazyListScope.() -> Unit)? = null,
    footer: (LazyListScope.() -> Unit)? = null,
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val memories by vm.memories.collectAsStateWithLifecycle()
    val conversationOptions by vm.conversationOptions.collectAsStateWithLifecycle()
    val loadedConversation by vm.selectedConversation.collectAsStateWithLifecycle()
    val ownerId by vm.selectedAssistantId.collectAsStateWithLifecycle()
    val owner = settings.assistants.firstOrNull { it.id.toString() == ownerId }
    val navController = LocalNavController.current
    val selectedConversationId by vm.selectedConversationId.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val selectedConversation = loadedConversation?.takeIf {
        it.assistantId == owner?.id && it.id.toString() == selectedConversationId &&
            (initialConversationId == null || initialConversationId == selectedConversationId)
    }
    val target = resolveRpMemoryTarget(settings, ownerId, initialConversationId, selectedConversation)
    val selectedMemories = remember(memories, selectedConversation, target) {
        memories.filter { target?.owns(it) == true && it.conversationId == selectedConversation?.id?.toString() }
    }
    val stats = remember(selectedMemories) { selectedMemories.rpMemoryStats() }
    val messageById = remember(selectedConversation) {
        selectedConversation?.currentMessages
            ?.associateBy { it.id.toString() }
            .orEmpty()
    }
    val compression = remember(selectedConversation, selectedMemories, settings.rpMemory.summaryKeepFloors) {
        selectedConversation?.let { conversation ->
            computeRpMemoryCompression(
                messages = conversation.currentMessages,
                entries = selectedMemories,
                keepFloors = settings.rpMemory.summaryKeepFloors,
            )
        }
    }
    val currentConversationTitle = selectedConversation?.title?.takeIf { it.isNotBlank() }
    var confirmClear by remember(target) { mutableStateOf(false) }
    var pendingDelete by remember(target, selectedConversationId) { mutableStateOf<RpMemoryEntry?>(null) }
    var recallQuery by remember(target, selectedConversationId) { mutableStateOf("") }
    var recallTrace by remember(target, selectedConversationId) { mutableStateOf<RpMemoryRecallTrace?>(null) }
    var recallTested by remember(target, selectedConversationId) { mutableStateOf(false) }
    var recallRunning by remember(target, selectedConversationId) { mutableStateOf(false) }
    val sessionOnly = initialConversationId != null
    val clearLabel = stringResource(if (sessionOnly) R.string.reading_session_clear else R.string.luzzy_memory_clear)
    val fillLabel = stringResource(if (sessionOnly) R.string.reading_session_fill else R.string.luzzy_memory_backfill)
    val actionScope = if (sessionOnly) stringResource(R.string.reading_session_actions)
        else stringResource(R.string.reading_role_actions, owner?.name.orEmpty())
    val recallScope = rememberCoroutineScope()
    val summaryModel = rememberModelListState(
        modelId = settings.memoryModelId ?: settings.resolvedChatModelId,
        providers = settings.providers,
        type = ModelType.CHAT,
    )
    val embeddingModel = rememberModelListState(
        modelId = settings.rpMemory.embeddingModelId,
        providers = settings.providers,
        type = ModelType.EMBEDDING,
    )

    if (confirmClear && target != null) {
        ReadingDialog(
            onDismissRequest = { confirmClear = false },
            title = {
                Text(if (sessionOnly) clearLabel else stringResource(R.string.luzzy_memory_clear_confirm_title))
            },
            text = {
                Column {
                    Text(if (sessionOnly) currentConversationTitle ?: actionScope else actionScope)
                    Text(stringResource(if (sessionOnly) R.string.reading_session_confirm else R.string.luzzy_memory_clear_confirm))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.clear(target)
                        confirmClear = false
                    }
                ) {
                    Text(clearLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.luzzy_memory_cancel))
                }
            },
        )
    }

    pendingDelete?.let { entry ->
        ReadingDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.luzzy_memory_delete_title)) },
            text = { Text(stringResource(R.string.luzzy_memory_delete_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteMemory(entry)
                        pendingDelete = null
                    }
                ) {
                    Text(stringResource(R.string.luzzy_memory_confirm_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.luzzy_memory_cancel))
                }
            },
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        header?.invoke(this)
        if (target == null && sessionOnly) {
            item {
                Text(stringResource(R.string.reading_memory_unavailable), modifier = Modifier.padding(16.dp))
            }
            return@LazyColumn
        }
        if (!sessionOnly) {
            item {
                FormScopeTitle(
                    title = stringResource(R.string.luzzy_memory_mode_rp),
                    description = stringResource(R.string.reading_memory_rp),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (initialConversationId != null) {
            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    CardGroup(title = { Text(stringResource(R.string.luzzy_memory_current_conversation)) }) {
                        formItem(
                            headlineContent = {
                                Text(
                                    currentConversationTitle
                                        ?: stringResource(R.string.luzzy_memory_current_conversation)
                                )
                            },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        R.string.luzzy_memory_current_count,
                                        selectedMemories.size,
                                    )
                                )
                            },
                        ) {
                            if (selectedConversation == null) {
                                Text(stringResource(R.string.luzzy_memory_current_empty))
                            }
                        }
                    }
                }
            }

            if (settings.rpMemory.enabled) {
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        CardGroup(title = { Text(stringResource(R.string.luzzy_memory_recall_title)) }) {
                            formItem(
                                supportingContent = {
                                    Text(stringResource(R.string.luzzy_memory_embedding_query_desc))
                                },
                            ) {
                                OutlinedTextField(
                                    value = recallQuery,
                                    onValueChange = {
                                        recallQuery = it
                                        recallTested = false
                                    },
                                    label = { Text(stringResource(R.string.luzzy_memory_embedding_query)) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                )
                                FilledTonalButton(
                                    enabled = recallQuery.isNotBlank() && !recallRunning && selectedConversation != null,
                                    onClick = {
                                        val conversationId = selectedConversation?.id?.toString() ?: return@FilledTonalButton
                                        recallRunning = true
                                        recallTested = false
                                        recallScope.launch {
                                            recallTrace = vm.testRecall(
                                                conversationId = conversationId,
                                                query = recallQuery.trim(),
                                                entries = selectedMemories,
                                            )
                                            recallTested = true
                                            recallRunning = false
                                        }
                                    },
                                ) {
                                    Text(stringResource(R.string.luzzy_memory_embedding_test))
                                }
                                if (recallRunning) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                                if (recallTested) {
                                    when {
                                        settings.rpMemory.mode != RpMemoryMode.ENHANCED ||
                                            settings.rpMemory.embeddingModelId == null || recallTrace == null ->
                                            Text(stringResource(R.string.luzzy_memory_embedding_not_available))

                                        recallTrace?.error != null ->
                                            Text(
                                                stringResource(
                                                    R.string.luzzy_memory_embedding_failed,
                                                    recallTrace?.error.orEmpty(),
                                                ),
                                                color = MaterialTheme.colorScheme.error,
                                            )

                                        recallTrace?.recalls.isNullOrEmpty() ->
                                            Text(stringResource(R.string.luzzy_memory_embedding_no_result))

                                        else -> {
                                            val trace = recallTrace ?: return@formItem
                                            Text(
                                                stringResource(
                                                    R.string.luzzy_memory_embedding_recalled,
                                                    trace.recalls.size,
                                                ),
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                            trace.recalls.forEach { recall ->
                                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        "M" + recall.entry.memoryNo + " · " +
                                                            stringResource(
                                                                R.string.luzzy_memory_embedding_similarity,
                                                                "%.1f".format(recall.score * 100f),
                                                            ),
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                    Text(
                                                        recall.entry.summary,
                                                        style = MaterialTheme.typography.bodySmall,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (settings.rpMemory.enabled) {
            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    CardGroup(title = { Text(stringResource(R.string.luzzy_memory_stats)) }) {
                        formItem {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                                StatCell(stringResource(R.string.luzzy_memory_stats_total), stats.total)
                                StatCell(stringResource(R.string.luzzy_memory_stats_base), stats.base)
                                StatCell(stringResource(R.string.luzzy_memory_stats_secondary), stats.secondary)
                                StatCell(stringResource(R.string.luzzy_memory_stats_embedded), stats.embedded)
                            }
                        }
                    }
                }
            }

            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    CardGroup(title = { Text(stringResource(R.string.luzzy_memory_prediction_title)) }) {
                        if (conversationOptions.isEmpty()) {
                            formItem(
                                supportingContent = {
                                    Text(stringResource(R.string.luzzy_memory_no_conversation))
                                },
                            ) {
                                Text(stringResource(R.string.luzzy_memory_empty))
                            }
                        } else {
                        if (!sessionOnly) {
                            formItem(
                                headlineContent = { Text(stringResource(R.string.luzzy_memory_conversation)) },
                            ) {
                                Select(
                                    options = conversationOptions,
                                    selectedOption = conversationOptions.firstOrNull { it.id == selectedConversationId },
                                    onOptionSelected = { option -> option?.let { vm.selectConversation(it.id) } },
                                    optionToString = { option -> option?.let { "${it.title} (${it.memoryCount})" }.orEmpty() },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                selectedConversation?.let { conversation ->
                                    TextButton(onClick = {
                                        navController.navigate(Screen.ConversationMemory(conversation.id.toString()))
                                    }) { Text(stringResource(R.string.reading_session_view)) }
                                }
                            }
                        }
                            if (compression != null) {
                                formItem(
                                    supportingContent = {
                                        Text(stringResource(R.string.luzzy_memory_prediction_desc))
                                    },
                                ) {
                                    Text(
                                        stringResource(
                                            R.string.luzzy_memory_compression_value,
                                            compression.originalChars,
                                            compression.compressedChars,
                                        ),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(
                                        stringResource(
                                            R.string.luzzy_memory_compression_token,
                                            compression.originalTokens,
                                            compression.compressedTokens,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    LinearProgressIndicator(
                                        progress = {
                                            if (compression.originalChars > 0) {
                                                (compression.compressedChars.toFloat() /
                                                    compression.originalChars).coerceIn(0f, 1f)
                                            } else {
                                                0f
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Text(
                                        text = compression.compressionRate?.let { rate ->
                                            stringResource(R.string.luzzy_memory_rate, rate)
                                        } ?: stringResource(R.string.luzzy_memory_rate_none),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        stringResource(
                                            R.string.luzzy_memory_keep_note,
                                            compression.keepFloors,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

        }

        item {
            FormScopeTitle(
                title = stringResource(R.string.reading_memory_shared),
                description = stringResource(R.string.luzzy_memory_enable_desc),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                CardGroup {
                    switchItem(
                        checked = settings.rpMemory.enabled,
                        onCheckedChange = { enabled ->
                            vm.updateMemorySettings { it.copy(enabled = enabled) }
                        },
                        headlineContent = { Text(stringResource(R.string.luzzy_memory_enable)) },
                    )
                    if (settings.rpMemory.enabled) {
                        formItem(
                            headlineContent = { Text(stringResource(R.string.luzzy_memory_mode)) },
                        ) {
                            Select(
                                options = RpMemoryMode.entries,
                                selectedOption = settings.rpMemory.mode,
                                onOptionSelected = { mode ->
                                    vm.updateMemorySettings { it.copy(mode = mode) }
                                },
                                optionToString = { mode ->
                                    when (mode) {
                                        RpMemoryMode.CLASSIC -> stringResource(R.string.luzzy_memory_mode_classic)
                                        RpMemoryMode.ENHANCED -> stringResource(R.string.luzzy_memory_mode_enhanced)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        if (settings.rpMemory.enabled) {
            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    CardGroup {
                        formItem(
                            headlineContent = { Text(stringResource(R.string.luzzy_memory_summary_model)) },
                            supportingContent = { Text(stringResource(R.string.luzzy_memory_summary_model_desc)) },
                        ) {
                            ModelField(
                                model = summaryModel.currentModel,
                                onClick = { summaryModel.open() },
                            )
                            if (settings.memoryModelId != null) {
                                TextButton(
                                    onClick = {
                                        vm.updateSettings { it.copy(memoryModelId = null) }
                                    },
                                    modifier = Modifier.align(Alignment.End),
                                ) {
                                    Text(stringResource(R.string.luzzy_memory_follow_chat_model))
                                }
                            }
                        }
                        if (settings.rpMemory.mode == RpMemoryMode.ENHANCED) {
                            formItem(
                                headlineContent = { Text(stringResource(R.string.luzzy_memory_embedding_model)) },
                                supportingContent = { Text(stringResource(R.string.luzzy_memory_embedding_model_desc)) },
                            ) {
                                ModelField(
                                    model = embeddingModel.currentModel,
                                    onClick = { embeddingModel.open() },
                                )
                            }
                        }
                    }
                }
            }

            item {
                RpMemoryRangeCard(
                    keepFloors = settings.rpMemory.summaryKeepFloors,
                    concurrency = settings.rpMemory.classicConcurrency,
                    onKeepFloors = { value -> vm.updateMemorySettings { it.copy(summaryKeepFloors = value) } },
                    onConcurrency = { value -> vm.updateMemorySettings { it.copy(classicConcurrency = value) } },
                )
            }

            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    CardGroup(title = { Text(stringResource(R.string.luzzy_memory_recent)) }) {
                        val timelineMemories = selectedMemories.sortedByDescending { it.turnEnd }
                        if (timelineMemories.isEmpty()) {
                            item(headlineContent = { Text(stringResource(R.string.luzzy_memory_empty)) })
                        } else {
                            timelineMemories.take(100).forEach { entry ->
                                val assistantName = settings.assistants
                                    .firstOrNull { it.id.toString() == entry.assistantId }
                                    ?.name
                                    .orEmpty()
                                    .ifBlank { entry.assistantId.take(8) }
                                val userChars = entry.sourceUserIds
                                    .mapNotNull { id -> messageById[id]?.toText()?.length }
                                    .takeIf { it.isNotEmpty() }
                                    ?.sum()
                                    ?: entry.sourceUserText.length
                                val assistantChars = entry.sourceAssistantIds
                                    .mapNotNull { id -> messageById[id]?.toText()?.length }
                                    .takeIf { it.isNotEmpty() }
                                    ?.sum()
                                    ?: entry.sourceAssistantText.length
                                val originalChars = userChars + assistantChars
                                val compressedChars = if (entry.secondaryCompressed) {
                                    "[M${entry.memoryNo}]\n".length + entry.summary.length
                                } else {
                                    userChars + entry.summary.length
                                }
                                item(
                                    overlineContent = {
                                        Text(
                                            "$assistantName · " + stringResource(
                                                R.string.luzzy_memory_turn,
                                                entry.turnStart,
                                                entry.turnEnd,
                                            )
                                        )
                                    },
                                    headlineContent = {
                                        Text(
                                            text = entry.summary,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    supportingContent = {
                                        val charLabel = if (originalChars > 0) {
                                            stringResource(
                                                R.string.luzzy_memory_chars_arrow,
                                                originalChars,
                                                compressedChars,
                                            )
                                        } else {
                                            null
                                        }
                                        Text(
                                            buildList {
                                                add("M${entry.memoryNo}")
                                                charLabel?.let(::add)
                                                if (entry.secondaryCompressed) {
                                                    add(stringResource(R.string.luzzy_memory_secondary))
                                                }
                                                add(
                                                    stringResource(
                                                        if (entry.embeddingQ != null) {
                                                            R.string.luzzy_memory_embedded
                                                        } else {
                                                            R.string.luzzy_memory_not_embedded
                                                        }
                                                    )
                                                )
                                            }.joinToString(" · ")
                                        )
                                    },
                                    trailingContent = {
                                        Row {
                                            IconButton(onClick = { vm.retryMemory(entry) }) {
                                                Icon(
                                                    HugeIcons.Refresh01,
                                                    contentDescription = stringResource(R.string.luzzy_memory_retry),
                                                )
                                            }
                                            IconButton(onClick = { pendingDelete = entry }) {
                                                Icon(
                                                    HugeIcons.Delete01,
                                                    contentDescription = stringResource(R.string.luzzy_memory_delete),
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (target != null) {
                item {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FormScopeTitle(title = actionScope, description = stringResource(R.string.luzzy_memory_backfill_desc))
                        if (progress.running) {
                            if (progress.total > 0) {
                                LinearProgressIndicator(
                                    progress = { (progress.completed.toFloat() / progress.total).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                        if (progress.message.isNotBlank()) {
                            Text(progress.message, style = MaterialTheme.typography.bodyMedium)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (progress.running) {
                                OutlinedButton(onClick = vm::stopBackfill) { Text(stringResource(R.string.luzzy_memory_stop)) }
                            } else {
                                FilledTonalButton(onClick = vm::startBackfill) { Text(fillLabel) }
                                TextButton(onClick = { confirmClear = true }) {
                                    Text(clearLabel, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }

        footer?.invoke(this)
    }

    ModelListSheet(summaryModel) { model ->
        vm.updateSettings { it.copy(memoryModelId = model.id) }
    }
    ModelListSheet(embeddingModel) { model ->
        vm.updateMemorySettings { it.copy(embeddingModelId = model.id) }
    }
}

@Composable
private fun RpMemoryRangeCard(
    keepFloors: Int,
    concurrency: Int,
    onKeepFloors: (Int) -> Unit,
    onConcurrency: (Int) -> Unit,
) {
    var floors by remember(keepFloors) { mutableFloatStateOf(keepFloors.toFloat()) }
    var jobs by remember(concurrency) { mutableFloatStateOf(concurrency.toFloat()) }

    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        CardGroup {
            formItem(
                headlineContent = { Text(stringResource(R.string.luzzy_memory_keep_floors)) },
                supportingContent = { Text(stringResource(R.string.luzzy_memory_keep_floors_desc)) },
                trailingContent = {
                    CardGroupValue(
                        text = stringResource(R.string.luzzy_memory_floors_value, floors.roundToInt())
                    )
                },
            ) {
                Slider(
                    value = floors,
                    onValueChange = { floors = it },
                    onValueChangeFinished = { onKeepFloors(floors.roundToInt()) },
                    valueRange = 10f..50f,
                    steps = 19,
                )
            }
            formItem(
                headlineContent = { Text(stringResource(R.string.luzzy_memory_concurrency)) },
                supportingContent = { Text(stringResource(R.string.luzzy_memory_concurrency_desc)) },
                trailingContent = {
                    CardGroupValue(
                        text = stringResource(R.string.luzzy_memory_concurrency_value, jobs.roundToInt())
                    )
                },
            ) {
                Slider(
                    value = jobs,
                    onValueChange = { jobs = it },
                    onValueChangeFinished = { onConcurrency(jobs.roundToInt()) },
                    valueRange = 1f..10f,
                    steps = 8,
                )
            }
        }
    }
}

@Composable
private fun StatCell(label: String, value: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
