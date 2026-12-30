package com.dxproline.editor.syntax

/** A quoted text. Without [multiline] it ends with the line, unless the line ends with the [escape]. */
internal class Quote(
    val open: String, val close: String = open, val escape: Char? = '\\', val multiline: Boolean = false,
    vararg val styles: String,
)

/** What the languages differ in. Everything else is common. */
internal class Syntax(
    val comments: List<String> = emptyList(),
    val blocks: List<Pair<String, String>> = emptyList(),
    val quotes: List<Quote> = emptyList(),
    /** Comments from a line that starts with the first word to a line that starts with the second. */
    val sections: Pair<String, String>? = null,
    val nested: Boolean = false,
    val ignoreCase: Boolean = false,
    /** Characters of words other than letters, digits and the underscore. */
    val wordChars: String = "",
    /** 'x' is a character, but a lone ' is something else, for example a lifetime in Rust. */
    val shortCharacters: Boolean = false,
    val variables: String = "",
    val preprocessor: Boolean = false,
    val docs: Boolean = false,
    val regex: Boolean = false,
    /** Words after which the name of a function or a class follows. */
    val functions: Set<String> = emptySet(),
    val classes: Set<String> = emptySet(),
    /** Comment characters that count only at the start of a line. */
    val firstColumn: String = "",
    /** name! is a macro. */
    val macros: Boolean = false,
    /** The start of a text that goes on until a line with the word in the last group. A group 1 that is not empty allows spaces before it. */
    val heredoc: Regex? = null,
    val heredocStyle: String = "STRING",
    /** The last word may always stand after spaces and before other code. */
    val heredocInside: Boolean = false,
    /** The same characters shift bits inside ((...)) and $[...]. */
    val arithmetic: Boolean = false,
    /** The same characters shift bits right after a variable or a closing bracket. */
    val shifts: Boolean = false,
    /** Variables and characters named by a quote, texts between percent signs and code with own quotes inside a text. */
    val ruby: Boolean = false,
)

/** A match at [at]. Android copies the whole text for every new search, which takes minutes in a long one, so the expression gets only a part of the line. */
internal fun Regex.matchPart(text: String, at: Int, end: Int): MatchResult? = matchAt(text.substring(at, minOf(end, at + 1000)), 0)

/** Where the text after a percent sign with a letter starts and what closes it. After a value % divides, unless it stands like a parameter. */
private fun percentText(text: String, at: Int, start: Int, end: Int, afterValue: Boolean): Pair<Int, Char>? {
    var i = at + 1
    if (i < end && text[i] in "wWqQiIrsx") i++
    if (i >= end || text[i].isWordPart() || text[i].isWhitespace()) return null
    if (afterValue && (text[i] == '=' || at > start && !text[at - 1].isWhitespace())) return null
    return i + 1 to when (text[i]) { '(' -> ')'; '[' -> ']'; '{' -> '}'; '<' -> '>'; else -> text[i] }
}

/** What can close such a text on another line. A slash closes a regular expression. */
private const val CLOSING = "/)]}>|!"
private const val OPENING = " ([{<  "
/** Quotes in code in quotes can be nested without end, so only so many characters are read for one text. */
private const val MOST_CODE = 2_000
private fun openingOf(close: Char) = OPENING.getOrNull(CLOSING.indexOf(close)).takeIf { it != ' ' }

/** Follows one line from its start and tells whether a place is inside the arithmetic of a shell. */
private class Arithmetic(private val text: String, private var at: Int) {
    private var round = 0
    private var square = 0

    /** [to] only grows. */
    fun around(to: Int): Boolean {
        while (at < to) {
            val c = text[at]
            val follows = if (at + 1 < to) text[at + 1] else ' '
            when {
                c == '\\' -> at++
                c == '"' || c == '\'' -> {
                    at++
                    while (at < to && text[at] != c) at += if (c == '"' && text[at] == '\\') 2 else 1
                }
                round > 0 -> if (c == '(') round++ else if (c == ')') round--
                square > 0 -> if (c == '[') square++ else if (c == ']') square--
                c == '(' && follows == '(' -> { round = 2; at++ }
                c == '$' && follows == '[' -> { square = 1; at++ }
            }
            at++
        }
        return round > 0 || square > 0
    }
}

