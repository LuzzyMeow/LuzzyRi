package me.rerere.rikkahub.ui.components.knowledge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.ai.provider.ModelType
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeIndexWorker
import me.rerere.rikkahub.data.knowledge.supportsKnowledgeEmbeddings
import me.rerere.rikkahub.data.knowledge.supportsKnowledgeModel
import me.rerere.ai.provider.ProviderSetting
import androidx.work.await
import kotlinx.coroutines.CancellationException
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.listDisplayName
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.knowledge.KNOWLEDGE_CHUNK_SIZE_MAX
import me.rerere.rikkahub.ui.pages.knowledge.KNOWLEDGE_CHUNK_SIZE_MIN
import me.rerere.rikkahub.ui.pages.knowledge.KNOWLEDGE_TOP_K_MAX
import me.rerere.rikkahub.ui.pages.knowledge.KNOWLEDGE_TOP_K_MIN
import me.rerere.rikkahub.ui.pages.knowledge.KnowledgeRagDraft
import me.rerere.rikkahub.ui.pages.knowledge.KnowledgeRagValidation
import me.rerere.rikkahub.ui.pages.knowledge.applyTo
import me.rerere.rikkahub.ui.pages.knowledge.validateKnowledgeRagDraft
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeEmbeddingResolver
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeRepository

