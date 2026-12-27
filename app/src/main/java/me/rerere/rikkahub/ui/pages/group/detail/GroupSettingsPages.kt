package me.rerere.rikkahub.ui.pages.group.detail

import androidx.compose.foundation.layout.FlowRow
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.ui.FormScopeTitle
import me.rerere.rikkahub.ui.components.ui.IdentityHeader
import me.rerere.rikkahub.ui.components.ui.PortraitFrame
import me.rerere.rikkahub.ui.components.ui.ReadingForm
import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.GroupSpeakingMode
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.TagsInput
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.pages.assistant.detail.BackgroundPicker
import kotlin.math.roundToInt

@Composable
internal fun GroupSettingsPageScaffold(
    title: String,
    content: @Composable (PaddingValues) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        topBar = {
            ReadingHeader(
                title = { Text(title) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding -> content(padding) }
}

@Composable
fun GroupBasicPage(groupId: String) {
    val state = rememberGroupSettings(groupId)
    val group = state.group
    GroupSettingsPageScaffold(title = stringResource(R.string.assistant_page_tab_basic)) { innerPadding ->
        if (group == null) {
            GroupNotFound(innerPadding)
            return@GroupSettingsPageScaffold
        }

        ReadingForm(innerPadding) {
            IdentityHeader(
                name = group.name.ifBlank { stringResource(R.string.group_page_settings_title) },
                summary = stringResource(R.string.group_page_avatar_hint),
                portrait = {
                    PortraitFrame(Modifier.size(96.dp)) {
                        UIAvatar(
                            name = group.name.ifBlank { stringResource(R.string.group_page_settings_title) },
                            value = group.avatar,
                            onUpdate = { avatar -> state.updateGroup { it.copy(avatar = avatar) } },
                            modifier = Modifier.size(80.dp),
                        )
                    }
                },
            )
            CardGroup {
                formItem(headlineContent = { Text(stringResource(R.string.group_page_name)) }) {
                    OutlinedTextField(
                        value = group.name,
                        onValueChange = { value -> state.updateGroup { it.copy(name = value) } },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
                formItem(headlineContent = { Text(stringResource(R.string.assistant_page_tags)) }) {
                    TagsInput(
                        value = group.tags,
                        tags = state.settings.assistantTags,
                        onValueChange = state.updateTags,
                    )
                }
            }
            CardGroup(title = { Text(stringResource(R.string.group_page_speaking_mode)) }) {
                formItem {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = group.groupSpeakingMode == GroupSpeakingMode.SEQUENTIAL,
                            onClick = { state.updateGroup { it.copy(groupSpeakingMode = GroupSpeakingMode.SEQUENTIAL) } },
                            label = { Text(stringResource(R.string.group_mode_sequential)) },
                        )
                        FilterChip(
                            selected = group.groupSpeakingMode == GroupSpeakingMode.SELF_DECIDE,
                            onClick = { state.updateGroup { it.copy(groupSpeakingMode = GroupSpeakingMode.SELF_DECIDE) } },
                            label = { Text(stringResource(R.string.group_mode_self_decide)) },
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
                        onValueChange = { value -> state.updateGroup { it.copy(groupRoundLimit = value.roundToInt() + 1) } },
                        valueRange = 0f..4f,
                        steps = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            GroupHistoryControl(group, state)
            CardGroup {
                item(
                    headlineContent = { Text(stringResource(R.string.group_page_memory_mode)) },
                    supportingContent = { Text(stringResource(R.string.group_page_memory_mode_desc)) },
                    trailingContent = {
                        Text(
                            text = stringResource(R.string.luzzy_memory_mode_rp),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.group_page_hidden_member_fields)) },
                    supportingContent = { Text(stringResource(R.string.group_page_hidden_member_fields_desc)) },
                )
            }

            CardGroup(title = { Text(stringResource(R.string.group_page_background_section)) }) {
                switchItem(
                    checked = group.useGradientBackground,
                    onCheckedChange = { checked -> state.updateGroup { it.copy(useGradientBackground = checked) } },
                    headlineContent = { Text(stringResource(R.string.assistant_page_gradient_background)) },
                    supportingContent = { Text(stringResource(R.string.assistant_page_gradient_background_desc)) },
                )
                if (!group.useGradientBackground) {
                    switchItem(
                        checked = group.useAvatarAsBackground,
                        onCheckedChange = { checked -> state.updateGroup { it.copy(useAvatarAsBackground = checked) } },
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
                            onUpdate = { background -> state.updateGroup { it.copy(background = background) } },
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
                                text = stringResource(R.string.assistant_page_background_opacity_value, (opacity * 100).roundToInt()),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        },
                    ) {
                        Slider(
                            value = opacity,
                            onValueChange = { value ->
                                state.updateGroup {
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
        }
    }
}

@Composable
fun GroupPromptPage(groupId: String) {
    val state = rememberGroupSettings(groupId)
    val group = state.group
    GroupSettingsPageScaffold(title = stringResource(R.string.assistant_page_tab_prompt)) { innerPadding ->
        if (group == null) {
            GroupNotFound(innerPadding)
            return@GroupSettingsPageScaffold
        }
        ReadingForm(innerPadding) {
            FormScopeTitle(
                title = group.name.ifBlank { stringResource(R.string.group_page_shared_prompt) },
                description = stringResource(R.string.luzzyri_v251_group_prompt_desc),
            )
            OutlinedTextField(
                value = group.systemPrompt,
                onValueChange = { value -> state.updateGroup { it.copy(systemPrompt = value) } },
                label = { Text(stringResource(R.string.group_page_shared_prompt)) },
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyLarge,
                minLines = 12,
                maxLines = 24,
                supportingText = { Text(stringResource(R.string.reading_body_count, group.systemPrompt.length)) },
            )
        }
    }
}

@Composable
fun GroupMemoryPage(groupId: String) {
    val state = rememberGroupSettings(groupId)
    val group = state.group
    GroupSettingsPageScaffold(title = stringResource(R.string.assistant_page_tab_memory)) { innerPadding ->
        if (group == null) {
            GroupNotFound(innerPadding)
            return@GroupSettingsPageScaffold
        }
        ReadingForm(innerPadding) {
            FormScopeTitle(
                title = group.name.ifBlank { stringResource(R.string.group_page_memory_mode) },
                description = stringResource(R.string.group_page_memory_mode_desc),
            )
            GroupHistoryControl(group, state)
            CardGroup(title = { Text(stringResource(R.string.luzzyri_v251_group_memory_details)) }) {
                item(
                    headlineContent = { Text(stringResource(R.string.luzzyri_v251_group_memory_scope_title)) },
                    supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_memory_scope_desc)) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.group_page_hidden_member_fields)) },
                    supportingContent = { Text(stringResource(R.string.luzzyri_v251_group_memory_member_desc)) },
                )
            }
        }
    }
}

@Composable
private fun GroupHistoryControl(group: Assistant, state: GroupSettingsState) {
    CardGroup(title = { Text(stringResource(R.string.luzzyri_v251_group_history_context)) }) {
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
                    state.updateGroup { it.copy(groupHistoryRounds = value.roundToInt().coerceIn(1, 200)) }
                },
                valueRange = 1f..200f,
                steps = 198,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
@Composable
internal fun GroupNotFound(padding: PaddingValues) {
    Text(
        text = stringResource(R.string.group_page_not_found),
        modifier = Modifier.padding(padding).padding(24.dp),
        style = MaterialTheme.typography.bodyLarge,
    )
}
