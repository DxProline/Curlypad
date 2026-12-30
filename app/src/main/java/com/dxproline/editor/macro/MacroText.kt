package com.dxproline.editor.macro

import com.dxproline.editor.editor.EditorController
import com.dxproline.editor.lines.EditContext
import com.dxproline.editor.lines.EditMenu
import com.dxproline.editor.search.EditPlan
import com.dxproline.editor.search.SearchMode
import com.dxproline.editor.search.SearchQuery
import com.dxproline.editor.search.SearchResult
import com.dxproline.editor.search.Selection
import com.dxproline.editor.search.TextSearch

/** Messages of Scintilla that a macro may contain, by their numbers in shortcuts.xml. */
object Sci {
    const val LINE_DOWN = 2300; const val LINE_UP = 2302; const val CHAR_LEFT = 2304; const val CHAR_RIGHT = 2306
    const val WORD_LEFT = 2308; const val WORD_RIGHT = 2310; const val HOME = 2312; const val LINE_END = 2314
    const val DOCUMENT_START = 2316; const val DOCUMENT_END = 2318; const val PAGE_UP = 2320; const val PAGE_DOWN = 2322
    const val DELETE_BACK = 2326; const val TAB = 2327; const val BACK_TAB = 2328; const val NEW_LINE = 2329
    const val VC_HOME = 2331; const val DELETE_WORD_LEFT = 2335; const val DELETE_WORD_RIGHT = 2336
    const val LINE_CUT = 2337; const val LINE_DELETE = 2338; const val LOWER = 2340; const val UPPER = 2341
    const val DELETE_BACK_NOT_LINE = 2344; const val DELETE_LINE_LEFT = 2395; const val DELETE_LINE_RIGHT = 2396
    const val LINE_DUPLICATE = 2404; const val SELECTION_DUPLICATE = 2469
    const val SELECT_ALL = 2013; const val GO_TO_LINE = 2024; const val GO_TO_POSITION = 2025
    const val CUT = 2177; const val COPY = 2178; const val PASTE = 2179; const val CLEAR = 2180
    /** These have a twin with the next number that extends the selection. */
    internal val moves = (LINE_DOWN..PAGE_DOWN step 2).toSet() + VC_HOME
}

/** Flags and buttons of the Find window in a macro. */
object Finding {
    const val WHOLE_WORD = 1; const val MATCH_CASE = 2; const val PURGE = 4; const val IN_SELECTION = 128
    const val WRAP = 256; const val DOWN = 512; const val DOT_NEWLINE = 1024
    const val NEXT = 1; const val REPLACE = 1608; const val REPLACE_ALL = 1609; const val COUNT = 1614; const val MARK_ALL = 1615
    const val FIND_ALL_OPEN = 1636; const val FIND_ALL = 1641
    const val PREVIOUS = 1721; const val FORWARD = 1723

    fun query(step: Step.Search) = SearchQuery(step.needle, SearchMode.entries[step.mode], step.flags and MATCH_CASE != 0,
        step.flags and WHOLE_WORD != 0 && step.mode != 2, step.flags and WRAP != 0, step.flags and DOT_NEWLINE != 0)
}

/** A text would not fit into the editor. */
class MacroTooLarge : Exception()

/**
 * A copy of a document that a macro works on, away from the screen. It does what the keys and the commands of the editor do,
 * so its result can be put into the document as one step of Undo.
 */
