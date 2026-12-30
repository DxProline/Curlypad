package com.dxproline.editor.lines

import com.dxproline.editor.editor.EditResult
import kotlin.random.Random

/** What the commands need to know about the document and the settings. */
class EditContext(val language: String = "normal", val newline: String = "\n", val tabSize: Int = 4, val tabs: Boolean = false)

/** The groups of the Edit menu that rewrite lines, by their labels in Notepad++. One command is one step of Undo. */
object EditMenu {
    private fun line(command: LineCommand): (LineEdit, EditContext) -> EditResult =
        { edit, context -> LineCommands.apply(command, edit.text, edit.anchor, edit.caret, context.language) }
    private fun sort(mode: SortMode, descending: Boolean): (LineEdit, EditContext) -> EditResult = { edit, _ ->
        if (edit.emptyEnd) edit.rewrite { all -> all.sortedWith(lineOrder(mode).let { if (descending) it.reversed() else it }) } else edit.sortedRows(mode, descending)
    }

    private val commands: Map<String, (LineEdit, EditContext) -> EditResult> = buildMap {
        put("Indent/Increase Line Indent") { edit, context -> edit.indentRows(context, true) }
        put("Indent/Decrease Line Indent") { edit, context -> edit.indentRows(context, false) }
        listOf("UPPERCASE" to LineCommand.UPPER, "lowercase" to LineCommand.LOWER, "Proper Case" to LineCommand.PROPER,
            "Proper Case (blend)" to LineCommand.PROPER_BLEND, "Sentence case" to LineCommand.SENTENCE,
            "Sentence case (blend)" to LineCommand.SENTENCE_BLEND, "iNVERT cASE" to LineCommand.INVERT, "ranDOm CasE" to LineCommand.RANDOM,
        ).forEach { (label, command) -> put("Convert Case to/$label", line(command)) }
        val lines = "Line Operations/"
        put(lines + "Remove Duplicate Lines") { edit, _ -> edit.rewrite { it.distinct() } }
        put(lines + "Remove Consecutive Duplicate Lines") { edit, _ ->
            edit.rewrite { all -> all.filterIndexed { i, one -> i == 0 || one != all[i - 1] } }
        }
        put(lines + "Join Lines") { edit, _ -> if (edit.selected) edit.join(false, between = true) else edit.original }
        put(lines + "Move Up Current Line", line(LineCommand.MOVE_UP))
        put(lines + "Move Down Current Line", line(LineCommand.MOVE_DOWN))
        put(lines + "Remove Empty Lines", withoutEmptyEnd(line(LineCommand.REMOVE_EMPTY)))
        put(lines + "Remove Empty Lines (Containing Blank characters)", withoutEmptyEnd(line(LineCommand.REMOVE_BLANK)))
        put(lines + "Insert Blank Line Above Current") { edit, context -> edit.blank(context.newline, above = true) }
        put(lines + "Insert Blank Line Below Current") { edit, context -> edit.blank(context.newline, above = false) }
        put(lines + "Reverse Line Order") { edit, _ -> edit.rewrite { it.asReversed() } }
        put(lines + "Randomize Line Order") { edit, _ -> edit.rewrite { it.shuffled(Random) } }
        for ((mode, name) in listOf(SortMode.LEXICAL to "Lexicographically %s", SortMode.IGNORE_CASE to "Lex. %s Ignoring Case",
            SortMode.LOCALE to "In Locale Order %s", SortMode.INTEGER to "As Integers %s", SortMode.DECIMAL_COMMA to "As Decimals (Comma) %s",
            SortMode.DECIMAL_DOT to "As Decimals (Dot) %s", SortMode.LENGTH to "By Length %s")) {
            put(lines + "Sort Lines " + name.replace("%s", "Ascending"), sort(mode, false))
            put(lines + "Sort Lines " + name.replace("%s", "Descending"), sort(mode, true))
        }
        val comments = "Comment/Uncomment/"
        put(comments + "Toggle Single Line Comment", line(LineCommand.TOGGLE_COMMENT))
        put(comments + "Single Line Comment", line(LineCommand.COMMENT))
        put(comments + "Single Line Uncomment", line(LineCommand.UNCOMMENT))
        put(comments + "Block Comment", line(LineCommand.BLOCK_COMMENT))
        put(comments + "Block Uncomment", line(LineCommand.BLOCK_UNCOMMENT))
        val blanks = "Blank Operations/"
        put(blanks + "Trim Trailing Space", line(LineCommand.TRIM_END))
        put(blanks + "Trim Leading Space", line(LineCommand.TRIM_START))
        put(blanks + "Trim Leading and Trailing Space", line(LineCommand.TRIM_BOTH))
        put(blanks + "EOL to Space") { edit, _ -> edit.join(false) }
        put(blanks + "Trim both and EOL to Space") { edit, _ -> edit.join(true) }
        put(blanks + "TAB to Space") { edit, context -> edit.tabsToSpaces(context.tabSize) }
        put(blanks + "Space to TAB (All)") { edit, context -> edit.spacesToTabs(context.tabSize, false) }
        put(blanks + "Space to TAB (Leading)") { edit, context -> edit.spacesToTabs(context.tabSize, true) }
    }

