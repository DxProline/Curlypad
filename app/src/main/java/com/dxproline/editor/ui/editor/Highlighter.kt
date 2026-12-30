package com.dxproline.editor.ui.editor

import com.dxproline.editor.utils.sameObject
import com.dxproline.editor.utils.commonEnd
import com.dxproline.editor.utils.commonStart
import com.dxproline.editor.syntax.Lexer
import com.dxproline.editor.syntax.Token
import com.dxproline.editor.syntax.Tokens

/**
 * Colors of a document. Only the lines on the screen are kept as tokens, the others need just the state they start with.
 * An instance is never changed after it is published, so it can be completed in the background.
 */
internal class Highlighter private constructor(
    val lexer: Lexer, val index: LineIndex, private val states: IntArray, /** Lines with a known state. */ val known: Int,
) {
    constructor(lexer: Lexer, index: LineIndex) : this(lexer, index, IntArray(index.lines), 1)
    val complete get() = known == index.lines

    private fun after(line: Int, state: Int, out: Tokens): Int {
        val start = index.starts[line]
        val end = index.end(line)
        // Such a line is data. Even one look at it with every key would take too long.
        return if (end - start > MAX_LINE) state else lexer.line(index.text, start, end, state, out)
    }

    /** Knows the state of at least [lines] lines. It gives up after [budget] characters, if there is any. */
    fun upTo(lines: Int, budget: Int = Int.MAX_VALUE): Highlighter {
        val target = minOf(lines, index.lines)
        if (known >= target) return this
        if (budget != Int.MAX_VALUE && index.starts[target - 1] - index.starts[known - 1] > budget) return this
        val next = states.copyOf()
        val nothing = Tokens(false)
        for (line in known until target) next[line] = after(line - 1, next[line - 1], nothing)
        return Highlighter(lexer, index, next, target)
    }

    /**
     * The same document after an edit. The states above the edit stay. Below it, they are the same again as soon as
     * one line starts with the state it had before, usually the very next one.
     */
    fun edited(next: LineIndex, budget: Int): Highlighter {
        val old = index.text
        val new = next.text
        if (sameObject(old, new)) return this
        val head = commonStart(old, new)
        val tail = commonEnd(old, new, head)
        val first = next.lineAt(head).coerceAtMost(known - 1).coerceAtMost(index.lineAt(head))
        val fresh = IntArray(next.lines)
        states.copyInto(fresh, 0, 0, first + 1)
        val moved = next.lines - index.lines
        // The first line that starts inside the unchanged end of the text.
        val same = if (tail == 0) next.lines else next.lineAt(new.length - tail) + 1
        val nothing = Tokens(false)
        var line = first
        var left = budget
        while (line + 1 < next.lines) {
            val before = line + 1 - moved
            left -= next.starts[line + 1] - next.starts[line]
            if (left < 0) return Highlighter(lexer, next, fresh, line + 1)
            val start = next.starts[line]
            val end = next.end(line)
            val state = if (end - start > MAX_LINE) fresh[line] else lexer.line(new, start, end, fresh[line], nothing)
            line++
            fresh[line] = state
            if (line >= same && before in 0 until known && states[before] == state) {
                val count = known - before
                states.copyInto(fresh, line, before, known)
                return Highlighter(lexer, next, fresh, line + count)
            }
        }
        return Highlighter(lexer, next, fresh, next.lines)
    }

    /** Tokens of the lines or null when their colors are not known yet. */
    fun tokens(lines: IntRange): List<Token>? {
        if (lines.last >= known) return null
        val out = Tokens()
        for (line in lines) after(line, states[line], out)
        return out.list
    }

    fun state(line: Int) = states[line]

    companion object {
        const val MAX_LINE = 50_000
    }
}
