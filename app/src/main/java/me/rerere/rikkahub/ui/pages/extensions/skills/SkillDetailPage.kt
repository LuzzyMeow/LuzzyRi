package me.rerere.rikkahub.ui.pages.extensions.skills

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.FolderOpen
import me.rerere.hugeicons.stroke.Puzzle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.skills.SkillFileEntry
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.data.skills.SkillOrigins
import me.rerere.rikkahub.data.skills.SkillRevisionRecord
import me.rerere.rikkahub.data.skills.hasSkillBinding
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.Tag
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.utils.fileSizeToString
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import java.text.DateFormat
import java.util.Date

private enum class SkillDetailTab {
    OVERVIEW,
    METADATA,
    FILES,
    BINDINGS,
    HISTORY,
}

@Composable
fun SkillDetailPage(skillName: String) {
    val vm = koinViewModel<SkillDetailVM>()
    val settingsStore: SettingsStore = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    LaunchedEffect(skillName) { vm.init(skillName) }

    val skill by vm.skill.collectAsStateWithLifecycle()
    val tree by vm.tree.collectAsStateWithLifecycle()
    val readOnly by vm.readOnly.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val toaster = LocalToaster.current
    val context = LocalContext.current
    val restoredMessage = stringResource(R.string.skill_detail_page_restored)

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var editingFile by remember { mutableStateOf<SkillFile?>(null) }
    var editingContent by remember { mutableStateOf("") }
    var binaryPreview by remember { mutableStateOf<Pair<SkillFile, SkillFilePreview.Binary>?>(null) }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SkillFile?>(null) }
    var copyDialogVisible by rememberSaveable { mutableStateOf(false) }
    var restoreTarget by remember { mutableStateOf<SkillRevisionRecord?>(null) }
    val deleteFailedMsg = stringResource(R.string.skill_detail_page_delete_failed)

    val filesScrollState = rememberScrollState()
    var previousScrollOffset by remember { mutableIntStateOf(0) }
    val fabVisible by remember {
        derivedStateOf {
            val delta = filesScrollState.value - previousScrollOffset
            previousScrollOffset = filesScrollState.value
            delta <= 0
        }
    }

    fun openFile(skillFile: SkillFile) {
        when (val preview = vm.loadFilePreview(skillFile)) {
            is SkillFilePreview.Text -> {
                editingContent = preview.content
                editingFile = skillFile
            }
            is SkillFilePreview.Binary -> binaryPreview = skillFile to preview
            is SkillFilePreview.Error -> toaster.show(preview.message)
        }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(skill?.name ?: skillName) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                actions = {
                    skill?.let {
                        IconButton(onClick = { copyDialogVisible = true }) {
                            Icon(
                                HugeIcons.Copy01,
                                contentDescription = stringResource(R.string.skill_detail_page_copy_skill),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = fabVisible && !readOnly && SkillDetailTab.entries[selectedTab] == SkillDetailTab.FILES,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut(),
            ) {
                FloatingActionButton(onClick = { showAddDialog = true }) {
                    Icon(HugeIcons.Add01, contentDescription = stringResource(R.string.skill_detail_page_new_file))
                }
            }
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            SecondaryScrollableTabRow(
                selectedTabIndex = selectedTab,
                edgePadding = 16.dp,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                SkillDetailTab.entries.forEachIndexed { index, tab ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = {
                            Text(
                                text = stringResource(
                                    when (tab) {
                                        SkillDetailTab.OVERVIEW -> R.string.skill_detail_page_tab_overview
                                        SkillDetailTab.METADATA -> R.string.skill_detail_page_tab_metadata
                                        SkillDetailTab.FILES -> R.string.skill_detail_page_tab_files
                                        SkillDetailTab.BINDINGS -> R.string.skill_detail_page_tab_bindings
                                        SkillDetailTab.HISTORY -> R.string.skill_detail_page_tab_history
                                    }
                                ),
                                maxLines = 1,
                            )
                        },
                    )
                }
            }

            if (skill == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularWavyProgressIndicator()
                }
            } else {
                when (SkillDetailTab.entries[selectedTab]) {
                    SkillDetailTab.OVERVIEW -> SkillOverviewTab(
                        skill = skill!!,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        onCopy = { copyDialogVisible = true },
                    )

                    SkillDetailTab.METADATA -> SkillMetadataTab(
                        skill = skill!!,
                        readOnly = readOnly,
                        onSave = { description, license, compatibility, category, tags, metadata, onResult ->
                            vm.saveMetadata(
                                description = description,
                                license = license,
                                compatibility = compatibility,
                                category = category,
                                tags = tags,
                                metadata = metadata,
                                onResult = onResult,
                            )
                        },
                    )

                    SkillDetailTab.FILES -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(filesScrollState)
                            .padding(PaddingValues(16.dp)),
                    ) {
                        if (tree.isNotEmpty()) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Column {
                                    FileTree(
                                        nodes = tree,
                                        depth = 0,
                                        readOnly = readOnly,
                                        onOpen = { openFile(it) },
                                        onDelete = { deleteTarget = it },
                                    )
                                }
                            }
                        }
                    }

                    SkillDetailTab.BINDINGS -> SkillBindingsTab(
                        skill = skill!!,
                        settingsAssistants = settings.assistants,
                        onToggle = { assistantId, enabled ->
                            vm.setBinding(assistantId, enabled) { error ->
                                if (error != null) toaster.show(error)
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                    )

                    SkillDetailTab.HISTORY -> SkillHistoryTab(
                        revisions = history,
                        readOnly = readOnly,
                        onRestore = { restoreTarget = it },
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                    )
                }
            }
        }
    }

    editingFile?.let { skillFile ->
        EditFileDialog(
            skillFile = skillFile,
            initialContent = editingContent,
            readOnly = readOnly,
            onDismiss = { editingFile = null },
            onConfirm = { content ->
                vm.saveFile(skillFile.relativePath, content) { error ->
                    if (error == null) editingFile = null else toaster.show(error)
                }
            },
        )
    }

    binaryPreview?.let { (skillFile, preview) ->
        BinaryPreviewDialog(
            skillFile = skillFile,
            preview = preview,
            onDismiss = { binaryPreview = null },
        )
    }

    if (showAddDialog) {
        AddFileDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { fileName, content ->
                vm.saveFile(fileName, content) { error ->
                    if (error == null) showAddDialog = false
                    else toaster.show(error)
                }
            },
        )
    }

    skill?.let { current ->
        if (copyDialogVisible) {
            CopySkillDialog(
                skill = current,
                onDismiss = { copyDialogVisible = false },
                onConfirm = { targetName, description ->
                    vm.copySkill(targetName, description.ifBlank { null }) { error, copiedName ->
                        if (error == null) {
                            copyDialogVisible = false
                            toaster.show(
                                context.getString(
                                    R.string.skill_detail_page_copy_success,
                                    copiedName.orEmpty(),
                                )
                            )
                        } else {
                            toaster.show(error)
                        }
                    }
                },
            )
        }
    }

    RikkaConfirmDialog(
        show = deleteTarget != null,
        title = stringResource(R.string.skill_detail_page_delete_file),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            deleteTarget?.let { skillFile ->
                vm.deleteFile(skillFile) { success ->
                    if (!success) toaster.show(deleteFailedMsg)
                }
            }
            deleteTarget = null
        },
        onDismiss = { deleteTarget = null },
    ) {
        Text(stringResource(R.string.skill_detail_page_delete_confirm, deleteTarget?.relativePath ?: ""))
    }

    RikkaConfirmDialog(
        show = restoreTarget != null,
        title = stringResource(R.string.skill_detail_page_restore_history),
        confirmText = stringResource(R.string.skill_detail_page_restore_history),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            val revision = restoreTarget?.revision
            restoreTarget = null
            if (revision != null) {
                vm.restoreRevision(revision) { error ->
                    if (error == null) {
                        toaster.show(restoredMessage)
                    } else {
                        toaster.show(error)
                    }
                }
            }
        },
        onDismiss = { restoreTarget = null },
    ) {
        Text(stringResource(R.string.skill_detail_page_restore_confirm))
    }
}

