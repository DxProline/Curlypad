package com.dxproline.editor.lines

/** The entries of Search > Bookmark that work with whole lines. [lines] are zero-based, a line includes its ending. */
class BookmarkLines(private val text: String, private val lines: Set<Int>) {
    class Result(val text: String, val caret: Int, val bookmarks: Set<Int>)

    /** Also the empty line behind the last line ending counts, a bookmark can stand there. */
    private val rows = LineEdit(text, 0, 0).rows.let { if (text.isNotEmpty() && it.last().end < it.last().next) it + Row(text.length, text.length, text.length) else it }

    fun copy() = buildString { rows.forEachIndexed { i, row -> if (i in lines) append(text, row.start, row.next) } }

    /** Removes the lines with a bookmark, or all the others. */
    fun remove(marked: Boolean, caret: Int): Result {
        val out = StringBuilder(text.length)
        var at = -1
        var kept = 0
        rows.forEachIndexed { i, row ->
            val stays = (i in lines) != marked
            if (at < 0 && (caret < row.next || i == rows.lastIndex)) at = out.length + if (stays) caret - row.start else 0
            if (stays) {
                // A lone CR and a lone LF that meet would become one line end.
                if (out.lastOrNull() == '\r' && text.getOrNull(row.start) == '\n') out.append('\n')
                out.append(text, row.start, row.next)
                kept++
            }
        }
        return Result(out.toString(), at.coerceIn(0, out.length), if (marked) emptySet() else (0 until kept).toSet())
    }

    /** Puts [piece] in place of every bookmarked line. The line endings stay. */
    fun replace(piece: String, caret: Int): Result {
        val out = StringBuilder(text.length)
        val more = LineEdit(piece, 0, 0).rows.let { it.size - if (it.last().end < it.last().next) 0 else 1 }
        val marks = HashSet<Int>()
        var at = -1
        var line = 0
        rows.forEachIndexed { i, row ->
            val replaced = i in lines
            if (at < 0 && (caret < row.next || i == rows.lastIndex)) at = out.length + if (replaced) 0 else caret - row.start
            if (replaced) {
                marks += line
                out.append(piece).append(text, row.end, row.next)
                line += more
            } else out.append(text, row.start, row.next)
            line++
        }
        return Result(out.toString(), at.coerceIn(0, out.length), marks)
    }

    companion object {
        /** The next bookmark in the direction. After the last one the search starts again from the other end. */
        fun next(lines: Set<Int>, from: Int, back: Boolean): Int? =
            if (back) lines.filter { it < from }.maxOrNull() ?: lines.maxOrNull() else lines.filter { it > from }.minOrNull() ?: lines.minOrNull()

        /** The next block of changed lines, as changedHistoryGoTo in Notepad++. Backwards it is the last line of the block. */
        fun nextBlock(lines: Set<Int>, from: Int, back: Boolean): Int? {
            var edge = from
            while (edge in lines) edge += if (back) -1 else 1
            return if (back) lines.filter { it < edge }.maxOrNull() ?: lines.maxOrNull() else lines.filter { it > edge }.minOrNull() ?: lines.minOrNull()
        }
    }
}

/** Edit > Line Operations > Split Lines. Lines longer than [columns] break after a space, a word longer than that breaks inside. */
fun splitLines(text: String, anchor: Int, caret: Int, columns: Int, tabSize: Int, newline: String): com.dxproline.editor.editor.EditResult {
    val edit = LineEdit(text, anchor, caret)
    val span = edit.range(false)
    if (span.isEmpty() || columns < 1) return edit.original
    val from = edit.rows[span.first].start
    val out = StringBuilder(text.length + text.length / columns * newline.length + 16).append(text, 0, from)
    for (i in span) {
        val row = edit.rows[i]
        var start = row.start
        var column = 0
        var space = -1
        var at = start
        while (at < row.end) {
            val c = text[at]
            val step = if (c.isHighSurrogate() && at + 1 < row.end) 2 else 1
            val width = if (c == '\t') tabSize - column % tabSize else 1
            if (column + width > columns && at > start && !c.isWhitespace()) {
                val cut = if (space > start) space else at
                out.append(text, start, cut).append(newline)
                start = cut
                at = cut
                column = 0
                space = -1
                continue
            }
            column += width
            at += step
            if (c.isWhitespace()) space = at
        }
        out.append(text, start, row.end)
        if (i < span.last) out.append(text, row.end, row.next)
    }
    val to = out.length
    out.append(text, edit.rows[span.last].end, text.length)
    return com.dxproline.editor.editor.EditResult(out.toString(), to, from).let { if (it.text == text) edit.original else it }
}
