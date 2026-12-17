package me.rerere.rikkahub.ui.pages.note

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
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
import me.rerere.hugeicons.stroke.History
import me.rerere.hugeicons.stroke.Link01
import me.rerere.hugeicons.stroke.ListTree
import me.rerere.hugeicons.stroke.Note01
import me.rerere.hugeicons.stroke.RestoreBin
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.dao.NoteBacklinkRow
import me.rerere.rikkahub.data.db.dao.NoteOutgoingLinkRow
import me.rerere.rikkahub.data.db.dao.NoteSummary
import me.rerere.rikkahub.data.db.entity.NoteAttachmentEntity
import me.rerere.rikkahub.data.db.entity.NoteEntity
import me.rerere.rikkahub.data.db.entity.NoteFolderEntity
import me.rerere.rikkahub.data.notes.NoteMarkdownParser
import me.rerere.rikkahub.data.notes.NoteOutlineHeading
import me.rerere.rikkahub.data.notes.NoteRevision
import me.rerere.rikkahub.data.notes.NoteRevisionSummary
import me.rerere.rikkahub.data.notes.buildNotePreviewSections
import me.rerere.rikkahub.data.notes.decodeWikiPreviewDestination
import me.rerere.rikkahub.data.notes.extractNoteOutline
import me.rerere.rikkahub.data.repository.NoteRepository
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.knowledge.MarkdownEditHistory
import me.rerere.rikkahub.ui.pages.knowledge.MarkdownToolbar
import me.rerere.rikkahub.ui.pages.knowledge.applyMarkdownAction
import me.rerere.rikkahub.ui.pages.knowledge.applyMarkdownHeadingLevel
import me.rerere.rikkahub.ui.pages.knowledge.markdownHeadingLevelAt
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.compose.koinInject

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

