package me.rerere.rikkahub.ui.pages.group

import me.rerere.rikkahub.ui.components.ui.ReadingSheet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.groups.GroupMemberRoute
import me.rerere.rikkahub.data.groups.groupMemberModel
import me.rerere.rikkahub.data.groups.groupMemberOverrideModel
import me.rerere.rikkahub.data.groups.groupMemberRoutes
import me.rerere.rikkahub.data.groups.groupMembers
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import kotlin.uuid.Uuid

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupModelPickerSheet(
    group: Assistant,
    settings: Settings,
    onRouteUpdate: (GroupMemberRoute) -> Unit,
    onDismiss: () -> Unit,
) {
    val members = remember(settings.assistants, group) { settings.groupMembers(group) }
    val chatProviders = remember(settings.providers) {
        settings.providers.map { provider ->
            provider.copyProvider(models = provider.models.filter { it.type == ModelType.CHAT })
        }
    }
    var editingMemberId by remember(group.id) { mutableStateOf<Uuid?>(null) }
    val editingRoute = editingMemberId?.let { memberId ->
        group.groupMemberRoutes().firstOrNull { it.memberId == memberId } ?: GroupMemberRoute(memberId)
    }
    val selectedModel = editingRoute?.let { settings.groupMemberOverrideModel(it) }
    val modelListState = rememberModelListState(
        modelId = selectedModel?.id,
        providers = chatProviders,
        type = ModelType.CHAT,
    )

    ReadingSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.luzzyri_v250_group_models_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = stringResource(R.string.luzzyri_v250_group_models_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CardGroup(title = { Text(stringResource(R.string.luzzyri_v250_group_models_members)) }) {
                members.forEach { member ->
                    val route = group.groupMemberRoutes().firstOrNull { it.memberId == member.id }
                        ?: GroupMemberRoute(member.id)
                    val model = settings.groupMemberModel(route)
                    val activeOverride = settings.groupMemberOverrideModel(route) != null
                    item(
                        onClick = {
                            editingMemberId = member.id
                            modelListState.open()
                        },
                        leadingContent = {
                            UIAvatar(
                                value = member.avatar,
                                name = member.name,
                                modifier = Modifier.size(40.dp),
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
                                    text = modelLabel(model, settings),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(
                                        if (route.modelId == null) {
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
                                if (route.modelId != null) {
                                    TextButton(
                                        onClick = { onRouteUpdate(GroupMemberRoute(member.id)) },
                                    ) {
                                        Text(stringResource(R.string.group_page_follow_member_self))
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    ModelListSheet(
        state = modelListState,
        scopeLabel = members.firstOrNull { it.id == editingMemberId }?.let {
            stringResource(R.string.reading_member_model, it.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) })
        },
        onSelect = { model ->
            editingMemberId?.takeIf { id -> members.any { it.id == id } }?.let { memberId ->
                onRouteUpdate(
                    GroupMemberRoute(
                        memberId = memberId,
                        providerId = model.findProvider(settings.providers)?.id,
                        modelId = model.id,
                    ),
                )
            }
        },
    )
}

@Composable
private fun modelLabel(model: Model?, settings: Settings): String {
    if (model == null) return stringResource(R.string.luzzyri_v250_group_models_unavailable)
    val providerName = model.findProvider(settings.providers)?.name
    val modelName = model.displayName.ifBlank { model.modelId }
    return if (providerName.isNullOrBlank()) modelName else "$providerName · $modelName"
}
