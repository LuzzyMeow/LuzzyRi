package me.rerere.rikkahub.ui.pages.group.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.groups.withEffectiveGroupMemoryMode
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Tag
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

internal data class GroupSettingsState(
    val settings: Settings,
    val group: Assistant?,
    val updateGroup: ((Assistant) -> Assistant) -> Unit,
    val updateTags: (List<Uuid>, List<Tag>) -> Unit,
)

@Composable
internal fun rememberGroupSettings(groupId: String): GroupSettingsState {
    val settingsStore: SettingsStore = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val group = settings.assistants.firstOrNull { it.id.toString() == groupId && it.isGroup }

    fun updateGroup(transform: (Assistant) -> Assistant) {
        val groupIdValue: Uuid = group?.id ?: return
        scope.launch {
            settingsStore.update { current ->
                current.copy(
                    assistants = current.assistants.map { item ->
                        if (item.id == groupIdValue && item.isGroup) {
                            transform(item).withEffectiveGroupMemoryMode()
                        } else {
                            item
                        }
                    },
                )
            }
        }
    }

    fun updateTags(tagIds: List<Uuid>, tags: List<Tag>) {
        val groupIdValue: Uuid = group?.id ?: return
        scope.launch {
            settingsStore.update { current ->
                current.copy(
                    assistantTags = tags,
                    assistants = current.assistants.map { item ->
                        if (item.id == groupIdValue && item.isGroup) {
                            item.copy(tags = tagIds.toList()).withEffectiveGroupMemoryMode()
                        } else {
                            item
                        }
                    },
                )
            }
        }
    }

    return GroupSettingsState(
        settings = settings,
        group = group,
        updateGroup = ::updateGroup,
        updateTags = ::updateTags,
    )
}
