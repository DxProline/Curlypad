package com.dxproline.editor.columns

import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class ColumnsTest {
    private fun cursors(vararg points: Int) = Multiple(points.map { Cursor(it) })

    @Test fun emptyFileAndVirtualColumn() {
        val editor = ColumnEditor("")
        val targets = Rectangle(0, 3, 0, 3)
        assertEquals("   č🚀", editor.type(targets, "č🚀").text)
        assertEquals("", editor.backspace(targets).text)
        assertEquals("", editor.delete(cursors(0)).text)
        assertEquals("", editor.copy(targets))
        assertEquals("1", editor.numbers(cursors(0)).text)
    }

    @Test fun reversedBoxAcrossMixedSeparatorsPadsShortLinesAndTracksPrimary() {
        val e = ColumnEditor("abcd\r\nx\n\ržesť")
        val box = Rectangle(3, 4, 0, 2)
        assertEquals("cd\r\n  \r\n  \r\nsť", e.copy(box, "\r\n"))
        val typed = e.type(box, "🚀")
        assertEquals("ab🚀\r\nx 🚀\n  🚀\rže🚀", typed.text)
        assertEquals(Cursor(4), typed.primary)
        assertEquals(4, typed.after.cursors.size)
        assertEquals(box, typed.before)
        assertEquals("ab\r\nx\n\rže", e.delete(box).text)
    }

    @Test fun onlyBoundaryTabsAreExpanded() {
        val e = ColumnEditor("a\tb\tc\n\tabc", tabSize = 4)
        val caret = Rectangle(0, 2, 1, 2)
        assertEquals("a X  b\tc\n  X  abc", e.type(caret, "X").text)
        assertEquals("a  b\tc\n   abc", e.delete(caret).text)
        assertEquals("a  b\tc\n   abc", e.backspace(caret).text)
        assertEquals("a\tb\tc\n\tabc", e.type(caret, "").text)
        val box = Rectangle(0, 2, 1, 5)
        assertEquals("  b\n  a", e.copy(box))
        assertEquals("a Q\tc\n  Qbc", e.type(box, "Q").text)
    }

    @Test fun tabStopsRespectCurrentColumnAndCustomWidth() {
        val e = ColumnEditor("abc\tż\tX", 8)
        assertEquals("     ż       X", e.copy(Rectangle(0, 3, 0, 17)))
        assertEquals("abc\tQ\tX", e.type(Rectangle(0, 8, 0, 9), "Q").text)
    }

    @Test fun rectangleCannotDeleteLineBreaksAtEdges() {
        val e = ColumnEditor("aa\r\nb\n")
        assertEquals("aa\r\nb\n", e.backspace(Rectangle(0, 0, 2, 0)).text)
        assertEquals("aa\r\nb\n", e.delete(Rectangle(0, 2, 2, 2)).text)
        assertEquals("a\r\nb\n", e.backspace(Rectangle(0, 2, 2, 2)).text)
        assertEquals("aa!\r\nb !\n  !", e.type(Rectangle(0, 2, 2, 2), "!").text)
    }

    @Test fun copyAndPasteDifferentLengthsAndTrailingEmptyField() {
        val e = ColumnEditor("ab\r\ncd\ref")
        val box = Rectangle(0, 1, 2, 2)
        assertEquals("ač\r\nc🚀\re", e.paste(box, "č\n🚀\r\n").text)
        assertEquals("a!\r\nc!\re!", e.paste(box, "!").text)
        assertThrows(IllegalArgumentException::class.java) { e.paste(box, "1\n2") }
        assertEquals("ab\r\ncd\ref", e.text)
    }

    @Test fun pasteExtendsRectanglePastEofAndPreservesExistingSeparators() {
        val e = ColumnEditor("abc\r\nx")
        val plan = e.paste(Rectangle(0, 1, 0, 1), "ž\r2\n3", "\r\n")
        assertEquals("ažbc\r\nx2\r\n 3", plan.text)
        assertEquals(e.text, plan.source)
        assertEquals("a\rX\nY", ColumnEditor("a\r").paste(Rectangle(1, 0, 1, 0), "X\nY").text)
    }

    @Test fun independentCursorsAreSortedAndPrimaryIsPreserved() {
        val e = ColumnEditor("abcd")
        val all = cursors(4, 0, 2, 0, 4)
        val typed = e.type(all, "ž")
        assertEquals("žabžcdž", typed.text)
        assertEquals(listOf(Cursor(7), Cursor(1), Cursor(4)), typed.after.cursors)
        assertEquals("1ab2cd3", e.paste(all, "1\n2\r\n3").text)
        assertEquals("1ab2cd3", e.numbers(all).text)
        assertEquals("a🚀\r\nBcd", e.paste(Multiple(listOf(Cursor(1, 2))), "🚀\r\nB").text)
    }

    @Test fun overlappingAndAdjacentSelectionsAreNotConfused() {
        val e = ColumnEditor("abcdef")
        val ranges = Multiple(listOf(Cursor(5, 2), Cursor(1, 4), Cursor(3), Cursor(1)))
        assertEquals("bcde", e.copy(ranges))
        assertEquals("aXf", e.type(ranges, "X").text)
        assertEquals("af", e.delete(ranges).text)
        assertEquals("af", e.backspace(ranges).text)
        val adjacent = Multiple(listOf(Cursor(0, 2), Cursor(2, 4)))
        assertEquals("ab\ncd", e.copy(adjacent))
        assertEquals("XXef", e.type(adjacent, "X").text)
        assertEquals(listOf(Cursor(0)), e.delete(adjacent).after.cursors)
    }

    @Test fun rawDeleteHandlesMixedBreaksAtomically() {
        val e = ColumnEditor("a\r\nb\nc\rd")
        assertEquals("abcd", e.backspace(cursors(3, 5, 7)).text)
        assertEquals("abcd", e.delete(cursors(1, 4, 6)).text)
        assertThrows(IllegalArgumentException::class.java) { e.type(cursors(2), "!") }
        assertEquals("ab", ColumnEditor("ab").backspace(cursors(0)).text)
        assertEquals("ab", ColumnEditor("ab").delete(cursors(2)).text)
    }

    @Test fun emojiFlagsComposedLettersAndFamilyStayTogether() {
        for (cluster in listOf("🚀", "🇨🇿", "č", "z\u030C", "👩🏽‍💻", "👩‍👩‍👧‍👦", "❤️")) {
            val e = ColumnEditor("a" + cluster + "b")
            assertEquals(cluster, e.copy(Rectangle(0, 1, 0, 2)))
            assertEquals("ab", e.backspace(cursors(cluster.length + 1)).text)
            assertEquals("ab", e.delete(cursors(1)).text)
            if (cluster.length > 1) assertThrows(IllegalArgumentException::class.java) { e.type(cursors(2), "x") }
        }
    }

    @Test fun seriesCanRepeatAndExceedLongRange() {
        val e = ColumnEditor("x\nx\r\nx\rx")
        val box = Rectangle(3, 0, 0, 1)
        assertEquals("001\n001\r\n-001\r-001", e.numbers(box, NumberSeries(1, -2, 2, 3)).text)
        assertEquals("0E\n0F\r\n10\r11", e.numbers(box, NumberSeries(14, digits = 2, radix = 16)).text)
        assertEquals("9223372036854775808", NumberSeries(Long.MAX_VALUE).at(1))
        assertThrows(IllegalArgumentException::class.java) { NumberSeries(repeat = 0) }
    }

    @Test fun invalidInputAndLargeResultsCannotPartiallyApply() {
        val e = ColumnEditor("a\nb", maxChars = 5, maxLines = 2)
        assertThrows(ColumnLimit::class.java) { e.type(cursors(0, 2), "XX") }
        assertThrows(ColumnLimit::class.java) { e.type(cursors(0), "\n") }
        assertThrows(ColumnLimit::class.java) { e.copy(Rectangle(0, 0, 1, 4)) }
        assertThrows(IllegalArgumentException::class.java) { e.type(cursors(5), "Q") }
        assertThrows(IllegalArgumentException::class.java) { e.type(Rectangle(0, 1, 2, 1), "") }
        assertEquals("a\nb", e.text)
    }

    @Test fun deletingBetweenLoneCrAndLfKeepsBothBoundaries() {
        val e = ColumnEditor("a\rb\nc")
        val plan = e.delete(Rectangle(1, 0, 1, 1))
        assertEquals("a\r\r\nc", plan.text)
        assertEquals(Cursor(2), plan.primary)
        assertEquals("a\rb\r\nc", ColumnEditor(plan.text).type(plan.after, "b").text)
    }

    @Test fun typingAfterMergedEditsKeepsOnlyDistinctCarets() {
        val editor = ColumnEditor("aabbcc")
        val targets = Multiple(listOf(Cursor(5, 6), Cursor(1, 2), Cursor(2, 4), Cursor(5)))
        val deleted = editor.delete(targets)
        assertEquals("ac", deleted.text)
        assertEquals(listOf(Cursor(2), Cursor(1)), deleted.after.cursors)
        assertEquals("a🚀c🚀", ColumnEditor(deleted.text).type(deleted.after, "🚀").text)
    }

    @Test fun numberSeriesRetainsRowsWithUnterminatedShortLastLine() {
        val s = "💡\n\tž\r\nx"
        val edit = ColumnEditor(s).numbers(Rectangle(0, 2, 2, 2), NumberSeries(10, -5))
        assertEquals("💡 10\n  5  ž\r\nx 0", edit.text)
        assertEquals(edit.text.length, edit.primary.head)
    }
}
