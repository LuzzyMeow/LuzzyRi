package me.rerere.rikkahub.ui.pages.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.provider.ModelType
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.groups.GroupChatLiveState
import me.rerere.rikkahub.data.groups.GroupChatRunEntity
import me.rerere.rikkahub.data.groups.GroupMemberRoute
import me.rerere.rikkahub.data.groups.GroupRunStatus
import me.rerere.rikkahub.data.groups.groupMemberRoutes
import me.rerere.rikkahub.data.groups.groupMembers
import me.rerere.rikkahub.data.groups.groupMemberModel
import me.rerere.rikkahub.data.groups.withEffectiveGroupMemoryMode
import me.rerere.rikkahub.data.groups.withGroupMemberRoute
import me.rerere.rikkahub.data.groups.withGroupMembers
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.ai.ModelField
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import org.koin.compose.koinInject
import kotlinx.coroutines.launch

/** 群聊列表的创建入口：多选至少 2 个角色，默认头像/背景取首个选中角色。 */
@Composable
fun GroupCreationSheet(
    onDismiss: () -> Unit,
    onCreate: (Assistant) -> Unit,
) {
    val settingsStore: SettingsStore = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val candidates = remember(settings.assistants) {
        settings.assistants.filter { !it.isGroup }
    }
    var selected by remember { mutableStateOf<List<kotlin.uuid.Uuid>>(emptyList()) }
    var name by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(me.rerere.rikkahub.data.model.GroupSpeakingMode.SEQUENTIAL) }
    val canCreate = name.isNotBlank() && selected.size >= 2

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.group_create_title),
            style = MaterialTheme.typography.titleLarge,
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(stringResource(R.string.group_page_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.group_create_members_hint, selected.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        candidates.forEach { member ->
            val checked = member.id in selected
            FilterChip(
                selected = checked,
                onClick = {
                    selected = if (checked) {
                        selected - member.id
                    } else {
                        selected + member.id
                    }
                },
                label = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        UIAvatar(value = member.avatar, name = member.name, modifier = Modifier.size(20.dp))
                        Text(
                            text = member.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(
            text = stringResource(R.string.group_page_speaking_mode),
            style = MaterialTheme.typography.titleSmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = mode == me.rerere.rikkahub.data.model.GroupSpeakingMode.SEQUENTIAL,
                onClick = { mode = me.rerere.rikkahub.data.model.GroupSpeakingMode.SEQUENTIAL },
                label = { Text(stringResource(R.string.group_mode_sequential)) },
            )
            FilterChip(
                selected = mode == me.rerere.rikkahub.data.model.GroupSpeakingMode.SELF_DECIDE,
                onClick = { mode = me.rerere.rikkahub.data.model.GroupSpeakingMode.SELF_DECIDE },
                label = { Text(stringResource(R.string.group_mode_self_decide)) },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
            Button(
                enabled = canCreate,
                onClick = {
                    val members = selected.mapNotNull { id -> candidates.firstOrNull { it.id == id } }
                    val lead = members.first()
                    val group = Assistant(
                        name = name.trim(),
                        isGroup = true,
                        groupSpeakingMode = mode,
                        groupRoundLimit = 1,
                        avatar = lead.avatar,
                        background = lead.background,
                        useAvatarAsBackground = lead.useAvatarAsBackground,
                        backgroundOpacity = lead.backgroundOpacity,
                        useGradientBackground = lead.useGradientBackground,
                        systemPrompt = "",
                        workspaceId = lead.workspaceId,
                        localTools = lead.effectiveLocalTools,
                        mcpServers = lead.mcpServers,
                        enabledSkills = lead.enabledSkills,
                        modeInjectionIds = lead.modeInjectionIds,
                        memoryMode = me.rerere.rikkahub.data.model.AssistantMemoryMode.RP,
                        memoryModeChosen = true,
                    ).withGroupMembers(selected)
                    onCreate(group)
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.group_create_confirm))
            }
        }
    }
}

/** 群聊创建后保存到 Settings.assistants；默认头像/背景以后可随时在群聊设置中修改。 */
suspend fun saveNewGroup(settingsStore: SettingsStore, group: Assistant) {
    settingsStore.update { current ->
        current.copy(assistants = current.assistants + group.withEffectiveGroupMemoryMode())
    }
}

/** 群聊运行态摘要条：显示当前发言成员、进度与取消/继续入口，与 todo/目标摘要同层级。 */
@Composable
fun GroupChatSummaryBar(
    state: GroupChatLiveState,
    onCancel: () -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.runId.isBlank() || state.status == GroupRunStatus.COMPLETED) return
    val failed = state.status == GroupRunStatus.FAILED
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = when {
                failed -> stringResource(R.string.group_runtime_failed, state.error ?: state.progressText)
                state.isRunning -> state.currentSpeakerName?.let { name ->
                    stringResource(R.string.group_runtime_running_speaker, name, state.progressText)
                } ?: stringResource(R.string.group_runtime_running, state.progressText)
                state.isCancelled -> stringResource(R.string.group_runtime_cancelled, state.progressText)
                else -> stringResource(R.string.group_runtime_finished, state.progressText)
            },
            style = MaterialTheme.typography.labelMedium,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (state.isRunning) {
            Button(onClick = onCancel) { Text(stringResource(R.string.group_runtime_stop)) }
        } else if (state.canResume) {
            Button(onClick = onResume) { Text(stringResource(R.string.group_runtime_resume)) }
        }
    }
}

/**
 * 把实时运行状态与持久化 run 合并成聊天页底部摘要：
 * - 实时状态属于当前会话时以它为准（当前发言者、进度、是否可继续）；
 * - 否则展示数据库中最近一次 run；非群聊会话或没有任何群聊运行时返回空白运行态，摘要条不显示。
 */
fun buildGroupSummary(
    conversationId: String,
    live: GroupChatLiveState,
    persisted: GroupChatRunEntity?,
): GroupChatLiveState {
    if (live.conversationId == conversationId && live.runId.isNotBlank()) return live
    if (persisted == null || persisted.conversationId != conversationId) return GroupChatLiveState()
    val speakers = me.rerere.rikkahub.data.groups.GroupSpeakerSequence.decode(persisted.speakerSequenceJson)
    // 没有实时协程对应的残留 RUNNING 记录说明上次进程已中断，按可继续的失败状态呈现
    val staleRunning = persisted.status == GroupRunStatus.RUNNING
    return GroupChatLiveState(
        conversationId = persisted.conversationId,
        runId = persisted.id,
        groupId = persisted.groupId,
        status = if (staleRunning) GroupRunStatus.FAILED else persisted.status,
        speakingMode = persisted.speakingMode,
        plannedSpeakers = speakers.map { it.toString() },
        cursor = persisted.cursor,
        totalPlanned = speakers.size,
        roundIndex = persisted.roundIndex,
        guardCount = persisted.guardCount,
        error = persisted.lastError ?: if (staleRunning) "上次群聊运行已中断" else null,
    )
}
