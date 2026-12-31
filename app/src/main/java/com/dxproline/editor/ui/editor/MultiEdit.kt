package com.dxproline.editor.ui.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.columns.*
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.storage.Typing

/** Edits at all carets or in a whole column at once. Every one is a single step of Undo. */
private fun Document.engine(tabSize: Int) = ColumnEditor(value.text, tabSize, MAX_CHARS, MAX_LINES)

internal fun Cursor.range() = TextRange(anchor, head)

/** Shows [places] as the selection. One plain caret is the usual state of the editor. */
internal fun Document.select(places: Targets?, tabSize: Int) {
    val next = if (places is Multiple) Multiple(places.cursors.map(value.text::wholeCells)) else places
    val all = when (next) {
        is Multiple -> next.takeIf { it.cursors.size > 1 }
        is Rectangle -> next.takeIf { it.top != it.bottom || it.left != it.right }
        null -> null
    }
    val main = when (next) {
        is Multiple -> next.cursors.first()
        is Rectangle -> engine(tabSize).main(next)
        null -> null
    }
    edit(TextFieldValue(value.text, main?.range() ?: value.selection), all)
}

internal fun Document.selectColumn(from: Int, to: Int, tabSize: Int) {
    val engine = engine(tabSize)
    val (first, left) = engine.place(from)
    val (last, right) = engine.place(to)
    select(Rectangle(first, left, last, right), tabSize)
}

/** All carets, the main one first. */
internal fun Document.cursors(tabSize: Int): List<Cursor> = when (val now = targets) {
    null -> listOf(Cursor(value.selection.start, value.selection.end))
    is Multiple -> now.cursors
    is Rectangle -> engine(tabSize).cursors(now)
}

/**
 * Takes an edit of several places over. A column stays a column, so the next letter goes to the same place also in a row that
 * is shorter. Returns false when the result would be too large.
 */
internal fun Document.multi(tabSize: Int, column: Int? = null, single: Boolean = false, field: TextFieldValue? = null, change: ColumnEditor.() -> BatchEdit): Boolean {
    val before = targets
    val plan = try {
        change(engine(tabSize))
    } catch (_: ColumnLimit) {
        return false
    } catch (_: IllegalArgumentException) {
        // Nothing was changed. A place that does not fit to the text must not end the app.
        return false
    }
    val after = when {
        single -> null
        before is Rectangle && column != null -> before.copy(anchorColumn = column, headColumn = column).takeIf { it.top != it.bottom }
        else -> plan.after.takeIf { it.cursors.size > 1 }
    }
    val caret = plan.primary.head
    val composition = field?.compositionAt(plan.text, caret)
    val previous = value.composition
    val continuing = field != null && previous != null &&
        (field.composition == null || field.composition!!.min == previous.min)
    edit(TextFieldValue(plan.text, TextRange(caret), composition), after, joinComposition = continuing)
    return true
}

internal fun Document.multiType(piece: String, tabSize: Int): Boolean {
    val now = targets ?: return true
    val column = if (now is Rectangle && piece.none { it == '\n' || it == '\r' || it == '\t' }) {
        // An accent that comes after its letter does not occupy a second column.
        val before = value.text.getOrNull(value.selection.min - 1)?.takeIf { now.left > 0 && it !in "\n\r\t" }?.toString().orEmpty()
        now.left + (before + piece).cells() - before.cells()
    } else null
    return multi(tabSize, column) { type(now, piece) }
}

internal fun Document.multiDelete(forward: Boolean, tabSize: Int): Boolean {
    val now = targets ?: return true
    val column = (now as? Rectangle)?.let { if (it.left == it.right && !forward) maxOf(0, it.left - 1) else it.left }
    return multi(tabSize, column) { if (forward) delete(now) else backspace(now) }
}

