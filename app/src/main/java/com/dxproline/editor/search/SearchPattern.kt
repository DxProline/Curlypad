package com.dxproline.editor.search

import java.util.regex.Matcher
import java.util.regex.Pattern

internal fun interface Visitor {
    /** Return false to stop immediately, e.g. after the first forward hit. */
    fun visit(start: Int, end: Int, matcher: Matcher?): Boolean
}

internal class SearchPattern(private val query: SearchQuery, val guard: SearchGuard) {
    private val regex: Pattern?
    private val literal: String
    private val prefix: IntArray

    init {
        if (query.needle.isEmpty()) fail(SearchProblem.EMPTY_QUERY, "Enter a search term")
        if (query.mode == SearchMode.REGEX) {
            if (query.needle.length > 4096) fail(SearchProblem.TOO_COMPLEX, "Expression exceeds 4096 UTF-16 units")
            var flags = Pattern.MULTILINE
            if (!query.matchCase) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
            if (query.dotMatchesNewline) flags = flags or Pattern.DOTALL
            regex = Pattern.compile(query.needle, flags)
            literal = ""
            prefix = IntArray(0)
        } else {
            regex = null
            val value = if (query.mode == SearchMode.EXTENDED) extended(query.needle) else query.needle
            if (value.length > 4 * 1024 * 1024) fail(SearchProblem.TOO_COMPLEX, "Literal is too long")
            literal = value
            // Knuth-Morris-Pratt: a repeated prefix cannot make a plain search quadratic.
            prefix = IntArray(value.length)
            var k = 0
            for (i in 1 until value.length) {
                guard.tick()
                while (k > 0 && !same(value[i], value[k])) k = prefix[k - 1]
                if (same(value[i], value[k])) k++
                prefix[i] = k
            }
        }
    }

    private fun same(a: Char, b: Char) = a == b || (!query.matchCase && a.equals(b, ignoreCase = true))

    private fun word(cp: Int): Boolean = cp == '_'.code || Character.isLetterOrDigit(cp) ||
        when (Character.getType(cp)) {
            Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(), Character.CONNECTOR_PUNCTUATION.toInt() -> true
            else -> false
        }

    private fun accepts(text: String, start: Int, end: Int): Boolean {
        if (text.insidePair(start) || text.insidePair(end)) return false
        if (start == end && text.insideCrLf(start)) return false
        return !query.wholeWord || ((start == 0 || !word(text.codePointBefore(start))) &&
            (end == text.length || !word(text.codePointAt(end))))
    }

    /** Keep the full input available for lookbehind and anchors, even for a partial range. */
    fun scan(text: String, from: Int = 0, to: Int = text.length, overlap: Boolean = false, visitor: Visitor) {
        guard.check()
        if (regex != null) {
            val m = regex.matcher(guard.input(text))
            var found = m.find(from)
            while (found) {
                guard.tick()
                val a = m.start()
                val b = m.end()
                if (a > to) break
                if (b <= to && accepts(text, a, b) && !visitor.visit(a, b, m)) return
                // find() advances one UTF-16 unit on the JVM after a zero-width match.
                found = if (a == b && text.insidePair(a + 1)) m.find(a + 2) else m.find()
            }
        } else {
            var k = 0
            for (i in from until to) {
                guard.tick()
                while (k > 0 && !same(text[i], literal[k])) k = prefix[k - 1]
                if (same(text[i], literal[k])) k++
                if (k == literal.length) {
                    val start = i + 1 - k
                    val accepted = accepts(text, start, i + 1)
                    if (accepted && !visitor.visit(start, i + 1, null)) return
                    k = if (!accepted || overlap) prefix[k - 1] else 0
                }
            }
        }
    }

    /**
     * The match before [to] that ends last. A regular expression reads forwards, so a later one can start inside another match of a plain pass.
     * With the same end the match of the pass stays. An empty match at [except] does not count.
     */
    fun last(text: String, to: Int, except: Int?): IntRange? {
        var start = -1
        var end = -1
        /** Where an overlapping match may start. */
        var from = -1
        fun counts(a: Int, b: Int) = b <= to && (a != b || a != except)
        if (regex == null) scan(text, 0, to, overlap = true) { a, b, _ -> start = a; end = b; true }
        else {
            guard.check()
            val m = regex.matcher(guard.input(text))
            var found = m.find(0)
            while (found && m.start() <= to) {
                guard.tick()
                val a = m.start()
                val b = m.end()
                if (counts(a, b) && accepts(text, a, b)) { start = a; end = b; from = a + 1 } else if (from < 0) from = a + 1
                found = if (a == b && text.insidePair(a + 1)) m.find(a + 2) else m.find()
            }
            // Every start costs a whole match, so very long matches or a slow expression leave it at the result of the pass.
            var left = MOST_OVERLAPS
            while (from in 0..to && end < to && left > 0 && !guard.isLate) {
                if (text.insidePair(from)) from++
                if (!m.find(from) || m.start() > to) break
                val a = m.start()
                val b = m.end()
                if (b > end && counts(a, b) && accepts(text, a, b)) { start = a; end = b }
                left -= b - a + 1
                from = a + 1
            }
        }
        return if (start < 0) null else start until end
    }

    private companion object {
        /** How many characters may be read again for overlapping matches. */
        const val MOST_OVERLAPS = 2_000_000
    }
}
