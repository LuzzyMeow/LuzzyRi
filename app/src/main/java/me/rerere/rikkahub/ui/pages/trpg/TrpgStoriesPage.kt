package me.rerere.rikkahub.ui.pages.trpg

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.trpg.repository.TrpgContentRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgStorySummary
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.StudioPageSurface
import me.rerere.rikkahub.ui.components.ui.StudioSectionHeading
import me.rerere.rikkahub.ui.components.ui.StudioStatusPanel
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.utils.plus
import org.koin.compose.koinInject

@Composable
fun TrpgStoriesPage() {
    val repository: TrpgContentRepository = koinInject()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    var stories by remember { mutableStateOf<List<TrpgStorySummary>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<TrpgStorySummary?>(null) }

    LaunchedEffect(refreshKey) {
        runCatching {
            repository.ensureStarterScenario()
            stories = repository.listStories()
        }.onFailure { error = it.message }
    }

    TrpgChatScaffold(
        title = stringResource(R.string.trpg_story_library),
        subtitle = "${stories.size} 张故事卡 · 校验、预览并发布修订",
        actions = {
            IconButton(onClick = { showCreate = true }) {
                Icon(HugeIcons.Add01, contentDescription = stringResource(R.string.trpg_story_new))
            }
        },
    ) { innerPadding, _ ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item("stories-intro") {
                StudioPageSurface {
                    Text(
                        stringResource(R.string.trpg_story_library_desc_long),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (error != null) {
                item("stories-error") {
                    StudioPageSurface {
                        StudioStatusPanel(
                            stringResource(R.string.trpg_error_title),
                            error,
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
            if (stories.isEmpty()) {
                item("stories-empty") {
                    StudioPageSurface {
                        StudioStatusPanel(stringResource(R.string.trpg_no_stories), stringResource(R.string.trpg_no_stories_desc))
                    }
                }
            } else {
                items(stories, key = { it.card.storyCardId }) { story ->
                    StudioPageSurface {
                        StoryCard(
                            story = story,
                            onOpen = { navController.navigate(Screen.TrpgStoryEdit(story.card.storyCardId)) },
                            onDelete = { deleteTarget = story },
                        )
                    }
                }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text(stringResource(R.string.trpg_story_new)) },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    label = { Text(stringResource(R.string.trpg_story_title_label)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val title = newTitle.trim()
                        if (title.isBlank()) return@TextButton
                        scope.launch {
                            runCatching { repository.createStoryDraft(title) }
                                .onSuccess { id ->
                                    showCreate = false
                                    newTitle = ""
                                    navController.navigate(Screen.TrpgStoryEdit(id))
                                }
                                .onFailure { error = it.message }
                        }
                    },
                ) { Text(stringResource(R.string.trpg_story_create)) }
            },
            dismissButton = {
                TextButton(onClick = { showCreate = false }) { Text(stringResource(R.string.trpg_cancel)) }
            },
        )
    }
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.trpg_story_delete_title)) },
            text = { Text(stringResource(R.string.trpg_story_delete_desc, target.card.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            runCatching { repository.deleteStory(target.card.storyCardId) }
                                .onFailure { error = it.message }
                            refreshKey += 1
                        }
                    },
                ) { Text(stringResource(R.string.trpg_story_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.trpg_cancel)) }
            },
        )
    }
}

@Composable
private fun StoryCard(
    story: TrpgStorySummary,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    story.card.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FilterChip(
                    selected = false,
                    onClick = {},
                    label = {
                        Text(
                            when (story.card.status) {
                                "PUBLISHED" -> if (story.revision?.status == "DRAFT") "已发布 · 有草稿" else "已发布"
                                "ARCHIVED" -> "已归档"
                                else -> "草稿"
                            }
                        )
                    },
                )
            }
            val definition = story.definition
            if (definition != null) {
                Text(
                    definition.opening,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(
                        R.string.trpg_story_stats,
                        definition.chapters.size,
                        definition.locations.size,
                        definition.endings.size,
                        story.saveCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onOpen) {
                    Icon(HugeIcons.Edit01, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text(stringResource(R.string.trpg_story_edit))
                }
                TextButton(onClick = onDelete, enabled = story.saveCount == 0) {
                    Icon(HugeIcons.Delete01, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text(stringResource(R.string.trpg_delete))
                }
            }
        }
    }
}
