package me.rerere.rikkahub.ui.pages.group

import me.rerere.rikkahub.ui.components.ui.ReadingSheet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.groups.GroupOpeningCandidate
import me.rerere.rikkahub.data.groups.groupOpeningCandidates
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

data class GroupOpeningPreview(
    val text: String,
    val hasHtml: Boolean,
    val hasImage: Boolean,
    val hasVideo: Boolean,
    val hasDocument: Boolean,
)

internal fun groupOpeningPreview(candidate: GroupOpeningCandidate): GroupOpeningPreview {
    var hasHtml = false
    var hasImage = false
    var hasVideo = false
    var hasDocument = false
    val text = candidate.presetMessages.flatMap { it.parts }.mapNotNull { part ->
        when (part) {
            is UIMessagePart.Text -> {
                val containsHtml = HTML_TAG_REGEX.containsMatchIn(part.text)
                hasHtml = hasHtml || containsHtml
                hasImage = hasImage || HTML_IMAGE_TAG_REGEX.containsMatchIn(part.text)
                part.text
                    .replace(HTML_LINE_BREAK_REGEX, "\n")
                    .replace(HTML_BLOCK_END_REGEX, "\n")
                    .replace(HTML_TAG_REGEX, "")
                    .replace("&nbsp;", " ")
                    .replace("&amp;", "&")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .trim()
                    .takeIf(String::isNotBlank)
            }
            is UIMessagePart.Image -> {
                hasImage = true
                null
            }
            is UIMessagePart.Video -> {
                hasVideo = true
                null
            }
            is UIMessagePart.Document -> {
                hasDocument = true
                null
            }
            else -> null
        }
    }.joinToString(" ").replace(WHITESPACE_REGEX, " ").trim()
    return GroupOpeningPreview(text, hasHtml, hasImage, hasVideo, hasDocument)
}

private val HTML_TAG_REGEX = Regex("</?[a-z][^>]*>", RegexOption.IGNORE_CASE)
private val HTML_IMAGE_TAG_REGEX = Regex("<img\\b", RegexOption.IGNORE_CASE)
private val HTML_LINE_BREAK_REGEX = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
private val HTML_BLOCK_END_REGEX = Regex("</(?:p|div|li|h[1-6])\\s*>", RegexOption.IGNORE_CASE)
private val WHITESPACE_REGEX = Regex("\\s+")

internal sealed interface NewChatDestination {
    data class LaunchGroup(val group: Assistant) : NewChatDestination
    data object OpenPlainNewChat : NewChatDestination
}

internal fun newChatDestinationFor(assistant: Assistant): NewChatDestination =
    if (assistant.isGroup) {
        NewChatDestination.LaunchGroup(assistant)
    } else {
        NewChatDestination.OpenPlainNewChat
    }

internal sealed interface AssistantSelectionDestination {
    data class OpenConversation(val conversationId: Uuid) : AssistantSelectionDestination
    data class LaunchGroup(val group: Assistant) : AssistantSelectionDestination
    data object OpenPlainNewChat : AssistantSelectionDestination
}

internal fun assistantSelectionDestination(
    assistant: Assistant,
    latestConversationId: Uuid?,
): AssistantSelectionDestination = when {
    latestConversationId != null -> AssistantSelectionDestination.OpenConversation(latestConversationId)
    assistant.isGroup -> AssistantSelectionDestination.LaunchGroup(assistant)
    else -> AssistantSelectionDestination.OpenPlainNewChat
}

internal enum class GroupConversationLaunchMode {
    SelectOpening,
    CreateEmpty,
}

internal fun groupConversationLaunchMode(
    candidates: List<GroupOpeningCandidate>,
): GroupConversationLaunchMode =
    if (candidates.isEmpty()) {
        GroupConversationLaunchMode.CreateEmpty
    } else {
        GroupConversationLaunchMode.SelectOpening
    }

internal fun groupRequiresOpeningSelection(
    assistant: Assistant,
    settings: Settings,
): Boolean =
    assistant.isGroup &&
        groupConversationLaunchMode(settings.groupOpeningCandidates(assistant)) ==
        GroupConversationLaunchMode.SelectOpening

internal fun shouldPickOpeningBeforeShare(
    assistant: Assistant,
    settings: Settings,
): Boolean = groupRequiresOpeningSelection(assistant, settings)

internal sealed interface ColdStartDestination {
    data class OpenConversation(val conversationId: Uuid) : ColdStartDestination
    data class LaunchGroupOpening(val group: Assistant, val conversationId: Uuid) : ColdStartDestination
}

internal fun shouldRenderChatPageForColdStart(
    coldStartResolved: Boolean,
    openingSelectionActive: Boolean,
): Boolean = coldStartResolved && !openingSelectionActive

internal fun coldStartOpeningConversationId(
    startConversationId: Uuid,
    groupId: Uuid,
    existingConversationAssistantId: Uuid?,
): Uuid? = if (
    existingConversationAssistantId != null && existingConversationAssistantId != groupId
) {
    null
} else {
    startConversationId
}

/**
 * Mirrors `ChatService.buildNewConversationDraft` ownership: a pending share target takes
 * precedence when the owner still exists; a deleted owner with content keeps the legacy error
 * path (null) instead of switching to the current assistant.
 */
internal fun effectiveAssistantForNewConversation(
    settings: Settings,
    pendingOwnerId: Uuid?,
    hasDraft: Boolean,
    currentAssistant: Assistant,
): Assistant? {
    val pendingOwnerAssistant = pendingOwnerId?.let { ownerId ->
        settings.assistants.firstOrNull { it.id == ownerId }
    }
    return when {
        pendingOwnerAssistant != null -> pendingOwnerAssistant
        pendingOwnerId != null && hasDraft -> null
        else -> currentAssistant
    }
}

