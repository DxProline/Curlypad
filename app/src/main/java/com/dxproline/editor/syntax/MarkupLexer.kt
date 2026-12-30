package com.dxproline.editor.syntax

/** HTML and XML with the code inside them. As in Notepad++, the content of a style element is plain text. */
internal class MarkupLexer(language: Language) : Lexer {
    private val xml = language.id == "xml"
    private val look = if (xml) language else Languages["html"]
    private val default = look.style("DEFAULT")
    private val tag = look.style("TAG")
    private val tagEnd = look.style("TAG END")
    private val unknownTag = look.style("TAG UNKNOWN")
    private val attribute = look.style("ATTRIBUTE")
    private val unknownAttribute = look.style("ATTRIBUTE UNKNOWN")
    private val value = look.style("VALUE")
    private val number = look.style("NUMBER")
    private val double = look.style("DOUBLE STRING")
    private val single = look.style("SINGLE STRING")
    private val comment = look.style("COMMENT")
    private val entity = look.style("ENTITY")
    private val cdata = look.style("CDATA")
    private val sgml = look.style("SGML DEFAULT")
    private val sgmlCommand = look.style("SGML COMMAND")
    private val sgmlText = look.style("SGML DOUBLESTRING")
    private val xmlStart = look.style("XML START") ?: tag
    private val xmlEnd = look.style("XML END") ?: tag
    private val known = if (xml) emptySet() else look.list("instre1")
    private val php = Languages["php"]
    private val phpMark = php.style("QUESTION MARK")
    private val asp = Languages["asp"]
    private val aspMark = asp.style("ASP SYMBOL")
    private val script by lazy { CodeLexer(Languages["javascript"], syntaxOf("javascript")) }
    private val phpCode by lazy { CodeLexer(php, syntaxOf("php")) }
    private val aspCode by lazy { if (language.id == "jsp") script else CodeLexer(asp, syntaxOf("asp")) }

