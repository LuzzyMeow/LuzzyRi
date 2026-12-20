package me.rerere.rikkahub.ui.pages.note

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import me.rerere.rikkahub.data.notes.NoteMarkdownBlock
import me.rerere.rikkahub.data.notes.NoteMarkdownBlockKind
import me.rerere.rikkahub.data.notes.NoteOutlineHeading
import me.rerere.rikkahub.data.notes.NoteRevision
import me.rerere.rikkahub.data.notes.NoteRevisionSummary
import me.rerere.rikkahub.data.notes.buildNotePreviewSections
import me.rerere.rikkahub.data.notes.decodeWikiPreviewDestination
import me.rerere.rikkahub.data.notes.extractNoteOutline
import me.rerere.rikkahub.data.notes.splitNoteMarkdownBlocks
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
    val noteColors = rememberAntheiaNoteColors()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val focusRequester = remember { FocusRequester() }
    val bodyState = remember(noteId) { TextFieldState() }
    val history = remember(noteId) { MarkdownEditHistory() }
    val undoExpectations = remember(noteId) { ArrayDeque<String>() }
    val previewListState = rememberLazyListState()
    val liveEditorState = remember(noteId) { NoteLiveEditorState() }

    var currentNoteId by rememberSaveable(noteId) { mutableStateOf(noteId) }
    var title by rememberSaveable(noteId, initialTitle) { mutableStateOf(initialTitle.orEmpty()) }
    var tagInput by rememberSaveable(noteId) { mutableStateOf("") }
    var selectedFolderId by rememberSaveable(noteId) { mutableStateOf(folderId) }
    var loaded by remember(noteId) { mutableStateOf(noteId == null) }
    var snapshot by remember(noteId) {
        mutableStateOf(NoteEditorSnapshot(initialTitle.orEmpty(), "", "", folderId))
    }
    var previewMode by rememberSaveable { mutableStateOf(false) }
    var splitMode by rememberSaveable { mutableStateOf(false) }
    var liveMode by rememberSaveable { mutableStateOf(true) }
    val configuration = LocalConfiguration.current
    val wideScreen = configuration.screenWidthDp >= 720 && configuration.screenHeightDp >= 480
    val showSplit = splitMode && wideScreen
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
    val liveEditing = liveMode && !previewMode && !splitMode
    val activeLiveText = if (liveEditing && liveEditorState.isEditing) {
        liveEditorState.fieldState.text.toString()
    } else {
        null
    }
    val headingLevel = if (activeLiveText != null) {
        markdownHeadingLevelAt(activeLiveText, liveEditorState.fieldState.selection.start)
    } else {
        markdownHeadingLevelAt(body, bodyState.selection.start)
    }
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
    val resolveAttachmentMarkdown: (String) -> String = remember(attachments, context, repository) {
        val byId = attachments.associateBy { it.id }
        val pattern = Regex("""luzzi-note://attachment/([A-Za-z0-9-]+)""")
        val resolver: (String) -> String = { markdown: String ->
            pattern.replace(markdown) { match ->
                val attachment = byId[match.groupValues[1]]
                if (attachment == null) {
                    match.value
                } else {
                    val file = repository.resolveAttachmentFile(attachment)
                    if (file == null) {
                        match.value
                    } else {
                        val providerUri = runCatching {
                            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        }.getOrNull()
                        (providerUri ?: Uri.fromFile(file)).toString()
                    }
                }
            }
        }
        resolver
    }
    val previewMarkdown = remember(body, resolveAttachmentMarkdown) {
        resolveAttachmentMarkdown(body)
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
        if (liveEditing) {
            val blocks = splitNoteMarkdownBlocks(bodyState.text.toString())
            val target = blocks.lastOrNull { it.start <= heading.offset } ?: blocks.firstOrNull()
            if (target != null) {
                liveEditorState.begin(target.start, target.end, target.text)
            }
        } else {
            runCatching { focusRequester.requestFocus() }
        }
    }

    fun commitLiveEditing() {
        if (!liveEditorState.isEditing) return
        val current = bodyState.text.toString()
        val start = liveEditorState.activeStart.coerceIn(0, current.length)
        val end = liveEditorState.activeEnd.coerceIn(start, current.length)
        val replacement = liveEditorState.fieldState.text.toString()
        val selectionStart = liveEditorState.fieldState.selection.start.coerceIn(0, replacement.length)
        val selectionEnd = liveEditorState.fieldState.selection.end.coerceIn(0, replacement.length)
        if (current.substring(start, end) != replacement) {
            val newLength = start + replacement.length + (current.length - end)
            val mappedStart = (start + selectionStart).coerceIn(0, newLength)
            val mappedEnd = (start + selectionEnd).coerceIn(0, newLength)
            bodyState.edit {
                replace(start, end, replacement)
                selection = TextRange(mappedStart, mappedEnd)
            }
        }
        liveEditorState.updateEnd(start + replacement.length)
    }

    fun beginLiveEditing(
        start: Int,
        end: Int,
        text: String,
        @Suppress("UNUSED_PARAMETER") kind: NoteMarkdownBlockKind,
    ) {
        commitLiveEditing()
        val current = bodyState.text.toString()
        val exact = start >= 0 && end <= current.length && start <= end &&
            current.substring(start, end) == text
        val resolvedStart = if (exact || text.isEmpty()) {
            start.coerceIn(0, current.length)
        } else {
            var search = current.indexOf(text)
            var best = -1
            while (search >= 0) {
                if (best < 0 || kotlin.math.abs(search - start) < kotlin.math.abs(best - start)) {
                    best = search
                }
                search = current.indexOf(text, search + 1)
            }
            if (best >= 0) best else start.coerceIn(0, current.length)
        }
        if (!exact && text.isNotEmpty() && current.substring(resolvedStart).startsWith(text)) {
            liveEditorState.begin(resolvedStart, resolvedStart + text.length, text)
        } else if (text.isEmpty()) {
            liveEditorState.begin(resolvedStart, resolvedStart, text)
        } else {
            val safeEnd = (resolvedStart + text.length).coerceAtMost(current.length)
            liveEditorState.begin(
                resolvedStart,
                safeEnd,
                current.substring(resolvedStart, safeEnd),
            )
        }
    }

    fun finishLiveEditing() {
        commitLiveEditing()
        liveEditorState.clear()
    }

    fun beginLiveEditingAtOffset(text: String, offset: Int) {
        finishLiveEditing()
        val safeOffset = offset.coerceIn(0, text.length)
        val blocks = splitNoteMarkdownBlocks(text)
        val target = blocks.lastOrNull { it.start <= safeOffset } ?: blocks.firstOrNull()
        if (target != null) {
            liveEditorState.begin(target.start, target.end, target.text)
        } else {
            liveEditorState.begin(0, text.length, text)
        }
    }

    fun ensureLiveEditingAtCursor() {
        if (liveEditorState.isEditing) return
        beginLiveEditingAtOffset(bodyState.text.toString(), bodyState.selection.start)
    }

    LaunchedEffect(liveEditing, liveEditorState.session) {
        if (!liveEditing || !liveEditorState.isEditing) return@LaunchedEffect
        snapshotFlow {
            liveEditorState.fieldState.text.toString() to liveEditorState.fieldState.selection
        }.collect { (fieldText, fieldSelection) ->
            if (!liveEditorState.isEditing) return@collect
            val current = bodyState.text.toString()
            val start = liveEditorState.activeStart.coerceIn(0, current.length)
            val end = liveEditorState.activeEnd.coerceIn(start, current.length)
            val newLength = start + fieldText.length + (current.length - end)
            val mappedStart = (start + fieldSelection.start).coerceIn(0, newLength)
            val mappedEnd = (start + fieldSelection.end).coerceIn(0, newLength)
            if (current.substring(start, end) != fieldText) {
                bodyState.edit {
                    replace(start, end, fieldText)
                    selection = TextRange(mappedStart, mappedEnd)
                }
                liveEditorState.updateEnd(start + fieldText.length)
            } else if (bodyState.selection.start != mappedStart ||
                bodyState.selection.end != mappedEnd
            ) {
                bodyState.edit {
                    selection = TextRange(mappedStart, mappedEnd)
                }
            }
        }
    }

    fun save(closeAfter: Boolean = false) {
        if (saving || !loaded) return
        commitLiveEditing()
        val latestBody = bodyState.text.toString()
        if (latestBody.length > NoteEntity.MAX_MARKDOWN_LENGTH) {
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
                    markdown = latestBody,
                    explicitTags = explicitTags,
                )
            }.onSuccess { savedId ->
                currentNoteId = savedId
                title = normalizedTitle
                tagInput = normalizedTags
                snapshot = NoteEditorSnapshot(normalizedTitle, latestBody, normalizedTags, selectedFolderId)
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
                    liveEditorState.clear()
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
        finishLiveEditing()
        val edit = NoteMarkdownParser.completeWikiLink(body, completion, targetTitle)
        bodyState.setTextAndPlaceCursorAtEnd(edit.text)
        bodyState.edit {
            selection = TextRange(edit.cursor.coerceIn(0, edit.text.length))
        }
        if (liveEditing) {
            beginLiveEditingAtOffset(edit.text, edit.cursor)
        } else {
            focusRequester.requestFocus()
        }
    }

    fun selectOutlineHeading(headingIndex: Int, heading: NoteOutlineHeading) {
        showOutlineSheet = false
        if (previewMode || showSplit) {
            val sectionIndex = previewSections.indexOfFirst { it.headingIndex == headingIndex }
            if (sectionIndex >= 0) {
                scope.launch { previewListState.animateScrollToItem(sectionIndex) }
            }
        }
        if (!previewMode) {
            bodyState.edit {
                selection = TextRange(heading.offset.coerceIn(0, bodyState.text.length))
            }
            if (liveEditing) {
                val blocks = splitNoteMarkdownBlocks(bodyState.text.toString())
                val blockIndex = blocks.indexOfLast { it.start <= heading.offset }.coerceAtLeast(0)
                val target = blocks.getOrNull(blockIndex)
                if (target != null) {
                    beginLiveEditing(target.start, target.end, target.text, target.kind)
                    scope.launch { previewListState.animateScrollToItem(blockIndex) }
                }
            } else if (!showSplit) {
                focusRequester.requestFocus()
            }
        }
    }

    fun togglePreviewTask(sectionIndex: Int, ordinal: Int) {
        if (sectionIndex !in previewSections.indices) return
        val preceding = if (sectionIndex > 0) {
            previewSections.take(sectionIndex).sumOf { NoteMarkdownParser.countTaskCheckboxes(it.markdown) }
        } else {
            0
        }
        val updated = NoteMarkdownParser.toggleTaskCheckbox(body, preceding + ordinal) ?: return
        val selectionStart = bodyState.selection.start.coerceAtMost(updated.length)
        val selectionEnd = bodyState.selection.end.coerceAtMost(updated.length)
        bodyState.edit {
            replace(0, length, updated)
            selection = TextRange(selectionStart, selectionEnd)
        }
    }

    fun toggleLiveTask(block: NoteMarkdownBlock, ordinal: Int) {
        finishLiveEditing()
        val updated = NoteMarkdownParser.toggleTaskCheckbox(block.text, ordinal) ?: return
        val current = bodyState.text.toString()
        val directMatch = block.end <= current.length &&
            block.start <= block.end &&
            current.substring(block.start, block.end) == block.text
        val start = if (directMatch) block.start else current.indexOf(block.text)
        if (start < 0) return
        val end = (start + block.text.length).coerceAtMost(current.length)
        bodyState.edit {
            replace(start, end, updated)
        }
    }

    fun openWikiTarget(targetTitle: String, targetHeading: String?) {
        if (targetTitle.equals(title.trim(), ignoreCase = true)) {
            if (previewMode || showSplit) {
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
            }
            if (!previewMode) {
                val heading = targetHeading?.let { expected ->
                    outline.firstOrNull { it.title.equals(expected, ignoreCase = true) }
                }
                val offset = (heading?.offset ?: 0).coerceIn(0, bodyState.text.length)
                bodyState.edit {
                    selection = TextRange(offset)
                }
                if (liveEditing) {
                    val blocks = splitNoteMarkdownBlocks(bodyState.text.toString())
                    val blockIndex = blocks.indexOfLast { it.start <= offset }.coerceAtLeast(0)
                    val target = blocks.getOrNull(blockIndex)
                    if (target != null) {
                        beginLiveEditing(target.start, target.end, target.text, target.kind)
                        scope.launch { previewListState.animateScrollToItem(blockIndex) }
                    }
                } else if (!showSplit) {
                    focusRequester.requestFocus()
                }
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
                            containerColor = noteColors.surfaceAlt,
                            contentColor = noteColors.text,
                        ),
                    ) {
                        Icon(
                            imageVector = HugeIcons.ArrowLeft01,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    if (liveEditing && liveEditorState.isEditing) {
                        TextButton(onClick = { finishLiveEditing() }) {
                            Text(stringResource(R.string.note_live_done))
                        }
                    }
                    IconButton(onClick = {
                        if (previewMode) {
                            previewMode = false
                            splitMode = false
                            liveMode = true
                        } else {
                            finishLiveEditing()
                            previewMode = true
                            splitMode = false
                            liveMode = false
                        }
                    }) {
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
                        shape = RoundedCornerShape(7.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = noteColors.accent,
                            contentColor = noteColors.bg,
                            disabledContainerColor = noteColors.surfaceAlt,
                            disabledContentColor = noteColors.textFaint,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        enabled = loaded && !saving && (dirty || currentNoteId == null),
                        onClick = { save() },
                    ) {
                        Text(stringResource(R.string.note_save))
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = noteColors.surface,
                    scrolledContainerColor = noteColors.surfaceAlt,
                    titleContentColor = noteColors.text,
                    navigationIconContentColor = noteColors.textMuted,
                    actionIconContentColor = noteColors.textMuted,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = noteColors.bg,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val titleLabel = stringResource(R.string.note_title_label)
            val tagsLabel = stringResource(R.string.note_tags_label)
            Column(Modifier.widthIn(max = 768.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
                if (previewMode) {
                    Text(
                        title.ifBlank { stringResource(R.string.note_untitled) },
                        style = MaterialTheme.typography.headlineSmall.copy(
                            color = noteColors.heading,
                            fontWeight = FontWeight.Bold,
                        ),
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
                        cursorBrush = SolidColor(noteColors.accent),
                        textStyle = MaterialTheme.typography.headlineSmall.copy(
                            color = noteColors.heading,
                            fontWeight = FontWeight.Bold,
                        ),
                        decorationBox = { input ->
                            Box(Modifier.heightIn(min = 52.dp), contentAlignment = Alignment.CenterStart) {
                                if (title.isEmpty()) {
                                    Text(titleLabel, style = MaterialTheme.typography.headlineSmall,
                                        color = noteColors.textFaint)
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
                            shape = RoundedCornerShape(7.dp),
                            color = noteColors.surfaceAlt,
                            border = BorderStroke(1.dp, noteColors.border),
                            modifier = Modifier.weight(0.42f, fill = false),
                        ) {
                            Row(
                                Modifier.heightIn(min = 44.dp).padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    HugeIcons.FolderOpen,
                                    stringResource(R.string.note_folder_choose),
                                    Modifier.size(16.dp),
                                    tint = noteColors.accentMuted,
                                )
                                Text(folderName ?: stringResource(R.string.note_uncategorized),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = noteColors.text,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        BasicTextField(
                            value = tagInput,
                            onValueChange = { tagInput = it },
                            singleLine = true,
                            modifier = Modifier.weight(0.58f).semantics { contentDescription = tagsLabel },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = noteColors.info),
                            cursorBrush = SolidColor(noteColors.accent),
                            decorationBox = { input ->
                                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                                    if (tagInput.isEmpty()) {
                                        Text(stringResource(R.string.note_tags_placeholder),
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            color = noteColors.textFaint)
                                    }
                                    input()
                                }
                            },
                        )
                    }
                }
                NoteViewModeTabs(
                    previewMode = previewMode,
                    splitMode = showSplit,
                    showSplit = wideScreen,
                    liveMode = liveEditing,
                    onLive = {
                        finishLiveEditing()
                        previewMode = false
                        splitMode = false
                        liveMode = true
                    },
                    onSource = {
                        finishLiveEditing()
                        previewMode = false
                        splitMode = false
                        liveMode = false
                    },
                    onSplit = {
                        finishLiveEditing()
                        previewMode = false
                        splitMode = true
                        liveMode = false
                    },
                    onPreview = {
                        finishLiveEditing()
                        previewMode = true
                        splitMode = false
                        liveMode = false
                    },
                )
                HorizontalDivider(color = noteColors.border)
            }

            val cursorOffset = bodyState.selection.start.coerceIn(0, body.length)
            val beforeCursor = body.substring(0, cursorOffset)
            val cursorLine = beforeCursor.count { it == '\n' } + 1
            val cursorColumn = beforeCursor.length - beforeCursor.lastIndexOf('\n')
            val lineEnding = if (body.contains("\r\n")) "CRLF" else "LF"
            val statusText = stringResource(
                R.string.note_status_bar,
                body.count { !it.isWhitespace() },
                cursorLine,
                cursorColumn,
                lineEnding,
            )
            val editorToolbar: @Composable () -> Unit = {
                MarkdownToolbar(
                    canUndo = canUndo,
                    canRedo = canRedo,
                    headingLevel = headingLevel,
                    noteColors = noteColors,
                    onAction = { action ->
                        if (liveEditing) {
                            ensureLiveEditingAtCursor()
                            applyMarkdownAction(liveEditorState.fieldState, action)
                            runCatching { liveEditorState.focusRequester.requestFocus() }
                        } else {
                            applyMarkdownAction(bodyState, action)
                            focusRequester.requestFocus()
                        }
                    },
                    onHeadingLevel = { level ->
                        if (liveEditing) {
                            ensureLiveEditingAtCursor()
                            applyMarkdownHeadingLevel(liveEditorState.fieldState, level)
                            runCatching { liveEditorState.focusRequester.requestFocus() }
                        } else {
                            applyMarkdownHeadingLevel(bodyState, level)
                            focusRequester.requestFocus()
                        }
                    },
                    onUndo = {
                        finishLiveEditing()
                        history.undo(bodyState.text.toString())?.let { previous ->
                            undoExpectations.addLast(previous)
                            bodyState.setTextAndPlaceCursorAtEnd(previous)
                            canUndo = history.canUndo
                            canRedo = history.canRedo
                            if (!liveEditing) focusRequester.requestFocus()
                        }
                    },
                    onRedo = {
                        finishLiveEditing()
                        history.redo(bodyState.text.toString())?.let { next ->
                            undoExpectations.addLast(next)
                            bodyState.setTextAndPlaceCursorAtEnd(next)
                            canUndo = history.canUndo
                            canRedo = history.canRedo
                            if (!liveEditing) focusRequester.requestFocus()
                        }
                    },
                )
            }
            if (showSplit) {
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        NoteMarkdownEditArea(
                            state = bodyState,
                            focusRequester = focusRequester,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                        if (wikiContext != null) {
                            NoteWikiSuggestionStrip(
                                suggestions = wikiSuggestions,
                                onSelect = { target -> applyWikiSuggestion(target.title) },
                            )
                        }
                        editorToolbar()
                    }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(noteColors.border))
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        Text(
                            title.ifBlank { stringResource(R.string.note_untitled) },
                            style = MaterialTheme.typography.headlineSmall.copy(
                                color = noteColors.heading,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                        if (body.isBlank()) {
                            Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
                                Text(
                                    text = stringResource(R.string.note_preview_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = noteColors.textMuted,
                                )
                            }
                        } else {
                            NotePreviewList(
                                sections = previewSections,
                                listState = previewListState,
                                onLinkClick = { url -> handlePreviewLink(url) },
                                onToggleTask = { sectionIndex, ordinal ->
                                    togglePreviewTask(sectionIndex, ordinal)
                                },
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                        }
                    }
                }
            } else if (previewMode) {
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
                            color = noteColors.textMuted,
                        )
                    }
                } else {
                    NotePreviewList(
                        sections = previewSections,
                        listState = previewListState,
                        onLinkClick = { url -> handlePreviewLink(url) },
                        onToggleTask = { sectionIndex, ordinal ->
                            togglePreviewTask(sectionIndex, ordinal)
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            } else if (liveEditing) {
                NoteLiveMarkdownEditor(
                    source = body,
                    state = liveEditorState,
                    resolveMarkdown = resolveAttachmentMarkdown,
                    onBeginEdit = { start, end, text, kind ->
                        beginLiveEditing(start, end, text, kind)
                    },
                    onToggleTask = { block, ordinal ->
                        toggleLiveTask(block, ordinal)
                    },
                    onLinkClick = { url -> handlePreviewLink(url) },
                    listState = previewListState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                if (wikiContext != null) {
                    NoteWikiSuggestionStrip(
                        suggestions = wikiSuggestions,
                        onSelect = { target -> applyWikiSuggestion(target.title) },
                    )
                }
                editorToolbar()
            } else {
                NoteMarkdownEditArea(
                    state = bodyState,
                    focusRequester = focusRequester,
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = 768.dp),
                )
                if (wikiContext != null) {
                    NoteWikiSuggestionStrip(
                        suggestions = wikiSuggestions,
                        onSelect = { target -> applyWikiSuggestion(target.title) },
                    )
                }
                editorToolbar()
            }
            NoteEditorStatusBar(text = statusText, colors = noteColors)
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
                finishLiveEditing()
                appendAttachmentReference(bodyState, attachment)
                previewMode = false
                splitMode = false
                liveMode = true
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
private fun NoteViewModeTabs(
    previewMode: Boolean,
    splitMode: Boolean,
    showSplit: Boolean,
    liveMode: Boolean,
    onLive: () -> Unit,
    onSource: () -> Unit,
    onSplit: () -> Unit,
    onPreview: () -> Unit,
) {
    val colors = rememberAntheiaNoteColors()
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        Surface(
            shape = RoundedCornerShape(7.dp),
            color = colors.surfaceAlt,
            border = BorderStroke(1.dp, colors.border),
        ) {
            Row(
                modifier = Modifier.padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                NoteModeTab(
                    labelRes = R.string.note_mode_edit,
                    selected = liveMode && !previewMode && !splitMode,
                    onClick = onLive,
                    colors = colors,
                )
                NoteModeTab(
                    labelRes = R.string.note_mode_source,
                    selected = !previewMode && !liveMode && !splitMode,
                    onClick = onSource,
                    colors = colors,
                )
                if (showSplit) {
                    NoteModeTab(
                        labelRes = R.string.note_mode_split,
                        selected = splitMode,
                        onClick = onSplit,
                        colors = colors,
                    )
                }
                NoteModeTab(
                    labelRes = R.string.note_mode_preview,
                    selected = previewMode,
                    onClick = onPreview,
                    colors = colors,
                )
            }
        }
    }
}

@Composable
private fun NoteModeTab(
    labelRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
    colors: AntheiaNoteColors,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(5.dp),
        color = if (selected) colors.bg else Color.Transparent,
        contentColor = if (selected) colors.text else colors.textMuted,
        border = if (selected) BorderStroke(1.dp, colors.border) else null,
        modifier = Modifier.heightIn(min = 38.dp),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun NoteEditorStatusBar(
    text: String,
    colors: AntheiaNoteColors,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = colors.border)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 16.dp, vertical = 5.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp, lineHeight = 14.sp),
                color = colors.textFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
    val colors = rememberAntheiaNoteColors()
    val textStyle = MaterialTheme.typography.bodyLarge.copy(
        color = colors.text,
        fontSize = AntheiaNoteMetrics.bodySize,
        lineHeight = AntheiaNoteMetrics.bodyLineHeight,
    )
    Box(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        if (state.text.isEmpty()) {
            Text(
                text = stringResource(R.string.note_body_placeholder),
                style = textStyle,
                color = colors.textFaint,
            )
        }
        BasicTextField(
            state = state,
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester),
            textStyle = textStyle,
            lineLimits = TextFieldLineLimits.MultiLine(),
            cursorBrush = SolidColor(colors.accent),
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
