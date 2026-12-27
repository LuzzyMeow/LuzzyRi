package me.rerere.rikkahub.ui.pages.share.handler

import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import me.rerere.rikkahub.ui.components.ui.ReadingSheet
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.files.ChatDraft
import me.rerere.rikkahub.data.files.ChatFileCopy
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.chatDraftAttachmentFrom
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.message.tools.fileEditIconFor
import me.rerere.rikkahub.ui.components.message.tools.formatFileSize
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.StudioSectionHeading
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.group.GroupChatConversationLauncher
import me.rerere.rikkahub.ui.pages.group.shouldPickOpeningBeforeShare
import me.rerere.rikkahub.utils.navigateToChatPage
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.toast.ToastType
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

private data class StagedShareFile(
    val copy: ChatFileCopy,
    val sizeBytes: Long,
)

@Composable
fun ShareHandlerPage(text: String, files: List<String>) {
    val vm: ShareHandlerVM = koinViewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val selectedAssistantId by vm.selectedAssistantId.collectAsStateWithLifecycle()
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val navController = LocalNavController.current
    val filesManager: FilesManager = koinInject()
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val appScope: AppScope = koinInject()

    val stagedByUri = remember { mutableStateMapOf<String, StagedShareFile>() }
    val failedByUri = remember { mutableStateMapOf<String, String>() }
    val activeImportJobs = remember { mutableMapOf<String, Job>() }
    var activeImportCount by remember { mutableStateOf(0) }
    var retryGeneration by remember { mutableStateOf(0) }
    var committing by remember { mutableStateOf(false) }
    var groupNewChatTarget by remember { mutableStateOf<Assistant?>(null) }
    val committedUrls = remember { mutableSetOf<String>() }
    var committedText by remember { mutableStateOf("") }
    val latestFiles by rememberUpdatedState(files)
    val latestText by rememberUpdatedState(text)
    val disposed = remember { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        onDispose {
            disposed.set(true)
            val urls = stagedByUri.values
                .map { it.copy.uri }
                .filterNot { it.toString() in committedUrls }
            if (urls.isNotEmpty()) {
                appScope.launch(Dispatchers.IO) {
                    filesManager.deleteChatFiles(urls)
                }
            }
        }
    }

    // 每个文件独立导入：多次分享合并进同一页面时不会取消已开始的复制，
    // 失败项可单独重试，成功项保留顺序且不会重复复制。
    LaunchedEffect(files, retryGeneration) {
        val pending = files.filter { raw ->
            raw !in stagedByUri && raw !in activeImportJobs
        }
        pending.forEach { raw ->
            val job = scope.launch(start = CoroutineStart.LAZY) {
                failedByUri.remove(raw)
                activeImportCount += 1
                val copiedUris = mutableListOf<Uri>()
                try {
                    val staged = withContext(Dispatchers.IO) {
                        val copy = filesManager.createChatFileCopy(raw.toUri())
                        copy?.let { copied ->
                            copiedUris += copied.uri
                            val size = copied.uri.path
                                ?.let { path -> runCatching { File(path).length() }.getOrNull() }
                                ?: 0L
                            StagedShareFile(copied, size)
                        }
                    }
                    if (disposed.get()) {
                        copiedUris
                            .filterNot { it.toString() in committedUrls }
                            .forEach { uri ->
                                appScope.launch(Dispatchers.IO) {
                                    filesManager.deleteChatFiles(listOf(uri))
                                }
                            }
                        return@launch
                    }
                    if (staged != null) {
                        stagedByUri[raw] = staged
                        failedByUri.remove(raw)
                    } else {
                        val name = withContext(Dispatchers.IO) {
                            runCatching { filesManager.getFileNameFromUri(raw.toUri()) }.getOrNull()
                                ?: raw.toUri().lastPathSegment
                                ?: raw
                        }
                        failedByUri[raw] = name
                    }
                } catch (e: CancellationException) {
                    if (disposed.get()) {
                        copiedUris.forEach { uri ->
                            appScope.launch(Dispatchers.IO) {
                                filesManager.deleteChatFiles(listOf(uri))
                            }
                        }
                    }
                    throw e
                } catch (e: Exception) {
                    failedByUri[raw] = runCatching { raw.toUri().lastPathSegment }.getOrNull() ?: raw
                } finally {
                    activeImportCount -= 1
                    activeImportJobs.remove(raw)
                }
            }
            activeImportJobs[raw] = job
            job.start()
        }
    }

    val stagedFiles = files.mapNotNull { stagedByUri[it] }
    val failedNames = files.mapNotNull { failedByUri[it] }
    val hasUnresolvedFiles = files.any { it !in stagedByUri && it !in failedByUri }
    val importing = activeImportCount > 0 || hasUnresolvedFiles
    // 页面收到新分享时，上一次已提交的附件和文本仍会留在本次分享的累计列表中；
    // 只把尚未提交的新增部分算作可提交内容，避免重复挂载或空提交。
    val uncommittedStagedFiles = stagedFiles.filterNot { it.copy.uri.toString() in committedUrls }
    val pendingShareText = if (committedText.isNotEmpty() && text.startsWith(committedText)) {
        text.removePrefix(committedText).removePrefix("\n")
    } else {
        text
    }
    val canCommit = !importing && !committing &&
        (pendingShareText.isNotBlank() || uncommittedStagedFiles.isNotEmpty())

    fun commitShare(assistantId: Uuid, conversationId: Uuid?) {
        if (!canCommit) return
        val filesSnapshot = files.toList()
        val textSnapshot = text
        val textForCommit = pendingShareText
        val filesToCommit = uncommittedStagedFiles
        committing = true
        scope.launch {
            try {
                val result = vm.commitShare(
                    assistantId = assistantId,
                    conversationId = conversationId,
                    text = textForCommit,
                    attachments = filesToCommit.map { staged ->
                        chatDraftAttachmentFrom(
                            url = staged.copy.uri.toString(),
                            fileName = staged.copy.fileName,
                            mimeType = staged.copy.mimeType,
                            sourceKey = staged.copy.sourceUri.toString(),
                        )
                    },
                )
                val keptUrls = result.append.draft.attachments.mapTo(mutableSetOf()) { it.url }
                committedUrls += filesToCommit.map { it.copy.uri.toString() }
                committedText = text
                val orphanUrls = result.append.duplicateAttachments
                    .map { it.url }
                    .filterNot { it in keptUrls }
                    .distinct()
                if (orphanUrls.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        filesManager.deleteChatFiles(orphanUrls.map { it.toUri() })
                    }
                    toaster.show(
                        context.getString(R.string.share_handler_duplicates_skipped, orphanUrls.size),
                        type = ToastType.Info,
                    )
                }
                if (latestFiles.toList() != filesSnapshot || latestText != textSnapshot) {
                    committing = false
                    toaster.show(
                        context.getString(R.string.share_handler_new_share_pending),
                        type = ToastType.Info,
                    )
                    return@launch
                }
                navigateToChatPage(
                    navigator = navController,
                    chatId = result.conversationId,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                committing = false
                toaster.show(
                    context.getString(R.string.share_handler_commit_failed),
                    type = ToastType.Error,
                )
            }
        }
    }

    val assistants = settings.assistants
    val pendingNewDraft = selectedAssistantId
        ?.let(vm::pendingNewConversationId)
        ?.let(vm::readDraft)

    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var pickingRole by remember { mutableStateOf(false) }
    val selectedRole = assistants.firstOrNull { it.id == selectedAssistantId }
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            ReadingHeader(
                scrollBehavior = scroll,
                navigationIcon = { BackButton() },
                title = {
                    Text(stringResource(R.string.share_handler_page_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (text.isNotBlank()) {
                item("preview") {
                    var expanded by remember(text) { mutableStateOf(false) }
                    var clipped by remember(text) { mutableStateOf(false) }
                    Text(
                        text = text,
                        maxLines = if (expanded) Int.MAX_VALUE else 6,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge,
                        onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow },
                    )
                    if (clipped || expanded) {
                        TextButton(onClick = { expanded = !expanded }) {
                            Text(stringResource(if (expanded) R.string.code_block_collapse else R.string.code_block_expand))
                        }
                    }
                    HorizontalDivider(Modifier.padding(top = 16.dp))
                }
            }

            if (importing) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = stringResource(R.string.share_handler_importing),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            if (committing) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = stringResource(R.string.share_handler_committing),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            if (failedNames.isNotEmpty()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.share_handler_import_failed),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = stringResource(R.string.share_handler_import_failed_reason),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            failedNames.forEach { name ->
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                onClick = {
                                    failedByUri.clear()
                                    retryGeneration += 1
                                },
                                enabled = !importing && !committing,
                            ) {
                                Text(stringResource(R.string.share_handler_retry))
                            }
                        }
                    }
                }
            }

            if (stagedFiles.isNotEmpty()) {
                item {
                    StudioSectionHeading(stringResource(R.string.share_handler_files_count, stagedFiles.size))
                }
                items(stagedFiles, key = { it.copy.uri.toString() }) { file ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Icon(
                            imageVector = fileEditIconFor(file.copy.fileName),
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(file.copy.fileName, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "${shareFileTypeLabel(file.copy)} · ${formatFileSize(file.sizeBytes)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
            item("role") {
                StudioSectionHeading(
                    stringResource(R.string.share_handler_choose_assistant),
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
                if (assistants.isEmpty()) {
                    Text(
                        stringResource(R.string.share_handler_no_assistants),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (selectedRole != null) {
                    Surface(
                        onClick = { pickingRole = true },
                        enabled = !committing,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ShareRoleLabel(selectedRole, Modifier.weight(1f))
                            Icon(HugeIcons.ArrowDown01, stringResource(R.string.share_handler_choose_assistant))
                        }
                    }
                }
            }
            if (selectedRole != null) {
                item("target") {
                    StudioSectionHeading(
                        stringResource(R.string.share_handler_choose_conversation),
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    Text(
                        text = stringResource(R.string.share_handler_target_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }

                item(key = "new_conversation") {
                    ShareTargetCard(
                        title = stringResource(R.string.share_handler_new_conversation),
                        subtitle = draftSummaryText(pendingNewDraft)
                            ?: stringResource(R.string.share_handler_new_conversation_hint),
                        enabled = canCommit,
                        onClick = {
                            selectedAssistantId?.let { assistantId ->
                                val target = assistants.firstOrNull { it.id == assistantId }
                                if (target != null && shouldPickOpeningBeforeShare(target, settings)) {
                                    groupNewChatTarget = target
                                } else {
                                    commitShare(assistantId, conversationId = null)
                                }
                            }
                        },
                    )
                }

                items(conversations.filter { it.assistantId == selectedAssistantId }, key = { it.id.toString() }) { conversation ->
                    val existingDraft = remember(conversation.id) { vm.readDraft(conversation.id) }
                    ShareTargetCard(
                        title = conversation.title.ifBlank {
                            stringResource(R.string.favorite_page_untitled_conversation)
                        },
                        subtitle = draftSummaryText(existingDraft)
                            ?: stringResource(R.string.share_handler_append_to_conversation),
                        enabled = canCommit,
                        onClick = {
                            selectedAssistantId?.let { assistantId ->
                                commitShare(assistantId, conversation.id)
                            }
                        },
                    )
                }
            }
        }
    }

    if (pickingRole) {
        ReadingSheet(onDismissRequest = { pickingRole = false }) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            ) {
                item { StudioSectionHeading(stringResource(R.string.share_handler_choose_assistant)) }
                items(assistants, key = { it.id.toString() }) { role ->
                    val selected = role.id == selectedAssistantId
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                enabled = !committing,
                                onClick = {
                                    vm.selectAssistant(role.id)
                                    pickingRole = false
                                },
                            )
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ShareRoleLabel(role, Modifier.weight(1f))
                        RadioButton(selected = selected, onClick = null)
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    GroupChatConversationLauncher(
        group = groupNewChatTarget,
        settings = settings,
        visible = groupNewChatTarget != null,
        onDismiss = { groupNewChatTarget = null },
        onCreated = { conversationId ->
            val target = groupNewChatTarget
            groupNewChatTarget = null
            if (target != null) {
                commitShare(target.id, conversationId)
            }
        },
    )
}

@Composable
private fun ShareRoleLabel(role: Assistant, modifier: Modifier) {
    val label = role.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UIAvatar(name = label, value = role.avatar, modifier = Modifier.size(36.dp))
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun ShareTargetCard(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    HugeIcons.ArrowRight01,
                    stringResource(R.string.share_handler_target_action),
                    tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun draftSummaryText(draft: ChatDraft?): String? {
    if (draft == null || draft.isEmpty) return null
    return when {
        draft.attachments.isEmpty() -> stringResource(R.string.share_handler_draft_text_only)
        draft.text.isBlank() -> stringResource(
            R.string.share_handler_draft_files,
            draft.attachments.size,
        )

        else -> stringResource(
            R.string.share_handler_draft_files_and_text,
            draft.attachments.size,
        )
    }
}

private fun shareFileTypeLabel(copy: ChatFileCopy): String {
    val extension = copy.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (extension.isNotEmpty()) return extension.uppercase(Locale.ROOT)
    return copy.mimeType.substringAfter('/').substringBefore(';').uppercase(Locale.ROOT)
        .takeIf { it.isNotBlank() && it != "OCTET-STREAM" }
        ?: "FILE"
}
