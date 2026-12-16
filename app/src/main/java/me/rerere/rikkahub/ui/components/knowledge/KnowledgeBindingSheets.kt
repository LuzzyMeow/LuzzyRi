package me.rerere.rikkahub.ui.components.knowledge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeRepository

/**
 * 「这个角色能看哪些知识库」的多选面板。
 *
 * 工具设置页（角色视角）与知识库详情页（库视角）共用同一个组件：两边改的是同一张
 * `knowledge_base_assistant` 关联表，只是选中项与保存方向相反。
 *
 * 保存即提交：勾选立刻写库，不设「确定」按钮——与角色工具页其它开关的即时生效语义一致。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KnowledgeBaseBindingSheet(
    /** 要绑定库的角色 id。 */
    assistantId: String,
    onDismiss: () -> Unit,
) {
    val repository = rememberKnowledgeRepository()
    val scope = rememberCoroutineScope()
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    var bases by remember { mutableStateOf<List<KnowledgeBaseEntity>>(emptyList()) }
    var bound by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(assistantId) {
        loading = true
        bases = runCatching { repository.allBasesOnce() }.getOrDefault(emptyList())
        bound = runCatching { repository.accessibleBaseIds(assistantId) }.getOrDefault(emptySet())
        loading = false
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.knowledge_binding_tool_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = stringResource(R.string.knowledge_binding_tool_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            when {
                loading -> Text(
                    text = stringResource(R.string.knowledge_binding_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )

                bases.isEmpty() -> Text(
                    text = stringResource(R.string.knowledge_binding_no_libraries),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )

                else -> LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(bases, key = { it.id }) { base ->
                        val checked = base.id in bound
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { next ->
                                    // 先改本地状态保证点击立刻有反馈，再落库；失败就回滚。
                                    val previous = bound
                                    bound = if (next) bound + base.id else bound - base.id
                                    scope.launch {
                                        runCatching {
                                            if (next) {
                                                repository.bindAssistant(base.id, assistantId)
                                            } else {
                                                repository.unbindAssistant(base.id, assistantId)
                                            }
                                        }.onFailure { bound = previous }
                                    }
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(base.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = stringResource(
                                        R.string.knowledge_binding_base_summary,
                                        base.itemCount,
                                        base.generation,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.knowledge_binding_done))
                }
            }
        }
    }
}

/**
 * 「这个知识库绑定哪些角色」的多选面板（知识库详情页视角）。
 *
 * 未勾选任何角色时明确告知：这个库不会被任何角色调用——避免用户以为「建好库模型就能用」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KnowledgeAssistantBindingSheet(
    baseId: String,
    assistantNames: List<Pair<String, String>>,
    onDismiss: () -> Unit,
) {
    val repository = rememberKnowledgeRepository()
    val scope = rememberCoroutineScope()
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    var bound by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(baseId) {
        loading = true
        bound = runCatching { repository.boundAssistantIds(baseId).toSet() }.getOrDefault(emptySet())
        loading = false
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.knowledge_binding_assistant_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = if (bound.isEmpty() && !loading) {
                    stringResource(R.string.knowledge_binding_assistant_none_warning)
                } else {
                    stringResource(R.string.knowledge_binding_assistant_desc)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (bound.isEmpty() && !loading) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )

            when {
                loading -> Text(
                    text = stringResource(R.string.knowledge_binding_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )

                assistantNames.isEmpty() -> Text(
                    text = stringResource(R.string.knowledge_binding_no_assistants),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )

                else -> LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(assistantNames, key = { it.first }) { (id, name) ->
                        val checked = id in bound
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { next ->
                                    val previous = bound
                                    bound = if (next) bound + id else bound - id
                                    scope.launch {
                                        runCatching {
                                            if (next) {
                                                repository.bindAssistant(baseId, id)
                                            } else {
                                                repository.unbindAssistant(baseId, id)
                                            }
                                        }.onFailure { bound = previous }
                                    }
                                },
                            )
                            Text(
                                text = name,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.knowledge_binding_done))
                }
            }
        }
    }
}

/** 给工具页用：一次取回所有库（不做 Flow 订阅，面板生命周期很短）。 */
private suspend fun KnowledgeRepository.allBasesOnce(): List<KnowledgeBaseEntity> =
    basesFlow().first()
