package com.dxproline.editor.ui.editor

import com.dxproline.editor.utils.commonStart
import com.dxproline.editor.utils.commonEnd
import com.dxproline.editor.utils.samePart
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.data.model.LineEnding
import com.dxproline.editor.data.model.TextLimits
import com.dxproline.editor.data.storage.Typing
import com.dxproline.editor.editor.EditorController
import com.dxproline.editor.lines.EditContext
import com.dxproline.editor.lines.EditMenu
import java.text.BreakIterator

// Secondary edits can move the main caret. Only keep a composing span that still matches.
internal fun TextFieldValue.compositionAt(target: String, caret: Int): TextRange? = composition?.let {
    val start = it.min + (caret - selection.end)
    if (start >= 0 && target.regionMatches(start, text, it.min, it.length)) TextRange(start, start + it.length) else null
}

/**
 * The keyboard edits a copy of the text inside the text field. When the editor changes the input, for example by adding
 * indentation, that copy learns about it only with the next frame. Whatever the keyboard sends until then is based on
 * the old copy and would undo the change, so only the difference is taken from it.
 */
internal class FieldSync(value: TextFieldValue) {
    /** What the text field currently holds. */
    var seen = value

    fun rebase(next: TextFieldValue, current: TextFieldValue): TextFieldValue {
        val base = seen
        seen = next
        if (base.text == current.text) return next
        if (base.text == next.text) return if (base.composition != null && next.composition == null)
            current.copy(composition = null) else current
        val shorter = minOf(base.text.length, next.text.length)
        val caret = minOf(base.selection.min, next.selection.min)
        var start = 0
        while (start < minOf(shorter, caret) && base.text[start] == next.text[start]) start++
        var kept = 0
        while (kept < shorter - start && base.text[base.text.length - 1 - kept] == next.text[next.text.length - 1 - kept]) kept++
        val removed = base.text.length - kept - start
        val added = next.text.substring(start, next.text.length - kept)
        val to = current.selection.max
        val from = (if (current.selection.collapsed) to - removed else current.selection.min).coerceAtLeast(0)
        val text = current.text.replaceRange(from, to, added)
        val end = from + added.length
        return TextFieldValue(text, TextRange(end), next.compositionAt(text, end))
    }
}

const val MAX_LINES = TextLimits.LINES
const val MAX_CHARS = TextLimits.CHARS

fun fitsEditor(text: String) = text.length <= MAX_CHARS && (text.length < MAX_LINES || LineBreaks.countLines(text) <= MAX_LINES)

/**
 * Takes over a change made by the keyboard, by a paste or by a tap into the text.
 * Returns false when the result would be too large, the document then stays as it was.
 */
