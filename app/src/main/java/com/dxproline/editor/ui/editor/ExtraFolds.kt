package com.dxproline.editor.ui.editor

import com.dxproline.editor.syntax.matchPart
import com.dxproline.editor.utils.eachMatch

/** Single forward scan. Never pass the document to a regular expression. */
internal class ExtraFolds(
    private val index: LineIndex,
    private val language: String,
    private val add: (Int, Int, Int, Int) -> Unit
) {
    private class Start(val line: Int, val at: Int, val tag: String)
    private val stack = ArrayDeque<Start>()
    private val waiting = HashMap<String, Int>()
    private val headings = ArrayDeque<Pair<Int, Int>>()
    private var line = 0
    private var at = 0
    private var sectionBody = false

    private fun open(tag: String) {
        if (stack.size >= 4096) return
        stack.addLast(Start(line, at, tag))
        waiting[tag] = (waiting[tag] ?: 0) + 1
    }

    private fun pop(): Start {
        val top = stack.removeLast()
        waiting[top.tag] = (waiting[top.tag] ?: 1) - 1
        return top
    }

    private fun forget() {
        stack.clear()
        waiting.clear()
    }

    /** An inner start without its end must not keep the outer block open. */
    private fun close(tag: String? = null) {
        if (stack.isEmpty() || tag != null && (waiting[tag] ?: 0) == 0) return
        var top = pop()
        while (tag != null && top.tag != tag) top = pop()
        if (line > top.line) add(top.line, top.at, line, at)
    }

    private fun heading(level: Int) {
        while (headings.isNotEmpty() && headings.last().second >= level) {
            val first = headings.removeLast().first
            if (line > first + 1 && (sectionBody || headings.isNotEmpty())) {
                add(first, index.starts[first], line - 1, index.end(line - 1))
            }
        }
        if (level > 0) headings.addLast(line to level)
        sectionBody = headings.size > 1
    }

    private val mask = CodeMask(language)
    private val tokens = Regex("""[a-z_][a-z_0-9]*|[0-9]+|[^\s]""")
    private val words = ArrayList<String>()
    private val positions = ArrayList<Int>()
    private fun word(i: Int) = words.getOrNull(i).orEmpty()

    fun find() {
        for (row in 0 until index.lines) {
            line = row
            at = index.starts[line]
            val end = index.end(row)
            if (end <= at || end - at > Highlighter.MAX_LINE) continue
            val raw = index.text.substring(at, end)
            val code = mask.clean(raw)
            if (code.isBlank()) continue
            val text = code.trimStart()
            // Letter by letter: lowercase() makes some letters longer and moves all positions after them.
            val lower = String(CharArray(text.length) { text[it].lowercaseChar() })
            words.clear()
            positions.clear()
            tokens.eachMatch(lower) {
                words.add(it.group())
                positions.add(it.start() + index.starts[row] + code.length - text.length)
            }
            if (words.isEmpty()) continue
            at = positions.first()
            when (language) {
                "toml" -> toml(lower)
                "vb", "autoit" -> basic()
                "pascal", "inno" -> pascal(lower)
                "latex" -> latex(text)
                "diff" -> diff(text)
                "matlab", "fortran", "fortran77" -> scientific()
                "verilog", "vhdl" -> hardware()
                "lisp", "postscript" -> delimited()
                "erlang", "haskell" -> functional(code)
                "asm" -> assembly()
                "cobol" -> cobol()
            }
        }
        line = index.lines
        finishLayout(-1)
        heading(0)
    }

    private fun toml(text: String) {
        if (stack.isEmpty() && text.startsWith('[') && text.trimEnd().endsWith(']') &&
            text.startsWith("[[") == text.trimEnd().endsWith("]]")) {
            heading(1)
            return
        }
        sectionBody = true
        for (i in words.indices) {
            at = positions[i]
            when (word(i)) {
                "[" -> open("]")
                "{" -> open("}")
                "]", "}" -> close(word(i))
            }
        }
    }

    private val modifiers = setOf("public", "private", "friend", "protected", "static", "shared", "async",
        "overrides", "overridable", "partial", "readonly", "writeonly", "default", "iterator", "notinheritable")

    private fun basic() {
        var i = 0
        while (word(i) in modifiers) i++
        val command = word(i)
        when (command) {
            "#" -> when (word(i + 1)) {
                "region" -> open("region")
                "endregion", "end" -> close("region")
            }
            "end" -> close(word(i + 1))
            "next" -> close("for")
            "loop", "until" -> close("do")
            "wend" -> close("while")
            "if" -> {
                if (words.last() == "then") open("if")
                else if (words.size == 1 && language == "vb") open("if")
            }
            "endif", "endfunc", "endselect", "endswitch", "endwith" -> close(command.drop(3))
            "sub", "function", "class", "interface", "module", "type", "structure", "namespace", "enum",
            "try", "with", "using", "select", "do", "for", "while", "func", "switch", "synclock" -> open(command)
            "property" -> if (word(i + 1) in listOf("get", "set", "let") || words.size > i + 2 && "=" !in words) open(command)
        }
    }

    private var codeSection = language == "pascal"

    private fun pascal(text: String) {
        if (language == "inno") {
            if (text.startsWith('[') && text.trimEnd().endsWith(']')) {
                forget()
                heading(1)
                codeSection = text.trimEnd() == "[code]"
                return
            }
            sectionBody = true
            if (!codeSection) return
        }
        for (i in words.indices) {
            at = positions[i]
            when (word(i)) {
                "begin", "try", "asm" -> open("end")
                "record" -> open("record")
                "case" -> if (stack.lastOrNull()?.tag != "record") open("end")
                "class", "object" -> if (word(i - 1) == "=" && word(i + 1) != ";" && word(i + 1) != "of") open("end")
                "repeat" -> open("until")
                "until" -> close("until")
                "end" -> if (stack.lastOrNull()?.tag == "record") close("record") else close("end")
            }
        }
    }

    // Android wants the brackets escaped, a computer does not.
    private val command = Regex("""\\(begin|end)\s*\{([^\{\}\s]{1,128})\}|\\([a-zA-Z]+)""")
    private val headingsTex = listOf("part", "chapter", "section", "subsection", "subsubsection", "paragraph")
    private var verbatim = ""

    private fun latex(text: String) {
        var i = 0
        while (i < text.length) {
            if (verbatim.isNotEmpty()) {
                if (!text.startsWith("\\end{$verbatim}", i)) return
                verbatim = ""
            }
            if (text[i] == '%') break
            if (text[i] != '\\') { i++; continue }
            val match = command.matchPart(text, i, text.length)
            if (match == null) { i += 2; continue }
            at = index.starts[line] + i
            i += match.value.length
            val env = match.groupValues[2]
            when (match.groupValues[1]) {
                "begin" -> {
                    open(env)
                    if (env == "verbatim" || env == "verbatim*" || env == "lstlisting" || env == "minted" || env == "comment") {
                        verbatim = env
                        return
                    }
                }
                "end" -> {
                    if (env == "document") heading(0)
                    close(env)
                }
                else -> {
                    val name = match.groupValues[3]
                    val level = headingsTex.indexOf(name) + 1
                    if (level > 0) heading(level)
                    if (name == "verb") {
                        if (text.getOrNull(i) == '*') i++
                        val marker = text.getOrNull(i) ?: return
                        i = text.indexOf(marker, i + 1) + 1
                        if (i == 0) return
                    }
                }
            }
        }
        sectionBody = true
    }

    private var gitHeader = false
    private var inHunk = false

    private fun diff(text: String) {
        if (index.text[index.starts[line]].isWhitespace()) {
            sectionBody = true
            return
        }
        when {
            text.startsWith("diff ") || text.startsWith("Index: ") -> {
                heading(1)
                gitHeader = true
                inHunk = false
            }
            text.startsWith("--- ") && line + 1 < index.lines &&
                index.text.startsWith("+++ ", index.starts[line + 1]) -> {
                if (!gitHeader || inHunk) heading(1)
                gitHeader = false
                inHunk = false
            }
            text.startsWith("@@ ") || text.startsWith("@@@ ") || text.startsWith("***************") -> {
                heading(2)
                inHunk = true
            }
            else -> sectionBody = true
        }
    }

    private val matlabOpen = setOf("function", "if", "for", "parfor", "while", "switch", "try", "classdef",
        "methods", "properties", "events", "enumeration", "spmd", "arguments")
    private val fortranOpen = setOf("program", "module", "submodule", "subroutine", "function", "interface",
        "block", "associate", "critical", "enum", "select", "do", "team")

    private fun scientific() {
        if (language == "matlab") {
            val head = word(0)
            if (head == "end" || head == "endfunction" || head == "endif") close()
            else if (head in matlabOpen && words.last() != "end" &&
                !(word(words.size - 2) == "end" && words.last() == ";")) open(head)
            return
        }
        var i = 0
        if (word(0).firstOrNull()?.isDigit() == true) {
            while (stack.lastOrNull()?.tag == word(0)) close()
            i++
        }
        if (word(i + 1) == ":") i += 2
        val head = word(i)
        when {
            head == "end" -> close()
            head.startsWith("end") && head.drop(3) in fortranOpen + listOf("if", "type", "where", "forall") -> close()
            head == "if" && words.last() == "then" -> open("if")
            head == "do" -> open(word(i + 1).takeIf { it.firstOrNull()?.isDigit() == true } ?: "do")
            head == "type" && word(i + 1) != "(" && word(i + 1) != "is" -> open(head)
            head == "module" && word(i + 1) == "procedure" -> return
            head in fortranOpen || "function" in words || "subroutine" in words -> open(head)
            (head == "where" || head == "forall") && words.last() == ")" -> open(head)
        }
    }

    private val verilogEnds = mapOf("module" to "endmodule", "macromodule" to "endmodule",
        "begin" to "end", "case" to "endcase", "casex" to "endcase", "casez" to "endcase",
        "generate" to "endgenerate", "fork" to "join", "task" to "endtask", "function" to "endfunction",
        "class" to "endclass", "interface" to "endinterface", "package" to "endpackage",
        "primitive" to "endprimitive", "specify" to "endspecify", "covergroup" to "endgroup")

    private fun hardware() {
        if (language == "verilog") {
            for (i in words.indices) {
                at = positions[i]
                val key = word(i)
                if (word(i - 1) == "$" || word(i - 1) == "extern") continue
                val end = verilogEnds[key]
                if (end != null) open(end)
                else if (key == "join_any" || key == "join_none") close("join")
                else close(key)
            }
            return
        }
        var i = if (word(1) == ":") 2 else 0
        if (word(i) == "postponed" || word(i) == "pure" || word(i) == "impure") i++
        val key = word(i)
        when {
            key == "end" -> close()
            key == "entity" && word(i + 2) != "is" -> return
            key == "if" && "then" in words -> open("if")
            key == "case" && "is" in words -> open("case")
            "generate" in words -> open("generate")
            "loop" in words -> open("loop")
            key == "type" && "record" in words -> open("record")
            (key == "function" || key == "procedure") && "is" in words -> open(key)
            key in listOf("entity", "architecture", "process", "block", "package", "component", "configuration") -> open(key)
        }
    }

    private fun delimited() {
        var i = 0
        while (i < words.size) {
            at = positions[i]
            val x = word(i)
            val pair = language == "postscript" && (x == "<" || x == ">") && word(i + 1) == x
            when {
                pair && x == "<" -> open(">>")
                pair -> close(">>")
                x == "(" -> open(")")
                x == "[" -> open("]")
                x == "{" -> open("}")
                x == ")" || x == "]" || x == "}" -> close(x)
            }
            i += if (pair) 2 else 1
        }
    }

    private val layout = ArrayDeque<Pair<Int, Int>>()
    private var previousCode = -1
    private var previousIndent = -1
    private var mayIndent = false

    private fun functional(code: String) {
        if (language == "erlang") {
            for (i in words.indices) {
                at = positions[i]
                when (val key = word(i)) {
                    "case", "begin", "if", "receive", "try", "maybe" -> open("end")
                    "fun" -> if (word(i + 1) == "(" || word(i + 2) == "(") open("end")
                    "end" -> close(key)
                }
            }
            return
        }
        var indent = 0
        for (c in code) {
            if (!c.isWhitespace()) break
            indent += if (c == '\t') 8 - indent % 8 else 1
        }
        finishLayout(indent)
        if (mayIndent && indent > previousIndent) layout.addLast(previousCode to previousIndent)
        previousCode = line
        previousIndent = indent
        mayIndent = words.last() in listOf("where", "do", "of", "let", "=", ">", "then", "else") ||
            "where" in words || word(0) == "let"
        for (i in words.indices) {
            at = positions[i]
            when (word(i)) {
                "{" -> open("}")
                "}" -> close("}")
            }
        }
    }

    private fun finishLayout(indent: Int) {
        while (layout.isNotEmpty() && layout.last().second >= indent) {
            val head = layout.removeLast().first
            if (previousCode > head) add(head, index.starts[head], previousCode, index.end(previousCode))
        }
    }

    private fun assembly() {
        val i = if (word(0) == "." || word(0) == "%") 1 else 0
        val directive = word(i)
        when {
            word(1) == "proc" || directive == "proc" -> open("endp")
            word(1) == "endp" || directive == "endp" -> close("endp")
            word(1) == "segment" || directive == "segment" -> open("ends")
            word(1) == "ends" || directive == "ends" -> close("ends")
            word(1) == "macro" || directive == "macro" -> open("endm")
            directive == "endmacro" || directive == "endm" -> close("endm")
            directive in listOf("if", "ifdef", "ifndef", "ifidn", "ifne", "ife") -> open("endif")
            directive == "while" -> open("endw")
            directive == "repeat" -> open("until")
            directive == "rept" -> open("endm")
            directive == "rep" -> open("endrep")
            else -> close(directive)
        }
    }

    private val cobolBlocks = setOf("if", "evaluate", "search", "read", "write", "string", "unstring",
        "compute", "call", "accept", "rewrite", "start", "return", "delete")

    private fun cobol() {
        val i = if (word(0).length == 6 && word(0).all(Char::isDigit)) 1 else 0
        val key = word(i)
        when {
            word(i + 1) == "division" -> { forget(); heading(1) }
            word(i + 1) == "section" -> { forget(); heading(2) }
            else -> {
                sectionBody = true
                if (key == "end" && word(i + 1) == "-") close(word(i + 2))
                else if (key in cobolBlocks || key == "perform" && word(i + 1) in listOf("until", "varying", "with", ""))
                    open(key)
                if (words.last() == ".") while (stack.isNotEmpty()) close()
            }
        }
    }
}