    // Bits 0-3 are the place, 4-7 the place to return to from <? ?> and <% %>, 8-9 the element whose tag is open,
    // the rest is the state of the code inside.
    private companion object {
        const val TEXT = 0
        const val TAG = 1
        const val DOUBLE = 2
        const val SINGLE = 3
        const val COMMENT = 4
        const val SGML = 5
        const val CDATA = 6
        const val SCRIPT = 7
        const val STYLE = 8
        const val PHP = 9
        const val ASP = 10
        const val CODE = 10
    }

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        var mode = state and 15
        var back = state shr 4 and 15
        var element = state shr 8 and 3
        var inner = state ushr CODE
        var i = start
        fun at(s: String, from: Int = i) = from + s.length <= end && text.regionMatches(from, s, 0, s.length, ignoreCase = true)
        fun find(s: String, from: Int = i): Int {
            var p = from
            while (p + s.length <= end) if (at(s, p)) return p else p++
            return -1
        }
        /** Code may start anywhere, also inside a value. */
        fun code(): Boolean {
            if (xml || text[i] != '<' || i + 1 >= end) return false
            if (text[i + 1] == '?' && !at("<?xml")) {
                val length = if (at("<?php")) 5 else if (at("<?=")) 3 else 2
                out.add(phpMark, i, i + length)
                i += length
                back = mode
                mode = PHP
            } else if (text[i + 1] == '%') {
                val length = if (i + 2 < end && text[i + 2] in "=@!") 3 else 2
                out.add(aspMark, i, i + length)
                i += length
                back = mode
                mode = ASP
            } else return false
            inner = 0
            return true
        }
        while (i < end) {
            val from = i
            when (mode) {
                PHP, ASP -> {
                    val lexer = if (mode == PHP) phpCode else aspCode
                    val mark = if (mode == PHP) "?>" else "%>"
                    // The mark inside a text or a comment in /* */ does not end the code.
                    var close = find(mark)
                    while (close >= 0 && lexer.line(text, from, close, inner, Tokens(false)) != 0) close = find(mark, close + 1)
                    val until = if (close < 0) end else close
                    inner = lexer.line(text, from, until, inner, out)
                    i = until
                    if (close >= 0) {
                        out.add(if (mode == PHP) phpMark else aspMark, i, i + 2)
                        i += 2
                        mode = back
                        inner = 0
                    }
                }
                SCRIPT, STYLE -> {
                    val close = find(if (mode == SCRIPT) "</script" else "</style")
                    val until = if (close < 0) end else close
                    if (mode == SCRIPT) inner = script.line(text, from, until, inner, out) else out.add(default, from, until)
                    i = until
                    if (close >= 0) { mode = TEXT; inner = 0 }
                }
                COMMENT, CDATA -> {
                    val mark = if (mode == COMMENT) "-->" else "]]>"
                    val close = find(mark)
                    i = if (close < 0) end else close + 3
                    out.add(if (mode == COMMENT) comment else cdata, from, i)
                    if (close >= 0) mode = TEXT
                }
                DOUBLE, SINGLE -> {
                    val quote = if (mode == DOUBLE) '"' else '\''
                    val style = if (mode == DOUBLE) double else single
                    while (i < end && text[i] != quote && !(text[i] == '<' && i + 1 < end && text[i + 1] in "?%" && !xml)) i++
                    if (i < end && text[i] == quote) { i++; mode = TAG }
                    out.add(style, from, i)
                    if (mode != TAG && i < end) code()
                }
                SGML -> {
                    val c = text[i]
                    if (c == '"') {
                        i = text.indexOf('"', i + 1).let { if (it in 0 until end) it + 1 else end }
                        out.add(sgmlText, from, i)
                    } else if (c.isLetter()) {
                        while (i < end && text[i].isWordPart()) i++
                        out.add(if (text[from - 1] == '!') sgmlCommand else sgml, from, i)
                    } else {
                        i++
                        out.add(sgml, from, i)
                        if (c == '>') mode = TEXT
                    }
                }
                TAG -> {
                    val c = text[i]
                    if (c == '>') {
                        i++
                        out.add(tag, from, i)
                        mode = when (element) { 1 -> SCRIPT; 2 -> STYLE; else -> TEXT }
                        element = 0
                        inner = 0
                    } else if (at("/>")) {
                        i += 2
                        out.add(tagEnd, from, i)
                        mode = TEXT
                        element = 0
                    } else if (at("?>")) {
                        i += 2
                        out.add(xmlEnd, from, i)
                        mode = TEXT
                    } else if (code()) {
                        // Continues in the code.
                    } else if (c == '"' || c == '\'') {
                        i++
                        mode = if (c == '"') DOUBLE else SINGLE
                        out.add(if (c == '"') double else single, from, i)
                    } else if (c.isWordPart() || c in ":@#") {
                        while (i < end && !text[i].isWhitespace() && text[i] !in "=>\"'" && !at("/>") && !at("?>")) i++
                        val after = (from - 1 downTo start).firstOrNull { text[it] != ' ' && text[it] != '\t' }
                        val word = text.substring(from, i).lowercase()
                        out.add(when {
                            after != null && text[after] == '=' -> if (c.isDigit()) number else value
                            xml || word in known || word.startsWith("data-") -> attribute
                            else -> unknownAttribute
                        }, from, i)
                        if (i == from) i++
                    } else i++
                }
                else -> {
                    if (text[i] == '<') {
                        if (code()) continue
                        if (at("<!--")) { mode = COMMENT; i += 4; out.add(comment, from, i); continue }
                        if (at("<![CDATA[")) { mode = CDATA; i += 9; out.add(cdata, from, i); continue }
                        if (at("<!")) { mode = SGML; i += 2; out.add(sgml, from, i); continue }
                        if (at("<?")) {
                            i += 2
                            while (i < end && (text[i].isWordPart() || text[i] == '-')) i++
                            mode = TAG
                            out.add(xmlStart, from, i)
                            continue
                        }
                        val name = if (at("</")) i + 2 else i + 1
                        if (name < end && (text[name].isLetter() || text[name] == '_' || at("<>") || at("</>"))) {
                            i = name
                            while (i < end && (text[i].isWordPart() || text[i] in ":-.")) i++
                            val word = text.substring(name, i).lowercase()
                            out.add(if (xml || word in known) tag else unknownTag, from, i)
                            element = if (xml || name == from + 2) 0 else if (word == "script") 1 else if (word == "style") 2 else 0
                            mode = TAG
                            continue
                        }
                        i++
                        out.add(default, from, i)
                    } else if (text[i] == '&') {
                        i++
                        while (i < end && (text[i].isLetterOrDigit() || text[i] == '#')) i++
                        if (i < end && text[i] == ';') i++
                        out.add(entity, from, i)
                    } else {
                        while (i < end && text[i] != '<' && text[i] != '&') i++
                        out.add(default, from, i)
                    }
                }
            }
        }
        // A comment such as // ends with the line, CodeLexer already returned 0 for it.
        return mode or (back shl 4) or (element shl 8) or (inner shl CODE)
    }
}

