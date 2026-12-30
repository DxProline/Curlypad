package com.dxproline.editor.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.SessionState
import com.dxproline.editor.data.storage.SessionStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class TextViewportTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun incrementalIndexMatchesFreshScanEvenForAnUnexpectedImeEdit() {
        val source = "abc\r\n".repeat(90000)
        val initial = LineIndex(source)
        for (at in listOf(0, 1002, source.length)) {
            for (piece in listOf("7", "č", "🌲", "\tword", "\r\n", "x".repeat(128))) {
                val next = source.replaceRange(at, at, piece)
                val expected = LineIndex(next)
                for (cursor in listOf(1, at + piece.length)) {
                    val actual = initial.updated(next)
                    assertArrayEquals(expected.starts, actual.starts)
                    assertEquals(expected.widest, actual.widest)
                    assertEquals(expected.bytesTo(next.length), actual.bytesTo(next.length))
                }
            }
        }
        assertEquals(90001, initial.lines)
        assertEquals(source.length, initial.starts.last())
    }

    @Test fun movementToShortLinesUsesDocumentOffsetsAndAvoidsHalfCharacters() {
        val prefix = "abc\r\n".repeat(5000)
        val rows = DisplayRows(LineIndex(prefix + "abcdef\r\nx\r\n🌲z\r\n"))
        val at = prefix.length + 5
        val short = rows.move(at, 1, rows.column(at))
        assertEquals(prefix.length + 9, short)
        assertEquals(at, rows.move(short, -1, 5))
        assertEquals(prefix.length + 11, rows.move(short, 1, 1))
        assertEquals(rows.index.text.length, rows.move(short, 50, 1))
    }

    @Test fun keyboardDeletionCannotRemoveTextBetweenViewportAndCursor() {
        val prefix = "abc\r\n".repeat(5000)
        val doc = Document("test", "Text", prefix + "one two\r\nend")
        val at = prefix.length + 4
        doc.edit(doc.value.copy(selection = TextRange(at)))
        doc.deleteToBoundary(forward = true, word = true)
        assertEquals(prefix + "one \r\nend", doc.value.text)
        doc.undo()
        doc.deleteToBoundary(forward = false, word = false)
        assertEquals(prefix + "two\r\nend", doc.value.text)
        doc.undo()
        doc.edit(doc.value.copy(selection = TextRange(prefix.length)))
        doc.deleteToBoundary(forward = false, word = true)
        assertEquals(prefix.dropLast(2) + "one two\r\nend", doc.value.text)
    }

    @Test fun scrollScaleKeepsLastLineReachableAtLargeFontSizes() {
        for (height in listOf(24, 240, 460)) {
            val geo = ScrollGeometry(100000, height, 700)
            assertTrue(geo.extent <= 16000000)
            val last = geo.extent - 700
            assertEquals(100000 * height - 700, geo.logical(last))
            for (top in listOf(0, last / 2, last)) {
                assertEquals(top, geo.physical(geo.logical(top)))
                val first = geo.logical(top) / height
                assertEquals(first * height - geo.logical(top), geo.origin(first, top) - top)
            }
        }
    }

    @Test fun utf8StatusPositionsMatchTheDocument() {
        for (text in listOf("abc\r\n123", "žippěred\n🌲\n", "")) {
            val index = LineIndex(text)
            for (i in 0..text.length) {
                assertEquals(com.dxproline.editor.utils.utf8Length(text, 0, i), index.bytesTo(i))
                val line = index.lineAt(i)
                assertEquals(com.dxproline.editor.utils.position(text, i), line + 1 to i - index.starts[line] + 1)
            }
        }
    }

    @Test fun smallDocumentIsUnchanged() {
        for (text in listOf("", "a\r\n", "a\n\nb", "č\t🌲\r\n\n")) {
            val rows = DisplayRows(LineIndex(text))
            assertFalse(rows.virtual)
            val slice = rows.slice(rows.window(0, 0, 24))
            assertEquals(text, slice.transform().filter(AnnotatedString(text)).text.text)
            for (i in 0..text.length) assertEquals(i, slice.originalToTransformed(i))
        }
    }

    @Test fun longFileHasBoundedLayoutAndStableWindow() {
        for (count in listOf(1000, 5000, 20000, 90000, 100000)) {
            val source = (1..count).joinToString("\r\n") { "řánge $it" }
            val index = LineIndex(source)
            val rows = DisplayRows(index)
            assertEquals(count, rows.size)
            assertEquals(rows.window(0, 600, 24), rows.window(599, 600, 24))
            for (top in listOf(0, 25, 26, count / 2, count - 25)) {
                val range = rows.window(top * 24, 600, 24)
                assertTrue(top in range && top + 24 in range)
                assertTrue(range.count() <= 79)
                val slice = rows.slice(range)
                val part = slice.transform().filter(AnnotatedString(source))
                assertEquals(range.joinToString("\r\n") { "řánge ${it + 1}" }, part.text.text)
                assertEquals(0, slice.originalToTransformed(0))
                assertEquals(part.text.length, slice.originalToTransformed(source.length))
                for (i in 0..part.text.length) {
                    assertEquals(i + slice.start, slice.transformedToOriginal(i))
                    assertEquals(i, slice.originalToTransformed(i + slice.start))
                }
            }
        }
    }

    @Test fun blankLinesAndFinalCrLfRemainSelectable() {
        val text = "\r\n".repeat(99999)
        val rows = DisplayRows(LineIndex(text))
        val slice = rows.slice(rows.window(99999 * 40, 1000, 40))
        assertEquals(text.length, slice.end)
        assertEquals(99999, rows.rowAt(slice.transformedToOriginal(slice.length)))
        assertEquals(text.substring(slice.start), slice.transform().filter(AnnotatedString(text)).text.text)
    }

    @Test fun visualBreaksNeverSplitPairsOrEnterTheDocument() {
        val text = "a🌲bč cd\r\n\r\nzz🌲x\n"
        for (width in 1..8) {
            val rows = DisplayRows(LineIndex(text), width)
            val slice = rows.slice(0 until rows.size)
            val shown = slice.transform().filter(AnnotatedString(text)).text.text
            assertEquals(rows.size, shown.count { it == '\n' } + 1)
            assertEquals(text.replace("\n", ""), shown.replace("\n", ""))
            assertTrue("\r\n\r\n" in shown)
            assertEquals(2, shown.count { it.isHighSurrogate() })
            assertTrue(shown.indices.none { shown[it].isHighSurrogate() && !shown[it + 1].isLowSurrogate() })
            for (i in 0..text.length) assertEquals(i, slice.transformedToOriginal(slice.originalToTransformed(i)))
            for (i in 1..shown.length) assertTrue(slice.transformedToOriginal(i) >= slice.transformedToOriginal(i - 1))
        }
    }

    @Test fun millionCharacterLineUsesOnlyVisibleRows() {
        val text = "word ".repeat(200000)
        val rows = DisplayRows(LineIndex(text), 40)
        assertEquals(25000, rows.size)
        val slice = rows.slice(rows.window(12000 * 24, 600, 24))
        assertTrue(slice.length < 3300)
        assertTrue(480000 in slice.start..slice.end)
        assertEquals(480000, slice.transformedToOriginal(slice.originalToTransformed(480000)))
    }

    @Test fun editingThroughMiddleWindowPreservesSessionAndUndo() {
        val original = "fírst\r\n" + "abc\r\n".repeat(89998) + "close"
        val doc = Document("test", "Text", original)
        val index = LineIndex(original)
        val rows = DisplayRows(index)
        val slice = rows.slice(rows.window(45000 * 24, 600, 24))
        val at = slice.transformedToOriginal(slice.originalToTransformed(index.starts[45005]))
        doc.edit(doc.value.copy(selection = TextRange(at)))
        val changed = original.replaceRange(at, at, "č")
        assertTrue(doc.editFromField(TextFieldValue(changed, TextRange(at + 1))))
        assertEquals(setOf(45005), doc.changes)
        assertEquals(changed, doc.value.text)
        val store = SessionStore(tmp.newFolder())
        store.save(SessionState(listOf(doc.state()), doc.id, emptyList()), 1)
        val restored = Document.restore(store.load()!!.tabs.single())
        assertEquals(doc.state(), restored.state())
        doc.undo()
        assertEquals(original, doc.value.text)
        doc.redo()
        assertEquals(changed, doc.value.text)
    }

    @Test fun selectionAcrossWindowsUsesFullDocument() {
        val source = "0123456789\n".repeat(99000)
        val doc = Document("test", "Text", source)
        val range = TextRange(source.length - 3, 2)
        doc.edit(doc.value.copy(selection = range))
        val rows = DisplayRows(LineIndex(source))
        val slice = rows.slice(rows.window(45000 * 24, 600, 24))
        assertEquals(slice.length, slice.originalToTransformed(range.start))
        assertEquals(0, slice.originalToTransformed(range.end))
        assertTrue(doc.editFromField(TextFieldValue("01x89\n", TextRange(3))))
        assertEquals("01x89\n", doc.value.text)
        doc.undo()
        assertEquals(source, doc.value.text)
        assertEquals(range, doc.value.selection)
    }

    @Test fun homeEndAndWordsUseTheWholeDocument() {
        val text = "ab  cd\r\n\r\n\u017ees\u0165 x"
        val rows = DisplayRows(LineIndex(text))
        assertEquals(listOf(0, 8, 10), (0..2).map(rows::start))
        assertEquals(listOf(6, 8, 16), (0..2).map(rows::end))
        val right = generateSequence(0) { at -> rows.word(at, true).takeIf { it > at } }.toList()
        assertEquals(listOf(0, 2, 6, 8, 10, 14, 16), right)
        val left = generateSequence(text.length) { at -> rows.word(at, false).takeIf { it < at } }.toList()
        assertEquals(listOf(16, 15, 10, 8, 6, 4, 0), left)
        // A visually broken line: every row ends before the next one and never inside an emoji.
        val wide = "\uD83C\uDF32".repeat(50)
        val broken = DisplayRows(LineIndex(wide), 10)
        for (row in 0 until broken.size) {
            assertEquals(row, broken.rowAt(broken.end(row)))
            assertFalse(wide.getOrNull(broken.end(row))?.isLowSurrogate() == true)
        }
        assertEquals(wide.length, broken.end(broken.size - 1))
    }
}
