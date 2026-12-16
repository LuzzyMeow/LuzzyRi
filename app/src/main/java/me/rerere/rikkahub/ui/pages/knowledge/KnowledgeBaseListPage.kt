package me.rerere.rikkahub.ui.pages.knowledge

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Book02
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.FolderAdd
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.hugeicons.stroke.Sorting01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseGroupEntity
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.cardGroupItemShape
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.ui.components.RikkaConfirmDialog

/**
 * 知识库列表页（`docs/knowledge-base-ui.md` §2.1 / §3.2）。
 *
 * 单栏两级路由的第一级：分组 → 库卡片。未分组置顶，分组可折叠（折叠态 `rememberSaveable`）。
 * 点卡片进详情页；菜单做重命名、移动分组、删除。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KnowledgeBaseListPage() {
    val repository = rememberKnowledgeRepository()
    val scope = rememberCoroutineScope()
    val vm = remember(repository, scope) { KnowledgeBaseListVM(repository, scope) }
    val state by vm.state.collectAsStateWithLifecycle()

    val navController = LocalNavController.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }

    // 折叠态：分组 id 集合，未分组用 [UNGROUPED_KEY]。
    // Set 不是 Bundle 能直接存的值，必须用 listSaver 转成 List 再保存，否则进程重建时崩溃。
    var collapsedGroups by rememberSaveable(
        stateSaver = listSaver(
            save = { it.toList() },
            restore = { it.toSet() },
        ),
    ) { mutableStateOf(emptySet<String>()) }
    var dialog by remember { mutableStateOf<KnowledgeListDialog?>(null) }
    var baseToDelete by remember { mutableStateOf<KnowledgeBaseEntity?>(null) }

    // 每个库绑定了哪些角色：列表卡片上直接显示，避免用户去详情页逐个确认
    val settings = LocalSettings.current
    val assistantNames = remember(settings.assistants) {
        settings.assistants.associate { it.id.toString() to it.name.ifBlank { it.id.toString() } }
    }
    val bindings by repository.bindingsFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    val boundNamesByBase = remember(bindings, assistantNames) {
        bindings.groupBy { it.baseId }
            .mapValues { (_, rows) -> rows.mapNotNull { assistantNames[it.assistantId] } }
    }

    val deletedText = stringResource(R.string.knowledge_list_delete_base_done, baseToDelete?.name.orEmpty())
    val undoLabel = stringResource(R.string.knowledge_undo)

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.knowledge_list_title)) },
                navigationIcon = { BackButton() },
                actions = {
                    IconButton(onClick = { dialog = KnowledgeListDialog.NewGroup }) {
                        Icon(
                            imageVector = HugeIcons.FolderAdd,
                            contentDescription = stringResource(R.string.knowledge_list_new_group),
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
            FloatingActionButton(onClick = { dialog = KnowledgeListDialog.NewBase(groupId = null) }) {
                Icon(
                    imageVector = HugeIcons.Add01,
                    contentDescription = stringResource(R.string.knowledge_list_new_base),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        if (state.isEmpty) {
            KnowledgeEmptyState(
                title = stringResource(R.string.knowledge_list_empty_title),
                description = stringResource(R.string.knowledge_list_empty_desc),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        } else {
            val sections = state.sections
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sections.forEach { section ->
                    val key = section.groupId ?: UNGROUPED_KEY
                    val collapsed = key in collapsedGroups
                    stickyHeader(key = "header:$key") {
                        KnowledgeGroupHeader(
                            name = section.name
                                ?: stringResource(R.string.knowledge_list_group_ungrouped),
                            count = section.bases.size,
                            collapsed = collapsed,
                            onToggle = {
                                collapsedGroups = if (collapsed) {
                                    collapsedGroups - key
                                } else {
                                    collapsedGroups + key
                                }
                            },
                            group = state.groups.firstOrNull { it.id == section.groupId },
                            onRename = { name ->
                                section.groupId?.let { dialog = KnowledgeListDialog.RenameGroup(it, name) }
                            },
                            onDelete = {
                                section.groupId?.let { dialog = KnowledgeListDialog.DeleteGroup(it) }
                            },
                            onAddBase = { dialog = KnowledgeListDialog.NewBase(section.groupId) },
                        )
                    }

                    if (!collapsed) {
                        items(items = section.bases, key = { "base:${it.id}" }) { base ->
                            KnowledgeBaseCard(
                                base = base,
                                embeddingLabel = knowledgeEmbeddingLabel(base),
                                boundAssistantNames = boundNamesByBase[base.id].orEmpty(),
                                onClick = {
                                    navController.navigate(Screen.KnowledgeBaseDetail(base.id))
                                },
                                onRename = { dialog = KnowledgeListDialog.RenameBase(base) },
                                onMove = { dialog = KnowledgeListDialog.MoveBase(base) },
                                onDelete = { baseToDelete = base },
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- 弹窗 ----
    when (val current = dialog) {
        is KnowledgeListDialog.NewBase -> KnowledgeNameDialog(
            title = stringResource(R.string.knowledge_list_new_base_title),
            initial = "",
            onDismiss = { dialog = null },
            onConfirm = { name ->
                vm.createBase(name, current.groupId)
                dialog = null
            },
        )

        is KnowledgeListDialog.RenameBase -> KnowledgeNameDialog(
            title = stringResource(R.string.knowledge_list_rename_base_title),
            initial = current.base.name,
            onDismiss = { dialog = null },
            onConfirm = { name ->
                vm.renameBase(current.base, name)
                dialog = null
            },
        )

        is KnowledgeListDialog.MoveBase -> KnowledgeMoveGroupDialog(
            base = current.base,
            groups = state.groups,
            onDismiss = { dialog = null },
            onConfirm = { groupId ->
                vm.moveBase(current.base, groupId)
                dialog = null
            },
        )

        KnowledgeListDialog.NewGroup -> KnowledgeNameDialog(
            title = stringResource(R.string.knowledge_list_new_group_title),
            initial = "",
            onDismiss = { dialog = null },
            onConfirm = { name ->
                vm.createGroup(name)
                dialog = null
            },
        )

        is KnowledgeListDialog.RenameGroup -> KnowledgeNameDialog(
            title = stringResource(R.string.knowledge_list_rename_group_title),
            initial = current.name,
            onDismiss = { dialog = null },
            onConfirm = { name ->
                vm.renameGroup(current.groupId, name)
                dialog = null
            },
        )

        is KnowledgeListDialog.DeleteGroup -> {
            val group = state.groups.firstOrNull { it.id == current.groupId }
            RikkaConfirmDialog(
                show = group != null,
                title = stringResource(R.string.knowledge_list_delete_group),
                confirmText = stringResource(R.string.delete),
                dismissText = stringResource(R.string.cancel),
                onConfirm = {
                    vm.deleteGroup(current.groupId)
                    dialog = null
                },
                onDismiss = { dialog = null },
            ) {
                Text(stringResource(R.string.knowledge_list_delete_group_confirm, group?.name.orEmpty()))
            }
        }

        null -> Unit
    }

    baseToDelete?.let { base ->
        RikkaConfirmDialog(
            show = true,
            title = stringResource(R.string.knowledge_list_delete_base),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = {
                baseToDelete = null
                // 撤销窗口内不真的删库：先给 5 秒撤销机会，再落库（§3.2 的「带撤销 Snackbar」）
                scope.launch {
                    val result = snackbarHostState.showSnackbar(
                        message = deletedText,
                        actionLabel = undoLabel,
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                    if (result != SnackbarResult.ActionPerformed) {
                        vm.deleteBase(base.id)
                    }
                }
            },
            onDismiss = { baseToDelete = null },
        ) {
            Text(stringResource(R.string.knowledge_list_delete_base_confirm, base.name))
        }
    }
}

private const val UNGROUPED_KEY = "__ungrouped__"

/** 列表页的弹窗状态。用一个 sealed 接口代替多个 boolean，避免同时弹出两个框。 */
private sealed interface KnowledgeListDialog {
    data class NewBase(val groupId: String?) : KnowledgeListDialog
    data class RenameBase(val base: KnowledgeBaseEntity) : KnowledgeListDialog
    data class MoveBase(val base: KnowledgeBaseEntity) : KnowledgeListDialog
    data object NewGroup : KnowledgeListDialog
    data class RenameGroup(val groupId: String, val name: String) : KnowledgeListDialog
    data class DeleteGroup(val groupId: String) : KnowledgeListDialog
}