/** Mask literals and comments without shifting offsets. Block state crosses physical lines. */
private class CodeMask(private val lang: String) {
    private var until = ""
    private var nested = ""
    private var depth = 0
    private val basic = lang == "vb"
    private val fixed = lang == "fortran77"
    private val slashes = lang == "pascal" || lang == "inno" || lang == "verilog"
    private val escapes = lang in setOf("lisp", "erlang", "haskell", "verilog", "toml", "postscript")
    private val comment = when (lang) {
        "asm", "autoit", "lisp" -> ";"
        "fortran", "fortran77" -> "!"
        "cobol" -> "*>"
        "matlab", "erlang", "postscript" -> "%"
        "vhdl", "haskell" -> "--"
        "toml" -> "#"
        "vb" -> "'"
        else -> ""
    }

    private fun start(end: String, again: String = "") {
        until = end
        nested = again
        depth = 1
    }

    fun clean(s: String): String {
        if (lang == "diff" || lang == "latex") return s
        if (fixed && s[0] in "Cc*!") return ""
        if (lang == "cobol" && (s.startsWith('*') || (s.length > 6 && s[6] in "*/" &&
                (0..5).all { s[it] == ' ' || s[it].isDigit() }))) return ""
        if (lang == "inno" && s.trimStart().startsWith(';')) return ""
        if (lang == "autoit") {
            val directive = s.trimStart().takeWhile { !it.isWhitespace() }.lowercase()
            if (until == "#ce") {
                if (directive == "#ce" || directive == "#comments-end") until = ""
                return ""
            }
            if (directive == "#cs" || directive == "#comments-start") {
                until = "#ce"
                return ""
            }
        }
        if (lang == "matlab" && until.isEmpty() && s.trim() == "%{") {
            start("%}")
            return ""
        }
        val clean = s.toCharArray()
        var i = 0
        fun blank(n: Int) {
            repeat(minOf(n, s.length - i)) { clean[i++] = ' ' }
        }
        while (i < s.length) {
            val c = s[i]
            if (until.isNotEmpty()) {
                when {
                    c == '\\' && (until == ")" || until.startsWith('"')) -> blank(2)
                    s.startsWith(until, i) -> {
                        blank(until.length)
                        if (--depth == 0) until = ""
                    }
                    nested.isNotEmpty() && s.startsWith(nested, i) -> { depth++; blank(nested.length) }
                    else -> blank(1)
                }
                continue
            }
            if (comment.isNotEmpty() && s.startsWith(comment, i) || slashes && s.startsWith("//", i) ||
                basic && s.regionMatches(i, "rem", 0, 3, true) && (i == 0 || s[i - 1].isWhitespace() || s[i - 1] == ':') &&
                (i + 3 == s.length || s[i + 3].isWhitespace())) return clean.concatToString(0, i)
            when {
                (lang == "pascal" || lang == "inno") && c == '{' -> { start("}"); blank(1) }
                (lang == "pascal" || lang == "inno") && s.startsWith("(*", i) -> { start("*)"); blank(2) }
                (lang == "vhdl" || lang == "verilog") && s.startsWith("/*", i) -> { start("*/"); blank(2) }
                lang == "haskell" && s.startsWith("{-", i) -> { start("-}", "{-"); blank(2) }
                lang == "lisp" && s.startsWith("#|", i) -> { start("|#", "#|"); blank(2) }
                lang == "lisp" && s.startsWith("#\\", i) -> blank(3)
                lang == "postscript" && c == '(' -> { start(")", "("); blank(1) }
                lang == "postscript" -> i++
                lang == "toml" && (s.startsWith("\"\"\"", i) || s.startsWith("'''", i)) -> {
                    start(s.substring(i, i + 3))
                    blank(3)
                }
                c == '\'' && (lang == "lisp" || lang == "verilog" ||
                    lang == "vhdl" && s.getOrNull(i + 2) != '\'' ||
                    lang == "haskell" && i > 0 && s[i - 1].isLetterOrDigit()) -> i++
                lang == "matlab" && c == '\'' && i > 0 && (s[i - 1].isLetterOrDigit() || s[i - 1] in ")]") -> i++
                (lang == "erlang" || lang == "lisp") && c == '"' -> { start("\""); blank(1) }
                c == '"' || c == '\'' || lang == "lisp" && c == '|' -> {
                    blank(1)
                    while (i < s.length) {
                        if (s[i] == c) {
                            blank(1)
                            if (s.getOrNull(i) != c) break
                            blank(1)
                        } else blank(if (s[i] == '\\' && escapes && (c != '\'' || lang != "toml")) 2 else 1)
                    }
                }
                else -> i++
            }
        }
        return clean.concatToString()
    }
}
