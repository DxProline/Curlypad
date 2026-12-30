package com.dxproline.editor.lines

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.editor.EditResult
import com.dxproline.editor.lines.LineCommand.*
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class LineHistoryTest {
    private fun history(text: String, a: Int, b: Int, result: EditResult) {
        val tab = Document("x", "java", text)
        val before = TextFieldValue(text, TextRange(a, b))
        tab.edit(before)
        assertNotEquals(text, result.text)
        assertTrue(result.start in 0..result.text.length && result.end in 0..result.text.length)
        val after = TextFieldValue(result.text, TextRange(result.start, result.end))
        tab.edit(after)
        assertTrue(tab.canUndo)
        tab.undo()
        assertEquals(before, tab.value)
        assertFalse(tab.canUndo)
        assertFalse(tab.modified)
        tab.redo()
        assertEquals(after, tab.value)
    }

    @Test fun oneUndoAndRedoAcrossCommands() {
        for (command in LineCommand.entries) {
            if (command == RANDOM) continue
            val s = when (command) {
                BLOCK_UNCOMMENT -> "/*č\r\nŤ*/"
                UNCOMMENT -> "// a\n// b"
                else -> "  žESŤ 🚀  \r\n\n  čap  \nZ"
            }
            val a = if (command == MOVE_UP) s.length else if (command == MOVE_DOWN) 0 else s.length
            val b = if (command == MOVE_UP || command == MOVE_DOWN) a else 0
            history(s, a, b, LineCommands.apply(command, s, a, b, "java"))
        }
        val s = "2\r\n1\n3"
        // Rows of the same length stay as they are.
        for (mode in SortMode.entries - SortMode.LENGTH) history(s, 4, 0, LineCommands.sort(s, 4, 0, mode))
    }

    @Test fun ninetyThousandMixedRowsRemainEditable() {
        val s = buildString {
            for (i in 90_000 downTo 1) {
                append(i).append(" č🚀 ")
                if (i > 1) append(if (i % 2 == 0) "\r\n" else "\n")
            }
        }
        val sorted = LineCommands.sort(s, s.length, 0, SortMode.INTEGER)
        assertTrue(sorted.text.startsWith("1 č🚀 \r\n2 č🚀 \n"))
        assertTrue(sorted.text.endsWith("90000 č🚀 "))
        assertEquals(90_000, sorted.text.lineSequence().count())
        history(s, s.length, 0, sorted)
        val trimmed = LineCommands.apply(TRIM_END, s, 0)
        assertEquals(s.length - 90_000, trimmed.text.length)
        val upper = LineCommands.apply(UPPER, s, 0, s.length)
        assertEquals(90_000, upper.text.count { it == 'Č' })
        val marked = LineCommands.apply(COMMENT, s, s.length, 0, "Python")
        assertEquals(s.length + 180_000, marked.text.length)
        assertEquals(s, LineCommands.apply(UNCOMMENT, marked.text, marked.start, marked.end, "Python").text)
        val moved = LineCommands.apply(MOVE_UP, s, s.length)
        assertTrue(moved.text.endsWith("2 č🚀 "))
        assertEquals(s, LineCommands.apply(MOVE_DOWN, moved.text, moved.end).text)
        val empty = "\r\n \t\n".repeat(45_000)
        assertEquals("", LineCommands.apply(REMOVE_BLANK, empty, empty.length, 0).text)
    }
}
