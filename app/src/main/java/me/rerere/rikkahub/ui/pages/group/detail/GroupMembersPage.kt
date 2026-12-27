package me.rerere.rikkahub.ui.pages.group.detail

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.HorizontalDivider
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.rikkahub.ui.components.ui.FormScopeTitle
import me.rerere.rikkahub.ui.components.ui.ReadingForm
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.rikkahub.ui.components.ui.ReadingSheet
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.ModelType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.groups.GroupMemberRoute
import me.rerere.rikkahub.data.groups.groupMemberIds
import me.rerere.rikkahub.data.groups.groupMemberModel
import me.rerere.rikkahub.data.groups.groupMemberOverrideModel
import me.rerere.rikkahub.data.groups.groupMemberRoutes
import me.rerere.rikkahub.data.groups.groupMembers
import me.rerere.rikkahub.data.groups.withGroupMemberRoute
import me.rerere.rikkahub.data.groups.withGroupMembers
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import kotlin.uuid.Uuid

@Composable
fun GroupMembersPage(groupId: String) {
    val state = rememberGroupSettings(groupId)
    val group = state.group
    val settings = state.settings
    GroupSettingsPageScaffold(title = androidx.compose.ui.res.stringResource(R.string.group_page_members)) { innerPadding ->
        if (group == null) {
            GroupNotFound(innerPadding)
            return@GroupSettingsPageScaffold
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
            scopeLabel = members.firstOrNull { it.id == editingMemberId }?.let {
                stringResource(R.string.reading_member_model, it.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) })
            },
            onSelect = { model ->
                editingMemberId?.takeIf { it in memberIds }?.let { memberId ->
                    state.updateGroup {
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
        var pendingRemoval by remember(group.id) { mutableStateOf<Assistant?>(null) }
        ReadingForm(innerPadding) {
            FormScopeTitle(
                title = stringResource(R.string.reading_group_count, members.size),
                description = stringResource(R.string.group_page_members_desc),
            )
            Text(
                text = stringResource(R.string.luzzyri_v250_group_models_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            members.forEachIndexed { index, member ->
                val route = group.groupMemberRoutes().firstOrNull { it.memberId == member.id }
                val model = route?.let { settings.groupMemberModel(it) }
                val activeOverride = route?.let { settings.groupMemberOverrideModel(it) } != null
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            editingMemberId = member.id
                            modelListState.open()
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        UIAvatar(value = member.avatar, name = member.name, modifier = Modifier.size(44.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(
                                    R.string.reading_member_order, index + 1,
                                    member.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) },
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = model?.let {
                                    val providerName = it.findProvider(settings.providers)?.name
                                    val modelName = it.displayName.ifBlank { it.modelId }
                                    if (providerName.isNullOrBlank()) modelName else "$providerName · $modelName"
                                } ?: stringResource(R.string.luzzyri_v250_group_models_unavailable),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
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
                        }
                        Icon(HugeIcons.PencilEdit01, stringResource(R.string.luzzyri_v250_group_models_button))
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (route?.modelId != null) {
                            TextButton(onClick = {
                                state.updateGroup { it.withGroupMemberRoute(GroupMemberRoute(memberId = member.id)) }
                            }) {
                                Text(stringResource(R.string.group_page_follow_member_self))
                            }
                        }
                        IconButton(
                            enabled = index > 0,
                            onClick = { moveGroupMember(state.updateGroup, member.id, -1) },
                        ) {
                            Icon(
                                imageVector = HugeIcons.ArrowUp01,
                                contentDescription = stringResource(R.string.luzzyri_v250_group_member_move_up),
                            )
                        }
                        IconButton(
                            enabled = index < members.lastIndex,
                            onClick = { moveGroupMember(state.updateGroup, member.id, 1) },
                        ) {
                            Icon(
                                imageVector = HugeIcons.ArrowDown01,
                                contentDescription = stringResource(R.string.luzzyri_v250_group_member_move_down),
                            )
                        }
                        if (members.size > 2) {
                            IconButton(
                                onClick = { pendingRemoval = member },
                            ) {
                                Icon(
                                    imageVector = HugeIcons.Delete01,
                                    contentDescription = stringResource(R.string.group_page_remove_member),
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            CardGroup {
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
        }

        pendingRemoval?.let { member ->
            RikkaConfirmDialog(
                show = true,
                title = stringResource(R.string.group_page_remove_member),
                confirmText = stringResource(R.string.confirm),
                dismissText = stringResource(R.string.cancel),
                onConfirm = {
                    state.updateGroup { current ->
                        val ids = current.groupMemberIds()
                        if (ids.size > 2 && member.id in ids) current.withGroupMembers(ids - member.id) else current
                    }
                    pendingRemoval = null
                },
                onDismiss = { pendingRemoval = null },
            ) {
                Text(member.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) })
            }
        }
        if (showAddMembers) {
            val candidates = settings.assistants.filter { !it.isGroup && it.id !in memberIds }
            ReadingSheet(
                onDismissRequest = { showAddMembers = false },
                sheetState = rememberBottomSheetState(
                    initialValue = SheetValue.Hidden,
                    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
                ),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.group_page_add_members),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    if (candidates.isEmpty()) {
                        Text(stringResource(R.string.group_page_no_available_members))
                    } else {
                        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                            candidates.forEach { candidate ->
                                val checked = candidate.id in addSelection
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            addSelection = if (checked) addSelection - candidate.id else addSelection + candidate.id
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { next ->
                                            addSelection = if (next) addSelection + candidate.id else addSelection - candidate.id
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
                    FlowRow(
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
                                state.updateGroup { current -> current.withGroupMembers(current.groupMemberIds() + ordered) }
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
    }
}

private fun moveGroupMember(
    updateGroup: ((Assistant) -> Assistant) -> Unit,
    memberId: Uuid,
    offset: Int,
) {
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