internal fun Document.editFromField(next: TextFieldValue, overtype: Boolean = false, typing: Typing = Typing()): Boolean {
    val previous = value
    if (next.text == previous.text) {
        // Only a tap elsewhere ends several carets, not a mere message of the keyboard.
        if (targets != null && next.selection == previous.selection) {
            if (next.composition != previous.composition) edit(next, targets)
            return true
        }
        edit(next.copy(selection = outsideNewline(next.text, previous.selection, next.selection)))
        return true
    }
    if (targets != null) return readOnly || multiFromField(next, typing)
    if (next.text.length > MAX_CHARS && next.text.length > previous.text.length) return false
    if (next.text.length > previous.text.length) {
        // The lines are counted only when some were added.
        val same = commonStart(previous.text, next.text)
        val added = same until next.text.length - commonEnd(previous.text, next.text, same)
        if (added.any { next.text[it] == '\n' || next.text[it] == '\r' } && !fitsEditor(next.text)) return false
    }

    val from = previous.selection.min
    val to = previous.selection.max
    val inserted = next.text.length - previous.text.length + (to - from)
    // What was typed or pasted in place of the selection. Null when the keyboard rewrote something else.
    val piece = if (inserted > 0 && next.selection.collapsed && next.selection.start == from + inserted &&
        commonStart(previous.text, next.text) >= from &&
        next.text.length - from - inserted == previous.text.length - to &&
        // The end is the same as far as the comparison knows, only the rest of it is left.
        samePart(next.text, from + inserted, previous.text, to, maxOf(0, previous.text.length - to - commonEnd(previous.text, next.text, commonStart(previous.text, next.text))))
    ) next.text.substring(from, from + inserted) else null

    if (piece != null && next.composition == null) {
        if (piece == "\n" || piece == "\r\n") {
            apply(EditorController.enter(previous.text, from, to, defaultNewline, typing.indent, typing.autoIndent))
            return true
        }
        val typed = piece.singleOrNull()
        if (typed == '\t' && previous.text.substring(from, to).any { it == '\n' || it == '\r' }) {
            // Tab moves all selected lines instead of replacing them.
            apply(EditMenu.run("Indent/Increase Line Indent", previous.text, previous.selection.start, previous.selection.end,
                EditContext(tabSize = typing.tabSize, tabs = typing.tabs)))
            return true
        }
        if (typed == '\t' && !typing.tabs) {
            apply(EditorController.symbol(previous.text, previous.selection.start, previous.selection.end, "TAB", typing.indent))
            return true
        }
        if (typed != null && typing.autoPair && EditorController.isPairCharacter(typed)) {
            val closes = from == to && typed !in "([{" && previous.text.getOrNull(from) == typed
            val end = if (overtype && from == to && !closes) overwritten(previous.text, from, 1) else to
            val text = previous.text.removeRange(to, maxOf(to, end))
            apply(EditorController.autoPair(text, previous.selection.start, previous.selection.end, typed))
            return true
        }
        if ('\n' in piece || '\r' in piece) {
            val text = withNewlinesOf(piece)
            edit(TextFieldValue(previous.text.replaceRange(from, to, text), TextRange(from + text.length)))
            return true
        }
    }
    val typed = if (overtype) overtyped(previous, next) else withoutHalfNewline(previous, next)
    // The keyboard may finish a letter and send Enter at once. Its line end is not the one of this file.
    val at = typed.selection.end - 1
    if (typed.selection.collapsed && at >= 0 && typed.text[at] == '\n' && typed.text.getOrNull(at - 1) != '\r' &&
        lineEnding.let { it == LineEnding.CRLF || it == LineEnding.CR || it == LineEnding.NONE && defaultNewline != "\n" }) {
        val text = typed.text.removeRange(at, at + 1)
        if (text != previous.text) edit(TextFieldValue(text, TextRange(at)))
        apply(EditorController.enter(text, at, at, defaultNewline, typing.indent, typing.autoIndent))
        return true
    }
    edit(typed)
    return true
}

private fun Document.apply(result: com.dxproline.editor.editor.EditResult) =
    edit(TextFieldValue(result.text, TextRange(result.start, result.end)))

/** Ctrl/Alt + Backspace/Delete when the field's layout represents only part of the text. */
internal fun Document.deleteToBoundary(forward: Boolean, word: Boolean) {
    val text = value.text
    val selection = value.selection
    val at = selection.end
    val other = when {
        !selection.collapsed -> selection.start
        word -> {
            val words = BreakIterator.getWordInstance().apply { setText(text) }
            if (forward) words.following(at) else words.preceding(at)
        }
        forward -> {
            val lf = LineBreaks.next(text, at)
            if (lf < 0) text.length else LineBreaks.separatorStart(text, lf)
        }
        else -> LineBreaks.start(text, at)
    }
    if (other == BreakIterator.DONE || other == at) return
    val boundary = outsideNewline(text, TextRange(at), TextRange(other)).end
    val from = minOf(boundary, at)
    edit(TextFieldValue(text.removeRange(from, maxOf(boundary, at)), TextRange(from)))
}

/** Pasted text takes the line endings of the document. A document with mixed ones gets the text as it is. */
internal fun Document.withNewlinesOf(piece: String): String {
    val target = when (val ending = lineEnding) {
        LineEnding.NONE -> LineEnding.detect(defaultNewline)
        LineEnding.MIXED -> return piece
        else -> ending
    }
    return LineBreaks.convert(piece, target).text
}

/** Whether the keyboard only added a line end at the caret. A longer pasted text or a rewritten word is no Enter. */
internal fun isEnter(before: TextFieldValue, next: TextFieldValue): Boolean {
    val at = before.selection.end
    return before.selection.collapsed && next.composition == null && next.selection == TextRange(at + 1) && next.text.length == before.text.length + 1 &&
        next.text[at] == '\n' && next.text.regionMatches(0, before.text, 0, at) && next.text.regionMatches(at + 1, before.text, at, before.text.length - at)
}

