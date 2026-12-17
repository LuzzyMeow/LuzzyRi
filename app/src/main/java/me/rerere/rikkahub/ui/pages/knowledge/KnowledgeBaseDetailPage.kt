package me.rerere.rikkahub.ui.pages.knowledge

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.FileEdit
import me.rerere.hugeicons.stroke.Link01
import me.rerere.hugeicons.stroke.Refresh
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.UserGroup
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.ui.components.knowledge.AddKnowledgeItemSheet
import me.rerere.rikkahub.ui.components.knowledge.KnowledgeAssistantBindingSheet
import me.rerere.rikkahub.ui.components.knowledge.RagConfigSheet
import me.rerere.rikkahub.ui.components.knowledge.RecallTestSheet
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.SwipeToDelete
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.cardGroupItemShape
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.ui.components.RikkaConfirmDialog

/**
 * 库详情页（`docs/knowledge-base-ui.md` §2.1 / §3.2 / §4）。
 *
 * 条目列表 + 一级目录下钻 + 库级索引进度 + 四个入口（添加 / RAG / 召回测试 / 重建索引）。
 * 目录下钻用 `BackHandler` 拦系统返回（§6.5），面包屑点击回退。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KnowledgeBaseDetailPage(baseId: String) {
    val repository = rememberKnowledgeRepository()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val vm = remember(baseId, repository, scope, context) {
        KnowledgeBaseDetailVM(
            baseId = baseId,
            repository = repository,
            context = context,
            scope = scope,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }

    var showAddSheet by remember { mutableStateOf(false) }
    var showRagSheet by remember { mutableStateOf(false) }
    var showAssistantBindingSheet by remember { mutableStateOf(false) }
    // 当前绑定到该库的角色 id；从设置里读角色名，库里只有 id
    val settings = LocalSettings.current
    var boundAssistantIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(baseId, showAssistantBindingSheet) {
        if (showAssistantBindingSheet) return@LaunchedEffect
        boundAssistantIds = runCatching { repository.boundAssistantIds(baseId).toSet() }
            .getOrDefault(emptySet())
    }
    var showRecallSheet by remember { mutableStateOf(false) }
    var itemToDelete by remember { mutableStateOf<KnowledgeItemEntity?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    // 目录栈非空时拦系统返回，先回上一级目录
    BackHandler(enabled = !state.isRoot) { vm.back() }

    val baseName = state.base?.name.orEmpty()
    val selectedCount = state.selection.size
    val deletedBatchText = stringResource(R.string.knowledge_batch_delete_done, selectedCount)

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(baseName.ifEmpty { stringResource(R.string.knowledge_list_title) }) },
                subtitle = {
                    if (!state.isRoot) {
                        Text(
                            text = knowledgeBreadcrumb(baseName, state.stack).joinToString(" / "),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = { BackButton() },
                actions = {
                    IconButton(onClick = { showRecallSheet = true }) {
                        Icon(
                            imageVector = HugeIcons.Search01,
                            contentDescription = stringResource(R.string.knowledge_detail_recall_test),
                        )
                    }
                    IconButton(onClick = { showRagSheet = true }) {
                        Icon(
                            imageVector = HugeIcons.Settings03,
                            contentDescription = stringResource(R.string.knowledge_detail_rag),
                        )
                    }
                    IconButton(onClick = { vm.rebuildIndex() }) {
                        Icon(
                            imageVector = HugeIcons.Refresh,
                            contentDescription = stringResource(R.string.knowledge_detail_rebuild),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        floatingActionButton = {
            if (!state.hasSelection) {
                FloatingActionButton(onClick = { showAddSheet = true }) {
                    Icon(
                        imageVector = HugeIcons.Add01,
                        contentDescription = stringResource(R.string.knowledge_detail_add),
                    )
                }
            }
        },
        bottomBar = {
            AnimatedVisibility(visible = state.hasSelection) {
                KnowledgeBatchBar(
                    count = selectedCount,
                    onDelete = { confirmBatchDelete = true },
                    onClear = vm::clearSelection,
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // 库级进度：run 非空时显示阶段 + done/total
            val run = state.run
            if (run != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(vertical = 6.dp),
                ) {
                    KnowledgeIndexProgressRow(
                        phaseLabel = stringResource(knowledgeIndexPhaseLabelRes(run.phase)),
                        doneItems = run.doneItems,
                        totalItems = run.totalItems,
                        onCancel = vm::cancelIndex,
                    )
                    val progress = knowledgeIndexProgress(run.doneItems, run.totalItems)
                    if (progress == null) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(4.dp),
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(4.dp),
                        )
                    }
                }
            }

            knowledgeIndexFailureNotice(state.base, state.lastRun)?.let { notice ->
                KnowledgeIndexFailureBanner(
                    notice = notice,
                    onRetry = vm::rebuildIndex,
                )
            }

            // 绑定角色：未绑定时明确提示「不会被任何角色调用」，否则用户会以为建好库模型就能用
            KnowledgeAssistantBindingRow(
                boundCount = boundAssistantIds.size,
                onClick = { showAssistantBindingSheet = true },
            )

            if (!state.isRoot) {
                KnowledgeBreadcrumb(
                    baseName = baseName,
                    stack = state.stack,
                    onNavigate = vm::navigateToBreadcrumb,
                )
            }

            if (state.items.isEmpty()) {
                KnowledgeEmptyState(
                    title = if (state.isRoot) {
                        stringResource(R.string.knowledge_detail_empty_title)
                    } else {
                        stringResource(R.string.knowledge_detail_dir_empty)
                    },
                    description = stringResource(R.string.knowledge_detail_empty_desc),
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 96.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(items = state.items, key = { it.id }, contentType = { it.type }) { item ->
                        KnowledgeItemRow(
                            item = item,
                            activeGeneration = state.base?.generation ?: 0,
                            selected = item.id in state.selection,
                            onOpen = {
                                when (item.type) {
                                    KnowledgeItemEntity.TYPE_DIRECTORY -> vm.enterDirectory(item)
                                    KnowledgeItemEntity.TYPE_NOTE -> navController.navigate(
                                        Screen.KnowledgeNoteViewer(
                                            baseId = baseId,
                                            itemId = item.id,
                                        )
                                    )

                                    // 链接条目在系统浏览器里打开原地址（只读，不重抓）
                                    KnowledgeItemEntity.TYPE_URL ->
                                        item.sourceUri?.let { uriHandler.openUri(it) }

                                    else -> Unit
                                }
                            },
                            onToggleSelect = { vm.toggleSelection(item.id) },
                            onDelete = { itemToDelete = item },
                            onRetry = { vm.retryItem(item) },
                        )
                    }
                }
            }
        }
    }

    // 添加条目
    if (showAddSheet) {
        AddKnowledgeItemSheet(
            baseId = baseId,
            parentId = knowledgeCurrentParentId(state.stack),
            onDismiss = { showAddSheet = false },
            onAdded = { message ->
                showAddSheet = false
                scope.launch { snackbarHostState.showSnackbar(message) }
            },
        )
    }

    // RAG 配置
    if (showRagSheet) {
        RagConfigSheet(
            baseId = baseId,
            onDismiss = { showRagSheet = false },
            onSaved = { message ->
                showRagSheet = false
                scope.launch { snackbarHostState.showSnackbar(message) }
            },
        )
    }

    // 召回测试
    if (showRecallSheet) {
        RecallTestSheet(
            baseId = baseId,
            onDismiss = { showRecallSheet = false },
        )
    }

    // 绑定角色
    if (showAssistantBindingSheet) {
        KnowledgeAssistantBindingSheet(
            baseId = baseId,
            assistantNames = settings.assistants.map { it.id.toString() to it.name.ifBlank { it.id.toString() } },
            onDismiss = { showAssistantBindingSheet = false },
        )
    }

    // 单条删除确认
    itemToDelete?.let { item ->
        RikkaConfirmDialog(
            show = true,
            title = stringResource(R.string.knowledge_item_delete),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = {
                vm.deleteItem(item)
                itemToDelete = null
            },
            onDismiss = { itemToDelete = null },
        ) {
            Text(item.title)
        }
    }

    // 批量删除确认
    RikkaConfirmDialog(
        show = confirmBatchDelete,
        title = stringResource(R.string.knowledge_batch_delete, selectedCount),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            confirmBatchDelete = false
            vm.deleteSelected()
            scope.launch { snackbarHostState.showSnackbar(deletedBatchText) }
        },
        onDismiss = { confirmBatchDelete = false },
    ) {
        Text(stringResource(R.string.knowledge_batch_delete, selectedCount))
    }

}

/**
 * 条目行：类型图标 + 标题 + 副标题（大小 / 分块数 / 失败原因）+ 状态徽标 + 行内进度。
 *
 * 失败原因直接显示在副标题（§4.2：触屏没有 hover，不能只放 tooltip）。
 * 左滑删除 + 菜单删除都保留（§6.5）；长按进入多选（P1 只做多选，不做拖拽）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KnowledgeItemRow(
    item: KnowledgeItemEntity,
    activeGeneration: Int,
    selected: Boolean,
    onOpen: () -> Unit,
    onToggleSelect: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
) {
    val status = if (item.status == KnowledgeItemEntity.STATUS_COMPLETED && item.indexedGeneration > activeGeneration) {
        KnowledgeItemEntity.STATUS_EMBEDDING
    } else item.status
    val style = knowledgeStatusStyle(status)
    val isDirectory = knowledgeItemIsDirectory(item.type)
    val failed = item.status == KnowledgeItemEntity.STATUS_FAILED
    val subtitle = knowledgeItemSubtitle(item)

    SwipeToDelete(onDelete = onDelete) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = { if (selected) onToggleSelect() else onOpen() },
                    onLongClick = onToggleSelect,
                ),
            shape = cardGroupItemShape(0, 1),
            color = if (selected) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected) {
                    Checkbox(checked = true, onCheckedChange = { onToggleSelect() })
                    Spacer(Modifier.width(12.dp))
                } else {
                    CardGroupIcon(
                        icon = knowledgeItemIcon(item.type),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Spacer(Modifier.width(12.dp))
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (failed) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // 进行中的行内不确定进度（§4.1）
                    if (knowledgeStatusIsActive(status)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .height(2.dp),
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (!isDirectory) {
                    KnowledgeStatusBadge(style = style)
                }
                ItemActionMenu(
                    actions = buildList {
                        if (item.type == KnowledgeItemEntity.TYPE_NOTE) {
                            add(
                                ItemAction(
                                    text = stringResource(R.string.knowledge_item_open_note),
                                    icon = HugeIcons.FileEdit,
                                    onClick = onOpen,
                                )
                            )
                        }
                        if (item.type == KnowledgeItemEntity.TYPE_URL) {
                            add(
                                ItemAction(
                                    text = stringResource(R.string.knowledge_item_open_link),
                                    icon = HugeIcons.Link01,
                                    onClick = onOpen,
                                )
                            )
                        }
                        if (failed) {
                            add(
                                ItemAction(
                                    text = stringResource(R.string.knowledge_item_retry),
                                    icon = HugeIcons.Refresh,
                                    onClick = onRetry,
                                )
                            )
                        }
                        add(
                            ItemAction(
                                text = stringResource(R.string.knowledge_item_delete),
                                icon = HugeIcons.Delete01,
                                destructive = true,
                                onClick = onDelete,
                            )
                        )
                    },
                )
            }
        }
    }
}

/** 副标题：失败显示错误原因；目录显示类型；其余显示大小 + 分块数。 */
@Composable
private fun knowledgeItemSubtitle(item: KnowledgeItemEntity): String = when {
    item.status == KnowledgeItemEntity.STATUS_FAILED ->
        item.errorMessage?.takeIf { it.isNotBlank() } ?: stringResource(R.string.knowledge_status_failed)

    knowledgeItemIsDirectory(item.type) -> stringResource(knowledgeItemTypeLabelRes(item.type))

    item.chunkCount > 0 -> buildString {
        append(formatKnowledgeSize(item.sizeBytes))
        append(" · ")
        append(stringResource(R.string.knowledge_item_chunks, item.chunkCount))
    }

    item.sizeBytes > 0 -> formatKnowledgeSize(item.sizeBytes)

    else -> stringResource(R.string.knowledge_item_size_unknown)
}

