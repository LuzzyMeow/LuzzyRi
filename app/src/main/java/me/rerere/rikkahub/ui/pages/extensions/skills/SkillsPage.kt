package me.rerere.rikkahub.ui.pages.extensions.skills

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Download01
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.hugeicons.stroke.Puzzle
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.skills.InvalidSkillDir
import me.rerere.rikkahub.data.skills.InvalidSkillReason
import me.rerere.rikkahub.data.skills.SkillDocumentValidator
import me.rerere.rikkahub.data.skills.SkillFrontmatterParser
import me.rerere.rikkahub.data.skills.SkillImportConflictPolicy
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.data.skills.SkillOrigins
import me.rerere.rikkahub.data.skills.SkillValidationError
import me.rerere.rikkahub.data.skills.SkillValidationException
import me.rerere.rikkahub.data.skills.SkillValidator
import me.rerere.rikkahub.data.skills.normalizeMetadataMap
import me.rerere.rikkahub.ui.components.ai.ExtensionEmptyState
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.Tag
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.fileSizeToString
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.androidx.compose.koinViewModel

@Composable
fun SkillsPage() {
    val navController = LocalNavController.current
    val vm = koinViewModel<SkillsVM>()
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val loadedState = uiState as? SkillsUiState.Loaded
    val skills = loadedState?.skills.orEmpty()
    val invalidSkillDirs = loadedState?.invalidSkillDirs.orEmpty()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val toaster = LocalToaster.current
    val context = LocalContext.current
    var showImportSheet by rememberSaveable { mutableStateOf(false) }
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var showImportDialog by rememberSaveable { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SkillMetadata?>(null) }
    var invalidDeleteTarget by remember { mutableStateOf<InvalidSkillDir?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var originFilter by rememberSaveable { mutableStateOf("all") }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var conflictPolicy by rememberSaveable { mutableStateOf(SkillImportConflictPolicy.REJECT) }

    val allTags = remember(skills) {
        skills.flatMap { it.tags }.map { it.trim() }.filter(String::isNotEmpty).distinct().sorted()
    }
    val filteredInvalidSkillDirs = remember(invalidSkillDirs, searchQuery) {
        invalidSkillDirs.filter { it.dirName.contains(searchQuery, ignoreCase = true) }
    }
    val filteredSkills = remember(skills, searchQuery, originFilter, selectedTag) {
        skills.filter { skill ->
            val matchesSearch = searchQuery.isBlank() ||
                skill.name.contains(searchQuery, ignoreCase = true) ||
                skill.description.contains(searchQuery, ignoreCase = true) ||
                skill.tags.any { it.contains(searchQuery, ignoreCase = true) } ||
                skill.category?.contains(searchQuery, ignoreCase = true) == true
            val matchesOrigin = when (originFilter) {
                SkillOrigins.BUILTIN -> skill.origin == SkillOrigins.BUILTIN
                SkillOrigins.USER -> skill.origin == SkillOrigins.USER
                SkillOrigins.IMPORT -> skill.origin == SkillOrigins.IMPORT
                else -> true
            }
            val matchesTag = selectedTag == null || selectedTag in skill.tags
            matchesSearch && matchesOrigin && matchesTag
        }
    }
    val fileImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        vm.importSkillFromFile(uri, conflictPolicy) { success, message ->
            if (success) {
                toaster.show(context.getString(R.string.skills_page_import_success, message))
            } else {
                toaster.show(context.getString(R.string.skills_page_import_failed, message))
            }
        }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.skills_page_title)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showImportSheet = true }) {
                Icon(HugeIcons.Add01, contentDescription = null)
            }
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 16.dp,
                bottom = 16.dp + 72.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val state = uiState) {
                SkillsUiState.Loading -> {
                    item(key = "skills_loading") {
                        SkillsLoadingState()
                    }
                }

                is SkillsUiState.Failed -> {
                    item(key = "skills_load_failed") {
                        ExtensionEmptyState(
                            message = stringResource(R.string.skills_page_load_failed),
                            description = state.message,
                            buttonText = stringResource(R.string.skills_page_load_retry),
                            onAction = vm::retry,
                            icon = HugeIcons.Alert01,
                        )
                    }
                }

                is SkillsUiState.Loaded -> {
                    val refreshError = state.refreshError
                    if (refreshError != null) {
                        item(key = "skills_refresh_error") {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.skills_page_refresh_failed, refreshError),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = vm::retry) {
                                        Text(stringResource(R.string.skills_page_load_retry))
                                    }
                                }
                            }
                        }
                    }
                    if (state.skills.isEmpty()) {
                        if (refreshError == null) {
                            item(key = "skills_empty") {
                                ExtensionEmptyState(
                                    message = stringResource(R.string.skills_page_empty_title),
                                    description = stringResource(R.string.skills_page_empty_hint),
                                    icon = HugeIcons.Puzzle,
                                )
                            }
                        }
                    } else {
                        item(key = "search") {
                            TextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text(stringResource(R.string.skills_page_search_placeholder)) },
                                leadingIcon = {
                                    Icon(HugeIcons.Search01, contentDescription = null)
                                },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(HugeIcons.Cancel01, contentDescription = stringResource(R.string.skills_page_clear_search))
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = CircleShape,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                ),
                            )
                        }

                        item(key = "filters") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilterChip(
                                        selected = originFilter == "all",
                                        onClick = { originFilter = "all" },
                                        label = { Text(stringResource(R.string.skill_list_filter_all)) },
                                    )
                                    FilterChip(
                                        selected = originFilter == SkillOrigins.BUILTIN,
                                        onClick = { originFilter = SkillOrigins.BUILTIN },
                                        label = { Text(stringResource(R.string.skill_list_filter_builtin)) },
                                    )
                                    FilterChip(
                                        selected = originFilter == SkillOrigins.USER,
                                        onClick = { originFilter = SkillOrigins.USER },
                                        label = { Text(stringResource(R.string.skill_list_filter_user)) },
                                    )
                                    FilterChip(
                                        selected = originFilter == SkillOrigins.IMPORT,
                                        onClick = { originFilter = SkillOrigins.IMPORT },
                                        label = { Text(stringResource(R.string.skill_list_filter_import)) },
                                    )
                                }
                                if (allTags.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        FilterChip(
                                            selected = selectedTag == null,
                                            onClick = { selectedTag = null },
                                            label = { Text(stringResource(R.string.skill_list_filter_tags)) },
                                        )
                                        allTags.forEach { tag ->
                                            FilterChip(
                                                selected = selectedTag == tag,
                                                onClick = { selectedTag = if (selectedTag == tag) null else tag },
                                                label = { Text(tag, maxLines = 1) },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (filteredSkills.isEmpty()) {
                            item(key = "no_result") {
                                Text(
                                    text = stringResource(R.string.skills_page_search_no_result),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 32.dp),
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }

                        items(filteredSkills, key = { it.skillDir.absolutePath }) { skill ->
                            SkillCard(
                                skill = skill,
                                onClick = { navController.navigate(Screen.SkillDetail(skill.name)) },
                                onDelete = { deleteTarget = skill },
                            )
                        }
                    }

                    if (filteredInvalidSkillDirs.isNotEmpty()) {
                        item(key = "invalid_skill_dirs") {
                            InvalidSkillDirsGroup(
                                dirs = filteredInvalidSkillDirs,
                                onDelete = { invalidDeleteTarget = it },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showImportSheet) {
        SkillImportSheet(
            conflictPolicy = conflictPolicy,
            onConflictPolicyChange = { conflictPolicy = it },
            onDismiss = { showImportSheet = false },
            onAddManually = {
                showImportSheet = false
                showAddSheet = true
            },
            onImportFromFile = {
                showImportSheet = false
                fileImportLauncher.launch(
                    arrayOf(
                        "text/*",
                        "application/zip",
                        "application/x-zip-compressed",
                        "application/octet-stream",
                    )
                )
            },
            onImportFromGitHub = {
                showImportSheet = false
                showImportDialog = true
            },
        )
    }

    if (showAddSheet) {
        SkillEditorSheet(
            onDismiss = { showAddSheet = false },
            onConfirm = { name, content ->
                vm.saveSkill(name, content, SkillImportConflictPolicy.REJECT) { success ->
                    showAddSheet = false
                    if (success) {
                        toaster.show(context.getString(R.string.skills_page_import_success, name))
                    } else {
                        toaster.show(context.getString(R.string.skills_page_save_failed))
                    }
                }
            },
        )
    }

    if (showImportDialog) {
        ImportSkillDialog(
            onDismiss = { showImportDialog = false },
            onConfirm = { repoUrl ->
                vm.importSkillFromGitHub(repoUrl, conflictPolicy) { success, message ->
                    showImportDialog = false
                    if (success) {
                        toaster.show(context.getString(R.string.skills_page_import_success, message))
                    } else {
                        toaster.show(context.getString(R.string.skills_page_import_failed, message))
                    }
                }
            },
        )
    }

    RikkaConfirmDialog(
        show = deleteTarget != null,
        title = stringResource(R.string.skills_page_delete_title),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            deleteTarget?.let { vm.deleteSkill(it) }
            deleteTarget = null
        },
        onDismiss = { deleteTarget = null },
    ) {
        Text(stringResource(R.string.skills_page_delete_message, deleteTarget?.name ?: ""))
    }

    RikkaConfirmDialog(
        show = invalidDeleteTarget != null,
        title = stringResource(R.string.skills_page_delete_dir_title),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            invalidDeleteTarget?.let { vm.deleteInvalidSkillDir(it.dirName) }
            invalidDeleteTarget = null
        },
        onDismiss = { invalidDeleteTarget = null },
    ) {
        Text(stringResource(R.string.skills_page_delete_dir_message, invalidDeleteTarget?.dirName.orEmpty()))
    }
}

@Composable
private fun invalidSkillReasonText(reason: InvalidSkillReason): String = stringResource(
    when (reason) {
        InvalidSkillReason.MissingSkillMd -> R.string.skills_page_invalid_reason_missing_skill_md
        InvalidSkillReason.MissingName -> R.string.skills_page_invalid_reason_missing_name
        InvalidSkillReason.MissingDescription -> R.string.skills_page_invalid_reason_missing_description
        InvalidSkillReason.ReadFailed -> R.string.skills_page_invalid_reason_read_failed
    }
)

@get:StringRes
internal val SkillValidationError.messageRes: Int
    get() = when (this) {
        SkillValidationError.MissingName -> R.string.skills_page_name_error
        SkillValidationError.NameHasSurroundingWhitespace -> R.string.skills_page_name_whitespace_error
        SkillValidationError.NameTooLong -> R.string.skills_page_name_too_long_error
        SkillValidationError.NameStartsWithDot -> R.string.skills_page_name_dot_error
        SkillValidationError.NameHasInvalidChars -> R.string.skills_page_name_invalid_chars_error
        SkillValidationError.MissingDescription -> R.string.skills_page_description_error
    }

internal val SkillValidationError.formatArgs: Array<Any>
    get() = if (this == SkillValidationError.NameTooLong) arrayOf(SkillValidator.MAX_NAME_LENGTH) else emptyArray()

@Composable
private fun InvalidSkillDirsGroup(
    dirs: List<InvalidSkillDir>,
    onDelete: (InvalidSkillDir) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.skills_page_invalid_dirs_title)) }) {
        dirs.forEach { dir ->
            item(
                leadingContent = {
                    CardGroupIcon(
                        icon = HugeIcons.Alert01,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                },
                headlineContent = {
                    Text(dir.dirName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                supportingContent = { Text(invalidSkillReasonText(dir.reason)) },
                trailingContent = {
                    ItemActionMenu(
                        actions = listOf(
                            ItemAction(
                                text = stringResource(R.string.delete),
                                icon = HugeIcons.Delete01,
                                destructive = true,
                                onClick = { onDelete(dir) },
                            ),
                        )
                    )
                },
            )
        }
    }
}

@Composable
private fun SkillsLoadingState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularWavyProgressIndicator()
        Text(
            text = stringResource(R.string.skills_page_loading_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.skills_page_loading_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SkillCard(
    skill: SkillMetadata,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = if (skill.builtin) 16.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardGroupIcon(HugeIcons.Puzzle)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = skill.name,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    skill.version?.takeIf { it.isNotBlank() }?.let {
                        Tag {
                            Text(stringResource(R.string.skill_list_version, it))
                        }
                    }
                    if (skill.builtin) {
                        Tag { Text(stringResource(R.string.skills_page_builtin_tag)) }
                    } else if (skill.origin == SkillOrigins.IMPORT) {
                        Tag { Text(stringResource(R.string.skill_list_origin_import)) }
                    }
                }
                Text(
                    text = skill.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.skill_list_file_stats,
                        skill.fileCount,
                        skill.totalBytes.fileSizeToString(),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (skill.tags.isNotEmpty()) {
                    Text(
                        text = skill.tags.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!skill.compatibility.isNullOrBlank()) {
                    Text(
                        text = skill.compatibility,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            if (!skill.builtin) {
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
}

@Composable
private fun SkillImportSheet(
    conflictPolicy: SkillImportConflictPolicy,
    onConflictPolicyChange: (SkillImportConflictPolicy) -> Unit,
    onDismiss: () -> Unit,
    onAddManually: () -> Unit,
    onImportFromFile: () -> Unit,
    onImportFromGitHub: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.skills_page_add_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
            CardGroup {
                item(
                    onClick = onAddManually,
                    headlineContent = { Text(stringResource(R.string.skills_page_add_manually)) },
                    leadingContent = { CardGroupIcon(HugeIcons.Add01) },
                )
                item(
                    onClick = onImportFromFile,
                    headlineContent = { Text(stringResource(R.string.skills_page_import_from_file)) },
                    leadingContent = { CardGroupIcon(HugeIcons.FileImport) },
                )
                item(
                    onClick = onImportFromGitHub,
                    headlineContent = { Text(stringResource(R.string.skills_page_import_from_github)) },
                    leadingContent = { CardGroupIcon(HugeIcons.Download01) },
                )
            }
            Text(
                text = stringResource(R.string.skill_import_conflict_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 8.dp, start = 8.dp),
            )
            Text(
                text = stringResource(R.string.skill_import_conflict_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = conflictPolicy == SkillImportConflictPolicy.REJECT,
                    onClick = { onConflictPolicyChange(SkillImportConflictPolicy.REJECT) },
                    label = { Text(stringResource(R.string.skill_import_conflict_reject)) },
                )
                FilterChip(
                    selected = conflictPolicy == SkillImportConflictPolicy.OVERWRITE,
                    onClick = { onConflictPolicyChange(SkillImportConflictPolicy.OVERWRITE) },
                    label = { Text(stringResource(R.string.skill_import_conflict_overwrite)) },
                )
                FilterChip(
                    selected = conflictPolicy == SkillImportConflictPolicy.RENAME,
                    onClick = { onConflictPolicyChange(SkillImportConflictPolicy.RENAME) },
                    label = { Text(stringResource(R.string.skill_import_conflict_rename)) },
                )
            }
        }
    }
}

@Composable
private fun SkillEditorSheet(
    onDismiss: () -> Unit,
    onConfirm: (name: String, content: String) -> Unit,
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var license by rememberSaveable { mutableStateOf("") }
    var compatibility by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var tagsText by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var metadata by remember { mutableStateOf<Map<String, Any?>>(emptyMap()) }
    var rawContent by remember { mutableStateOf("") }
    var rawDirty by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }

    fun buildStructuredContent(): String {
        val values = linkedMapOf<String, Any?>(
            "name" to name.trim(),
            "description" to description.trim(),
        )
        license.trim().takeIf { it.isNotEmpty() }?.let { values["license"] = it }
        compatibility.trim().takeIf { it.isNotEmpty() }?.let { values["compatibility"] = it }
        category.trim().takeIf { it.isNotEmpty() }?.let { values["category"] = it }
        tagsText.split(',', '，').map { it.trim() }.filter(String::isNotEmpty).distinct()
            .takeIf { it.isNotEmpty() }
            ?.let { values["tags"] = it }
        metadata.takeIf { it.isNotEmpty() }?.let { values["metadata"] = it }
        return SkillFrontmatterParser.compose(values, body)
    }

    fun selectTab(next: Int) {
        if (tab == 3 && next != 3 && rawDirty) {
            val frontmatter = SkillFrontmatterParser.parse(rawContent)
            val parsedName = frontmatter["name"]
            if (parsedName.isNullOrBlank()) {
                formError = context.getString(
                    R.string.skill_editor_invalid_frontmatter,
                    context.getString(R.string.skill_editor_required_name),
                )
                return
            }
            name = parsedName
            description = frontmatter["description"].orEmpty()
            license = frontmatter["license"].orEmpty()
            compatibility = frontmatter["compatibility"].orEmpty()
            category = frontmatter["category"].orEmpty()
            tagsText = frontmatter.getStringList("tags").joinToString(", ")
            metadata = normalizeMetadataMap(frontmatter.raw("metadata") as? Map<*, *>)
            body = SkillFrontmatterParser.extractBody(rawContent)
            rawDirty = false
        }
        if (next == 3 && !rawDirty) {
            rawContent = buildStructuredContent()
        }
        formError = null
        tab = next
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.skill_editor_title_add),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    R.string.skill_editor_tab_basic,
                    R.string.skill_editor_tab_metadata,
                    R.string.skill_editor_tab_body,
                    R.string.skill_editor_tab_raw,
                ).forEachIndexed { index, labelRes ->
                    FilterChip(
                        selected = tab == index,
                        onClick = { selectTab(index) },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }
            when (tab) {
                0 -> {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.skill_editor_field_name)) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text(stringResource(R.string.skill_editor_field_description)) },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = license,
                        onValueChange = { license = it },
                        label = { Text(stringResource(R.string.skill_editor_field_license)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = compatibility,
                        onValueChange = { compatibility = it },
                        label = { Text(stringResource(R.string.skill_editor_field_compatibility)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text(stringResource(R.string.skill_editor_field_category)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = tagsText,
                        onValueChange = { tagsText = it },
                        label = { Text(stringResource(R.string.skill_editor_field_tags)) },
                        supportingText = { Text(stringResource(R.string.skill_editor_tags_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                1 -> {
                    Text(
                        text = stringResource(R.string.skill_editor_raw_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    MetadataTreeEditor(
                        metadata = metadata,
                        onMetadataChange = { metadata = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                2 -> {
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text(stringResource(R.string.skill_editor_field_body)) },
                        minLines = 8,
                        maxLines = 18,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                else -> {
                    Text(
                        text = stringResource(R.string.skill_editor_raw_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = rawContent,
                        onValueChange = {
                            rawContent = it
                            rawDirty = true
                            formError = null
                        },
                        label = { Text(stringResource(R.string.skill_editor_field_raw)) },
                        minLines = 14,
                        maxLines = 24,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            formError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
                TextButton(onClick = {
                    val content = if (tab == 3 || rawDirty) rawContent else buildStructuredContent()
                    val validation = SkillDocumentValidator.inspect(content)
                    if (!validation.valid || validation.name.isNullOrBlank()) {
                        val reason = validation.issues.firstOrNull()
                            ?.message
                            ?: context.getString(R.string.skill_editor_required_name)
                        formError = context.getString(R.string.skill_editor_invalid_frontmatter, reason)
                        return@TextButton
                    }
                    if (validation.description.isNullOrBlank()) {
                        formError = context.getString(R.string.skill_editor_required_description)
                        return@TextButton
                    }
                    onConfirm(validation.name, content)
                }) {
                    Text(stringResource(R.string.skill_editor_save))
                }
            }
        }
    }
}

@Composable
private fun ImportSkillDialog(
    onDismiss: () -> Unit,
    onConfirm: (repoUrl: String) -> Unit,
) {
    var url by rememberSaveable { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        title = { Text(stringResource(R.string.skills_page_import_from_github)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.skills_page_import_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.skills_page_repo_url_label)) },
                    placeholder = { Text("https://github.com/owner/repo", fontFamily = FontFamily.Monospace) },
                    supportingText = { Text(stringResource(R.string.skills_page_repo_url_hint)) },
                    singleLine = true,
                    enabled = !loading,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (loading) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularWavyProgressIndicator(modifier = Modifier.size(16.dp))
                        Text(
                            stringResource(R.string.skills_page_downloading),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    loading = true
                    onConfirm(url)
                },
                enabled = url.isNotBlank() && !loading,
            ) {
                Text(stringResource(R.string.skills_page_import_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !loading) { Text(stringResource(R.string.cancel)) }
        },
    )
}
