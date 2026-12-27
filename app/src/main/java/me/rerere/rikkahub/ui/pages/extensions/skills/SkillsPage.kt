package me.rerere.rikkahub.ui.pages.extensions.skills

import androidx.compose.foundation.layout.FlowRow
import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import me.rerere.rikkahub.ui.components.ui.ReadingScaffold
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Puzzle
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.skills.InvalidSkillDir
import me.rerere.rikkahub.data.skills.InvalidSkillReason
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.ui.components.ai.ExtensionEmptyState
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.Tag
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.utils.fileSizeToString
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.androidx.compose.koinViewModel

private fun skillCategoryLabel(skill: SkillMetadata, uncategorized: String): String =
    skill.category?.trim()?.takeIf { it.isNotEmpty() } ?: uncategorized

@Composable
fun SkillsPage() {
    val navController = LocalNavController.current
    val vm = koinViewModel<SkillsVM>()
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val loadedState = uiState as? SkillsUiState.Loaded
    val skills = loadedState?.skills.orEmpty()
    val invalidSkillDirs = loadedState?.invalidSkillDirs.orEmpty()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val uncategorized = stringResource(R.string.skill_list_filter_uncategorized)
    var deleteTarget by remember { mutableStateOf<SkillMetadata?>(null) }
    var invalidDeleteTarget by remember { mutableStateOf<InvalidSkillDir?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }

    val allCategories = remember(skills, uncategorized) {
        skills.map { skillCategoryLabel(it, uncategorized) }.distinct().sortedWith(
            compareBy<String> { it == uncategorized }.thenBy { it.lowercase() }
        )
    }
    val allTags = remember(skills) {
        skills.flatMap { it.tags }.map { it.trim() }.filter(String::isNotEmpty).distinct().sorted()
    }
    val filteredInvalidSkillDirs = remember(invalidSkillDirs, searchQuery) {
        invalidSkillDirs.filter { it.dirName.contains(searchQuery, ignoreCase = true) }
    }
    val filteredSkills = remember(
        skills,
        searchQuery,
        selectedCategory,
        selectedTag,
        uncategorized,
    ) {
        skills.filter { skill ->
            val category = skillCategoryLabel(skill, uncategorized)
            val matchesSearch = searchQuery.isBlank() ||
                skill.name.contains(searchQuery, ignoreCase = true) ||
                skill.description.contains(searchQuery, ignoreCase = true) ||
                skill.tags.any { it.contains(searchQuery, ignoreCase = true) } ||
                category.contains(searchQuery, ignoreCase = true)
            val matchesCategory = selectedCategory == null || category == selectedCategory
            val matchesTag = selectedTag == null || selectedTag in skill.tags
            matchesSearch && matchesCategory && matchesTag
        }.sortedWith(
            compareBy<SkillMetadata> {
                val category = skillCategoryLabel(it, uncategorized)
                if (category == uncategorized) "\uFFFF" else category.lowercase()
            }.thenBy { it.name.lowercase() }
        )
    }
    val groupedSkills = remember(filteredSkills, uncategorized) {
        filteredSkills.groupBy { skillCategoryLabel(it, uncategorized) }
    }

    ReadingScaffold(
        topBar = {
            ReadingHeader(
                translucent = true,
                title = { Text(stringResource(R.string.skills_page_title)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
            )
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
                bottom = 16.dp,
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
                                            Icon(
                                                HugeIcons.Cancel01,
                                                contentDescription = stringResource(R.string.skills_page_clear_search),
                                            )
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

            item(key = "results") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.reading_skills, filteredSkills.size, groupedSkills.size),
                        style = MaterialTheme.typography.titleMedium)
                    if (selectedCategory != null || selectedTag != null || searchQuery.isNotEmpty()) {
                        TextButton(onClick = { selectedCategory = null; selectedTag = null; searchQuery = "" }) {
                            Text(stringResource(R.string.reading_clear_filters))
                        }
                    }
                }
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
                                        selected = selectedCategory == null,
                                        onClick = { selectedCategory = null },
                                        label = { Text(stringResource(R.string.skill_list_filter_all)) },
                                    )
                                    allCategories.forEach { category ->
                                        FilterChip(
                                            selected = selectedCategory == category,
                                            onClick = {
                                                selectedCategory =
                                                    if (selectedCategory == category) null else category
                                            },
                                            label = { Text(category, maxLines = 1) },
                                        )
                                    }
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
                                                onClick = {
                                                    selectedTag = if (selectedTag == tag) null else tag
                                                },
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
                        } else {
                            groupedSkills.forEach { (category, categorySkills) ->
                                item(key = "category-$category") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = category,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = categorySkills.size.toString(),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                items(categorySkills, key = { it.skillDir.absolutePath }) { skill ->
                                    SkillCard(
                                        skill = skill,
                                        uncategorized = uncategorized,
                                        onClick = { navController.navigate(Screen.SkillDetail(skill.name)) },
                                        onDelete = { deleteTarget = skill },
                                    )
                                }
                            }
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
    uncategorized: String,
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
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FlowRow(
                    itemVerticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = skill.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    skill.version?.takeIf { it.isNotBlank() }?.let {
                        Tag {
                            Text(stringResource(R.string.skill_list_version, it))
                        }
                    }
                }
                FlowRow(
                    itemVerticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Tag {
                        Text(skillCategoryLabel(skill, uncategorized))
                    }
                    if (skill.builtin) {
                        Tag { Text(stringResource(R.string.skills_page_builtin_tag)) }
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
                        maxLines = 2,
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
