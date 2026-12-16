package me.rerere.rikkahub.ui.pages.note

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Attachment01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Eye
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.FolderOpen
import me.rerere.hugeicons.stroke.Link01
import me.rerere.hugeicons.stroke.Note01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.dao.NoteBacklinkRow
import me.rerere.rikkahub.data.db.dao.NoteOutgoingLinkRow
import me.rerere.rikkahub.data.db.entity.NoteAttachmentEntity
import me.rerere.rikkahub.data.db.entity.NoteEntity
import me.rerere.rikkahub.data.db.entity.NoteFolderEntity
import me.rerere.rikkahub.data.notes.NoteMarkdownParser
import me.rerere.rikkahub.data.repository.NoteRepository
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.knowledge.MarkdownEditHistory
import me.rerere.rikkahub.ui.pages.knowledge.MarkdownToolbar
import me.rerere.rikkahub.ui.pages.knowledge.applyMarkdownAction
import me.rerere.rikkahub.ui.pages.knowledge.applyMarkdownHeadingLevel
import me.rerere.rikkahub.ui.pages.knowledge.markdownHeadingLevelAt
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.compose.koinInject
import java.util.Locale

private data class NoteEditorSnapshot(
    val title: String,
    val markdown: String,
    val tags: String,
    val folderId: String?,
)

