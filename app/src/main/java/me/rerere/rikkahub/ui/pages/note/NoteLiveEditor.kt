package me.rerere.rikkahub.ui.pages.note

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.notes.NoteMarkdownBlock
import me.rerere.rikkahub.data.notes.NoteMarkdownBlockKind
import me.rerere.rikkahub.data.notes.noteMarkdownBlockKind
import me.rerere.rikkahub.data.notes.parseNoteTable
import me.rerere.rikkahub.data.notes.splitNoteMarkdownBlocks
import me.rerere.rikkahub.ui.theme.JetbrainsMono

@Stable
internal class NoteLiveEditorState {
    val fieldState = TextFieldState()
    val focusRequester = FocusRequester()

    var activeStart by mutableIntStateOf(-1)
        private set
    var activeEnd by mutableIntStateOf(-1)
        private set
    var session by mutableIntStateOf(0)
        private set

    val isEditing: Boolean get() = activeStart >= 0

    fun begin(start: Int, end: Int, text: String) {
        activeStart = start
        activeEnd = end
        fieldState.setTextAndPlaceCursorAtEnd(text)
        session += 1
    }

    fun updateEnd(end: Int) {
        activeEnd = end
    }

    fun clear() {
        activeStart = -1
        activeEnd = -1
        session += 1
    }
}

private sealed interface LiveEditorItem {
    val kind: NoteMarkdownBlockKind

    data class Rendered(val block: NoteMarkdownBlock) : LiveEditorItem {
        override val kind: NoteMarkdownBlockKind = block.kind
    }

    data class Active(
        val start: Int,
        val end: Int,
        override val kind: NoteMarkdownBlockKind,
    ) : LiveEditorItem
}

/**
 * Antheia 风格的块级所见即所得编辑：
 * 光标所在块显示原始 Markdown，其余块直接按 AntheiaNoteMarkdown 排版。
 */
