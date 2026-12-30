package com.dxproline.editor.columns

/** One editor cell per base character, with marks, common emoji sequences and flags kept together. */
internal fun String.nextCell(start: Int): Int {
    if (start == length) return length
    val first = codePointAt(start)
    var i = start + Character.charCount(first)
    if (first == 13 && getOrNull(i) == '\n') return i + 1
    if (first == 13 || first == 10 || first == 9) return i
    if (first in 0x1F1E6..0x1F1FF && i < length && codePointAt(i) in 0x1F1E6..0x1F1FF) i += 2
    while (i < length) {
        val cp = codePointAt(i)
        val type = Character.getType(cp)
        i += when {
            cp == 0x200D && i + 1 < length && this[i + 1] !in "\r\n\t" -> 1 + Character.charCount(codePointAt(i + 1))
            cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F ||
                type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt() -> Character.charCount(cp)
            else -> break
        }
    }
    return i
}

/** True when [at] lies inside a character, for example before its accent. Looks only as far back as it has to. */
internal fun String.insideCell(at: Int): Boolean {
    if (at !in 1 until length) return false
    val c = this[at]
    val type = Character.getType(c)
    val joins = c.isSurrogate() || c == '\u200D' || this[at - 1] == '\u200D' || c == '\n' && this[at - 1] == '\r' ||
        type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt()
    if (!joins) return false
    var i = at - 1
    while (i > 0 && !(this[i] < '\u0300' && this[i - 1] != '\u200D' && !(this[i] == '\n' && this[i - 1] == '\r'))) i--
    while (i < at) i = nextCell(i)
    return i != at
}

/** The same place, widened to whole characters. A caret moves behind the character. */
internal fun String.wholeCells(cursor: Cursor): Cursor {
    var start = cursor.start
    var end = cursor.end
    while (insideCell(end)) end++
    if (cursor.start == cursor.end) start = end else while (insideCell(start)) start--
    return if (start == cursor.start && end == cursor.end) cursor else if (cursor.head < cursor.anchor) Cursor(end, start) else Cursor(start, end)
}

/** Walk sorted offsets once, without restarting a Unicode scan for each caret. */
internal class CellWalker(private val text: String) {
    var previous = 0
        private set
    private var at = 0
    fun reach(offset: Int): Int {
        require(offset in 0..text.length)
        while (at < offset) {
            previous = at
            at = text.nextCell(at)
        }
        return at
    }
}

internal class Rows(private val text: String, private val tabSize: Int) {
    private val starts: IntArray
    val size get() = starts.size
    init {
        var values = IntArray(64)
        var count = 1
        for (i in text.indices) {
            if (text[i] == '\n' || (text[i] == '\r' && text.getOrNull(i + 1) != '\n')) {
                if (values.size == count) values = values.copyOf(count * 2)
                values[count++] = i + 1
            }
        }
        starts = values.copyOf(count)
    }

    fun start(line: Int) = starts[line]

    fun lineAt(offset: Int) = starts.binarySearch(offset).let { if (it >= 0) it else -it - 2 }

    fun column(line: Int, offset: Int): Int {
        var pos = starts[line]
        var col = 0
        while (pos < offset) {
            col = nextColumn(pos, col)
            pos = text.nextCell(pos)
        }
        return col
    }

    fun end(line: Int): Int {
        if (line == starts.lastIndex) return text.length
        val last = starts[line + 1] - 1
        return if (text[last] == '\n' && last > starts[line] && text[last - 1] == '\r') last - 1 else last
    }

    private fun nextColumn(i: Int, column: Int) =
        if (text[i] == '\t') column + tabSize - column % tabSize else column + 1

    /** Only split the boundary tabs. Spaces outside the edited rectangle remain visible. */
    fun site(line: Int, left: Int, right: Int, primary: Boolean): Site {
        val end = end(line)
        var pos = starts[line]
        var col = 0
        while (pos < end && col < left) {
            val next = nextColumn(pos, col)
            if (next > left) break
            pos = text.nextCell(pos)
            col = next
        }
        if (pos == end) return Site(end, end, primary, left - col, virtual = left > col)
        val start = pos
        val pad = left - col
        while (pos < end && col < right) {
            col = nextColumn(pos, col)
            pos = text.nextCell(pos)
        }
        return Site(start, pos, primary, pad, maxOf(0, col - right), insideTab = left == right && pad > 0)
    }

    fun copyRow(out: StringBuilder, line: Int, left: Int, right: Int) {
        val end = end(line)
        var pos = starts[line]
        var col = 0
        while (pos < end && col < right) {
            val next = text.nextCell(pos)
            val limit = nextColumn(pos, col)
            if (limit > left) {
                if (text[pos] == '\t') repeat(minOf(right, limit) - maxOf(left, col)) { out.append(' ') }
                else out.append(text, pos, next)
            }
            pos = next
            col = limit
        }
        repeat(maxOf(0, right - maxOf(col, left))) { out.append(' ') }
    }
}
