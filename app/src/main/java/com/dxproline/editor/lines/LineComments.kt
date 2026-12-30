package com.dxproline.editor.lines

import com.dxproline.editor.editor.EditResult
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.udl.UdlLexer

/** The signs of comments from langs.model.xml of Notepad++. A missing one is null. */
data class CommentSyntax(val line: String? = null, val open: String? = null, val close: String? = null) {
    companion object {
        private val all by lazy {
            Languages.read("comments").lineSequence().filter(String::isNotEmpty).associate { row ->
                val (id, line, open, close) = row.split('\t').map { it.ifEmpty { null } }
                id to CommentSyntax(line, open, close)
            }
        }
        fun forLanguage(language: String): CommentSyntax {
            val found = Languages[language]
            (found.lexer as? UdlLexer)?.let { return CommentSyntax(it.lineComment, it.blockComment?.first, it.blockComment?.second) }
            return all[found.id] ?: CommentSyntax()
        }
    }
}

/** For languages like HTML and CSS every line becomes a comment of its own, as in Notepad++. */
private fun LineEdit.wrapped(command: LineCommand, open: String, close: String): EditResult {
    fun marked(row: Row): Boolean {
        val body = text.substring(indent(row), row.end).trimEnd()
        return body.startsWith(open) && body.endsWith(close) && body.length >= open.length + close.length
    }
    val span = range(false)
    val filled = span.filter { indent(rows[it]) < rows[it].end }
    val remove = command == LineCommand.UNCOMMENT || command == LineCommand.TOGGLE_COMMENT && filled.all { marked(rows[it]) }
    val writer = Writer()
    for (i in filled) {
        val row = rows[i]
        val from = indent(row)
        val done = marked(row)
        if (remove && done) {
            var end = row.end
            while (text[end - 1].blank()) end--
            val body = from + open.length
            val tail = end - close.length
            writer.change(from, if (body < tail && text[body] == ' ') body + 1 else body)
            writer.change(if (tail - 1 > body && text[tail - 1] == ' ') tail - 1 else tail, end)
        } else if (!remove && !done) {
            writer.change(from, from, "$open ")
            writer.change(row.end, row.end, " $close")
        }
    }
    return writer.finish()
}

internal fun LineEdit.comment(command: LineCommand, language: String): EditResult {
    val syntax = CommentSyntax.forLanguage(language)
    if (command == LineCommand.BLOCK_COMMENT || command == LineCommand.BLOCK_UNCOMMENT) {
        return block(syntax.open ?: return original, syntax.close ?: return original,
            command == LineCommand.BLOCK_COMMENT)
    }
    val prefix = syntax.line ?: return if (syntax.open == null || syntax.close == null) original else wrapped(command, syntax.open, syntax.close)
    val span = range(false)
    val remove = command == LineCommand.UNCOMMENT || (command == LineCommand.TOGGLE_COMMENT && span.all {
        val row = rows[it]
        val pos = indent(row)
        pos == row.end || text.startsWith(prefix, pos)
    })
    val writer = Writer()
    val marker = "$prefix "
    for (i in span) {
        val row = rows[i]
        val pos = indent(row)
        if (pos == row.end) continue
        val marked = text.startsWith(prefix, pos)
        if (remove && marked) {
            val end = pos + prefix.length
            writer.change(pos, if (text.getOrNull(end) == ' ') end + 1 else end)
        } else if (!remove && (command == LineCommand.COMMENT || !marked)) {
            writer.change(pos, pos, marker)
        }
    }
    return writer.finish()
}

private fun LineEdit.block(open: String, close: String, add: Boolean): EditResult {
    if (first !in rows.indices) return original
    var a = if (selected) low else rows[first].start
    var b = if (selected) high else rows[first].end
    if (add) {
        if (a == b) return original
        val body = text.substring(a, b)
        if (open in body || close in body || (open == "<!--" && ("--" in body || body.endsWith('-'))))
            return original
        val value = text.replaceRange(a, b, open + body + close)
        val delta = open.length + close.length
        return if (selected) result(value, a, b + delta)
            else result(value, low + open.length, low + open.length)
    }

    // Accept a complete wrapped selection, the inner selection, or a caret inside a comment.
    if (!selected || !text.startsWith(open, a) || !text.startsWith(close, b - close.length)) {
        a = text.lastIndexOf(open, low)
        if (a < 0) return original
        val end = text.indexOf(close, a + open.length)
        if (end < 0 || high > end + close.length) return original
        b = end + close.length
    }
    val bodyStart = a + open.length
    val bodyEnd = b - close.length
    if (bodyStart > bodyEnd) return original
    val body = text.substring(bodyStart, bodyEnd)
    if (open in body || close in body) return original
    val writer = Writer()
    writer.change(a, bodyStart)
    writer.change(bodyEnd, b)
    return writer.finish()
}
