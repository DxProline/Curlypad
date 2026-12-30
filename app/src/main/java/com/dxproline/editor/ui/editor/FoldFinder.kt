package com.dxproline.editor.ui.editor

import com.dxproline.editor.editor.Folding
import com.dxproline.editor.syntax.Language
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.syntax.Tokens
import com.dxproline.editor.udl.FoldSign
import com.dxproline.editor.udl.UdlLexer

/** What makes a block in a language. */
internal enum class FoldKind { BRACES, JSON, INDENT, TAGS, USER, SECTIONS, LUA, SHELL, RUBY, SQL, EXTRA }

internal fun foldKind(language: String): FoldKind? = when (language) {
    "toml", "vb", "autoit", "pascal", "inno", "latex", "diff", "matlab", "fortran", "fortran77", "verilog", "vhdl", "lisp", "postscript", "erlang", "haskell", "asm", "cobol" -> FoldKind.EXTRA
    "lua" -> FoldKind.LUA
    "bash" -> FoldKind.SHELL
    "ruby" -> FoldKind.RUBY
    "sql", "mssql" -> FoldKind.SQL
    "ini", "props" -> FoldKind.SECTIONS
    "json", "json5" -> FoldKind.JSON
    "python", "yaml", "coffeescript", "gdscript", "nim" -> FoldKind.INDENT
    "html", "xml", "php", "asp", "jsp" -> FoldKind.TAGS
    "c", "cpp", "cs", "java", "rc", "objc", "javascript", "javascript.js", "typescript", "actionscript", "go", "rust", "swift", "d",
    "css", "perl", "powershell", "tcl", "r", "raku" -> FoldKind.BRACES
    else -> if (language.startsWith(Language.USER) && (Languages[language].lexer as? UdlLexer)?.folds == true) FoldKind.USER else null
}

/** Finds the blocks of the whole text, so it belongs off the main thread. Null for a language without them. */
internal fun findFolds(index: LineIndex, language: String, known: Highlighter? = null): Folding? {
    val kind = foldKind(language) ?: return null
    val lexer = Languages[language].lexer ?: return null
    val colors = (known ?: Highlighter(lexer, index)).let { if (kind == FoldKind.SECTIONS || kind == FoldKind.LUA || kind == FoldKind.EXTRA) it else it.upTo(index.lines) }
    return FoldFinder(index, colors, kind, language).find()
}

/** Braces in texts and comments are no blocks. */
internal val NO_CODE = listOf("COMMENT", "STRING", "CHARACTER", "REGEX", "VERBATIM", "QUOTE", "HERE", "BACKTICK", "TRIPLE", "POD", "PREPROCESSOR")
private val VOID_TAGS = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")

private class FoldFinder(val index: LineIndex, val colors: Highlighter, val kind: FoldKind, val language: String) {
    private val text = index.text

    /** From the first sign of a block to its last one. */
    private class Block(val header: Int, val open: Int, var last: Int, val close: Int)
    private class Open(val line: Int, val at: Int, val name: String)

    private val blocks = ArrayList<Block>()
    private fun add(header: Int, open: Int, last: Int, close: Int) { if (last > header) blocks += Block(header, open, last, close) }

    fun find(): Folding {
        when (kind) {
            FoldKind.EXTRA -> ExtraFolds(index, language, ::add).find()
            FoldKind.SECTIONS -> sections()
            FoldKind.LUA -> lua()
            FoldKind.INDENT -> indented()
            FoldKind.USER -> marked()
            FoldKind.SHELL -> ShellFolds(index, colors, ::add).find()
            FoldKind.RUBY -> RubyFolds(index, colors, ::add).find()
            FoldKind.SQL -> SqlFolds(index, colors, ::add).find()
            else -> paired()
        }
        // A line with else between two braces ends one block and starts another. The line belongs to the second one, so that its marker stays visible.
        val opened = HashMap<Int, Int>()
        for (block in blocks) if (block.last > block.header) opened[block.header] = maxOf(opened[block.header] ?: 0, block.open)
        for (block in blocks) if ((opened[block.last] ?: -1) > block.close) block.last--
        val sorted = blocks.filter { it.last > it.header }.sortedWith(compareBy<Block> { it.header }.thenByDescending { it.last })
        val from = IntArray(sorted.size)
        val to = IntArray(sorted.size)
        val levels = IntArray(sorted.size)
        val outer = ArrayDeque<Int>()
        var count = 0
        var header = -1
        for (block in sorted) {
            if (block.header == header) continue
            while (outer.isNotEmpty() && outer.last() < block.header) outer.removeLast()
            // The first line under a header is a part of its block, so a header on the last line of another one is not inside.
            val last = minOf(block.last, outer.lastOrNull() ?: block.last)
            if (last <= block.header) continue
            header = block.header
            outer.addLast(last)
            from[count] = index.end(header)
            to[count] = index.end(last)
            levels[count++] = outer.size
        }
        return Folding(text, language, from.copyOf(count), to.copyOf(count), levels.copyOf(count))
    }