private data class PickedFileMeta(
    val name: String,
    val mime: String?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteEditorPage(
    noteId: String? = null,
    folderId: String? = null,
    initialTitle: String? = null,
) {
    val repository: NoteRepository = koinInject()
    val navController = LocalNavController.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val focusRequester = remember { FocusRequester() }
    val bodyState = remember(noteId) { TextFieldState() }
    val history = remember(noteId) { MarkdownEditHistory() }
    val undoExpectations = remember(noteId) { ArrayDeque<String>() }

    var currentNoteId by rememberSaveable(noteId) { mutableStateOf(noteId) }
    var title by rememberSaveable(noteId, initialTitle) { mutableStateOf(initialTitle.orEmpty()) }
    var tagInput by rememberSaveable(noteId) { mutableStateOf("") }
    var selectedFolderId by rememberSaveable(noteId) { mutableStateOf(folderId) }
    var loaded by remember(noteId) { mutableStateOf(noteId == null) }
    var snapshot by remember(noteId) {
        mutableStateOf(NoteEditorSnapshot(initialTitle.orEmpty(), "", "", folderId))
    }
    var previewMode by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var showMetaSheet by remember { mutableStateOf(false) }
    var canUndo by remember(noteId) { mutableStateOf(false) }
    var canRedo by remember(noteId) { mutableStateOf(false) }

    val folders by repository.observeFolders()
        .collectAsStateWithLifecycle(initialValue = emptyList<NoteFolderEntity>())
    val folderName = selectedFolderId?.let { id -> folders.firstOrNull { it.id == id }?.name }

    val attachmentsFlow: Flow<List<NoteAttachmentEntity>> = remember(currentNoteId) {
        currentNoteId?.let(repository::observeAttachments)
            ?: flowOf<List<NoteAttachmentEntity>>(emptyList())
    }
    val attachments by attachmentsFlow
        .collectAsStateWithLifecycle(initialValue = emptyList<NoteAttachmentEntity>())
    val backlinksFlow: Flow<List<NoteBacklinkRow>> = remember(currentNoteId, title) {
        currentNoteId?.let { id -> repository.observeBacklinks(id, title.trim()) }
            ?: flowOf<List<NoteBacklinkRow>>(emptyList())
    }
    val backlinks by backlinksFlow
        .collectAsStateWithLifecycle(initialValue = emptyList<NoteBacklinkRow>())
    val outgoingFlow: Flow<List<NoteOutgoingLinkRow>> = remember(currentNoteId) {
        currentNoteId?.let(repository::observeOutgoingLinks)
            ?: flowOf<List<NoteOutgoingLinkRow>>(emptyList())
    }
    val outgoing by outgoingFlow
        .collectAsStateWithLifecycle(initialValue = emptyList<NoteOutgoingLinkRow>())

    LaunchedEffect(noteId) {
        val id = noteId ?: return@LaunchedEffect
        val note = repository.getNote(id)
        if (note == null) {
            currentNoteId = null
            loaded = true
            return@LaunchedEffect
        }
        val storedTags = repository.getStoredTags(id)
        val parsedTags = NoteMarkdownParser.extractTags(note.markdown, emptyList()).toSet()
        val explicitTags = storedTags.filterNot { it in parsedTags }.joinToString(", ")
        title = note.title
        tagInput = explicitTags
        selectedFolderId = note.folderId
        bodyState.setTextAndPlaceCursorAtEnd(note.markdown)
        snapshot = NoteEditorSnapshot(note.title, note.markdown, explicitTags.trim(), note.folderId)
        loaded = true
    }

    LaunchedEffect(loaded, bodyState) {
        if (!loaded) return@LaunchedEffect
        var baseline = bodyState.text.toString()
        history.clear()
        canUndo = false
        canRedo = false
        snapshotFlow { bodyState.text.toString() }.collect { text ->
            if (text == baseline) return@collect
            if (undoExpectations.firstOrNull() == text) {
                undoExpectations.removeFirst()
                baseline = text
                return@collect
            }
            undoExpectations.clear()
            history.record(baseline)
            baseline = text
            canUndo = history.canUndo
            canRedo = history.canRedo
        }
    }

    val body = bodyState.text.toString()
    val currentSnapshot = NoteEditorSnapshot(title.trim(), body, tagInput.trim(), selectedFolderId)
    val dirty = loaded && snapshot != currentSnapshot
    val headingLevel = markdownHeadingLevelAt(body, bodyState.selection.start)
    val untitledText = stringResource(R.string.note_untitled)
    val savedText = stringResource(R.string.note_saved)
    val previewMarkdown = remember(body, attachments) {
        val byId = attachments.associateBy { it.id }
        Regex("""luzzi-note://attachment/([A-Za-z0-9-]+)""").replace(body) { match ->
            val attachment = byId[match.groupValues[1]] ?: return@replace match.value
            val file = repository.resolveAttachmentFile(attachment) ?: return@replace match.value
            Uri.fromFile(file).toString()
        }
    }

    fun save(closeAfter: Boolean = false) {
        if (saving || !loaded) return
        if (body.length > NoteEntity.MAX_MARKDOWN_LENGTH) {
            scope.launch {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.note_too_long, NoteEntity.MAX_MARKDOWN_LENGTH)
                )
            }
            return
        }
        val normalizedTitle = title.trim().ifBlank { untitledText }
        val explicitTags = NoteMarkdownParser.parseTagInput(tagInput)
        val normalizedTags = explicitTags.joinToString(", ")
        saving = true
        scope.launch {
            runCatching {
                repository.saveNote(
                    noteId = currentNoteId,
                    folderId = selectedFolderId,
                    title = normalizedTitle,
                    markdown = body,
                    explicitTags = explicitTags,
                )
            }.onSuccess { savedId ->
                currentNoteId = savedId
                title = normalizedTitle
                tagInput = normalizedTags
                snapshot = NoteEditorSnapshot(normalizedTitle, body, normalizedTags, selectedFolderId)
                if (closeAfter) {
                    navController.popBackStack()
                } else {
                    snackbarHostState.showSnackbar(savedText)
                }
            }.onFailure { error ->
                snackbarHostState.showSnackbar(
                    context.getString(R.string.note_save_failed, error.message.orEmpty())
                )
            }
            saving = false
        }
    }

    fun handleBack() {
        if (dirty) {
            confirmDiscard = true
        } else {
            navController.popBackStack()
        }
    }

    BackHandler(enabled = dirty) { confirmDiscard = true }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (currentNoteId == null) R.string.note_new else R.string.note_edit
                        )
                    )
                },
                navigationIcon = {
                    FilledTonalIconButton(
                        onClick = { handleBack() },
                        shapes = IconButtonDefaults.shapes(),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        Icon(
                            imageVector = HugeIcons.ArrowLeft01,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { previewMode = !previewMode }) {
                        Icon(
                            imageVector = if (previewMode) HugeIcons.Edit01 else HugeIcons.Eye,
                            contentDescription = stringResource(R.string.note_preview_toggle),
                        )
                    }
                    IconButton(onClick = { showMetaSheet = true }) {
                        Icon(
                            imageVector = HugeIcons.Link01,
                            contentDescription = stringResource(R.string.note_links_and_attachments),
                        )
                    }
                    TextButton(
                        enabled = loaded && !saving && (dirty || currentNoteId == null),
                        onClick = { save() },
                    ) {
                        Text(stringResource(R.string.note_save))
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.note_title_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = tagInput,
                    onValueChange = { tagInput = it },
                    label = { Text(stringResource(R.string.note_tags_label)) },
                    placeholder = { Text(stringResource(R.string.note_tags_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = { showFolderPicker = true },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = HugeIcons.FolderOpen,
                            contentDescription = stringResource(R.string.note_folder_choose),
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = folderName ?: stringResource(R.string.note_uncategorized),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Text(
                text = stringResource(R.string.note_tags_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )

            if (previewMode) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    if (body.isBlank()) {
                        Text(
                            text = stringResource(R.string.note_preview_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        MarkdownBlock(content = previewMarkdown, modifier = Modifier.fillMaxWidth())
                    }
                }
            } else {
                NoteMarkdownEditArea(
                    state = bodyState,
                    focusRequester = focusRequester,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                )
                MarkdownToolbar(
                    canUndo = canUndo,
                    canRedo = canRedo,
                    headingLevel = headingLevel,
                    onAction = { action ->
                        applyMarkdownAction(bodyState, action)
                        focusRequester.requestFocus()
                    },
                    onHeadingLevel = { level ->
                        applyMarkdownHeadingLevel(bodyState, level)
                        focusRequester.requestFocus()
                    },
                    onUndo = {
                        history.undo(bodyState.text.toString())?.let { previous ->
                            undoExpectations.addLast(previous)
                            bodyState.setTextAndPlaceCursorAtEnd(previous)
                            canUndo = history.canUndo
                            canRedo = history.canRedo
                            focusRequester.requestFocus()
                        }
                    },
                    onRedo = {
                        history.redo(bodyState.text.toString())?.let { next ->
                            undoExpectations.addLast(next)
                            bodyState.setTextAndPlaceCursorAtEnd(next)
                            canUndo = history.canUndo
                            canRedo = history.canRedo
                            focusRequester.requestFocus()
                        }
                    },
                )
            }
        }
    }

    if (showFolderPicker) {
        NoteFolderPickerDialog(
            folders = folders,
            selectedFolderId = selectedFolderId,
            onDismiss = { showFolderPicker = false },
            onSelect = { id ->
                selectedFolderId = id
                showFolderPicker = false
            },
        )
    }

    if (showMetaSheet) {
        NoteMetaSheet(
            noteId = currentNoteId,
            attachments = attachments,
            backlinks = backlinks,
            outgoing = outgoing,
            repository = repository,
            onDismiss = { showMetaSheet = false },
            onInsertReference = { attachment ->
                appendAttachmentReference(bodyState, attachment)
                previewMode = false
            },
            onOpenNote = { id ->
                showMetaSheet = false
                navController.navigate(Screen.NoteEditor(noteId = id))
            },
            onCreateLinkedNote = { linkedTitle ->
                showMetaSheet = false
                navController.navigate(Screen.NoteEditor(initialTitle = linkedTitle))
            },
        )
    }

    RikkaConfirmDialog(
        show = confirmDiscard,
        title = stringResource(R.string.note_discard_title),
        confirmText = stringResource(R.string.note_discard_confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            confirmDiscard = false
            navController.popBackStack()
        },
        onDismiss = { confirmDiscard = false },
    ) {
        Text(stringResource(R.string.note_discard_title))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteMetaSheet(
    noteId: String?,
    attachments: List<NoteAttachmentEntity>,
    backlinks: List<NoteBacklinkRow>,
    outgoing: List<NoteOutgoingLinkRow>,
    repository: NoteRepository,
    onDismiss: () -> Unit,
    onInsertReference: (NoteAttachmentEntity) -> Unit,
    onOpenNote: (String) -> Unit,
    onCreateLinkedNote: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val unresolvedLabel = stringResource(R.string.note_link_unresolved)

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val targetNoteId = noteId
        if (targetNoteId != null && uris.isNotEmpty()) {
            scope.launch {
                busy = true
                error = null
                uris.forEach { uri ->
                    val meta = context.readPickedFileMeta(uri)
                    val input = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
                    if (input == null) {
                        error = context.getString(R.string.note_attachment_open_failed, meta.name)
                        return@forEach
                    }
                    runCatching {
                        repository.importAttachment(targetNoteId, meta.name, meta.mime, input)
                    }.onSuccess { attachment ->
                        onInsertReference(attachment)
                    }.onFailure { error = it.message }
                }
                busy = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 700.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.note_attachments_title),
                style = MaterialTheme.typography.titleMedium,
            )
            if (noteId == null) {
                Text(
                    text = stringResource(R.string.note_attachment_save_first),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Button(
                    enabled = !busy,
                    onClick = { picker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(HugeIcons.Attachment01, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.note_attachment_add))
                }
            }
            if (attachments.isEmpty()) {
                Text(
                    text = stringResource(R.string.note_attachment_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                attachments.forEach { attachment ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = HugeIcons.Attachment01,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = attachment.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = formatNoteFileSize(attachment.sizeBytes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = {
                                openAttachment(context, repository, attachment)
                            }) {
                                Text(stringResource(R.string.note_attachment_open))
                            }
                            IconButton(onClick = {
                                scope.launch { repository.deleteAttachment(attachment.id) }
                            }) {
                                Icon(
                                    imageVector = HugeIcons.Delete01,
                                    contentDescription = stringResource(R.string.note_attachment_remove),
                                )
                            }
                        }
                    }
                }
            }
            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            HorizontalDivider()
            Text(
                text = stringResource(R.string.note_backlinks_title),
                style = MaterialTheme.typography.titleMedium,
            )
            if (backlinks.isEmpty()) {
                Text(
                    text = stringResource(R.string.note_backlinks_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                backlinks.forEach { link ->
                    NoteLinkRow(
                        label = buildString {
                            append(link.sourceTitle)
                            link.targetHeading?.let { append(" · $it") }
                        },
                        resolved = true,
                        onClick = { onOpenNote(link.sourceId) },
                    )
                }
            }

            Text(
                text = stringResource(R.string.note_outgoing_links_title),
                style = MaterialTheme.typography.titleMedium,
            )
            if (outgoing.isEmpty()) {
                Text(
                    text = stringResource(R.string.note_outgoing_links_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                outgoing.forEach { link ->
                    val resolved = link.targetId != null && link.targetTrashed != true
                    NoteLinkRow(
                        label = buildString {
                            append(link.title)
                            link.targetHeading?.let { append(" #$it") }
                            if (!resolved) append(" · $unresolvedLabel")
                        },
                        resolved = resolved,
                        onClick = {
                            if (resolved) {
                                link.targetId?.let(onOpenNote)
                            } else if (link.title.isNotBlank()) {
                                onCreateLinkedNote(link.title)
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.width(1.dp))
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

@Composable
private fun NoteLinkRow(
    label: String,
    resolved: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (resolved) HugeIcons.Link01 else HugeIcons.Note01,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
                tint = if (resolved) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (resolved) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NoteFolderPickerDialog(
    folders: List<NoteFolderEntity>,
    selectedFolderId: String?,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.note_folder_choose)) },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                item {
                    FolderPickerRow(
                        label = stringResource(R.string.note_uncategorized),
                        selected = selectedFolderId == null,
                        onClick = { onSelect(null) },
                    )
                }
                items(folders, key = { it.id }) { folder ->
                    FolderPickerRow(
                        label = folder.name,
                        selected = selectedFolderId == folder.id,
                        onClick = { onSelect(folder.id) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun FolderPickerRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = HugeIcons.Folder01,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(label, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun NoteMarkdownEditArea(
    state: TextFieldState,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.large)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
            .padding(12.dp),
    ) {
        if (state.text.isEmpty()) {
            Text(
                text = stringResource(R.string.note_body_placeholder),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        BasicTextField(
            state = state,
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester),
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontFamily = JetbrainsMono,
            ),
            lineLimits = TextFieldLineLimits.MultiLine(),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        )
    }
}

private fun appendAttachmentReference(state: TextFieldState, attachment: NoteAttachmentEntity) {
    val escapedName = attachment.displayName.replace("]", "\\]")
    val isImage = attachment.mime?.startsWith("image/", ignoreCase = true) == true
    val reference = if (isImage) {
        "![$escapedName](${NoteRepository.attachmentUri(attachment.id)})"
    } else {
        "[$escapedName](${NoteRepository.attachmentUri(attachment.id)})"
    }
    val current = state.text.toString().trimEnd()
    val next = if (current.isEmpty()) reference else "$current\n\n$reference"
    state.setTextAndPlaceCursorAtEnd(next)
}

private fun Context.readPickedFileMeta(uri: Uri): PickedFileMeta {
    val fallbackName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "attachment"
    val queried = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
        }
    }.getOrNull()
    return PickedFileMeta(
        name = queried?.takeIf { it.isNotBlank() } ?: fallbackName,
        mime = contentResolver.getType(uri),
    )
}

private fun openAttachment(
    context: Context,
    repository: NoteRepository,
    attachment: NoteAttachmentEntity,
) {
    val file = repository.resolveAttachmentFile(attachment) ?: return
    val uri = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull() ?: return
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, attachment.mime ?: "*/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun formatNoteFileSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", safe / (1024.0 * 1024.0))
        safe >= 1024L -> String.format(Locale.ROOT, "%.1f KB", safe / 1024.0)
        else -> "$safe B"
    }
}
