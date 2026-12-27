package me.rerere.rikkahub.ui.pages.trpg

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.trpg.domain.Difficulty
import me.rerere.rikkahub.data.trpg.repository.TrpgContentRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgPcSummary
import me.rerere.rikkahub.data.trpg.repository.TrpgStorySummary
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.StudioPageSurface
import me.rerere.rikkahub.ui.components.ui.StudioSectionHeading
import me.rerere.rikkahub.ui.components.ui.StudioStatusPanel
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.utils.plus
import org.koin.compose.koinInject

/**
 * New save flow: pick a published story card, pick a persistent PC, pick difficulty.
 * The save itself is created at BASE seq 0 by the repository.
 */
@Composable
fun TrpgNewSavePage() {
    val repository: TrpgContentRepository = koinInject()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    var stories by remember { mutableStateOf<List<TrpgStorySummary>>(emptyList()) }
    var pcs by remember { mutableStateOf<List<TrpgPcSummary>>(emptyList()) }
    var storyId by remember { mutableStateOf<String?>(null) }
    var pcId by remember { mutableStateOf<String?>(null) }
    var difficulty by remember { mutableStateOf(Difficulty.STANDARD) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching {
            repository.ensureStarterScenario()
            stories = repository.listPublishedStories()
            pcs = repository.listPcs().filter { !it.pc.archived }
            storyId = stories.firstOrNull()?.card?.storyCardId
            pcId = pcs.firstOrNull()?.pc?.pcId
        }.onFailure { error = it.message }
    }

    TrpgChatScaffold(
        title = stringResource(R.string.trpg_new_save),
        subtitle = "选择故事卡、持久角色与难度",
    ) { innerPadding, _ ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item("new-save-story-heading") { StudioPageSurface { StudioSectionHeading(stringResource(R.string.trpg_pick_story)) } }
            if (stories.isEmpty()) {
                item("new-save-no-story") {
                    StudioPageSurface {
                        StudioStatusPanel(stringResource(R.string.trpg_no_stories), stringResource(R.string.trpg_no_stories_desc))
                    }
                }
            } else {
                items(stories, key = { "story-${it.card.storyCardId}" }) { story ->
                    StudioPageSurface {
                        SelectableCard(
                            title = story.card.title,
                            subtitle = story.definition?.opening.orEmpty(),
                            meta = stringResource(R.string.trpg_story_meta, story.saveCount, story.revision?.revision ?: 0),
                            selected = storyId == story.card.storyCardId,
                            onClick = { storyId = story.card.storyCardId },
                        )
                    }
                }
            }
            item("new-save-pc-heading") { StudioPageSurface { StudioSectionHeading(stringResource(R.string.trpg_pick_pc)) } }
            if (pcs.isEmpty()) {
                item("new-save-no-pc") {
                    StudioPageSurface {
                        StudioStatusPanel(stringResource(R.string.trpg_no_pcs), stringResource(R.string.trpg_no_pcs_desc)) {
                            Button(onClick = { navController.navigate(Screen.TrpgPcNew) }) {
                                Text(stringResource(R.string.trpg_create_pc))
                            }
                        }
                    }
                }
            } else {
                items(pcs, key = { "pc-${it.pc.pcId}" }) { pc ->
                    StudioPageSurface {
                        SelectableCard(
                            title = pc.pc.name,
                            subtitle = "${professionDisplayName(pc.pc.professionId)} · Lv.${pc.level}",
                            meta = "余额 ${"%.1f".format(pc.balanceUnits / 4.0)} GP",
                            selected = pcId == pc.pc.pcId,
                            onClick = { pcId = pc.pc.pcId },
                        )
                    }
                }
            }
            item("new-save-difficulty") {
                StudioPageSurface {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioSectionHeading(stringResource(R.string.trpg_pick_difficulty))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Difficulty.entries.forEach { option ->
                                FilterChip(
                                    selected = difficulty == option,
                                    onClick = { difficulty = option },
                                    label = { Text(option.label()) },
                                )
                            }
                        }
                    }
                }
            }
            if (error != null) {
                item("new-save-error") {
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
            item("new-save-submit") {
                StudioPageSurface {
                    Button(
                        onClick = {
                            val story = storyId ?: return@Button
                            val pc = pcId ?: return@Button
                            busy = true
                            scope.launch {
                                runCatching { repository.createSave(story, pc, difficulty) }
                                    .onSuccess { saveId -> navController.navigate(Screen.TrpgGame(saveId)) }
                                    .onFailure { error = it.message }
                                busy = false
                            }
                        },
                        enabled = !busy && storyId != null && pcId != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (busy) stringResource(R.string.trpg_creating) else stringResource(R.string.trpg_create_save))
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectableCard(
    title: String,
    subtitle: String,
    meta: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

internal fun Difficulty.label(): String = when (this) {
    Difficulty.EASY -> "轻松"
    Difficulty.STANDARD -> "标准"
    Difficulty.HARD -> "艰难"
}