@Composable
private fun SkillOverviewTab(
    skill: SkillMetadata,
    modifier: Modifier = Modifier,
    onCopy: () -> Unit,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (skill.builtin) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = stringResource(R.string.skill_detail_page_read_only_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CardGroupIcon(HugeIcons.Puzzle)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                    ) {
                        Text(skill.name, style = MaterialTheme.typography.titleMedium)
                        if (skill.builtin) {
                            Tag {
                                Text(stringResource(R.string.skills_page_builtin_tag))
                            }
                        }
                    }
                    TextButton(onClick = onCopy) {
                        Icon(HugeIcons.Copy01, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(
                            text = stringResource(R.string.skill_detail_page_copy_skill),
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
                Text(skill.description, style = MaterialTheme.typography.bodyMedium)
                HorizontalDivider()
                OverviewRow(stringResource(R.string.skill_detail_page_version), skill.version)
                OverviewRow(stringResource(R.string.skill_detail_page_license), skill.license)
                OverviewRow(stringResource(R.string.skill_detail_page_compatibility), skill.compatibility)
                OverviewRow(stringResource(R.string.skill_detail_page_category), skill.category)
                OverviewRow(
                    stringResource(R.string.skill_detail_page_tags),
                    skill.tags.joinToString(", ").takeIf { it.isNotBlank() },
                )
                OverviewRow(
                    stringResource(R.string.skill_detail_page_files_count),
                    skill.fileCount.toString(),
                )
                OverviewRow(
                    stringResource(R.string.skill_detail_page_total_size),
                    skill.totalBytes.fileSizeToString(),
                )
                OverviewRow(stringResource(R.string.skill_detail_page_revision), skill.revision)
                OverviewRow(
                    stringResource(R.string.skill_detail_page_origin),
                    stringResource(
                        when (skill.origin) {
                            SkillOrigins.BUILTIN -> R.string.skill_list_origin_builtin
                            SkillOrigins.IMPORT -> R.string.skill_list_origin_import
                            else -> R.string.skill_list_origin_user
                        }
                    ),
                )
                OverviewRow(stringResource(R.string.skill_detail_page_source), skill.source)
                if (skill.importedAt > 0) {
                    OverviewRow(
                        stringResource(R.string.skill_detail_page_imported_at),
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                            .format(Date(skill.importedAt)),
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewRow(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.35f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(0.65f),
        )
    }
}

@Composable
private fun SkillMetadataTab(
    skill: SkillMetadata,
    readOnly: Boolean,
    onSave: (
        description: String,
        license: String,
        compatibility: String,
        category: String,
        tags: List<String>,
        metadata: Map<String, Any?>,
        onResult: (String?) -> Unit,
    ) -> Unit,
) {
    val toaster = LocalToaster.current
    val savedMessage = stringResource(R.string.skill_detail_page_saved)
    var description by remember(skill.revision) { mutableStateOf(skill.description) }
    var license by remember(skill.revision) { mutableStateOf(skill.license.orEmpty()) }
    var compatibility by remember(skill.revision) { mutableStateOf(skill.compatibility.orEmpty()) }
    var category by remember(skill.revision) { mutableStateOf(skill.category.orEmpty()) }
    var tagsText by remember(skill.revision) { mutableStateOf(skill.tags.joinToString(", ")) }
    var metadata by remember(skill.revision) { mutableStateOf(skill.metadata) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (readOnly) {
            Text(
                stringResource(R.string.skill_detail_page_read_only_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = skill.name,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.skill_detail_page_name)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            readOnly = readOnly,
            label = { Text(stringResource(R.string.skill_detail_page_description)) },
            minLines = 2,
            maxLines = 5,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = license,
            onValueChange = { license = it },
            readOnly = readOnly,
            label = { Text(stringResource(R.string.skill_detail_page_license)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = compatibility,
            onValueChange = { compatibility = it },
            readOnly = readOnly,
            label = { Text(stringResource(R.string.skill_detail_page_compatibility)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = category,
            onValueChange = { category = it },
            readOnly = readOnly,
            label = { Text(stringResource(R.string.skill_detail_page_category)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = tagsText,
            onValueChange = { tagsText = it },
            readOnly = readOnly,
            label = { Text(stringResource(R.string.skill_detail_page_tags)) },
            supportingText = { Text(stringResource(R.string.skill_editor_tags_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            stringResource(R.string.skill_detail_page_metadata),
            style = MaterialTheme.typography.titleSmall,
        )
        MetadataTreeEditor(
            metadata = metadata,
            onMetadataChange = { metadata = it },
            readOnly = readOnly,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!readOnly) {
            TextButton(
                onClick = {
                    onSave(
                        description,
                        license,
                        compatibility,
                        category,
                        tagsText.split(',', '，').map { it.trim() }.filter(String::isNotEmpty),
                        metadata,
                    ) { error ->
                        if (error != null) {
                            toaster.show(error)
                        } else {
                            toaster.show(savedMessage)
                        }
                    }
                },
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.skill_detail_page_save_metadata))
            }
        }
    }
}

@Composable
private fun SkillBindingsTab(
    skill: SkillMetadata,
    settingsAssistants: List<me.rerere.rikkahub.data.model.Assistant>,
    onToggle: (kotlin.uuid.Uuid, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(R.string.skill_detail_page_binding_title),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(R.string.skill_detail_page_binding_hint_v250),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (settingsAssistants.isEmpty()) {
            Text(
                stringResource(R.string.skill_detail_page_binding_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    settingsAssistants.forEachIndexed { index, assistant ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(assistant.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    assistant.id.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Switch(
                                checked = assistant.hasSkillBinding(skill.name),
                                onCheckedChange = { onToggle(assistant.id, it) },
                            )
                        }
                        if (index != settingsAssistants.lastIndex) HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun SkillHistoryTab(
    revisions: List<SkillRevisionRecord>,
    readOnly: Boolean,
    onRestore: (SkillRevisionRecord) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (revisions.isEmpty()) {
            Text(
                stringResource(R.string.skill_detail_page_history_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    revisions.forEachIndexed { index, record ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    record.revision,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                        .format(Date(record.created_at)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    stringResource(R.string.skill_detail_page_history_reason, record.reason),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!readOnly) {
                                TextButton(onClick = { onRestore(record) }) {
                                    Text(stringResource(R.string.skill_detail_page_restore_history))
                                }
                            }
                        }
                        if (index != revisions.lastIndex) HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun FileTree(
    nodes: List<SkillFileNode>,
    depth: Int,
    readOnly: Boolean,
    onOpen: (SkillFile) -> Unit,
    onDelete: (SkillFile) -> Unit,
) {
    nodes.fastForEach { node ->
        when (node) {
            is SkillFileNode.FileNode -> FileItem(
                skillFile = node.skillFile,
                depth = depth,
                readOnly = readOnly,
                onOpen = { onOpen(node.skillFile) },
                onDelete = { onDelete(node.skillFile) },
            )

            is SkillFileNode.DirNode -> DirItem(
                node = node,
                depth = depth,
                readOnly = readOnly,
                onOpen = onOpen,
                onDelete = onDelete,
            )
        }
    }
}

private val TreeIndent = 20.dp

@Composable
private fun FileItem(
    skillFile: SkillFile,
    depth: Int,
    readOnly: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val deletable = !readOnly && skillFile.relativePath != "SKILL.md"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .heightIn(min = 60.dp)
            .padding(start = 12.dp + TreeIndent * depth, end = if (deletable) 4.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardGroupIcon(HugeIcons.File02)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = skillFile.name,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${skillFile.size.fileSizeToString()} · ${if (skillFile.isText) "TXT" else "BIN"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (deletable) {
            ItemActionMenu(
                actions = listOf(
                    ItemAction(
                        text = stringResource(R.string.delete),
                        icon = HugeIcons.Delete01,
                        destructive = true,
                        onClick = onDelete,
                    ),
                )
            )
        }
    }
}

@Composable
private fun DirItem(
    node: SkillFileNode.DirNode,
    depth: Int,
    readOnly: Boolean,
    onOpen: (SkillFile) -> Unit,
    onDelete: (SkillFile) -> Unit,
) {
    var expanded by rememberSaveable(node.relativePath) { mutableStateOf(false) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
    )

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .heightIn(min = 56.dp)
                .padding(start = 12.dp + TreeIndent * depth, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardGroupIcon(
                icon = if (expanded) HugeIcons.FolderOpen else HugeIcons.Folder01,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                text = node.name,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            )
            Icon(
                imageVector = HugeIcons.ArrowDown01,
                contentDescription = null,
                modifier = Modifier
                    .size(20.dp)
                    .rotate(arrowRotation),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column {
                FileTree(
                    nodes = node.children,
                    depth = depth + 1,
                    readOnly = readOnly,
                    onOpen = onOpen,
                    onDelete = onDelete,
                )
            }
        }
    }
}

@Composable
private fun EditFileDialog(
    skillFile: SkillFile,
    initialContent: String,
    readOnly: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var content by remember(skillFile.relativePath, initialContent) { mutableStateOf(initialContent) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(skillFile.relativePath, fontFamily = FontFamily.Monospace, maxLines = 2) },
        text = {
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                readOnly = readOnly,
                label = { Text(stringResource(R.string.skill_detail_page_content)) },
                minLines = 10,
                maxLines = 20,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            if (readOnly) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.skill_detail_page_close)) }
            } else {
                TextButton(onClick = { onConfirm(content) }) {
                    Text(stringResource(R.string.skill_detail_page_save))
                }
            }
        },
        dismissButton = {
            if (!readOnly) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun BinaryPreviewDialog(
    skillFile: SkillFile,
    preview: SkillFilePreview.Binary,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(skillFile.relativePath, fontFamily = FontFamily.Monospace, maxLines = 2) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.skill_detail_page_binary_size, preview.size.fileSizeToString()),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (preview.imageFile != null && preview.imageFile.exists()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        AsyncImage(
                            model = preview.imageFile,
                            contentDescription = stringResource(R.string.skill_detail_page_image_preview),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp)
                                .padding(8.dp),
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.skill_detail_page_no_preview),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    stringResource(R.string.skill_detail_page_binary_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.skill_detail_page_close)) }
        },
    )
}

@Composable
private fun AddFileDialog(
    onDismiss: () -> Unit,
    onConfirm: (fileName: String, content: String) -> Unit,
) {
    var fileName by rememberSaveable { mutableStateOf("") }
    var content by rememberSaveable { mutableStateOf("") }
    val fileNameError = fileName.isNotBlank() && (
        fileName.contains('\\') ||
            fileName.split('/').any { it.isBlank() || it == "." || it == ".." }
        )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.skill_detail_page_new_file)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text(stringResource(R.string.skill_detail_page_file_name)) },
                    placeholder = { Text("examples/basic.md", fontFamily = FontFamily.Monospace) },
                    supportingText = {
                        if (fileNameError) Text(
                            stringResource(R.string.skill_detail_page_file_name_invalid),
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    isError = fileNameError,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text(stringResource(R.string.skill_detail_page_content)) },
                    minLines = 6,
                    maxLines = 14,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(fileName.trim(), content) },
                enabled = fileName.isNotBlank() && !fileNameError,
            ) {
                Text(stringResource(R.string.skill_detail_page_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun CopySkillDialog(
    skill: SkillMetadata,
    onDismiss: () -> Unit,
    onConfirm: (targetName: String, description: String) -> Unit,
) {
    val defaultName = remember(skill.name) {
        val candidate = "${skill.name}-copy"
        if (candidate.length <= 64) candidate else skill.name.take(58) + "-copy"
    }
    var targetName by rememberSaveable(skill.name) { mutableStateOf(defaultName) }
    var description by rememberSaveable(skill.name) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.skill_detail_page_copy_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = targetName,
                    onValueChange = { targetName = it },
                    label = { Text(stringResource(R.string.skill_detail_page_copy_name_label)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.skill_detail_page_copy_description_label)) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(targetName.trim(), description.trim()) },
                enabled = targetName.isNotBlank() && targetName.trim() == targetName,
            ) {
                Text(stringResource(R.string.skill_detail_page_copy_skill))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
