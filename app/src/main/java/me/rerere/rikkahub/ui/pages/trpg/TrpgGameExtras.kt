package me.rerere.rikkahub.ui.pages.trpg

import androidx.compose.runtime.key
import me.rerere.rikkahub.data.trpg.repository.TrpgCommittedTurnView
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.TextButton
import me.rerere.rikkahub.ui.components.ui.ReadingSheet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Dice
import me.rerere.hugeicons.stroke.UserCircle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.TrpgMemoryEntity
import me.rerere.rikkahub.data.trpg.domain.ProjectionV1
import me.rerere.rikkahub.data.trpg.domain.SaveStateV1
import me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1
import me.rerere.rikkahub.data.trpg.repository.TrpgSaveSummary
import me.rerere.rikkahub.data.trpg.rules.PublicOption

/**
 * 游戏选项沿用聊天页「建议回复」的胶囊样式，放在 ChatInput 内部上方，点击直接提交行动。
 */
@Composable
fun TrpgChoiceStrip(
    options: List<PublicOption>,
    enabled: Boolean,
    onChoose: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(options, key = { it.optionId }) { option ->
            Surface(
                onClick = { onChoose(option.optionId) },
                enabled = enabled && option.isAvailable,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp),
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 2.dp,
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (option.needsCheck) {
                        Icon(
                            imageVector = HugeIcons.Dice,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 冒险手记：把地图、技能、背包、任务、线索、人物和记忆收进聊天页风格的面板，
 * 主区域只保留对话，不再用固化的仪表盘打断聊天体验。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrpgAdventureSheet(
    summary: TrpgSaveSummary?,
    state: SaveStateV1,
    projection: ProjectionV1?,
    story: StoryDefinitionV1?,
    turns: List<TrpgCommittedTurnView>,
    hasEarlier: Boolean,
    loadingEarlier: Boolean,
    onLoadEarlier: () -> Unit,
    selectedTab: TrpgPanelTab,
    onSelectTab: (TrpgPanelTab) -> Unit,
    memories: List<TrpgMemoryEntity>,
    memoryNote: String,
    onMemoryNoteChange: (String) -> Unit,
    onAddMemory: () -> Unit,
    onOpenPc: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val tabs = TrpgPanelTab.entries
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val locationLabel = story?.locations?.get(state.locationId) ?: state.locationId
    val chapterLabel = state.activeChapterId?.let { chapterId ->
        story?.chapters?.firstOrNull { it.chapterId == chapterId }?.title ?: chapterId
    } ?: stringResource(R.string.trpg_no_active_chapter)

    ReadingSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.trpg_adventure_sheet),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = listOfNotNull(
                            summary?.pcName,
                            summary?.let {
                                stringResource(R.string.trpg_game_meta, state.playNo, it.storyTitle)
                            },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                summary?.save?.pcId?.let { pcId ->
                    IconButton(onClick = { onOpenPc(pcId) }) {
                        Icon(
                            imageVector = HugeIcons.UserCircle,
                            contentDescription = stringResource(R.string.trpg_open_pc),
                        )
                    }
                }
            }

            Column(Modifier.padding(horizontal = 16.dp)) {
                TrpgStatsRow(state, projection)
            }

            ScrollableTabRow(
                selectedTabIndex = tabs.indexOf(selectedTab).coerceAtLeast(0),
                edgePadding = 12.dp,
                divider = {},
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                tabs.forEach { tab ->
                    Tab(
                        selected = tab == selectedTab,
                        onClick = { onSelectTab(tab) },
                        text = {
                            Text(
                                text = tab.label,
                                maxLines = 1,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        },
                    )
                }
            }

            if (selectedTab == TrpgPanelTab.LOG) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (turns.isEmpty()) item { Text(stringResource(R.string.reading_turns_empty)) }
                    items(turns.asReversed(), key = { it.sequence }) { turn ->
                        val result = turn.result
                        TrpgSectionCard(
                            "#${turn.sequence}  ${result.actionText}",
                            result.facts.joinToString("\n").ifBlank { "—" },
                        )
                    }
                    if (hasEarlier) item {
                        TextButton(onClick = onLoadEarlier, enabled = !loadingEarlier) {
                            Text(stringResource(R.string.trpg_load_older_turns))
                        }
                    }
                }
            } else key(selectedTab) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (selectedTab) {
                    TrpgPanelTab.OVERVIEW -> TrpgOverviewPanel(
                        state = state,
                        projection = projection,
                        story = story,
                        locationLabel = locationLabel,
                        chapterLabel = chapterLabel,
                    )
                    TrpgPanelTab.MAP -> TrpgMapPanel(state, story)
                    TrpgPanelTab.SKILLS -> TrpgSkillsPanel(projection)
                    TrpgPanelTab.INVENTORY -> TrpgInventoryPanel(state, story)
                    TrpgPanelTab.QUESTS -> TrpgQuestsPanel(state, story)
                    TrpgPanelTab.CLUES -> TrpgCluesPanel(state)
                    TrpgPanelTab.CHARACTER -> {
                        TrpgCharacterPanel(projection, summary?.pcName.orEmpty())
                        summary?.save?.pcId?.let { pcId ->
                            FilledTonalButton(
                                onClick = { onOpenPc(pcId) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(HugeIcons.UserCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(
                                    text = stringResource(R.string.trpg_open_pc),
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                    }
                    TrpgPanelTab.MEMORY -> TrpgMemoryPanel(
                        memories = memories,
                        note = memoryNote,
                        onNoteChange = onMemoryNoteChange,
                        onAdd = onAddMemory,
                    )
                    TrpgPanelTab.LOG -> Unit
                }
            }
            }
        }
    }
}
