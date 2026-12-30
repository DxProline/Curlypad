package com.dxproline.editor.lines

import com.dxproline.editor.editor.EditResult

enum class LineCommand {
    MOVE_UP, MOVE_DOWN, REMOVE_EMPTY, REMOVE_BLANK,
    TRIM_START, TRIM_END, TRIM_BOTH,
    UPPER, LOWER, PROPER, PROPER_BLEND, SENTENCE, SENTENCE_BLEND, INVERT, RANDOM,
    COMMENT, UNCOMMENT, TOGGLE_COMMENT, BLOCK_COMMENT, BLOCK_UNCOMMENT
}

/** Pass the actual anchor and caret, not the lower and the upper end of the selection. */
object LineCommands {
    fun apply(
        command: LineCommand, text: String, anchor: Int, caret: Int = anchor, language: String = "Text",
    ): EditResult {
        val edit = snapshot(text, anchor, caret) ?: return EditResult(text, anchor, caret)
        return with(edit) {
            when (command) {
                LineCommand.MOVE_UP, LineCommand.MOVE_DOWN -> move(command == LineCommand.MOVE_UP)
                LineCommand.REMOVE_EMPTY, LineCommand.REMOVE_BLANK -> remove(command == LineCommand.REMOVE_BLANK)
                LineCommand.TRIM_START, LineCommand.TRIM_END, LineCommand.TRIM_BOTH -> trimRows(command)
                LineCommand.COMMENT, LineCommand.UNCOMMENT, LineCommand.TOGGLE_COMMENT,
                LineCommand.BLOCK_COMMENT, LineCommand.BLOCK_UNCOMMENT -> comment(command, language)
                else -> convertCase(command)
            }
        }
    }

    fun sort(
        text: String, anchor: Int, caret: Int = anchor,
        mode: SortMode = SortMode.LEXICAL, descending: Boolean = false,
    ): EditResult {
        val edit = snapshot(text, anchor, caret) ?: return EditResult(text, anchor, caret)
        return edit.sortedRows(mode, descending)
    }

    private fun snapshot(text: String, a: Int, b: Int): LineEdit? {
        require(a in 0..text.length && b in 0..text.length)
        if (text.isEmpty() || text.splitCharacter(a) || text.splitCharacter(b)) return null
        return LineEdit(text, a, b)
    }
}

internal fun Char.blank() = this == ' ' || this == '\t'

internal fun LineEdit.indent(row: Row): Int {
    var i = row.start
    while (i < row.end && text[i].blank()) i++
    return i
}

private fun LineEdit.trimRows(command: LineCommand): EditResult {
    val writer = Writer()
    for (i in range(true)) {
        val r = rows[i]
        val left = if (command == LineCommand.TRIM_END) r.start else indent(r)
        var right = r.end
        if (command != LineCommand.TRIM_START) while (right > left && text[right - 1].blank()) right--
        writer.change(r.start, left)
        writer.change(right, r.end)
    }
    return writer.finish()
}

private fun LineEdit.remove(blanks: Boolean): EditResult {
    val writer = Writer()
    val range = range(true)
    fun removeAt(i: Int) = rows[i].let { it.start == it.end || (blanks && indent(it) == it.end) }
    var i = range.first
    while (i <= range.last) {
        if (!removeAt(i)) {
            i++
            continue
        }
        val firstRemoved = i
        do { i++ } while (i <= range.last && removeAt(i))
        val lastRemoved = rows[i - 1]
        val noFinalBreak = lastRemoved.next == text.length && lastRemoved.end == text.length
        val from = if (noFinalBreak && firstRemoved > 0) rows[firstRemoved - 1].end else rows[firstRemoved].start
        writer.change(from, lastRemoved.next)
    }
    return writer.finish()
}

private fun LineEdit.move(up: Boolean): EditResult {
    if (first >= rows.size || (up && first == 0) || (!up && last == rows.lastIndex)) return original
    val order = IntArray(rows.size) { it }
    if (up) {
        for (i in first..last) order[i - 1] = i
        order[last] = first - 1
    } else {
        for (i in first..last) order[i + 1] = i
        order[first] = last + 1
    }
    return reorder(order, first + if (up) -1 else 1, false)
}

/** Reorder bodies, leaving each separator at its original physical position. */
internal fun LineEdit.reorder(order: IntArray, destination: Int, sort: Boolean): EditResult {
    val out = StringBuilder(text.length)
    val positions = IntArray(order.size + 1)
    val targetLast = destination + last - first
    var cursor = text.length
    for (i in order.indices) {
        positions[i] = out.length
        val src = rows[order[i]]
        val slot = rows[i]
        if (first == order[i]) cursor = out.length + (low - src.start)
        out.append(text, src.start, src.end)
        // Do not collapse two distinct breaks into a CRLF after moving an empty row.
        if (out.lastOrNull() == '\r' && text.getOrNull(slot.end) == '\n') out.append('\r')
        out.append(text, slot.end, slot.next)
    }
    positions[order.size] = out.length
    val value = out.toString()
    if (!selected) return result(value, cursor, cursor, moving = !sort)
    val from = positions[destination] + if (sort) 0 else low - rows[first].start
    val endRow = rows[last]
    val to = when {
        high == endRow.next && endRow.next > endRow.end -> positions[targetLast + 1]
        sort -> positions[targetLast] + rows[order[targetLast]].let { it.end - it.start }
        else -> positions[targetLast] + high - endRow.start
    }
    return result(value, from, to, moving = !sort)
}