    /** Only a bracket at the first non-space position can introduce a section. */
    private fun sections() {
        var header = -1
        var populated = false
        fun finish(last: Int) {
            if (header >= 0 && populated)
                blocks += Block(header, index.starts[header], last, index.end(last))
        }
        for (line in 0 until index.lines) {
            var p = index.starts[line]
            val end = index.end(line)
            while (p < end && text[p].isWhitespace()) p++
            if (p == end) continue
            if (text[p] == '[') {
                var q = p + 1
                while (q < end && text[q] != ']') q++
                if (q < end && q > p + 1) {
                    finish(line - 1)
                    header = line
                    populated = false
                    continue
                }
            }
            populated = true
        }
        val last = index.lines - 1
        if (last >= 0) finish(if (last > 0 && index.starts[last] == text.length) last - 1 else last)
    }

    /** Closing brackets must have exactly the opening number of equals signs. */
    private fun lua() {
        val stack = ArrayDeque<Open>()
        var long: Open? = null
        var quote: Char? = null
        var skipSpaces = false
        for (line in 0 until index.lines) {
            var p = index.starts[line]
            val end = index.end(line)
            while (p < end) {
                val region = long
                if (region != null) {
                    if (text.startsWith(region.name, p)) {
                        if (region.line < line) blocks += Block(region.line, region.at, line, p)
                        p += region.name.length
                        long = null
                    } else p++
                    continue
                }
                val c = text[p]
                if (quote != null) {
                    if (skipSpaces && c.isWhitespace()) { p++; continue }
                    skipSpaces = false
                    p++
                    if (c == quote) quote = null
                    else if (c == '\\' && p < end) skipSpaces = text[p++] == 'z'
                    continue
                }
                if (c == '"' || c == '\'') { quote = c; p++; continue }
                val comment = text.startsWith("--", p)
                val at = p
                if (comment) p += 2
                if (p < end && text[p] == '[') {
                    val first = ++p
                    while (p < end && text[p] == '=') p++
                    if (p < end && text[p] == '[') {
                        long = Open(line, at, "]" + "=".repeat(p - first) + "]")
                        p++
                        continue
                    }
                }
                if (comment) break
                if (p != at) continue
                p++
                if (c.isLetterOrDigit() || c == '_') {
                    while (p < end && (text[p].isLetterOrDigit() || text[p] == '_')) p++
                    if (p - at !in 2..8) continue
                } else if (c !in "{}()") continue
                when (val word = text.substring(at, p)) {
                    "if", "do", "function" -> stack.addLast(Open(line, at, "end"))
                    "repeat" -> stack.addLast(Open(line, at, "until"))
                    "{" -> stack.addLast(Open(line, at, "}"))
                    "(" -> stack.addLast(Open(line, at, ")"))
                    "end", "until", "}", ")" -> {
                        // A bracket that is not closed yet does not take the blocks around it away.
                        if (word == "end" || word == "until") while (stack.lastOrNull()?.name.let { it == "}" || it == ")" }) stack.removeLast()
                        if (stack.lastOrNull()?.name != word) continue
                        val start = stack.removeLast()
                        if (start.line < line) blocks += Block(start.line, start.at, line, at)
                    }
                }
            }
            // Only a backslash immediately before the newline or a \z can continue a short string.
            if (quote != null && !skipSpaces) {
                var i = end
                while (i > index.starts[line] && text[i - 1] == '\\') i--
                if ((end - i) % 2 == 0) quote = null
            }
        }
    }

    private fun Char.isBrace() = this == '{' || this == '}' || kind == FoldKind.JSON && (this == '[' || this == ']')

