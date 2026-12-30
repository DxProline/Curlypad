package com.dxproline.editor.syntax

private fun String.firstVisible(start: Int, end: Int): Int {
    var i = start
    while (i < end && (this[i] == ' ' || this[i] == '\t')) i++
    return i
}

internal class JsonLexer(language: Language) : Lexer {
    // JSON5 has no look of its own in Notepad++ and uses the one of JSON.
    private val look = Languages["json"]
    private val comments = language.id == "json5"
    private val name = look.style("PROPERTY NAME")
    private val string = look.style("STRING")
    private val open = look.style("STRING EOL")
    private val escape = look.style("ESCAPE SEQUENCE")
    private val number = look.style("NUMBER")
    private val keyword = look.style("KEYWORD")
    private val linked = look.style("LD KEYWORD")
    private val operator = look.style("OPERATOR")
    private val comment = look.style("BLOCK COMMENT")
    private val lineComment = look.style("LINE COMMENT")
    private val keywords = look.list("instre1")
    private val linkedWords = look.list("instre2")

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        var i = start
        var block = state == 1
        while (i < end) {
            val from = i
            val c = text[i]
            if (block) {
                val close = text.lineIndexOf("*/", i, end)
                block = close < 0
                i = if (block) end else close + 2
                out.add(comment, from, i)
            } else if (c == '"' || c == '\'' && comments) {
                i++
                while (i < end && text[i] != c) i += if (text[i] == '\\') 2 else 1
                val closed = i < end
                i = minOf(i + 1, end)
                val style = when {
                    !closed -> open
                    text.firstVisible(i, end).let { it < end && text[it] == ':' } -> name
                    text.substring(from + 1, i - 1) in linkedWords -> linked
                    else -> string
                }
                var at = from
                var p = from + 1
                while (p < i - 1) {
                    if (text[p] != '\\') { p++; continue }
                    val until = minOf(p + if (text[p + 1] == 'u') 6 else 2, i - 1)
                    out.add(style, at, p)
                    out.add(escape, p, until)
                    p = until
                    at = until
                }
                out.add(style, at, i)
            } else if (comments && c == '/' && i + 1 < end && text[i + 1] in "/*") {
                block = text[i + 1] == '*'
                i = if (block) i + 2 else end
                out.add(if (block) comment else lineComment, from, i)
            } else if (c.isDigit() || c == '-' && i + 1 < end && text[i + 1].isDigit()) {
                i = numberEnd(text, if (c == '-') i + 1 else i, end)
                out.add(number, from, i)
            } else if (c.isWordPart()) {
                while (i < end && text[i].isWordPart()) i++
                if (text.substring(from, i) in keywords) out.add(keyword, from, i)
                else if (text.firstVisible(i, end).let { it < end && text[it] == ':' }) out.add(name, from, i)
            } else {
                i++
                if (c in "{}[]:,") out.add(operator, from, i)
            }
        }
        return if (block) 1 else 0
    }
}

