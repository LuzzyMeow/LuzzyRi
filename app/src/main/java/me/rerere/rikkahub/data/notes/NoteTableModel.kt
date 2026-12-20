package me.rerere.rikkahub.data.notes

internal enum class NoteTableAlignment {
    DEFAULT,
    LEFT,
    CENTER,
    RIGHT,
}

internal data class NoteTableModel(
    val headers: List<String>,
    val rows: List<List<String>>,
    val alignments: List<NoteTableAlignment>,
) {
    val columnCount: Int get() = headers.size

    /** 在表头下方的第 [tableRow] 行（0 为表头，1 起为数据行）上方插入空行。 */
    fun rowAbove(tableRow: Int): NoteTableModel {
        if (tableRow !in 1..rows.size) return this
        val updatedRows = rows.toMutableList().apply {
            add(tableRow - 1, List(columnCount) { "" })
        }
        return copy(rows = updatedRows)
    }

    /** 在表头/第 [tableRow] 行下方插入空行；0 表示表头下方，rows.size 表示末行下方。 */
    fun rowBelow(tableRow: Int): NoteTableModel {
        if (tableRow !in 0..rows.size) return this
        val updatedRows = rows.toMutableList().apply {
            add(tableRow, List(columnCount) { "" })
        }
        return copy(rows = updatedRows)
    }

    fun columnLeft(column: Int): NoteTableModel {
        if (column !in 0 until columnCount) return this
        return withColumnInserted(column)
    }

    fun columnRight(column: Int): NoteTableModel {
        if (column !in 0 until columnCount) return this
        return withColumnInserted(column + 1)
    }

    private fun withColumnInserted(index: Int): NoteTableModel {
        val updatedHeaders = headers.toMutableList().apply { add(index, "") }
        val updatedRows = rows.map { row ->
            row.toMutableList().apply { add(index, "") }
        }
        val updatedAlignments = alignments.toMutableList().apply { add(index, NoteTableAlignment.DEFAULT) }
        return copy(
            headers = updatedHeaders,
            rows = updatedRows,
            alignments = updatedAlignments,
        )
    }

    fun deleteRow(row: Int): NoteTableModel {
        if (row !in 0 until rows.size) return this
        return copy(rows = rows.filterIndexed { index, _ -> index != row })
    }

    fun deleteColumn(column: Int): NoteTableModel {
        if (columnCount <= 1 || column !in 0 until columnCount) return this
        return NoteTableModel(
            headers = headers.filterIndexed { index, _ -> index != column },
            rows = rows.map { row ->
                List(columnCount - 1) { index ->
                    row.getOrElse(if (index < column) index else index + 1) { "" }
                }
            },
            alignments = alignments.filterIndexed { index, _ -> index != column },
        )
    }

    fun setAlignment(column: Int, alignment: NoteTableAlignment): NoteTableModel {
        if (column !in 0 until columnCount) return this
        return copy(
            alignments = List(columnCount) { index ->
                if (index == column) alignment else alignments.getOrElse(index) { NoteTableAlignment.DEFAULT }
            },
        )
    }

    fun toMarkdown(): String {
        if (columnCount == 0) return ""
        fun formatRow(cells: List<String>): String = buildString {
            append("| ")
            for (column in 0 until columnCount) {
                if (column > 0) append(" | ")
                append(escapeNoteTableCell(cells.getOrElse(column) { "" }))
            }
            append(" |")
        }
        val delimiter = buildString {
            append("| ")
            for (column in 0 until columnCount) {
                if (column > 0) append(" | ")
                append(
                    when (alignments.getOrElse(column) { NoteTableAlignment.DEFAULT }) {
                        NoteTableAlignment.DEFAULT -> "---"
                        NoteTableAlignment.LEFT -> ":---"
                        NoteTableAlignment.CENTER -> ":---:"
                        NoteTableAlignment.RIGHT -> "---:"
                    }
                )
            }
            append(" |")
        }
        return buildString {
            appendLine(formatRow(headers))
            appendLine(delimiter)
            rows.forEach { row -> appendLine(formatRow(row)) }
        }.trimEnd()
    }
}

