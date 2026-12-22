package me.rerere.rikkahub.ui.pages.group

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.ai.provider.ModelType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.groups.GroupMemberRoute
import me.rerere.rikkahub.data.groups.groupMemberIds
import me.rerere.rikkahub.data.groups.groupMemberModel
import me.rerere.rikkahub.data.groups.groupMemberOverrideModel
import me.rerere.rikkahub.data.groups.groupMemberRoutes
import me.rerere.rikkahub.data.groups.groupMembers
import me.rerere.rikkahub.data.groups.withEffectiveGroupMemoryMode
import me.rerere.rikkahub.data.groups.withGroupMemberRoute
import me.rerere.rikkahub.data.groups.withGroupMembers
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.GroupSpeakingMode
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.WorkspaceSelectSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.assistant.AssistantVM
import me.rerere.rikkahub.ui.pages.assistant.detail.BackgroundPicker
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.toast.ToastType
import androidx.compose.ui.platform.LocalContext
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

/**
 * 群聊设置页：与角色设置页同级同构，但只暴露群聊语义下的共享项。
 *
 * - 可编辑：名称、共享提示词、头像、背景与透明度、发言模式、轮数、成员及其模型、群级工具/技能/预设/MCP/工作区；
 * - 隐藏：自定义请求、成员各自头像/提示词/UI 模板/世界书等私有设置；
 * - 群聊记忆固定 RP 会话记忆，仅做说明展示。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupDetailPage(groupId: String) {
    val settingsStore: SettingsStore = koinInject()
    val workspaceRepository: WorkspaceRepository = koinInject()
    val assistantVm: AssistantVM = koinViewModel()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val workspaces by workspaceRepository.listFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    val navController = LocalNavController.current
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val group = settings.assistants.firstOrNull { it.id.toString() == groupId && it.isGroup }

    if (group == null) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.group_page_settings_title)) },
                    navigationIcon = { BackButton() },
                )
            }
        ) { padding ->
            Text(
                text = stringResource(R.string.group_page_not_found),
                modifier = Modifier.padding(padding).padding(24.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        return
    }

    val groupIdValue = group.id
    fun updateGroup(transform: (Assistant) -> Assistant) {
        scope.launch {
            settingsStore.update { current ->
                current.copy(
                    assistants = current.assistants.map { item ->
                        if (item.id == groupIdValue && item.isGroup) {
                            transform(item).withEffectiveGroupMemoryMode()
                        } else {
                            item
                        }
                    },
                )
            }
        }
    }

    fun moveMember(memberId: Uuid, offset: Int) {
        updateGroup { current ->
            val orderedIds = current.groupMemberIds().toMutableList()
            val index = orderedIds.indexOf(memberId)
            val targetIndex = index + offset
            if (index < 0 || targetIndex !in orderedIds.indices) {
                current
            } else {
                val movingId = orderedIds.removeAt(index)
                orderedIds.add(targetIndex, movingId)
                current.withGroupMembers(orderedIds)
            }
        }
    }

    val members = remember(settings.assistants, group) { settings.groupMembers(group) }
    val memberIds = members.map { it.id }
    val providers = settings.providers
    val modelListProviders = remember(providers) {
        providers.map { provider ->
            provider.copyProvider(models = provider.models.filter { it.type == ModelType.CHAT })
        }
    }
    var editingMemberId by remember { mutableStateOf<Uuid?>(null) }
    val editingRoute = editingMemberId?.let { id ->
        group.groupMemberRoutes().firstOrNull { it.memberId == id } ?: GroupMemberRoute(id)
    }
    val editingModel = editingRoute?.let { settings.groupMemberOverrideModel(it) }
    val modelListState = rememberModelListState(
        modelId = editingModel?.id,
        providers = modelListProviders,
        type = ModelType.CHAT,
    )
    ModelListSheet(
        state = modelListState,
        onSelect = { model ->
            editingMemberId?.let { memberId ->
                updateGroup {
                    it.withGroupMemberRoute(
                        GroupMemberRoute(
                            memberId = memberId,
                            providerId = model.findProvider(settings.providers)?.id,
                            modelId = model.id,
                        )
                    )
                }
            }
        },
    )

    var showAddMembers by remember { mutableStateOf(false) }
    var addSelection by remember { mutableStateOf<List<Uuid>>(emptyList()) }
    var showWorkspacePicker by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val selectedWorkspace = workspaces.firstOrNull { it.id == group.workspaceId?.toString() }
    val canAddMembers = settings.assistants.filter { !it.isGroup && it.id !in memberIds }.isNotEmpty()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        text = group.name.ifBlank { stringResource(R.string.group_page_settings_title) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CardGroup(title = { Text(stringResource(R.string.group_page_group_basics)) }) {
                item(
                    headlineContent = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            UIAvatar(
                                name = group.name.ifBlank { stringResource(R.string.group_page_settings_title) },
                                value = group.avatar,
                                onUpdate = { avatar -> updateGroup { it.copy(avatar = avatar) } },
                                modifier = Modifier.size(88.dp),
                            )
                        }
                    },
                    supportingContent = {
                        Text(
                            text = stringResource(R.string.group_page_avatar_hint),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                )
                formItem(
                    headlineContent = { Text(stringResource(R.string.group_page_name)) },
                ) {
                    OutlinedTextField(
                        value = group.name,
                        onValueChange = { value -> updateGroup { it.copy(name = value) } },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
                formItem(
                    headlineContent = { Text(stringResource(R.string.group_page_shared_prompt)) },
                ) {
                    OutlinedTextField(
                        value = group.systemPrompt,
                        onValueChange = { value -> updateGroup { it.copy(systemPrompt = value) } },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                    )
                }
                formItem(
                    headlineContent = { Text(stringResource(R.string.group_page_speaking_mode)) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = group.groupSpeakingMode == GroupSpeakingMode.SEQUENTIAL,
                            onClick = { updateGroup { it.copy(groupSpeakingMode = GroupSpeakingMode.SEQUENTIAL) } },
                            label = { Text(stringResource(R.string.group_mode_sequential)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FilterChip(
                            selected = group.groupSpeakingMode == GroupSpeakingMode.SELF_DECIDE,
                            onClick = { updateGroup { it.copy(groupSpeakingMode = GroupSpeakingMode.SELF_DECIDE) } },
                            label = { Text(stringResource(R.string.group_mode_self_decide)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                formItem(
                    headlineContent = { Text(stringResource(R.string.group_page_round_limit)) },
                    supportingContent = { Text(stringResource(R.string.group_page_round_limit_desc)) },
                    trailingContent = {
                        Text(
                            text = stringResource(R.string.group_page_round_limit_value, group.groupRoundLimit.coerceIn(1, 5)),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                ) {
                    Slider(
                        value = (group.groupRoundLimit.coerceIn(1, 5) - 1).toFloat(),
                        onValueChange = { value ->
                            updateGroup { it.copy(groupRoundLimit = value.roundToInt() + 1) }
                        },
                        valueRange = 0f..4f,
                        steps = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                formItem(
                    headlineContent = { Text(stringResource(R.string.luzzyri_v250_group_history_rounds)) },
                    supportingContent = { Text(stringResource(R.string.luzzyri_v250_group_history_rounds_desc)) },
                    trailingContent = {
                        Text(
                            text = stringResource(
                                R.string.luzzyri_v250_group_history_rounds_value,
                                group.groupHistoryRounds.coerceIn(1, 200),
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                ) {
                    Slider(
                        value = group.groupHistoryRounds.coerceIn(1, 200).toFloat(),
                        onValueChange = { value ->
                            updateGroup { it.copy(groupHistoryRounds = value.roundToInt().coerceIn(1, 200)) }
                        },
                        valueRange = 1f..200f,
                        steps = 198,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item(
                    headlineContent = { Text(stringResource(R.string.group_page_memory_mode)) },
                    supportingContent = { Text(stringResource(R.string.group_page_memory_mode_desc)) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.group_page_hidden_member_fields)) },
                    supportingContent = { Text(stringResource(R.string.group_page_hidden_member_fields_desc)) },
                )
            }

            CardGroup(title = { Text(stringResource(R.string.group_page_background_section)) }) {
                switchItem(
                    checked = group.useGradientBackground,
                    onCheckedChange = { checked -> updateGroup { it.copy(useGradientBackground = checked) } },
                    headlineContent = { Text(stringResource(R.string.assistant_page_gradient_background)) },
                    supportingContent = { Text(stringResource(R.string.assistant_page_gradient_background_desc)) },
                )
                if (!group.useGradientBackground) {
                    switchItem(
                        checked = group.useAvatarAsBackground,
                        onCheckedChange = { checked -> updateGroup { it.copy(useAvatarAsBackground = checked) } },
                        headlineContent = { Text(stringResource(R.string.luzzy_avatar_background)) },
                        supportingContent = { Text(stringResource(R.string.luzzy_avatar_background_desc)) },
                    )
                    formItem(
                        headlineContent = { Text(stringResource(R.string.assistant_page_chat_background)) },
                        supportingContent = { Text(stringResource(R.string.assistant_page_chat_background_desc)) },
                    ) {
                        BackgroundPicker(
                            background = group.background,
                            backgroundOpacity = group.backgroundOpacity,
                            onUpdate = { background -> updateGroup { it.copy(background = background) } },
                        )
                    }
                }
                if (!group.useGradientBackground && group.background != null) {
                    val opacity = group.backgroundOpacity.coerceIn(0f, 1f)
                    formItem(
                        headlineContent = { Text(stringResource(R.string.assistant_page_background_opacity)) },
                        supportingContent = { Text(stringResource(R.string.assistant_page_background_opacity_desc)) },
                        trailingContent = {
                            Text(
                                text = stringResource(
                                    R.string.assistant_page_background_opacity_value,
                                    (opacity * 100).roundToInt(),
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        },
                    ) {
                        Slider(
                            value = opacity,
                            onValueChange = { value ->
                                updateGroup {
                                    it.copy(backgroundOpacity = ((value * 100).roundToInt() / 100f).coerceIn(0f, 1f))
                                }
                            },
                            valueRange = 0f..1f,
                            steps = 19,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            CardGroup(title = { Text(stringResource(R.string.group_page_members)) }) {
                item(
                    headlineContent = { Text(stringResource(R.string.group_page_members)) },
                    supportingContent = { Text(stringResource(R.string.group_page_members_desc)) },
                )
                members.forEachIndexed { index, member ->
                    val route = group.groupMemberRoutes().firstOrNull { it.memberId == member.id }
                    val model = route?.let { settings.groupMemberModel(it) }
                    val activeOverride = route?.let { settings.groupMemberOverrideModel(it) } != null
                    item(
                        onClick = {
                            editingMemberId = member.id
                            modelListState.open()
                        },
                        leadingContent = {
                            UIAvatar(
                                value = member.avatar,
                                name = member.name,
                                modifier = Modifier.size(36.dp),
                            )
                        },
                        headlineContent = {
                            Text(
                                text = member.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Column {
                                Text(
                                    text = model?.let {
                                        val providerName = it.findProvider(settings.providers)?.name
                                        val modelName = it.displayName.ifBlank { it.modelId }
                                        if (providerName.isNullOrBlank()) modelName else "$providerName · $modelName"
                                    } ?: stringResource(R.string.luzzyri_v250_group_models_unavailable),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(
                                        if (route?.modelId == null) {
                                            R.string.luzzyri_v250_group_models_following
                                        } else if (!activeOverride) {
                                            R.string.luzzyri_v250_group_models_route_unavailable
                                        } else {
                                            R.string.luzzyri_v250_group_models_override
                                        }
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (route?.modelId != null) {
                                    TextButton(
                                        onClick = {
                                            updateGroup {
                                                it.withGroupMemberRoute(GroupMemberRoute(memberId = member.id))
                                            }
                                        },
                                        contentPadding = PaddingValues(0.dp),
                                    ) {
                                        Text(stringResource(R.string.group_page_follow_member_self))
                                    }
                                }
                            }
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    enabled = index > 0,
                                    onClick = { moveMember(member.id, -1) },
                                ) {
                                    Icon(
                                        imageVector = HugeIcons.ArrowUp01,
                                        contentDescription = stringResource(R.string.luzzyri_v250_group_member_move_up),
                                    )
                                }
                                IconButton(
                                    enabled = index < members.lastIndex,
                                    onClick = { moveMember(member.id, 1) },
                                ) {
                                    Icon(
                                        imageVector = HugeIcons.ArrowDown01,
                                        contentDescription = stringResource(R.string.luzzyri_v250_group_member_move_down),
                                    )
                                }
                                if (members.size > 2) {
                                    IconButton(
                                        onClick = {
                                            updateGroup {
                                                it.withGroupMembers(it.groupMemberIds() - member.id)
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = HugeIcons.Delete01,
                                            contentDescription = stringResource(R.string.group_page_remove_member),
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
                item(
                    onClick = {
                        addSelection = emptyList()
                        showAddMembers = true
                    },
                    leadingContent = {
                        Icon(
                            imageVector = HugeIcons.Add01,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    headlineContent = {
                        Text(
                            text = stringResource(R.string.group_page_add_members),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    supportingContent = { Text(stringResource(R.string.group_page_add_members_desc)) },
                )
            }

            CardGroup(title = { Text(stringResource(R.string.group_page_capabilities_entry)) }) {
                item(
                    onClick = { navController.navigate(Screen.AssistantLocalTool(groupId)) },
                    headlineContent = { Text(stringResource(R.string.group_page_capabilities_entry)) },
                    supportingContent = {
                        Text(
                            stringResource(
                                R.string.group_page_capabilities_entry_desc,
                                group.localTools.size,
                                group.enabledSkills.size,
                                group.modeInjectionIds.size,
                            )
                        )
                    },
                )
                item(
                    onClick = { navController.navigate(Screen.AssistantMcp(groupId)) },
                    headlineContent = { Text(stringResource(R.string.group_page_mcp_entry)) },
                    supportingContent = { Text(stringResource(R.string.group_page_mcp_entry_desc)) },
                )
                item(
                    onClick = { showWorkspacePicker = true },
                    headlineContent = { Text(stringResource(R.string.group_page_workspace)) },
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
                )
                item(
                    onClick = { showDeleteConfirm = true },
                    headlineContent = {
                        Text(
                            text = stringResource(R.string.group_page_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    supportingContent = { Text(stringResource(R.string.group_page_delete_desc)) },
                )
            }
        }
    }

    if (showAddMembers) {
        val candidates = settings.assistants.filter { !it.isGroup && it.id !in memberIds }
        ModalBottomSheet(
            onDismissRequest = { showAddMembers = false },
            sheetState = rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.group_page_add_members),
                    style = MaterialTheme.typography.titleLarge,
                )
                if (candidates.isEmpty()) {
                    Text(stringResource(R.string.group_page_no_available_members))
                } else {
                    Column(
                        modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    ) {
                        candidates.forEach { candidate ->
                            val checked = candidate.id in addSelection
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        addSelection = if (checked) {
                                            addSelection - candidate.id
                                        } else {
                                            addSelection + candidate.id
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { next ->
                                        addSelection = if (next) {
                                            addSelection + candidate.id
                                        } else {
                                            addSelection - candidate.id
                                        }
                                    },
                                )
                                UIAvatar(value = candidate.avatar, name = candidate.name, modifier = Modifier.size(32.dp))
                                Text(
                                    text = candidate.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = { showAddMembers = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                    Button(
                        enabled = addSelection.isNotEmpty(),
                        onClick = {
                            val ordered = candidates.filter { it.id in addSelection }.map { it.id }
                            updateGroup { current ->
                                current.withGroupMembers(current.groupMemberIds() + ordered)
                            }
                            showAddMembers = false
                            addSelection = emptyList()
                        },
                    ) {
                        Text(stringResource(R.string.group_page_add_selected, addSelection.size))
                    }
                }
            }
        }
    }

    if (showWorkspacePicker) {
        WorkspaceSelectSheet(
            assistant = group,
            workspaces = workspaces,
            onSelect = { workspaceId ->
                updateGroup { it.copy(workspaceId = workspaceId?.let { raw -> runCatching { Uuid.parse(raw) }.getOrNull() }) }
                showWorkspacePicker = false
            },
            onManage = {
                showWorkspacePicker = false
                navController.navigate(Screen.Workspaces)
            },
            onDismiss = { showWorkspacePicker = false },
        )
    }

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
