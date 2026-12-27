package me.rerere.rikkahub.ui.components.subagent

import me.rerere.rikkahub.ui.components.ui.ReadingDialog
import me.rerere.rikkahub.ui.components.ui.ReadingSheet
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowUp02
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Stop
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.hugeicons.stroke.UserGroup
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.subagents.MessageChannel
import me.rerere.rikkahub.data.subagents.RunStatus
import me.rerere.rikkahub.data.subagents.SUB_AGENT_LEAD_RUN_ID
import me.rerere.rikkahub.data.subagents.SubAgentMessageEntity
import me.rerere.rikkahub.data.subagents.SubAgentRunEntity
import me.rerere.rikkahub.data.subagents.SubAgentTaskView
import me.rerere.rikkahub.data.subagents.TaskStatus
import me.rerere.rikkahub.data.subagents.decodeSubAgentMessageContent
import me.rerere.rikkahub.ui.context.LocalSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val activeRunStatuses = setOf(
    RunStatus.QUEUED,
    RunStatus.PROVISIONING,
    RunStatus.RUNNING,
    RunStatus.WAITING,
)

@Composable
fun SubAgentTeamSummaryBar(
    runs: List<SubAgentRunEntity>,
    tasks: List<SubAgentTaskView>,
    unreadMessages: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val running = runs.count { it.status in activeRunStatuses }
    val pending = tasks.count { it.task.status == TaskStatus.PENDING }
    val summary = stringResource(R.string.subagent_team_summary, running, pending)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics { contentDescription = summary },
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                HugeIcons.UserGroup,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.subagent_team_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (unreadMessages > 0) {
                AssistChip(
                    onClick = onClick,
                    label = { Text(stringResource(R.string.subagent_team_unread, unreadMessages)) },
                )
            }
        }
    }
}

