package com.dxproline.editor.ui.editor

import com.dxproline.editor.syntax.Tokens
import com.dxproline.editor.syntax.isWordPart
import com.dxproline.editor.syntax.lineIndexOf
import com.dxproline.editor.syntax.matchPart

/** Finds the blocks of languages where words open and close them. The words count only outside texts and comments, which the colors know. */
internal abstract class WordFolds(protected val index: LineIndex, private val colors: Highlighter, private val add: (header: Int, open: Int, last: Int, close: Int) -> Unit) {
    private class Open(val line: Int, val at: Int, val closing: String)

    protected val text = index.text
    protected var line = 0
    protected var end = 0
    private val stack = ArrayDeque<Open>()
    private val counts = HashMap<String, Int>()
    /** An open heredoc and the state of the lexer in it. */
    private var here: Open? = null
    private var hereState = 0
    /** A list of words in brackets. */
    private var list: Open? = null

    protected val depth get() = stack.size
    protected val top get() = stack.lastOrNull()?.closing
    protected fun isOpen(closing: String) = (counts[closing] ?: 0) > 0

    protected fun open(closing: String, at: Int, header: Int = line) {
        stack.addLast(Open(header, at, closing))
        counts[closing] = (counts[closing] ?: 0) + 1
    }

    private fun pop() = stack.removeLast().also { counts[it.closing] = counts.getValue(it.closing) - 1 }

    /** Ends the last block of this kind. Those inside it have no end, for example while the code is being written. */
    protected fun close(closing: String, at: Int) {
        if (!isOpen(closing)) return
        while (top != closing) pop()
        pop().let { add(it.line, it.at, line, at) }
    }

    /** A bracket that does not fit does not take away the outer blocks. */
    protected fun closeBracket(closing: String, at: Int) = if (top == closing) close(closing, at) else Unit

    protected fun closeAll() {
        stack.clear()
        counts.clear()
    }

    /** All of these return where to read on. */
    protected abstract fun word(at: Int, to: Int): Int
    protected abstract fun sign(at: Int): Int
    /** A text, a regular expression or the start of a heredoc. */
    protected abstract fun value()
    protected open fun startLine() = Unit
    protected open fun endLine() = Unit
    /** The first place of the line that is read. */
    protected open fun codeFrom(start: Int) = start
    protected open fun wordEnd(from: Int): Int {
        var i = from
        while (i < end && text[i].isWordPart()) i++
        return i
    }

    fun find() {
        while (line < index.lines) {
            val start = index.starts[line]
            end = index.end(line)
            if (here != null) document(start) else if (end - start <= Highlighter.MAX_LINE) read(start)
            line++
        }
    }

    private fun nextState() = if (line + 1 < index.lines) colors.state(line + 1)
        else colors.lexer.line(text, index.starts[line], end, colors.state(line), Tokens(false))

    /** The line with the last word is the first one after which the lexer is out of the document. */
    private fun document(start: Int) {
        if (nextState() == hereState) return
        here?.let { add(it.line, it.at, line, start) }
        here = null
    }

    private fun read(start: Int) {
        val tokens = colors.tokens(line..line) ?: return
        startLine()
        var next = 0
        var i = codeFrom(start)
        while (i < end) {
            if (text[i] == ' ' || text[i] == '\t') { i++; continue }
            while (next < tokens.size && tokens[next].end <= i) next++
            val token = tokens.getOrNull(next)?.takeIf { it.start <= i }
            val look = token?.style?.name
            if (look != null && NO_CODE.any { it in look }) {
                val more = token.end == end && nextState() != 0
                list?.let { if (!more) { add(it.line, it.at, line, token.end - 1); list = null } }
                if (more && text[i] == '%' && i + 1 < end && text[i + 1] in "wWiI") list = Open(line, i, "")
                if (text.startsWith("<<", i) && (i > start || colors.state(line) == 0) && nextState() != 0) {
                    here = Open(line, i, "")
                    hereState = nextState()
                }
                if ("COMMENT" !in look && "POD" !in look) value()
                i = token.end
                continue
            }
            val to = wordEnd(i)
            i = if (to > i) word(i, to) else sign(i)
        }
        endLine()
    }
}

/** The words if, case and do, braces and heredocs of a shell. The words count only where a command may start. */
internal class ShellFolds(index: LineIndex, colors: Highlighter, add: (Int, Int, Int, Int) -> Unit) : WordFolds(index, colors, add) {
    private var command = true
    private var joined = false
    /** After "for name" and "function name" and after a bracket the body may follow at once. */
    private var names = 0
    private var bracket = false

    override fun startLine() {
        if (!joined) command = true
        joined = false
        names = 0
        bracket = false
    }

    override fun value() { command = false; names = 0; bracket = false }