/**
 * Decides what the cold-start chat destination should be before any ChatPage/ViewModel is
 * composed. A group with opening candidates and no usable conversation must use the shared
 * opening picker instead of hitting the `UserNewChat` validation error.
 */
internal fun resolveColdStartDestination(
    startConversationId: Uuid,
    hasExplicitConversation: Boolean,
    hasDraft: Boolean,
    conversationExists: Boolean,
    conversationAssistantId: Uuid?,
    latestConversationId: Uuid?,
    pendingOwnerId: Uuid?,
    currentAssistant: Assistant,
    settings: Settings,
): ColdStartDestination {
    if (hasExplicitConversation) {
        return ColdStartDestination.OpenConversation(startConversationId)
    }
    if (!hasDraft && latestConversationId != null) {
        return ColdStartDestination.OpenConversation(latestConversationId)
    }
    val effectiveAssistant = effectiveAssistantForNewConversation(
        settings = settings,
        pendingOwnerId = pendingOwnerId,
        hasDraft = hasDraft,
        currentAssistant = currentAssistant,
    )
    if (conversationExists &&
        (effectiveAssistant == null || conversationAssistantId == effectiveAssistant.id)
    ) {
        return ColdStartDestination.OpenConversation(startConversationId)
    }
    if (effectiveAssistant != null && groupRequiresOpeningSelection(effectiveAssistant, settings)) {
        return ColdStartDestination.LaunchGroupOpening(
            group = effectiveAssistant,
            conversationId = startConversationId,
        )
    }
    return ColdStartDestination.OpenConversation(startConversationId)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupOpeningPickerSheet(
    group: Assistant,
    candidates: List<GroupOpeningCandidate>,
    creating: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Uuid) -> Unit,
) {
    var selectedMemberId by remember(group.id) { mutableStateOf<Uuid?>(null) }
    val imageMarker = stringResource(R.string.luzzyri_v250_group_opening_image)
    val videoMarker = stringResource(R.string.luzzyri_v250_group_opening_video)
    val documentMarker = stringResource(R.string.luzzyri_v250_group_opening_document)
    val htmlMarker = stringResource(R.string.luzzyri_v250_group_opening_html)
    val emptyPreview = stringResource(R.string.luzzyri_v250_group_opening_no_text)

    ReadingSheet(
        onDismissRequest = { if (!creating) onDismiss() },
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.luzzyri_v250_group_opening_title, group.name),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = stringResource(R.string.luzzyri_v250_group_opening_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CardGroup(title = { Text(stringResource(R.string.luzzyri_v250_group_opening_members)) }) {
                candidates.forEach { candidate ->
                    val preview = groupOpeningPreview(candidate)
                    val markers = buildList {
                        if (preview.hasHtml) add(htmlMarker)
                        if (preview.hasImage) add(imageMarker)
                        if (preview.hasVideo) add(videoMarker)
                        if (preview.hasDocument) add(documentMarker)
                    }
                    val previewText = buildList {
                        if (markers.isNotEmpty()) add(markers.joinToString(" · "))
                        preview.text.takeIf(String::isNotBlank)?.let(::add)
                    }.joinToString(" · ").ifBlank { emptyPreview }
                    item(
                        onClick = { selectedMemberId = candidate.memberId },
                        leadingContent = {
                            UIAvatar(
                                value = candidate.memberAvatarUrl?.let { Avatar.Image(it) } ?: Avatar.Dummy,
                                name = candidate.memberName,
                                modifier = Modifier.size(44.dp),
                            )
                        },
                        headlineContent = {
                            Text(
                                text = candidate.memberName.ifBlank { stringResource(R.string.assistant_page_default_assistant) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(
                                text = previewText,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            RadioButton(
                                selected = selectedMemberId == candidate.memberId,
                                onClick = { selectedMemberId = candidate.memberId },
                            )
                        },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss, enabled = !creating) {
                    Text(stringResource(R.string.cancel))
                }
                Button(
                    enabled = selectedMemberId != null && !creating,
                    onClick = { selectedMemberId?.let(onConfirm) },
                ) {
                    Text(stringResource(R.string.luzzyri_v250_group_opening_confirm))
                }
            }
        }
    }
}

@Composable
fun GroupChatConversationLauncher(
    group: Assistant?,
    settings: Settings,
    visible: Boolean,
    onDismiss: () -> Unit,
    onCreated: (Uuid) -> Unit,
    preferredConversationId: Uuid? = null,
) {
    val chatService: ChatService = koinInject()
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val candidates = remember(group?.id, settings.assistants) {
        group?.let { settings.groupOpeningCandidates(it) }.orEmpty()
    }
    var creating by remember(group?.id) { mutableStateOf(false) }
    val failedMessage = stringResource(R.string.luzzyri_v250_group_opening_create_failed)

    if (!visible || group == null) return

    fun createConversation(memberId: Uuid?) {
        if (creating) return
        creating = true
        scope.launch {
            try {
                val conversationId = preferredConversationId ?: Uuid.random()
                chatService.newGroupConversation(
                    conversationId = conversationId,
                    groupId = group.id,
                    groupOpeningMemberId = memberId,
                )
                onCreated(conversationId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                toaster.show(message = failedMessage, type = ToastType.Error)
                onDismiss()
            } finally {
                creating = false
            }
        }
    }

    when (groupConversationLaunchMode(candidates)) {
        GroupConversationLaunchMode.CreateEmpty -> {
            LaunchedEffect(group.id) {
                createConversation(null)
            }
        }
        GroupConversationLaunchMode.SelectOpening -> {
            GroupOpeningPickerSheet(
                group = group,
                candidates = candidates,
                creating = creating,
                onDismiss = onDismiss,
                onConfirm = ::createConversation,
            )
        }
    }
}