/** As many lines as there are places go one to each, anything else goes whole to all of them. */
internal fun Document.multiPaste(clip: String, tabSize: Int): Boolean {
    val now = targets ?: return true
    val lines = clip.lineSequence().toList().let { if (it.size > 1 && it.last().isEmpty()) it.dropLast(1) else it }
    return if (lines.size > 1 && lines.size == cursors(tabSize).size) multi(tabSize) { paste(now, lines.joinToString("\n"), defaultNewline) }
    else multiType(withNewlinesOf(clip), tabSize)
}

/** A copied column goes under the caret as a column again. */
internal fun Document.pasteColumn(clip: String, tabSize: Int): Boolean = multi(tabSize, single = true) {
    val (line, column) = place(value.selection.min)
    paste(Rectangle(line, column, line, column), clip, defaultNewline)
}

/** Null when a wide column over many lines would be too large. */
internal fun Document.multiCopy(tabSize: Int): String? = try {
    targets?.let { engine(tabSize).copy(it, defaultNewline) }.orEmpty()
} catch (_: ColumnLimit) {
    null
}

internal fun Document.multiCount(tabSize: Int): Int = cursors(tabSize).sumOf { value.text.codePointCount(it.start, it.end) }

/** Edit > Column Editor. Without a column it goes from the line of the caret to the end of the text. */
internal fun Document.insertColumn(tabSize: Int, piece: (index: Int, count: Int) -> String): Boolean {
    val engine = engine(tabSize)
    val now = targets ?: engine.place(value.selection.end).let { (line, column) -> Rectangle(line, column, engine.lines - 1, column) }
    val count = if (now is Rectangle) now.bottom - now.top + 1 else (now as Multiple).cursors.size
    return multi(tabSize, single = targets == null) { each(now) { piece(it, count) } }
}

/** What the keyboard did at the main caret happens at all of them. */
internal fun Document.multiFromField(next: TextFieldValue, typing: Typing): Boolean {
    val now = targets ?: return true
    val old = value.text
    val new = next.text
    val from = value.selection.min
    val to = value.selection.max
    var tail = 0
    val most = minOf(old.length - minOf(to, old.length), new.length)
    while (tail < most && old[old.length - 1 - tail] == new[new.length - 1 - tail]) tail++
    var head = 0
    while (head < minOf(from, new.length - tail) && old[head] == new[head]) head++
    val left = from - head
    val right = old.length - tail - to
    val piece = new.substring(head, new.length - tail)
    val tabSize = typing.tabSize
    if (left == 0 && right == 0) return when {
        piece == "\n" || piece == "\r\n" -> multiType(defaultNewline, tabSize)
        piece == "\t" -> multiType(typing.indent, tabSize)
        '\n' in piece || '\r' in piece -> multiPaste(piece, tabSize)
        next.composition != null -> {
            // An accent appended to a letter does not occupy a second column.
            val prefix = value.composition?.takeIf { it.max == from }?.let { old.substring(it.min, from) }.orEmpty()
            val column = (now as? Rectangle)?.let { it.left + (prefix + piece).cells() - prefix.cells() }
            multi(tabSize, column, field = next) { type(now, piece) }
        }
        else -> multiType(piece, tabSize)
    }
    if (piece.isEmpty() && from == to) {
        if (right == 0 && old.nextCell(head) == from) return multiDelete(false, tabSize)
        if (left == 0 && old.nextCell(to) == to + right) return multiDelete(true, tabSize)
    }
    // The keyboard corrected or finished a word that was typed at all places.
    val gone = old.substring(head, from)
    // The caret may stand inside the word.
    val ahead = old.substring(to, to + right)
    val places = cursors(tabSize).map {
        if (it.start < left || !old.regionMatches(it.start - left, gone, 0, left)) it
        else Cursor(it.start - left, if (old.startsWith(ahead, it.end)) it.end + right else it.end)
    }
    val column = (now as? Rectangle)?.takeIf { '\t' !in gone && '\n' !in piece }?.let { it.left - gone.cells() + piece.cells() }?.takeIf { it >= 0 }
    return multi(tabSize, column, field = next) { type(Multiple(places), piece) }
}

private fun String.cells(): Int {
    var at = 0
    var count = 0
    while (at < length) {
        at = nextCell(at)
        count++
    }
    return count
}
