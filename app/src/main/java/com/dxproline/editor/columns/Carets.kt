package com.dxproline.editor.columns

import com.dxproline.editor.editor.SearchState

/** Where a key moves every caret. */
enum class Move { LEFT, RIGHT, UP, DOWN, HOME, END }

/** Multi-select All and Multi-select Next of the Edit menu, after MultipleSelectAdd of Scintilla. The first cursor is the latest one. */
class WordPicker(private val text: String, private val matchCase: Boolean, private val wholeWord: Boolean, private val limit: Int = 100_000) {
    private fun fits(at: Int, needle: String) =
        !text.insideCell(at) && !text.insideCell(at + needle.length) && (!wholeWord || SearchState.isWholeWord(text, at, at + needle.length))

    private fun next(needle: String, from: Int, to: Int): Int {
        var at = text.indexOf(needle, from, !matchCase)
        while (at >= 0 && at + needle.length <= to) {
            if (fits(at, needle)) return at
            at = text.indexOf(needle, at + 1, !matchCase)
        }
        return -1
    }

    /** The next place after the latest cursor, from the end of the text again from its start. An empty cursor takes its word first. */
    fun next(cursors: List<Cursor>): List<Cursor>? {
        val main = text.wholeCells(cursors.first())
        if (main.start == main.end) return word(main.head)?.let { listOf(it) + cursors.drop(1) }
        val needle = text.substring(main.start, main.end)
        val at = next(needle, main.end, text.length).takeIf { it >= 0 } ?: next(needle, 0, main.start)
        if (at < 0) return null
        val found = Cursor(at, at + needle.length)
        return listOf(found) + cursors.filter { it.end <= found.start || it.start >= found.end }
    }

    /** Every place. Null without a word at the caret. */
    fun all(cursor: Cursor): List<Cursor>? {
        val main = if (cursor.start == cursor.end) word(cursor.head) ?: return null else text.wholeCells(cursor)
        val needle = text.substring(main.start, main.end)
        val found = arrayListOf(main)
        for ((from, to) in listOf(0 to main.start, main.end to text.length)) {
            var at = next(needle, from, to)
            while (at >= 0) {
                if (found.size == limit) throw ColumnLimit("Too many places")
                found += Cursor(at, at + needle.length)
                at = next(needle, at + needle.length, to)
            }
        }
        return found
    }

    private fun word(at: Int): Cursor? {
        fun part(i: Int) = i in text.indices && (text[i].isLetterOrDigit() || text[i] == '_' || text[i].isSurrogate())
        var start = at
        var end = at
        while (part(start - 1)) start--
        while (part(end)) end++
        return if (start < end) text.wholeCells(Cursor(start, end)) else null
    }
}

/** The numbers of the Column Editor. All are as wide as the widest one. */
class ColumnNumbers(private val initial: Long, private val step: Long, repeat: Long, private val radix: Int, private val upper: Boolean, private val leading: Leading, count: Int) {
    enum class Leading(val label: String) { NONE("None"), ZEROS("Zeros"), SPACES("Spaces") }
    private val repeat = repeat.coerceAtLeast(1)
    private val width = maxOf(digits(initial).length, digits(value(count - 1)).length)

    private fun value(i: Int) = initial + step * (i / repeat)
    private fun digits(value: Long) = value.toString(radix).let { if (upper) it.uppercase() else it }
    fun at(i: Int): String = digits(value(i)).let {
        when (leading) {
            Leading.NONE -> it.padEnd(width)
            Leading.ZEROS -> it.padStart(width, '0')
            Leading.SPACES -> it.padStart(width)
        }
    }
}
