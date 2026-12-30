package com.dxproline.editor.editor

import java.text.BreakIterator
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.utils.utf8Length

/** UTF-16 offsets match Android text selections. Each edit is one undo step. */
data class EditResult(val text: String, val start: Int, val end: Int = start)

object EditorController {
    /** Start of a line counted from 1. As in Notepad++, zero is the first line and a number too high the end. */
    fun goToLine(text: String, line: Long): Int {
        var at = 0
        for (i in 1 until line) {
            val next = LineBreaks.next(text, at)
            if (next < 0) return text.length
            at = next + 1
        }
        return at
    }

    /**
     * Character at a byte offset of the UTF-8 file. An offset inside a letter or between CR and LF
     * moves behind it, one beyond the text to its end.
     */
    fun goToOffset(text: String, offset: Long): Int {
        var bytes = 0L
        var at = 0
        while (at < text.length && bytes < offset) {
            val width = if (text[at].isHighSurrogate() && text.getOrNull(at + 1)?.isLowSurrogate() == true) 2 else 1
            bytes += utf8Length(text, at, at + width)
            at += width
        }
        return if (at in 1 until text.length && text[at - 1] == '\r' && text[at] == '\n') at + 1 else at
    }

    const val INDENT = "    "

    /** [keep] is Auto-indent. Without it Enter is only a new line. */
    fun enter(text: String, anchor: Int, caret: Int, default: String = "\n", step: String = INDENT, keep: Boolean = true): EditResult {
        val from = minOf(anchor, caret)
        val to = maxOf(anchor, caret)
        val lineStart = LineBreaks.start(text, from)
        val lf = if (lineStart > 0) lineStart - 1 else LineBreaks.next(text, from)
        val newline = LineBreaks.separatorAt(text, lf, default)
        if (!keep) return EditResult(text.replaceRange(from, to, newline), from + newline.length)
        val prefix = text.substring(lineStart, from)
        val indent = prefix.takeWhile { it == ' ' || it == '\t' }
        val opensBlock = prefix.trimEnd().endsWith('{')
        val nextLine = newline + indent + if (opensBlock) step else ""
        val insert = if (opensBlock && text.getOrNull(to) == '}') {
            nextLine + newline + indent
        } else nextLine
        return EditResult(text.replaceRange(from, to, insert), from + nextLine.length)
    }

    private val pairs = mapOf('(' to ')', '[' to ']', '{' to '}', '"' to '"', '\'' to '\'')

    internal fun isPairCharacter(typed: Char) = typed in pairs || typed in pairs.values

    fun autoPair(text: String, anchor: Int, caret: Int, typed: Char): EditResult {
        if (anchor == caret && typed in pairs.values && text.getOrNull(caret) == typed) {
            return EditResult(text, caret + 1)
        }
        val close = pairs[typed] ?: return symbol(text, anchor, caret, typed.toString())
        val from = minOf(anchor, caret)
        val to = maxOf(anchor, caret)
        val wrapped = "$typed${text.substring(from, to)}$close"
        return EditResult(text.replaceRange(from, to, wrapped), anchor + 1, caret + 1)
    }

    fun symbol(text: String, anchor: Int, caret: Int, token: String, step: String = INDENT): EditResult {
        val from = minOf(anchor, caret)
        val to = maxOf(anchor, caret)
        if (token == "←" || token == "→") {
            val left = token == "←"
            val next = when {
                from != to -> if (left) from else to
                left && caret >= 2 && text.startsWith("\r\n", caret - 2) -> caret - 2
                !left && text.startsWith("\r\n", caret) -> caret + 2
                left && caret > 0 -> text.offsetByCodePoints(caret, -1)
                !left && caret < text.length -> text.offsetByCodePoints(caret, 1)
                else -> caret
            }
            return EditResult(text, next)
        }
        val insert = if (token == "TAB") step else token
        return EditResult(text.replaceRange(from, to, insert), from + insert.length)
    }

    /** Edit > Delete: the selected text, or the character after the caret. CR LF counts as one. */
    fun delete(text: String, from: Int, to: Int): EditResult {
        val end = when {
            from != to -> to
            from == text.length -> from
            text.startsWith("\r\n", from) -> from + 2
            else -> BreakIterator.getCharacterInstance().run { setText(text.substring(from, minOf(text.length, from + 64))); from + next() }
        }
        return EditResult(text.removeRange(from, end), from)
    }

    fun duplicate(text: String, anchor: Int, caret: Int, default: String = "\n"): EditResult {
        if (anchor != caret) {
            val from = minOf(anchor, caret)
            val to = maxOf(anchor, caret)
            val copy = text.substring(from, to)
            return EditResult(text.replaceRange(to, to, copy), anchor + copy.length, caret + copy.length)
        }
        val start = LineBreaks.start(text, caret)
        val lf = LineBreaks.next(text, caret)
        val end = if (lf < 0) text.length else lf + 1
        val copy = if (lf >= 0) text.substring(start, end) else {
            val separator = LineBreaks.separatorAt(text, start - 1, default)
            separator + text.substring(start)
        }
        return EditResult(text.replaceRange(end, end, copy), caret + copy.length)
    }
}
