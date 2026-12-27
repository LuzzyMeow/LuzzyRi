package me.rerere.rikkahub.ui.pages.trpg

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.trpg.domain.Difficulty
import me.rerere.rikkahub.data.trpg.repository.TrpgContentRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgPcSummary
import me.rerere.rikkahub.data.trpg.repository.TrpgStorySummary
import me.rerere.rikkahub.ui.components.ui.StudioHeading
import me.rerere.rikkahub.ui.components.ui.StudioSectionHeading
import me.rerere.rikkahub.ui.components.ui.StudioStatusPanel
import me.rerere.rikkahub.ui.context.LocalNavController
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
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item("new-save-story-heading") { StudioSectionHeading("01   " + stringResource(R.string.trpg_pick_story)) }
            if (stories.isEmpty()) {
                item("new-save-no-story") {
                    StudioStatusPanel(stringResource(R.string.trpg_no_stories), stringResource(R.string.trpg_no_stories_desc)) {
                        Button(onClick = { navController.navigate(Screen.TrpgStories) }) {
                            Text(stringResource(R.string.trpg_story_library))
                        }
                    }
                }
            } else {
                items(stories, key = { "story-${it.card.storyCardId}" }) { story ->
                    SaveOptionRow(
                        title = story.card.title,
                        subtitle = story.definition?.opening.orEmpty(),
                        meta = stringResource(R.string.trpg_story_meta, story.saveCount, story.revision?.revision ?: 0),
                        selected = storyId == story.card.storyCardId,
                        onClick = { storyId = story.card.storyCardId },
                    )
                }
            }
            item("new-save-pc-heading") { StudioSectionHeading("02   " + stringResource(R.string.trpg_pick_pc)) }
            if (pcs.isEmpty()) {
                item("new-save-no-pc") {
                    StudioStatusPanel(stringResource(R.string.trpg_no_pcs), stringResource(R.string.trpg_no_pcs_desc)) {
                        Button(onClick = { navController.navigate(Screen.TrpgPcNew) }) {
                            Text(stringResource(R.string.trpg_create_pc))
                        }
                    }
                }
            } else {
                items(pcs, key = { "pc-${it.pc.pcId}" }) { pc ->
                    SaveOptionRow(
                        title = pc.pc.name,
                        subtitle = "${professionDisplayName(pc.pc.professionId)} · Lv.${pc.level}",
                        meta = "余额 ${"%.1f".format(pc.balanceUnits / 4.0)} GP",
                        selected = pcId == pc.pc.pcId,
                        onClick = { pcId = pc.pc.pcId },
                    )
                }
            }
            item("new-save-difficulty") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioSectionHeading("03   " + stringResource(R.string.trpg_pick_difficulty))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            if (error != null) {
                item("new-save-error") {
                    StudioStatusPanel(
                        stringResource(R.string.trpg_error_title),
                        error,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            item("new-save-submit") {
                val selectedStory = stories.firstOrNull { it.card.storyCardId == storyId }
                val selectedPc = pcs.firstOrNull { it.pc.pcId == pcId }
                Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider()
                    StudioHeading(
                        title = selectedStory?.card?.title ?: stringResource(R.string.trpg_pick_story),
                        description = (selectedPc?.pc?.name ?: stringResource(R.string.trpg_pick_pc)) + "  ·  " + difficulty.label(),
                    )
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
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(if (busy) stringResource(R.string.trpg_creating) else stringResource(R.string.trpg_create_save))
                    }
                }
            }
        }
    }
}

@Composable
private fun SaveOptionRow(
    title: String,
    subtitle: String,
    meta: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier.fillMaxWidth()
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                Text(meta, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

internal fun Difficulty.label(): String = when (this) {
    Difficulty.EASY -> "轻松"
    Difficulty.STANDARD -> "标准"
    Difficulty.HARD -> "艰难"
}
