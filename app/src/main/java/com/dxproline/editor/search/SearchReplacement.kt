package com.dxproline.editor.search

import java.util.regex.Matcher

/** Decode Extended syntax exactly once, in both the needle and the replacement. */
internal fun extended(source: String): String = buildString {
    var i = 0
    while (i < source.length) {
        val c = source[i++]
        if (c != '\\' || i == source.length) {
            append(c)
            continue
        }
        when (val code = source[i++]) {
            'r' -> append('\r')
            'n' -> append('\n')
            't' -> append('\t')
            '0' -> append('\u0000')
            '\\' -> append('\\')
            'b', 'o', 'd', 'x', 'u' -> {
                val digits = when (code) { 'b' -> 8; 'u' -> 4; 'x' -> 2; else -> 3 }
                val base = when (code) { 'b' -> 2; 'o' -> 8; 'd' -> 10; else -> 16 }
                var value = 0
                repeat(digits) {
                    val digit = source.getOrNull(i++)?.digitToIntOrNull(base)
                        ?: fail(SearchProblem.INVALID_ESCAPE, "Invalid extended escape at " + (i - 1))
                    value = value * base + digit
                }
                if (code != 'u' && value > 255) fail(SearchProblem.INVALID_ESCAPE, "Byte out of range")
                append(value.toChar())
            }
            else -> append('\\').append(code)
        }
    }
}

internal class SearchOutput(private val limits: SearchLimits) {
    private val result = StringBuilder()
    val length get() = result.length

    fun append(text: String, from: Int = 0, to: Int = text.length) {
        if (to - from > limits.maxChars - length) fail(SearchProblem.OUTPUT_LIMIT, "Too many characters")
        result.append(text, from, to)
    }

    /** Validate the completed plan before exposing any new text. CRLF counts as one break. */
    fun finish(guard: SearchGuard): String {
        var lines = 1
        var i = 0
        while (i < length) {
            guard.tick()
            val c = result[i++]
            if (c == '\r' || c == '\n') {
                if (c == '\r' && result.getOrNull(i) == '\n') i++
                if (++lines > limits.maxLines) fail(SearchProblem.OUTPUT_LIMIT, "Too many lines")
            } else if (c.isHighSurrogate() && result.getOrNull(i)?.isLowSurrogate() == true) {
                i++
            } else if (c.isSurrogate() || (c < ' ' && c != '\t' && c != '\u000C')) {
                fail(SearchProblem.INVALID_REPLACEMENT, "Result contains a broken character or binary control")
            }
        }
        return result.toString()
    }
}

internal class Replacement(source: String, mode: SearchMode) {
    private sealed interface Piece
    private class Literal(val text: String) : Piece
    private class Group(val key: String) : Piece {
        val number = key.toIntOrNull()
    }

    /** What \U, \L, \E, \u and \l say about the letters behind them. */
    private class Letters(val code: Char) : Piece

    private val pieces = mutableListOf<Piece>()

    init {
        when (mode) {
            SearchMode.NORMAL -> pieces.add(Literal(source))
            SearchMode.EXTENDED -> pieces.add(Literal(extended(source)))
            SearchMode.REGEX -> parse(source)
        }
    }

    private fun invalid(): Nothing = fail(SearchProblem.INVALID_REPLACEMENT, "Invalid escape or capture reference")

    private fun parse(s: String) {
        val literal = StringBuilder()
        fun flush() {
            if (literal.isNotEmpty()) pieces.add(Literal(literal.toString()))
            literal.clear()
        }
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c != '$' && c != '\\') {
                literal.append(c)
                continue
            }
            val next = s.getOrNull(i++) ?: invalid()
            when {
                next in '0'..'9' -> {
                    flush()
                    val first = i - 1
                    while (i < s.length && s[i] in '0'..'9') i++
                    pieces.add(Group(s.substring(first, i)))
                }
                c == '$' && next == '{' -> {
                    flush()
                    val end = s.indexOf('}', i)
                    if (end <= i) invalid()
                    pieces.add(Group(s.substring(i, end)))
                    i = end + 1
                }
                c == '$' && next == '+' && s.getOrNull(i) == '{' -> {
                    flush()
                    val end = s.indexOf('}', i)
                    if (end <= i + 1) invalid()
                    pieces.add(Group(s.substring(i + 1, end)))
                    i = end + 1
                }
                c == '$' && next == '&' -> { flush(); pieces.add(Group("0")) }
                next == '$' -> literal.append('$')
                c == '$' -> invalid()
                next == '\\' -> literal.append('\\')
                next == 'n' -> literal.append('\n')
                next == 'r' -> literal.append('\r')
                next == 't' -> literal.append('\t')
                next == 'f' -> literal.append('\u000C')
                next in "ULEul" -> { flush(); pieces.add(Letters(next)) }
                next == 'x' -> {
                    val long = s.getOrNull(i) == '{'
                    val from = if (long) i + 1 else i
                    val to = if (long) s.indexOf('}', i) else i + 2
                    val digits = if (to in from + 1..s.length) s.substring(from, to) else invalid()
                    if (digits.length > 6 || digits.any { it.digitToIntOrNull(16) == null }) invalid()
                    val code = digits.toInt(16)
                    if (code > Character.MAX_CODE_POINT) invalid()
                    literal.appendCodePoint(code)
                    i = if (long) to + 1 else to
                }
                // An escaped sign stands for itself.
                next < '\u0080' && !next.isLetterOrDigit() && next >= ' ' -> literal.append(next)
                else -> invalid()
            }
        }
        flush()
    }

    /** Copy captures by range, without creating a substring for every match. */
    fun appendTo(out: SearchOutput, text: String, match: Matcher?, guard: SearchGuard) {
        // The case of all letters from here on and of the next one alone.
        var rest: Char? = null
        var next: Char? = null
        fun put(source: String, from: Int, to: Int) {
            if (from == to || rest == null && next == null) return out.append(source, from, to)
            val first = if (next == null) from else from + Character.charCount(source.codePointAt(from))
            fun change(part: String, code: Char?) = when (code) { 'U', 'u' -> part.uppercase(); 'L', 'l' -> part.lowercase(); else -> part }
            out.append(change(source.substring(from, first), next))
            out.append(change(source.substring(first, to), rest))
            next = null
        }
        for (piece in pieces) {
            guard.tick()
            when (piece) {
                is Literal -> put(piece.text, 0, piece.text.length)
                is Letters -> when (piece.code) {
                    'E' -> { rest = null; next = null }
                    'U', 'L' -> rest = piece.code
                    else -> next = piece.code
                }
                is Group -> {
                    val m = match ?: invalid()
                    try {
                        val index = piece.number
                        if (index != null && index !in 0..m.groupCount()) invalid()
                        val start = if (index == null) m.start(piece.key) else m.start(index)
                        if (start >= 0) {
                            val end = if (index == null) m.end(piece.key) else m.end(index)
                            put(text, start, end)
                        }
                    } catch (_: IllegalArgumentException) {
                        invalid()
                    } catch (_: IndexOutOfBoundsException) {
                        invalid()
                    }
                }
            }
        }
    }
}
