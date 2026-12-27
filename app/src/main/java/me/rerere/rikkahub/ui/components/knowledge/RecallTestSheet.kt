package me.rerere.rikkahub.ui.components.knowledge

import me.rerere.rikkahub.ui.components.ui.ReadingSheet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeIndexWorker
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallDiagnosis
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallHit
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.knowledge.formatKnowledgeScore
import me.rerere.rikkahub.ui.pages.knowledge.formatThreshold
import me.rerere.rikkahub.ui.pages.knowledge.knowledgeScoreKindLabelRes
import me.rerere.rikkahub.ui.pages.knowledge.pushKnowledgeRecallHistory
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeRecallTester
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeRepository

/**
 * 召回测试弹层（`docs/knowledge-base-ui.md` §3.5 / §4.6）。
 *
 * 查询框 + 结果卡（标题 / heading / ordinal / 分数 + `scoreKind` 标签）+ 参数摘要 +
 * 最近 5 条查询（`rememberSaveable`，不落库）。
 *
 * 召回本身是严格只读的（`KnowledgeRecallTester` 不写库、不写记忆、不产生审计节点）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecallTestSheet(
    baseId: String,
    worldbookOverride: Lorebook? = null,
    onDismiss: () -> Unit,
) {
    val repository = rememberKnowledgeRepository()
    val tester = rememberKnowledgeRecallTester()
    val settings = LocalSettings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    var base by remember { mutableStateOf<KnowledgeBaseEntity?>(null) }
    var query by rememberSaveable(baseId) { mutableStateOf("") }
    // List<String> 不能直接进 Bundle，用 listSaver 存成 ArrayList（§4.6 的 5 条历史不落库）
    var history by rememberSaveable(
        baseId,
        stateSaver = listSaver(
            save = { it.toList() },
            restore = { it.toList() },
        ),
    ) { mutableStateOf(emptyList<String>()) }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var hits by remember { mutableStateOf<List<KnowledgeRecallHit>>(emptyList()) }
    var ranOnce by remember { mutableStateOf(false) }
    var diagnosis by remember { mutableStateOf<KnowledgeRecallDiagnosis?>(null) }
    val storedWorldbook: Lorebook? = remember(baseId, settings.lorebooks) {
        settings.lorebooks.firstOrNull { it.id.toString() == baseId }
    }
    val worldbook: Lorebook? = worldbookOverride?.takeIf { it.id.toString() == baseId } ?: storedWorldbook
    val assistant: Assistant? = remember(worldbook?.id, settings.assistants, settings.assistantId) {
        val book = worldbook
        if (book == null) {
            null
        } else {
            val bound = settings.assistants.filter { !it.isGroup && book.id in it.lorebookIds }
            bound.firstOrNull { it.id == settings.assistantId } ?: bound.firstOrNull()
        }
    }

    LaunchedEffect(
        baseId,
        worldbook?.id,
        worldbook?.knowledgeEmbeddingModelId,
        worldbook?.knowledgeTopK,
        worldbook?.knowledgeThreshold,
    ) {
        val book = worldbook
        if (book != null) {
            repository.ensureBaseForLorebook(
                baseId = baseId,
                name = book.name,
                topK = book.knowledgeTopK,
                threshold = book.knowledgeThreshold,
            )
        }
        base = repository.getBase(baseId)
        diagnosis = runCatching {
            if (book != null) tester.diagnoseForWorldbook(book, assistant) else tester.diagnose(baseId)
        }.getOrNull()
    }

    val loaded = base
    val noModel = loaded != null && diagnosis?.ready == false
    val diagnosing = loaded != null && diagnosis == null
    val diagnosisReason = diagnosis?.reason
    val topK = worldbook?.knowledgeTopK ?: loaded?.topK ?: 0
    val threshold = worldbook?.knowledgeThreshold ?: loaded?.threshold ?: 0f
    val emptyQueryText = stringResource(R.string.knowledge_recall_empty_query)
    val noHitsText = stringResource(R.string.knowledge_recall_no_hits)
    val noModelText = stringResource(R.string.knowledge_recall_no_model)

    fun run() {
        val q = query.trim()
        if (q.isEmpty()) {
            errorText = emptyQueryText
            return
        }
        // 无嵌入模型时不发起召回：`KnowledgeRecallTester.test()` 这种情况返回空列表而不是抛异常，
        // 若照常跑一遍，用户会在「没配模型」横幅下面同时看到「阈值以上没有命中」，把失败误判成阈值太高。
        // 历史查询 chip 也走这里，所以守卫放在 run() 而不是只禁用按钮。
        if (noModel || diagnosing) return
        val config = loaded ?: return
        loading = true
        errorText = null
        scope.launch {
            runCatching {
                val book = worldbook
                if (book != null) {
                    tester.testForWorldbook(
                        book = book,
                        assistant = assistant,
                        query = q,
                        topK = topK,
                        threshold = threshold,
                        onModelChanged = { resolved ->
                            KnowledgeIndexWorker.enqueue(context, baseId, resolved)
                        },
                    )
                } else {
                    tester.test(
                        baseId = baseId,
                        query = q,
                        topK = config.topK,
                        threshold = config.threshold,
                    )
                }
            }.onSuccess {
                hits = it
                ranOnce = true
                history = pushKnowledgeRecallHistory(history, q)
            }.onFailure {
                errorText = context.getString(R.string.knowledge_recall_failed, it.message.orEmpty())
                hits = emptyList()
                ranOnce = true
            }
            loading = false
        }
    }

    ReadingSheet(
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
                text = stringResource(R.string.knowledge_recall_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (noModel) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        text = diagnosisReason?.takeIf { it.isNotBlank() } ?: noModelText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.knowledge_recall_query_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (loaded != null) {
                    Text(
                        text = stringResource(
                            R.string.knowledge_recall_params,
                            topK,
                            formatThreshold(threshold),
                            stringResource(R.string.knowledge_recall_pure_vector),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
                Button(
                    enabled = !loading && query.isNotBlank() && !noModel && !diagnosing,
                    onClick = { run() },
                ) {
                    Text(stringResource(R.string.knowledge_recall_run))
                }
            }

            if (history.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.knowledge_recall_history),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { history = emptyList() }) {
                        Text(stringResource(R.string.knowledge_recall_clear_history))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    history.forEach { entry ->
                        Surface(
                            onClick = {
                                query = entry
                                run()
                            },
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Text(
                                text = entry,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            if (loading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.width(16.dp))
                    Text(
                        text = stringResource(R.string.knowledge_recall_run),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            errorText?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (ranOnce && hits.isEmpty() && errorText == null && !loading && !noModel && !diagnosing) {
                    Text(
                        text = noHitsText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                hits.forEach { hit -> RecallHitCard(hit = hit) }
            }

            Spacer(Modifier.width(1.dp))
        }
    }
}

/** 一条召回命中：标题 + 小节 + 分块序号 + 分数徽标 + 正文两行折叠。 */
@Composable
private fun RecallHitCard(hit: KnowledgeRecallHit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = hit.itemTitle.ifBlank { stringResource(R.string.knowledge_recall_chunk, hit.ordinal) },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                ScoreBadge(score = hit.score, kind = hit.scoreKind)
            }
            val heading = hit.heading
            if (!heading.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.knowledge_recall_heading, heading),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = hit.text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** 分数徽标：`scoreKind` 决定量纲标签与颜色角色（§6.5）。 */
@Composable
private fun ScoreBadge(score: Float, kind: String) {
    val container = when (kind) {
        "rrf" -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val content = when (kind) {
        "rrf" -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    Surface(shape = MaterialTheme.shapes.small, color = container, contentColor = content) {
        Text(
            text = "${stringResource(knowledgeScoreKindLabelRes(kind))} ${formatKnowledgeScore(score, kind)}",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
