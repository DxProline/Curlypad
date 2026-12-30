package com.dxproline.editor.lines

import com.dxproline.editor.editor.EditResult

internal data class Row(val start: Int, val end: Int, val next: Int)

internal fun String.splitCharacter(i: Int) = i in 1 until length &&
    ((this[i - 1] == '\r' && this[i] == '\n') || (this[i - 1].isHighSurrogate() && this[i].isLowSurrogate()))

/** [at] inside the text and never between the two halves of a character or of a line ending. */
internal fun String.wholeOffset(at: Int) = at.coerceIn(0, length).let { if (splitCharacter(it)) it - 1 else it }

/** Immutable snapshot. A final separator belongs to the preceding row, not to a sortable empty row. */
internal class LineEdit(val text: String, val anchor: Int, val caret: Int) {
    val low = minOf(anchor, caret)
    val high = maxOf(anchor, caret)
    val selected = low != high
    val original = EditResult(text, anchor, caret)
    val rows = ArrayList<Row>()
    val first: Int
    val last: Int

    init {
        var start = 0
        var i = 0
        while (i < text.length) {
            val end = i
            when (text[i++]) {
                '\r' -> if (text.getOrNull(i) == '\n') i++
                '\n' -> Unit
                else -> continue
            }
            rows.add(Row(start, end, i))
            start = i
        }
        if (start < text.length || rows.isEmpty()) rows.add(Row(start, text.length, text.length))
        first = when {
            low < text.length -> rows.indexOfFirst { low < it.next }
            rows.last().end == text.length -> rows.lastIndex
            else -> rows.size
        }
        last = if (!selected) first else rows.indexOfLast { it.start < high }
    }

    fun range(global: Boolean) = if (global && !selected) rows.indices else first..minOf(last, rows.lastIndex)

    fun result(value: String, left: Int, right: Int, moving: Boolean = false): EditResult {
        if (!moving && value == text) return original
        fun safe(at: Int) = if (value.splitCharacter(at)) at + 1 else at
        return if (anchor > caret) EditResult(value, safe(right), safe(left))
            else EditResult(value, safe(left), safe(right))
    }

    /** Apply ordered, disjoint edits. Track both original endpoints without repeated string copies. */
    inner class Writer {
        private val out = StringBuilder(text.length)
        private var copied = 0
        private var left = low
        private var right = high

        fun change(from: Int, to: Int, replacement: String = "") {
            if (from == to && replacement.isEmpty()) return
            out.append(text, copied, from)
            fun map(p: Int, previous: Int): Int = when {
                p < from -> previous
                p == from && selected && (p == high || (p == low && (from == 0 || text[from-1] in "\r\n"))) ->
                    out.length
                p >= to -> previous + replacement.length - (to - from)
                else -> out.length + minOf(p - from, replacement.length)
            }
            left = map(low, left)
            right = map(high, right)
            out.append(replacement)
            // Removing the contents of a row between a lone CR and LF must not merge two breaks.
            if (out.lastOrNull() == '\r' && text.getOrNull(to) == '\n') {
                out.append('\r')
                if (low > to) left++
                if (high > to) right++
            }
            copied = to
        }

        fun finish(): EditResult = result(out.append(text, copied, text.length).toString(), left, right)
    }
}
