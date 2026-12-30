package com.dxproline.editor.columns

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class ColumnHistoryTest {
    private fun undo(plan: BatchEdit) {
        val tab = Document("draft", "Text", plan.source)
        val before = TextFieldValue(plan.source, TextRange(plan.source.length, 0))
        tab.edit(before)
        val after = TextFieldValue(plan.text, TextRange(plan.primary.head))
        assertTrue(plan.changed)
        tab.edit(after)
        assertTrue(tab.canUndo)
        tab.undo()
        assertFalse(tab.canUndo)
        assertEquals(before, tab.value)
        assertFalse(tab.modified)
        tab.redo()
        assertEquals(after, tab.value)
        assertFalse(tab.canRedo)
    }

    @Test fun oneUndoEachForBothTargetTypes() {
        val editor = ColumnEditor("ab\r\nž🚀\ncd")
        val box = Rectangle(2, 1, 0, 2)
        val multiple = Multiple(listOf(Cursor(10, 9), Cursor(1, 2), Cursor(5, 7)))
        for (targets in listOf(box, multiple)) {
            undo(editor.type(targets, "X"))
            undo(editor.paste(targets, "1\n2\n3"))
            undo(editor.numbers(targets))
            undo(editor.delete(targets))
            undo(editor.backspace(targets))
        }
        undo(editor.paste(Rectangle(2, 1, 2, 1), "d\nč\n🚀"))
    }

    @Test fun ninetyThousandRowsAndCursors() {
        val text = "č🚀\r\nč🚀\n".repeat(44_999) + "č🚀\r\nč🚀"
        val editor = ColumnEditor(text)
        val box = Rectangle(0, 1, 89_999, 2)
        val copy = editor.copy(box)
        assertEquals(90_000, copy.lineSequence().count())
        val plan = editor.numbers(box, NumberSeries(digits = 5))
        assertEquals(90_000, plan.after.cursors.size)
        assertTrue(plan.text.startsWith("č00001\r\nč00002\n"))
        assertTrue(plan.text.endsWith("č90000"))
        assertEquals(plan.text.length, plan.primary.head)
        undo(plan)
        val onlyLetters = editor.delete(box)
        assertEquals(text.replace("🚀", ""), onlyLetters.text)
        val putBack = ColumnEditor(onlyLetters.text).type(onlyLetters.after, "🚀")
        assertEquals(text, putBack.text)
        assertEquals(90_000, putBack.after.cursors.size)
        assertEquals(text, ColumnEditor(onlyLetters.text).paste(onlyLetters.after, copy).text)
    }
}