/** The state is the indentation of a block text (| or >) plus one. */
internal class YamlLexer(language: Language) : Lexer {
    private val key = language.style("IDENTIFIER")
    private val comment = language.style("COMMENT")
    private val keyword = language.style("INSTRUCTION WORD")
    private val number = language.style("NUMBER")
    private val reference = language.style("REFERENCE")
    private val document = language.style("DOCUMENT")
    private val block = language.style("TEXT")
    private val keywords = language.list("instre1").map(String::lowercase).toSet()

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        val first = text.firstVisible(start, end)
        if (first == end) return state
        if (state > 0) {
            if (first - start >= state) {
                out.add(block, first, end)
                return state
            }
        }
        if (text.startsWith("---", start) || text.startsWith("...", start)) {
            out.add(document, start, end)
            return 0
        }
        // The first colon and the first comment outside of quotes.
        var colon = -1
        var stop = end
        var quote = ' '
        var next = first
        while (next < end) {
            val i = next++
            val c = text[i]
            // A backslash protects only in double quotes, in single ones the quote itself is doubled.
            if (quote != ' ') {
                if (c == '\\' && quote == '"' || c == '\'' && quote == '\'' && next < end && text[next] == '\'') next++
                else if (c == quote) quote = ' '
            }
            else if ((c == '"' || c == '\'') && (i == first || text[i - 1] in " \t[{,:")) quote = c
            else if (c == '#' && (i == first || text[i - 1] in " \t")) { stop = i; break }
            else if (c == ':' && colon < 0 && (i + 1 == end || text[i + 1] in " \t")) colon = i
        }
        var value = first
        if (colon >= 0) {
            while (value < colon && text[value] == '-' && text[value + 1] in " \t") value = text.firstVisible(value + 1, colon)
            out.add(key, value, colon)
            value = colon + 1
        } else while (value < stop - 1 && text[value] == '-' && text[value + 1] in " \t") value = text.firstVisible(value + 1, stop)
        val from = text.firstVisible(value, stop)
        val content = text.substring(from, stop).trimEnd()
        out.add(when {
            content.isEmpty() -> null
            content[0] in "&*" -> reference
            content.lowercase() in keywords -> keyword
            content[0].let { it.isDigit() || it in "-+." } && content.toDoubleOrNull() != null -> number
            else -> null
        }, from, from + content.length)
        out.add(comment, stop, end)
        return if (content.isNotEmpty() && content[0] in "|>" && content.length <= 3) first - start + 1 else 0
    }
}

internal class PropertiesLexer(language: Language) : Lexer {
    private val comment = language.style("COMMENT")
    private val section = language.style("SECTION")
    private val assignment = language.style("ASSIGNMENT")
    private val key = language.style("KEY")
    private val default = language.style("DEFVAL")

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        val first = text.firstVisible(start, end)
        if (first == end) return 0
        when (text[first]) {
            '#', '!', ';' -> out.add(comment, start, end)
            '[' -> out.add(section, start, end)
            '@' -> out.add(default, start, end)
            else -> {
                val at = (first until end).firstOrNull { text[it] == '=' || text[it] == ':' }
                if (at != null) {
                    out.add(key, start, at)
                    out.add(assignment, at, at + 1)
                }
            }
        }
        return 0
    }
}

/** The state is 1 behind a line of a hexadecimal value that ends with a backslash. */
internal class RegistryLexer(language: Language) : Lexer {
    private val comment = language.style("COMMENT")
    private val name = language.style("VALUE NAME")
    private val string = language.style("STRING")
    private val hex = language.style("HEX DIGIT")
    private val type = language.style("VALUE TYPE")
    private val added = language.style("ADDED KEY")
    private val removed = language.style("REMOVED KEY")
    private val operator = language.style("OPERATORS")

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        val first = text.firstVisible(start, end)
        if (first == end) return 0
        var i = first
        if (state == 0) when (text[first]) {
            ';' -> { out.add(comment, first, end); return 0 }
            '[' -> { out.add(if (text.startsWith("[-", first)) removed else added, first, end); return 0 }
            '"', '@' -> {
                if (text[i++] == '"') i = quoted(text, i, end)
                out.add(name, first, i)
            }
            else -> return 0
        }
        while (i < end) {
            val from = i
            val c = text[i]
            when {
                c == '"' -> { i = quoted(text, i + 1, end); out.add(string, from, i) }
                c == ';' -> { i = end; out.add(comment, from, end) }
                c.isLetterOrDigit() -> {
                    while (i < end && (text[i].isLetterOrDigit() || text[i] in "()")) i++
                    out.add(if (i < end && text[i] == ':') type else hex, from, i)
                }
                else -> { i++; if (c in "=-,:\\") out.add(operator, from, i) }
            }
        }
        return if (text[end - 1] == '\\') 1 else 0
    }

    private fun quoted(text: String, from: Int, end: Int): Int {
        var i = from
        while (i < end && text[i] != '"') i += if (text[i] == '\\') 2 else 1
        return minOf(i + 1, end)
    }
}

