package me.rerere.rikkahub.ui.pages.note

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArchiveRestore
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.FileDownload
import me.rerere.hugeicons.stroke.FileUpload
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.FolderAdd
import me.rerere.hugeicons.stroke.FolderImport
import me.rerere.hugeicons.stroke.FolderOpen
import me.rerere.hugeicons.stroke.LayoutTemplate
import me.rerere.hugeicons.stroke.Note01
import me.rerere.hugeicons.stroke.NoteEdit
import me.rerere.hugeicons.stroke.Pin
import me.rerere.hugeicons.stroke.PinOff
import me.rerere.hugeicons.stroke.RestoreBin
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.dao.NoteSummary
import me.rerere.rikkahub.data.db.entity.NoteFolderEntity
import me.rerere.rikkahub.data.notes.NoteSafTransfer
import me.rerere.rikkahub.data.repository.NoteRepository
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.SwipeToDelete
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteListPage() {
    val repository: NoteRepository = koinInject()
    val noteColors = rememberAntheiaNoteColors()
    val navController = LocalNavController.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    var query by rememberSaveable { mutableStateOf("") }
    var trashMode by rememberSaveable { mutableStateOf(false) }
    var folderScope by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var showFolderTree by rememberSaveable { mutableStateOf(false) }
    var expandedFolders by rememberSaveable { mutableStateOf(emptyList<String>()) }

    var showCreateFolder by remember { mutableStateOf(false) }
    var createFolderParentId by remember { mutableStateOf<String?>(null) }
    var folderToRename by remember { mutableStateOf<NoteFolderEntity?>(null) }
    var folderToDelete by remember { mutableStateOf<NoteFolderEntity?>(null) }
    var noteToMove by remember { mutableStateOf<NoteSummary?>(null) }
    var noteToDeleteForever by remember { mutableStateOf<NoteSummary?>(null) }
    var confirmEmptyTrash by remember { mutableStateOf(false) }
    var foldersHydrated by remember { mutableStateOf(false) }
    var tagsHydrated by remember { mutableStateOf(false) }
    var showTemplateSheet by remember { mutableStateOf(false) }
    var showTransferSheet by remember { mutableStateOf(false) }
    var transferBusy by remember { mutableStateOf(false) }

    val folders by repository.observeFolders().collectAsStateWithLifecycle(initialValue = emptyList())
    val tags by repository.observeTags().collectAsStateWithLifecycle(initialValue = emptyList())
    val tagRows by repository.observeTagRows().collectAsStateWithLifecycle(initialValue = emptyList())
    val tagsByNote = remember(tagRows) {
        tagRows.groupBy({ it.noteId }, { it.tag })
    }
    val folderNames = remember(folders) {
        folders.associate { it.id to it.name }
    }
    val effectiveFolderScope = if (trashMode) null else folderScope
    val effectiveTag = if (trashMode) null else selectedTag
    val notesFlow = remember(query, effectiveFolderScope, effectiveTag, trashMode) {
        repository.observeNotes(
            query = query,
            folderScope = effectiveFolderScope,
            tag = effectiveTag,
            trashed = trashMode,
        )
    }
    val notes by notesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val folderRows = remember(folders, expandedFolders) {
        flattenNoteFolders(folders, expandedFolders.toSet())
    }

    LaunchedEffect(folders) {
        if (folders.isNotEmpty()) foldersHydrated = true
        val current = folderScope
        if (foldersHydrated && current != null && current.isNotEmpty() && folders.none { it.id == current }) {
            folderScope = null
        }
    }
    LaunchedEffect(tags) {
        if (tags.isNotEmpty()) tagsHydrated = true
        val current = selectedTag
        if (tagsHydrated && current != null && current !in tags) {
            selectedTag = null
        }
    }

    val noteTrashedText = stringResource(R.string.note_trashed)
    val undoText = stringResource(R.string.history_page_undo)

    fun importResultMessage(notes: Int, folders: Int, attachments: Int): String {
        return context.getString(
            R.string.note_backup_import_success,
            notes,
            folders,
            attachments,
        )
    }

    fun exportResultMessage(notes: Int, folders: Int, attachments: Int): String {
        return context.getString(
            R.string.note_backup_export_success,
            notes,
            folders,
            attachments,
        )
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                transferBusy = true
                val outcome = runCatching {
                    withContext(Dispatchers.IO) {
                        NoteSafTransfer.exportBackup(context, uri, repository)
                    }
                }
                transferBusy = false
                outcome.onSuccess { stats ->
                    snackbarHostState.showSnackbar(
                        exportResultMessage(stats.notes, stats.folders, stats.attachments)
                    )
                }.onFailure { error ->
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.note_backup_export_failed, error.message.orEmpty())
                    )
                }
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                transferBusy = true
                val outcome = runCatching {
                    withContext(Dispatchers.IO) {
                        NoteSafTransfer.importBackup(context, uri, repository)
                    }
                }
                transferBusy = false
                outcome.onSuccess { stats ->
                    snackbarHostState.showSnackbar(
                        importResultMessage(stats.notes, stats.folders, stats.attachments)
                    )
                }.onFailure { error ->
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.note_backup_import_failed, error.message.orEmpty())
                    )
                }
            }
        }
    }

    val importFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            val targetFolder = folderScope?.takeIf { it.isNotEmpty() }
            scope.launch {
                transferBusy = true
                val outcome = runCatching {
                    withContext(Dispatchers.IO) {
                        val tree = NoteSafTransfer.readDocuments(context, uris)
                        repository.importMarkdownTree(tree, targetFolder)
                    }
                }
                transferBusy = false
                outcome.onSuccess { stats ->
                    snackbarHostState.showSnackbar(
                        importResultMessage(stats.notes, stats.folders, stats.attachments)
                    )
                }.onFailure { error ->
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.note_backup_import_failed, error.message.orEmpty())
                    )
                }
            }
        }
    }

    val importFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            val targetFolder = folderScope?.takeIf { it.isNotEmpty() }
            scope.launch {
                transferBusy = true
                val outcome = runCatching {
                    withContext(Dispatchers.IO) {
                        val tree = NoteSafTransfer.readDocumentTree(context, uri)
                        repository.importMarkdownTree(tree, targetFolder)
                    }
                }
                transferBusy = false
                outcome.onSuccess { stats ->
                    snackbarHostState.showSnackbar(
                        importResultMessage(stats.notes, stats.folders, stats.attachments)
                    )
                }.onFailure { error ->
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.note_backup_import_failed, error.message.orEmpty())
                    )
                }
            }
        }
    }

    fun trashWithUndo(note: NoteSummary) {
        scope.launch {
            repository.trashNote(note.id)
            val result = snackbarHostState.showSnackbar(
                message = noteTrashedText,
                actionLabel = undoText,
                withDismissAction = true,
            )
            if (result == SnackbarResult.ActionPerformed) {
                repository.restoreNote(note.id)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (trashMode) R.string.note_trash_title else R.string.note_page_title
                        )
                    )
                },
                navigationIcon = { BackButton() },
                actions = {
                    if (!trashMode) {
                        IconButton(
                            enabled = !transferBusy,
                            onClick = { showTransferSheet = true },
                        ) {
                            Icon(
                                imageVector = HugeIcons.ArchiveRestore,
                                contentDescription = stringResource(R.string.note_transfer_action),
                            )
                        }
                    }
                    IconButton(onClick = {
                        trashMode = !trashMode
                        selectedTag = null
                    }) {
                        Icon(
                            imageVector = if (trashMode) HugeIcons.Note01 else HugeIcons.Delete01,
                            contentDescription = stringResource(
                                if (trashMode) R.string.note_back_to_notes else R.string.note_open_trash
                            ),
                        )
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
        floatingActionButton = {
            if (!trashMode) {
                ExtendedFloatingActionButton(
                    onClick = { showTemplateSheet = true },
                    containerColor = noteColors.accent,
                    contentColor = noteColors.bg,
                    icon = { Icon(HugeIcons.Add01, contentDescription = null) },
                    text = { Text(stringResource(R.string.note_new)) },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = noteColors.bg,
    ) { innerPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (transferBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.widthIn(max = 768.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                singleLine = true,
                shape = RoundedCornerShape(7.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = noteColors.surface,
                    focusedContainerColor = noteColors.surface,
                    unfocusedBorderColor = noteColors.border,
                    focusedBorderColor = noteColors.borderStrong,
                    cursorColor = noteColors.accent,
                    focusedTextColor = noteColors.text,
                    unfocusedTextColor = noteColors.text,
                ),
                placeholder = {
                    Text(stringResource(R.string.note_search_hint), color = noteColors.textFaint)
                },
                leadingIcon = { Icon(HugeIcons.Search01, null, tint = noteColors.textFaint) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(
                                HugeIcons.Cancel01,
                                contentDescription = stringResource(R.string.note_clear),
                                tint = noteColors.textMuted,
                            )
                        }
                    }
                } else null,
            )
            LazyColumn(
                modifier = Modifier.widthIn(max = 768.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 100.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!trashMode) {
                            val label = when (val id = folderScope) {
                                null -> stringResource(R.string.note_filter_all)
                                "" -> stringResource(R.string.note_uncategorized)
                                else -> folderNames[id] ?: stringResource(R.string.note_filter_all)
                            }
                            Surface(
                                onClick = { showFolderTree = true },
                                modifier = Modifier.weight(1f, fill = false),
                                shape = MaterialTheme.shapes.medium,
                                color = Color.Transparent,
                            ) {
                                Row(
                                    Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(HugeIcons.FolderOpen, stringResource(R.string.note_folder_choose),
                                        Modifier.size(20.dp), tint = noteColors.accent)
                                    Text(label, Modifier.weight(1f, fill = false), maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                                        color = noteColors.text)
                                    Icon(HugeIcons.ArrowDown01, null, Modifier.size(16.dp), tint = noteColors.textMuted)
                                }
                            }
                        }
                        Text(notes.size.toString(), style = MaterialTheme.typography.labelLarge,
                            color = noteColors.textFaint)
                        if (trashMode && notes.isNotEmpty()) {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { confirmEmptyTrash = true }) {
                                Text(stringResource(R.string.note_empty_trash), color = noteColors.danger)
                            }
                        }
                    }
                    if (!trashMode && tags.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(tags, key = { it }) { tag ->
                                FilterChip(
                                    selected = selectedTag == tag,
                                    onClick = { selectedTag = if (selectedTag == tag) null else tag },
                                    label = { Text("#$tag", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 200.dp)) },
                                    shape = CircleShape,
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = noteColors.surfaceAlt,
                                        selectedLabelColor = noteColors.text,
                                        containerColor = Color.Transparent,
                                        labelColor = noteColors.textMuted,
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = selectedTag == tag,
                                        borderColor = noteColors.border,
                                        selectedBorderColor = noteColors.borderStrong,
                                    ),
                                )
                            }
                        }
                    }
                }
                if (notes.isEmpty()) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Icon(
                                imageVector = when {
                                    query.isNotBlank() -> HugeIcons.Search01
                                    trashMode -> HugeIcons.Delete01
                                    else -> HugeIcons.NoteEdit
                                },
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                                tint = noteColors.accentMuted,
                            )
                            Text(
                                stringResource(when {
                                    query.isNotBlank() || effectiveTag != null -> R.string.note_empty_search
                                    trashMode -> R.string.note_trash_empty
                                    else -> R.string.note_empty_list
                                }),
                                style = MaterialTheme.typography.titleMedium,
                                color = noteColors.textMuted,
                            )
                        }
                    }
                } else {
                    items(notes, key = { it.id }) { note ->
                        NoteCard(
                            note = note,
                            tags = tagsByNote[note.id].orEmpty(),
                            folderName = note.folderId?.let(folderNames::get),
                            trashMode = trashMode,
                            onOpen = {
                                if (!trashMode) navController.navigate(Screen.NoteEditor(noteId = note.id))
                            },
                            onPin = { scope.launch { repository.togglePinned(note.id) } },
                            onMove = { noteToMove = note },
                            onTrash = { trashWithUndo(note) },
                            onRestore = { scope.launch { repository.restoreNote(note.id) } },
                            onDeleteForever = { noteToDeleteForever = note },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }

    if (showFolderTree && !trashMode) {
        ModalBottomSheet(onDismissRequest = { showFolderTree = false }) {
            FolderTreePanel(
                folders = folderRows,
                selectedFolder = folderScope,
                expanded = expandedFolders.toSet(),
                onSelect = {
                    folderScope = it
                    showFolderTree = false
                },
                onToggleExpanded = { folderId ->
                    expandedFolders = if (folderId in expandedFolders) {
                        expandedFolders - folderId
                    } else {
                        expandedFolders + folderId
                    }
                },
                onCreateRoot = {
                    createFolderParentId = null
                    showCreateFolder = true
                },
                onCreateChild = { parentId ->
                    expandedFolders = (expandedFolders + parentId).distinct()
                    createFolderParentId = parentId
                    showCreateFolder = true
                },
                onRename = { folderToRename = it },
                onDelete = { folderToDelete = it },
            )
        }
    }

    if (showCreateFolder) {
        NoteTextInputDialog(
            title = stringResource(R.string.note_folder_new),
            initialValue = "",
            label = stringResource(R.string.note_folder_name),
            confirmText = stringResource(R.string.add),
            onDismiss = { showCreateFolder = false },
            onConfirm = { name ->
                showCreateFolder = false
                scope.launch {
                    repository.createFolder(name, createFolderParentId)
                }
            },
        )
    }

    folderToRename?.let { folder ->
        NoteTextInputDialog(
            title = stringResource(R.string.note_folder_rename),
            initialValue = folder.name,
            label = stringResource(R.string.note_folder_name),
            confirmText = stringResource(R.string.note_save),
            onDismiss = { folderToRename = null },
            onConfirm = { name ->
                folderToRename = null
                scope.launch { repository.renameFolder(folder.id, name) }
            },
        )
    }

    folderToDelete?.let { folder ->
        RikkaConfirmDialog(
            show = true,
            title = stringResource(R.string.note_folder_delete),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = {
                folderToDelete = null
                scope.launch {
                    if (folderScope == folder.id) folderScope = null
                    repository.deleteFolder(folder.id)
                }
            },
            onDismiss = { folderToDelete = null },
        ) {
            Text(stringResource(R.string.note_folder_delete_desc, folder.name))
        }
    }

    noteToMove?.let { note ->
        AlertDialog(
            onDismissRequest = { noteToMove = null },
            title = { Text(stringResource(R.string.note_move_title, note.title)) },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    item {
                        NoteMoveTarget(
                            label = stringResource(R.string.note_uncategorized),
                            selected = note.folderId == null,
                            onClick = {
                                noteToMove = null
                                scope.launch { repository.moveNoteToFolder(note.id, null) }
                            },
                        )
                    }
                    items(folders, key = { it.id }) { folder ->
                        NoteMoveTarget(
                            label = folder.name,
                            selected = note.folderId == folder.id,
                            onClick = {
                                noteToMove = null
                                scope.launch { repository.moveNoteToFolder(note.id, folder.id) }
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { noteToMove = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    noteToDeleteForever?.let { note ->
        RikkaConfirmDialog(
            show = true,
            title = stringResource(R.string.note_delete_forever),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = {
                noteToDeleteForever = null
                scope.launch { repository.deleteNoteForever(note.id) }
            },
            onDismiss = { noteToDeleteForever = null },
        ) {
            Text(note.title)
        }
    }

    RikkaConfirmDialog(
        show = confirmEmptyTrash,
        title = stringResource(R.string.note_empty_trash_confirm),
        confirmText = stringResource(R.string.note_empty_trash),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            confirmEmptyTrash = false
            scope.launch { repository.emptyTrash() }
        },
        onDismiss = { confirmEmptyTrash = false },
    ) {
        Text(stringResource(R.string.note_empty_trash_confirm_desc))
    }

    if (showTemplateSheet) {
        NoteTemplateSheet(
            onDismiss = { showTemplateSheet = false },
            onSelect = { template ->
                showTemplateSheet = false
                val targetFolder = folderScope?.takeIf { it.isNotEmpty() }
                val templateTitle = context.getString(template.titleRes)
                val templateMarkdown = context.getString(template.markdownRes)
                if (templateMarkdown.isBlank()) {
                    navController.navigate(Screen.NoteEditor(folderId = targetFolder))
                } else {
                    scope.launch {
                        runCatching {
                            repository.createNote(
                                folderId = targetFolder,
                                title = templateTitle,
                                markdown = templateMarkdown,
                            )
                        }.onSuccess { id ->
                            navController.navigate(Screen.NoteEditor(noteId = id))
                        }.onFailure { error ->
                            snackbarHostState.showSnackbar(
                                context.getString(R.string.note_save_failed, error.message.orEmpty())
                            )
                        }
                    }
                }
            },
        )
    }

    if (showTransferSheet) {
        NoteTransferSheet(
            onDismiss = { showTransferSheet = false },
            onExportBackup = {
                showTransferSheet = false
                val stamp = LocalDateTime.now().format(
                    DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
                )
                exportBackupLauncher.launch("luzzi-notes-$stamp.zip")
            },
            onImportBackup = {
                showTransferSheet = false
                importBackupLauncher.launch(
                    arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                )
            },
            onImportFiles = {
                showTransferSheet = false
                importFilesLauncher.launch(arrayOf("*/*"))
            },
            onImportFolder = {
                showTransferSheet = false
                importFolderLauncher.launch(null)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteTemplateSheet(
    onDismiss: () -> Unit,
    onSelect: (NoteTemplate) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = stringResource(R.string.note_templates_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(noteTemplates, key = { it.titleRes }) { template ->
                    NoteSheetActionRow(
                        icon = HugeIcons.LayoutTemplate,
                        title = stringResource(template.titleRes),
                        description = stringResource(template.descriptionRes),
                        onClick = { onSelect(template) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteTransferSheet(
    onDismiss: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = stringResource(R.string.note_transfer_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    NoteSheetActionRow(
                        icon = HugeIcons.FileDownload,
                        title = stringResource(R.string.note_backup_export),
                        description = stringResource(R.string.note_backup_export_desc),
                        onClick = onExportBackup,
                    )
                }
                item {
                    NoteSheetActionRow(
                        icon = HugeIcons.ArchiveRestore,
                        title = stringResource(R.string.note_backup_import),
                        description = stringResource(R.string.note_backup_import_desc),
                        onClick = onImportBackup,
                    )
                }
                item {
                    NoteSheetActionRow(
                        icon = HugeIcons.FileUpload,
                        title = stringResource(R.string.note_backup_import_files),
                        description = stringResource(R.string.note_backup_import_files_desc),
                        onClick = onImportFiles,
                    )
                }
                item {
                    NoteSheetActionRow(
                        icon = HugeIcons.FolderImport,
                        title = stringResource(R.string.note_backup_import_folder),
                        description = stringResource(R.string.note_backup_import_folder_desc),
                        onClick = onImportFolder,
                    )
                }
            }
        }
    }
}

@Composable
private fun NoteSheetActionRow(
    icon: ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FolderTreePanel(
    folders: List<NoteFolderRow>,
    selectedFolder: String?,
    expanded: Set<String>,
    onSelect: (String?) -> Unit,
    onToggleExpanded: (String) -> Unit,
    onCreateRoot: () -> Unit,
    onCreateChild: (String) -> Unit,
    onRename: (NoteFolderEntity) -> Unit,
    onDelete: (NoteFolderEntity) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.note_folders_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onCreateRoot) {
                    Icon(
                        imageVector = HugeIcons.FolderAdd,
                        contentDescription = stringResource(R.string.note_folder_new),
                    )
                }
            }
            LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                item {
                    NoteFolderOptionRow(
                        icon = HugeIcons.Note01,
                        label = stringResource(R.string.note_filter_all),
                        selected = selectedFolder == null,
                        onClick = { onSelect(null) },
                    )
                }
                item {
                    NoteFolderOptionRow(
                        icon = HugeIcons.NoteEdit,
                        label = stringResource(R.string.note_uncategorized),
                        selected = selectedFolder == "",
                        onClick = { onSelect("") },
                    )
                }
                items(folders, key = { it.folder.id }) { row ->
                    val folder = row.folder
                    Surface(
                        onClick = { onSelect(folder.id) },
                        color = if (selectedFolder == folder.id) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (4 + row.depth.coerceAtMost(7) * 14).dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (row.hasChildren) {
                                IconButton(
                                    onClick = { onToggleExpanded(folder.id) },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = if (folder.id in expanded) {
                                            HugeIcons.ArrowDown01
                                        } else {
                                            HugeIcons.ArrowRight01
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                Spacer(Modifier.width(36.dp))
                            }
                            Icon(
                                imageVector = HugeIcons.Folder01,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = if (selectedFolder == folder.id) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = folder.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (selectedFolder == folder.id) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            ItemActionMenu(
                                actions = listOf(
                                    ItemAction(
                                        text = stringResource(R.string.note_folder_new_subfolder),
                                        icon = HugeIcons.FolderAdd,
                                        onClick = { onCreateChild(folder.id) },
                                    ),
                                    ItemAction(
                                        text = stringResource(R.string.note_rename),
                                        icon = HugeIcons.Edit01,
                                        onClick = { onRename(folder) },
                                    ),
                                    ItemAction(
                                        text = stringResource(R.string.delete),
                                        icon = HugeIcons.Delete01,
                                        destructive = true,
                                        onClick = { onDelete(folder) },
                                    ),
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteFolderOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun NoteCard(
    note: NoteSummary,
    tags: List<String>,
    folderName: String?,
    trashMode: Boolean,
    onOpen: () -> Unit,
    onPin: () -> Unit,
    onMove: () -> Unit,
    onTrash: () -> Unit,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val noteColors = rememberAntheiaNoteColors()
    val pinned = note.isPinned && !trashMode
    val content: @Composable () -> Unit = {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .then(if (trashMode) Modifier else Modifier.clickable(onClick = onOpen)),
            shape = RoundedCornerShape(12.dp),
            color = if (pinned) noteColors.surfaceAlt else noteColors.surface,
            contentColor = noteColors.text,
            border = BorderStroke(
                1.dp,
                if (pinned) noteColors.borderStrong else noteColors.border,
            ),
        ) {
            Column(Modifier.padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pinned) {
                        Icon(HugeIcons.Pin, stringResource(R.string.note_pinned), Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = note.title.ifBlank { stringResource(R.string.note_untitled) },
                        style = MaterialTheme.typography.titleMedium.copy(
                            color = noteColors.heading,
                        ),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ItemActionMenu(
                        actions = if (trashMode) {
                            listOf(
                                ItemAction(
                                    text = stringResource(R.string.note_restore),
                                    icon = HugeIcons.RestoreBin,
                                    onClick = onRestore,
                                ),
                                ItemAction(
                                    text = stringResource(R.string.note_delete_forever),
                                    icon = HugeIcons.Delete01,
                                    destructive = true,
                                    onClick = onDeleteForever,
                                ),
                            )
                        } else {
                            listOf(
                                ItemAction(
                                    text = stringResource(
                                        if (note.isPinned) R.string.note_unpin else R.string.note_pin
                                    ),
                                    icon = if (note.isPinned) HugeIcons.PinOff else HugeIcons.Pin,
                                    onClick = onPin,
                                ),
                                ItemAction(
                                    text = stringResource(R.string.note_move),
                                    icon = HugeIcons.FolderOpen,
                                    onClick = onMove,
                                ),
                                ItemAction(
                                    text = stringResource(R.string.note_move_to_trash),
                                    icon = HugeIcons.Delete01,
                                    destructive = true,
                                    onClick = onTrash,
                                ),
                            )
                        }
                    )
                }
                val muted = noteColors.textMuted
                if (note.excerpt.isNotBlank()) {
                    Text(
                        text = note.excerpt.trim(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 12.dp, bottom = 12.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(formatNoteTime(note.updatedAt), style = MaterialTheme.typography.labelSmall, color = muted)
                    folderName?.let { name ->
                        Icon(HugeIcons.Folder01, null, Modifier.size(14.dp), tint = muted)
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                            color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (tags.isNotEmpty()) {
                    Text(
                        text = tags.joinToString("   ") { "#$it" },
                        style = MaterialTheme.typography.labelMedium,
                        color = noteColors.info,
                        modifier = Modifier.padding(top = 6.dp, end = 12.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (trashMode) {
        Box(modifier = modifier) { content() }
    } else {
        SwipeToDelete(
            onDelete = onTrash,
            modifier = modifier,
            shape = RoundedCornerShape(12.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun NoteMoveTarget(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        shape = MaterialTheme.shapes.medium,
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
private fun NoteTextInputDialog(
    title: String,
    initialValue: String,
    label: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = value.isNotBlank(),
                onClick = { onConfirm(value.trim()) },
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
