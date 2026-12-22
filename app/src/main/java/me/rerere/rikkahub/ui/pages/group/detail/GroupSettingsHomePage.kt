package me.rerere.rikkahub.ui.pages.group.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Book03
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.McpServer
import me.rerere.hugeicons.stroke.MessageQuestion
import me.rerere.hugeicons.stroke.Message02
import me.rerere.hugeicons.stroke.Puzzle
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Users
import me.rerere.hugeicons.stroke.Wrench01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.groups.groupMembers
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.data.model.Tag
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.components.ai.WorkspaceSelectSheet
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.assistant.AssistantVM
import me.rerere.rikkahub.ui.pages.group.GroupChatConversationLauncher
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.toast.ToastType
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
fun GroupSettingsHomePage(groupId: String) {
    val state = rememberGroupSettings(groupId)
    val group = state.group
    val navController = LocalNavController.current
    val settingsStore: SettingsStore = koinInject()
    val conversationRepository: ConversationRepository = koinInject()
    val workspaceRepository: WorkspaceRepository = koinInject()
    val workspaces by workspaceRepository.listFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    val assistantVm: AssistantVM = koinViewModel()
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    var conversationTarget by remember { mutableStateOf<Assistant?>(null) }
    var showWorkspacePicker by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    if (group == null) {
        GroupSettingsPageScaffold(title = stringResource(R.string.group_page_settings_title)) { padding ->
            Text(
                text = stringResource(R.string.group_page_not_found),
                modifier = Modifier.padding(padding).padding(24.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        return
    }

    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val showTitle by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val name = group.name.ifBlank { stringResource(R.string.group_page_settings_title) }
    val selectedWorkspace = workspaces.firstOrNull { it.id == group.workspaceId?.toString() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    AnimatedVisibility(
                        visible = showTitle,
                        enter = fadeIn() + slideInVertically { it / 2 },
                        exit = fadeOut() + slideOutVertically { it / 2 },
                    ) {
                        Text(text = name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = padding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                GroupHeader(
                    group = group,
                    name = name,
                    tags = state.settings.assistantTags.filter { it.id in group.tags },
                    memberNames = state.settings.groupMembers(group).map { it.name }.filter { it.isNotBlank() },
                    onUpdateAvatar = { avatar -> state.updateGroup { it.copy(avatar = avatar) } },
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 16.dp),
                )
            }

            item {
                val containerColor = MaterialTheme.colorScheme.primaryContainer
                val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                CardGroup(title = { Text(stringResource(R.string.assistant_detail_group_basics)) }) {
                    item(
                        onClick = { navController.navigate(Screen.GroupBasic(groupId)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Settings03, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_basic_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_basic)) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.GroupPrompt(groupId)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Message02, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_prompt_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_prompt)) },
                    )
                    item(
                        onClick = {
                            scope.launch {
                                settingsStore.update { it.copy(assistantId = group.id) }
                                val latest = conversationRepository.getLatestConversationWithMessages(group.id)
                                if (latest != null) {
                                    navController.navigate(Screen.Chat(latest.id.toString()))
                                } else {
                                    conversationTarget = group
                                }
                            }
                        },
                        leadingContent = { CardGroupIcon(HugeIcons.Message02, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = { Text(stringResource(R.string.assistant_detail_chats_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_detail_chats)) },
                    )
                }
            }

            item {
                val containerColor = MaterialTheme.colorScheme.tertiaryContainer
                val contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                CardGroup(title = { Text(stringResource(R.string.assistant_detail_group_capabilities)) }) {
                    item(
                        onClick = { navController.navigate(Screen.GroupMemory(groupId)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Brain02, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_memory_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_memory)) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.AssistantMcp(groupId)) },
                        leadingContent = { CardGroupIcon(HugeIcons.McpServer, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_mcp_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_mcp)) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.AssistantLocalTool(groupId)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Wrench01, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_tools_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_local_tools)) },
                    )
                }
            }

            item {
                val containerColor = MaterialTheme.colorScheme.primaryContainer
                val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                CardGroup(title = { Text(stringResource(R.string.setting_page_content_tools)) }) {
                    item(
                        onClick = { navController.navigate(Screen.Prompts(0)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Book03, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_presets_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_detail_presets)) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.Skills) },
                        leadingContent = { CardGroupIcon(HugeIcons.Puzzle, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_skills_desc)) },
                        headlineContent = { Text(stringResource(R.string.extensions_page_agent_skills)) },
                    )
                    item(
                        onClick = { showWorkspacePicker = true },
                        leadingContent = { CardGroupIcon(HugeIcons.Folder01, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = {
                            Column {
                                Text(selectedWorkspace?.name ?: stringResource(R.string.workspace_no_binding))
                                Text(
                                    text = stringResource(R.string.group_page_workspace_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        headlineContent = { Text(stringResource(R.string.extensions_page_workspace)) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.QuickMessages) },
                        leadingContent = { CardGroupIcon(HugeIcons.MessageQuestion, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_quick_messages_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_quick_messages)) },
                    )
                }
            }

            item {
                val containerColor = MaterialTheme.colorScheme.secondaryContainer
                val contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                CardGroup(title = { Text(stringResource(R.string.assistant_detail_group_advanced)) }) {
                    item(
                        onClick = { navController.navigate(Screen.GroupMembers(groupId)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Users, containerColor = containerColor, contentColor = contentColor) },
                        supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_members_desc)) },
                        headlineContent = { Text(stringResource(R.string.group_page_members)) },
                    )
                    item(
                        onClick = { showDeleteConfirm = true },
                        leadingContent = { CardGroupIcon(HugeIcons.Delete01, containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.error) },
                        headlineContent = { Text(stringResource(R.string.group_page_delete), color = MaterialTheme.colorScheme.error) },
                        supportingContent = { Text(stringResource(R.string.group_page_delete_desc)) },
                    )
                }
            }
        }
    }

    if (showWorkspacePicker) {
        WorkspaceSelectSheet(
            assistant = group,
            workspaces = workspaces.filterNot { it.id == DefaultAssistant.workspaceId },
            onSelect = { workspaceId ->
                state.updateGroup {
                    it.copy(workspaceId = workspaceId?.let { raw -> runCatching { Uuid.parse(raw) }.getOrNull() })
                }
                showWorkspacePicker = false
            },
            onManage = {
                showWorkspacePicker = false
                navController.navigate(Screen.Workspaces)
            },
            onDismiss = { showWorkspacePicker = false },
        )
    }

    GroupChatConversationLauncher(
        group = conversationTarget,
        settings = state.settings,
        visible = conversationTarget != null,
        onDismiss = { conversationTarget = null },
        onCreated = { conversationId ->
            conversationTarget = null
            navController.navigate(Screen.Chat(conversationId.toString()))
        },
    )

    RikkaConfirmDialog(
        show = showDeleteConfirm,
        title = stringResource(R.string.group_page_delete_confirm_title),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            showDeleteConfirm = false
            assistantVm.removeGroup(group) { result ->
                if (result.isSuccess) {
                    navController.popBackStack()
                } else {
                    toaster.show(
                        message = context.getString(R.string.luzzyri_v250_group_delete_failed, group.name),
                        type = ToastType.Error,
                    )
                }
            }
        },
        onDismiss = { showDeleteConfirm = false },
    ) {
        Text(stringResource(R.string.group_page_delete_confirm_text, group.name))
    }
}

@Composable
private fun GroupHeader(
    group: Assistant,
    name: String,
    tags: List<Tag>,
    memberNames: List<String>,
    onUpdateAvatar: (Avatar) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        UIAvatar(
            value = group.avatar,
            name = name,
            shape = MaterialShapes.Cookie12Sided.toShape(),
            onUpdate = onUpdateAvatar,
            modifier = Modifier.size(136.dp),
        )
        Text(
            text = name,
            autoSize = TextAutoSize.StepBased(minFontSize = 22.sp, maxFontSize = 32.sp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.headlineLargeEmphasized.copy(
                fontWeight = FontWeight.Black,
                lineHeight = 1.2.em,
                lineBreak = LineBreak.Heading,
            ),
        )
        if (tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tags.forEach { tag -> GroupHeaderChip(tag.name) }
            }
        }
        val summary = group.description.ifBlank { memberNames.joinToString("、") }
        if (summary.isNotBlank()) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GroupHeaderChip(text: String) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceBright) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