internal class CodeLexer(language: Language, private val syntax: Syntax) : Lexer {
    private val comment = language.style("COMMENT", "COMMENT BLOCK", "BLOCK COMMENT", "COMMENT LINE")
    private val lineComment = language.style("COMMENT LINE", "LINE COMMENT", "DEFAULT COMMENT", "COMMENT", "COMMENTS")
    private val doc = language.style("COMMENT DOC", "BLOCK DOC COMMENT") ?: comment
    private val lineDoc = language.style("COMMENT LINE DOC", "LINE DOC COMMENT") ?: lineComment
    private val number = language.style("NUMBER", "NUMBERS", "NON OID NUMBERS")
    private val operator = language.style("OPERATOR", "OPERATORS", "SYMBOL", "SYMBOLS", "DELIMITER")
    private val preprocessor = language.style("PREPROCESSOR")
    private val variable = language.style("SCALAR", "VARIABLE", "VAR", "SUBSTITUTION", "GLOBAL")
    private val array = language.style("ARRAY", "INSTANCE VAR", "MACRO", "DECORATOR", "DECORATORS")
    private val macro = language.style("MACRO")
    private val hash = language.style("HASH")
    private val regex = language.style("REGEX")
    private val definition = language.style("DEF NAME", "FUNCTION OR METHOD NAME DEFINITION")
    private val className = language.style("CLASS NAME", "CLASS NAME DEFINITION")
    private val decorator = language.style("DECORATOR", "DECORATORS")
    private val label = language.style("LIFETIME")
    private val identifier = language.style("IDENTIFIER", "IDENTIFIERS")?.takeIf { it.color != TokenStyle.PLAIN || it.font != 0 || it.background != null || it.darkBackground != null || Languages.looks.dark != null && (it.darkColor != TokenStyle.PLAIN || it.darkFont != 0) }
    private val plain = language.style("DEFAULT")?.takeIf { it.background != null }
    private val quoteStyles = syntax.quotes.map { language.style(*it.styles, "STRING", "STRINGS", "DOUBLE STRING", "STRING D", "REGULAR STRING", "DOUBLE QUOTED STRING") }
    private val words = HashMap<String, TokenStyle>().apply {
        for ((list, style) in language.words) for (word in language.list(list))
            putIfAbsent(if (syntax.ignoreCase) word.lowercase() else word, style)
    }
    // A word of a list may start with a character such as @ or #.
    private val leads = words.keys.mapNotNull { it.firstOrNull()?.takeIf { c -> !c.isWordPart() } }.toSet()

    // 0 is code, the quotes follow from 1 and then come the comments. A nested comment keeps its depth in the higher bits.
    private val block = syntax.quotes.size + 1
    private val docBlock = block + syntax.blocks.size
    private val section = docBlock + 1
    private val directive = docBlock + 2
    // The higher bits hold whether spaces may stand before the last word and 12 bits made from it. PHP in a page has no room for more.
    private val here = docBlock + 3
    /** Texts of Ruby over more lines, one for each of [CLOSING]. The higher bits count the brackets in them. */
    private val longText = docBlock + 4
    private val hereStyle = language.style(syntax.heredocStyle, "STRING")
    private val hereMark = language.style("HERE DELIM", "HEREDOC DELIMITER") ?: hereStyle
    private fun sign(word: String) = word.hashCode().let { it xor (it ushr 12) xor (it ushr 24) } and 0xFFF

