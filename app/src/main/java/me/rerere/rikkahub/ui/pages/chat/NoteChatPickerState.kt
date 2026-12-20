package me.rerere.rikkahub.ui.pages.chat

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.dao.NoteSummary
import me.rerere.rikkahub.data.db.entity.NoteEntity
import me.rerere.rikkahub.data.files.chatDraftStore
import me.rerere.rikkahub.data.notes.NoteMarkdownParser
import me.rerere.rikkahub.data.repository.NoteRepository
import me.rerere.rikkahub.ui.hooks.ChatInputState

private const val NOTE_CHAT_SEARCH_DEBOUNCE_MS = 250L
private const val NOTE_CHAT_MAX_INLINE_BODY_CHARS = 12_000

internal enum class NoteChatApplyMode {
    /** 将笔记正文作为 Markdown 引用完整追加到输入框。 */
    INSERT_TO_INPUT,

    /** 将笔记标题、链接与摘要作为精简 Markdown 引用追加到输入框。 */
    QUOTE_TO_CONVERSATION,
}

internal enum class NoteChatDraftTarget {
    INPUT_STATE,
    CHAT_DRAFT_STORE,
}

internal data class NoteChatNote(
    val id: String,
    val title: String,
    val excerpt: String,
    val isPinned: Boolean,
    val updatedAt: Long,
)

internal data class NoteChatPickerUiState(
    val query: String = "",
    val notes: List<NoteChatNote> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val selectedNoteId: String? = null,
    val isApplying: Boolean = false,
    val isCreating: Boolean = false,
    val operationError: String? = null,
)

internal data class NoteChatQuoteLabels(
    val openNoteLabel: String,
    val noteMissingLabel: String,
    val untitledLabel: String,
    val blankNoteLabel: String,
    val truncatedLabel: String,
)

internal data class NoteChatApplyResult(
    val noteId: String,
    val title: String,
    val mode: NoteChatApplyMode,
    val quote: String,
)

/**
 * 把本地笔记转换成发送到聊天的 Markdown 引用。
 *
 * 插入模式保留完整正文（超长时做有提示的截断），引用模式只带标题、本地链接与摘要，
 * 避免大段笔记在手机上把输入框撑得过长。
 */
internal object NoteChatQuoteBuilder {
    const val MAX_INLINE_BODY_CHARS: Int = NOTE_CHAT_MAX_INLINE_BODY_CHARS

    fun build(
        note: NoteEntity,
        mode: NoteChatApplyMode,
        labels: NoteChatQuoteLabels,
    ): String {
        val title = escapeInline(note.title.trim().ifBlank { labels.untitledLabel })
        val noteUri = NoteRepository.noteUri(note.id)
        val header = buildString {
            append("> **")
            append(title)
            append("**\n")
            append("> [")
            append(escapeLinkText(labels.openNoteLabel))
            append("](")
            append(noteUri)
            append(")")
        }
        return when (mode) {
            NoteChatApplyMode.INSERT_TO_INPUT -> {
                val body = normalizeMarkdown(note.markdown).trim()
                if (body.isEmpty()) {
                    "$header\n>\n> ${escapeInline(labels.blankNoteLabel)}"
                } else {
                    val (visible, truncated) = clipBody(body)
                    buildString {
                        append(header)
                        append("\n>\n")
                        append(prefixBlockquote(visible))
                        if (truncated) {
                            append("\n>\n> ")
                            append(escapeInline(labels.truncatedLabel))
                        }
                    }
                }
            }

            NoteChatApplyMode.QUOTE_TO_CONVERSATION -> {
                val excerpt = normalizeMarkdown(
                    note.excerpt.ifBlank {
                        NoteMarkdownParser.excerpt(note.markdown, maxLength = 220)
                    }
                ).trim()
                val visible = excerpt.ifBlank { labels.blankNoteLabel }
                "$header\n>\n${prefixBlockquote(visible)}"
            }
        }
    }

