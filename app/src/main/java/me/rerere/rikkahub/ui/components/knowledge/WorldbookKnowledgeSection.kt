package me.rerere.rikkahub.ui.components.knowledge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.ModelType
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.knowledge.EmbeddingModelResolution
import me.rerere.rikkahub.data.knowledge.KnowledgeEmbeddingResolver
import me.rerere.rikkahub.data.knowledge.KnowledgeIndexWorker
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallDiagnosis
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallTester
import me.rerere.rikkahub.data.knowledge.supportsKnowledgeEmbeddings
import me.rerere.rikkahub.data.knowledge.supportsKnowledgeModel
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.ai.listDisplayName
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeEmbeddingResolver
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeRecallTester
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeRepository

private data class WorldbookKnowledgeRefresh(
    val base: KnowledgeBaseEntity,
    val chunkCount: Int,
    val items: List<KnowledgeItemEntity>,
    val resolution: EmbeddingModelResolution,
    val diagnosis: KnowledgeRecallDiagnosis,
    val rebuildQueued: Boolean,
)

/**
 * 世界书设置中的「知识内容」分区。
 *
 * 把原知识库详情页的核心能力（导入、条目列表与重试删除、索引重建、
 * 召回测试、嵌入模型选择）内嵌到 Lorebook 编辑页。
 */