@Composable
fun SubAgentTeamPanel(
    runs: List<SubAgentRunEntity>,
    messages: List<SubAgentMessageEntity>,
    tasks: List<SubAgentTaskView>,
    onDismiss: () -> Unit,
    onSendMessage: suspend (text: String, targetRunId: String?) -> Unit,
    onInterrupt: suspend (String) -> Unit,
    onCreateTask: suspend (subject: String, description: String, writeScopes: List<String>) -> Unit,
    onTaskAction: suspend (SubAgentTaskView, String) -> Unit,
    onTaskEdit: suspend (SubAgentTaskView, subject: String, description: String, writeScopes: List<String>) -> Unit,
    onTaskDependencies: suspend (SubAgentTaskView, blockedBy: List<String>) -> Unit,
    onTaskReassign: suspend (SubAgentTaskView, ownerRunId: String?) -> Unit,
    onMarkRead: suspend () -> Unit,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var actionError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(Unit) {
        runCatching { onMarkRead() }
    }

    fun launchAction(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            actionError = null
            runCatching { block() }
                .onFailure { actionError = it.message ?: it.javaClass.simpleName }
            busy = false
        }
    }

    ReadingSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .imePadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    HugeIcons.UserGroup,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    stringResource(R.string.subagent_team_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f).padding(start = 10.dp),
                )
                IconButton(onClick = onDismiss) {
                    Icon(HugeIcons.Cancel01, contentDescription = stringResource(R.string.cancel))
                }
            }
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                listOf(
                    R.string.subagent_tab_members,
                    R.string.subagent_tab_messages,
                    R.string.subagent_tab_tasks,
                ).forEachIndexed { index, title ->
                    Tab(
                        selected = tab == index,
                        onClick = {
                            tab = index
                            actionError = null
                        },
                        text = { Text(stringResource(title)) },
                    )
                }
            }
            actionError?.let { error ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        stringResource(R.string.subagent_action_failed, error),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
            when (tab) {
                0 -> MemberList(
                    runs = runs,
                    busy = busy,
                    onInterrupt = { runId -> launchAction { onInterrupt(runId) } },
                    modifier = Modifier.weight(1f),
                )
                1 -> ChatPane(
                    messages = messages,
                    runs = runs,
                    busy = busy,
                    onSendTo = { text, target -> launchAction { onSendMessage(text, target) } },
                    modifier = Modifier.weight(1f),
                )
                else -> TaskBoard(
                    tasks = tasks,
                    runs = runs,
                    busy = busy,
                    onCreateTask = { subject, description, scopes ->
                        launchAction { onCreateTask(subject, description, scopes) }
                    },
                    onTaskAction = { view, action ->
                        launchAction { onTaskAction(view, action) }
                    },
                    onTaskEdit = { view, subject, description, scopes ->
                        launchAction { onTaskEdit(view, subject, description, scopes) }
                    },
                    onTaskDependencies = { view, blockedBy ->
                        launchAction { onTaskDependencies(view, blockedBy) }
                    },
                    onTaskReassign = { view, ownerRunId ->
                        launchAction { onTaskReassign(view, ownerRunId) }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun MemberList(
    runs: List<SubAgentRunEntity>,
    busy: Boolean,
    onInterrupt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (runs.isEmpty()) {
            item { EmptyState(stringResource(R.string.subagent_members_empty)) }
        }
        items(runs, key = { it.id }) { run ->
            MemberCard(run = run, busy = busy, onInterrupt = { onInterrupt(run.id) })
        }
    }
}

@Composable
private fun MemberCard(
    run: SubAgentRunEntity,
    busy: Boolean,
    onInterrupt: () -> Unit,
) {
    val settings = LocalSettings.current
    var expanded by rememberSaveable(run.id) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = "${run.displayName}，${run.status}"
        },
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(34.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            run.displayName.take(1).uppercase(Locale.getDefault()),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        run.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(
                            R.string.subagent_role_depth,
                            run.role?.takeIf { it.isNotBlank() } ?: run.agentType ?: run.name,
                            run.depth,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusChip(run.status)
            }
            run.modelId?.takeIf { it.isNotBlank() }?.let { rawModelId ->
                val modelLabel = settings.providers
                    .asSequence()
                    .flatMap { provider -> provider.models.asSequence() }
                    .firstOrNull { model -> model.id.toString() == rawModelId }
                    ?.let { model -> model.displayName.ifBlank { model.modelId } }
                    ?: rawModelId
                Text(
                    stringResource(R.string.subagent_model, modelLabel),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            run.startedAt?.let {
                Text(
                    stringResource(R.string.subagent_started, formatSubAgentTime(it)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            run.errorMessage?.takeIf { it.isNotBlank() }?.let {
                SelectionContainer {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            run.diagnostic?.takeIf { it.isNotBlank() }?.let {
                Text(
                    stringResource(R.string.subagent_diagnostic, it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            run.resultText?.takeIf { it.isNotBlank() }?.let { result ->
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                SelectionContainer {
                    Text(
                        result,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = if (expanded) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(
                        stringResource(
                            if (expanded) R.string.subagent_hide_result else R.string.subagent_show_result
                        )
                    )
                }
            }
            if (run.status in activeRunStatuses) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onInterrupt, enabled = !busy) {
                        Icon(HugeIcons.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.subagent_interrupt))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatPane(
    messages: List<SubAgentMessageEntity>,
    runs: List<SubAgentRunEntity>,
    busy: Boolean,
    onSendTo: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var draft by rememberSaveable { mutableStateOf("") }
    var selectedTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedTarget = selectedTargetId?.takeIf { id -> runs.any { it.id == id } }
    val runsById = remember(runs) { runs.associateBy { it.id } }
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (messages.isEmpty()) {
                item { EmptyState(stringResource(R.string.subagent_messages_empty)) }
            }
            items(messages, key = { it.id }) { message ->
                MessageBubble(message = message, runsById = runsById)
            }
        }
        HorizontalDivider()
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = selectedTarget == null,
                    onClick = { selectedTargetId = null },
                    label = {
                        Text(
                            stringResource(R.string.subagent_chat_all),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
                runs.forEach { run ->
                    FilterChip(
                        selected = selectedTarget == run.id,
                        onClick = { selectedTargetId = run.id },
                        label = {
                            Text(
                                run.displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.subagent_send_hint)) },
                    maxLines = 4,
                )
                FilledTonalIconButton(
                    onClick = {
                        val text = draft.trim()
                        if (text.isNotEmpty()) {
                            draft = ""
                            onSendTo(text, selectedTarget)
                        }
                    },
                    enabled = draft.isNotBlank() && !busy,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(HugeIcons.ArrowUp02, contentDescription = stringResource(R.string.subagent_send))
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(
    message: SubAgentMessageEntity,
    runsById: Map<String, SubAgentRunEntity>,
) {
    val isLead = message.senderRunId == SUB_AGENT_LEAD_RUN_ID
    val senderName = if (isLead) {
        stringResource(R.string.subagent_sender_lead)
    } else {
        runsById[message.senderRunId]?.displayName
            ?: runsById[message.senderRunId]?.name
            ?: message.senderRunId
    }
    val channelLabel = when (message.channel) {
        MessageChannel.BROADCAST -> stringResource(R.string.subagent_message_broadcast)
        MessageChannel.DIRECT -> stringResource(R.string.subagent_message_direct)
        MessageChannel.COMPLETION -> stringResource(R.string.subagent_message_completion)
        else -> message.channel
    }
    val targetName = message.targetRunId?.let { target ->
        when (target) {
            SUB_AGENT_LEAD_RUN_ID -> stringResource(R.string.subagent_sender_lead)
            else -> runsById[target]?.displayName ?: runsById[target]?.name ?: target
        }
    }
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (isLead) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth(0.86f),
            horizontalAlignment = if (isLead) Alignment.End else Alignment.Start,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    senderName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    channelLabel + targetName?.let { " · " + stringResource(R.string.subagent_target, it) }.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    formatSubAgentTime(message.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(3.dp))
            Surface(
                shape = RoundedCornerShape(
                    topStart = 14.dp,
                    topEnd = 14.dp,
                    bottomStart = if (isLead) 14.dp else 4.dp,
                    bottomEnd = if (isLead) 4.dp else 14.dp,
                ),
                color = if (isLead) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
            ) {
                SelectionContainer {
                    Text(
                        decodeSubAgentMessageContent(message.contentJson),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isLead) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskBoard(
    tasks: List<SubAgentTaskView>,
    runs: List<SubAgentRunEntity>,
    busy: Boolean,
    onCreateTask: (String, String, List<String>) -> Unit,
    onTaskAction: (SubAgentTaskView, String) -> Unit,
    onTaskEdit: (SubAgentTaskView, String, String, List<String>) -> Unit,
    onTaskDependencies: (SubAgentTaskView, List<String>) -> Unit,
    onTaskReassign: (SubAgentTaskView, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SubAgentTaskView?>(null) }
    var editingTask by remember { mutableStateOf<SubAgentTaskView?>(null) }
    var dependencyTask by remember { mutableStateOf<SubAgentTaskView?>(null) }
    var reassignTask by remember { mutableStateOf<SubAgentTaskView?>(null) }
    val runsById = remember(runs) { runs.associateBy { it.id } }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.subagent_tab_tasks) + " · " + tasks.size,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { showCreate = true }, enabled = !busy) {
                Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.subagent_new_task))
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (tasks.isEmpty()) {
                item { EmptyState(stringResource(R.string.subagent_tasks_empty)) }
            }
            items(tasks, key = { it.task.id }) { view ->
                val ownerName = view.task.ownerName
                    ?: view.task.ownerRunId?.let { id ->
                        if (id == SUB_AGENT_LEAD_RUN_ID) stringResource(R.string.subagent_sender_lead)
                        else runsById[id]?.displayName ?: id
                    }
                Surface(
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentDescription = "${view.task.subject}，${view.task.status}"
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 1.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                view.task.subject,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            StatusChip(view.task.status)
                        }
                        if (view.task.description.isNotBlank()) {
                            Text(view.task.description, style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(
                            stringResource(
                                R.string.subagent_task_owner,
                                ownerName ?: stringResource(R.string.subagent_task_owner_none),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (view.writeScopes.isNotEmpty()) {
                            Text(
                                stringResource(R.string.subagent_task_scopes_label, view.writeScopes.joinToString(", ")),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (view.blockedBy.isNotEmpty()) {
                            val names = view.blockedBy.map { id ->
                                tasks.firstOrNull { it.task.id == id }?.task?.subject ?: id
                            }
                            Text(
                                stringResource(R.string.subagent_task_dependencies, names.joinToString(", ")),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (view.task.status == TaskStatus.PENDING) {
                            Text(
                                stringResource(
                                    if (view.ready) R.string.subagent_task_ready else R.string.subagent_task_blocked
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (view.ready) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                        view.writeScopeWarnings.forEach { warning ->
                            Text(
                                stringResource(R.string.subagent_task_overlap, warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            when (view.task.status) {
                                TaskStatus.PENDING -> if (view.ready) {
                                    TextButton(
                                        onClick = { onTaskAction(view, "claim") },
                                        enabled = !busy,
                                    ) {
                                        Icon(HugeIcons.Tick01, null, Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text(stringResource(R.string.subagent_task_claim))
                                    }
                                }
                                TaskStatus.IN_PROGRESS -> {
                                    TextButton(
                                        onClick = { onTaskAction(view, "complete") },
                                        enabled = !busy,
                                    ) {
                                        Icon(HugeIcons.Tick01, null, Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text(stringResource(R.string.subagent_task_complete))
                                    }
                                    TextButton(
                                        onClick = { onTaskAction(view, "release") },
                                        enabled = !busy,
                                    ) {
                                        Text(stringResource(R.string.subagent_task_release))
                                    }
                                }
                                TaskStatus.COMPLETED -> TextButton(
                                    onClick = { onTaskAction(view, "reopen") },
                                    enabled = !busy,
                                ) {
                                    Text(stringResource(R.string.subagent_task_reopen))
                                }
                            }
                            TextButton(
                                onClick = { pendingDelete = view },
                                enabled = !busy,
                            ) {
                                Icon(
                                    HugeIcons.Delete01,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.size(4.dp))
                                Text(
                                    stringResource(R.string.subagent_task_delete),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            TextButton(
                                onClick = { editingTask = view },
                                enabled = !busy,
                            ) {
                                Text(stringResource(R.string.subagent_task_edit))
                            }
                            TextButton(
                                onClick = { dependencyTask = view },
                                enabled = !busy,
                            ) {
                                Text(stringResource(R.string.subagent_task_dependencies_action))
                            }
                            TextButton(
                                onClick = { reassignTask = view },
                                enabled = !busy,
                            ) {
                                Text(stringResource(R.string.subagent_task_reassign))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        CreateTaskDialog(
            onDismiss = { showCreate = false },
            onConfirm = { subject, description, scopes ->
                showCreate = false
                onCreateTask(subject, description, scopes)
            },
        )
    }
    pendingDelete?.let { view ->
        ReadingDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.subagent_task_delete_title)) },
            text = { Text(stringResource(R.string.subagent_task_delete_confirm, view.task.subject)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onTaskAction(view, "delete")
                    },
                ) {
                    Text(stringResource(R.string.subagent_task_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    editingTask?.let { view ->
        EditTaskDialog(
            view = view,
            onDismiss = { editingTask = null },
            onConfirm = { subject, description, scopes ->
                editingTask = null
                onTaskEdit(view, subject, description, scopes)
            },
        )
    }
    dependencyTask?.let { view ->
        TaskDependenciesDialog(
            view = view,
            tasks = tasks,
            onDismiss = { dependencyTask = null },
            onConfirm = { blockedBy ->
                dependencyTask = null
                onTaskDependencies(view, blockedBy)
            },
        )
    }
    reassignTask?.let { view ->
        TaskReassignDialog(
            view = view,
            runs = runs,
            onDismiss = { reassignTask = null },
            onConfirm = { ownerRunId ->
                reassignTask = null
                onTaskReassign(view, ownerRunId)
            },
        )
    }
}

@Composable
private fun EditTaskDialog(
    view: SubAgentTaskView,
    onDismiss: () -> Unit,
    onConfirm: (String, String, List<String>) -> Unit,
) {
    var subject by rememberSaveable(view.task.id) { mutableStateOf(view.task.subject) }
    var description by rememberSaveable(view.task.id) { mutableStateOf(view.task.description) }
    var scopes by rememberSaveable(view.task.id) {
        mutableStateOf(view.writeScopes.joinToString(", "))
    }
    ReadingDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.subagent_task_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = subject,
                    onValueChange = { subject = it },
                    label = { Text(stringResource(R.string.subagent_task_subject)) },
                    isError = subject.isBlank() || subject.trim().length > 200,
                    supportingText = if (subject.isBlank() || subject.trim().length > 200) {
                        { Text(stringResource(R.string.subagent_task_subject_invalid)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.subagent_task_description)) },
                    isError = description.isBlank() || description.trim().length > 16_384,
                    supportingText = if (description.isBlank() || description.trim().length > 16_384) {
                        { Text(stringResource(R.string.subagent_task_description_invalid)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 6,
                )
                OutlinedTextField(
                    value = scopes,
                    onValueChange = { scopes = it },
                    label = { Text(stringResource(R.string.subagent_task_scopes)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        subject.trim(),
                        description.trim(),
                        scopes.split(',', '，', '\n').map { it.trim() }.filter { it.isNotEmpty() },
                    )
                },
                enabled = subject.isNotBlank() && subject.trim().length <= 200 &&
                    description.isNotBlank() && description.trim().length <= 16_384,
            ) {
                Text(stringResource(R.string.chat_page_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun TaskDependenciesDialog(
    view: SubAgentTaskView,
    tasks: List<SubAgentTaskView>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    val candidates = remember(view.task.id, tasks) {
        tasks.filter { it.task.id != view.task.id && it.task.status != TaskStatus.DELETED }
    }
    val selected = remember(view.task.id) {
        mutableStateListOf<String>().apply {
            addAll(view.blockedBy.filter { id -> candidates.any { it.task.id == id } })
        }
    }
    ReadingDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.subagent_task_dependencies_title)) },
        text = {
            if (candidates.isEmpty()) {
                Text(stringResource(R.string.subagent_task_dependencies_empty))
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    items(candidates, key = { it.task.id }) { candidate ->
                        val checked = candidate.task.id in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (checked) {
                                        selected.remove(candidate.task.id)
                                    } else {
                                        selected.add(candidate.task.id)
                                    }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { next ->
                                    if (next) {
                                        if (candidate.task.id !in selected) selected.add(candidate.task.id)
                                    } else {
                                        selected.remove(candidate.task.id)
                                    }
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    candidate.task.subject,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    statusText(candidate.task.status),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected.toList()) }) {
                Text(stringResource(R.string.chat_page_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun TaskReassignDialog(
    view: SubAgentTaskView,
    runs: List<SubAgentRunEntity>,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    val leadLabel = stringResource(R.string.subagent_sender_lead)
    val unownedLabel = stringResource(R.string.subagent_task_owner_none)
    val options = remember(view.task.id, runs, leadLabel, unownedLabel) {
        buildList {
            add("" to unownedLabel)
            add(SUB_AGENT_LEAD_RUN_ID to leadLabel)
            runs.forEach { run -> add(run.id to run.displayName) }
            val current = view.task.ownerRunId
            if (current != null && none { it.first == current }) {
                add(current to (view.task.ownerName ?: current))
            }
        }
    }
    var selected by rememberSaveable(view.task.id) {
        mutableStateOf(view.task.ownerRunId ?: "")
    }
    ReadingDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.subagent_task_reassign_title)) },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(options, key = { it.first }) { (id, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = id }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(
                            selected = selected == id,
                            onClick = { selected = id },
                        )
                        Text(
                            text = label,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }) {
                Text(stringResource(R.string.chat_page_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun CreateTaskDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, List<String>) -> Unit,
) {
    var subject by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var scopes by rememberSaveable { mutableStateOf("") }
    ReadingDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.subagent_new_task)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = subject,
                    onValueChange = { subject = it },
                    label = { Text(stringResource(R.string.subagent_task_subject)) },
                    isError = subject.isBlank() || subject.trim().length > 200,
                    supportingText = if (subject.isBlank() || subject.trim().length > 200) {
                        { Text(stringResource(R.string.subagent_task_subject_invalid)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.subagent_task_description)) },
                    isError = description.isBlank() || description.trim().length > 16_384,
                    supportingText = if (description.isBlank() || description.trim().length > 16_384) {
                        { Text(stringResource(R.string.subagent_task_description_invalid)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 4,
                )
                OutlinedTextField(
                    value = scopes,
                    onValueChange = { scopes = it },
                    label = { Text(stringResource(R.string.subagent_task_scopes)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmedSubject = subject.trim()
                    if (trimmedSubject.isNotEmpty()) {
                        onConfirm(
                            trimmedSubject,
                            description.trim(),
                            scopes.split(',', '，', '\n').map { it.trim() }.filter { it.isNotEmpty() },
                        )
                    }
                },
                enabled = subject.isNotBlank() && subject.trim().length <= 200 &&
                    description.isNotBlank() && description.trim().length <= 16_384,
            ) {
                Text(stringResource(R.string.subagent_task_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun StatusChip(status: String) {
    AssistChip(onClick = {}, label = { Text(statusText(status)) })
}

@Composable
private fun statusText(status: String): String = when (status) {
    RunStatus.QUEUED -> stringResource(R.string.subagent_status_queued)
    RunStatus.PROVISIONING -> stringResource(R.string.subagent_status_provisioning)
    RunStatus.RUNNING -> stringResource(R.string.subagent_status_running)
    RunStatus.WAITING -> stringResource(R.string.subagent_status_waiting)
    RunStatus.COMPLETED -> stringResource(R.string.subagent_status_completed)
    RunStatus.FAILED -> stringResource(R.string.subagent_status_failed)
    RunStatus.CANCELLED -> stringResource(R.string.subagent_status_cancelled)
    RunStatus.TIMED_OUT -> stringResource(R.string.subagent_status_timed_out)
    RunStatus.INTERRUPTED -> stringResource(R.string.subagent_status_interrupted)
    TaskStatus.PENDING -> stringResource(R.string.subagent_status_pending)
    TaskStatus.IN_PROGRESS -> stringResource(R.string.subagent_status_in_progress)
    TaskStatus.DELETED -> stringResource(R.string.subagent_status_deleted)
    else -> status
}

@Composable
private fun EmptyState(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Text(
            text,
            modifier = Modifier.padding(20.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private fun formatSubAgentTime(timestamp: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