internal class DiffLexer(language: Language) : Lexer {
    private val command = language.style("COMMAND")
    private val header = language.style("HEADER")
    private val position = language.style("POSITION")
    private val deleted = language.style("DELETED")
    private val added = language.style("ADDED")
    private val comment = language.style("COMMENT")

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        if (start == end) return 0
        fun at(s: String) = start + s.length <= end && text.startsWith(s, start)
        out.add(when {
            at("diff ") || at("Index: ") -> command
            // The header is followed by a name, a removed line that starts with -- is not.
            at("--- ") || at("+++ ") || at("====") || at("***") || at("index ") -> header
            at("@@") || text[start].isDigit() -> position
            text[start] == '-' || text[start] == '<' -> deleted
            text[start] == '+' || text[start] == '>' -> added
            text[start] == ' ' -> null
            else -> comment
        }, start, end)
        return 0
    }
}

internal class BatchLexer(language: Language) : Lexer {
    private val comment = language.style("COMMENT")
    private val keyword = language.style("KEYWORDS")
    private val label = language.style("LABEL")
    private val afterLabel = language.style("AFTER LABEL")
    private val hide = language.style("HIDE SYMBOL")
    private val command = language.style("COMMAND")
    private val variable = language.style("VARIABLE")
    private val operator = language.style("OPERATOR")
    private val keywords = language.list("instre1").map(String::lowercase).toSet()

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        var i = text.firstVisible(start, end)
        if (i == end) return 0
        if (text.startsWith("::", i)) { out.add(comment, i, end); return 0 }
        if (text[i] == ':') {
            val from = i
            while (i < end && !text[i].isWhitespace()) i++
            out.add(label, from, i)
            out.add(afterLabel, text.firstVisible(i, end), end)
            return 0
        }
        // A command stands at the start, behind some signs and behind some keywords.
        var expected = true
        var quoted = false
        while (i < end) {
            val from = i
            val c = text[i]
            when {
                c == '"' -> { quoted = !quoted; i++ }
                c == '%' || c == '!' && text.lineIndexOf('!', i + 1, end).let { it in i + 2 until end && text.substring(i + 1, it).all { w -> w.isWordPart() } } -> {
                    val close = text.lineIndexOf(c, i + 1, end)
                    i = when {
                        i + 1 < end && (text[i + 1].isDigit() || text[i + 1] == '*') -> i + 2
                        text.startsWith("%%", i) || text.startsWith("%~", i) -> {
                            var p = i + 2
                            if (p < end && text[p] == '~') p++
                            while (p < end && text[p].isLetterOrDigit()) p++
                            p
                        }
                        close in i + 2 until end && ' ' !in text.substring(i, close).substringBefore(':') -> close + 1
                        else -> i + 1
                    }
                    if (i > from + 1) out.add(variable, from, i)
                    expected = false
                }
                quoted -> i++
                c == '@' && expected -> out.add(hide, i, ++i)
                c in "&|<>()=" -> {
                    out.add(operator, i, ++i)
                    if (c in "&|(") expected = true
                }
                c.isWordPart() || c in ".\\:/$" -> {
                    while (i < end && (text[i].isWordPart() || text[i] in ".\\:/$-+")) i++
                    val word = text.substring(from, i).lowercase()
                    if (word == "rem" && expected) { out.add(comment, from, end); return 0 }
                    if (word in keywords) {
                        out.add(keyword, from, i)
                        expected = word == "do" || word == "else"
                        if (word == "echo") {
                            // The rest is printed as it is. Only variables and operators matter.
                            while (i < end && text[i] !in "%!&|<>") i++
                        }
                    } else {
                        if (expected) out.add(command, from, i)
                        expected = false
                    }
                }
                else -> i++
            }
        }
        return 0
    }
}