@Composable
fun WorldbookKnowledgeSection(
    book: Lorebook,
    assistant: Assistant? = null,
    onBookEdit: (Lorebook) -> Unit,
) {
    val repository: KnowledgeRepository = rememberKnowledgeRepository()
    val resolver: KnowledgeEmbeddingResolver = rememberKnowledgeEmbeddingResolver()
    val tester: KnowledgeRecallTester = rememberKnowledgeRecallTester()
    val settings = LocalSettings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val baseId = book.id.toString()
    var base by remember(baseId) { mutableStateOf<KnowledgeBaseEntity?>(null) }
    var items by remember(baseId) { mutableStateOf<List<KnowledgeItemEntity>>(emptyList()) }
    var chunkCount by remember(baseId) { mutableStateOf(0) }
    var diagnosis by remember(baseId, book.knowledgeEmbeddingModelId) {
        mutableStateOf<KnowledgeRecallDiagnosis?>(null)
    }
    var resolution by remember(baseId, book.knowledgeEmbeddingModelId) {
        mutableStateOf<EmbeddingModelResolution?>(null)
    }
    var showAddSheet by remember { mutableStateOf(false) }
    var showRecallSheet by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var topKText by remember(book.id) { mutableStateOf(book.knowledgeTopK.toString()) }
    var thresholdText by remember(book.id) { mutableStateOf("%.2f".format(book.knowledgeThreshold)) }
    var maxCharsText by remember(book.id) { mutableStateOf(book.knowledgeMaxChars.toString()) }

    LaunchedEffect(book.knowledgeTopK) {
        if (topKText.toIntOrNull() != book.knowledgeTopK) topKText = book.knowledgeTopK.toString()
    }
    LaunchedEffect(book.knowledgeThreshold) {
        if (thresholdText.toFloatOrNull() != book.knowledgeThreshold) {
            thresholdText = "%.2f".format(book.knowledgeThreshold)
        }
    }
    LaunchedEffect(book.knowledgeMaxChars) {
        if (maxCharsText.toIntOrNull() != book.knowledgeMaxChars) {
            maxCharsText = book.knowledgeMaxChars.toString()
        }
    }

    val embeddingState = rememberModelListState(
        modelId = book.knowledgeEmbeddingModelId,
        providers = settings.providers
            .filter(::supportsKnowledgeEmbeddings)
            .map { provider ->
                provider.copyProvider(
                    models = provider.models.filter { model -> supportsKnowledgeModel(provider, model) }
                )
            },
        type = ModelType.EMBEDDING,
    )

    suspend fun refresh() {
        val snapshot = withContext(Dispatchers.IO) {
            val previous = repository.getBase(baseId)
            val ensured = repository.ensureBaseForLorebook(
                baseId = baseId,
                name = book.name,
                embeddingModelId = null,
                topK = book.knowledgeTopK,
                threshold = book.knowledgeThreshold,
            )
            val resolutionValue = resolver.resolveForWorldbook(book, assistant)
            var rebuildQueued = false
            resolutionValue.resolved?.let { resolved ->
                val bindingChanged = previous != null && previous.embeddingModelId != resolved.modelId
                repository.syncWorldbookEmbeddingBinding(baseId, resolved.modelId, resolved.providerId)
                val hadIndex = previous != null && (previous.dimensions > 0 || previous.generation > 0)
                if (bindingChanged && hadIndex) {
                    KnowledgeIndexWorker.enqueue(context, baseId, resolved)
                    rebuildQueued = true
                }
            }
            val freshBase = repository.getBase(baseId) ?: ensured
            WorldbookKnowledgeRefresh(
                base = freshBase,
                chunkCount = repository.countChunks(baseId, freshBase.generation),
                items = repository.listItems(baseId),
                resolution = resolutionValue,
                diagnosis = tester.diagnoseForWorldbook(book, assistant),
                rebuildQueued = rebuildQueued,
            )
        }
        base = snapshot.base
        chunkCount = snapshot.chunkCount
        items = snapshot.items
        resolution = snapshot.resolution
        diagnosis = snapshot.diagnosis
        if (snapshot.resolution.usedFallback && book.knowledgeEmbeddingModelId != null) {
            // 旧知识库迁移来的显式模型已失效；自动切回「跟随记忆设置」，避免每次都提示重建。
            onBookEdit(book.copy(knowledgeEmbeddingModelId = null))
        }
        if (snapshot.rebuildQueued) {
            message = context.getString(R.string.worldbook_knowledge_rebuild_started)
        }
    }

    LaunchedEffect(
        baseId,
        book.name,
        book.knowledgeEmbeddingModelId,
        book.knowledgeTopK,
        book.knowledgeThreshold,
        assistant?.id,
        assistant?.memoryMode,
        assistant?.memoryEmbeddingModelId,
        settings.rpMemory.enabled,
        settings.rpMemory.embeddingModelId,
    ) {
        refresh()
    }

    fun rebuild() {
        scope.launch {
            busy = true
            runCatching {
                refresh()
                val resolved = resolution?.resolved
                if (resolved != null) {
                    KnowledgeIndexWorker.enqueue(context, baseId, resolved)
                    message = context.getString(R.string.worldbook_knowledge_rebuild_started)
                } else {
                    message = resolution?.message
                        ?: context.getString(R.string.worldbook_knowledge_embedding_unbound)
                }
            }.onFailure { message = it.message }
            busy = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.worldbook_knowledge_section_title),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = stringResource(R.string.worldbook_knowledge_section_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TextButton(onClick = { embeddingState.open() }) {
            val explicitModelId = book.knowledgeEmbeddingModelId
            val resolved = resolution?.resolved
            val modelLabel = when {
                explicitModelId != null -> resolved?.let {
                    "${it.providerSetting.name} / ${it.model.listDisplayName()}"
                } ?: stringResource(R.string.worldbook_knowledge_embedding_invalid, explicitModelId.toString())
                resolved != null -> stringResource(
                    R.string.worldbook_knowledge_embedding_follow_effective,
                    "${resolved.providerSetting.name} / ${resolved.model.listDisplayName()}",
                )
                else -> stringResource(R.string.worldbook_knowledge_embedding_follow)
            }
            Text(
                text = buildString {
                    append(stringResource(R.string.worldbook_knowledge_embedding_model))
                    append("：")
                    append(modelLabel)
                }
            )
        }
        if (book.knowledgeEmbeddingModelId != null) {
            TextButton(onClick = { onBookEdit(book.copy(knowledgeEmbeddingModelId = null)) }) {
                Text(stringResource(R.string.worldbook_knowledge_embedding_follow))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.worldbook_knowledge_recall_enabled),
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = book.knowledgeRecallEnabled,
                onCheckedChange = { onBookEdit(book.copy(knowledgeRecallEnabled = it)) },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = topKText,
                onValueChange = { text ->
                    topKText = text.filter { it.isDigit() }
                    topKText.toIntOrNull()?.let { value ->
                        onBookEdit(book.copy(knowledgeTopK = value.coerceIn(1, 20)))
                    }
                },
                label = { Text(stringResource(R.string.worldbook_knowledge_top_k)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = thresholdText,
                onValueChange = { text ->
                    thresholdText = text.filter { it.isDigit() || it == '.' }
                    thresholdText.toFloatOrNull()?.let { value ->
                        onBookEdit(book.copy(knowledgeThreshold = value.coerceIn(0f, 1f)))
                    }
                },
                label = { Text(stringResource(R.string.worldbook_knowledge_threshold)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = maxCharsText,
            onValueChange = { text ->
                maxCharsText = text.filter { it.isDigit() }
                maxCharsText.toIntOrNull()?.let { value ->
                    onBookEdit(book.copy(knowledgeMaxChars = value.coerceIn(200, 100_000)))
                }
            },
            label = { Text(stringResource(R.string.worldbook_knowledge_max_chars)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val reason = diagnosis?.reason ?: resolution?.message
        if (diagnosis?.ready == false && !reason.isNullOrBlank()) {
            Text(
                text = reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (base != null) {
            val indexStatus = when (base?.status) {
                KnowledgeBaseEntity.STATUS_INDEXING -> stringResource(R.string.worldbook_knowledge_status_indexing)
                KnowledgeBaseEntity.STATUS_FAILED -> stringResource(R.string.worldbook_knowledge_status_failed)
                else -> stringResource(R.string.worldbook_knowledge_status_idle)
            }
            Text(
                text = stringResource(
                    R.string.worldbook_knowledge_status_summary,
                    indexStatus,
                    items.size,
                    chunkCount,
                    base?.generation ?: 0,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(onClick = { showAddSheet = true }) {
                Text(stringResource(R.string.worldbook_knowledge_add))
            }
            Button(enabled = !busy, onClick = { rebuild() }) {
                Text(stringResource(R.string.worldbook_knowledge_rebuild))
            }
            OutlinedButton(onClick = { showRecallSheet = true }) {
                Text(stringResource(R.string.worldbook_knowledge_recall_test))
            }
        }
        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }

        if (items.isEmpty()) {
            Text(
                text = stringResource(R.string.worldbook_knowledge_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items.forEach { item ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.bodyMedium)
                                val typeLabel = when (item.type) {
                                    KnowledgeItemEntity.TYPE_FILE -> "文件"
                                    KnowledgeItemEntity.TYPE_NOTE -> "笔记"
                                    KnowledgeItemEntity.TYPE_URL -> "链接"
                                    KnowledgeItemEntity.TYPE_DIRECTORY -> "目录"
                                    else -> item.type
                                }
                                Text(
                                    text = "$typeLabel · ${item.status}" +
                                        (item.errorMessage?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.status == KnowledgeItemEntity.STATUS_FAILED) {
                                        MaterialTheme.colorScheme.error
                                    } else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (item.status == KnowledgeItemEntity.STATUS_FAILED) {
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            repository.updateItem(
                                                item.copy(
                                                    status = KnowledgeItemEntity.STATUS_IDLE,
                                                    errorCode = null,
                                                    errorMessage = null,
                                                )
                                            )
                                            val resolved = resolution?.resolved
                                            if (resolved != null) {
                                                KnowledgeIndexWorker.enqueue(context, baseId, resolved)
                                            } else {
                                                message = resolution?.message
                                                    ?: context.getString(R.string.worldbook_knowledge_embedding_unbound)
                                            }
                                            refresh()
                                        }.onFailure { message = it.message }
                                    }
                                }) { Text(stringResource(R.string.worldbook_knowledge_item_retry)) }
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        repository.deleteItem(item.id)
                                        refresh()
                                    }.onFailure { message = it.message }
                                }
                            }) { Text(stringResource(R.string.worldbook_knowledge_item_delete)) }
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        AddKnowledgeItemSheet(
            baseId = baseId,
            worldbookOverride = book,
            parentId = null,
            onDismiss = { showAddSheet = false },
            onAdded = { addedMessage ->
                showAddSheet = false
                message = addedMessage
                scope.launch { refresh() }
            },
        )
    }

    if (showRecallSheet) {
        RecallTestSheet(
            baseId = baseId,
            worldbookOverride = book,
            onDismiss = { showRecallSheet = false },
        )
    }

    ModelListSheet(embeddingState) { model ->
        onBookEdit(book.copy(knowledgeEmbeddingModelId = model.id))
        embeddingState.close()
    }
}
