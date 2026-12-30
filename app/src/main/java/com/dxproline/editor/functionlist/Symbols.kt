package com.dxproline.editor.functionlist

import com.dxproline.editor.utils.eachMatch

enum class SourceLanguage { C, CPP, CS, JAVA, JAVASCRIPT, PYTHON, PHP, KOTLIN, SQL, INI, BASH }
enum class Kind { CLASS, FUNCTION, SECTION }
data class Symbol(val name: String, val kind: Kind, val offset: Int, val line: Int, val column: Int,
                  val owner: String? = null)

internal class Locations(private val text: String) {
    private val starts = ArrayList<Int>()
    init {
        starts.add(0)
        text.forEachIndexed { i, c ->
            if (c == '\n' || c == '\r' && text.getOrNull(i+1) != '\n') starts.add(i+1)
        }
    }
    fun symbol(name: String, kind: Kind, pos: Int, owner: String? = null): Symbol {
        val n = starts.binarySearch(pos).let { if (it >= 0) it else -it-2 }
        return Symbol(name,kind,pos,n,pos-starts[n],owner)
    }
}

object Symbols {
    private const val ID = """[\p{L}_$][\p{L}\p{M}\p{N}_$]*+"""
    private val klass = Regex("""\b(?:enum\s++(?:class|struct)|record\s++(?:struct|class)|class|struct|interface|record|enum|object|trait|union)\s++($ID)""")
    private val python = Regex("""^\s*+(?:async\s++)?def\s++($ID)\s*+\(""")
    private val funStart = Regex("""\bfun\s++""")
    private val funName = Regex("""(?<![\p{L}\p{M}\p{N}_$])($ID|§[^§]+§)\s*+$""".replace('§',96.toChar()))

    private fun kotlinNames(line: String, emit: (name: String, at: Int) -> Unit) {
        funStart.eachMatch(line) { start ->
            var depth = 0
            var quoted = false
            val begin = start.end()
            for (i in begin until line.length) {
                val c = line[i]
                if (c.code == 96) quoted = !quoted
                if (quoted) continue
                when (c) {
                    '<' -> depth++
                    '>' -> if (depth > 0 && line.getOrNull(i-1) != '-') depth--
                    '{', ';', '=' -> break
                    '(' -> if (depth == 0) {
                        val match = funName.find(line.substring(begin,i))?.groups?.get(1)
                        if (match != null) emit(match.value,begin+match.range.first)
                        break
                    }
                }
            }
        }
    }
    private val function = Regex("""\bfunction\s*+[*&]?\s*+($ID)\s*+\(""")
    private val arrow = Regex("""\b(?:const|let|var)\s++($ID)\s*+=\s*+(?:async\s++)?(?:\([^)]*+\)|$ID)\s*+=>""")
    private val shell = Regex("""^\s*+(?:function\s++($ID)|($ID)\s*+\(\s*+\))""")
    private val section = Regex("""^\s*+\[([^\x5D]++)]""")
    private val sql = Regex("""(?i)\b(?:create(?:\s++or\s++(?:replace|alter))?|alter)\s++(?:function|proc(?:edure)?|trigger)\s++(?:if\s++not\s++exists\s++)?([\w\p{L}.\[\]"§]+)""".replace('§',96.toChar()))
    private val method = Regex("""(?<![\w$.\p{L}])($ID)\s*+\([^;{})]*+\)\s*+(?:const\s*+|noexcept\s*+|throws\s++[\w., ]++)?(?:\{|=>|$)""")
    private val blocked = setOf("if","while","for","catch","switch","when","return","using","new","lock","sizeof","super","this","async","await","function")