internal fun parseNoteTable(markdown: String): NoteTableModel? {
    val lines = markdown.lines().map { it.trimEnd('\r') }.filter { it.isNotBlank() }
    if (lines.size < 2) return null
    if (!lines[0].contains('|') || !lines[1].contains('|')) return null
    val header = splitNoteTableRow(lines[0])
    val delimiter = splitNoteTableRow(lines[1])
    if (delimiter.isEmpty() || delimiter.any { !isTableDelimiterCell(it) }) return null
    val columnCount = maxOf(header.size, delimiter.size)
    if (columnCount == 0) return null
    val headers = List(columnCount) { index -> header.getOrElse(index) { "" } }
    val alignments = List(columnCount) { index ->
        alignmentOf(delimiter.getOrElse(index) { "---" })
    }
    val rows = lines.drop(2)
        .filter { it.contains('|') }
        .map { line ->
            val cells = splitNoteTableRow(line)
            List(columnCount) { index -> cells.getOrElse(index) { "" } }
        }
    return NoteTableModel(headers = headers, rows = rows, alignments = alignments)
}

private fun isTableDelimiterCell(raw: String): Boolean {
    val cell = raw.trim()
    if (cell.isEmpty()) return false
    var start = 0
    var end = cell.length
    if (cell[start] == ':') start += 1
    if (end > start && cell[end - 1] == ':') end -= 1
    if (end <= start) return false
    return cell.substring(start, end).all { it == '-' }
}

private fun alignmentOf(raw: String): NoteTableAlignment {
    val cell = raw.trim()
    val left = cell.startsWith(':')
    val right = cell.endsWith(':') && cell.length > 1
    return when {
        left && right -> NoteTableAlignment.CENTER
        left -> NoteTableAlignment.LEFT
        right -> NoteTableAlignment.RIGHT
        else -> NoteTableAlignment.DEFAULT
    }
}

internal fun splitNoteTableRow(line: String): List<String> {
    val trimmed = line.trim()
    if (trimmed.isEmpty()) return emptyList()
    val cells = ArrayList<String>()
    val current = StringBuilder()
    var escaped = false
    for (char in trimmed) {
        when {
            escaped -> {
                if (char != '|') current.append('\\')
                current.append(char)
                escaped = false
            }
            char == '\\' -> escaped = true
            char == '|' -> {
                cells += current.toString().trim()
                current.clear()
            }
            else -> current.append(char)
        }
    }
    if (escaped) current.append('\\')
    if (current.isNotEmpty() || !trimmed.endsWith('|')) cells += current.toString().trim()
    if (trimmed.startsWith('|') && cells.isNotEmpty()) cells.removeAt(0)
    if (cells.size > 1 && cells.last().isBlank() && trimmed.endsWith('|')) {
        cells.removeAt(cells.lastIndex)
    }
    return cells
}

internal fun escapeNoteTableCell(raw: String): String = raw
    .replace("|", "\\|")
    .replace("\r\n", "<br>")
    .replace("\n", "<br>")
    .trim()

internal fun noteTableToTsv(rows: List<List<String>>): String =
    rows.joinToString("\n") { row ->
        row.joinToString("\t") { cell -> cell.replace("\r", "").replace("\n", " ") }
    }

internal fun noteTableToCsv(rows: List<List<String>>): String =
    rows.joinToString("\n") { row -> row.joinToString(",") { cell -> csvField(cell) } }

private fun csvField(raw: String): String {
    val value = raw.replace("\r\n", "\n").replace("\r", "\n")
    return if (value.any { it == ',' || it == '"' || it == '\n' }) {
        "\"" + value.replace("\"", "\"\"") + "\""
    } else {
        value
    }
}