/** 嵌入模型显示名：库上配置的模型 id 反查不到时（模型被删）显示「未配置」。 */
@Composable
private fun knowledgeEmbeddingLabel(base: KnowledgeBaseEntity): String {
    val settings = LocalSettings.current
    val id = base.embeddingModelId
    if (id == null) return stringResource(R.string.knowledge_list_embedding_none)
    val model = runCatching { kotlin.uuid.Uuid.parse(id) }.getOrNull()
        ?.let { settings.findModelById(it) }
    return if (model == null) {
        stringResource(R.string.knowledge_list_embedding_none)
    } else {
        stringResource(R.string.knowledge_list_embedding_model, model.displayName.ifBlank { model.modelId })
    }
}

@Composable
private fun KnowledgeGroupHeader(
    name: String,
    count: Int,
    collapsed: Boolean,
    onToggle: () -> Unit,
    group: KnowledgeBaseGroupEntity?,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onAddBase: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (collapsed) HugeIcons.ArrowRight01 else HugeIcons.ArrowDown01,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            CardGroupIcon(
                icon = HugeIcons.Folder01,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (group != null) {
                ItemActionMenu(
                    actions = listOf(
                        ItemAction(
                            text = stringResource(R.string.knowledge_list_rename_group),
                            icon = HugeIcons.PencilEdit01,
                            onClick = { onRename(group.name) },
                        ),
                        ItemAction(
                            text = stringResource(R.string.knowledge_list_new_base),
                            icon = HugeIcons.Add01,
                            onClick = onAddBase,
                        ),
                        ItemAction(
                            text = stringResource(R.string.knowledge_list_delete_group),
                            icon = HugeIcons.Delete01,
                            destructive = true,
                            onClick = onDelete,
                        ),
                    ),
                )
            } else {
                IconButton(onClick = onAddBase) {
                    Icon(
                        imageVector = HugeIcons.Add01,
                        contentDescription = stringResource(R.string.knowledge_list_new_base),
                    )
                }
            }
        }
    }
}

