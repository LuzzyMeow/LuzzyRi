package me.rerere.rikkahub.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NoteTableModelTest {
    @Test
    fun `parses aligned table with escaped pipes and round trips`() {
        val source = "| 名称 | 数量 | 备注 |\n| :--- | ---: | :---: |\n| A\\|B | 2 | 你好 |\n| 三体 | 1 | **好看** |"
        val parsed = parseNoteTable(source)
        assertNotNull(parsed)
        val table = parsed!!
        assertEquals(listOf("名称", "数量", "备注"), table.headers)
        assertEquals(
            listOf(
                NoteTableAlignment.LEFT,
                NoteTableAlignment.RIGHT,
                NoteTableAlignment.CENTER,
            ),
            table.alignments,
        )
        assertEquals("A|B", table.rows[0][0])
        assertEquals("**好看**", table.rows[1][2])
        val roundTrip = parseNoteTable(table.toMarkdown())!!
        assertEquals(table.headers, roundTrip.headers)
        assertEquals(table.rows, roundTrip.rows)
        assertEquals(table.alignments, roundTrip.alignments)
    }

    @Test
    fun `rejects non-table markdown`() {
        assertNull(parseNoteTable("hello world"))
        assertNull(parseNoteTable("| A | B |\n| not delimiter |"))
    }

    @Test
    fun `exports tsv and csv with escaping`() {
        val rows = listOf(
            listOf("名称", "备注"),
            listOf("A,B", "他说\"你好\"\n第二行"),
        )
        assertEquals(
            "名称\t备注\nA,B\t他说\"你好\" 第二行",
            noteTableToTsv(rows),
        )
        assertEquals(
            "名称,备注\n\"A,B\",\"他说\"\"你好\"\"\n第二行\"",
            noteTableToCsv(rows),
        )
    }

    @Test
    fun `row and column operations keep alignment and order`() {
        val table = NoteTableModel(
            headers = listOf("A", "B"),
            rows = listOf(listOf("1", "2"), listOf("3", "4")),
            alignments = listOf(NoteTableAlignment.LEFT, NoteTableAlignment.RIGHT),
        )
        val belowHead = table.rowBelow(0)
        assertEquals(listOf("", ""), belowHead.rows.first())
        assertEquals(3, belowHead.rows.size)
        val belowFirst = table.rowBelow(1)
        assertEquals(listOf("1", "2"), belowFirst.rows[0])
        assertEquals(listOf("", ""), belowFirst.rows[1])
        assertEquals(listOf("3", "4"), belowFirst.rows[2])
        val belowLast = table.rowBelow(2)
        assertEquals(3, belowLast.rows.size)
        assertEquals(listOf("", ""), belowLast.rows.last())
        assertEquals(0, table.rowAbove(1).rows.indexOfFirst { it.all(String::isEmpty) })
        assertEquals(2, table.rowAbove(0).rows.size)
        assertEquals(listOf(listOf("3", "4")), table.deleteRow(0).rows)

        val colRight = table.columnRight(0)
        assertEquals(listOf("A", "", "B"), colRight.headers)
        assertEquals(listOf("1", "", "2"), colRight.rows.first())
        assertEquals(
            listOf(NoteTableAlignment.LEFT, NoteTableAlignment.DEFAULT, NoteTableAlignment.RIGHT),
            colRight.alignments,
        )
        assertEquals(listOf("B"), table.deleteColumn(0).headers)
        assertEquals(listOf("2", "4"), table.deleteColumn(0).rows.flatten())
        assertEquals(listOf("A"), table.deleteColumn(1).headers)
        assertEquals(table, table.setAlignment(1, NoteTableAlignment.RIGHT))
        assertEquals(
            listOf(NoteTableAlignment.LEFT, NoteTableAlignment.CENTER),
            table.setAlignment(1, NoteTableAlignment.CENTER).alignments,
        )
    }
}