/** Replaces the word before the caret by a suggestion. One step of Undo. */
internal fun Document.complete(word: String, start: Int) {
    val caret = value.selection.end
    // A list that is a moment older than the text would replace something else.
    if (targets != null || !value.selection.collapsed || start > caret || value.text.length - (caret - start) + word.length > MAX_CHARS || !word.startsWith(value.text.substring(start, caret), ignoreCase = true)) return
    edit(TextFieldValue(value.text.replaceRange(start, caret, word), TextRange(start + word.length)))
}

/** A caret between CR and LF would split the line ending with the next letter. */
private fun outsideNewline(text: String, before: TextRange, after: TextRange): TextRange {
    fun fix(at: Int, old: Int) = when {
        at <= 0 || at >= text.length || text[at - 1] != '\r' || text[at] != '\n' -> at
        old == at - 1 -> at + 1
        else -> at - 1
    }
    return TextRange(fix(after.start, before.start), fix(after.end, before.end))
}

/** Removing one half of a Windows newline removes the other one as well. */
private fun withoutHalfNewline(previous: TextFieldValue, next: TextFieldValue): TextFieldValue {
    val at = next.selection.start
    val old = previous.text
    val text = next.text
    if (!next.selection.collapsed || text.length >= old.length) return next
    val end = old.length - (text.length - at)
    // Only a surviving half of CRLF can require a second deletion.
    val drop = when {
        at > 0 && text[at - 1] == '\r' && old[at] == '\n' && text.getOrNull(at) != '\n' -> at - 1
        text.getOrNull(at) == '\n' && old[end - 1] == '\r' && (at == 0 || text[at - 1] != '\r') -> at
        else -> return next
    }
    for (i in 0 until at) if (text[i] != old[i]) return next
    for (i in at until text.length) if (text[i] != old[end + (i - at)]) return next
    return TextFieldValue(text.removeRange(drop, drop + 1), TextRange(drop))
}

/** End of [count] visible characters after [at], but never beyond the end of the line. */
private fun overwritten(text: String, at: Int, count: Int): Int {
    var line = at
    while (line < text.length && text[line] != '\r' && text[line] != '\n') line++
    val characters = BreakIterator.getCharacterInstance().apply { setText(text.substring(at, line)) }
    var end = 0
    repeat(count) { characters.next().let { if (it != BreakIterator.DONE) end = it } }
    return at + end
}

private fun visibleLength(text: String): Int {
    val characters = BreakIterator.getCharacterInstance().apply { setText(text) }
    var count = 0
    while (characters.next() != BreakIterator.DONE) count++
    return count
}

/**
 * OVR: each typed character replaces the following one. As in Notepad++ it stops at the end of the line, a selection
 * is only replaced and pasted text is inserted. A keyboard may send a whole word while it composes it.
 */
private fun overtyped(previous: TextFieldValue, next: TextFieldValue): TextFieldValue {
    val at = next.selection.end
    val tail = next.text.length - at
    if (!previous.selection.collapsed || !next.selection.collapsed || next.text.length <= previous.text.length ||
        !next.text.regionMatches(at, previous.text, previous.text.length - tail, tail)
    ) return withoutHalfNewline(previous, next)
    val oldEnd = previous.text.length - tail
    var start = 0
    while (start < minOf(at, oldEnd) && next.text[start] == previous.text[start]) start++
    val added = visibleLength(next.text.substring(start, at)) - visibleLength(previous.text.substring(start, oldEnd))
    val composed = next.composition != null || previous.composition != null
    if (added < 1 || (added > 1 && !composed)) return next
    return next.copy(annotatedString = next.annotatedString.subSequence(0, at) +
        next.annotatedString.subSequence(overwritten(next.text, at, added), next.text.length))
}

/**
 * An effect starts between the composition and the layout. A field with a new text is then still laid out for the old one,
 * and Compose could look for the caret behind its end. So the focus comes with the next frame.
 */
internal suspend fun FocusRequester.requestWhenDrawn() {
    withFrameNanos { }
    requestFocus()
}