@Composable
private fun KnowledgeBaseCard(
    base: KnowledgeBaseEntity,
    embeddingLabel: String,
    boundAssistantNames: List<String>,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val style = knowledgeBaseStatusStyle(base.status)
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardGroupIcon(
                icon = HugeIcons.Book02,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = base.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.knowledge_list_base_count, base.itemCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = embeddingLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // 绑定了哪些角色：没绑时用 error 色，因为那样的库不会被任何角色调用
                Text(
                    text = if (boundAssistantNames.isEmpty()) {
                        stringResource(R.string.knowledge_list_bound_none)
                    } else {
                        stringResource(
                            R.string.knowledge_list_bound_assistants,
                            boundAssistantNames.joinToString("、"),
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (boundAssistantNames.isEmpty()) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (style != null) {
                KnowledgeStatusBadge(style = style)
            }
            ItemActionMenu(
                actions = listOf(
                    ItemAction(
                        text = stringResource(R.string.knowledge_list_rename_base),
                        icon = HugeIcons.PencilEdit01,
                        onClick = onRename,
                    ),
                    ItemAction(
                        text = stringResource(R.string.knowledge_list_move_group),
                        icon = HugeIcons.Sorting01,
                        onClick = onMove,
                    ),
                    ItemAction(
                        text = stringResource(R.string.knowledge_list_delete_base),
                        icon = HugeIcons.Delete01,
                        destructive = true,
                        onClick = onDelete,
                    ),
                ),
            )
        }
    }
}

@Composable
private fun KnowledgeNameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by rememberSaveable(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.knowledge_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            FilledTonalButton(
                enabled = name.isNotBlank(),
                onClick = { onConfirm(name.trim()) },
            ) {
                Text(stringResource(R.string.knowledge_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun KnowledgeMoveGroupDialog(
    base: KnowledgeBaseEntity,
    groups: List<KnowledgeBaseGroupEntity>,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(stringResource(R.string.knowledge_list_move_group_title, base.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                KnowledgeMoveGroupRow(
                    label = stringResource(R.string.knowledge_list_group_ungrouped),
                    selected = base.groupId == null,
                    onClick = { onConfirm(null) },
                )
                groups.forEach { group ->
                    KnowledgeMoveGroupRow(
                        label = group.name,
                        selected = base.groupId == group.id,
                        onClick = { onConfirm(group.id) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun KnowledgeMoveGroupRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = cardGroupItemShape(0, 1),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}