class MacroText(text: String, anchor: Int, caret: Int, private val context: EditContext, var clip: String = "",
                private val page: Int = 20, private val maxLength: Int = Int.MAX_VALUE) {
    private val buffer = StringBuilder(text)
    private var known: String? = text
    var anchor = anchor
        private set
    var caret = caret
        private set
    /** True when Cut or Copy have changed [clip]. */
    var clipChanged = false
        private set
    /** Cells from the left where Up and Down want to stay. */
    private var column = -1
    private var emptyMatch = false

    val text: String get() = known ?: buffer.toString().also { known = it }
    val length get() = buffer.length
    val from get() = minOf(anchor, caret)
    val to get() = maxOf(anchor, caret)

    private fun select(anchor: Int, caret: Int) {
        this.anchor = anchor
        this.caret = caret
        emptyMatch = false
    }

    private fun change(from: Int, to: Int, piece: String) {
        if (buffer.length - (to - from) + piece.length > maxLength) throw MacroTooLarge()
        if (from != to || piece.isNotEmpty()) {
            buffer.replace(from, to, piece)
            known = null
        }
        select(from + piece.length, from + piece.length)
    }

    private fun whole(text: String, anchor: Int, caret: Int) {
        if (text.length > maxLength) throw MacroTooLarge()
        if (text != known) {
            buffer.setLength(0)
            buffer.append(text)
            known = text
        }
        select(anchor, caret)
    }

    private fun isEnd(i: Int) = buffer[i] == '\n' || buffer[i] == '\r'
    private fun lineStart(at: Int): Int {
        var i = at
        if (i in 1 until length && buffer[i] == '\n' && buffer[i - 1] == '\r') i--
        while (i > 0 && !isEnd(i - 1)) i--
        return i
    }
    private fun lineEnd(at: Int): Int {
        var i = at
        while (i < length && !isEnd(i)) i++
        return if (i == at && i in 1 until length && buffer[i] == '\n' && buffer[i - 1] == '\r') i - 1 else i
    }
    /** Start of the line after the one with the end [end], or -1. */
    private fun following(end: Int) = if (end >= length) -1 else end + if (buffer[end] == '\r' && end + 1 < length && buffer[end + 1] == '\n') 2 else 1

    private fun before(at: Int): Int = when {
        at <= 0 -> 0
        at > 1 && buffer[at - 1] == '\n' && buffer[at - 2] == '\r' -> at - 2
        at > 1 && buffer[at - 1].isLowSurrogate() && buffer[at - 2].isHighSurrogate() -> at - 2
        else -> at - 1
    }
    private fun after(at: Int): Int = when {
        at >= length -> length
        at + 1 < length && (buffer[at] == '\r' && buffer[at + 1] == '\n' || buffer[at].isHighSurrogate() && buffer[at + 1].isLowSurrogate()) -> at + 2
        else -> at + 1
    }

    private fun kind(i: Int): Int = buffer[i].let { if (it == '\n' || it == '\r') 0 else if (it.isWhitespace()) 1 else if (it.isLetterOrDigit() || it == '_' || it.code > 127) 2 else 3 }
    private fun wordLeft(at: Int): Int {
        var i = at
        while (i > 0 && kind(i - 1) == 1) i--
        if (i == 0) return 0
        val kind = kind(i - 1)
        if (kind == 0) return if (i == at) before(i) else i
        while (i > 0 && kind(i - 1) == kind) i--
        return i
    }
    private fun wordRight(at: Int): Int {
        if (at >= length) return length
        val kind = kind(at)
        if (kind == 0) return after(at)
        var i = at
        while (i < length && kind(i) == kind) i++
        while (i < length && kind(i) == 1) i++
        return i
    }

    private fun cells(from: Int, to: Int): Int {
        var cells = 0
        var i = from
        while (i < to) {
            cells += if (buffer[i] == '\t') context.tabSize - cells % context.tabSize else 1
            i = after(i)
        }
        return cells
    }
    private fun vertical(rows: Int): Int {
        var start = lineStart(caret)
        if (column < 0) column = cells(start, caret)
        val wanted = column
        repeat(kotlin.math.abs(rows)) {
            start = if (rows > 0) following(lineEnd(start)).let { if (it < 0) return@repeat else it } else if (start == 0) return@repeat else lineStart(before(start))
        }
        val end = lineEnd(start)
        var i = start
        while (i < end && cells(start, after(i)) <= wanted) i = after(i)
        return i
    }

    private fun move(message: Int, extend: Boolean) {
        val vertical = message in setOf(Sci.LINE_DOWN, Sci.LINE_UP, Sci.PAGE_DOWN, Sci.PAGE_UP)
        if (!vertical) column = -1
        val selected = anchor != caret && !extend
        val target = when (message) {
            Sci.LINE_DOWN -> vertical(1)
            Sci.LINE_UP -> vertical(-1)
            Sci.PAGE_DOWN -> vertical(page)
            Sci.PAGE_UP -> vertical(-page)
            Sci.CHAR_LEFT -> if (selected) from else before(caret)
            Sci.CHAR_RIGHT -> if (selected) to else after(caret)
            Sci.WORD_LEFT -> wordLeft(caret)
            Sci.WORD_RIGHT -> wordRight(caret)
            Sci.HOME -> lineStart(caret)
            Sci.VC_HOME -> {
                val start = lineStart(caret)
                var i = start
                while (i < length && (buffer[i] == ' ' || buffer[i] == '\t')) i++
                if (caret == i) start else i
            }
            Sci.LINE_END -> lineEnd(caret)
            Sci.DOCUMENT_START -> 0
            else -> length
        }
        select(if (extend) anchor else target, target)
    }

    private fun line(): Pair<Int, Int> = lineStart(from).let { it to lineEnd(to).let { end -> following(end).let { next -> if (next < 0) end else next } } }
    private fun keep(from: Int, to: Int) {
        if (from == to) return
        clip = buffer.substring(from, to)
        clipChanged = true
    }

    /** False for a message this editor does not know. */
    fun send(message: Int, w: Long = 0): Boolean {
        val extend = message - 1 in Sci.moves
        if (extend || message in Sci.moves) {
            move(if (extend) message - 1 else message, extend)
            return true
        }
        column = -1
        fun cut(other: Int) = if (anchor != caret) change(from, to, "") else change(minOf(other, caret), maxOf(other, caret), "")
        when (message) {
            Sci.DELETE_BACK -> cut(before(caret))
            Sci.DELETE_BACK_NOT_LINE -> if (anchor != caret || caret > lineStart(caret)) cut(before(caret))
            Sci.CLEAR -> cut(after(caret))
            Sci.DELETE_WORD_LEFT -> cut(wordLeft(caret))
            Sci.DELETE_WORD_RIGHT -> cut(wordRight(caret))
            Sci.DELETE_LINE_LEFT -> cut(lineStart(caret))
            Sci.DELETE_LINE_RIGHT -> cut(lineEnd(caret))
            Sci.TAB, Sci.BACK_TAB -> if (message == Sci.BACK_TAB || severalLines()) run("Indent/" + (if (message == Sci.TAB) "Increase" else "Decrease") + " Line Indent")
                else change(from, to, indent())
            Sci.NEW_LINE -> change(from, to, context.newline)
            Sci.LINE_CUT, Sci.LINE_DELETE -> line().let { (a, b) -> if (message == Sci.LINE_CUT) keep(a, b); change(a, b, "") }
            Sci.LOWER -> run("Convert Case to/lowercase")
            Sci.UPPER -> run("Convert Case to/UPPERCASE")
            Sci.LINE_DUPLICATE, Sci.SELECTION_DUPLICATE -> duplicate()
            Sci.SELECT_ALL -> select(0, length)
            Sci.GO_TO_LINE -> {
                var start = 0
                var left = w
                while (left > 0) {
                    val next = following(lineEnd(start))
                    if (next < 0) break
                    start = next
                    left--
                }
                select(start, start)
            }
            // Notepad++ counts bytes of UTF-8 here.
            Sci.GO_TO_POSITION -> EditorController.goToOffset(text, w).let { select(it, it) }
            Sci.CUT, Sci.COPY -> {
                val (a, b) = if (anchor == caret) line() else from to to
                keep(a, b)
                if (message == Sci.CUT) change(a, b, "")
            }
            Sci.PASTE -> type(clip)
            else -> return false
        }
        return true
    }

    fun severalLines() = (from until to).any(::isEnd)
    private fun indent() = if (context.tabs) "\t" else " ".repeat(context.tabSize)

    /** The text replaces the selection, also an empty one. */
    fun type(piece: String) {
        column = -1
        change(from, to, piece)
    }

    /** A command of the Edit menu, by its label in [EditMenu]. */
    fun run(label: String) {
        column = -1
        EditMenu.run(label, text, anchor, caret, context).let { whole(it.text, it.start, it.end) }
    }

    fun duplicate() {
        column = -1
        EditorController.duplicate(text, anchor, caret, context.newline).let { whole(it.text, it.start, it.end) }
    }

    /** Null when the search has to be done by the Find window itself, false when its text is not valid. */
    fun search(step: Step.Search): Boolean? {
        column = -1
        val back = when (step.command) {
            Finding.PREVIOUS -> true
            Finding.FORWARD -> false
            else -> step.flags and Finding.DOWN == 0
        }
        val search = TextSearch(Finding.query(step))
        val here = Selection(anchor, caret, emptyMatch)
        fun apply(result: SearchResult<EditPlan>): Boolean {
            val plan = (result as? SearchResult.Ok)?.value ?: return false
            whole(plan.text, plan.selection.anchor, plan.selection.caret)
            emptyMatch = plan.selection.emptyMatch
            return true
        }
        return when (step.command) {
            Finding.NEXT, Finding.PREVIOUS, Finding.FORWARD -> {
                val result = if (back) search.findPrevious(text, here) else search.findNext(text, here)
                val found = (result as? SearchResult.Ok ?: return false).value ?: return true
                select(found.start, found.end)
                emptyMatch = found.start == found.end
                true
            }
            Finding.REPLACE -> apply(search.replace(text, here, step.replacement.orEmpty(), back))
            Finding.REPLACE_ALL -> apply(search.replaceAll(text, step.replacement.orEmpty(), Selection(anchor, caret), back,
                step.flags and Finding.IN_SELECTION != 0 && anchor != caret))
            Finding.COUNT -> true
            else -> null
        }
    }
}