    val labels get() = commands.keys

    /** The unchanged text when there is nothing to do. A caret inside a character or of CR LF is such a case. */
    fun run(label: String, text: String, anchor: Int, caret: Int, context: EditContext): EditResult {
        val command = commands.getValue(label)
        if (text.splitCharacter(anchor) || text.splitCharacter(caret)) return EditResult(text, anchor, caret)
        return command(LineEdit(text, anchor, caret), context)
    }
}

/** A comment needs signs. Without them the command has nothing to add. */
fun canComment(label: String, language: String): Boolean {
    val syntax = CommentSyntax.forLanguage(language)
    return if ("Block" in label) syntax.open != null && syntax.close != null else syntax.line != null || syntax.open != null && syntax.close != null
}

/** Without a selection, Notepad++ also counts the empty line after the last line ending. */
private val LineEdit.emptyEnd get() = !selected && rows.last().let { it.end < it.next }

private fun LineEdit.rewriteAll(change: (List<String>) -> List<String>): EditResult {
    val before = rows.map { text.substring(it.start, it.end) } + ""
    val after = change(before)
    if (after == before) return original
    val out = StringBuilder(text.length)
    val line = minOf(first, after.lastIndex)
    var caretAt = 0
    after.forEachIndexed { i, body ->
        if (i == line) caretAt = out.length + if (first < rows.size) minOf(low - rows[first].start, body.length) else 0
        out.append(body)
        if (i < after.lastIndex) rows[i].let { slot ->
            if (out.lastOrNull() == '\r' && text.getOrNull(slot.end) == '\n') out.append('\r')
            out.append(text, slot.end, slot.next)
        }
    }
    return result(out.toString(), caretAt, caretAt)
}

/** Replaces the contents of the selected lines or of all lines. The line endings stay where they are, the caret on its line. */
private fun LineEdit.rewrite(change: (List<String>) -> List<String>): EditResult {
    if (emptyEnd) return rewriteAll(change)
    val span = range(true)
    if (span.isEmpty()) return original
    val before = span.map { text.substring(rows[it].start, rows[it].end) }
    val after = change(before)
    if (after == before) return original
    val out = StringBuilder(text.length).append(text, 0, rows[span.first].start)
    val from = out.length
    var caretAt = -1
    after.forEachIndexed { i, body ->
        val slot = rows[if (i == after.lastIndex) span.last else span.first + i]
        if (!selected && span.first + i == minOf(first, span.first + after.lastIndex))
            caretAt = out.length + if (first < rows.size) minOf(low - rows[first].start, body.length) else 0
        out.append(body)
        if (out.lastOrNull() == '\r' && text.getOrNull(slot.end) == '\n') out.append('\r')
        out.append(text, slot.end, slot.next)
        if (first >= rows.size) caretAt = out.length
    }
    val to = out.length - if (high <= rows[span.last].end) rows[span.last].let { it.next - it.end } else 0
    out.append(text, rows[span.last].next, text.length)
    return if (selected) result(out.toString(), from, to) else result(out.toString(), caretAt, caretAt)
}

/**
 * Replaces line endings by a space, unless one is already there, as SCI_LINESJOIN. [between] leaves the ending of the
 * last line. Otherwise, it goes too and a selection counts exactly.
 */
