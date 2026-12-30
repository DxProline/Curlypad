package com.dxproline.editor.ui.editor

import com.dxproline.editor.syntax.TokenStyle

private const val OPEN = "([{"
private const val CLOSE = ")]}"

/** The brace at the caret, first the one before it as in Notepad++. */
internal fun braceAt(text: String, caret: Int): Int? =
    if (caret > 0 && text[caret - 1].let { it in OPEN || it in CLOSE }) caret - 1
    else if (caret < text.length && text[caret].let { it in OPEN || it in CLOSE }) caret else null

/**
 * The partner of the brace at [at], or null. Braces in texts and comments belong only to each other: like
 * Scintilla it counts only braces with the same look. [colors] is null for a text without a language.
 * It goes through the document at most once, so it belongs off the main thread. [limit] ends a search for a mere highlight.
 */
internal fun matchingBrace(index: LineIndex, colors: Highlighter?, at: Int, limit: Int = Int.MAX_VALUE): Int? {
    val text = index.text
    val own = text[at]
    val forward = own in OPEN
    val other = if (forward) CLOSE[OPEN.indexOf(own)] else OPEN[CLOSE.indexOf(own)]
    val home = index.lineAt(at)
    fun looks(line: Int): Array<TokenStyle?>? {
        val tokens = colors?.tokens(line..line) ?: return null
        val start = index.starts[line]
        val looks = arrayOfNulls<TokenStyle>(index.end(line) - start)
        for (token in tokens) looks.fill(token.style, maxOf(0, token.start - start), minOf(looks.size, token.end - start).coerceAtLeast(maxOf(0, token.start - start)))
        return looks
    }
    val look = looks(home)?.get(at - index.starts[home])
    var depth = 0
    var line = home
    while (line in 0 until index.lines) {
        val start = index.starts[line]
        val end = index.end(line)
        if (if (forward) start - at > limit else at - end > limit) return null
        var styles: Array<TokenStyle?>? = null
        var known = false
        var i = if (line == home) at else if (forward) start else end - 1
        while (if (forward) i < end else i >= start) {
            val c = text[i]
            if (c == own || c == other) {
                // Most lines have no brace, their colors are not needed.
                if (!known) { styles = looks(line); known = true }
                if (styles?.get(i - start) === look) {
                    depth += if (c == own) 1 else -1
                    if (depth == 0) return i
                }
            }
            i += if (forward) 1 else -1
        }
        line += if (forward) 1 else -1
    }
    return null
}
