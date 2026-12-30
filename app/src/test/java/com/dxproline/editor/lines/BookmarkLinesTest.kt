package com.dxproline.editor.lines

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.storage.SessionStore
import com.dxproline.editor.data.model.SessionState
import com.dxproline.editor.ui.editor.formatDate
import java.util.Date
import org.junit.Assert.*
import org.junit.Test

class BookmarkLinesTest {
    private val text = "one\r\ntwo\r\nthree\r\nfour"
    private fun lines(vararg at: Int) = BookmarkLines(text, at.toSet())

    @Test fun wholeLinesAreTaken() {
        assertEquals("two\r\nfour", lines(1, 3).copy())
        lines(1, 3).remove(true, 12).let {
            assertEquals("one\r\nthree\r\n", it.text)
            assertEquals("the caret stays at its letter", 7, it.caret)
            assertEquals(emptySet<Int>(), it.bookmarks)
        }
        lines(1, 3).remove(false, 0).let {
            assertEquals("two\r\nfour", it.text)
            assertEquals(setOf(0, 1), it.bookmarks)
        }
        lines(0, 3).replace("x\r\ny", 2).let {
            assertEquals("x\r\ny\r\ntwo\r\nthree\r\nx\r\ny", it.text)
            assertEquals(setOf(0, 4), it.bookmarks)
        }
        // The empty line behind the last ending can have a bookmark too.
        assertEquals("a\nb", BookmarkLines("a\n", setOf(1)).replace("b", 0).text)
        assertEquals("", BookmarkLines("a\n", setOf(0, 1)).remove(true, 2).text)
        assertEquals("", BookmarkLines("", setOf(0)).copy())
    }

    @Test fun jumpsGoAround() {
        val marks = setOf(2, 5, 9)
        assertEquals(5, BookmarkLines.next(marks, 2, false))
        assertEquals(2, BookmarkLines.next(marks, 9, false))
        assertEquals(9, BookmarkLines.next(marks, 1, true))
        assertNull(BookmarkLines.next(emptySet(), 1, true))
        val changes = setOf(2, 3, 4, 8)
        assertEquals(8, BookmarkLines.nextBlock(changes, 3, false))
        assertEquals(2, BookmarkLines.nextBlock(changes, 8, false))
        assertEquals(4, BookmarkLines.nextBlock(changes, 8, true))
        assertEquals(8, BookmarkLines.nextBlock(changes, 3, true))
    }

    @Test fun bookmarksFollowTheirLines() {
        val doc = Document("a", "Text", "a\nb\nc\nd")
        doc.bookmarks = setOf(0, 2)
        fun edit(next: String, at: Int) = doc.edit(TextFieldValue(next, TextRange(at)))
        doc.edit(doc.value.copy(selection = TextRange(0)))
        edit("\na\nb\nc\nd", 1)
        assertEquals(setOf(1, 3), doc.bookmarks)
        edit("\na\nb\ncX\nd", 7)
        assertEquals("a changed line keeps it", setOf(1, 3), doc.bookmarks)
        edit("\nb\ncX\nd", 1)
        assertEquals("a removed one does not", setOf(2), doc.bookmarks)
        doc.undo()
        assertEquals(setOf(3), doc.bookmarks)
        doc.undo()
        doc.undo()
        assertEquals("a\nb\nc\nd", doc.value.text)
        assertEquals(setOf(2), doc.bookmarks)
    }

    @Test fun readOnlyDocumentCannotBeChanged() {
        val doc = Document("a", "Text", "abc")
        doc.edit(TextFieldValue("abcd", TextRange(4)))
        doc.locked = true
        doc.edit(TextFieldValue("x"))
        doc.undo()
        doc.convertEncoding(com.dxproline.editor.data.model.FileEncoding.UTF16_LE)
        assertEquals("abcd", doc.value.text)
        assertFalse(doc.canUndo)
        doc.edit(TextFieldValue("abcd", TextRange(1, 2)))
        assertEquals(TextRange(1, 2), doc.value.selection)
        doc.locked = false
        assertTrue(doc.canUndo)
        doc.clearHistory()
        assertFalse(doc.canUndo)
        assertEquals(emptySet<Int>(), doc.changes)
        assertTrue(doc.modified)
    }

    @Test fun lookOfATabSurvivesARestart() {
        val folder = java.nio.file.Files.createTempDirectory("dx").toFile()
        try {
            val doc = Document("a", "Text", "a\nb\nc")
            doc.bookmarks = setOf(1)
            doc.locked = true
            doc.rightToLeft = true
            doc.top = 2
            SessionStore(folder).save(SessionState(listOf(doc.state()), doc.id, emptyList()), 1)
            val again = Document.restore(SessionStore(folder).load()!!.tabs.single())
            assertEquals(doc.state(), again.state())
            assertTrue(again.readOnly)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun longLinesSplitAfterSpaces() {
        fun split(text: String, columns: Int, from: Int = 0, to: Int = text.length) = splitLines(text, from, to, columns, 4, "\r\n").text
        assertEquals("aaa \r\nbbb \r\nccc", split("aaa bbb ccc", 5))
        assertEquals("aaaaa\r\naaaaa\r\na", split("a".repeat(11), 5))
        assertEquals("short", split("short", 5))
        assertEquals("aa \r\nbb \r\ncc\ndd ee ff", split("aa bb cc\ndd ee ff", 4, 0, 3))
        assertEquals("🚀🚀\r\n🚀", split("🚀🚀🚀", 2))
        val result = splitLines("aaa bbb", 1, 1, 4, 4, "\n")
        assertEquals("the whole lines are selected", setOf(0, 8), setOf(result.start, result.end))
    }

    @Test fun datesInTheFormatOfWindows() {
        val date = Date(0)
        assertTrue(formatDate("yyyy-MM-dd HH:mm:ss", date)!!.matches(Regex("19\\d\\d-\\d\\d-\\d\\d \\d\\d:\\d\\d:00")))
        assertNull(formatDate("yyyy bad", date))
        assertNull(formatDate(" ", date))
        assertEquals(formatDate("dddd", date), java.text.SimpleDateFormat("EEEE").format(date))
        assertEquals("day", formatDate("'day'", date))
    }
}