/** Steps that turn [before] with a caret at [from]..[to] into [after] with a caret at [caret]. Typing, a keyboard that corrects a word, pairs and OVR. */
fun typedSteps(before: String, from: Int, to: Int, after: String, caret: Int): List<Step> = buildList {
    fun cells(text: String, from: Int, to: Int): Int {
        var count = 0
        var i = from
        while (i < to) {
            i += if (i + 1 < to && (text[i] == '\r' && text[i + 1] == '\n' || text[i].isHighSurrogate() && text[i + 1].isLowSurrogate())) 2 else 1
            count++
        }
        return count
    }
    fun send(message: Int, times: Int) = repeat(times) { add(Step.Editor(message, 0, 0)) }
    if (before == after) {
        if (caret > to) send(Sci.CHAR_RIGHT, cells(after, to, caret)) else send(Sci.CHAR_LEFT, cells(after, caret, from))
        return@buildList
    }
    var tail = 0
    val most = minOf(before.length - to, after.length)
    while (tail < most && before[before.length - 1 - tail] == after[after.length - 1 - tail]) tail++
    var head = 0
    while (head < minOf(from, after.length - tail) && before[head] == after[head]) head++
    // Never between the halves of one character.
    if (head > 0 && (before[head - 1].isHighSurrogate() || before[head - 1] == '\r' && (before.getOrNull(head) == '\n' || after.getOrNull(head) == '\n'))) head--
    if (tail > 0 && (before[before.length - tail].isLowSurrogate() || before[before.length - tail] == '\n' && before.getOrNull(before.length - tail - 1) == '\r')) tail--
    val end = maxOf(to, before.length - tail)
    val piece = after.substring(head, maxOf(head, after.length - (before.length - end)))
    if (from != to && (head < from || end > to || piece.isEmpty())) send(Sci.CLEAR, 1)
    send(Sci.DELETE_BACK, cells(before, head, from))
    send(Sci.CLEAR, cells(before, to, end))
    if (piece.isNotEmpty()) add(Step.Text(piece))
    val now = head + piece.length
    if (caret < now) send(Sci.CHAR_LEFT, cells(after, caret, now)) else send(Sci.CHAR_RIGHT, cells(after, now, caret))
}

/** Adds a step to a recording. Letters come one by one and a keyboard corrects its words, the macro keeps only what is left of it. */
fun MutableList<Step>.record(step: Step) {
    val last = lastOrNull()
    if (last !is Step.Text) add(step)
    else if (step is Step.Text) this[lastIndex] = Step.Text(last.text + step.text)
    else if (last.text.isEmpty() || step != Step.Editor(Sci.DELETE_BACK, 0, 0)) add(step)
    else {
        val text = last.text
        val cut = if (text.endsWith("\r\n") || text.length > 1 && text[text.length - 1].isLowSurrogate() && text[text.length - 2].isHighSurrogate()) 2 else 1
        // An empty text stays, it may have replaced a selection.
        this[lastIndex] = Step.Text(text.dropLast(cut))
    }
}
