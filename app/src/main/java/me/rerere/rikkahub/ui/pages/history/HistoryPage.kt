package me.rerere.rikkahub.ui.pages.history

import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import me.rerere.rikkahub.ui.components.ui.ReadingScaffold
import me.rerere.rikkahub.ui.components.ui.ReadingDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.uuid.Uuid
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.GlobalSearch
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.hugeicons.stroke.Pin
import me.rerere.hugeicons.stroke.PinOff
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.StudioDestination
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.group.GroupChatConversationLauncher
import me.rerere.rikkahub.ui.pages.group.NewChatDestination
import me.rerere.rikkahub.ui.pages.group.newChatDestinationFor
import me.rerere.rikkahub.utils.navigateToChatPage
import me.rerere.rikkahub.utils.plus
import me.rerere.rikkahub.utils.toLocalDateTime
import me.rerere.rikkahub.utils.toLocalTime
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.components.Tooltip
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@Composable
fun HistoryPage(vm: HistoryVM = koinViewModel()) {
    val navController = LocalNavController.current
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var showDeleteSelectedDialog by remember { mutableStateOf(false) }
    // null 表示不在多选状态
    var selectedIds by remember { mutableStateOf<Set<Uuid>?>(null) }
    var groupConversationTarget by remember { mutableStateOf<Assistant?>(null) }

    val settingsStore: SettingsStore = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val conversations by vm.conversations.collectAsStateWithLifecycle()

    // 列表变了（删除、切换助手）就去掉已经不在列表里的选中项
    LaunchedEffect(conversations) {
        val existing = conversations.mapTo(HashSet()) { it.id }
        selectedIds = selectedIds?.filterTo(HashSet()) { it in existing }
    }

    BackHandler(enabled = selectedIds != null) {
        selectedIds = null
    }

    fun toggleSelection(id: Uuid) {
        selectedIds = selectedIds?.let { if (id in it) it - id else it + id }
    }

    val zone = ZoneId.systemDefault()
    val days = remember(conversations, zone) {
        conversations.groupBy { if (it.isPinned) null else it.updateAt.atZone(zone).toLocalDate() }
    }
    val today = LocalDate.now(zone)
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    ReadingScaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            ReadingHeader(
                translucent = true,
                scrollBehavior = scroll,
                title = {
                    val count = selectedIds?.size
                    Text(
                        if (count == null) stringResource(R.string.history_page_title)
                        else stringResource(R.string.history_page_selected_count, count),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    if (selectedIds == null) BackButton() else {
                        IconButton(onClick = { selectedIds = null }) {
                            Icon(HugeIcons.Cancel01, stringResource(R.string.history_page_exit_selection))
                        }
                    }
                },
                actions = {
                    if (selectedIds == null && conversations.isNotEmpty()) {
                        TextButton(onClick = { selectedIds = emptySet() }) {
                            Text(stringResource(R.string.history_page_select))
                        }
                    }
                },
            )
        },
        bottomBar = {
            val selected = selectedIds
            if (selected != null) {
                HistorySelectionBar(
                    selectedCount = selected.size,
                    onExit = { selectedIds = null },
                    onDelete = { showDeleteSelectedDialog = true },
                )
            }
        },
        // 和其他设置页统一用 surface：深色主题下 background 比 surface 更黑
        containerColor = MaterialTheme.colorScheme.surface,
    ) { contentPadding ->
        LazyColumn(
            contentPadding = contentPadding + PaddingValues(16.dp),
            verticalArrangement = Arrangement.Top,
        ) {
            item("find") {
                if (selectedIds == null) {
                    assistant?.name?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            text = it,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                    }
                    Surface(
                        onClick = { navController.navigate(Screen.MessageSearch) },
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(HugeIcons.GlobalSearch, null, tint = MaterialTheme.colorScheme.primary)
                            Text(stringResource(R.string.history_page_search_messages))
                        }
                    }
                }
            }
            if (conversations.isEmpty()) {
                item("empty-history") {
                    StudioDestination(
                        icon = HugeIcons.MessageAdd01,
                        title = stringResource(R.string.chat_page_new_chat),
                        description = stringResource(R.string.studio_empty_history),
                        onClick = {
                            val current = assistant ?: settings.getCurrentAssistant()
                            when (val destination = newChatDestinationFor(current)) {
                                is NewChatDestination.LaunchGroup -> {
                                    groupConversationTarget = destination.group
                                }
                                NewChatDestination.OpenPlainNewChat -> navigateToChatPage(navController)
                            }
                        },
                        modifier = Modifier.padding(top = 24.dp),
                        emphasized = true,
                    )
                }
            }
            days.forEach { (day, entries) ->
                item("day-$day") {
                    Text(
                        when (day) {
                            null -> stringResource(R.string.pinned_chats)
                            today -> stringResource(R.string.chat_page_today)
                            today.minusDays(1) -> stringResource(R.string.chat_page_yesterday)
                            else -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
                        },
                        modifier = Modifier.padding(top = 28.dp, bottom = 8.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(entries, key = { it.id.toString() }) { conversation ->
                    val selected = selectedIds
                    ConversationItem(
                        conversation = conversation,
                        selected = selected?.let { conversation.id in it },
                        onClick = {
                            if (selected != null) {
                                toggleSelection(conversation.id)
                            } else {
                                navigateToChatPage(navController, conversation.id)
                            }
                        },
                        onLongClick = {
                            if (selected != null) {
                                toggleSelection(conversation.id)
                            } else {
                                selectedIds = setOf(conversation.id)
                            }
                        },
                        onTogglePin = { vm.togglePinStatus(conversation.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                    )
                }
            }
            if (conversations.isNotEmpty() && selectedIds == null) {
                item("clear") {
                    TextButton(
                        onClick = { showDeleteAllDialog = true },
                        modifier = Modifier.padding(top = 24.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(HugeIcons.Delete01, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.history_page_delete_all_conversations))
                    }
                }
            }
        }
    }

    RikkaConfirmDialog(
        show = showDeleteSelectedDialog,
        title = stringResource(R.string.confirm_delete),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            showDeleteSelectedDialog = false
            selectedIds?.let { vm.deleteConversations(it) }
            selectedIds = null
        },
        onDismiss = { showDeleteSelectedDialog = false },
    ) {
        Text(stringResource(R.string.history_page_delete_selected_text, selectedIds?.size ?: 0))
    }

    if (showDeleteAllDialog) {
        ReadingDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            title = { Text(stringResource(R.string.history_page_delete_all_conversations)) },
            text = { Text(stringResource(R.string.history_page_delete_all_confirmation)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteAllConversations()
                        showDeleteAllDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.history_page_delete))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteAllDialog = false }
                ) {
                    Text(stringResource(R.string.history_page_cancel))
                }
            }
        )
    }

    GroupChatConversationLauncher(
        group = groupConversationTarget,
        settings = settings,
        visible = groupConversationTarget != null,
        onDismiss = { groupConversationTarget = null },
        onCreated = { conversationId ->
            groupConversationTarget = null
            navigateToChatPage(navController, chatId = conversationId)
        },
    )
}

