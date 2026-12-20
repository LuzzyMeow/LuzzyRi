package me.rerere.rikkahub.ui.pages.note

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.notes.NoteTableAlignment
import me.rerere.rikkahub.data.notes.NoteTableModel
import me.rerere.rikkahub.data.notes.escapeNoteTableCell
import me.rerere.rikkahub.data.notes.parseNoteTable

/**
 * Antheia 风格的直接表格编辑：网格本身可编辑，焦点所在单元格显示 Markdown 源码，
 * 其余单元格按行内样式渲染；Tab / 下一项移动焦点，支持增删行列。
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ActiveTableEditor(
    state: NoteLiveEditorState,
    initialModel: NoteTableModel,
    colors: AntheiaNoteColors,
    onLinkClick: (String) -> Unit,
    onApplyMarkdown: (String) -> Unit,
) {
    val sessionKey = state.session
    var columnCount by remember(sessionKey) { mutableIntStateOf(initialModel.columnCount.coerceAtLeast(1)) }
    val alignments = remember(sessionKey) {
        mutableStateListOf<NoteTableAlignment>().apply {
            repeat(columnCount) { index ->
                add(initialModel.alignments.getOrElse(index) { NoteTableAlignment.DEFAULT })
            }
        }
    }
    val cells = remember(sessionKey) {
        mutableStateListOf<TextFieldValue>().apply {
            val headers = List(columnCount) { index -> initialModel.headers.getOrElse(index) { "" } }
            addAll(headers.map { TextFieldValue(it) })
            initialModel.rows.forEach { row ->
                for (column in 0 until columnCount) {
                    add(TextFieldValue(row.getOrElse(column) { "" }))
                }
            }
        }
    }
    var lastEmitted by remember(sessionKey) { mutableStateOf(state.fieldState.text.toString()) }
    var focusedIndex by remember(sessionKey) { mutableIntStateOf(-1) }
    var focusRequestVersion by remember(sessionKey) { mutableIntStateOf(0) }
    val cellFocusRequester = remember(sessionKey) { FocusRequester() }

    fun rowCount(): Int =
        (cells.size / columnCount.coerceAtLeast(1) - 1).coerceAtLeast(0)

    fun modelFromCells(): NoteTableModel {
        val cols = columnCount.coerceAtLeast(1)
        val headers = List(cols) { index -> cells.getOrNull(index)?.text.orEmpty() }
        val rows = (1..rowCount()).map { rowIndex ->
            List(cols) { column ->
                cells.getOrNull(rowIndex * cols + column)?.text.orEmpty()
            }
        }
        return NoteTableModel(
            headers = headers,
            rows = rows,
            alignments = List(cols) { index ->
                alignments.getOrElse(index) { NoteTableAlignment.DEFAULT }
            },
        )
    }

    fun emit() {
        val markdown = modelFromCells().toMarkdown()
        if (markdown != lastEmitted) {
            lastEmitted = markdown
            onApplyMarkdown(markdown)
        }
    }

    fun updateCell(index: Int, value: TextFieldValue) {
        if (index !in cells.indices) return
        val sanitized = value.text.replace('\n', ' ').replace('\r', ' ')
        val start = value.selection.start.coerceIn(0, sanitized.length)
        val end = value.selection.end.coerceIn(0, sanitized.length)
        val next = value.copy(text = sanitized, selection = TextRange(start, end))
        if (cells[index].text != sanitized || cells[index].selection != next.selection) {
            cells[index] = next
        }
        emit()
    }

    fun moveFocus(delta: Int) {
        if (cells.isEmpty()) return
        val next = (focusedIndex + delta).coerceIn(0, cells.lastIndex)
        focusedIndex = next
        focusRequestVersion += 1
    }

    fun applyModel(next: NoteTableModel, focusRow: Int, focusColumn: Int) {
        val cols = next.columnCount.coerceAtLeast(1)
        columnCount = cols
        alignments.clear()
        repeat(cols) { index ->
            alignments += next.alignments.getOrElse(index) { NoteTableAlignment.DEFAULT }
        }
        val rebuilt = ArrayList<TextFieldValue>(1 + next.rows.size)
        for (column in 0 until cols) {
            rebuilt += TextFieldValue(next.headers.getOrElse(column) { "" })
        }
        next.rows.forEach { row ->
            for (column in 0 until cols) {
                rebuilt += TextFieldValue(row.getOrElse(column) { "" })
            }
        }
        cells.clear()
        cells.addAll(rebuilt)
        focusedIndex = (focusRow.coerceAtLeast(0) * cols + focusColumn.coerceAtLeast(0))
            .coerceIn(0, (rebuilt.size - 1).coerceAtLeast(0))
        focusRequestVersion += 1
        emit()
    }

    fun focusedCell(): Pair<Int, Int> {
        val cols = columnCount.coerceAtLeast(1)
        if (focusedIndex !in cells.indices) return 0 to 0
        return (focusedIndex / cols) to (focusedIndex % cols)
    }

    fun insertRow(above: Boolean) {
        val (row, column) = focusedCell()
        if (above && row == 0) return
        val model = modelFromCells()
        if (above) {
            applyModel(model.rowAbove(row), row, column)
        } else {
            applyModel(model.rowBelow(row), row + 1, column)
        }
    }

    fun insertColumn(left: Boolean) {
        val (row, column) = focusedCell()
        val model = modelFromCells()
        if (left) {
            applyModel(model.columnLeft(column), row, column)
        } else {
            applyModel(model.columnRight(column), row, column + 1)
        }
    }

    fun deleteFocusedRow() {
        val (row, column) = focusedCell()
        if (row == 0) return
        val model = modelFromCells()
        val nextRow = if (row >= model.rows.size) row - 1 else row
        applyModel(model.deleteRow(row - 1), nextRow, column)
    }

    fun deleteFocusedColumn() {
        val (row, column) = focusedCell()
        if (columnCount <= 1) return
        applyModel(modelFromCells().deleteColumn(column), row, column.coerceAtMost(columnCount - 2))
    }

    fun cycleFocusedAlignment() {
        val (row, column) = focusedCell()
        val model = modelFromCells()
        val current = model.alignments.getOrElse(column) { NoteTableAlignment.DEFAULT }
        val next = when (current) {
            NoteTableAlignment.DEFAULT -> NoteTableAlignment.LEFT
            NoteTableAlignment.LEFT -> NoteTableAlignment.CENTER
            NoteTableAlignment.CENTER -> NoteTableAlignment.RIGHT
            NoteTableAlignment.RIGHT -> NoteTableAlignment.DEFAULT
        }
        applyModel(model.setAlignment(column, next), row, column)
    }

    val currentFieldText = state.fieldState.text.toString()
    LaunchedEffect(sessionKey, currentFieldText) {
        if (currentFieldText == lastEmitted) return@LaunchedEffect
        val parsed = parseNoteTable(currentFieldText) ?: return@LaunchedEffect
        lastEmitted = currentFieldText
        columnCount = parsed.columnCount.coerceAtLeast(1)
        alignments.clear()
        repeat(columnCount) { index ->
            alignments += parsed.alignments.getOrElse(index) { NoteTableAlignment.DEFAULT }
        }
        val rebuilt = ArrayList<TextFieldValue>(parsed.headers.size + parsed.rows.size * columnCount)
        for (column in 0 until columnCount) {
            rebuilt += TextFieldValue(parsed.headers.getOrElse(column) { "" })
        }
        parsed.rows.forEach { row ->
            for (column in 0 until columnCount) {
                rebuilt += TextFieldValue(row.getOrElse(column) { "" })
            }
        }
        cells.clear()
        cells.addAll(rebuilt)
    }

    LaunchedEffect(sessionKey, focusedIndex, focusRequestVersion) {
        if (focusedIndex in cells.indices) {
            withFrameNanos { }
            runCatching { cellFocusRequester.requestFocus() }
        }
    }

    val snapshotCells = cells.toList()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val viewportWidth = maxWidth
        val widths = remember(snapshotCells, columnCount, viewportWidth) {
            tableEditorColumnWidths(snapshotCells, columnCount, viewportWidth.value)
        }
        val tableWidth = widths.fold(0.dp) { total, value -> total + value }
        val horizontalScroll = rememberScrollState()
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(horizontalScroll),
            ) {
                Column(
                    modifier = Modifier
                        .width(tableWidth)
                        .clip(RoundedCornerShape(6.dp))
                        .border(1.dp, colors.tableBorder, RoundedCornerShape(6.dp)),
                ) {
                    val rows = rowCount()
                    repeat(rows + 1) { row ->
                        if (row > 0) {
                            HorizontalDivider(thickness = 1.dp, color = colors.tableLine)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min),
                        ) {
                            repeat(columnCount) { column ->
                                val index = row * columnCount + column
                                val cellValue = snapshotCells.getOrNull(index) ?: TextFieldValue("")
                                EditableTableCell(
                                    value = cellValue,
                                    focused = focusedIndex == index,
                                    header = row == 0,
                                    alignment = alignments.getOrNull(column) ?: NoteTableAlignment.DEFAULT,
                                    width = widths[column],
                                    colors = colors,
                                    focusRequester = cellFocusRequester,
                                    onFocusRequest = {
                                        focusedIndex = index
                                        focusRequestVersion += 1
                                    },
                                    onValueChange = { next -> updateCell(index, next) },
                                    onLinkClick = onLinkClick,
                                    onMoveNext = { moveFocus(1) },
                                    onMovePrevious = { moveFocus(-1) },
                                )
                                if (column != columnCount - 1) {
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .fillMaxHeight()
                                            .background(colors.tableLine),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (tableWidth > viewportWidth + 0.5.dp) {
                Text(
                    text = stringResource(R.string.note_table_scroll_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textFaint,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
            ) {
                val focusedRow = focusedCell().first
                TextButton(
                    onClick = { insertRow(above = true) },
                    enabled = focusedRow > 0,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(stringResource(R.string.note_table_row_above), maxLines = 1)
                }
                TextButton(
                    onClick = { insertRow(above = false) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(stringResource(R.string.note_table_row_below), maxLines = 1)
                }
                TextButton(
                    onClick = { insertColumn(left = true) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(stringResource(R.string.note_table_col_left), maxLines = 1)
                }
                TextButton(
                    onClick = { insertColumn(left = false) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(stringResource(R.string.note_table_col_right), maxLines = 1)
                }
                TextButton(
                    onClick = ::deleteFocusedRow,
                    enabled = focusedRow > 0,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(stringResource(R.string.note_table_delete_row), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(
                    onClick = ::deleteFocusedColumn,
                    enabled = columnCount > 1,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(stringResource(R.string.note_table_delete_column), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val focusedColumn = focusedCell().second
                val focusedAlignment = alignments.getOrElse(focusedColumn) { NoteTableAlignment.DEFAULT }
                TextButton(
                    onClick = ::cycleFocusedAlignment,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        stringResource(
                            when (focusedAlignment) {
                                NoteTableAlignment.DEFAULT -> R.string.note_table_align_default
                                NoteTableAlignment.LEFT -> R.string.note_table_align_left
                                NoteTableAlignment.CENTER -> R.string.note_table_align_center
                                NoteTableAlignment.RIGHT -> R.string.note_table_align_right
                            }
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun EditableTableCell(
    value: TextFieldValue,
    focused: Boolean,
    header: Boolean,
    alignment: NoteTableAlignment,
    width: Dp,
    colors: AntheiaNoteColors,
    focusRequester: FocusRequester,
    onFocusRequest: () -> Unit,
    onValueChange: (TextFieldValue) -> Unit,
    onLinkClick: (String) -> Unit,
    onMoveNext: () -> Unit,
    onMovePrevious: () -> Unit,
) {
    val style = TextStyle(
        color = colors.text,
        fontSize = AntheiaNoteMetrics.tableSize,
        lineHeight = AntheiaNoteMetrics.tableLineHeight,
        fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
        letterSpacing = (-0.01).em,
    )
    val textAlign = when (alignment) {
        NoteTableAlignment.DEFAULT,
        NoteTableAlignment.LEFT -> TextAlign.Start
        NoteTableAlignment.CENTER -> TextAlign.Center
        NoteTableAlignment.RIGHT -> TextAlign.End
    }
    val baseModifier = Modifier
        .width(width)
        .height(IntrinsicSize.Min)
        .background(if (header) colors.tableHeaderBg else Color.Transparent)
    if (focused) {
        Box(
            modifier = baseModifier.padding(horizontal = 10.dp, vertical = 7.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Tab) {
                            if (event.isShiftPressed) onMovePrevious() else onMoveNext()
                            true
                        } else {
                            false
                        }
                    },
                singleLine = false,
                maxLines = 6,
                textStyle = style.copy(textAlign = textAlign),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { onMoveNext() }),
            )
        }
    } else {
        Box(
            modifier = baseModifier
                .clickable(onClick = onFocusRequest)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            contentAlignment = when (alignment) {
                NoteTableAlignment.RIGHT -> Alignment.CenterEnd
                NoteTableAlignment.CENTER -> Alignment.Center
                else -> Alignment.CenterStart
            },
        ) {
            if (value.text.isNotEmpty()) {
                AntheiaInlineMarkdown(
                    markdown = value.text,
                    colors = colors,
                    style = style,
                    onLinkClick = onLinkClick,
                    textAlign = textAlign,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(
                    text = " ",
                    style = style.copy(textAlign = textAlign),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun tableEditorColumnWidths(
    cells: List<TextFieldValue>,
    columnCount: Int,
    viewportWidth: Float,
): List<Dp> {
    val cols = columnCount.coerceAtLeast(1)
    val widths = (0 until cols).map { column ->
        val maxUnits = cells.indices
            .filter { index -> index % cols == column }
            .maxOfOrNull { index ->
                cells[index].text.lineSequence().maxOfOrNull { line ->
                    line.sumOf { char -> if (char.code >= 0x2E80) 2.0 else 1.15 }
                } ?: 0.0
            }?.toFloat() ?: 0f
        (maxUnits * 8f + 28f).coerceIn(104f, 260f)
    }.toMutableList()
    val total = widths.sum()
    if (total < viewportWidth) {
        val extra = (viewportWidth - total) / widths.size
        for (index in widths.indices) widths[index] += extra
    }
    return widths.map { it.dp }
}
