package com.dxproline.editor.plugins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What a program has written, in lines that a list can show one by one. */
class Output(private val most: Int = 1_000_000, private val mostLines: Int = 20_000) {
    /** [joined] when it only goes on with a line that was too wide. */
    class Line(val text: String, val error: Boolean, val joined: Boolean = false)

    val lines = mutableStateListOf<Line>()
    /** Something is missing at the end. */
    var cut by mutableStateOf(false)
    private var length = 0
    /** The last line can still grow. */
    private var open = false

    fun clear() {
        lines.clear()
        cut = false
        length = 0
        open = false
    }

    fun add(text: String, error: Boolean) {
        if (cut || text.isEmpty()) return
        val part = (if (length + text.length > most) { cut = true; text.take(most - length) } else text)
            // The end must not be a half of a character, such a text could not be saved.
            .let { if (length + it.length >= most && it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
        length += part.length
        val fresh = ArrayList<Line>()
        var at = 0
        while (at < part.length) {
            val end = part.indexOf('\n', at).let { if (it < 0) part.length else it }
            var piece = part.substring(at, end).removeSuffix("\r")
            // Errors and usual output each have their own color, so also their own lines.
            val last = if (fresh.isEmpty()) lines.lastOrNull() else null
            var joined = false
            if (at == 0 && open && last != null && last.error == error) {
                lines.removeAt(lines.lastIndex)
                piece = last.text + piece
                joined = last.joined
            }
            // A line without an end would stop the drawing of the text.
            pieces(piece).forEachIndexed { i, text -> fresh += Line(text, error, joined || i > 0) }
            open = end == part.length
            at = end + 1
        }
        val room = mostLines - lines.size
        if (fresh.size > room) cut = true
        lines.addAll(fresh.take(maxOf(0, room)))
    }

    /** Never cut inside a character of two parts. */
    private fun pieces(line: String): List<String> = buildList {
        var at = 0
        do {
            var end = minOf(at + WIDEST, line.length)
            if (end < line.length && line[end - 1].isHighSurrogate()) end--
            add(line.substring(at, end))
            at = end
        } while (at < line.length)
    }

    val text get() = buildString { lines.forEachIndexed { i, line -> if (i > 0 && !line.joined) append('\n'); append(line.text) } }

    companion object {
        private const val WIDEST = 2000
        private val places = listOf(Regex("""\bmain\.(?:py|js|ts|lua|rb|asm|c|cpp|cs|vb|go|coffee):(?:line )?(\d+)"""), Regex("""File "main\.py", line (\d+)"""),
            Regex("""/code/main\.php(?::| on line )(\d+)"""), Regex("""^Error on line (\d+):"""),
            Regex("""\bmain\.pl line (\d+)"""), Regex("""^main\.sh: line (\d+):"""), Regex("""^ {4}\(file "main\.tcl" line (\d+)\)"""))

        /** The line of the program that a line of the output is about, counted from 1. */
        fun lineIn(text: String): Int? = places.firstNotNullOfOrNull { it.find(text) }?.groupValues?.get(1)?.toIntOrNull()
    }
}