    fun scan(text: String, language: SourceLanguage): List<Symbol> {
        val loc = Locations(text)
        val out = ArrayList<Symbol>()
        val lexer = Mask(language)
        val cFamily = language in setOf(SourceLanguage.C,SourceLanguage.CPP,SourceLanguage.CS,SourceLanguage.JAVA)
        val pythonMode = language == SourceLanguage.PYTHON
        val classes = cFamily || pythonMode || language in setOf(SourceLanguage.JAVASCRIPT,SourceLanguage.PHP,SourceLanguage.KOTLIN)
        var start = 0
        while (start < text.length) {
            var end = start
            while (end < text.length && text[end] != '\n' && text[end] != '\r') end++
            val line = lexer.clean(text.substring(start,end))
            if (line.isNotBlank()) {
                fun find(pattern: Regex, kind: Kind = Kind.FUNCTION) {
                    pattern.eachMatch(line) { match ->
                        val group = if (match.start(1) >= 0) 1 else 2
                        val name = match.group(group) ?: return@eachMatch
                        val first = match.start(group)
                        if (pattern === method) {
                            if (name in blocked) return@eachMatch
                            val prefix = line.substring(maxOf(0,first-32),first).trimEnd()
                            if (prefix.endsWith("new") || prefix.endsWith("return") || prefix.endsWith("class")) return@eachMatch
                            if (!match.group().endsWith("{") && !match.group().endsWith("=>")) {
                                var p = end
                                while (p < text.length && text[p].isWhitespace()) p++
                                if (text.getOrNull(p) != '{') return@eachMatch
                            }
                        }
                        val pos = start+first
                        out += loc.symbol(name,kind,pos)
                    }
                }
                if (classes) find(klass,Kind.CLASS)
                when (language) {
                    SourceLanguage.PYTHON -> find(python)
                    SourceLanguage.PHP -> find(function)
                    SourceLanguage.JAVASCRIPT -> { find(function); find(arrow); find(method) }
                    SourceLanguage.KOTLIN -> kotlinNames(line) { name, at -> out += loc.symbol(name,Kind.FUNCTION,start+at) }
                    SourceLanguage.SQL -> find(sql)
                    SourceLanguage.INI -> find(section,Kind.SECTION)
                    SourceLanguage.BASH -> find(shell)
                    else -> find(method)
                }
            }
            start = end+1
            if (text.getOrNull(end)=='\r' && text.getOrNull(start)=='\n') start++
        }
        return out.sortedBy { it.offset }.distinctBy { it.offset }
    }

    private class Mask(lang: SourceLanguage) {
        private val hash = lang in setOf(SourceLanguage.BASH,SourceLanguage.PYTHON,SourceLanguage.PHP)
        private val slash = lang !in setOf(SourceLanguage.BASH,SourceLanguage.PYTHON,SourceLanguage.SQL)
        private val sql = lang == SourceLanguage.SQL
        private val ini = lang == SourceLanguage.INI
        private val triples = lang == SourceLanguage.KOTLIN || lang == SourceLanguage.PYTHON
        private val ticks = lang == SourceLanguage.JAVASCRIPT
        private var stop = ""
        fun clean(s: String): String {
            if (ini) return s
            val a = s.toCharArray()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (stop.isNotEmpty()) {
                    if (s.startsWith(stop,i)) {
                        repeat(stop.length) { a[i++] = ' ' }
                        stop = ""
                    } else {
                        a[i++] = ' '
                        if (c == '\\' && stop.length == 1 && i < a.size) a[i++] = ' '
                    }
                    continue
                }
                if (hash && c == '#' || slash && s.startsWith("//",i) || sql && s.startsWith("--",i)) {
                    a.fill(' ',i)
                    break
                }
                stop = when {
                    (slash || sql) && s.startsWith("/*",i) -> "*/"
                    triples && (c == '"' || c == '\'') && s.getOrNull(i+1)==c && s.getOrNull(i+2)==c -> s.substring(i,i+3)
                    c == '\'' || (!sql && c == '"') || ticks && c.code == 96 -> c.toString()
                    else -> { i++; continue }
                }
                repeat(stop.length) { a[i++] = ' ' }
            }
            if (stop.length == 1 && stop[0].code != 96) stop = ""
            return a.concatToString()
        }
    }
}
