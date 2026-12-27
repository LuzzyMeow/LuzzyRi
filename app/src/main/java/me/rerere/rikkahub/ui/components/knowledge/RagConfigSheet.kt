package me.rerere.rikkahub.ui.components.knowledge

import me.rerere.rikkahub.ui.components.ui.ReadingSheet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.work.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeIndexWorker
import me.rerere.rikkahub.data.knowledge.supportsKnowledgeEmbeddings
import me.rerere.rikkahub.data.knowledge.supportsKnowledgeModel
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.listDisplayName
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeEmbeddingResolver
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeRepository
import me.rerere.ui.components.RikkaConfirmDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RagConfigSheet(baseId: String, onDismiss: () -> Unit, onSaved: (String) -> Unit) {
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
    var selectedModelId by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var warningText by remember { mutableStateOf<String?>(null) }
    var showRebuildConfirm by remember { mutableStateOf(false) }

    val selectedUuid = selectedModelId?.let { runCatching { kotlin.uuid.Uuid.parse(it) }.getOrNull() }
    val embeddingState = rememberModelListState(
        modelId = selectedUuid,
        providers = settings.providers.filter(::supportsKnowledgeEmbeddings).map { provider ->
            if (provider is ProviderSetting.Google) {
                provider.copyProvider(models = provider.models.filter { supportsKnowledgeModel(provider, it) })
            } else {
                provider.copyProvider(models = provider.models.filter { it.type == ModelType.EMBEDDING })
            }
        },
        type = ModelType.EMBEDDING,
    )

    LaunchedEffect(baseId) {
        repository.getBase(baseId)?.let { loaded ->
            base = loaded
            val configuredId = loaded.embeddingModelId
            val configured = configuredId?.let {
                runCatching { resolver.findEmbeddingModel(it, loaded.embeddingProviderId) }.getOrNull()
            }
            if (configuredId != null && configured == null) {
                val available = runCatching { resolver.availableEmbeddingModels() }.getOrDefault(emptyList())
                val fallback = available.firstOrNull { it.supportsMedia } ?: available.firstOrNull()
                selectedModelId = fallback?.modelId
                warningText = if (fallback == null) {
                    "原绑定嵌入模型 $configuredId 已失效，且当前没有可用的嵌入模型，请先在供应商中添加 EMBEDDING 模型"
                } else {
                    "原绑定嵌入模型 $configuredId 已失效，已自动预选 ${fallback.label()}；保存后将重建索引"
                }
            } else if (configuredId == null) {
                val available = runCatching { resolver.availableEmbeddingModels() }.getOrDefault(emptyList())
                val fallback = available.firstOrNull { it.supportsMedia } ?: available.firstOrNull()
                selectedModelId = fallback?.modelId
                warningText = fallback?.let {
                    "尚未绑定嵌入模型，已自动预选 ${it.label()}（可直接保存或切换为其它模型）"
                } ?: "当前没有可用的嵌入模型，请先在供应商中添加 EMBEDDING 模型"
            } else {
                selectedModelId = configuredId
                warningText = null
            }
        }
    }

    fun save(rebuild: Boolean) {
        val current = base ?: return
        val modelId = selectedModelId ?: return
        saving = true
        scope.launch {
            try {
                val resolved = resolver.findEmbeddingModel(modelId)
                    ?: error("嵌入模型已停用、类型不匹配或供应商不支持嵌入")
                val dimensions = resolver.probeDimensions(resolved)
                    ?: error("无法探测嵌入维度，请检查供应商 API Key、模型 ID 和接口地址")
                val normalized = current.copy(
                    embeddingModelId = resolved.modelId,
                    embeddingProviderId = resolved.providerId,
                    dimensions = dimensions,
                    chunkSize = KnowledgeBaseEntity.DEFAULT_CHUNK_SIZE,
                    chunkOverlap = KnowledgeBaseEntity.DEFAULT_CHUNK_OVERLAP,
                    chunkStrategy = KnowledgeBaseEntity.CHUNK_STRATEGY_STRUCTURED,
                    chunkSeparator = KnowledgeBaseEntity.DEFAULT_CHUNK_SEPARATOR,
                    topK = KnowledgeBaseEntity.DEFAULT_TOP_K,
                    threshold = 0f,
                    hybridSearch = false,
                )
                repository.updateRagSettings(normalized)
                repository.updateEmbeddingBinding(
                    id = baseId,
                    modelId = resolved.modelId,
                    providerId = resolved.providerId,
                    dimensions = dimensions,
                )
                if (rebuild) KnowledgeIndexWorker.enqueue(context, baseId, resolved).await()
                base = normalized
                errorText = null
                onSaved(if (rebuild) context.getString(R.string.knowledge_rag_rebuild_started) else context.getString(R.string.knowledge_rag_saved))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                errorText = error.message ?: "嵌入模型保存失败"
            } finally {
                saving = false
            }
        }
    }

    ReadingSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.knowledge_rag_title), style = MaterialTheme.typography.titleLarge)
            val current = base
            if (current == null) {
                Text(stringResource(R.string.knowledge_rag_section_embedding))
            } else {
                Text(stringResource(R.string.knowledge_embedding_media_support), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                CardGroup {
                    item(
                        onClick = { embeddingState.open() },
                        headlineContent = { Text(stringResource(R.string.knowledge_rag_embedding_model)) },
                        supportingContent = {
                            val model = selectedUuid?.let { settings.findModelById(it) }
                            Text(model?.let { stringResource(R.string.knowledge_rag_embedding_auto, it.listDisplayName()) } ?: stringResource(R.string.knowledge_rag_embedding_none))
                        },
                    )
                    if (current.dimensions > 0) item(headlineContent = { Text(stringResource(R.string.knowledge_rag_dimensions, current.dimensions)) })
                }
                Text(
                    stringResource(R.string.knowledge_rag_auto_summary, KnowledgeBaseEntity.DEFAULT_TOP_K, KnowledgeBaseEntity.DEFAULT_CHUNK_SIZE, KnowledgeBaseEntity.DEFAULT_CHUNK_OVERLAP),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                warningText?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                }
                errorText?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                    Spacer(Modifier.weight(1f))
                    Button(
                        enabled = selectedModelId != null && !saving,
                        onClick = {
                            val changed = selectedModelId != current.embeddingModelId
                            if (changed && current.dimensions > 0) showRebuildConfirm = true
                            else save(rebuild = changed && current.itemCount > 0)
                        },
                    ) { Text(stringResource(R.string.knowledge_save)) }
                }
            }
        }
    }

    ModelListSheet(embeddingState) { model ->
        selectedModelId = model.id.toString()
        warningText = null
        embeddingState.close()
    }

    RikkaConfirmDialog(
        show = showRebuildConfirm,
        title = stringResource(R.string.knowledge_rag_rebuild_title),
        confirmText = stringResource(R.string.knowledge_rag_rebuild_confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = { showRebuildConfirm = false; save(rebuild = true) },
        onDismiss = { showRebuildConfirm = false },
    ) { Text(stringResource(R.string.knowledge_rag_rebuild_message, base?.itemCount ?: 0)) }
}