private data class RestoredRevisionUiState(
    val note: NoteEntity,
    val explicitTags: String,
    val revisions: List<NoteRevisionSummary>,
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
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val focusRequester = remember { FocusRequester() }
    val bodyState = remember(noteId) { TextFieldState() }
    val history = remember(noteId) { MarkdownEditHistory() }
    val undoExpectations = remember(noteId) { ArrayDeque<String>() }
    val previewListState = rememberLazyListState()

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
    var showOutlineSheet by remember { mutableStateOf(false) }
    var showRevisionsSheet by remember { mutableStateOf(false) }
    var pendingHeading by remember(noteId) { mutableStateOf<String?>(null) }
    var revisionLoading by remember { mutableStateOf(false) }
    var revisions by remember { mutableStateOf(emptyList<NoteRevisionSummary>()) }
    var selectedRevision by remember { mutableStateOf<NoteRevision?>(null) }
    var restoringRevision by remember { mutableStateOf(false) }
    var canUndo by remember(noteId) { mutableStateOf(false) }
    var canRedo by remember(noteId) { mutableStateOf(false) }

    val folders by repository.observeFolders()
        .collectAsStateWithLifecycle(initialValue = emptyList<NoteFolderEntity>())
    val activeNotesFlow = remember(repository) {
        repository.observeNotes(query = "", folderScope = null, tag = null, trashed = false)
    }
    val activeNotes by activeNotesFlow
        .collectAsStateWithLifecycle(initialValue = emptyList())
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
        val requestedHeading = NoteEditorHeadingNavigation.consume(id)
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
        pendingHeading = requestedHeading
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
    val outline = remember(body) { extractNoteOutline(body) }
    val wikiContext = if (bodyState.selection.start == bodyState.selection.end) {
        NoteMarkdownParser.wikiCompletionContext(body, bodyState.selection.start)
    } else {
        null
    }
    val wikiSuggestions: List<NoteSummary> = remember(wikiContext?.query, activeNotes) {
        val query = wikiContext?.query.orEmpty().trim()
        if (wikiContext == null) {
            emptyList()
        } else {
            activeNotes
                .filter { note -> query.isEmpty() || note.title.contains(query, ignoreCase = true) }
                .sortedWith(
                    compareByDescending<NoteSummary> {
                        query.isNotEmpty() && it.title.startsWith(query, ignoreCase = true)
                    }.thenByDescending { it.updatedAt }
                )
                .take(6)
        }
    }
    val untitledText = stringResource(R.string.note_untitled)
    val savedText = stringResource(R.string.note_saved)
    val previewMarkdown = remember(body, attachments, context) {
        val byId = attachments.associateBy { it.id }
        Regex("""luzzi-note://attachment/([A-Za-z0-9-]+)""").replace(body) { match ->
            val attachment = byId[match.groupValues[1]] ?: return@replace match.value
            val file = repository.resolveAttachmentFile(attachment) ?: return@replace match.value
            val providerUri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrNull()
            (providerUri ?: Uri.fromFile(file)).toString()
        }
    }
    val previewSections = remember(previewMarkdown) {
        buildNotePreviewSections(previewMarkdown)
    }

    LaunchedEffect(loaded, pendingHeading, outline) {
        if (!loaded) return@LaunchedEffect
        val expected = pendingHeading ?: return@LaunchedEffect
        pendingHeading = null
        val heading = outline.firstOrNull { it.title.equals(expected, ignoreCase = true) }
            ?: return@LaunchedEffect
        bodyState.edit {
            selection = TextRange(heading.offset.coerceIn(0, bodyState.text.length))
        }
        runCatching { focusRequester.requestFocus() }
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

    fun loadRevisions() {
        val id = currentNoteId
        if (id == null) {
            revisions = emptyList()
            revisionLoading = false
            return
        }
        revisionLoading = true
        scope.launch {
            val outcome = runCatching { repository.listNoteRevisions(id) }
            revisionLoading = false
            outcome.onSuccess { loadedRevisions -> revisions = loadedRevisions }
                .onFailure {
                    revisions = emptyList()
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.note_history_restore_failed)
                    )
                }
        }
    }

    fun openRevision(summary: NoteRevisionSummary) {
        val id = currentNoteId ?: return
        revisionLoading = true
        scope.launch {
            val outcome = runCatching { repository.getNoteRevision(id, summary.id) }
            revisionLoading = false
            outcome.onSuccess { revision ->
                if (revision != null) {
                    selectedRevision = revision
                    showRevisionsSheet = false
                }
            }.onFailure {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.note_history_restore_failed)
                )
            }
        }
    }

    fun restoreRevision(revision: NoteRevision) {
        val id = currentNoteId ?: return
        if (restoringRevision) return
        restoringRevision = true
        scope.launch {
            val outcome = runCatching {
                val restored = repository.restoreNoteRevision(id, revision.id)
                    ?: return@runCatching null
                val storedTags = repository.getStoredTags(restored.id)
                val parsedTags = NoteMarkdownParser.extractTags(
                    restored.markdown,
                    emptyList(),
                ).toSet()
                val explicitTags = storedTags
                    .filterNot { it in parsedTags }
                    .joinToString(", ")
                RestoredRevisionUiState(
                    note = restored,
                    explicitTags = explicitTags,
                    revisions = repository.listNoteRevisions(restored.id),
                )
            }
            restoringRevision = false
            outcome.onSuccess { restored ->
                if (restored == null) {
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.note_history_restore_failed)
                    )
                } else {
                    val note = restored.note
                    title = note.title
                    tagInput = restored.explicitTags
                    selectedFolderId = note.folderId
                    bodyState.setTextAndPlaceCursorAtEnd(note.markdown)
                    snapshot = NoteEditorSnapshot(
                        title = note.title,
                        markdown = note.markdown,
                        tags = restored.explicitTags.trim(),
                        folderId = note.folderId,
                    )
                    revisions = restored.revisions
                    selectedRevision = null
                    showRevisionsSheet = false
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.note_history_restored)
                    )
                }
            }.onFailure {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.note_history_restore_failed)
                )
            }
        }
    }

    fun applyWikiSuggestion(targetTitle: String) {
        val completion = wikiContext ?: return
        val edit = NoteMarkdownParser.completeWikiLink(body, completion, targetTitle)
        bodyState.setTextAndPlaceCursorAtEnd(edit.text)
        bodyState.edit {
            selection = TextRange(edit.cursor.coerceIn(0, edit.text.length))
        }
        focusRequester.requestFocus()
    }

    fun selectOutlineHeading(headingIndex: Int, heading: NoteOutlineHeading) {
        showOutlineSheet = false
        if (previewMode) {
            val sectionIndex = previewSections.indexOfFirst { it.headingIndex == headingIndex }
            if (sectionIndex >= 0) {
                scope.launch { previewListState.animateScrollToItem(sectionIndex) }
            }
        } else {
            bodyState.edit {
                selection = TextRange(heading.offset.coerceIn(0, bodyState.text.length))
            }
            focusRequester.requestFocus()
        }
    }

    fun openWikiTarget(targetTitle: String, targetHeading: String?) {
        if (targetTitle.equals(title.trim(), ignoreCase = true)) {
            if (previewMode) {
                val headingIndex = if (targetHeading == null) {
                    -1
                } else {
                    outline.indexOfFirst { it.title.equals(targetHeading, ignoreCase = true) }
                }
                val sectionIndex = if (headingIndex < 0) {
                    0
                } else {
                    previewSections.indexOfFirst { it.headingIndex == headingIndex }
                }
                if (sectionIndex >= 0) {
                    scope.launch { previewListState.animateScrollToItem(sectionIndex) }
                }
            } else {
                val heading = targetHeading?.let { expected ->
                    outline.firstOrNull { it.title.equals(expected, ignoreCase = true) }
                }
                bodyState.edit {
                    selection = TextRange((heading?.offset ?: 0).coerceIn(0, bodyState.text.length))
                }
                focusRequester.requestFocus()
            }
            return
        }
        scope.launch {
            val target = repository.findActiveByTitle(targetTitle)
            if (target != null) {
                NoteEditorHeadingNavigation.request(target.id, targetHeading)
                navController.navigate(Screen.NoteEditor(noteId = target.id))
            } else {
                navController.navigate(Screen.NoteEditor(initialTitle = targetTitle))
            }
        }
    }

    fun handlePreviewLink(url: String) {
        decodeWikiPreviewDestination(url)?.let { target ->
            openWikiTarget(target.title, target.heading)
            return
        }
        if (url.startsWith("luzzi-note://note/")) {
            val rawTarget = url.removePrefix("luzzi-note://note/")
            val targetId = rawTarget.substringBefore('#').substringBefore('?')
            val targetHeading = rawTarget.substringAfter('#', "")
                .substringBefore('?')
                .takeIf { it.isNotBlank() }
                ?.let { Uri.decode(it) }
            scope.launch {
                val target = repository.getNote(targetId)
                if (target != null && !target.isTrashed) {
                    NoteEditorHeadingNavigation.request(target.id, targetHeading)
                    navController.navigate(Screen.NoteEditor(noteId = target.id))
                } else {
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.note_link_open_failed)
                    )
                }
            }
            return
        }
        val parsed = Uri.parse(url)
        if (parsed.scheme == "content" || parsed.scheme == "file") {
            val safeUri = if (parsed.scheme == "file") {
                val file = parsed.path?.let { path -> java.io.File(path) }
                file?.let { localFile ->
                    runCatching {
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            localFile,
                        )
                    }.getOrNull()
                } ?: parsed
            } else {
                parsed
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(safeUri, context.contentResolver.getType(safeUri) ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isFailure) {
                scope.launch {
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.note_link_open_failed)
                    )
                }
            }
            return
        }
        if (runCatching { uriHandler.openUri(url) }.isFailure) {
            scope.launch {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.note_link_open_failed)
                )
            }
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
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (currentNoteId == null) R.string.note_new else R.string.note_edit
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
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
                    ItemActionMenu(
                        actions = listOf(
                            ItemAction(
                                text = stringResource(R.string.note_outline_action),
                                icon = HugeIcons.ListTree,
                                onClick = { showOutlineSheet = true },
                            ),
                            ItemAction(
                                text = stringResource(R.string.note_history_action),
                                icon = HugeIcons.History,
                                onClick = {
                                    showRevisionsSheet = true
                                    loadRevisions()
                                },
                            ),
                            ItemAction(
                                text = stringResource(R.string.note_links_and_attachments),
                                icon = HugeIcons.Link01,
                                onClick = { showMetaSheet = true },
                            ),
                        )
                    )
                    Button(
                        modifier = Modifier.padding(end = 8.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp),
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
                .consumeWindowInsets(innerPadding)
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val colors = MaterialTheme.colorScheme
            val titleLabel = stringResource(R.string.note_title_label)
            val tagsLabel = stringResource(R.string.note_tags_label)
            Column(Modifier.widthIn(max = 800.dp).fillMaxWidth().padding(horizontal = 20.dp)) {
                if (previewMode) {
                    Text(
                        title.ifBlank { stringResource(R.string.note_untitled) },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    BasicTextField(
                        value = title,
                        onValueChange = { title = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = titleLabel },
                        cursorBrush = SolidColor(colors.primary),
                        textStyle = MaterialTheme.typography.headlineSmall.copy(
                            color = colors.onSurface,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        decorationBox = { input ->
                            Box(Modifier.heightIn(min = 52.dp), contentAlignment = Alignment.CenterStart) {
                                if (title.isEmpty()) {
                                    Text(titleLabel, style = MaterialTheme.typography.headlineSmall,
                                        color = colors.onSurfaceVariant)
                                }
                                input()
                            }
                        },
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            onClick = { showFolderPicker = true },
                            shape = MaterialTheme.shapes.medium,
                            color = colors.primaryContainer,
                            modifier = Modifier.weight(0.42f, fill = false),
                        ) {
                            Row(
                                Modifier.heightIn(min = 44.dp).padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(HugeIcons.FolderOpen, stringResource(R.string.note_folder_choose), Modifier.size(16.dp))
                                Text(folderName ?: stringResource(R.string.note_uncategorized),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        BasicTextField(
                            value = tagInput,
                            onValueChange = { tagInput = it },
                            singleLine = true,
                            modifier = Modifier.weight(0.58f).semantics { contentDescription = tagsLabel },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.tertiary),
                            cursorBrush = SolidColor(colors.primary),
                            decorationBox = { input ->
                                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                                    if (tagInput.isEmpty()) {
                                        Text(stringResource(R.string.note_tags_placeholder),
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            color = colors.onSurfaceVariant)
                                    }
                                    input()
                                }
                            },
                        )
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
            }

            if (previewMode) {
                if (body.isBlank()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.note_preview_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    NotePreviewList(
                        sections = previewSections,
                        listState = previewListState,
                        onLinkClick = { url -> handlePreviewLink(url) },
                        modifier = Modifier.widthIn(max = 800.dp).weight(1f).fillMaxWidth(),
                    )
                }
            } else {
                NoteMarkdownEditArea(
                    state = bodyState,
                    focusRequester = focusRequester,
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = 800.dp),
                )
                if (wikiContext != null) {
                    NoteWikiSuggestionStrip(
                        suggestions = wikiSuggestions,
                        onSelect = { target -> applyWikiSuggestion(target.title) },
                    )
                }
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

    if (showOutlineSheet) {
        NoteOutlineSheet(
            outline = outline,
            onDismiss = { showOutlineSheet = false },
            onSelect = { headingIndex, heading -> selectOutlineHeading(headingIndex, heading) },
        )
    }

    if (showRevisionsSheet) {
        NoteRevisionsSheet(
            revisions = revisions,
            loading = revisionLoading,
            onDismiss = { showRevisionsSheet = false },
            onSelect = { summary -> openRevision(summary) },
        )
    }

    selectedRevision?.let { revision ->
        NoteRevisionDetailDialog(
            revision = revision,
            restoring = restoringRevision,
            onDismiss = {
                selectedRevision = null
                showRevisionsSheet = true
            },
            onRestore = { restoreRevision(revision) },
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

@Composable
private fun NoteWikiSuggestionStrip(
    suggestions: List<NoteSummary>,
    onSelect: (NoteSummary) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Text(
                text = stringResource(R.string.note_wiki_suggestions_title),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
            )
            if (suggestions.isEmpty()) {
                Text(
                    text = stringResource(R.string.note_wiki_suggestions_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 148.dp)) {
                    items(suggestions, key = { it.id }) { suggestion ->
                        Surface(
                            onClick = { onSelect(suggestion) },
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = HugeIcons.Note01,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = "[[${suggestion.title}]]",
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (suggestion.excerpt.isNotBlank()) {
                                        Text(
                                            text = suggestion.excerpt,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteOutlineSheet(
    outline: List<NoteOutlineHeading>,
    onDismiss: () -> Unit,
    onSelect: (Int, NoteOutlineHeading) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = stringResource(R.string.note_outline_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            if (outline.isEmpty()) {
                Text(
                    text = stringResource(R.string.note_outline_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    itemsIndexed(
                        items = outline,
                        key = { index, heading -> "${heading.offset}-$index" },
                    ) { index, heading ->
                        Surface(
                            onClick = { onSelect(index, heading) },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(
                                    start = (8 + (heading.level - 1).coerceAtLeast(0) * 14).dp,
                                    end = 12.dp,
                                    top = 10.dp,
                                    bottom = 10.dp,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "H${heading.level}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.width(24.dp),
                                )
                                Text(
                                    text = heading.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteRevisionsSheet(
    revisions: List<NoteRevisionSummary>,
    loading: Boolean,
    onDismiss: () -> Unit,
    onSelect: (NoteRevisionSummary) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = stringResource(R.string.note_history_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            when {
                loading -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }

                revisions.isEmpty() -> Text(
                    text = stringResource(R.string.note_history_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )

                else -> LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 500.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(revisions, key = { it.id }) { revision ->
                        Surface(
                            onClick = { onSelect(revision) },
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = revision.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = formatNoteTime(revision.savedAt),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (revision.excerpt.isNotBlank()) {
                                    Text(
                                        text = revision.excerpt,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(
                                            R.string.note_history_chars,
                                            revision.charCount,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = formatNoteFileSize(revision.sizeBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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

@Composable
private fun NoteRevisionDetailDialog(
    revision: NoteRevision,
    restoring: Boolean,
    onDismiss: () -> Unit,
    onRestore: () -> Unit,
) {
    val emptyPreviewText = stringResource(R.string.note_preview_empty)
    AlertDialog(
        onDismissRequest = { if (!restoring) onDismiss() },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = revision.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatNoteTime(revision.savedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.note_history_detail_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = revision.markdown.ifBlank {
                                emptyPreviewText
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetbrainsMono,
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !restoring,
                onClick = onRestore,
            ) {
                Icon(
                    imageVector = HugeIcons.RestoreBin,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.note_history_restore))
            }
        },
        dismissButton = {
            TextButton(
                enabled = !restoring,
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.note_history_close))
            }
        },
    )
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
            .padding(horizontal = 20.dp, vertical = 16.dp),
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
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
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
