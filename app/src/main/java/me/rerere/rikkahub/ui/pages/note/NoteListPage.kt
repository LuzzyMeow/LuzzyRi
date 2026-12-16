package me.rerere.rikkahub.ui.pages.note

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.FolderAdd
import me.rerere.hugeicons.stroke.FolderOpen
import me.rerere.hugeicons.stroke.Note01
import me.rerere.hugeicons.stroke.NoteEdit
import me.rerere.hugeicons.stroke.Pin
import me.rerere.hugeicons.stroke.PinOff
import me.rerere.hugeicons.stroke.RestoreBin
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Tag01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.dao.NoteSummary
import me.rerere.rikkahub.data.db.entity.NoteFolderEntity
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
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var query by rememberSaveable { mutableStateOf("") }
    var trashMode by rememberSaveable { mutableStateOf(false) }
    var folderScope by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var showFolderTree by rememberSaveable { mutableStateOf(true) }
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
            LargeFlexibleTopAppBar(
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
                        IconButton(onClick = { showFolderTree = !showFolderTree }) {
                            Icon(
                                imageVector = HugeIcons.FolderOpen,
                                contentDescription = stringResource(R.string.note_folder_toggle),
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
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        floatingActionButton = {
            if (!trashMode) {
                FloatingActionButton(onClick = {
                    val targetFolder = folderScope?.takeIf { it.isNotEmpty() }
                    navController.navigate(Screen.NoteEditor(folderId = targetFolder))
                }) {
                    Icon(
                        imageVector = HugeIcons.Add01,
                        contentDescription = stringResource(R.string.note_new),
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text(stringResource(R.string.note_search_hint)) },
                leadingIcon = { Icon(HugeIcons.Search01, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(HugeIcons.Cancel01, contentDescription = stringResource(R.string.note_clear))
                        }
                    }
                } else null,
            )

            if (!trashMode) {
                if (tags.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = HugeIcons.Tag01,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        tags.forEach { tag ->
                            FilterChip(
                                selected = selectedTag == tag,
                                onClick = {
                                    selectedTag = if (selectedTag == tag) null else tag
                                },
                                label = { Text("#$tag") },
                            )
                        }
                    }
                }

                if (showFolderTree) {
                    FolderTreePanel(
                        folders = folderRows,
                        selectedFolder = folderScope,
                        expanded = expandedFolders.toSet(),
                        onSelect = { folderScope = it },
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
            } else if (notes.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = { confirmEmptyTrash = true }) {
                        Text(
                            text = stringResource(R.string.note_empty_trash),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            if (notes.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = if (trashMode) HugeIcons.Delete01 else HugeIcons.NoteEdit,
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(
                            when {
                                query.isNotBlank() -> R.string.note_empty_search
                                trashMode -> R.string.note_empty_trash
                                else -> R.string.note_empty_list
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onCreateRoot) {
                    Icon(
                        imageVector = HugeIcons.FolderAdd,
                        contentDescription = stringResource(R.string.note_folder_new),
                    )
                }
            }
            LazyColumn(modifier = Modifier.heightIn(max = 188.dp)) {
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
                                .padding(start = (4 + row.depth * 14).dp, end = 4.dp),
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
    val content: @Composable () -> Unit = {
        Surface(
            onClick = onOpen,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (note.isPinned) {
                                Icon(
                                    imageVector = HugeIcons.Pin,
                                    contentDescription = stringResource(R.string.note_pinned),
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Text(
                                text = note.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (note.excerpt.isNotBlank()) {
                            Text(
                                text = note.excerpt,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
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
                if (tags.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(end = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        tags.forEach { tag ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Text(
                                    text = "#$tag",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.padding(end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = formatNoteTime(note.updatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    folderName?.let { name ->
                        Text(
                            text = name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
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
            shape = MaterialTheme.shapes.large,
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
