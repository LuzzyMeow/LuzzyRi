package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.ui.components.ui.ReadingDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.protectedMediaReferencedBySettings
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.NarrativePerspective
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import org.koin.compose.koinInject

@Composable
fun UserSettingsDialog(
    settings: DisplaySetting,
    onDismiss: () -> Unit,
    onSave: (DisplaySetting) -> Unit,
    firstSetup: Boolean = false,
    imageInputSupported: Boolean? = null,
) {
    val filesManager: FilesManager = koinInject()
    val settingsStore: me.rerere.rikkahub.data.datastore.SettingsStore = koinInject()
    var avatar by remember(settings) { mutableStateOf(settings.userAvatar) }
    var nickname by remember(settings) { mutableStateOf(settings.userNickname) }
    var perspective by remember(settings) { mutableStateOf(settings.userNarrativePerspective) }
    var preferences by remember(settings) { mutableStateOf(settings.userPreferences) }
    var details by remember(settings) { mutableStateOf(settings.userDescription) }
    var injectUserAvatar by remember(settings) { mutableStateOf(settings.injectUserAvatar) }
    val selectedAvatar = avatar
    val avatarInjectable = selectedAvatar is Avatar.Image && selectedAvatar.url.startsWith("file://")
    val avatarInjectionAvailable = userAvatarInjectionAvailable(avatarInjectable, imageInputSupported)

    fun cleanupUncommittedAvatar() {
        val current = avatar
        if (current is Avatar.Image && current != settings.userAvatar) {
            filesManager.deleteProtectedMedia(current.url)
        }
    }

    fun dismissWithCleanup() {
        cleanupUncommittedAvatar()
        onDismiss()
    }

    ReadingDialog(
        onDismissRequest = ::dismissWithCleanup,
        title = {
            Text(
                stringResource(
                    if (firstSetup) {
                        R.string.luzzy_user_settings_first_title
                    } else {
                        R.string.luzzy_user_settings_title
                    }
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (firstSetup) {
                    Text(
                        text = stringResource(R.string.luzzy_user_settings_first_desc),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    UIAvatar(
                        name = nickname.ifBlank { "User" },
                        value = avatar,
                        onUpdate = { next ->
                            val previous = avatar
                            if (previous != next && previous is Avatar.Image && previous != settings.userAvatar) {
                                filesManager.deleteProtectedMedia(previous.url)
                            }
                            if (next !is Avatar.Image || !next.url.startsWith("file://")) {
                                injectUserAvatar = false
                            }
                            avatar = next
                        },
                        modifier = Modifier.size(76.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.luzzy_user_avatar_inject_title),
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = injectUserAvatar && avatarInjectionAvailable,
                                onCheckedChange = { injectUserAvatar = it },
                                enabled = avatarInjectionAvailable,
                            )
                        }
                        Text(
                            text = stringResource(userAvatarInjectionDescription(avatarInjectable, imageInputSupported)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it },
                    label = { Text(stringResource(R.string.luzzy_user_settings_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    NarrativePerspective.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = perspective == option,
                            onClick = { perspective = option },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = NarrativePerspective.entries.size,
                            ),
                        ) {
                            Text(
                                when (option) {
                                    NarrativePerspective.SECOND_PERSON -> stringResource(R.string.luzzy_user_settings_second_person)
                                    NarrativePerspective.THIRD_PERSON -> stringResource(R.string.luzzy_user_settings_third_person)
                                }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = preferences,
                    onValueChange = { preferences = it },
                    label = { Text(stringResource(R.string.luzzy_user_settings_preferences)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = details,
                    onValueChange = { details = it },
                    label = { Text(stringResource(R.string.luzzy_user_settings_details)) },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val previous = settings.userAvatar
                    val selectedAvatar = avatar
                    val canInjectAvatar = selectedAvatar is Avatar.Image && selectedAvatar.url.startsWith("file://")
                    if (previous is Avatar.Image && previous != avatar) {
                        val nextSettings = settingsStore.settingsFlow.value.copy(
                            displaySetting = settingsStore.settingsFlow.value.displaySetting.copy(
                                userAvatar = avatar,
                            ),
                        )
                        if (previous.url !in protectedMediaReferencedBySettings(nextSettings)) {
                            filesManager.deleteProtectedMedia(previous.url)
                        }
                    }
                    onSave(
                        settings.copy(
                            userAvatar = avatar,
                            userNickname = nickname,
                            userNarrativePerspective = perspective,
                            userPreferences = preferences,
                            userDescription = details,
                            injectUserAvatar = injectUserAvatar && canInjectAvatar,
                        )
                    )
                }
            ) {
                Text(stringResource(R.string.luzzy_user_settings_save))
            }
        },
        dismissButton = {
            TextButton(onClick = ::dismissWithCleanup) {
                Text(stringResource(R.string.luzzy_user_settings_cancel))
            }
        },
    )
}

internal fun userAvatarInjectionAvailable(
    avatarInjectable: Boolean,
    imageInputSupported: Boolean?,
): Boolean = avatarInjectable && imageInputSupported != false

internal fun userAvatarInjectionDescription(
    avatarInjectable: Boolean,
    imageInputSupported: Boolean?,
): Int = when {
    imageInputSupported == false -> R.string.luzzy_user_avatar_inject_model_unsupported
    avatarInjectable -> R.string.luzzy_user_avatar_inject_desc
    else -> R.string.luzzy_user_avatar_inject_unavailable
}