internal class MakefileLexer(language: Language) : Lexer {
    private val comment = language.style("COMMENT")
    private val preprocessor = language.style("PREPROCESSOR")
    private val identifier = language.style("IDENTIFIER")
    private val operator = language.style("OPERATOR")
    private val target = language.style("TARGET")

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        val first = text.firstVisible(start, end)
        if (first == end) return 0
        if (text[first] == '#') { out.add(comment, start, end); return 0 }
        if (text[first] == '!') { out.add(preprocessor, start, end); return 0 }
        val command = text[start] == '\t'
        var i = start
        if (!command) {
            // What stands before the first : or = decides what the line is.
            var depth = 0
            for (p in first until end) {
                val c = text[p]
                if (c == '(' || c == '{') depth++ else if (c == ')' || c == '}') depth--
                else if (depth == 0 && (c == '=' || c == ':')) {
                    val assigned = c == '=' || p + 1 < end && text[p + 1] == '=' || text.startsWith("::=", p)
                    val until = if (c == '=' && p > first && text[p - 1] in "+?!") p - 1 else p
                    if ("$(" !in text.substring(first, until)) {
                        out.add(if (assigned) identifier else target, first, until)
                        i = until
                    }
                    break
                }
            }
        }
        while (i < end) {
            val from = i
            if (text[i] == '#' && !command) { out.add(comment, i, end); return 0 }
            if (text.startsWith("$(", i) || text.startsWith($$"${", i)) {
                val close = text.lineIndexOf(if (text[i + 1] == '(') ')' else '}', i, end)
                i = if (close in 0 until end) close + 1 else end
                out.add(identifier, from, i)
            } else {
                i++
                if (!command && text[from] in ":=+?") out.add(operator, from, i)
            }
        }
        return 0
    }
}

/** The state is 1 inside a formula block, between two double dollars. */
internal class TexLexer(language: Language) : Lexer {
    private val latex = language.id == "latex"
    private val command = language.style("COMMAND")
    private val group = language.style("GROUP")
    private val special = language.style("SPECIAL", "SPECIAL CHAR")
    private val symbol = language.style("SYMBOL", "SHORT COMMAND")
    private val tag = language.style("TAG OPENING")
    private val math = language.style("MATH INLINE")
    private val block = language.style("MATH BLOCK")
    private val comment = language.style("COMMENT")

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int {
        var i = start
        var inside = state == 1
        while (i < end) {
            val from = i
            val c = text[i]
            if (inside) {
                val close = text.lineIndexOf("$$", i, end)
                inside = close < 0
                i = if (inside) end else close + 2
                out.add(block, from, i)
            } else if (c == '\\' && i + 1 < end) {
                i++
                while (i < end && (text[i].isLetter() || text[i] == '@')) i++
                if (i == from + 1) out.add(symbol, from, ++i)
                else {
                    val word = text.substring(from + 1, i)
                    if (latex && (word == "begin" || word == "end") && i < end && text[i] == '{') {
                        i = text.lineIndexOf('}', i, end).let { if (it in 0 until end) it + 1 else end }
                        out.add(tag, from, i)
                    } else out.add(command, from, i)
                }
            } else if (c == '%') {
                out.add(comment ?: symbol, i, end)
                return 0
            } else if (latex && c == '$') {
                if (i + 1 < end && text[i + 1] == '$') { inside = true; i += 2; out.add(block, from, i) }
                else {
                    i = text.lineIndexOf('$', i + 1, end).let { if (it in 0 until end) it + 1 else end }
                    out.add(math, from, i)
                }
            } else {
                i++
                if (c in "{}") out.add(group ?: special, from, i) else if (!latex && c in "[]$&#^_") out.add(special, from, i)
            }
        }
        return if (inside) 1 else 0
    }
}
