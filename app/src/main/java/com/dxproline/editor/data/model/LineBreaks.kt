package com.dxproline.editor.data.model

/** What the editor takes. Several copies of the largest text still fit into the memory an app gets. */
object TextLimits {
    const val CHARS = 16 * 1024 * 1024
    const val LINES = 1_000_000
    /** Every text the editor can hold fits into it, or a saved file could not be opened again. */
    const val BYTES = 3 * CHARS
    /** All open tabs together after a start. They take half of the memory at most, the rest is for the work with them. */
    val atStart = maxOf(Runtime.getRuntime().maxMemory() / 4, 2L * CHARS)
    /** Less than [atStart], because an edited file needs its text twice. */
    val toOpen = atStart / 4 * 3
}

/** All offsets refer to the unmodified UTF-16 document, including both halves of CRLF. */
object LineBreaks {
    fun separator(target: LineEnding): String = when (target) {
        LineEnding.CRLF -> "\r\n"
        LineEnding.LF -> "\n"
        LineEnding.CR -> "\r"
        else -> throw IllegalArgumentException("Select CRLF, LF or CR")
    }

    fun endsAt(text: String, i: Int): Boolean =
        text[i] == '\n' || (text[i] == '\r' && text.getOrNull(i + 1) != '\n')

    fun countLines(text: String): Int {
        var lines = 1
        for (i in text.indices) if (endsAt(text, i)) lines++
        return lines
    }

    fun start(text: String, at: Int): Int {
        var i = at
        while (i > 0 && !endsAt(text, i - 1)) i--
        return i
    }

    /** Index of the last character of the next separator, or -1. */
    fun next(text: String, at: Int): Int {
        for (i in at until text.length) if (endsAt(text, i)) return i
        return -1
    }

    fun separatorStart(text: String, last: Int): Int =
        if (last > 0 && text[last] == '\n' && text[last - 1] == '\r') last - 1 else last

    fun separatorAt(text: String, last: Int, fallback: String): String =
        if (last < 0) fallback else text.substring(separatorStart(text, last), last + 1)

    data class Converted(val text: String, val anchor: Int, val caret: Int)

    /** One pass, without allocating a list of lines. A cursor inside CRLF moves after it. */
    fun convert(text: String, target: LineEnding, anchor: Int = 0, caret: Int = anchor): Converted {
        require(anchor in 0..text.length && caret in 0..text.length)
        val separator = separator(target)
        if (next(text, 0) < 0) return Converted(text, anchor, caret)
        val result = StringBuilder(text.length)
        var a = anchor
        var c = caret
        var start = 0
        for (last in text.indices) {
            if (!endsAt(text, last)) continue
            val first = separatorStart(text, last)
            result.append(text, start, first).append(separator)
            val delta = separator.length - (last - first + 1)
            if (anchor > last) a += delta else if (anchor > first) a = result.length
            if (caret > last) c += delta else if (caret > first) c = result.length
            start = last + 1
        }
        val converted = result.append(text, start, text.length).toString()
        return Converted(converted, a, c)
    }

    /** Display only. The original data and selection offsets must remain unchanged. */
    fun forLayout(text: String): String {
        var copy: CharArray? = null
        for (i in text.indices) {
            if (text[i] == '\r' && endsAt(text, i)) {
                if (copy == null) copy = text.toCharArray()
                copy[i] = '\n'
            }
        }
        return copy?.concatToString() ?: text
    }
}