/** 多选状态下的底部操作条（§3.2）。 */
@Composable
private fun KnowledgeBatchBar(
    count: Int,
    onDelete: () -> Unit,
    onClear: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.knowledge_item_selected, count),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClear) {
                Icon(
                    imageVector = HugeIcons.Cancel01,
                    contentDescription = stringResource(R.string.knowledge_batch_clear),
                )
            }
            TextButton(onClick = onDelete) {
                Icon(
                    imageVector = HugeIcons.Delete01,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.knowledge_batch_delete, count),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/**
 * 索引失败横幅（§4.1「失败必须有可读原因，并给出重试入口」）。
 *
 * 失败时 Worker 的 `abort()` 会立刻把 run 标成已结束，`state.run` 于是变回 null，
 * 详情页原本什么都不显示——失败原因只能从 `state.lastRun` 里读。
 * 重试复用顶部 action 的 `vm::rebuildIndex`，不另造入队逻辑。
 */
@Composable
private fun KnowledgeIndexFailureBanner(
    notice: KnowledgeIndexFailureNotice,
    onRetry: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.knowledge_detail_index_failed_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = notice.reason
                    ?: stringResource(R.string.knowledge_detail_index_failed_no_reason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            TextButton(
                onClick = onRetry,
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(
                    text = stringResource(R.string.knowledge_detail_rebuild),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

/**
 * 「绑定角色」入口行。
 *
 * 放在库级失败横幅下面、条目列表上面：它是这个库能不能被用起来的先决条件，比条目更该先看到。
 * 未绑定时用 `error` 色强调——「建好库却没人能用」是最容易踩的坑。
 */
@Composable
private fun KnowledgeAssistantBindingRow(
    boundCount: Int,
    onClick: () -> Unit,
) {
    val none = boundCount == 0
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (none) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CardGroupIcon(
                icon = HugeIcons.UserGroup,
                containerColor = if (none) {
                    MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
                contentColor = if (none) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.knowledge_detail_bind_assistants),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (none) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Text(
                    text = if (none) {
                        stringResource(R.string.knowledge_detail_bound_assistants_none)
                    } else {
                        stringResource(R.string.knowledge_detail_bound_assistants, boundCount)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (none) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Icon(
                imageVector = HugeIcons.ArrowRight01,
                contentDescription = null,
                tint = if (none) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}