    private fun String.at(text: String, i: Int, end: Int) =
        i + length <= end && text.regionMatches(i, this, 0, length, ignoreCase = syntax.ignoreCase)

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        if (syntax.heredoc == null) return scan(text, start, end, start, state, out, null)
        var from = start
        if (state and 0xFF == here) {
            val first = (start until end).firstOrNull { text[it] != ' ' && text[it] != '\t' } ?: end
            var last = first
            while (last < end && if (syntax.heredocInside) text[last].isWordPart() else !text[last].isWhitespace()) last++
            val closes = last > first && (first == start || syntax.heredocInside || state ushr 8 and 1 == 1) && sign(text.substring(first, last)) == state ushr 9 &&
                !(syntax.arithmetic && text.substring(start, first).contains(' '))
            // Code may follow in PHP, for example a semicolon or a bracket.
            if (!closes || last < end && !syntax.heredocInside && (last until end).any { text[it] != '\r' }) {
                out.add(hereStyle, start, end)
                return state
            }
            out.add(hereMark, first, last)
            from = last
        }
        val opened = IntArray(1)
        val next = scan(text, start, end, from, if (state and 0xFF == here) 0 else state, out, opened)
        return if (next == 0) opened[0] else next
    }

    private fun isShift(text: String, start: Int, at: Int): Boolean {
        var from = at
        while (from > start && text[from - 1].isWordPart()) from--
        val before = if (from > start) text[from - 1] else ' '
        return if (from == at) before == ')' || before == ']' else before == '$'
    }

    /** Colors from [begin] on. [later] takes the state for a text that starts on the next line. */
    private fun scan(text: String, start: Int, end: Int, begin: Int, state: Int, out: Tokens, later: IntArray?): Int {
        var i = begin
        var kind = state and 0xFF
        var depth = state ushr 8
        val first = (start until end).firstOrNull { text[it] != ' ' && text[it] != '\t' } ?: end
        if (kind == section) {
            out.add(comment, start, end)
            return if (syntax.sections!!.second.at(text, first, end)) 0 else section
        }
        if (kind == 0) syntax.sections?.let {
            if (it.first.at(text, first, end) && text.getOrNull(first + it.first.length)?.isWordPart() != true) {
                out.add(comment, start, end)
                return section
            }
        }
        if (kind == 0 && end > start && text[start] in syntax.firstColumn &&
            (!text[start].isLetter() || end == start + 1 || !text[start + 1].isLetter())) {
            out.add(lineComment, start, end)
            return 0
        }
        val instruction = kind == directive || syntax.preprocessor && first < end && text[first] == '#' && kind == 0
        if (kind == directive) kind = 0
        var expecting: TokenStyle? = null
        // A slash starts a regular expression only where a value may start.
        var value = true
        var seen = -1
        var seenKind = -1
        val arithmetic = if (syntax.arithmetic && later != null) Arithmetic(text, begin) else null
        while (i < end) {
            // No rule may stay at one place forever, that would hang the whole app.
            if (i == seen && kind == seenKind) {
                out.add(identifier ?: plain, i, i + 1)
                if (++i == end) break
            }
            seen = i
            seenKind = kind
            if (kind in 1 until block) {
                val quote = syntax.quotes[kind - 1]
                val from = i
                i = closing(text, i, end, quote)
                out.add(quoteStyles[kind - 1], from, if (i < 0) end else i)
                if (i < 0) return if (quote.multiline || continues(text, from, end, quote)) kind else 0
                kind = 0
                value = false
                continue
            }
            if (kind in block..docBlock) {
                val (open, close) = syntax.blocks[if (kind == docBlock) 0 else kind - block]
                val from = i
                var closed = false
                while (i < end && !closed) when {
                    close.at(text, i, end) -> {
                        i += close.length
                        if (depth > 0) depth-- else closed = true
                    }
                    syntax.nested && open.at(text, i, end) -> { i += open.length; depth++ }
                    else -> i++
                }
                out.add(if (kind == docBlock) doc else comment, from, i)
                if (closed) kind = 0
                continue
            }
            if (kind >= longText) {
                val from = i
                val close = CLOSING[kind - longText]
                val open = openingOf(close)
                while (i < end && kind != 0) {
                    val c = text[i++]
                    if (c == '\\') i++ else if (c == close && depth-- == 0) kind = 0 else if (c == open) depth++
                }
                i = minOf(i, end)
                out.add(if (close == '/') regex else quoteStyles[0], from, i)
                value = false
                continue
            }
            val c = text[i]
            if (c == ' ' || c == '\t') {
                if (plain != null) out.add(plain, i, i + 1)
                i++
                continue
            }
            val rest = syntax.comments.firstOrNull { startsComment(it, text, i, start, end) }
            val opened = syntax.blocks.indexOfFirst { it.first.at(text, i, end) }
            if (opened >= 0 && (rest == null || syntax.blocks[opened].first.length > rest.length)) {
                val open = syntax.blocks[opened].first
                val documentation = syntax.docs && opened == 0 && i + 2 < end && text[i + 2] in "*!" && text.getOrNull(i + 3) != '/'
                kind = if (documentation) docBlock else block + opened
                out.add(if (documentation) doc else comment, i, i + open.length)
                i += open.length
                depth = 0
                // A comment that is opened by the last characters of the line.
                if (i == end) return kind
                continue
            }
            if (rest != null) {
                val documentation = syntax.docs && i + 2 < end && text[i + 2] in "/!" && text.getOrNull(i + 3) != '/'
                out.add(if (documentation) lineDoc else lineComment, i, end)
                return 0
            }
            if (instruction) {
                // The text in quotes of #include and #define keeps the color of the preprocessor.
                val from = i
                while (i < end && syntax.blocks.none { it.first.at(text, i, end) } && syntax.comments.none { startsComment(it, text, i, start, end) }) i++
                out.add(preprocessor ?: identifier, from, i)
                continue
            }
            if (c == '<' && later != null && text.startsWith("<<", i) && (i == start || text[i - 1] != '<')) {
                val found = syntax.heredoc!!.matchPart(text, i, end)?.takeIf { arithmetic?.around(i) != true && !(syntax.shifts && isShift(text, start, i)) }
                if (found != null) {
                    out.add(hereMark, i, i + found.value.length)
                    later[0] = here or ((if (found.groupValues[1].isEmpty()) 0 else 1) shl 8) or (sign(found.groupValues.last().filterNot { it in "\"'\\" }) shl 9)
                    i += found.value.length
                    value = false
                    continue
                }
            }
            // In a shell a quote after a backslash starts no text and a hash no comment.
            if (c == '\\' && syntax.arithmetic && i + 1 < end) {
                out.add(operator, i, i + 2)
                i += 2
                value = false
                continue
            }
            // Symbols such as :/ and methods such as def %(other) are only names.
            val named = syntax.ruby && c in "/%`?" && (expecting != null || i > start && (text[i - 1] == '.' || text[i - 1] == ':' && text.getOrNull(i - 2) != ':'))
            val quote = if (named) -1 else quoteAt(text, i, end)
            if (quote >= 0) {
                val open = syntax.quotes[quote].open
                out.add(quoteStyles[quote], i, i + open.length)
                i += open.length
                kind = quote + 1
                if (i == end) return if (syntax.quotes[quote].multiline) kind else 0
                continue
            }
            if (c.isDigit() || c == '.' && i + 1 < end && text[i + 1].isDigit() && (i == start || !text[i - 1].isWordPart())) {
                val next = numberEnd(text, i, end)
                out.add(number, i, next)
                i = next
                value = false
                continue
            }
            if (syntax.ruby && !named && i + 1 < end) {
                val next = rubyEnd(text, i, start, end, value)
                if (next > 0) {
                    out.add(if (c == '$') variable else quoteStyles[0], i, next)
                    i = next
                    value = false
                    continue
                }
            }
            if (syntax.ruby && !named && (c == '%' || c == '/' && value && (i + 1 == end || !text[i + 1].isWhitespace()) && expression(text, i, end) < 0)) {
                val (from, close) = if (c == '/') i + 1 to c else percentText(text, i, start, end, !value) ?: (i to ' ')
                if (close in CLOSING) {
                    out.add(if (c == '/') regex else quoteStyles[0], i, from)
                    kind = longText + CLOSING.indexOf(close)
                    depth = 0
                    i = from
                    if (i == end) return kind
                    continue
                }
            }
            if (c in syntax.variables && i + 1 < end && (text[i + 1].isWordPart() || text[i + 1] in "{$@!?#*")) {
                var next = i + 1
                if (text[next] == '{') {
                    next = text.lineIndexOf('}', next, end).let { if (it in 0 until end) it + 1 else end }
                    // The default in ${name-"text"} is a usual text, its quotes may close on another line.
                    if (syntax.arithmetic) next = (i + 2 until next).firstOrNull { text[it] in "\"'`\\" } ?: next
                } else if (!text[next].isWordPart()) next = if (c == '$') next + 1 else i
                else while (next < end && (text[next].isWordPart() || text[next] == ':' && next + 1 < end && text[next + 1].isWordPart())) next++
                if (next > i) {
                    val word = words[text.substring(i, next).let { if (syntax.ignoreCase) it.lowercase() else it }]
                    out.add(word ?: when (c) { '$' -> variable; '@' -> array ?: variable; else -> hash ?: variable }, i, next)
                    i = next
                    value = false
                    continue
                }
            }
            if (c.isWordPart() || c in leads && i + 1 < end && text[i + 1].isWordPart()) {
                var next = i + 1
                while (next < end && (text[next].isWordPart() || text[next] in syntax.wordChars)) next++
                val word = text.substring(i, next).let { if (syntax.ignoreCase) it.lowercase() else it }
                // Prefixes such as f, rb or u8 belong to the text after them.
                val style = words[word]
                when {
                    style != null -> out.add(style, i, next)
                    expecting != null -> out.add(expecting, i, next)
                    syntax.macros && next < end && text[next] == '!' -> out.add(macro, i, ++next)
                    word.length <= 2 && next < end && text[next] in "\"'" && word.all { it.lowercaseChar() in "rbfu" } && decorator != null -> {
                        val at = quoteAt(text, next, end)
                        if (at >= 0) out.add(quoteStyles[at], i, next)
                    }
                    else -> out.add(identifier ?: plain, i, next)
                }
                expecting = when (word) {
                    in syntax.functions -> definition
                    in syntax.classes -> className
                    else -> null
                }
                value = style != null
                i = next
                continue
            }
            if (c == '@' && decorator != null && i == first && syntax.functions.isNotEmpty()) {
                var next = i + 1
                while (next < end && (text[next].isWordPart() || text[next] == '.')) next++
                out.add(decorator, i, next)
                i = next
                continue
            }
            if (c == '\'' && syntax.shortCharacters) {
                var next = i + 1
                while (next < end && text[next].isWordPart()) next++
                out.add(label ?: operator, i, next)
                i = next
                continue
            }
            if (c == '/' && syntax.regex && value && !named) {
                val next = expression(text, i, end)
                if (next > 0) {
                    out.add(regex, i, next)
                    i = next
                    value = false
                    continue
                }
            }
            if (c.code in 33..126) {
                out.add(operator, i, i + 1)
                value = c !in ")]}"
            } else if (plain != null) out.add(plain, i, i + 1)
            i++
        }
        return when {
            kind != 0 -> if (kind < block && !syntax.quotes[kind - 1].multiline) 0 else kind or (depth shl 8)
            instruction && end > start && text[end - 1] == '\\' -> directive
            else -> 0
        }
    }

    private fun startsComment(mark: String, text: String, i: Int, start: Int, end: Int): Boolean {
        if (!mark.at(text, i, end)) return false
        // REM is a word. In a shell, # inside a word is no comment.
        if (mark[0].isLetter()) return (i == start || !text[i - 1].isWordPart()) && text.getOrNull(i + mark.length)?.isWordPart() != true
        return mark != "#" || syntax.variables.isEmpty() || i == start || text[i - 1] in " \t;(){}|&"
    }

    private fun quoteAt(text: String, i: Int, end: Int): Int {
        val found = syntax.quotes.indexOfFirst { it.open.at(text, i, end) }
        if (found < 0 || !syntax.shortCharacters || text[i] != '\'') return found
        val escaped = text.getOrNull(i + 1) == '\\'
        val close = text.lineIndexOf('\'', i + if (escaped) 3 else 2, minOf(i + 13, end))
        return if (close in 0 until end && (escaped && close <= i + 12 || close == i + 2 ||
                close == i + 3 && text[i + 1].isHighSurrogate())) found else -1
    }

    /** Position after a sign of Ruby that must not start a text, or -1. */
    private fun rubyEnd(text: String, i: Int, start: Int, end: Int, value: Boolean): Int = when (text[i]) {
        '$' -> if (text[i + 1] in "'\"`/&~;,.<>:\\") i + 2 else -1
        '?' -> if (value && !text[i + 1].isWordPart() && !text[i + 1].isWhitespace() && text[i + 1] != '\\') i + 2 else -1
        '%' -> percentText(text, i, start, end, !value)?.let { (from, close) ->
            val open = openingOf(close)
            var depth = 0
            var at = from
            while (at < end) {
                val c = text[at++]
                if (c == '\\') at++ else if (c == open) depth++ else if (c == close && depth-- == 0) return@let at
            }
            -1
        } ?: -1
        else -> -1
    }

    /** Position after the bracket that closes the code from [from] on in a text, or -1 when it does not end on this line or soon enough. */
    private fun codeEnd(text: String, from: Int, end: Int, level: Int, left: IntArray): Int {
        var depth = 0
        var i = from
        while (i < end && left[0]-- > 0) {
            when (val c = text[i++]) {
                '\\' -> i++
                '{' -> depth++
                '}' -> if (depth-- == 0) return i
                '"', '\'', '`' -> i = closing(text, i, end, syntax.quotes.first { it.open[0] == c }, level + 1, left).also { if (it < 0) return -1 }
            }
        }
        return -1
    }

    /** Position after the closing quote or -1. [left] is how many characters of code in the text may still be read. */
    private fun closing(text: String, from: Int, end: Int, quote: Quote, level: Int = 0, left: IntArray? = if (syntax.ruby) intArrayOf(MOST_CODE) else null): Int {
        var i = from
        var code = quote.open != "'" && level < 4
        while (i < end) {
            if (level > 0 && left != null && left[0]-- <= 0) return -1
            if (code && left != null && text.startsWith("#{", i)) {
                val next = codeEnd(text, i + 2, end, level, left)
                if (next > 0) { i = next; continue }
                code = false
            }
            if (text[i] == quote.escape) i += 2
            else if (text.startsWith(quote.close, i) && i + quote.close.length <= end) return i + quote.close.length
            else i++
        }
        return -1
    }

    private fun continues(text: String, from: Int, end: Int, quote: Quote): Boolean {
        if (quote.escape == null) return false
        var count = 0
        while (end - 1 - count >= from && text[end - 1 - count] == quote.escape) count++
        return count % 2 == 1
    }

    private fun expression(text: String, from: Int, end: Int): Int {
        var i = from + 1
        var set = false
        while (i < end) {
            when (text[i]) {
                '\\' -> i++
                '[' -> set = true
                ']' -> set = false
                '/' -> if (!set) {
                    if (i == from + 1) return -1
                    i++
                    while (i < end && text[i].isLetter()) i++
                    return i
                }
            }
            i++
        }
        return -1
    }
}