    override fun wordEnd(from: Int): Int {
        var i = from
        while (i < end && !text[i].isWhitespace() && text[i] !in ";&|()<>`\"'") i += if (text[i] == '\\') 2 else 1
        return minOf(i, end)
    }

    override fun word(at: Int, to: Int): Int {
        if (text[to - 1] == '\\' && to == end) joined = true
        if (joined && to == at + 1) return to
        val word = if (to - at <= 8 && (to == end || text[to] !in "\"'`")) text.substring(at, to) else ""
        val body = command || names == 1 || bracket
        // In case the same word can be one of the patterns.
        val pattern = top == "esac" && word != "esac" && (to until end).firstOrNull { !text[it].isWhitespace() }.let { it != null && text[it] in ")|" }
        val free = command && !pattern
        command = free
        if (names > 0) names--
        bracket = false
        when {
            free && word == "if" -> open("fi", at)
            free && word == "case" -> { open("esac", at); command = false }
            free && (word == "for" || word == "select" || word == "function") -> { names = 2; command = false }
            free && (word == "fi" || word == "esac" || word == "done" || word == "}") -> close(word, at)
            body && !pattern && word == "do" -> { open("done", at); command = true }
            body && !pattern && word == "{" -> { open("}", at); command = true }
            word !in BEFORE -> command = false
        }
        return to
    }

    override fun sign(at: Int): Int {
        names = 0
        bracket = text[at] == ')'
        command = text[at] in ";&|(`" || bracket && top == "esac"
        return at + 1
    }

    private companion object {
        /** After them another command starts. */
        val BEFORE = setOf("then", "else", "elif", "while", "until", "!", "time")
    }
}

internal class RubyFolds(index: LineIndex, colors: Highlighter, add: (Int, Int, Int, Int) -> Unit) : WordFolds(index, colors, add) {
    /** After a value if, unless, while and until only add a condition to it. */
    private var valued = false
    /** The do of a loop belongs to its while, until or for. */
    private var loop = false
    private var goesOn = false
    private var joined = false
    private var ended = false
    /** A dot at the end of a line belongs to the name on the next one. */
    private var dotted = false
    private var nameEnd = -1

    override fun startLine() {
        if (!joined) valued = false
        joined = false
        if (!goesOn) loop = false
        goesOn = false
        val start = index.starts[line]
        if (end - start == 7 && text.startsWith("__END__", start)) ended = true
    }

    override fun codeFrom(start: Int) = if (ended) end else start

    override fun value() { valued = true; goesOn = false; dotted = false }

    override fun wordEnd(from: Int): Int {
        val to = super.wordEnd(from)
        return if (to in (from + 1)..<end && text[to] in "?!" && text.getOrNull(to + 1) != '=') to + 1 else to
    }

    override fun word(at: Int, to: Int): Int {
        val before = if (at > index.starts[line]) text[at - 1] else ' '
        // A method, a symbol, a variable or a key of a hash can have the name of a keyword.
        val name = before in ".:@$" || dotted || to < end && text[to] == ':' && text.getOrNull(to + 1) != ':'
        val word = if (name || to - at > 6) "" else text.substring(at, to)
        val was = valued
        if (before == ':') nameEnd = to
        dotted = false
        goesOn = false
        valued = false
        when (word) {
            "class", "module", "begin", "case" -> open("end", at)
            "for" -> { open("end", at); loop = true }
            "if", "unless" -> if (!was) open("end", at)
            "while", "until" -> if (!was) { open("end", at); loop = true }
            "do" -> if (loop) loop = false else open("end", at)
            "end" -> { close("end", at); valued = true }
            "def" -> return definition(at, to)
            "and", "or", "not" -> goesOn = true
            "then", "else", "elsif", "when", "in", "ensure", "rescue" -> Unit
            else -> valued = true
        }
        return to
    }

    /** A method. def name(...) = value has no end. */
    private fun definition(at: Int, from: Int): Int {
        val name = NAME.matchPart(text, from, end)
        var i = from + (name?.value?.length ?: 0)
        val after = i
        while (i < end && text[i].isWhitespace()) i++
        if (i < end && text[i] == '(') {
            var brackets = 0
            do { if (text[i] == '(') brackets++ else if (text[i] == ')') brackets-- } while (++i < end && brackets > 0)
            while (i < end && text[i].isWhitespace()) i++
        }
        if (name != null && i > after && i < end && text[i] == '=' && text.getOrNull(i + 1).let { it == null || it !in "=~>" }) return i + 1
        open("end", at)
        return after
    }

