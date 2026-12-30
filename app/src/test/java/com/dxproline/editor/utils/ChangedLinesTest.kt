package com.dxproline.editor.utils

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.ui.editor.editFromField
import org.junit.Assert.assertEquals
import org.junit.Test

class ChangedLinesTest {
    private fun Document.type(text: String) = text.forEach { c ->
        val at = value.selection.start
        editFromField(TextFieldValue(value.text.replaceRange(at, value.selection.end, c.toString()), TextRange(at + 1)))
    }
    private fun Document.caret(at: Int) = edit(value.copy(selection = TextRange(at)))

    @Test fun firstEnterMarksTheNewLineAtOnce() {
        for (newline in listOf("\n", "\r\n")) {
            val doc = Document("test", "Text", defaultNewline = newline)
            doc.type("a")
            assertEquals(setOf(0), doc.changes)
            doc.type("\n")
            assertEquals("a$newline", doc.value.text)
            assertEquals(setOf(0, 1), doc.changes)
            doc.type("\n")
            assertEquals(setOf(0, 1, 2), doc.changes)
            doc.undo()
            assertEquals(setOf(0, 1), doc.changes)
            doc.undo()
            assertEquals(setOf(0), doc.changes)
            doc.redo()
            assertEquals(setOf(0, 1), doc.changes)
        }
    }

    @Test fun enterMarksOnlyLinesWhoseTextChanged() {
        for (n in listOf("\n", "\r\n")) {
            val middle = Document("test", "Text", "abcd${n}x${n}y")
            middle.caret(2)
            middle.type("\n")
            assertEquals("ab${n}cd${n}x${n}y", middle.value.text)
            assertEquals(setOf(0, 1), middle.changes)
            middle.undo()
            assertEquals(emptySet<Int>(), middle.changes)

            // The next line is empty too, so only the caret tells which one is new.
            val beforeEmpty = Document("test", "Text", "a$n${n}b")
            beforeEmpty.caret(1)
            beforeEmpty.type("\n")
            assertEquals(setOf(1), beforeEmpty.changes)
        }
    }

    /** Two lines typed and saved, so both are green. */
    private fun saved(n: String) = Document("test", "Text", defaultNewline = n).apply {
        type("first\nother")
        markSaved(snapshot(), FileMetadata("content://test/1", "test.txt", canWrite = true))
        assertEquals(setOf(0, 1), savedChanges)
    }
    private fun Document.colors() = List(value.text.count { it == '\n' } + 1) {
        if (it in changes) 'o' else if (it in savedChanges) 'g' else '-'
    }.joinToString("")

    @Test fun savedLinesStayGreenAfterEnter() {
        for (n in listOf("\n", "\r\n")) {
            val end = saved(n)
            end.type("\n")
            assertEquals("ggo", end.colors())
            end.type("third")
            assertEquals("ggo", end.colors())
            end.type("\n")
            assertEquals("ggoo", end.colors())
            repeat(2) { end.undo() }
            assertEquals("ggo", end.colors())
            repeat(2) { end.redo() }
            assertEquals("ggoo", end.colors())
            end.markSaved(end.snapshot(), end.file!!)
            assertEquals("gggg", end.colors())
            // The marks also survive a restart of the app.
            end.type("x\n")
            assertEquals("gggoo", end.colors())
            assertEquals("gggoo", Document.restore(end.state()).colors())

            val middle = saved(n)
            middle.caret(5)
            middle.type("\n")
            assertEquals("gog", middle.colors())

            val start = saved(n)
            start.caret(5 + n.length)
            start.type("\n")
            assertEquals("gog", start.colors())

            val inside = saved(n)
            inside.caret(7 + n.length)
            inside.type("\n")
            assertEquals("goo", inside.colors())
        }
    }

    @Test fun removingLinesKeepsTheOthersGreen() {
        for (n in listOf("\n", "\r\n")) {
            val doc = saved(n)
            val text = doc.value.text
            doc.type("\n")
            doc.edit(TextFieldValue(text, TextRange(text.length)))
            assertEquals("gg", doc.colors())
            doc.type("\n")
            doc.type("\n")
            doc.edit(TextFieldValue(text + n, TextRange(text.length + n.length)))
            assertEquals("ggo", doc.colors())
            // Nothing else would show that a saved line is gone, so its place is marked.
            doc.edit(TextFieldValue("first", TextRange(5)))
            assertEquals("o", doc.colors())
        }
    }

    @Test fun marksMoveWithTheirLines() {
        val doc = Document("test", "Text", "a\nb\nc")
        doc.caret(5)
        doc.type("!")
        assertEquals(setOf(2), doc.changes)
        doc.caret(0)
        doc.type("\n")
        assertEquals(setOf(0, 3), doc.changes)
        // Joining the first two lines again leaves the original first line and the edit at the end.
        doc.edit(TextFieldValue("a\nb\nc!", TextRange(0)))
        assertEquals(setOf(0, 2), doc.changes)
        doc.edit(TextFieldValue("a\nb\nc", TextRange(5)))
        assertEquals(emptySet<Int>(), doc.changes)
    }
}