/** 多选时的底部操作栏：退出多选，删除选中的对话。 */
@Composable
private fun HistorySelectionBar(
    selectedCount: Int,
    onExit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .navigationBarsPadding()
            .padding(horizontal = 8.dp)
            .padding(bottom = 8.dp)
            .fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.largeIncreased,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val exitLabel = stringResource(R.string.history_page_exit_selection)
            Tooltip(tooltip = { Text(exitLabel) }) {
                IconButton(onClick = onExit) {
                    Icon(HugeIcons.Cancel01, contentDescription = exitLabel)
                }
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = onDelete,
                enabled = selectedCount > 0,
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            ) {
                Icon(HugeIcons.Delete01, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.delete))
            }
        }
    }
}

/**
 * [selected] 为 null 表示不在多选状态，此时右侧是置顶按钮；多选时换成勾选框，点整行切换选中。
 */
@Composable
private fun ConversationItem(
    conversation: Conversation,
    selected: Boolean?,
    modifier: Modifier = Modifier,
    onTogglePin: () -> Unit = {},
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier) {
        HorizontalDivider(color = colors.outlineVariant)
        Surface(
            color = if (selected == true) colors.primaryContainer else colors.surface,
            modifier = Modifier
                .semantics { if (selected != null) this.selected = selected }
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    onLongClickLabel = stringResource(R.string.history_page_select),
                ),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f).padding(start = 4.dp), Arrangement.spacedBy(4.dp)) {
                    Text(
                        conversation.title.trim().ifBlank { stringResource(R.string.history_page_new_conversation) },
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (conversation.isPinned) conversation.updateAt.toLocalDateTime()
                        else conversation.updateAt.toLocalTime(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (selected == true) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    )
                }
                if (selected != null) {
                    Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.size(48.dp))
                } else {
                    IconButton(onClick = onTogglePin) {
                        Icon(
                            if (conversation.isPinned) HugeIcons.PinOff else HugeIcons.Pin,
                            stringResource(if (conversation.isPinned) R.string.history_page_unpin else R.string.history_page_pin),
                            tint = if (conversation.isPinned) colors.primary else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