@Composable
internal fun NoteLiveMarkdownEditor(
    source: String,
    state: NoteLiveEditorState,
    resolveMarkdown: (String) -> String,
    onBeginEdit: (start: Int, end: Int, text: String, kind: NoteMarkdownBlockKind) -> Unit,
    onToggleTask: (block: NoteMarkdownBlock, taskOrdinal: Int) -> Unit,
    onLinkClick: (String) -> Unit,
    listState: LazyListState? = null,
    modifier: Modifier = Modifier,
) {
    val colors = rememberAntheiaNoteColors()
    val fallbackListState = rememberLazyListState()
    val listState = listState ?: fallbackListState
    val blocks = remember(source) { splitNoteMarkdownBlocks(source) }
    val activeStart = state.activeStart
    val activeEnd = state.activeEnd
    val activeKind = if (activeStart >= 0) {
        noteMarkdownBlockKind(state.fieldState.text.toString())
    } else {
        null
    }
    val items = remember(blocks, activeStart, activeEnd, activeKind) {
        if (activeStart < 0 || activeKind == null) {
            blocks.map<NoteMarkdownBlock, LiveEditorItem> { block -> LiveEditorItem.Rendered(block) }
        } else {
            val visible = blocks.filterNot { block ->
                (block.end > activeStart && block.start < activeEnd) ||
                    (block.start == activeStart && activeEnd == activeStart)
            }
            val result = visible.map<NoteMarkdownBlock, LiveEditorItem> { block ->
                LiveEditorItem.Rendered(block)
            }.toMutableList()
            val insertAt = result.indexOfFirst { item ->
                (item as LiveEditorItem.Rendered).block.start >= activeStart
            }.let { index -> if (index < 0) result.size else index }
            result.add(insertAt, LiveEditorItem.Active(activeStart, activeEnd, activeKind))
            result
        }
    }

    LaunchedEffect(state.session, activeStart) {
        if (activeStart >= 0) {
            withFrameNanos { }
            runCatching { state.focusRequester.requestFocus() }
        }
    }

    Box(modifier = modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = AntheiaNoteMetrics.contentMaxWidth + 32.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .clickable {
                        onBeginEdit(0, 0, "", NoteMarkdownBlockKind.PARAGRAPH)
                    },
            ) {
                Text(
                    text = stringResource(R.string.note_body_placeholder),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        color = colors.textFaint,
                        fontSize = AntheiaNoteMetrics.bodySize,
                        lineHeight = AntheiaNoteMetrics.bodyLineHeight,
                    ),
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            ) {
                itemsIndexed(items, key = { index, _ -> index }) { index, item ->
                    val topPadding = if (index == 0) {
                        0.dp
                    } else when (item.kind) {
                        NoteMarkdownBlockKind.HEADING,
                        NoteMarkdownBlockKind.DIVIDER -> 24.dp
                        else -> 14.dp
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = AntheiaNoteMetrics.contentMaxWidth + 32.dp)
                            .padding(top = topPadding),
                    ) {
                        when (item) {
                            is LiveEditorItem.Rendered -> {
                                val block = item.block
                                val markdown = if (block.kind == NoteMarkdownBlockKind.FRONTMATTER) {
                                    "```yaml\n" +
                                        block.text.removePrefix("---").removeSuffix("---").trim() +
                                        "\n```"
                                } else {
                                    resolveMarkdown(block.text)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onBeginEdit(block.start, block.end, block.text, block.kind)
                                        },
                                ) {
                                    AntheiaNoteMarkdown(
                                        markdown = markdown,
                                        modifier = Modifier.fillMaxWidth(),
                                        onLinkClick = onLinkClick,
                                        onToggleTask = if (block.kind == NoteMarkdownBlockKind.FRONTMATTER) {
                                            null
                                        } else {
                                            { ordinal -> onToggleTask(block, ordinal) }
                                        },
                                    )
                                }
                            }

                            is LiveEditorItem.Active -> {
                                ActiveBlockEditor(
                                    state = state,
                                    kind = item.kind,
                                    colors = colors,
                                    onLinkClick = onLinkClick,
                                    onApplyMarkdown = { next ->
                                        if (state.fieldState.text.toString() != next) {
                                            state.fieldState.setTextAndPlaceCursorAtEnd(next)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveBlockEditor(
    state: NoteLiveEditorState,
    kind: NoteMarkdownBlockKind,
    colors: AntheiaNoteColors,
    onLinkClick: (String) -> Unit,
    onApplyMarkdown: (String) -> Unit,
) {
    val text = state.fieldState.text.toString()
    val initialTable = remember(state.session, state.activeStart) {
        parseNoteTable(state.fieldState.text.toString())
    }
    if (kind == NoteMarkdownBlockKind.TABLE && initialTable != null) {
        ActiveTableEditor(
            state = state,
            initialModel = initialTable,
            colors = colors,
            onLinkClick = onLinkClick,
            onApplyMarkdown = onApplyMarkdown,
        )
        return
    }
    val isHeading = kind == NoteMarkdownBlockKind.HEADING
    val isCode = kind == NoteMarkdownBlockKind.CODE
    val headingLevel = if (isHeading) {
        Regex("""^ {0,3}(#{1,6})(?:\s|$)""").find(text)?.groupValues?.getOrNull(1)?.length ?: 1
    } else {
        1
    }
    val style = when {
        isCode -> AntheiaTextStyles.code(colors)
        isHeading -> AntheiaTextStyles.heading(colors, headingLevel)
        kind == NoteMarkdownBlockKind.QUOTE -> AntheiaTextStyles.body(colors).copy(color = colors.quoteText)
        else -> AntheiaTextStyles.body(colors)
    }
    val containerModifier = when {
        isCode -> Modifier
            .fillMaxWidth()
            .background(colors.codeBg, RoundedCornerShape(AntheiaNoteMetrics.radiusCode))
            .padding(horizontal = 14.dp, vertical = 12.dp)
        kind == NoteMarkdownBlockKind.QUOTE -> Modifier
            .fillMaxWidth()
            .border(1.dp, colors.border, RoundedCornerShape(AntheiaNoteMetrics.radiusInline))
            .background(colors.surfaceAlt.copy(alpha = 0.35f), RoundedCornerShape(AntheiaNoteMetrics.radiusInline))
            .padding(horizontal = 10.dp, vertical = 6.dp)
        else -> Modifier
            .fillMaxWidth()
            .background(colors.surfaceAlt.copy(alpha = 0.28f), RoundedCornerShape(AntheiaNoteMetrics.radiusInline))
            .padding(horizontal = 6.dp, vertical = 4.dp)
    }
    BasicTextField(
        state = state.fieldState,
        modifier = Modifier
            .focusRequester(state.focusRequester)
            .then(containerModifier),
        textStyle = style,
        lineLimits = TextFieldLineLimits.MultiLine(),
        cursorBrush = SolidColor(colors.accent),
    )
}

private object AntheiaTextStyles {
    fun body(colors: AntheiaNoteColors): TextStyle = TextStyle(
        color = colors.text,
        fontSize = AntheiaNoteMetrics.bodySize,
        lineHeight = AntheiaNoteMetrics.bodyLineHeight,
        letterSpacing = (-0.01).em,
    )

    fun heading(colors: AntheiaNoteColors, level: Int): TextStyle {
        val size = AntheiaNoteMetrics.headingSize(level)
        return TextStyle(
            color = if (level == 6) colors.textMuted else colors.heading,
            fontSize = size.sp,
            lineHeight = (size * 1.25f).sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.01).em,
        )
    }

    fun code(colors: AntheiaNoteColors): TextStyle = TextStyle(
        color = colors.codeFg,
        fontSize = AntheiaNoteMetrics.codeSize,
        lineHeight = AntheiaNoteMetrics.codeLineHeight,
        fontFamily = JetbrainsMono,
    )
}