/**
 * RAG 配置弹层（`docs/knowledge-base-ui.md` §3.4 / §4.7）。
 *
 * 分区顺序固定：文件处理 → 嵌入 → 检索 → 高级分段。
 * 所有编辑写进 draft，底部「保存」才提交；换嵌入模型且库已有向量时弹重建确认。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RagConfigSheet(
    baseId: String,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val repository = rememberKnowledgeRepository()
    val resolver = rememberKnowledgeEmbeddingResolver()
    val settings = LocalSettings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    var base by remember { mutableStateOf<KnowledgeBaseEntity?>(null) }
    var draft by remember { mutableStateOf<KnowledgeRagDraft?>(null) }
    var saving by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var showRebuildConfirm by remember { mutableStateOf(false) }

    val embeddingModelId = draft?.embeddingModelId?.let { runCatching { kotlin.uuid.Uuid.parse(it) }.getOrNull() }
    val embeddingState = rememberModelListState(
        modelId = embeddingModelId,
        providers = settings.providers.filter(::supportsKnowledgeEmbeddings).map { provider ->
            if (provider is ProviderSetting.Google) {
                provider.copy(models = provider.models.filter { supportsKnowledgeModel(provider, it) })
            } else provider
        },
        type = ModelType.EMBEDDING,
    )

    LaunchedEffect(baseId) {
        val loaded = repository.getBase(baseId) ?: return@LaunchedEffect
        base = loaded
        draft = KnowledgeRagDraft.from(loaded)
    }

    val current = draft
    val target = base
    val validation = current?.let(::validateKnowledgeRagDraft) ?: KnowledgeRagValidation()

    val savedText = stringResource(R.string.knowledge_rag_saved)
    val rebuildStartedText = stringResource(R.string.knowledge_rag_rebuild_started)

    fun commit(next: KnowledgeBaseEntity, reindex: Boolean) {
        saving = true
        scope.launch {
            try {
                val embedding = if (reindex) {
                    next.embeddingModelId?.let { resolver.findEmbeddingModel(it) }
                        ?: error("嵌入模型已停用或供应商不支持嵌入")
                } else null
                repository.updateRagSettings(next)
                if (embedding != null) KnowledgeIndexWorker.enqueue(context, baseId, embedding).await()
                onSaved(if (reindex) rebuildStartedText else savedText)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message
            } finally {
                saving = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 680.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.knowledge_rag_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (current == null || target == null) {
                Text(
                    text = stringResource(R.string.knowledge_rag_section_file),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // ---- 文件处理 ----
                    SectionTitle(stringResource(R.string.knowledge_rag_section_file))
                    CardGroup {
                        item(
                            headlineContent = { Text(stringResource(R.string.knowledge_rag_section_file)) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        R.string.knowledge_add_file_hint,
                                        "txt, md, csv, pdf, docx, xlsx, pptx, epub, jpg, png (Gemini embedding 2)",
                                    )
                                )
                            },
                        )
                    }

                    // ---- 嵌入 ----
                    SectionTitle(stringResource(R.string.knowledge_rag_section_embedding))
                    Text(
                        stringResource(R.string.knowledge_embedding_media_support),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    CardGroup {
                        item(
                            onClick = { embeddingState.open() },
                            headlineContent = { Text(stringResource(R.string.knowledge_rag_embedding_model)) },
                            supportingContent = {
                                val modelId = current.embeddingModelId
                                val uuid = modelId?.let { runCatching { kotlin.uuid.Uuid.parse(it) }.getOrNull() }
                                val model = uuid?.let { settings.findModelById(it) }
                                Text(
                                    if (model == null) {
                                        stringResource(R.string.knowledge_rag_embedding_none)
                                    } else {
                                        stringResource(R.string.knowledge_rag_embedding_auto, model.listDisplayName())
                                    }
                                )
                            },
                        )
                        if (target.dimensions > 0) {
                            item(
                                headlineContent = {
                                    Text(stringResource(R.string.knowledge_rag_dimensions, target.dimensions))
                                },
                            )
                        }
                    }

                    // ---- 检索 ----
                    SectionTitle(stringResource(R.string.knowledge_rag_section_retrieval))
                    CardGroup {
                        formItem(headlineContent = { Text(stringResource(R.string.knowledge_rag_top_k)) }) {
                            RagNumberField(
                                value = current.topK,
                                onValueChange = { draft = current.copy(topK = it) },
                                isError = validation.topKError,
                                supporting = if (validation.topKError) {
                                    stringResource(
                                        R.string.knowledge_rag_topk_invalid,
                                        KNOWLEDGE_TOP_K_MIN,
                                        KNOWLEDGE_TOP_K_MAX,
                                    )
                                } else {
                                    null
                                },
                            )
                        }
                        formItem(headlineContent = { Text(stringResource(R.string.knowledge_rag_threshold)) }) {
                            RagNumberField(
                                value = current.threshold,
                                onValueChange = { draft = current.copy(threshold = it) },
                                isError = validation.thresholdError,
                                decimal = true,
                                supporting = if (validation.thresholdError) {
                                    stringResource(R.string.knowledge_rag_threshold_invalid)
                                } else {
                                    null
                                },
                            )
                        }
                    }

                    // ---- 高级分段 ----
                    SectionTitle(stringResource(R.string.knowledge_rag_section_chunking))
                    CardGroup {
                        formItem(headlineContent = { Text(stringResource(R.string.knowledge_rag_chunk_strategy)) }) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = current.chunkStrategy == KnowledgeBaseEntity.CHUNK_STRATEGY_STRUCTURED,
                                    onClick = {
                                        draft = current.copy(
                                            chunkStrategy = KnowledgeBaseEntity.CHUNK_STRATEGY_STRUCTURED,
                                        )
                                    },
                                    label = { Text(stringResource(R.string.knowledge_rag_strategy_structured)) },
                                )
                                FilterChip(
                                    selected = current.chunkStrategy == KnowledgeBaseEntity.CHUNK_STRATEGY_DELIMITER,
                                    onClick = {
                                        draft = current.copy(
                                            chunkStrategy = KnowledgeBaseEntity.CHUNK_STRATEGY_DELIMITER,
                                        )
                                    },
                                    label = { Text(stringResource(R.string.knowledge_rag_strategy_delimiter)) },
                                )
                            }
                        }
                        if (current.chunkStrategy == KnowledgeBaseEntity.CHUNK_STRATEGY_DELIMITER) {
                            formItem(headlineContent = { Text(stringResource(R.string.knowledge_rag_separator)) }) {
                                RagNumberField(
                                    value = current.chunkSeparator,
                                    onValueChange = { draft = current.copy(chunkSeparator = it) },
                                    isError = false,
                                    numeric = false,
                                )
                            }
                        }
                        formItem(headlineContent = { Text(stringResource(R.string.knowledge_rag_chunk_size)) }) {
                            RagNumberField(
                                value = current.chunkSize,
                                onValueChange = { draft = current.copy(chunkSize = it) },
                                isError = validation.chunkSizeError,
                                supporting = if (validation.chunkSizeError) {
                                    stringResource(
                                        R.string.knowledge_rag_size_invalid,
                                        KNOWLEDGE_CHUNK_SIZE_MIN,
                                        KNOWLEDGE_CHUNK_SIZE_MAX,
                                    )
                                } else {
                                    null
                                },
                            )
                        }
                        formItem(headlineContent = { Text(stringResource(R.string.knowledge_rag_chunk_overlap)) }) {
                            RagNumberField(
                                value = current.chunkOverlap,
                                onValueChange = { draft = current.copy(chunkOverlap = it) },
                                isError = validation.chunkOverlapError,
                                supporting = if (validation.chunkOverlapError) {
                                    stringResource(R.string.knowledge_rag_overlap_invalid)
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }

                errorText?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                // 有字段非法时明说「先修正」，否则用户只会看到一个禁用的保存按钮（§4.7）
                if (!validation.isValid) {
                    Text(
                        text = stringResource(R.string.knowledge_rag_save_blocked),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.cancel))
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        enabled = validation.isValid && !saving,
                        onClick = {
                            val next = current.applyTo(target)
                            // 换嵌入模型且库已有向量：必须先确认再重建（§4.7）
                            val modelChanged = next.embeddingModelId != null && next.embeddingModelId != target.embeddingModelId
                            if (modelChanged && target.dimensions > 0) {
                                showRebuildConfirm = true
                            } else {
                                commit(next, reindex = modelChanged)
                            }
                        },
                    ) {
                        Text(stringResource(R.string.knowledge_save))
                    }
                }
            }
        }
    }

    ModelListSheet(embeddingState) { model ->
        draft = draft?.copy(embeddingModelId = model.id.toString())
        embeddingState.close()
    }

    val rebuildMessage = stringResource(
        R.string.knowledge_rag_rebuild_message,
        target?.itemCount ?: 0,
    )
    RikkaConfirmDialog(
        show = showRebuildConfirm,
        title = stringResource(R.string.knowledge_rag_rebuild_title),
        confirmText = stringResource(R.string.knowledge_rag_rebuild_confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            showRebuildConfirm = false
            val baseNow = base
            val draftNow = draft
            if (baseNow != null && draftNow != null) {
                commit(draftNow.applyTo(baseNow), reindex = true)
            }
        },
        onDismiss = { showRebuildConfirm = false },
    ) {
        Text(rebuildMessage)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun RagNumberField(
    value: String,
    onValueChange: (String) -> Unit,
    isError: Boolean,
    supporting: String? = null,
    decimal: Boolean = false,
    numeric: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        isError = isError,
        keyboardOptions = if (numeric) {
            KeyboardOptions(
                keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
            )
        } else {
            KeyboardOptions.Default
        },
        supportingText = supporting?.let { text -> { Text(text) } },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    )
}
