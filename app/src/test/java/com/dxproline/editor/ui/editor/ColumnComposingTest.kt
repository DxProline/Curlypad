package com.dxproline.editor.ui.editor

import org.junit.Assert.*
import org.junit.Test

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document

class ColumnComposingTest {
    private fun column(reverse: Boolean) = Document("x", "normal", "a\r\nb").apply {
        if (reverse) selectColumn(3, 0, 4) else selectColumn(0, 3, 4)
    }

    private fun Document.key(s: String, remove: Int, composing: Boolean) {
        val end = value.selection.end
        val from = end - remove
        val text = value.text.replaceRange(from, end, s)
        val range = if (composing) TextRange(from, from + s.length) else null
        assertTrue(editFromField(TextFieldValue(text, TextRange(from + s.length), range)))
    }

    @Test fun compositionFollowsPrimaryCaret() {
        for (reverse in listOf(false, true)) {
            val doc = column(reverse)
            doc.key("c", 0, true)
            val end = doc.value.selection.end
            assertEquals(TextRange(end - 1, end), doc.value.composition!!)
            doc.key("č", 1, true)
            assertEquals(TextRange(end - 1, end), doc.value.composition!!)
            doc.editFromField(doc.value.copy(composition = null))
            assertNull(doc.value.composition)
            assertNotNull(doc.targets)
            doc.key("x", 0, false)
            doc.undo()
            assertEquals("ča\r\nčb", doc.value.text)
            doc.undo()
            assertEquals("a\r\nb", doc.value.text)
        }
    }

    @Test fun nextLetterStartsItsOwnComposition() {
        val doc = column(true)
        doc.key("c", 0, true)
        doc.key("d", 0, true)
        doc.undo()
        assertEquals("ca\r\ncb", doc.value.text)
        doc.undo()
        assertEquals("a\r\nb", doc.value.text)
    }

    @Test fun oneUndoAndRedo() {
        val doc = column(true)
        val before = doc.targets
        doc.key("c", 0, true)
        doc.key("č", 1, false)
        assertEquals("ča\r\nčb", doc.value.text)
        doc.undo()
        assertEquals("a\r\nb", doc.value.text)
        assertEquals(before, doc.targets)
        assertFalse(doc.canUndo)
        doc.redo()
        assertEquals("ča\r\nčb", doc.value.text)
        assertNull(doc.value.composition)
    }

    @Test fun pendingFrameAndLongerComposition() {
        val doc = column(true)
        val sync = FieldSync(doc.value)
        doc.editFromField(sync.rebase(TextFieldValue("ca\r\nb", TextRange(1), TextRange(0, 1)), doc.value))
        doc.editFromField(sync.rebase(TextFieldValue("c\u030ca\r\nb", TextRange(2), TextRange(0, 2)), doc.value))
        assertEquals(TextRange(0, 2), doc.value.composition!!)
        assertEquals("c\u030ca\r\nc\u030cb", doc.value.text)
        doc.editFromField(doc.value.copy(composition = null))
        doc.key("x", 0, false)
        assertEquals("c\u030cxa\r\nc\u030cxb", doc.value.text)
        doc.undo()
        doc.undo()
        assertEquals("a\r\nb", doc.value.text)
    }
}
