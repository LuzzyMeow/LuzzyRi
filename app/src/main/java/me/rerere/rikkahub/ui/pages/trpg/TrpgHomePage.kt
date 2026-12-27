package me.rerere.rikkahub.ui.pages.trpg

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Book01
import me.rerere.hugeicons.stroke.Dice
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.Plus
import me.rerere.hugeicons.stroke.UserCircle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.trpg.repository.TrpgContentRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgPcSummary
import me.rerere.rikkahub.data.trpg.repository.TrpgSaveSummary
import me.rerere.rikkahub.data.trpg.repository.TrpgStorySummary
import me.rerere.rikkahub.ui.components.ui.StudioDestination
import me.rerere.rikkahub.ui.components.ui.StudioPageSurface
import me.rerere.rikkahub.ui.components.ui.StudioSectionHeading
import me.rerere.rikkahub.ui.components.ui.StudioStatusPanel
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.utils.plus
import org.koin.compose.koinInject

@Composable
fun TrpgHomePage() {
    val contentRepository: TrpgContentRepository = koinInject()
    val navController = LocalNavController.current
    var stories by remember { mutableStateOf<List<TrpgStorySummary>>(emptyList()) }
    var saves by remember { mutableStateOf<List<TrpgSaveSummary>>(emptyList()) }
    var pcs by remember { mutableStateOf<List<TrpgPcSummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshKey) {
        loading = true
        error = null
        runCatching {
            contentRepository.ensureStarterScenario()
            stories = contentRepository.listStories()
            saves = contentRepository.listSaves()
            pcs = contentRepository.listPcs()
        }.onFailure { error = it.message ?: "TRPG_INIT_FAILED" }
        loading = false
    }

    TrpgChatScaffold(
        title = stringResource(R.string.trpg_title),
        subtitle = if (saves.isEmpty()) null else "本地规则引擎 · 已提交回合由本机裁决",
    ) { innerPadding, _ ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item("trpg-hero") {
                TrpgHeroCard(
                    activeSave = saves.maxByOrNull { it.save.updatedAt },
                    onContinue = { saveId -> navController.navigate(Screen.TrpgGame(saveId)) },
                    onCreate = { navController.navigate(Screen.TrpgNewSave) },
                )
            }
            if (loading) {
                item("trpg-loading") {
                    StudioStatusPanel(
                        title = stringResource(R.string.trpg_loading),
                        description = stringResource(R.string.trpg_loading_desc),
                    )
                }
            } else if (error != null) {
                item("trpg-error") {
                    StudioStatusPanel(
                        title = stringResource(R.string.trpg_error_title),
                        description = error,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ) {
                        Button(onClick = { refreshKey += 1 }) { Text(stringResource(R.string.trpg_retry)) }
                    }
                }
            } else {
                item("trpg-saves-heading") { StudioSectionHeading(stringResource(R.string.trpg_saves_title)) }
                if (saves.isEmpty()) {
                    item("trpg-saves-empty") {
                        StudioStatusPanel(
                            title = stringResource(R.string.trpg_no_saves),
                            description = stringResource(R.string.trpg_no_saves_desc),
                        )
                    }
                } else {
                    items(saves, key = { "save-${it.save.saveId}" }) { save ->
                        TrpgSaveCard(save) { navController.navigate(Screen.TrpgGame(save.save.saveId)) }
                    }
                }
                item("trpg-actions") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioDestination(
                            icon = HugeIcons.Plus,
                            title = stringResource(R.string.trpg_new_save),
                            description = stringResource(R.string.trpg_new_save_desc),
                            emphasized = true,
                            onClick = { navController.navigate(Screen.TrpgNewSave) },
                        )
                        StudioDestination(
                            icon = HugeIcons.Book01,
                            title = stringResource(R.string.trpg_story_library),
                            description = stringResource(R.string.trpg_story_library_desc, stories.size),
                            onClick = { navController.navigate(Screen.TrpgStories) },
                        )
                        StudioDestination(
                            icon = HugeIcons.UserCircle,
                            title = stringResource(R.string.trpg_pc_library),
                            description = stringResource(R.string.trpg_pc_library_desc, pcs.size),
                            onClick = { navController.navigate(Screen.TrpgPcs) },
                        )
                    }
                }
                item("trpg-pcs-heading") { StudioSectionHeading(stringResource(R.string.trpg_pcs_title)) }
                items(pcs.take(6), key = { "pc-${it.pc.pcId}" }) { pc ->
                    TrpgPcCard(pc) { navController.navigate(Screen.TrpgPc(pc.pc.pcId)) }
                }
            }
        }
    }
}

@Composable
private fun TrpgHeroCard(
    activeSave: TrpgSaveSummary?,
    onContinue: (String) -> Unit,
    onCreate: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(26.dp),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(HugeIcons.Dice, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(
                    stringResource(R.string.trpg_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (activeSave != null) {
                Text(
                    text = activeSave.storyTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.trpg_continue_hint, activeSave.pcName, difficultyDisplayName(activeSave.difficulty)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                )
                Button(onClick = { onContinue(activeSave.save.saveId) }) {
                    Icon(HugeIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.trpg_continue), modifier = Modifier.padding(start = 8.dp))
                }
            } else {
                Text(stringResource(R.string.trpg_hero_empty), style = MaterialTheme.typography.bodyLarge)
                Button(onClick = onCreate) { Text(stringResource(R.string.trpg_create_save)) }
            }
        }
    }
}

@Composable
private fun TrpgSaveCard(save: TrpgSaveSummary, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(20.dp),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(save.storyTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.trpg_save_subtitle, save.pcName, save.save.headSeq, difficultyDisplayName(save.difficulty)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                save.projection?.let { projection ->
                    Text(
                        stringResource(R.string.trpg_save_level, projection.level),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (save.parentSaveId != null) {
                Badge { Text(stringResource(R.string.trpg_forked)) }
            }
            Icon(HugeIcons.ArrowRight01, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun TrpgPcCard(pc: TrpgPcSummary, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        shape = RoundedCornerShape(20.dp),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(HugeIcons.UserCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(pc.pc.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.trpg_pc_subtitle, pc.level, pc.balanceUnits / 4, pc.saveCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (pc.pc.archived) Badge { Text(stringResource(R.string.trpg_archived)) }
        }
    }
}