    override fun sign(at: Int): Int {
        val c = text[at]
        val was = valued
        goesOn = c in "&|,(+-*/=<>.!\\"
        dotted = c == '.' && (at == index.starts[line] || text[at - 1] != '.')
        valued = false
        when (c) {
            '(' -> open(")", at)
            '[' -> open("]", at)
            '{' -> open("}", at)
            ')', ']', '}' -> { closeBracket(c.toString(), at); valued = true }
            ';' -> loop = false
            // Variables named by a sign and symbols made of signs are values.
            '$' -> { valued = true; return if (at + 1 < end && !text[at + 1].isWordPart()) at + 2 else at + 1 }
            ':' -> SYMBOL.matchPart(text, at, end)?.takeIf { at == 0 || text[at - 1] != ':' }?.let { valued = true; return at + it.value.length }
            '\\' -> if (at + 1 == end) { joined = true; valued = was }
            // The name of a symbol or a method that sets a value, for example :name=
            '=' -> if (at == nameEnd) valued = true
        }
        return at + 1
    }

    private companion object {
        val SYMBOL = Regex(":(?:\\[]=?|[+\\-!~]@|\\*\\*|<=>|===?|=~|![=~]|<<|>>|[<>]=|[-+*/%<>&|^`!~])")
        val NAME = Regex("[ \\t]+(?:[\\p{L}_][\\p{L}\\p{N}_]*\\.)?(?:[\\p{L}_][\\p{L}\\p{N}_]*(?:[?!]|=(?![=~>]))?|\\[]=?|[+\\-!~]@|\\*\\*|<=>|===?|=~|![=~]|<<|>>|[<>]=|[-+*/%<>&|^`!~])")
    }
}

/** Blocks of procedures, brackets and case. */
internal class SqlFolds(index: LineIndex, colors: Highlighter, add: (Int, Int, Int, Int) -> Unit) : WordFolds(index, colors, add) {
    /** A new statement may start here. In other places IF is a function or a part of IF EXISTS. */
    private var statement = true
    private class Condition(val line: Int, val at: Int, val depth: Int, val kind: String)
    /** IF waits for THEN and WHILE for DO. Without that word it has no end of its own. */
    private var waiting: Condition? = null

    override fun value() { statement = false }

    /** The next word of the line in lower case. Empty before another sign, null at the end of the line. */
    private fun after(from: Int): Pair<String, Int>? {
        val start = (from until end).firstOrNull { !text[it].isWhitespace() } ?: return null
        val to = wordEnd(start)
        return text.substring(start, to).lowercase() to to
    }

    override fun word(at: Int, to: Int): Int {
        val word = if (to - at > 6 || at > 0 && text[at - 1] in ".@#") "" else text.substring(at, to).lowercase()
        val first = statement
        statement = false
        when (word) {
            "begin" -> {
                val alone = (to until end).firstOrNull { !text[it].isWhitespace() }.let { it != null && text[it] == ';' }
                if (!alone && after(to)?.first !in TRANSACTION) { open("end", at); statement = true }
            }
            "case" -> open("end", at)
            "if", "while" -> if (first) waiting = Condition(line, at, depth, word)
            "then", "do" -> {
                val from = waiting?.takeIf { it.depth == depth && (it.kind == "if") == (word == "then") }
                if (from != null) { open(from.kind, from.at, from.line); waiting = null }
                statement = true
            }
            "loop" -> { open("loop", at); statement = true }
            "repeat" -> if (first && after(to)?.first != "") { open("repeat", at); statement = true }
            "endif" -> close("if", at)
            "end" -> return end(at, to)
            "else", "as", "is" -> statement = true
            "go" -> if (text.substring(index.starts[line], end).trim().length == 2) closeAll()
        }
        return to
    }

    /** END IF and others belong to their own blocks, a mere END to BEGIN and CASE. */
    private fun end(at: Int, to: Int): Int {
        val next = after(to) ?: return to.also { close("end", at) }
        val (word, last) = next
        when (word) {
            in TRANSACTION -> return last
            "case" if isOpen("end") -> { close("end", at); return last }
            in KINDS -> {
                if (isOpen(word)) { close(word, at); return last }
                // IF without THEN, as if it was not finished yet. In Transact-SQL a new statement may follow END.
                if (after(last).let { it == null || it.first.isEmpty() }) return last
            }
        }
        close("end", at)
        return to
    }

    override fun sign(at: Int): Int {
        val c = text[at]
        statement = c in ";$" || c == ':' && text.getOrNull(at + 1) != '=' || c == '>' && at > 0 && text[at - 1] == '>'
        when (c) {
            ';' -> waiting = null
            '(' -> open(")", at)
            ')' -> closeBracket(")", at)
            // A name in brackets may be a keyword.
            '[' -> return text.lineIndexOf(']', at, end).let { if (it in at until end) it + 1 else at + 1 }
        }
        return at + 1
    }

    private companion object {
        val TRANSACTION = setOf("tran", "transaction", "work", "distributed", "deferred", "immediate", "exclusive", "concurrent", "isolation", "read", "dialog", "conversation")
        val KINDS = setOf("if", "loop", "while", "repeat")
    }
}
