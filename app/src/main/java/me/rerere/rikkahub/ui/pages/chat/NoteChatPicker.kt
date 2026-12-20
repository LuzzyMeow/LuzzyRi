package me.rerere.rikkahub.ui.pages.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.uuid.Uuid
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Note01
import me.rerere.hugeicons.stroke.Pin
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.repository.NoteRepository
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject

private const val NOTE_CHAT_MAX_CREATE_TITLE_CHARS = 200

/**
 * 聊天页「+」面板顶部的独立笔记入口。
 *
 * 插在 ChatPage.kt 的 ChatFilesPickerSheet 中、FilesPicker 之前即可；
 * 点按后由宿主打开 [NoteChatPickerSheet]。
 */
@Composable
internal fun NoteChatPickerEntryRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Box(
                    modifier = Modifier.size(36.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = HugeIcons.Note01,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.chat_note_picker_entry_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.chat_note_picker_entry_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = HugeIcons.ArrowRight01,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoteChatPickerSheet(
    conversationId: Uuid,
    inputState: ChatInputState?,
    onDismiss: () -> Unit,
    onApplied: (NoteChatApplyResult) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val focusManager = LocalFocusManager.current
    val repository: NoteRepository = koinInject()
    val scope = rememberCoroutineScope()
    val controller = remember(repository, scope) {
        NoteChatPickerController(repository = repository, scope = scope)
    }
    val uiState by controller.uiState.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val quoteLabels = rememberNoteChatQuoteLabels()

    var showCreate by rememberSaveable { mutableStateOf(false) }
    var createTitle by rememberSaveable { mutableStateOf("") }
    var createBody by rememberSaveable { mutableStateOf("") }
    var pendingApplyMode by remember { mutableStateOf<NoteChatApplyMode?>(null) }
    var pendingCreateMode by remember { mutableStateOf<NoteChatApplyMode?>(null) }

    fun applyNote(noteId: String, mode: NoteChatApplyMode) {
        if (uiState.isApplying || uiState.isCreating) return
        pendingApplyMode = mode
        focusManager.clearFocus()
        controller.applyNote(
            noteId = noteId,
            mode = mode,
            context = context,
            conversationId = conversationId,
            inputState = inputState,
            labels = quoteLabels,
        ) { result ->
            pendingApplyMode = null
            result.onSuccess { applied ->
                val messageRes = when (applied.mode) {
                    NoteChatApplyMode.INSERT_TO_INPUT -> R.string.chat_note_picker_inserted
                    NoteChatApplyMode.QUOTE_TO_CONVERSATION -> R.string.chat_note_picker_quoted
                }
                toaster.show(
                    context.getString(messageRes, applied.title),
                    type = ToastType.Success,
                )
                onApplied(applied)
                onDismiss()
            }.onFailure { error ->
                toaster.show(
                    context.getString(
                        R.string.chat_note_picker_apply_failed,
                        error.message ?: error::class.simpleName.orEmpty(),
                    ),
                    type = ToastType.Error,
                )
            }
        }
    }

    fun createNote(mode: NoteChatApplyMode?) {
        if (uiState.isCreating || uiState.isApplying) return
        pendingCreateMode = mode
        focusManager.clearFocus()
        controller.createNote(
            title = createTitle,
            markdown = createBody,
            fallbackTitle = context.getString(R.string.chat_note_picker_untitled),
        ) { result ->
            pendingCreateMode = null
            result.onSuccess { noteId ->
                showCreate = false
                createTitle = ""
                createBody = ""
                if (mode == null) {
                    toaster.show(
                        context.getString(R.string.note_saved),
                        type = ToastType.Success,
                    )
                } else {
                    applyNote(noteId, mode)
                }
            }.onFailure { error ->
                toaster.show(
                    context.getString(
                        R.string.chat_note_picker_create_failed,
                        error.message ?: error::class.simpleName.orEmpty(),
                    ),
                    type = ToastType.Error,
                )
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        BackHandler(enabled = showCreate) {
            if (!uiState.isCreating && !uiState.isApplying) {
                showCreate = false
                createTitle = ""
                createBody = ""
                controller.clearOperationError()
            }
        }

        Column(
            modifier = modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showCreate) {
                NoteChatPickerHeader(
                    title = stringResource(R.string.chat_note_picker_create_title),
                    subtitle = stringResource(R.string.chat_note_picker_create_subtitle),
                    onBack = {
                        if (!uiState.isCreating && !uiState.isApplying) {
                            showCreate = false
                            createTitle = ""
                            createBody = ""
                            controller.clearOperationError()
                        }
                    },
                    onClose = onDismiss,
                    closeEnabled = !uiState.isCreating && !uiState.isApplying,
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = createTitle,
                        onValueChange = { value ->
                            createTitle = value.take(NOTE_CHAT_MAX_CREATE_TITLE_CHARS)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !uiState.isCreating,
                        label = {
                            Text(stringResource(R.string.chat_note_picker_create_title_label))
                        },
                        placeholder = {
                            Text(stringResource(R.string.chat_note_picker_create_title_placeholder))
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    )
                    OutlinedTextField(
                        value = createBody,
                        onValueChange = { createBody = it },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !uiState.isCreating,
                        label = {
                            Text(stringResource(R.string.chat_note_picker_create_body_label))
                        },
                        placeholder = {
                            Text(stringResource(R.string.chat_note_picker_create_body_placeholder))
                        },
                        minLines = 5,
                        maxLines = 9,
                    )
                    uiState.operationError?.let { message ->
                        Text(
                            text = stringResource(
                                R.string.chat_note_picker_create_failed,
                                message,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                HorizontalActionDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { createNote(mode = null) },
                        enabled = !uiState.isCreating && !uiState.isApplying,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) {
                        Text(stringResource(R.string.chat_note_picker_create_save_only))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = { createNote(mode = NoteChatApplyMode.QUOTE_TO_CONVERSATION) },
                        enabled = !uiState.isCreating && !uiState.isApplying,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    ) {
                        if (uiState.isCreating &&
                            pendingCreateMode == NoteChatApplyMode.QUOTE_TO_CONVERSATION
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = LocalContentColor.current,
                            )
                        } else {
                            AutoSizeActionText(
                                text = stringResource(R.string.chat_note_picker_create_and_quote)
                            )
                        }
                    }
                    Button(
                        onClick = { createNote(mode = NoteChatApplyMode.INSERT_TO_INPUT) },
                        enabled = !uiState.isCreating && !uiState.isApplying,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    ) {
                        if (uiState.isCreating &&
                            pendingCreateMode == NoteChatApplyMode.INSERT_TO_INPUT
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = LocalContentColor.current,
                            )
                        } else {
                            AutoSizeActionText(
                                text = stringResource(R.string.chat_note_picker_create_and_insert)
                            )
                        }
                    }
                }
            } else {
                NoteChatPickerHeader(
                    title = stringResource(R.string.chat_note_picker_title),
                    subtitle = stringResource(R.string.chat_note_picker_subtitle),
                    onBack = null,
                    onClose = onDismiss,
                    closeEnabled = !uiState.isApplying && !uiState.isCreating,
                )

                OutlinedTextField(
                    value = uiState.query,
                    onValueChange = controller::setQuery,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = {
                        Icon(
                            imageVector = HugeIcons.Search01,
                            contentDescription = null,
                        )
                    },
                    trailingIcon = if (uiState.query.isNotEmpty()) {
                        {
                            IconButton(onClick = controller::clearQuery) {
                                Icon(
                                    imageVector = HugeIcons.Cancel01,
                                    contentDescription = stringResource(
                                        R.string.chat_note_picker_clear_search
                                    ),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    placeholder = {
                        Text(stringResource(R.string.chat_note_picker_search_hint))
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = { focusManager.clearFocus() }
                    ),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val countText = when {
                        uiState.isLoading && uiState.notes.isEmpty() -> ""
                        uiState.query.isBlank() -> stringResource(
                            R.string.chat_note_picker_result_count,
                            uiState.notes.size,
                        )

                        else -> stringResource(
                            R.string.chat_note_picker_result_count_search,
                            uiState.notes.size,
                        )
                    }
                    Text(
                        text = countText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            controller.clearOperationError()
                            createTitle = ""
                            createBody = ""
                            showCreate = true
                            focusManager.clearFocus()
                        },
                        enabled = !uiState.isCreating && !uiState.isApplying,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = HugeIcons.Add01,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.chat_note_picker_new))
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (uiState.isRefreshing) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    when {
                        uiState.isLoading && uiState.notes.isEmpty() -> {
                            NoteChatPickerLoadingState(
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        uiState.errorMessage != null && uiState.notes.isEmpty() -> {
                            NoteChatPickerErrorState(
                                message = uiState.errorMessage.orEmpty(),
                                onRetry = controller::retry,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        uiState.notes.isEmpty() -> {
                            NoteChatPickerEmptyState(
                                query = uiState.query,
                                onCreate = {
                                    controller.clearOperationError()
                                    createTitle = ""
                                    createBody = ""
                                    showCreate = true
                                },
                                onClearSearch = controller::clearQuery,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(
                                    items = uiState.notes,
                                    key = { note -> note.id },
                                ) { note ->
                                    NoteChatPickerRow(
                                        note = note,
                                        selected = uiState.selectedNoteId == note.id,
                                        enabled = !uiState.isApplying && !uiState.isCreating,
                                        onClick = {
                                            focusManager.clearFocus()
                                            controller.selectNote(note.id)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                val selectedNote = uiState.notes.firstOrNull {
                    it.id == uiState.selectedNoteId
                }
                if (selectedNote != null) {
                    NoteChatPickerActionBar(
                        selectedNote = selectedNote,
                        isApplying = uiState.isApplying,
                        isCreating = uiState.isCreating,
                        pendingApplyMode = pendingApplyMode,
                        operationError = uiState.operationError,
                        onInsert = {
                            applyNote(
                                noteId = selectedNote.id,
                                mode = NoteChatApplyMode.INSERT_TO_INPUT,
                            )
                        },
                        onQuote = {
                            applyNote(
                                noteId = selectedNote.id,
                                mode = NoteChatApplyMode.QUOTE_TO_CONVERSATION,
                            )
                        },
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.chat_note_picker_select_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        uiState.operationError?.let { message ->
                            Text(
                                text = stringResource(
                                    R.string.chat_note_picker_apply_failed,
                                    message,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberNoteChatQuoteLabels(): NoteChatQuoteLabels =
    NoteChatQuoteLabels(
        openNoteLabel = stringResource(R.string.chat_note_picker_open_note),
        noteMissingLabel = stringResource(R.string.chat_note_picker_note_missing),
        untitledLabel = stringResource(R.string.chat_note_picker_untitled),
        blankNoteLabel = stringResource(R.string.chat_note_picker_blank_note),
        truncatedLabel = stringResource(R.string.chat_note_picker_truncated),
    )

@Composable
private fun NoteChatPickerHeader(
    title: String,
    subtitle: String,
    onBack: (() -> Unit)?,
    onClose: () -> Unit,
    closeEnabled: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, enabled = closeEnabled) {
                Icon(
                    imageVector = HugeIcons.ArrowLeft01,
                    contentDescription = stringResource(R.string.back),
                )
            }
        } else {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Box(
                    modifier = Modifier.size(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = HugeIcons.Note01,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onClose, enabled = closeEnabled) {
            Icon(
                imageVector = HugeIcons.Cancel01,
                contentDescription = stringResource(R.string.chat_note_picker_close),
            )
        }
    }
}

@Composable
private fun NoteChatPickerLoadingState(
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(32.dp),
            strokeWidth = 3.dp,
        )
        Text(
            text = stringResource(R.string.chat_note_picker_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NoteChatPickerErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.padding(16.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.chat_note_picker_error, message),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            TextButton(
                onClick = onRetry,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Text(stringResource(R.string.chat_note_picker_retry))
            }
        }
    }
}

@Composable
private fun NoteChatPickerEmptyState(
    query: String,
    onCreate: () -> Unit,
    onClearSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val searching = query.isNotBlank()
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = HugeIcons.Note01,
            contentDescription = null,
            modifier = Modifier.size(42.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(
                if (searching) {
                    R.string.chat_note_picker_empty_search
                } else {
                    R.string.chat_note_picker_empty
                }
            ),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(
                if (searching) {
                    R.string.chat_note_picker_empty_search_hint
                } else {
                    R.string.chat_note_picker_empty_hint
                }
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        if (searching) {
            TextButton(onClick = onClearSearch) {
                Text(stringResource(R.string.chat_note_picker_clear_search))
            }
        } else {
            FilledTonalButton(onClick = onCreate) {
                Icon(
                    imageVector = HugeIcons.Add01,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.chat_note_picker_new))
            }
        }
    }
}

@Composable
private fun NoteChatPickerRow(
    note: NoteChatNote,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val mutedColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        onClick = { if (enabled) onClick() },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 4.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f)
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                contentColor = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
            ) {
                Box(
                    modifier = Modifier.size(38.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = HugeIcons.Note01,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = note.title.ifBlank {
                            stringResource(R.string.chat_note_picker_untitled)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (note.isPinned) {
                        Icon(
                            imageVector = HugeIcons.Pin,
                            contentDescription = stringResource(
                                R.string.chat_note_picker_pinned
                            ),
                            modifier = Modifier.size(15.dp),
                            tint = mutedColor,
                        )
                    }
                }
                Text(
                    text = note.excerpt.ifBlank {
                        stringResource(R.string.chat_note_picker_blank_note)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = mutedColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatNoteChatTimestamp(note.updatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = mutedColor,
                )
            }
            RadioButton(
                selected = selected,
                onClick = null,
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun NoteChatPickerActionBar(
    selectedNote: NoteChatNote,
    isApplying: Boolean,
    isCreating: Boolean,
    pendingApplyMode: NoteChatApplyMode?,
    operationError: String?,
    onInsert: () -> Unit,
    onQuote: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(
                    R.string.chat_note_picker_selected,
                    selectedNote.title.ifBlank {
                        stringResource(R.string.chat_note_picker_untitled)
                    },
                ),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.chat_note_picker_action_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            operationError?.let { message ->
                Text(
                    text = stringResource(
                        R.string.chat_note_picker_apply_failed,
                        message,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onInsert,
                    enabled = !isApplying && !isCreating,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    if (isApplying &&
                        pendingApplyMode == NoteChatApplyMode.INSERT_TO_INPUT
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                    } else {
                        AutoSizeActionText(
                            text = stringResource(R.string.chat_note_picker_insert),
                        )
                    }
                }
                FilledTonalButton(
                    onClick = onQuote,
                    enabled = !isApplying && !isCreating,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    if (isApplying &&
                        pendingApplyMode == NoteChatApplyMode.QUOTE_TO_CONVERSATION
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                    } else {
                        AutoSizeActionText(
                            text = stringResource(R.string.chat_note_picker_quote),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoSizeActionText(text: String) {
    Text(
        text = text,
        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 14.sp),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun HorizontalActionDivider() {
    androidx.compose.material3.HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
}
