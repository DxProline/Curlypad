package com.dxproline.editor.autocomplete

import com.dxproline.editor.syntax.syntaxOf

data class Suggestions(val from: Int, val to: Int, val words: List<Keyword>)
data class ParameterHint(val signature: Signature, val active: String?)
data class CallTip(val function: String, val openOffset: Int, val parameter: Int,
                   val hints: List<ParameterHint>, val truncatedContext: Boolean)

/** One immutable search index per dictionary. All positions are UTF-16. */
class CompletionIndex(dictionary: Dictionary) {
    private val env = dictionary.environment
    val open get() = env.open
    val separator get() = env.separator
    private val language = dictionary.language.trim().lowercase()
    private val syntax = syntaxOf(language)
    private val defaultLines = when (language) {
        "ini", "props" -> listOf(";", "#", "!")
        else -> syntax.comments
    }
    private val order = Comparator<String> { a,b -> a.compareTo(b,env.ignoreCase) }
    private val words = dictionary.words.sortedWith { a,b -> order.compare(a.name,b.name) }

    private fun lowerBound(prefix: String): Int {
        var lo = 0
        var hi = words.size
        while (lo < hi) {
            val mid = (lo+hi) ushr 1
            if (order.compare(words[mid].name,prefix)<0) lo = mid+1 else hi = mid
        }
        return lo
    }
    fun prefix(prefix: String, limit: Int = 40): List<Keyword> {
        require(limit in 0..1000)
        val out = ArrayList<Keyword>()
        var i = lowerBound(prefix)
        while (i < words.size && out.size < limit) {
            val word = words[i++]
            if (!word.name.startsWith(prefix,env.ignoreCase)) break
            out.add(word)
        }
        return out
    }

    private fun checkCaret(text: String, caret: Int) {
        require(caret in 0..text.length && !(caret in 1 until text.length &&
            text[caret-1].isHighSurrogate() && text[caret].isLowSurrogate()))
    }

    private fun wordStart(text: String, caret: Int, floor: Int): Int {
        var i = caret
        while (i > floor) {
            val c = text.codePointBefore(i)
            val word = Character.isLetterOrDigit(c) || c == '_'.code ||
                // A sign that only chooses the look of an emoji is no accent.
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() && c !in 0xFE00..0xFE0F ||
                env.extra.indexOf(String(Character.toChars(c))) >= 0
            if (!word) break
            i -= Character.charCount(c)
        }
        return i.coerceAtLeast(floor)
    }

    fun suggest(text: String, caret: Int, limit: Int = 40): Suggestions {
        checkCaret(text,caret)
        val start = wordStart(text,caret,0)
        val found = if (start == caret) emptyList() else prefix(text.substring(start,caret),limit)
        return Suggestions(start,caret,found)
    }

    private data class Frame(val close: Char, val start: Int, var parameter: Int = 0, var statements: Boolean = false)
    private fun hintFor(text: String, frame: Frame, floor: Int): CallTip? {
        var end = frame.start
        while (end > floor && text[end-1].isWhitespace()) end--
        val start = wordStart(text,end,floor)
        if (start == end || start == floor && floor > 0) return null
        val name = text.substring(start,end)
        var i = lowerBound(name)
        val hints = mutableListOf<ParameterHint>()
        while (i < words.size && order.compare(words[i].name,name)==0) {
            for (s in words[i++].signatures) {
                val active = if (s.incomplete) null else s.parameters.getOrNull(frame.parameter)
                hints += ParameterHint(s,active)
            }
        }
        if (hints.isEmpty()) return null
        return CallTip(name,frame.start,frame.parameter,hints,floor > 0)
    }

    /** Bounded scan to caret. Unknown nested calls still protect outer separators. */
    fun hint(
        text: String, caret: Int, context: Int = 65536,
        lineComments: List<String> = defaultLines,
        blockComment: Pair<String, String>? = syntax.blocks.firstOrNull()
    ): CallTip? {
        checkCaret(text,caret)
        require(context in 1..1048576)
        fun valid(marker: String) = marker.isNotEmpty() && '\r' !in marker && '\n' !in marker
        require(lineComments.all(::valid))
        if (blockComment != null) require(valid(blockComment.first) && valid(blockComment.second))
        fun at(pos: Int, marker: String) =
            marker.length <= caret-pos && text.startsWith(marker,pos)
        var floor = maxOf(0,caret-context)
        if (floor in 1 until text.length && text[floor].isLowSurrogate()) floor++
        val stack = java.util.ArrayDeque<Frame>()
        var quote: Char? = null
        var blockEnd: String? = null
        var i = floor
        while (i < caret) {
            val pos = i
            val c = text[i++]
            val closing = blockEnd
            when {
                closing != null -> if (at(pos,closing)) {
                    i = pos + closing.length
                    blockEnd = null
                }
                quote != null -> when {
                    c == quote -> quote = null
                    (c == '\r' || c == '\n') && quote.code != 96 -> quote = null
                    c == '\\' && i < caret && text[i] != '\r' && text[i] != '\n' -> i++
                }
                // A block opener can share its prefix with a line marker (Lua).
                blockComment != null && at(pos,blockComment.first) -> {
                    i = pos + blockComment.first.length
                    blockEnd = blockComment.second
                }
                lineComments.any { at(pos,it) } -> {
                    while (i < caret && text[i] != '\n' && text[i] != '\r') i++
                }
                c == env.open -> stack.push(Frame(env.close,pos))
                c == env.close -> if (stack.peek()?.close==c) stack.pop() else stack.clear()
                c == env.terminal -> {
                    // It ends what is inside the nearest block, for example a lambda, not the call around it.
                    while (stack.isNotEmpty() && stack.peek()?.close != '}') stack.pop()
                    stack.peek()?.statements = true
                }
                c == env.separator -> stack.peek()?.let { if (it.close == env.close) it.parameter++ }
                c == '"' || c == '\'' || c.code==96 -> quote = c
                c == '(' -> stack.push(Frame(')',pos))
                c == '[' -> stack.push(Frame(']',pos))
                c == '{' -> stack.push(Frame('}',pos))
                c == ')' || c == ']' || c == '}' -> if (stack.peek()?.close==c) stack.pop() else stack.clear()
            }
        }
        for (frame in stack) {
            // Between the statements of a lambda, the call around it needs no hint.
            if (frame.statements) break
            if (frame.close == env.close) hintFor(text,frame,floor)?.let { return it }
        }
        return null
    }
}
