package com.dxproline.editor.utils

import com.dxproline.editor.data.model.LineBreaks

private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '_' || (c.code > 127 && !c.isWhitespace())
private const val WORD_END = " \t\n\r.,;:\"(){}=<>'+!?[]"
private const val SUMMARY_END = " \t\\.,;:!?()+\r\n-*/=][{}&~\"'`|@$%<>^"

/** The part of the word before [caret], or an empty string. */
fun wordBefore(text: String, caret: Int): String {
    var start = caret
    while (start > 0 && isWordChar(text[start - 1])) start--
    return text.substring(start, caret)
}

/** The whole word around [caret], or an empty string. */
fun wordAt(text: String, caret: Int): String {
    var end = caret
    while (end < text.length && isWordChar(text[end])) end++
    return wordBefore(text, caret) + text.substring(caret, end)
}

/** Whether the word before [caret] is also written somewhere else as a whole word. */
fun isWordElsewhere(text: String, caret: Int): Boolean {
    val typed = wordBefore(text, caret)
    if (typed.isEmpty()) return false
    var at = text.indexOf(typed)
    while (at >= 0) {
        val end = at + typed.length
        if (end != caret && (at == 0 || !isWordChar(text[at - 1])) && (end == text.length || !isWordChar(text[end]))) return true
        at = text.indexOf(typed, end)
    }
    return false
}

/**
 * Words of the document that continue the one before the caret, as AutoCompletion::getWordArray in Notepad++:
 * from the first character, matching case, without numbers and without the word being typed.
 */
fun wordSuggestions(whole: String, at: Int, limit: Int = 100): List<String> {
    // In a very long text only the words around are offered, all of them would take seconds with every letter.
    val first = if (whole.length <= NEAR * 2) 0 else maxOf(0, at - NEAR)
    val text = if (whole.length <= NEAR * 2) whole else whole.substring(first, minOf(whole.length, at + NEAR))
    return wordsLike(text, at - first, limit)
}

private const val NEAR = 1024 * 1024

private fun wordsLike(text: String, caret: Int, limit: Int): List<String> {
    val typed = wordBefore(text, caret)
    if (typed.isEmpty() || typed.all(Char::isDigit)) return emptyList()
    var end = caret
    while (end < text.length && isWordChar(text[end])) end++
    val whole = typed + text.substring(caret, end)
    val found = HashSet<String>()
    var i = 0
    while (i < text.length) {
        if (!isWordChar(text[i])) {
            i++
            continue
        }
        var stop = i
        if (text.startsWith(typed, i)) {
            stop = i + typed.length
            while (stop < text.length && text[stop] !in WORD_END) stop++
            if (stop - i in typed.length + 1..255) text.substring(i, stop).let { if (it != whole) found.add(it) }
        }
        while (stop < text.length && isWordChar(text[stop])) stop++
        i = maxOf(stop, i + 1)
    }
    return found.sorted().take(limit)
}

/** Length in the encoding of the file. Notepad++ counts bytes, so Czech letters take two. */
fun utf8Length(text: CharSequence, from: Int = 0, to: Int = text.length): Int {
    var bytes = 0
    var i = from
    while (i < to) {
        val c = text[i]
        bytes += when {
            c.code < 0x80 -> 1
            c.code < 0x800 -> 2
            c.isHighSurrogate() && i + 1 < to && text[i + 1].isLowSurrogate() -> { i++; 4 }
            else -> 3
        }
        i++
    }
    return bytes
}

/** The numbers of View > Summary. */
class Summary(text: String, from: Int, to: Int) {
    val characters = count(text, 0, text.length)
    val words: Int
    val lines = LineBreaks.countLines(text)
    val length = utf8Length(text)
    val selectedCharacters = count(text, from, to)
    val selectedBytes = utf8Length(text, from, to)
    val ranges = if (from == to) 0 else 1

    init {
        var found = 0
        for (i in text.indices) if (text[i] !in SUMMARY_END && (i == 0 || text[i - 1] in SUMMARY_END)) found++
        words = found
    }

    private fun count(text: String, from: Int, to: Int): Int {
        var result = 0
        for (i in from until to) {
            val c = text[i]
            if (c != '\r' && c != '\n' && !(c.isLowSurrogate() && i > from && text[i - 1].isHighSurrogate())) result++
        }
        return result
    }
}

/** Notepad++ separates thousands in the status bar and in the summary. */
fun grouped(number: Int) = String.format(java.util.Locale.US, "%,d", number)
