package com.dxproline.editor.syntax

class Token(val start: Int, val end: Int, val style: TokenStyle)

/**
 * Colors one line at a time. All that a line has to know about the lines above it is one number, so a change
 * needs a new look only at the lines below it, and only until the number is the same as before.
 */
interface Lexer {
    /** [end] excludes the line break. Returns the state at the start of the next line. The document starts with 0. */
    fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int
}

/** Pieces of the same look next to each other are joined, also over spaces. Fewer pieces are faster to lay out. */
class Tokens(private val collect: Boolean = true) {
    val list = ArrayList<Token>()
    fun add(style: TokenStyle?, start: Int, end: Int) {
        if (!collect || style == null || end <= start) return
        val last = list.lastOrNull()
        if (last != null && last.style === style && last.end == start) list[list.lastIndex] = Token(last.start, end, style)
        else list += Token(start, end, style)
    }
}

/** Looking for a closing sign must stop at the line boundary even when it is absent.
 * Scanning the remaining document on every line of a long comment is quadratic. */
internal fun String.lineIndexOf(c: Char, start: Int, end: Int): Int {
    for (i in start until end) if (this[i] == c) return i
    return -1
}

internal fun String.lineIndexOf(mark: String, start: Int, end: Int): Int {
    for (i in start..end - mark.length) if (startsWith(mark, i)) return i
    return -1
}

internal fun Char.isWordPart() = isLetterOrDigit() || this == '_'

/** Position after the number that starts at [from]. */
internal fun numberEnd(text: String, from: Int, end: Int): Int {
    var i = from + 1
    val hex = text[from] == '0' && i < end && text[i] in "xX"
    while (i < end) {
        val c = text[i]
        if (c.isLetterOrDigit() || c == '_') i++
        else if (c == '.' && !hex && i + 1 < end && text[i + 1].isDigit()) i++
        else if (c in "+-" && !hex && text[i - 1] in "eE" && i + 1 < end && text[i + 1].isDigit()) i++
        else break
    }
    return i
}

internal fun lexerOf(language: Language): Lexer? = when (language.id) {
    "normal", "nfo", "srec", "ihex", "tehex", "errorlist", "escseq", "txt2tags" -> null
    "html", "xml", "php", "asp", "jsp" -> MarkupLexer(language)
    "css" -> CssLexer(language)
    "json", "json5" -> JsonLexer(language)
    "yaml" -> YamlLexer(language)
    "ini", "props" -> PropertiesLexer(language)
    "registry" -> RegistryLexer(language)
    "diff" -> DiffLexer(language)
    "batch" -> BatchLexer(language)
    "makefile" -> MakefileLexer(language)
    "tex", "latex" -> TexLexer(language)
    else -> CodeLexer(language, syntaxOf(language.id))
}
