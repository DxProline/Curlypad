package com.dxproline.editor.lines

import com.dxproline.editor.editor.EditResult
import com.dxproline.editor.lines.LineCommand.*
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class LineOperationsTest {
    private fun same(expected: EditResult, actual: EditResult) = assertEquals(expected, actual)
    private fun edit(op: LineCommand, text: String, a: Int = 0, b: Int = a) =
        LineCommands.apply(op, text, a, b)

    @Test fun emptyFileIsUnchangedByEveryCommand() {
        for (op in LineCommand.entries) same(EditResult("", 0), LineCommands.apply(op, "", 0, 0, "java"))
        for (mode in SortMode.entries) same(EditResult("", 0), LineCommands.sort("", 0, mode = mode))
    }

    @Test fun firstAndLastAreBounded() {
        for (s in listOf("a", "a\nb", "a\r\nb", "a\nb\n")) {
            same(EditResult(s, 0), edit(MOVE_UP, s))
            same(EditResult(s, s.length), edit(MOVE_DOWN, s, s.length))
            same(EditResult(s, s.length, 0), edit(MOVE_UP, s, s.length, 0))
        }
    }

    @Test fun movingLastUnterminatedLinePreservesColumn() {
        for (eol in listOf("\r", "\n", "\r\n")) {
            val text = "a$eol🚀č"
            val up = edit(MOVE_UP, text, text.length)
            same(EditResult("🚀č" + eol + "a", 3), up)
            same(EditResult(text, text.length), edit(MOVE_DOWN, up.text, up.start))
        }
    }

    @Test fun mixedMovePreservesSeparatorSlotsAndSelectionDirection() {
        val s = "a\r\nbb\nc\rddd"
        // End at the start of ddd excludes it. The selected rows move to the end.
        val down = edit(MOVE_DOWN, s, 8, 3)
        same(EditResult("a\r\nddd\nbb\rc", 11, 7), down)
        same(EditResult("bb\r\nc\na\rddd", 0, 6), edit(MOVE_UP, s, 3, 8))
    }

    @Test fun partialSelectionMovesWithTheSameCharacters() {
        val s = "a\nbc\ndef\ng"
        val x = edit(MOVE_UP, s, 7, 3)
        assertEquals("bc\ndef\na\ng", x.text)
        assertEquals("c\nde", x.text.substring(x.end, x.start))
        same(EditResult(s, 7, 3), edit(MOVE_DOWN, x.text, x.start, x.end))
    }

    @Test fun emptyAndWhitespaceVariantsAreDifferent() {
        val s = "\r\n \t\nA\r\n\nB\n"
        assertEquals(" \t\nA\r\nB\n", edit(REMOVE_EMPTY, s).text)
        assertEquals("A\r\nB\n", edit(REMOVE_BLANK, s).text)
        assertEquals("x", edit(REMOVE_BLANK, "x\n  ").text)
        assertEquals("", edit(REMOVE_BLANK, "\t\r\n \n").text)
        assertEquals("\u00A0", edit(REMOVE_BLANK, "\u00A0").text)
    }

    @Test fun removedRowsMapCaretAndSelectionWithoutEatingNextRow() {
        val s = "a\n\n\nb\n"
        same(EditResult("a\n\nb\n", 2, 2), edit(REMOVE_EMPTY, s, 3, 2))
        same(EditResult("a\nb\n", 2), edit(REMOVE_EMPTY, s, 3))
        same(EditResult("a\nb\n", 3), edit(REMOVE_EMPTY, s, 5))
    }

    @Test fun trimTracksCursorAndKeepsNonAsciiSpaces() {
        val s = " \tč  \r\n x\t"
        same(EditResult("č  \r\nx\t", 1), edit(TRIM_START, s, 3))
        same(EditResult(" \tč\r\n x", 3), edit(TRIM_END, s, 4))
        same(EditResult("č\r\nx", 4), edit(TRIM_BOTH, s, s.length))
        assertEquals("a\u00A0", edit(TRIM_BOTH, " a\u00A0 ").text)
    }

    @Test fun trimOnlyTouchesRowsInReversedRange() {
        same(EditResult("a\r\n b ", 3, 0), edit(TRIM_BOTH, " a \r\n b ", 5, 0))
        assertEquals("a\r\r\nb", edit(TRIM_BOTH, "a\r \nb").text)
    }

    @Test fun malformedOffsetsCannotSplitEmojiOrCrLf() {
        for (cmd in LineCommand.entries) for (i in listOf(1, 3)) {
            val s = "🚀\r\nAb"
            same(EditResult(s, i), edit(cmd, s, i))
        }
        assertThrows(IllegalArgumentException::class.java) { edit(UPPER, "a", 2) }
    }

    @Test fun lexicalBothDirectionsAndStableCaseInsensitiveOrder() {
        val s = "b\nA\r\na\n"
        same(EditResult("A\na\r\nb\n", 5), LineCommands.sort(s, 0))
        assertEquals("b\na\r\nA\n", LineCommands.sort(s, 0, descending = true).text)
        assertEquals("b\nA\r\na\n", LineCommands.sort(s, 0, mode = SortMode.IGNORE_CASE, descending = true).text)
    }

    @Test fun sortSelectionExcludesFollowingLineAndKeepsDirection() {
        val s = "H\ncc\r\na\n0"
        same(EditResult("H\na\r\ncc\n0", 8, 2), LineCommands.sort(s, 8, 2))
        same(EditResult("H\na\r\ncc\n0", 2, 7), LineCommands.sort(s, 2, 7))
        same(EditResult(s, 2, 6), LineCommands.sort(s, 2, 6))
    }

    @Test fun integerComparisonHandlesSignsPrefixesAndArbitraryPrecision() {
        val values = listOf("x11", "10", "x9", "2", "-10", "-2", "02", "9".repeat(90), "0")
        val expected = listOf("-10", "-2", "0", "2", "02", "10", "9".repeat(90), "x9", "x11")
        assertEquals(expected, LineCommands.sort(values.joinToString("\n"), 0, mode = SortMode.INTEGER).text.lines())
        assertEquals("10\n2\n02\n-3", LineCommands.sort("2\n-3\n10\n02", 0, mode = SortMode.INTEGER, descending = true).text)
    }

    @Test fun decimalsDotAndCommaDoNotRound() {
        for (mode in listOf(SortMode.DECIMAL_COMMA, SortMode.DECIMAL_DOT)) {
            fun adapt(s: String) = if (mode == SortMode.DECIMAL_COMMA) s.replace('.', ',') else s
            val s = adapt("1.11\n-2.1\n1.2\n1.110\n-2.32\n1.11000000000000000001")
            val expected = adapt("-2.32\n-2.1\n1.11\n1.110\n1.11000000000000000001\n1.2")
            assertEquals(expected, LineCommands.sort(s, 0, mode = mode).text)
        }
    }

    @Test fun identicalRowsMoveTheSelectionEvenWhenTextIsUnchanged() {
        same(EditResult("č\nč", 3), edit(MOVE_DOWN, "č\nč", 1))
        same(EditResult("x\nx\ny", 4, 2), edit(MOVE_DOWN, "x\nx\ny", 2, 0))
    }

    @Test fun roundTripsAcrossEveryMixedBoundaryWithAndWithoutFinalBreak() {
        val bodies = listOf("abcdefgh", "ž🚀", "x", "Š")
        for (one in listOf("\n", "\r\n", "\r")) for (two in listOf("\n", "\r\n", "\r")) {
            for (tail in listOf("", "\n", "\r\n")) {
                val s = bodies[0] + one + bodies[1] + two + bodies[2] + one + bodies[3] + tail
                val at = bodies[0].length + one.length + 1
                val moved = edit(MOVE_DOWN, s, at)
                assertEquals(bodies[0] + one + bodies[2] + two + bodies[1] + one + bodies[3] + tail, moved.text)
                same(EditResult(s, at), edit(MOVE_UP, moved.text, moved.start))
                val last = s.length - tail.length
                same(EditResult(s, last), edit(MOVE_DOWN, s, last))
            }
        }
    }

    @Test fun numericOrderIsStableForSignedZeroAndEqualMagnitudes() {
        val s = "x02\n0\n-0\n+0\nx2\n-20\n20\n-10\n-100"
        assertEquals("-100\n-20\n-10\n0\n-0\n+0\n20\nx02\nx2", LineCommands.sort(s, 0, mode = SortMode.INTEGER).text)
    }
}
