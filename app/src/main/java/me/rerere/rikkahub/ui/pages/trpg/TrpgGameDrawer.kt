package me.rerere.rikkahub.ui.pages.trpg

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Book01
import me.rerere.hugeicons.stroke.Dice
import me.rerere.hugeicons.stroke.GitFork
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.hugeicons.stroke.UserCircle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.trpg.repository.TrpgSaveSummary
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.pages.chat.ChatDrawerAction
import me.rerere.rikkahub.ui.pages.chat.ChatDrawerBottomRow
import me.rerere.rikkahub.ui.pages.chat.ChatDrawerShell
import me.rerere.rikkahub.ui.pages.chat.ChatDrawerUserHeader
import me.rerere.rikkahub.ui.pages.chat.UserSettingsDialog
import org.koin.compose.koinInject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * 与 ChatDrawerContent 同款的 TRPG 游戏抽屉：用户资料、存档列表和底部四入口都复用聊天页
 * 的布局、圆角、间距和选中样式，让游戏页保持与聊天页一致的视觉语言。
 */
@Composable
fun TrpgGameDrawerContent(
    currentSaveId: String,
    saves: List<TrpgSaveSummary>,
    settings: Settings,
    onSelectSave: (String) -> Unit,
    onNewSave: () -> Unit,
    onHome: () -> Unit,
    onStories: () -> Unit,
    onPcs: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val settingsStore: SettingsStore = koinInject()
    var showUserSettings by remember { mutableStateOf(false) }
    val sortedSaves = remember(saves) { saves.sortedByDescending { it.save.updatedAt } }

    ChatDrawerShell {
            ChatDrawerUserHeader(
                settings = settings,
                subtitle = stringResource(R.string.trpg_title),
                onClick = { showUserSettings = true },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = stringResource(R.string.trpg_saves_title),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
                Text(
                    text = sortedSaves.size.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = onNewSave,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Icon(
                        imageVector = HugeIcons.Add01,
                        contentDescription = stringResource(R.string.trpg_new_save),
                        modifier = Modifier.padding(8.dp).size(16.dp),
                    )
                }
            }

            if (sortedSaves.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.trpg_no_saves),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.trpg_no_saves_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(sortedSaves, key = { it.save.saveId }) { save ->
                        TrpgDrawerSaveItem(
                            save = save,
                            selected = save.save.saveId == currentSaveId,
                            onClick = { onSelectSave(save.save.saveId) },
                        )
                    }
                }
            }

            ChatDrawerBottomRow {
                ChatDrawerAction(
                    icon = HugeIcons.Dice,
                    label = stringResource(R.string.trpg_title),
                    onClick = onHome,
                    modifier = Modifier.weight(1f),
                )
                ChatDrawerAction(
                    icon = HugeIcons.Book01,
                    label = stringResource(R.string.trpg_stories_short),
                    onClick = onStories,
                    modifier = Modifier.weight(1f),
                )
                ChatDrawerAction(
                    icon = HugeIcons.UserCircle,
                    label = stringResource(R.string.trpg_pcs_short),
                    onClick = onPcs,
                    modifier = Modifier.weight(1f),
                )
                ChatDrawerAction(
                    icon = HugeIcons.Add01,
                    label = stringResource(R.string.trpg_new_save_short),
                    onClick = onNewSave,
                    modifier = Modifier.weight(1f),
                )
            }
    }

    if (showUserSettings) {
        UserSettingsDialog(
            settings = settings.displaySetting,
            imageInputSupported = null,
            onDismiss = { showUserSettings = false },
            onSave = { updated ->
                scope.launch {
                    settingsStore.update { current ->
                        current.copy(displaySetting = updated)
                    }
                }
                showUserSettings = false
            },
        )
    }
}

@Composable
private fun TrpgDrawerSaveItem(
    save: TrpgSaveSummary,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val colorScheme = MaterialTheme.colorScheme
    val backgroundColor by animateColorAsState(
        targetValue = if (selected) colorScheme.primaryContainer else Color.Transparent,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "trpgDrawerSaveItemBackground",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .background(backgroundColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = save.storyTitle,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                ),
                color = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (save.parentSaveId != null) {
                Icon(
                    imageVector = HugeIcons.GitFork,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = save.save.updatedAt.toDrawerTime(),
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                } else {
                    colorScheme.onSurfaceVariant
                },
                maxLines = 1,
            )
        }
    }
}

private fun Long.toDrawerTime(): String {
    val zone = ZoneId.systemDefault()
    val dateTime = Instant.ofEpochMilli(this).atZone(zone).toLocalDateTime()
    return if (dateTime.toLocalDate() == LocalDate.now()) {
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
            .withLocale(Locale.getDefault())
            .format(dateTime)
    } else {
        DateTimeFormatter.ofPattern("M/d").format(dateTime)
    }
}
