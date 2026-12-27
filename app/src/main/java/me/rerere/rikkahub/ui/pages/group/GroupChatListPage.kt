package me.rerere.rikkahub.ui.pages.group

import me.rerere.rikkahub.ui.components.ui.DirectoryItem
import androidx.compose.ui.input.nestedscroll.nestedScroll
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import me.rerere.rikkahub.ui.components.ui.ReadingScaffold
import me.rerere.rikkahub.ui.components.ui.ReadingSheet
import me.rerere.rikkahub.ui.components.ui.ReadingMenu
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.groups.groupMembers
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.assistant.AssistantVM
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.toast.ToastType
import me.rerere.rikkahub.utils.navigateToChatPage
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

/**
 * 角色清单内的群聊分区：群聊与角色同级，可新建（多选至少 2 个角色）、进入设置或开启群聊会话。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupChatListPage() {
    val settingsStore: SettingsStore = koinInject()
    val assistantVm: AssistantVM = koinViewModel()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val groups = remember(settings.assistants) { settings.assistants.filter { it.isGroup } }
    var showCreate by remember { mutableStateOf(false) }
    var conversationTarget by remember { mutableStateOf<Assistant?>(null) }
    var deleteTarget by remember { mutableStateOf<Assistant?>(null) }
    var expandedMenuGroupId by remember { mutableStateOf<kotlin.uuid.Uuid?>(null) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    ReadingScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            ReadingHeader(
                translucent = true,
                title = { Text(stringResource(R.string.group_list_title)) },
                navigationIcon = { BackButton() },
                actions = {
                    IconButton(onClick = { showCreate = true }) {
                        androidx.compose.material3.Icon(
                            HugeIcons.Add01,
                            stringResource(R.string.group_create_title),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        }
    ) { padding ->
        if (groups.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.group_list_empty),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        } else {
            val topPadding = padding.calculateTopPadding()
            val bottomPadding = padding.calculateBottomPadding()
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = topPadding + 16.dp,
                    bottom = bottomPadding + 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(groups, key = { it.id }) { group ->
                    val members = settings.groupMembers(group)
                    DirectoryItem(onClick = { navController.navigate(Screen.GroupDetail(group.id.toString())) }) {
                    Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            UIAvatar(
                                value = group.avatar,
                                name = group.name,
                                modifier = Modifier.size(52.dp),
                            shape = MaterialTheme.shapes.large,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = group.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = members.joinToString("、") { it.name.ifBlank { "角色" } },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = {
                                    scope.launch {
                                        settingsStore.update { it.copy(assistantId = group.id) }
                                        conversationTarget = group
                                    }
                                }) {
                                    Icon(HugeIcons.MessageAdd01, stringResource(R.string.chat_page_new_chat), tint = MaterialTheme.colorScheme.primary)
                                }
                                androidx.compose.foundation.layout.Box {
                                    IconButton(onClick = { expandedMenuGroupId = group.id }) {
                                        Icon(
                                            imageVector = HugeIcons.MoreVertical,
                                            contentDescription = stringResource(R.string.more_options),
                                        )
                                    }
                                    ReadingMenu(
                                        expanded = expandedMenuGroupId == group.id,
                                        onDismissRequest = { expandedMenuGroupId = null },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.group_page_delete)) },
                                            leadingIcon = { Icon(HugeIcons.Delete01, contentDescription = null) },
                                            colors = MenuDefaults.itemColors(
                                                textColor = MaterialTheme.colorScheme.error,
                                                leadingIconColor = MaterialTheme.colorScheme.error,
                                            ),
                                            onClick = {
                                                expandedMenuGroupId = null
                                                deleteTarget = group
                                            },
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
    if (showCreate) {
        ReadingSheet(
            onDismissRequest = { showCreate = false },
            sheetState = rememberBottomSheetState(
                initialValue = androidx.compose.material3.SheetValue.Hidden,
                enabledValues = setOf(androidx.compose.material3.SheetValue.Hidden, androidx.compose.material3.SheetValue.Expanded),
            ),
        ) {
            GroupCreationSheet(
                onDismiss = { showCreate = false },
                onCreate = { group ->
                    scope.launch { saveNewGroup(settingsStore, group) }
                },
            )
        }
    }

    GroupChatConversationLauncher(
        group = conversationTarget,
        settings = settings,
        visible = conversationTarget != null,
        onDismiss = { conversationTarget = null },
        onCreated = { conversationId ->
            conversationTarget = null
            navigateToChatPage(navController, chatId = conversationId)
        },
    )

    RikkaConfirmDialog(
        show = deleteTarget != null,
        title = stringResource(R.string.group_page_delete_confirm_title),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            deleteTarget?.let { target ->
                deleteTarget = null
                assistantVm.removeGroup(target) { result ->
                    if (result.isFailure) {
                        toaster.show(
                            message = context.getString(R.string.luzzyri_v250_group_delete_failed, target.name),
                            type = ToastType.Error,
                        )
                    }
                }
            }
        },
        onDismiss = { deleteTarget = null },
    ) {
        deleteTarget?.let { target ->
            Text(stringResource(R.string.group_page_delete_confirm_text, target.name))
        }
    }
}