    private fun clipBody(body: String): Pair<String, Boolean> {
        if (body.length <= MAX_INLINE_BODY_CHARS) return body to false
        val raw = body.take(MAX_INLINE_BODY_CHARS)
        val lineSafe = raw.substringBeforeLast('\n').takeIf { it.isNotBlank() } ?: raw
        return lineSafe.trimEnd() to true
    }

    private fun normalizeMarkdown(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n')

    private fun prefixBlockquote(text: String): String =
        text.split('\n').joinToString("\n") { line ->
            if (line.isBlank()) ">" else "> $line"
        }

    private fun escapeInline(text: String): String = buildString {
        text.replace('\r', ' ').replace('\n', ' ').trim().forEach { char ->
            when (char) {
                '\\', '*', '_', '`', '[', ']', '<', '>', '~' -> {
                    append('\\')
                    append(char)
                }

                else -> append(char)
            }
        }
    }

    private fun escapeLinkText(text: String): String =
        text.replace("\\", "\\\\")
            .replace("[", "\\[")
            .replace("]", "\\]")
}

private val noteChatTimestampFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

internal fun formatNoteChatTimestamp(timestamp: Long): String =
    noteChatTimestampFormatter.format(Instant.ofEpochMilli(timestamp))

/**
 * 把 Markdown 引用追加到当前聊天草稿。
 *
 * [inputState] 存在时只更新它，由 ChatVM 的草稿观察逻辑负责落盘；如果同时写入 ChatDraftStore，
 * ChatPage 恢复时调用 syncDraftFromStore() 会把同一段内容再追加一次。只有没有活动输入状态时，
 * 才直接写入 ChatDraftStore。
 */
internal fun appendNoteQuoteToDraft(
    context: Context,
    conversationId: Uuid,
    inputState: ChatInputState?,
    quote: String,
): NoteChatDraftTarget {
    if (inputState != null) {
        inputState.appendText(quote)
        return NoteChatDraftTarget.INPUT_STATE
    }
    context.chatDraftStore().appendShare(
        id = conversationId,
        text = quote,
        attachments = emptyList(),
    )
    return NoteChatDraftTarget.CHAT_DRAFT_STORE
}

private sealed interface NoteChatLoadResult {
    data object Loading : NoteChatLoadResult
    data class Loaded(val notes: List<NoteSummary>) : NoteChatLoadResult
    data class Failed(val message: String) : NoteChatLoadResult
}

/**
 * Compose 生命周期内的状态持有者，复用 Koin 注入的 [NoteRepository] 读取本地笔记。
 *
 * 搜索输入经过 250ms 防抖后再观察 Room Flow；创建与写入都在当前 composition 的 scope 内执行，
 * 离开页面时自动取消，不需要额外注册 ViewModel 或修改 Koin 模块。
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
internal class NoteChatPickerController(
    private val repository: NoteRepository,
    private val scope: CoroutineScope,
) {
    private val queryInput = MutableStateFlow("")
    private val refreshToken = MutableStateFlow(0)
    private val _uiState = MutableStateFlow(NoteChatPickerUiState())
    val uiState: StateFlow<NoteChatPickerUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            combine(
                queryInput.debounce(NOTE_CHAT_SEARCH_DEBOUNCE_MS).distinctUntilChanged(),
                refreshToken,
            ) { keyword, _ -> keyword.trim() }
                .flatMapLatest { keyword ->
                    val source: Flow<NoteChatLoadResult> = repository.observeNotes(
                        query = keyword,
                        folderScope = null,
                        tag = null,
                        trashed = false,
                    )
                        .map<List<NoteSummary>, NoteChatLoadResult> { notes ->
                            NoteChatLoadResult.Loaded(notes)
                        }
                        .onStart { emit(NoteChatLoadResult.Loading) }
                        .catch { error ->
                            emit(
                                NoteChatLoadResult.Failed(
                                    error.message
                                        ?: error::class.simpleName
                                        ?: "error"
                                )
                            )
                        }
                    source
                }
                .collect { result -> applyLoadResult(result) }
        }
    }

    fun setQuery(value: String) {
        if (_uiState.value.query == value) return
        _uiState.update { it.copy(query = value, operationError = null) }
        queryInput.value = value
    }

    fun clearQuery() = setQuery("")

    fun selectNote(noteId: String) {
        _uiState.update { state ->
            state.copy(
                selectedNoteId = noteId.takeIf { state.selectedNoteId != noteId },
                operationError = null,
            )
        }
    }

    fun retry() {
        _uiState.update { state ->
            state.copy(
                isLoading = state.notes.isEmpty(),
                isRefreshing = state.notes.isNotEmpty(),
                errorMessage = null,
                operationError = null,
            )
        }
        refreshToken.update { it + 1 }
    }

    fun clearOperationError() {
        _uiState.update { it.copy(operationError = null) }
    }

    fun createNote(
        title: String,
        markdown: String,
        fallbackTitle: String,
        onResult: (Result<String>) -> Unit,
    ) {
        val current = _uiState.value
        if (current.isCreating || current.isApplying) return
        _uiState.update { it.copy(isCreating = true, operationError = null) }
        scope.launch {
            val result = runSuspendCatching {
                repository.createNote(
                    folderId = null,
                    title = title.trim().ifBlank { fallbackTitle },
                    markdown = markdown,
                )
            }
            result.onSuccess { noteId ->
                val previousKeyword = queryInput.value
                _uiState.update { state ->
                    state.copy(
                        isCreating = false,
                        query = "",
                        selectedNoteId = noteId,
                        operationError = null,
                    )
                }
                queryInput.value = ""
                if (previousKeyword.isBlank()) {
                    refreshToken.update { it + 1 }
                }
            }.onFailure { error ->
                _uiState.update { state ->
                    state.copy(
                        isCreating = false,
                        operationError = error.message
                            ?: error::class.simpleName
                            ?: "error",
                    )
                }
            }
            onResult(result)
        }
    }

    fun applyNote(
        noteId: String,
        mode: NoteChatApplyMode,
        context: Context,
        conversationId: Uuid,
        inputState: ChatInputState?,
        labels: NoteChatQuoteLabels,
        onResult: (Result<NoteChatApplyResult>) -> Unit,
    ) {
        val current = _uiState.value
        if (current.isApplying || current.isCreating) return
        _uiState.update { it.copy(isApplying = true, operationError = null) }
        scope.launch {
            val result = runSuspendCatching {
                val note = repository.getNote(noteId)
                    ?.takeIf { !it.isTrashed }
                    ?: throw IllegalStateException(labels.noteMissingLabel)
                val quote = NoteChatQuoteBuilder.build(note, mode, labels)
                appendNoteQuoteToDraft(
                    context = context,
                    conversationId = conversationId,
                    inputState = inputState,
                    quote = quote,
                )
                NoteChatApplyResult(
                    noteId = note.id,
                    title = note.title.trim().ifBlank { labels.untitledLabel },
                    mode = mode,
                    quote = quote,
                )
            }
            _uiState.update { state ->
                state.copy(
                    isApplying = false,
                    operationError = result.exceptionOrNull()?.message,
                )
            }
            onResult(result)
        }
    }

    private fun applyLoadResult(result: NoteChatLoadResult) {
        _uiState.update { state ->
            when (result) {
                NoteChatLoadResult.Loading -> state.copy(
                    isLoading = state.notes.isEmpty(),
                    isRefreshing = state.notes.isNotEmpty(),
                    errorMessage = null,
                )

                is NoteChatLoadResult.Loaded -> {
                    val notes = result.notes.map { summary ->
                        NoteChatNote(
                            id = summary.id,
                            title = summary.title,
                            excerpt = summary.excerpt,
                            isPinned = summary.isPinned,
                            updatedAt = summary.updatedAt,
                        )
                    }
                    state.copy(
                        notes = notes,
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = null,
                        selectedNoteId = state.selectedNoteId?.takeIf { id ->
                            notes.any { it.id == id }
                        },
                    )
                }

                is NoteChatLoadResult.Failed -> state.copy(
                    notes = emptyList(),
                    selectedNoteId = null,
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = result.message,
                )
            }
        }
    }
}

private suspend fun <T> runSuspendCatching(block: suspend () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }
}