    private fun paired() {
        val braces = ArrayDeque<Open>()
        val tags = ArrayDeque<Open>()
        for (line in 0 until index.lines) {
            val start = index.starts[line]
            val end = index.end(line)
            if ((start until end).none { text[it].isBrace() || kind == FoldKind.TAGS && (text[it] == '<' || text[it] == '>') }) continue
            val tokens = colors.tokens(line..line) ?: continue
            var next = 0
            var i = start
            while (i < end) {
                while (next < tokens.size && tokens[next].end <= i) next++
                val token = tokens.getOrNull(next)?.takeIf { it.start <= i }
                val look = token?.style?.name
                if (kind == FoldKind.TAGS && look?.startsWith("TAG") == true) { if (text[i] == '<' || text[i] == '>') tag(line, i, end, tags) }
                else if (text[i].isBrace() && (if (kind == FoldKind.TAGS) look != null && ("OPERATOR" in look || "SYMBOL" in look)
                        else look == null || NO_CODE.none { it in look })) brace(line, i, braces)
                i++
            }
        }
    }

    private fun brace(line: Int, at: Int, open: ArrayDeque<Open>) {
        val c = text[at]
        if (c == '{' || c == '[') open.addLast(Open(line, at, if (c == '{') "}" else "]"))
        else if (open.lastOrNull()?.name == c.toString()) open.removeLast().let { blocks += Block(it.line, it.at, line, at) }
    }

    /** The signs of blocks of an own language. Any closing one ends the last open block, as in Notepad++. */
    private fun marked() {
        val open = ArrayDeque<Open>()
        val lexer = colors.lexer as UdlLexer
        val nothing = Tokens(false)
        for (line in 0 until index.lines) {
            val start = index.starts[line]
            val end = index.end(line)
            if (end - start <= Highlighter.MAX_LINE) lexer.scan(text, start, end, colors.state(line), nothing) { at, sign ->
                if (sign != FoldSign.OPEN) open.removeLastOrNull()?.let { blocks += Block(it.line, it.at, line, at) }
                if (sign != FoldSign.CLOSE) open.addLast(Open(line, at, ""))
            }
        }
    }

    private var pending: Open? = null

    private fun tag(line: Int, at: Int, end: Int, open: ArrayDeque<Open>) {
        if (text[at] == '<') {
            pending = null
            val closes = text.getOrNull(at + 1) == '/'
            val from = at + if (closes) 2 else 1
            var to = from
            while (to < end && (text[to].isLetterOrDigit() || text[to] in "_:-.")) to++
            val name = text.substring(from, to).let { if (language == "xml") it else it.lowercase() }
            if (!closes) {
                if (name.isNotEmpty() && (language == "xml" || name !in VOID_TAGS)) pending = Open(line, at, name)
                return
            }
            // Elements such as p or li may be left without an end.
            val i = open.indexOfLast { it.name == name }
            if (i < 0) return
            while (open.size > i + 1) open.removeLast()
            open.removeLast().let { blocks += Block(it.line, it.at, line, at) }
        } else {
            if (text[at - 1] != '/') pending?.let(open::addLast)
            pending = null
        }
    }

    /** A block goes on while its lines stand further to the right than the header. Empty lines and comments do not count. */
    private fun indented() {
        class Header(val line: Int, val width: Int, var block: Boolean = false)
        val headers = ArrayDeque<Header>()
        var last = -1
        fun close(width: Int) {
            while (headers.isNotEmpty() && headers.last().width >= width)
                headers.removeLast().let { if (it.block) blocks += Block(it.line, index.starts[it.line], last, index.starts[last]) }
        }
        for (line in 0 until index.lines) {
            val start = index.starts[line]
            val end = index.end(line)
            var at = start
            var width = 0
            while (at < end && (text[at] == ' ' || text[at] == '\t')) width += if (text[at++] == '\t') 8 - width % 8 else 1
            if (at == end) continue
            if (language != "yaml" && line > 0 && colors.state(line) != 0) {
                // Inside a text over several lines.
                last = line
                continue
            }
            val look = colors.tokens(line..line)?.firstOrNull { it.end > at }?.takeIf { it.start <= at }?.style?.name
            if (look != null && "COMMENT" in look) continue
            close(width)
            headers.lastOrNull()?.block = true
            headers.addLast(Header(line, width))
            last = line
        }
        if (last >= 0) close(0)
    }
}