private fun LineEdit.join(trim: Boolean, between: Boolean = false): EditResult {
    val span = range(true)
    if (span.isEmpty()) return original
    val stop = if (between) rows[span.last].end else if (selected) high else text.length
    if (!trim && span.none { rows[it].end < rows[it].next && rows[it].next <= stop }) return original
    val writer = Writer()
    var space = false
    for (i in span) {
        val row = rows[i]
        val from = if (trim) indent(row) else row.start
        var to = row.end
        if (trim) while (to > from && text[to - 1].blank()) to--
        writer.change(row.start, from)
        if (to > from) space = text[to - 1] == ' '
        if (row.end < row.next && row.next <= stop) writer.change(to, row.next, if (space) "" else " ") else writer.change(to, row.end)
    }
    return writer.finish()
}

/** Without a selection, Notepad++ takes the empty last line away as well. */
private fun withoutEmptyEnd(remove: (LineEdit, EditContext) -> EditResult): (LineEdit, EditContext) -> EditResult = { edit, context ->
    val done = remove(edit, context)
    val length = done.text.length - when { edit.selected -> 0; done.text.endsWith("\r\n") -> 2; done.text.endsWith('\n') || done.text.endsWith('\r') -> 1; else -> 0 }
    if (length == done.text.length) done else EditResult(done.text.substring(0, length), minOf(done.start, length), minOf(done.end, length))
}

private fun LineEdit.blank(newline: String, above: Boolean): EditResult {
    val at = if (above) first else maxOf(first, last)
    val row = rows.getOrNull(at) ?: Row(text.length, text.length, text.length)
    fun ending(i: Int) = rows.getOrNull(i)?.takeIf { it.end < it.next }?.let { text.substring(it.end, it.next) }
    // The ending of the next line. Another one could join with it, as LF does after CR.
    val kept = if (above) ending(at - 1) ?: ending(at) ?: newline else ending(at) ?: ending(at - 1) ?: newline
    // As in Notepad++ the caret moves to the new line.
    return if (above) EditResult(text.replaceRange(row.start, row.start, kept), row.start)
        else EditResult(text.replaceRange(row.end, row.end, kept), row.end + kept.length)
}

/** Tab and Shift+Tab with several selected lines do the same. */
internal fun LineEdit.indentRows(context: EditContext, more: Boolean): EditResult {
    val writer = Writer()
    for (i in range(false)) {
        val row = rows[i]
        val end = indent(row)
        if (more && end == row.end && selected) continue
        var width = 0
        for (at in row.start until end) width += if (text[at] == '\t') context.tabSize - width % context.tabSize else 1
        val wanted = if (more) width / context.tabSize * context.tabSize + context.tabSize else (width - 1).coerceAtLeast(0) / context.tabSize * context.tabSize
        val next = if (context.tabs) "\t".repeat(wanted / context.tabSize) + " ".repeat(wanted % context.tabSize) else " ".repeat(wanted)
        val old = text.substring(row.start, end)
        if (next == old) continue
        // Only the difference is touched, so a caret in the text stays at its letter.
        val same = old.commonPrefixWith(next).length
        writer.change(row.start + same, end, next.substring(same))
    }
    return writer.finish()
}

private fun LineEdit.tabsToSpaces(size: Int): EditResult {
    val writer = Writer()
    for (i in range(true)) {
        val row = rows[i]
        var column = 0
        for (at in row.start until row.end) {
            val c = text[at]
            if (c == '\t') {
                val width = size - column % size
                writer.change(at, at + 1, " ".repeat(width))
                column += width
            } else if (!c.isLowSurrogate()) column++
        }
    }
    return writer.finish()
}

/** Spaces that reach a stop of tabs become a tab. A single space between words stays. */
private fun LineEdit.spacesToTabs(size: Int, leading: Boolean): EditResult {
    val writer = Writer()
    for (i in range(true)) {
        val row = rows[i]
        val stop = if (leading) indent(row) else row.end
        var column = 0
        var at = row.start
        while (at < stop) {
            val c = text[at]
            if (c != ' ') {
                column += if (c == '\t') size - column % size else if (c.isLowSurrogate()) 0 else 1
                at++
                continue
            }
            val from = at
            var width = 0
            while (at < stop && text[at] == ' ' && (column + width) / size == column / size) { at++; width++ }
            if ((column + width) % size == 0 && (width > 1 || size == 1)) writer.change(from, at, "\t")
            column += width
        }
    }
    return writer.finish()
}
