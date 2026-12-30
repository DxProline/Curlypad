package com.dxproline.editor.functionlist

import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.ui.editor.Highlighter
import com.dxproline.editor.ui.editor.LineIndex
import com.dxproline.editor.ui.editor.findFolds
import com.dxproline.editor.utils.eachMatch

/** The content of the Function List: classes with their functions and functions that stand alone, in the order of the text. */
internal class Outline(val entries: List<Entry>) {
    class Entry(val name: String, val kind: Kind, val offset: Int, val line: Int, /** Index of the class in [entries] or -1. */ val owner: Int)

    /** The entry the caret is in or after, -1 above all of them. */
    fun at(offset: Int): Int = entries.binarySearch { it.offset.compareTo(offset) }.let { if (it >= 0) it else -it - 2 }

    companion object {
        private val own = mapOf("c" to SourceLanguage.C, "cpp" to SourceLanguage.CPP, "objc" to SourceLanguage.CPP, "cs" to SourceLanguage.CS, "java" to SourceLanguage.JAVA,
            "javascript" to SourceLanguage.JAVASCRIPT, "javascript.js" to SourceLanguage.JAVASCRIPT, "typescript" to SourceLanguage.JAVASCRIPT,
            "python" to SourceLanguage.PYTHON, "php" to SourceLanguage.PHP, "kotlin" to SourceLanguage.KOTLIN /* not a language of Notepad++, only the name of the file tells it */, "sql" to SourceLanguage.SQL,
            "mssql" to SourceLanguage.SQL, "ini" to SourceLanguage.INI, "props" to SourceLanguage.INI, "bash" to SourceLanguage.BASH)

        private const val NAME = """([\p{L}_][\p{L}\p{N}_]*)"""
        private fun rule(pattern: String, kind: Kind = Kind.FUNCTION) = Regex(pattern) to kind
        /** One definition on a line, for the languages without rules of their own in [Symbols]. */
        private val rules: Map<String, List<Pair<Regex, Kind>>> = mapOf(
            "go" to listOf(rule("""^func\s+(?:\([^)]*\)\s*)?$NAME"""), rule("""^type\s+$NAME\s+(?:struct|interface)""", Kind.CLASS)),
            "rust" to listOf(rule("""^\s*(?:pub(?:\([^)]*\))?\s+)?(?:(?:const|async|unsafe|extern(?:\s+"[^"]*")?)\s+)*fn\s+$NAME"""),
                rule("""^\s*(?:pub(?:\([^)]*\))?\s+)?(?:struct|enum|trait|mod|union)\s+$NAME""", Kind.CLASS), rule("""^\s*impl(?:<[^>]*>)?\s+([^{]+?)\s*(?:\{|$)""", Kind.CLASS)),
            "swift" to listOf(rule("""\bfunc\s+$NAME"""), rule("""^\s*(?:\w+\s+)*(?:class|struct|enum|protocol|extension|actor)\s+$NAME""", Kind.CLASS)),
            "ruby" to listOf(rule("""^\s*def\s+((?:self\.)?[\p{L}_][\p{L}\p{N}_]*[?!=]?)"""), rule("""^\s*(?:class|module)\s+([\p{L}_][\p{L}\p{N}_:]*)""", Kind.CLASS)),
            "perl" to listOf(rule("""^\s*sub\s+([\w:]+)"""), rule("""^\s*package\s+([\w:]+)""", Kind.CLASS)),
            "raku" to listOf(rule("""^\s*(?:multi\s+)?(?:sub|method)\s+([\w:-]+)"""), rule("""^\s*(?:class|role|module|package)\s+([\w:-]+)""", Kind.CLASS)),
            "lua" to listOf(rule("""\bfunction\s+([\w.:]+)"""), rule("""\b([\w.:]+)\s*=\s*function\b""")),
            "pascal" to listOf(rule("""(?i)^\s*(?:class\s+)?(?:procedure|function|constructor|destructor)\s+([\p{L}_][\p{L}\p{N}_.]*)"""),
                rule("""(?i)^\s*$NAME\s*=\s*(?:packed\s+)?(?:class|record|interface)\b""", Kind.CLASS)),
            "vb" to listOf(rule("""(?i)^\s*(?:(?:public|private|protected|friend|shared|static|overrides|overridable)\s+)*(?:sub|function|property(?:\s+(?:get|let|set))?)\s+$NAME"""),
                rule("""(?i)^\s*(?:(?:public|private|friend|partial)\s+)*(?:class|module|structure)\s+$NAME""", Kind.CLASS)),
            "powershell" to listOf(rule("""(?i)^\s*(?:function|filter|workflow)\s+([\w:-]+)"""), rule("""(?i)^\s*class\s+$NAME""", Kind.CLASS)),
            "autoit" to listOf(rule("""(?i)^\s*(?:volatile\s+)?func\s+$NAME""")), "gdscript" to listOf(rule("""^\s*(?:static\s+)?func\s+$NAME"""), rule("""^\s*class(?:_name)?\s+$NAME""", Kind.CLASS)),
            "nim" to listOf(rule("""^\s*(?:proc|func|method|iterator|template|macro|converter)\s+`?([^\s(*`\[]+)""")),
            "r" to listOf(rule("""^\s*([\w.]+)\s*(?:<-|=)\s*function\b""")), "tcl" to listOf(rule("""^\s*proc\s+(\S+)""")),
            "d" to listOf(rule("""^\s*(?:class|struct|interface|union|enum)\s+$NAME""", Kind.CLASS), rule("""^\s*(?:[\w!()\[\]*]+\s+)+$NAME\s*\([^;]*$""")),
            "haskell" to listOf(rule("""^([\p{Ll}_][\p{L}\p{N}_']*)\s*::"""), rule("""^(?:data|newtype|class|type)\s+$NAME""", Kind.CLASS)),
            "batch" to listOf(rule("""^\s*:([^:\s]\S*)""")), "makefile" to listOf(rule("""^([^\s:#=][^:#=]*?)\s*:(?!=)""")),
            "cmake" to listOf(rule("""(?i)^\s*(?:function|macro)\s*\(\s*([\w-]+)""")), "nsis" to listOf(rule("""(?i)^\s*(?:function|section|!macro)\s+(.+?)\s*$""")),
            "inno" to listOf(rule("""^\s*\[([^\]]+)]""", Kind.SECTION), rule("""(?i)^\s*(?:procedure|function)\s+$NAME""")), "toml" to listOf(rule("""^\s*\[\[?([^\]]+)]""", Kind.SECTION)),
            "registry" to listOf(rule("""^\[([^\]]+)]""", Kind.SECTION)),
            "latex" to SECTIONS, "tex" to SECTIONS, "asm" to listOf(rule("""^\s*([\w.@$?]+):""")),
            "ada" to listOf(rule("""(?i)^\s*(?:procedure|function|task(?:\s+body)?|package(?:\s+body)?)\s+([\w.]+)""")),
            "fortran" to FORTRAN, "fortran77" to FORTRAN, "vhdl" to listOf(rule("""(?i)^\s*(?:entity|architecture|component|function|procedure|package)\s+$NAME""")),
            "verilog" to listOf(rule("""^\s*(?:module|task|function(?:\s+automatic)?)\s+$NAME""")), "css" to listOf(rule("""^\s*([^@{}/;\s][^{};]*?)\s*(?:\{|,\s*$)""")),
            "matlab" to listOf(rule("""^\s*function\s+(?:[^=]*=\s*)?([\w.]+)""")), "lisp" to listOf(rule("""^\s*\(def\w*\s+([^\s()]+)""")),
            "scheme" to listOf(rule("""^\s*\(define\s+\(?([^\s()]+)""")), "erlang" to listOf(rule("""^([\p{Ll}]\w*)\s*\([^)]*\)\s*(?:when\b.*)?->""")),
            "coffeescript" to listOf(rule("""^\s*([\w.@$]+)\s*[:=]\s*(?:\([^)]*\)\s*)?[-=]>"""), rule("""^\s*class\s+([\w.]+)""", Kind.CLASS)),
        )
        private val SECTIONS get() = listOf(rule("""\\(?:part|chapter|(?:sub)*section|(?:sub)?paragraph)\*?(?:\[[^\]]*])?\{([^}]+)\}""", Kind.SECTION))
        private val FORTRAN get() = listOf(rule("""(?i)^\s*(?:(?:\w+(?:\([^)]*\))?)\s+)*?(?<!end )(?:subroutine|function|program|module)\s+$NAME"""))
        /** In these a line of a comment can look like a definition. */
        private val outside = listOf("COMMENT", "STRING", "TRIPLE", "HERE", "POD")


        /** For work off the main thread. Null for a language without rules. */
        fun of(text: String, language: String): Outline? {
            val index = LineIndex(text)
            val found = own[language]?.let { Symbols.scan(text, it) } ?: if (language == "xml") tags(index) else lines(index, language) ?: return null
            // The block of a class tells which functions are in it.
            val blocks = if (found.any { it.kind == Kind.CLASS }) findFolds(index, language) else null
            val spans = ArrayDeque<Pair<Int, Int>>()
            val entries = ArrayList<Entry>(found.size)
            var block = 0
            for ((name, kind, offset, line) in found) {
                while (spans.isNotEmpty() && spans.last().second < line) spans.removeLast()
                entries += Entry(name, kind, offset, line, spans.lastOrNull()?.first ?: -1)
                if (kind != Kind.CLASS || blocks == null) continue
                while (block < blocks.from.size && index.lineAt(blocks.from[block]) < line) block++
                // The brace may stand on a line of its own.
                val opens = if (block < blocks.from.size) index.lineAt(blocks.from[block]) else continue
                if (opens == line || opens <= line + 2 && text.substring(index.starts[opens], index.end(opens)).trimStart().startsWith("{"))
                    spans.addLast(entries.lastIndex to index.lineAt(blocks.to[block]))
            }
            return Outline(entries)
        }

        private fun lines(index: LineIndex, language: String): List<Symbol>? {
            val rules = rules[language] ?: return null
            val colors = Languages[language].lexer?.let { Highlighter(it, index).upTo(index.lines) }
            val out = ArrayList<Symbol>()
            for (line in 0 until index.lines) {
                val start = index.starts[line]
                val end = index.end(line)
                if (end - start !in 1..2000) continue
                val text = index.text.substring(start, end)
                for ((pattern, kind) in rules) {
                    val name = pattern.find(text)?.groups?.get(1) ?: continue
                    val at = start + name.range.first
                    val look = colors?.tokens(line..line)?.firstOrNull { at in it.start until it.end }?.style?.name.orEmpty()
                    if (kind != Kind.SECTION && outside.any { it in look }) continue
                    out += Symbol(name.value, kind, at, line, name.range.first)
                    break
                }
            }
            return out
        }

        /** Elements with an id or a name, as in xml.xml of the Function List. */
        private val named = Regex("""<([\w:.-]+)(?:\s[^<>]*?)?\s(?:id|name)\s*=\s*(["'])([^"'<>]*)\2""")
        private fun tags(index: LineIndex): List<Symbol> {
            var from = -1
            var to = 0
            /** Elements in comments do not count. The places come in order. */
            fun commented(at: Int): Boolean {
                while (from != Int.MAX_VALUE && to <= at) {
                    from = index.text.indexOf("<!--", to).let { if (it < 0) Int.MAX_VALUE else it }
                    to = if (from == Int.MAX_VALUE) from else index.text.indexOf("-->", from + 4).let { if (it < 0) index.text.length else it + 3 }
                }
                return at in from until to
            }
            val out = ArrayList<Symbol>()
            named.eachMatch(index.text) {
                val at = it.start(3)
                if (commented(it.start()) || at == it.end(3)) return@eachMatch
                val line = index.lineAt(at)
                out += Symbol(it.group(3).orEmpty(), Kind.FUNCTION, at, line, at - index.starts[line])
            }
            return out
        }
    }
}
