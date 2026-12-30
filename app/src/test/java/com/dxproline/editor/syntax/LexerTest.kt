package com.dxproline.editor.syntax

import com.dxproline.editor.ui.editor.Highlighter
import com.dxproline.editor.ui.editor.LineIndex
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class LexerTest {
    /** Style and text of every token, for example "COMMENT LINE:# x". */
    private fun look(id: String, text: String): List<String> {
        val index = LineIndex(text)
        val all = Highlighter(Languages[id].lexer!!, index).upTo(index.lines)
        return all.tokens(0 until index.lines)!!.map { it.style.name + ":" + text.substring(it.start, it.end) }
    }
    private fun has(id: String, text: String, vararg expected: String) {
        val found = look(id, text)
        for (token in expected) assertTrue("$id misses <$token> in $found", token in found)
    }

    @Test fun languagesAreFoundAsInNotepad() {
        assertEquals(95, Languages.all.size)
        for ((name, id) in listOf("a.py" to "python", "A.PY" to "python", "index.html" to "html", "a.htm" to "html", "a.js" to "javascript.js",
            "a.ts" to "typescript", "a.h" to "cpp", "a.c" to "c", "style.css" to "css", "a.b.json" to "json", "Makefile" to "makefile",
            "CMakeLists.txt" to "cmake", "Rakefile" to "ruby", "crontab" to "bash", "a.txt" to "normal", "new 1" to "normal", "py" to "normal",
            ".gitignore" to "normal", ".editorconfig" to "props", "a.unknown" to "normal", "a.kt" to "normal"))
            assertEquals(name, id, Languages.detect(name).id)
        for ((text, id) in listOf("#!/bin/sh\necho" to "bash", "#!/usr/bin/env python3" to "python", "\n  <?xml version" to "xml",
            "<?php echo" to "php", "<!DOCTYPE html>" to "html", "<html>" to "html", "<?" to "php", "x <html>" to "normal", "" to "normal"))
            assertEquals(text, id, Languages.detect("script", text).id)
        assertEquals("python", Languages.detect("a.py", "<html>").id)
        assertEquals("xml", Languages.detect("a.txt", "<?xml version='1.0'?>").id)
        // Names stored by versions up to 0.3.0.
        assertEquals(listOf("normal", "html", "python", "json"), listOf("Text", "HTML", "Python", "JSON").map { Languages[it].id })
        for (language in Languages.all) if (language.menu.isNotEmpty()) assertSame(language, Languages.ofMenu(language.menu))
    }

    @Test fun namesInBrackets() {
        // The name may be the last thing in the text and what follows it is no part of it.
        for ((id, start) in listOf("php" to "<?php ", "perl" to "", "tcl" to "", "powershell" to "", "ruby" to "", "bash" to "")) for (end in listOf("", ";", "\n", " x")) {
            val text = $$"$${start}${name}$${end}"
            val found = look(id, text)
            assertTrue("$found", found.none { it.endsWith("};") })
            assertEquals(id, text.length, Highlighter(Languages[id].lexer!!, LineIndex(text)).let { it.upTo(it.index.lines) }.index.text.length)
        }
        look("autoit", $$"${ ")
    }
    @Test fun rubyTexts() {
        has("ruby", "x = \"a#{b ? \"c\" : 'd'}e\" # note", "STRING:\"a#{b ? \"c\" : 'd'}e\"", "COMMENT LINE:# note")
        has("ruby", "puts $' # note", "COMMENT LINE:# note")
        has("ruby", "a = %w[it's] # note", "COMMENT LINE:# note")
        has("ruby", "a = %w[it's\nb'] # note", "COMMENT LINE:# note")
        has("bash", "echo it\\'s # note", "COMMENT LINE:# note")
    }
    @Test(timeout = 20_000) fun nestedQuotesDoNotStop() {
        for (sign in listOf("\"#{", "\"#{'", "%w[", "/ ", $$"${a-\"")) for (id in listOf("ruby", "bash")) {
            val text = sign.repeat(40_000 / sign.length)
            Languages[id].lexer!!.line(text, 0, text.length, 0, Tokens())
        }
    }

    @Test fun python() {
        has("python", "@app.route\nasync def run(x):\n    return f\"a # b\" + 'c' # end\nclass Big: pass\nprint(0x1F, 1.5e-3)",
            "DECORATOR:@app.route", "KEYWORDS:def", "DEF NAME:run", "KEYWORDS:return", "STRING:f\"a # b\"", "CHARACTER:'c'",
            "COMMENT LINE:# end", "CLASS NAME:Big", "BUILTINS:print", "NUMBER:0x1F", "NUMBER:1.5e-3")
        has("python", "x = \"\"\"one\n# two\n\"\"\" # three", "TRIPLE DOUBLE:# two", "COMMENT LINE:# three")
        has("python", "a = 'it\\'s' + b\nc = 'open\ndef d", "CHARACTER:'it\\'s'", "CHARACTER:'open", "KEYWORDS:def")
        val python = look("python", "definition = selfish")
        for (word in listOf("definition", "def", "selfish")) assertTrue("$word in $python", python.none { it.endsWith(":$word") })
    }

    @Suppress("SpellCheckingInspection") // Quotes inside a word.
    @Test fun longTextsOfScripts() {
        has("bash", "cat <<-EOF > a # why\nif it's\n\tEOF\nif x", "HERE DELIM:<<-EOF", "COMMENT LINE:# why", "HERE Q:if it's", "HERE DELIM:EOF", "INSTRUCTION WORD:if")
        has("bash", "cat << 'A B'\necho", "CHARACTER:'A B'")
        has("bash", "cat <<\"X\"\n  X\nX y\nX\n# end", "HERE Q:  X", "HERE Q:X y", "HERE DELIM:X", "COMMENT LINE:# end")
        has("bash", "grep x <<< word\n# end", "COMMENT LINE:# end")
        has("bash", "cat <<END\nbody", "HERE Q:body")
        for (shift in listOf("x=$((1<<n))", "(( y = 1 << bits ))", "x=$[1<<k]", "x=$(((a+b)<<n))", "for ((i=0; i < 1<<n; i++)); do", "x=\"$((1<<n))\"", "x=$((a['k'] + 1<<n))"))
            has("bash", "$shift\nif # end", "INSTRUCTION WORD:if", "COMMENT LINE:# end")
        has("bash", "echo \"((\" $((1<<n)) <<A >b\nit's\nA\n# end", "HERE Q:it's", "HERE DELIM:A", "COMMENT LINE:# end")
        has("bash", "cat <<END-X.1; ls\nit's\nEND\nEND-X.1\n# end", "HERE Q:END", "HERE DELIM:END-X.1", "COMMENT LINE:# end")
        for (name in listOf("E\"OF\"", "E\\OF", "\\EOF", "'E'OF", "\"EOF\"")) has("bash", "cat <<$name >a; if\nit's\n EOF\nEOF \nEOF\n# end", "INSTRUCTION WORD:if", "HERE Q: EOF", "HERE Q:EOF ", "HERE DELIM:EOF", "COMMENT LINE:# end")
        has("bash", "cat <<-EOF.txt\nit's\n \tEOF.txt\n\t\tEOF.txt\n# end", "HERE Q: \tEOF.txt", "COMMENT LINE:# end")
        has("bash", "for ((i=1; i<<n; i++)); do\n# end", "COMMENT LINE:# end")
        has("bash", "cat <<E'A B'\n# end", "COMMENT LINE:# end")
        has("bash", "(cat <<'END-X')\nit's\nEND-X\n# end", "HERE Q:it's", "COMMENT LINE:# end")
        has("perl", $$"$y = $x<<BITS;\n$y = (1)<<BITS;\n# end", "COMMENT LINE:# end")
        has("perl", "print<<EOT;\nit's\nEOT\n# end", "HEREDOC DOUBLEQUOTE:it's", "COMMENT LINE:# end")
        has("perl", "print <<\"E1\";\nit's\nE1\n# end", "HEREDOC DOUBLEQUOTE:it's", "HEREDOC DELIMITER:E1", "COMMENT LINE:# end")
        has("ruby", "x = <<~\"SQL\"\n it's\n SQL\n# end\na << b\n# two", "STRING: it's", "COMMENT LINE:# end", "COMMENT LINE:# two")
        has("php", $$"<?php\n$a = <<<'EOT'\nit's // x\n  EOT . 'b'; // end\necho", "STRING:it's // x", "COMMENT LINE:// end")
        has("lua", "a = [==[ x ]=] ]] -- y\n]==] -- z\n--[===[ c\n]] ]===] b = 1", "COMMENT LINE:-- z", "NUMBER:1")
        has("yaml", "a: 'it''s # no' # yes\nb: \"x\\\\\" # two\n'k: ''l': 1", "COMMENT:# yes", "COMMENT:# two", "NUMBER:1")
    }

    @Test fun cFamily() {
        has("cpp", "#include <a.h> // why\n/** doc */ int x = 'a'; /* one\ntwo */ return \"b\\\"c\";",
            "PREPROCESSOR:#include <a.h> ", "COMMENT LINE:// why", "COMMENT DOC:/** doc */", "TYPE WORD:int", "CHARACTER:'a'",
            "COMMENT:two */", "INSTRUCTION WORD:return", "STRING:\"b\\\"c\"")
        has("cpp", "#define A \\\n  B + 1\nint c;", "PREPROCESSOR:B + 1", "TYPE WORD:int")
        has("java", "/**/ class A { // x", "COMMENT:/**/", "TYPE WORD:class", "COMMENT LINE:// x")
        has("javascript.js", $$"const r = /[/]x\\//g; let q = a / b / c; `t\n${u}`; x()", "REGEX:/[/]x\\//g", $$"STRING RAW:${u}`", "OPERATOR:/")
        has("cs", "var p = @\"c:\\\"; int x;", "STRING:@\"c:\\\"", "TYPE WORD:int")
        has("rust", "fn f<'a>(c: char) { println!(\"x\"); 'b'; '\\n' } /* a /* b */ c */ let", "KEYWORDS 1:fn", "LIFETIME:'a", "MACRO:println!",
            "CHARACTER:'b'", "CHARACTER:'\\n'", "BLOCK COMMENT:/* a /* b */ c */", "KEYWORDS 1:let")
    }

    @Test fun otherCode() {
        has("sql", "SELECT 'it''s' FROM t -- x\n/* a\nb */ where 1", "KEYWORD:SELECT", "COMMENT LINE:-- x", "COMMENT:b */", "KEYWORD:where", "NUMBER:1")
        has("bash", $$"if [ $a ]; then echo ${b#c} 'd' # e\nfi # f\necho a#b", "INSTRUCTION WORD:if", $$"SCALAR:$a", $$"SCALAR:${b#c}", "CHARACTER:'d'",
            "COMMENT LINE:# e", "INSTRUCTION WORD:fi")
        assertTrue(look("bash", "echo a#b").none { it.startsWith("COMMENT") })
        has("powershell", $$"<# a\nb #> Get-ChildItem $env:TEMP # c", "COMMENT:b #>", "CMDLET:Get-ChildItem", $$"VARIABLE:$env:TEMP", "COMMENT:# c")
        has("lua", "--[[ a\nb ]] local s = [[x\ny]] -- z", "COMMENT:b ]]", "INSTRUCTION WORD:local", "LITERAL STRING:y]]", "COMMENT LINE:-- z")
        has("ruby", "=begin\nx\n=end\ndef go() @a = :b end", "COMMENT LINE:x", "DEF NAME:go", "INSTRUCTION:end")
        has("vb", "Dim a ' x\nREM y\nRemove = \"z\"", "WORD:Dim", "COMMENT:' x", "COMMENT:REM y", "STRING:\"z\"")
        has("pascal", "begin { a\nb } x := 'c'; // d", "INSTRUCTION WORD:begin", "COMMENT:b }", "COMMENT LINE:// d")
        has("autoit", $$"#cs\na\n#ce\nLocal $x ; y", "COMMENT:a", $$"VARIABLE:$x")
        has("fortran77", "C note\n      CALL x", "COMMENT:C note")
    }

    @Test fun markup() {
        val page = "<!DOCTYPE html>\n<div class=\"a\n b\" data-x=1 foo>text &amp; <b>x</b></div>\n<!-- c\nd -->\n" +
            $$"<script type='t'>\nvar a = \"</b>\"; // x\n</script>\n<style>p { }</style><br/>\n<?php echo $a; // b ?> end <?= \"?>\" ?>\n<p>"
        has("html", page, "SGML COMMAND:DOCTYPE", "TAG:<div", "ATTRIBUTE:class", "DOUBLE STRING: b\"", "ATTRIBUTE:data-x", "NUMBER:1",
            "ATTRIBUTE UNKNOWN:foo", "ENTITY:&amp;", "COMMENT:d -->", "KEYWORD:var", "DOUBLE STRING:\"</b>\"", "COMMENT LINE:// x", "TAG:</script>",
            "DEFAULT:p { }", "TAG END:/>", "QUESTION MARK:<?php", "KEYWORDS:echo", $$"VARIABLE:$a", "COMMENT LINE:// b ", "DEFAULT: end ", "STRING:\"?>\"", "TAG:<p>")
        has("xml", "<?xml version=\"1.0\"?>\n<a:b c='d'><![CDATA[ <x> ]]></a:b>", "XML START:<?xml", "XML END:?>", "TAG:<a:b", "ATTRIBUTE:c",
            "SINGLE STRING:'d'", "CDATA:<![CDATA[ <x> ]]>", "TAG:</a:b>")
        has("asp", "<% Dim a ' b %><p>", "ASP SYMBOL:<%", "WORD:Dim", "TAG:<p>")
        has("css", "/* a\nb */ @media screen { a:hover, .b #c::before { color: red !important; --x: 1px; zzz: 2 } }", "COMMENT:b */", "MEDIA:@media",
            "TAG:a", "PSEUDOCLASS:hover", "CLASS:.b", "ID:#c", "PSEUDOELEMENT:before", "IDENTIFIER:color", "VALUE:red", "IMPORTANT:!important", "VARIABLE:--x")
    }

    @Test fun data() {
        has("json", "{\"a\\n\": \"b\", \"c\": [1, -2.5e3, true]}", "PROPERTY NAME:\"a", "ESCAPE SEQUENCE:\\n", "STRING:\"b\"", "NUMBER:-2.5e3", "KEYWORD:true")
        has("json5", "{a: 'b', // c\n/* d\ne */ f: null}", "PROPERTY NAME:a", "STRING:'b'", "LINE COMMENT:// c", "BLOCK COMMENT:e */", "KEYWORD:null")
        has("yaml", "# a\n- b: true # c\n  d: |\n    e: f\n  g: 12\nh: \"i # j: k\"\n---", "COMMENT:# a", "IDENTIFIER:b", "INSTRUCTION WORD:true",
            "COMMENT:# c", "TEXT:e: f", "NUMBER:12", "IDENTIFIER:h", "DOCUMENT:---")
        has("ini", "; a\n[b]\nc=d", "COMMENT:; a", "SECTION:[b]", "KEY:c", "ASSIGNMENT:=")
        has("toml", "a = '''x\ny''' # z\nb = true", "TRIPLE STRING SQ:y'''", "COMMENT:# z", "KEYWORD:true")
        has("diff", "--- a\n+++ b\n@@ -1 @@\n-x\n+y\n z", "HEADER:--- a", "POSITION:@@ -1 @@", "DELETED:-x", "ADDED:+y")
        has("batch", "@echo off & rem x\n:go on\nset a=%PATH% %1 %%i\ncopy a b", "HIDE SYMBOL:@", "KEYWORDS:echo", "COMMENT:rem x", "LABEL::go", "VARIABLE:%PATH%",
            "VARIABLE:%1", "VARIABLE:%%i")
        has("makefile", "CC := gcc\nall: $(X)\n\techo # a\n# b", "IDENTIFIER:CC ", "TARGET:all", "IDENTIFIER:$(X)", "COMMENT:# b")
        has("registry", "[HKEY_X]\n\"a\"=dword:00\n\"b\"=hex:1,\\\n  2", "ADDED KEY:[HKEY_X]", "VALUE NAME:\"a\"", "VALUE TYPE:dword", "HEX DIGIT:2")
        has("latex", $$$"\\begin{a} $x$ % c\n$$ y\nz $$ \\b", "TAG OPENING:\\begin{a}", $$"MATH INLINE:$x$", "COMMENT:% c", "MATH BLOCK:z $$", "COMMAND:\\b")
    }

    private val pieces = listOf("\"", "'", "/*", "*/", "//", "#", "\n", "\r\n", "\n", "<?php", "?>", "<%", "%>", "<script>", "</script>", "<!--", "-->",
        "\"\"\"", "'''", "`", "\\", "{", "}", "(*", "*)", "--[[", "]]", "=begin", "=end", "def ", "abc", " ", "\t", "12.5", "$", "@", "%", "=", ":", ";",
        "\uD83D\uDE00", "ř", "<", ">", "&", "/", "[", "|", "#cs", "$$", "0x", "!", "r#\"", ".", "-", "<a b=", "@media", "\\\n", "^", "~", "+", "?")

    @Test fun everyLanguageSurvivesAnyText() {
        val random = Random(4)
        for (language in Languages.all) {
            val lexer = language.lexer ?: continue
            repeat(60) {
                val text = List(random.nextInt(60)) { pieces.random(random) }.joinToString("")
                val index = LineIndex(text)
                val tokens = try {
                    Highlighter(lexer, index).upTo(index.lines).tokens(0 until index.lines)!!
                } catch (e: Exception) { throw AssertionError("${language.id}: <$text>", e) }
                var last = 0
                for (token in tokens) {
                    assertTrue("${language.id}: <$text> ${token.style.name} ${token.start}..${token.end} after $last", token.start >= last && token.end <= text.length)
                    assertFalse("${language.id} colors a line break", '\n' in text.substring(token.start, token.end))
                    last = token.end
                }
            }
        }
    }

    @Test fun statesAfterEditsAreTheSameAsFromTheStart() {
        val random = Random(7)
        for (id in listOf("cpp", "python", "html", "php", "css", "yaml", "lua", "rust", "latex", "registry")) {
            val lexer = Languages[id].lexer!!
            var text = List(80) { pieces.random(random) }.joinToString("")
            var now = Highlighter(lexer, LineIndex(text)).let { it.upTo(it.index.lines) }
            repeat(300) { step ->
                val from = random.nextInt(text.length + 1)
                val to = if (random.nextBoolean()) from else minOf(text.length, from + random.nextInt(12))
                text = text.replaceRange(from, to, List(random.nextInt(4)) { pieces.random(random) }.joinToString(""))
                val index = LineIndex(text)
                // Sometimes the time is over before all states are known, and the next edit starts from there.
                now = now.edited(index, if (random.nextInt(4) == 0) 20 else Int.MAX_VALUE)
                val full = Highlighter(lexer, index).upTo(index.lines)
                for (line in 0 until now.known) assertEquals("$id step $step line $line", full.state(line), now.state(line))
                if (random.nextBoolean()) now = now.upTo(index.lines)
            }
        }
    }

    @Test fun oneKeyInALargeDocumentLooksAtOneLine() {
        val text = "int value = 12; // note\n".repeat(90_000)
        val index = LineIndex(text)
        var lines = 0
        val inner = Languages["cpp"].lexer!!
        val counting = object : Lexer {
            override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens) = inner.line(text, start, end, state, out).also { lines++ }
        }
        val all = Highlighter(counting, index).upTo(index.lines)
        lines = 0
        val typed = StringBuilder(text).insert(1_000_005, "x").toString()
        val after = all.edited(index.updated(typed), 200_000)
        assertTrue("$lines", after.complete && lines <= 2)
        lines = 0
        // An opened comment changes everything below. The first look does only a part.
        val opened = after.edited(LineIndex(StringBuilder(typed).insert(24, "/*").toString()), 200_000)
        assertFalse(opened.complete)
        assertTrue("$lines", lines < 10_000)
        assertNull(opened.tokens(80_000..80_010))
        assertEquals("COMMENT", opened.upTo(90_001).tokens(80_000..80_010)!!.first().style.name)
    }
}