private val DOUBLE = Quote("\"", styles = arrayOf("STRING", "DOUBLE STRING", "DOUBLE QUOTE STRING"))
private val SINGLE = Quote("'", styles = arrayOf("CHARACTER", "SINGLE STRING", "SINGLE QUOTED STRING", "STRING2"))
/** Quotes without escapes. A doubled quote ends one text and starts another, which looks the same. */
private val RAW_DOUBLE = Quote("\"", escape = null, styles = arrayOf("STRING", "DOUBLE STRING"))
private val RAW_SINGLE = Quote("'", escape = null, styles = arrayOf("CHARACTER", "STRING2", "STRING"))
private val LONG_DOUBLE = Quote("\"", multiline = true, styles = arrayOf("STRING", "STRING DOUBLEQUOTE", "DOUBLE STRING"))
private val LONG_SINGLE = Quote("'", multiline = true, styles = arrayOf("CHARACTER", "STRING SINGLEQUOTE", "SINGLE STRING", "SIMPLE STRING"))
private val BACKTICKS = Quote("`", multiline = true, styles = arrayOf("BACKTICKS", "STRING RAW", "STRING BACKTICKS", "TEMPLATE LIT. (CLIENT)", "BACKTICK"))
private val TRIPLES = listOf(Quote("\"\"\"", multiline = true, styles = arrayOf("TRIPLE DOUBLE", "TRIPLE DOUBLE QUOTES", "TRIPLEDOUBLE", "TRIPLE STRING DQ")),
    Quote("'''", multiline = true, styles = arrayOf("TRIPLE", "TRIPLE QUOTES", "TRIPLE STRING SQ")))