internal class CssLexer(language: Language) : Lexer {
    private val tag = language.style("TAG")
    private val className = language.style("CLASS")
    private val id = language.style("ID")
    private val pseudo = language.style("PSEUDOCLASS")
    private val unknownPseudo = language.style("UNKNOWN PSEUDOCLASS")
    private val element = language.style("PSEUDOELEMENT")
    private val operator = language.style("OPERATOR")
    private val property = language.style("IDENTIFIER")
    private val value = language.style("VALUE")
    private val comment = language.style("COMMENT")
    private val important = language.style("IMPORTANT")
    private val directive = language.style("DIRECTIVE")
    private val media = language.style("MEDIA")
    private val double = language.style("DOUBLE STRING")
    private val single = language.style("SINGLE STRING")
    private val attribute = language.style("ATTRIBUTE")
    private val variable = language.style("VARIABLE")
    private val properties = language.list("instre1")
    private val pseudos = language.list("instre2")
    private val elements = language.list("type3") + language.list("type5")

    private companion object {
        const val COMMENT = 1
        /** Inside { }, where properties are. */
        const val BLOCK = 2
        /** Behind the colon of a property. */
        const val VALUE = 4
        /** Behind @media and similar, whose block has rules again. */
        const val GROUP = 8
    }

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        var s = state
        var i = start
        fun name(from: Int): Int {
            var p = from
            while (p < end && (text[p].isWordPart() || text[p] == '-')) p++
            return p
        }
        while (i < end) {
            val from = i
            if (s and COMMENT != 0) {
                val close = text.indexOf("*/", i)
                i = if (close < 0 || close + 2 > end) end else { s = s and COMMENT.inv(); close + 2 }
                out.add(comment, from, i)
                continue
            }
            val c = text[i]
            when {
                c == '/' && i + 1 < end && text[i + 1] == '*' -> { s = s or COMMENT; i += 2; out.add(comment, from, i) }
                c == '"' || c == '\'' -> {
                    i++
                    while (i < end && text[i] != c) i += if (text[i] == '\\') 2 else 1
                    i = minOf(i + 1, end)
                    out.add(if (c == '"') double else single, from, i)
                }
                c == '{' -> {
                    s = if (s and GROUP != 0) 0 else BLOCK
                    out.add(operator, i, ++i)
                }
                c == '}' -> { s = 0; out.add(operator, i, ++i) }
                c == ';' -> { s = s and BLOCK; out.add(operator, i, ++i) }
                c == '@' -> {
                    i = name(i + 1)
                    val word = text.substring(from + 1, i)
                    val group = word.endsWith("media") || word == "supports" || word == "layer" || word == "container" || word.endsWith("keyframes")
                    if (group) s = s or GROUP
                    out.add(if (word == "media") media else directive, from, i)
                }
                s and BLOCK != 0 && s and VALUE == 0 -> {
                    i = name(i)
                    if (i > from) {
                        val word = text.substring(from, i).lowercase()
                        if (word.startsWith("--")) out.add(variable, from, i) else if (word in properties) out.add(property, from, i)
                    } else {
                        i++
                        if (c == ':') s = s or VALUE
                        if (c != ' ' && c != '\t') out.add(operator, from, i)
                    }
                }
                s and BLOCK != 0 -> when (c) {
                    '!' -> { i = name(i + 1); out.add(important, from, i) }
                    ' ', '\t' -> i++
                    ',', '(', ')', '/', ':' -> out.add(operator, i, ++i)
                    else -> if (text.startsWith("--", i) && i + 1 < end) { i = name(i); out.add(variable, from, i) } else {
                        while (i < end && text[i] !in " \t,()/:;{}!\"'") i++
                        if (i == from) i++
                        out.add(value, from, i)
                    }
                }
                c == '.' || c == '#' -> { i = name(i + 1); out.add(if (c == '.') className else id, from, i) }
                c == ':' -> {
                    val two = i + 1 < end && text[i + 1] == ':'
                    val at = i + if (two) 2 else 1
                    i = name(at)
                    val word = text.substring(at, i)
                    out.add(operator, from, at)
                    out.add(when {
                        word in elements -> element
                        word in pseudos -> pseudo
                        s and GROUP != 0 -> value
                        else -> unknownPseudo
                    }, at, i)
                }
                c == '[' -> {
                    i++
                    val until = name(i)
                    out.add(operator, from, i)
                    out.add(attribute, i, until)
                    i = until
                }
                c.isWordPart() || c == '-' -> { i = name(i); out.add(if (s and GROUP != 0) value else tag, from, i) }
                c == ' ' || c == '\t' -> i++
                else -> out.add(operator, i, ++i)
            }
        }
        return s
    }
}
