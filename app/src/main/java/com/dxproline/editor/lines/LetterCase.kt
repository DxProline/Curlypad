package com.dxproline.editor.lines

import com.dxproline.editor.editor.EditResult
import kotlin.random.Random

/** Transform only selected characters, or the current row when the selection is collapsed. */
internal fun LineEdit.convertCase(command: LineCommand): EditResult {
    // Without a selection Notepad++ changes nothing.
    if (!selected) return original
    val start = low
    val end = high
    val output = StringBuilder(end - start)
    var newWord = true
    var newSentence = true
    var i = start
    while (i < end) {
        val cp = text.codePointAt(i)
        val width = Character.charCount(cp)
        val lower = Character.isLowerCase(cp)
        val upper = Character.isUpperCase(cp) || Character.isTitleCase(cp)
        val capitalize: Boolean? = if (!lower && !upper) null else when (command) {
            LineCommand.UPPER -> true
            LineCommand.LOWER -> false
            LineCommand.PROPER -> newWord
            LineCommand.PROPER_BLEND -> if (newWord) true else null
            LineCommand.SENTENCE -> newSentence
            LineCommand.SENTENCE_BLEND -> if (newSentence) true else null
            LineCommand.INVERT -> lower
            LineCommand.RANDOM -> Random.nextBoolean()
            else -> error("Not a case operation")
        }
        when {
            capitalize == null -> output.append(text, i, i + width)
            width == 1 -> output.append(if (capitalize) text[i].uppercase() else text[i].lowercase())
            else -> output.appendCodePoint(if (capitalize) Character.toUpperCase(cp) else Character.toLowerCase(cp))
        }
        if (Character.isLetter(cp)) newSentence = false
        if (cp == '.'.code || cp == '!'.code || cp == '?'.code || cp == 0x2026 ||
            cp == '\n'.code || cp == '\r'.code) newSentence = true
        if (Character.getType(cp) != Character.NON_SPACING_MARK.toInt()) {
            newWord = !Character.isLetterOrDigit(cp)
        }
        i += width
    }
    val value = text.replaceRange(start, end, output)
    return result(value, start, start + output.length)
}