private val LUA_LEVELS = List(6) { "=".repeat(it) }
private val C_BLOCK = listOf("/*" to "*/")
private val ML_BLOCK = listOf("(*" to "*)")

private fun c(quotes: List<Quote> = listOf(DOUBLE, SINGLE), preprocessor: Boolean = false, nested: Boolean = false,
    regex: Boolean = false, shortCharacters: Boolean = false, macros: Boolean = false) = Syntax(listOf("//"), C_BLOCK, quotes, docs = true,
    preprocessor = preprocessor, nested = nested, regex = regex, shortCharacters = shortCharacters, macros = macros)

internal fun syntaxOf(id: String): Syntax = when (id) {
    "c", "cpp", "objc", "rc" -> c(preprocessor = true)
    "cs" -> c(listOf(Quote("\"\"\"", multiline = true, escape = null), Quote("@\"", "\"", null, true),
        Quote("$@\"", "\"", null, true), DOUBLE, SINGLE), preprocessor = true)
    "java" -> c(listOf(TRIPLES[0], DOUBLE, SINGLE))
    "swift" -> c(listOf(TRIPLES[0], DOUBLE, SINGLE), preprocessor = true, nested = true)
    "javascript.js", "javascript", "typescript" -> c(listOf(DOUBLE, SINGLE, BACKTICKS), regex = true)
    "actionscript" -> c(regex = true)
    "go", "d" -> c(listOf(DOUBLE, SINGLE, Quote("`", escape = null, multiline = true, styles = arrayOf("STRING RAW", "STRING B"))))
    "rust" -> c(listOf(Quote("r#\"", "\"#", null, true, "RAW STRING"), Quote("r\"", "\"", null, true, "RAW STRING"), LONG_DOUBLE, SINGLE),
        nested = true, shortCharacters = true, macros = true)
    "php" -> Syntax(listOf("//", "#"), C_BLOCK, listOf(LONG_DOUBLE, LONG_SINGLE, BACKTICKS), ignoreCase = true, variables = "$",
        heredoc = Regex("<<<([ \\t]*)([\"']?)([\\p{L}_][\\p{L}\\p{N}_]*)\\2"), heredocInside = true)
    "jsp" -> c()
    "asp", "vb" -> Syntax(listOf("'", "REM"), quotes = listOf(RAW_DOUBLE), ignoreCase = true, preprocessor = id == "vb")
    "python", "gdscript" -> Syntax(listOf("#"), quotes = TRIPLES + DOUBLE + SINGLE,
        functions = setOf("def", "func"), classes = setOf("class"))
    "nim" -> Syntax(listOf("#"), listOf("#[" to "]#"), TRIPLES + DOUBLE + SINGLE, nested = true, shortCharacters = true,
        functions = setOf("proc", "func", "method", "template", "macro", "iterator"))
    "ruby" -> Syntax(listOf("#"), quotes = listOf(LONG_DOUBLE, LONG_SINGLE, BACKTICKS), sections = "=begin" to "=end",
        variables = "$@", regex = true, functions = setOf("def"), classes = setOf("class", "module"), wordChars = "?!", ruby = true,
        heredoc = Regex("<<([-~]|(?=[\"'`]?\\p{Lu}))([\"'`]?)([\\p{L}_][\\p{L}\\p{N}_]*)\\2"))
    "perl" -> Syntax(listOf("#"), quotes = listOf(LONG_DOUBLE, LONG_SINGLE, BACKTICKS), sections = "=pod" to "=cut", variables = "$@%",
        heredoc = Regex("<<(~?)([\"'`]?)([\\p{L}_][\\p{L}\\p{N}_]*)\\2"), heredocStyle = "HEREDOC DOUBLEQUOTE", shifts = true)
    "raku" -> Syntax(listOf("#"), listOf("#`{" to "}"), listOf(LONG_DOUBLE, LONG_SINGLE), sections = "=begin" to "=end",
        variables = "$@%", wordChars = "-")
    "bash" -> Syntax(listOf("#"), quotes = listOf(LONG_DOUBLE, Quote("'", escape = null, multiline = true, styles = arrayOf("CHARACTER")), BACKTICKS),
        variables = "$", heredoc = Regex("<<(-?)[ \\t]*(?=[\"'\\\\]*[\\p{L}_])((?:\"[^\"\\s]*\"|'[^'\\s]*'|\\\\\\S|[^\\s;|&<>()\"'`\\\\])+)(?![^\\s;|&<>()])"), heredocStyle = "HERE Q", arithmetic = true)
    "powershell" -> Syntax(listOf("#"), listOf("<#" to "#>"), listOf(Quote("@\"", "\"@", null, true, "HERE STRING"),
        Quote("@'", "'@", null, true, "HERE CHARACTER"), Quote("\"", escape = '`', multiline = true),
        Quote("'", escape = null, multiline = true, styles = arrayOf("CHARACTER"))), ignoreCase = true, wordChars = "-", variables = "$")
    "tcl" -> Syntax(listOf("#"), quotes = listOf(LONG_DOUBLE), variables = "$")
    "lua" -> Syntax(listOf("--"), LUA_LEVELS.map { "--[$it[" to "]$it]" }, LUA_LEVELS.map { Quote("[$it[", "]$it]", null, true, "LITERAL STRING") } + DOUBLE + SINGLE, wordChars = ".")
    "sql", "mssql" -> Syntax(listOf("--"), C_BLOCK, listOf(Quote("'", escape = null, multiline = true, styles = arrayOf("STRING2", "STRING")),
        Quote("\"", escape = null, multiline = true), Quote("`", escape = null)), ignoreCase = true)
    "pascal" -> Syntax(listOf("//"), listOf("{" to "}", "(*" to "*)"), listOf(RAW_SINGLE), ignoreCase = true)
    "inno" -> Syntax(listOf("//"), listOf("{" to "}"), listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true, firstColumn = ";")
    "ada" -> Syntax(listOf("--"), quotes = listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true, shortCharacters = true)
    "vhdl" -> Syntax(listOf("--"), C_BLOCK, listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true, shortCharacters = true)
    "verilog" -> Syntax(listOf("//"), C_BLOCK, listOf(DOUBLE), wordChars = "$", variables = "`$")
    "asm" -> Syntax(listOf(";"), quotes = listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true, wordChars = ".")
    "mmixal" -> Syntax(listOf("%"), quotes = listOf(RAW_DOUBLE, RAW_SINGLE), wordChars = ":")
    "fortran" -> Syntax(listOf("!"), quotes = listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true)
    "fortran77" -> Syntax(listOf("!"), quotes = listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true, firstColumn = "Cc*")
    "cobol" -> Syntax(listOf("*>"), quotes = listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true, wordChars = "-", firstColumn = "*")
    "matlab" -> Syntax(listOf("%"), listOf("%{" to "%}"), listOf(RAW_DOUBLE, RAW_SINGLE))
    "r" -> Syntax(listOf("#"), quotes = listOf(LONG_DOUBLE, LONG_SINGLE, BACKTICKS), wordChars = ".")
    "lisp", "scheme" -> Syntax(listOf(";"), listOf("#|" to "|#"), listOf(LONG_DOUBLE), wordChars = "-*?!+<>=/", nested = true)
    "rebol" -> Syntax(listOf(";"), quotes = listOf(Quote("\"", escape = '^')), ignoreCase = true, wordChars = "-?!")
    "haskell" -> Syntax(listOf("--"), listOf("{-" to "-}"), listOf(DOUBLE, SINGLE), nested = true, shortCharacters = true)
    "caml" -> Syntax(blocks = ML_BLOCK, quotes = listOf(LONG_DOUBLE, SINGLE), nested = true, shortCharacters = true)
    "fcST" -> Syntax(listOf("//"), ML_BLOCK, listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true)
    "erlang" -> Syntax(listOf("%"), quotes = listOf(LONG_DOUBLE, SINGLE))
    "smalltalk" -> Syntax(blocks = listOf("\"" to "\""), quotes = listOf(Quote("'", escape = null, multiline = true, styles = arrayOf("STRING"))))
    "postscript" -> Syntax(listOf("%"), quotes = listOf(Quote("(", ")", multiline = true, styles = arrayOf("TEXT", "STRING"))))
    "forth" -> Syntax(listOf("\\ "), listOf("( " to ")"), listOf(Quote("S\" ", "\"", null), Quote(".\" ", "\"", null)),
        ignoreCase = true, wordChars = "-!@?+*/<>=.;:")
    "coffeescript" -> Syntax(listOf("#"), listOf("###" to "###"), TRIPLES + LONG_DOUBLE + LONG_SINGLE, regex = true)
    "cmake" -> Syntax(listOf("#"), listOf("#[[" to "]]"), listOf(LONG_DOUBLE), ignoreCase = true)
    "nsis" -> Syntax(listOf(";", "#"), C_BLOCK, listOf(DOUBLE, SINGLE, Quote("`")), ignoreCase = true, variables = "$", wordChars = ".")
    "autoit" -> Syntax(listOf(";"), quotes = listOf(RAW_DOUBLE, RAW_SINGLE), sections = "#cs" to "#ce", ignoreCase = true, variables = "$@")
    "kix" -> Syntax(listOf(";"), C_BLOCK, listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true, variables = "$@")
    "toml" -> Syntax(listOf("#"), quotes = listOf(Quote("\"\"\"", multiline = true, styles = arrayOf("TRIPLE STRING DQ")),
        Quote("'''", multiline = true, escape = null, styles = arrayOf("TRIPLE STRING SQ")),
        Quote("\"", styles = arrayOf("STRING DQ")), Quote("'", escape = null, styles = arrayOf("STRING SQ"))), wordChars = "-")
    "avs" -> Syntax(listOf("#"), C_BLOCK, listOf(TRIPLES[0], RAW_DOUBLE), ignoreCase = true)
    "hollywood" -> Syntax(listOf(";"), C_BLOCK, listOf(DOUBLE, SINGLE), ignoreCase = true)
    "baanc" -> Syntax(listOf("|"), quotes = listOf(RAW_DOUBLE), ignoreCase = true, wordChars = ".")
    "purebasic", "blitzbasic" -> Syntax(listOf(";"), quotes = listOf(RAW_DOUBLE), ignoreCase = true)
    "freebasic" -> Syntax(listOf("'", "REM"), listOf("/'" to "'/"), listOf(RAW_DOUBLE), ignoreCase = true)
    "csound" -> Syntax(listOf(";", "//"), C_BLOCK, listOf(DOUBLE))
    "escript" -> Syntax(listOf("//"), C_BLOCK, listOf(DOUBLE), ignoreCase = true)
    "oscript" -> Syntax(listOf("//"), C_BLOCK, listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true)
    "gui4cli" -> Syntax(listOf("//"), C_BLOCK, listOf(DOUBLE), ignoreCase = true)
    "asn1" -> Syntax(listOf("--"), quotes = listOf(LONG_DOUBLE), wordChars = "-")
    "spice" -> Syntax(listOf(";"), ignoreCase = true, firstColumn = "*", wordChars = ".")
    "sas" -> Syntax(blocks = C_BLOCK, quotes = listOf(RAW_DOUBLE, RAW_SINGLE), ignoreCase = true, firstColumn = "*", wordChars = "%")
    "visualprolog" -> Syntax(listOf("%"), C_BLOCK, listOf(DOUBLE, SINGLE), nested = true)
    "nncrontab" -> Syntax(listOf("\\ ", "#"), ignoreCase = true, wordChars = "-")
    else -> Syntax(quotes = listOf(DOUBLE, SINGLE))
}
