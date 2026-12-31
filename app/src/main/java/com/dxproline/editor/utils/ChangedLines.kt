package com.dxproline.editor.utils

import com.dxproline.editor.data.model.LineBreaks
import java.lang.ref.WeakReference

/**
 * Lines [first]..[oldLast] of the old text were replaced by [first]..[newLast] of the new one. All zero-based.
 * A range that ends before [first] is empty: nothing was removed, or nothing was added.
 */
class LineEdit(val first: Int, val oldLast: Int, val newLast: Int, private val lines: () -> Int) {
    /** Moves marks along with their lines and drops those of replaced lines. */
    fun carry(marks: Set<Int>): Set<Int> = if (marks.isEmpty() || oldLast == newLast && (first..oldLast).none { it in marks }) marks else marks.mapNotNullTo(HashSet()) {
        if (it < first) it else if (it > oldLast) it - oldLast + newLast else null
    }

    /** Bookmarks stay on a line that was only changed. They go only with a line that is not there anymore. */
    fun follow(marks: Set<Int>): Set<Int> = if (marks.isEmpty()) marks else marks.mapNotNullTo(HashSet()) {
        if (it < first) it else if (it > oldLast) it - oldLast + newLast else if (newLast < first) null else minOf(it, newLast)
    }

    /** Like [carry], but also marks the new lines. A pure removal marks the line that took the place. */
    fun mark(marks: Set<Int>): Set<Int> =
        // Typing on one line. There may be a million of marks, so they are not copied for nothing.
        if (oldLast == newLast && newLast >= first) (first..newLast).filter { it !in marks }.let { if (it.isEmpty()) marks else marks + it }
        else carry(marks) + if (newLast < first && oldLast < first) emptySet() else if (newLast >= first) (first..newLast).toSet() else setOf(first.coerceAtMost(lines() - 1))
}

/**
 * Finds the lines changed by one edit from [old] to [new]. A line whose text stayed the same is not part of it,
 * so Enter at the end of a line changes only the new line below. [caret] decides which of several equal characters
 * changed: for "a\n\nb" the texts alone cannot tell whether the new empty line came first or second.
 */
fun lineEdit(old: String, new: String, caret: Int): LineEdit {
    val shorter = minOf(old.length, new.length)
    val prefix = commonStart(old, new)
    var suffix = commonEnd(old, new, prefix)
    // Beyond the caret a longer overlap could no longer affect the chosen start.
    if (suffix == shorter - prefix) while (suffix < shorter - caret.coerceIn(0, shorter) &&
        old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix++

    // A pure insertion or removal can start anywhere the two matches overlap.
    val earliest = shorter - suffix
    val start = if (earliest <= prefix) caret.coerceIn(earliest, prefix) else prefix
    val kept = if (earliest <= prefix) shorter - start else suffix

    val line = LinePlace.lineOf(old, new, start)
    // An ordinary character edit cannot add, remove or merge a line. Keep the general
    // path for an insertion inside CRLF and for ambiguous, unchanged texts.
    fun inLine(text: String): Boolean {
        val end = text.length - kept
        if (end - start > 1024) return false
        for (i in start until end) if (text[i] == '\r' || text[i] == '\n') return false
        return true
    }
    if ((old.length != new.length || prefix < shorter) && (start == 0 || old[start - 1] != '\r') &&
        inLine(old) && inLine(new)) return LineEdit(line, line, line) { LineBreaks.countLines(new) }

    val before = touched(old, start, old.length - kept)
    val after = touched(new, start, new.length - kept)
    var top = 0
    while (top < before.size && top < after.size && before[top] == after[top]) top++
    var bottom = 0
    while (bottom < before.size - top && bottom < after.size - top &&
        before[before.size - 1 - bottom] == after[after.size - 1 - bottom]) bottom++

    val first = line + top
    return LineEdit(first, line + before.size - 1 - bottom, line + after.size - 1 - bottom) { LineBreaks.countLines(new) }
}

/** The line of the last edit, so that the next one near it does not count all lines from the beginning. */
private class LinePlace(text: String, val at: Int, val line: Int) {
    private val text = WeakReference(text)

    companion object {
        @Volatile private var last: LinePlace? = null

        /** The line of [at] in [new]. Up to that place both texts are the same. */
        fun lineOf(old: String, new: String, at: Int): Int {
            val known = last?.takeIf { sameObject(it.text.get(), old) && (at == 0 || new[at - 1] != '\r') }
            var line = known?.line ?: 0
            if (known == null) for (i in 0 until at) { if (LineBreaks.endsAt(new, i)) line++ }
            else if (known.at <= at) for (i in known.at until at) { if (LineBreaks.endsAt(old, i)) line++ }
            else for (i in at until known.at) if (LineBreaks.endsAt(old, i)) line--
            last = LinePlace(new, at, line)
            return line
        }
    }
}

/** Whole lines that contain any part of [from]..[to], without their line endings. */
private fun touched(text: String, from: Int, to: Int): List<String> {
    val start = LineBreaks.start(text, from)
    val end = LineBreaks.next(text, to).let { if (it < 0) text.length else LineBreaks.separatorStart(text, it) }
    return text.substring(start, end).lines()
}
