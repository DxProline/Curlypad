package com.dxproline.editor.udl

import com.dxproline.editor.syntax.Tokens
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class UdlTest {
    private val xml = """
        <NotepadPlus><UserLang name="Žesť &amp; 😀" ext="mine abc" udlVersion="2.1">
        <Settings><Global caseIgnored="yes"/><Prefix Keywords2="yes"/></Settings>
        <KeywordLists>
        <Keywords name="Keywords1">řose whěn</Keywords>
        <Keywords name="Keywords2">přef</Keywords>
        <Keywords name="Comments">00// 01 02 03/* 04*/</Keywords>
        <Keywords name="Delimiters">00&quot; 01\ 02&quot;</Keywords>
        <Keywords name="Operators1">+ == =</Keywords>
        </KeywordLists>
        <Styles><WordsStyle name="KEYWORDS1" fgColor="AA2200" fontStyle="3" nesting="7"/></Styles>
        </UserLang></NotepadPlus>"""
    private val lang = UserLanguages.read(xml).getOrThrow().single()
    private val lexer = UdlLexer.create(lang).getOrThrow()

    @Test fun firstMatchingKeywordGroupWins() {
        fun matched(first: String, second: String, prefixGroup: Int): String {
            val source = xml.replace("Keywords2=", "Keywords$prefixGroup=")
                .replace("řose whěn",first).replace(">přef<",">$second<")
            val lexer = UdlLexer.create(UserLanguages.read(source).getOrThrow().single()).getOrThrow()
            val out = Tokens()
            val text = "PŘEFIXES"
            lexer.line(text,0,text.length,0,out)
            return out.list.single().style.name
        }
        assertEquals("KEYWORDS1",matched("přef","přefixes",1))
        assertEquals("KEYWORDS1",matched("přefixes","přef",2))
        assertEquals("KEYWORDS2",matched("éxtra","přefixes",1))
    }

    @Test fun roundTrip() {
        val all = listOf(lang,lang.copy(attrs=lang.attrs+("name" to "Čustom")))
        val saved = UserLanguages.write(all).getOrThrow()
        assertEquals(all,UserLanguages.read(saved).getOrThrow())
        assertEquals(listOf("mine","abc"),lang.extensions)
    }
    @Test fun keywords() {
        val text = "😀 ŘOSE přefixes == 12 // whěn"
        val tokens = Tokens()
        assertEquals(0,lexer.line(text,0,text.length,0,tokens))
        assertEquals(listOf("KEYWORDS1","KEYWORDS2","OPERATORS","NUMBERS","LINE COMMENTS"),tokens.list.filter { it.style.name != "DEFAULT" }.map { it.style.name })
        val first = tokens.list.first { it.style.name != "DEFAULT" }
        assertEquals(3,first.start)
        assertTrue(first.style.bold && first.style.italic)
        assertEquals(0xAA2200,first.style.color)
    }
    @Test fun multiline() {
        val text = "/*\r\n😀\n*/ whěn\r"
        val out = Tokens()
        var state = lexer.line(text,0,2,0,out)
        assertTrue(state>0)
        state = lexer.line(text,4,6,state,out)
        assertTrue(state>0)
        assertEquals(0,lexer.line(text,7,text.length-1,state,out))
        assertEquals("KEYWORDS1",out.list.last().style.name)
    }
    @Test fun escapes() {
        val t = "\"a\\\" // b\" whěn"
        val out = Tokens()
        assertEquals(0,lexer.line(t,0,t.length,0,out))
        assertEquals(listOf("DELIMITERS1","KEYWORDS1"),out.list.filter { it.style.name != "DEFAULT" }.map { it.style.name })
    }
    @Test fun emptyOrLarge() {
        val t = "řose 1\n".repeat(90000)
        val out = Tokens(false)
        assertEquals(0,lexer.line("",0,0,0,out))
        repeat(90000) { assertEquals(0,lexer.line(t,it*7,it*7+6,0,out)) }
        assertTrue(out.list.isEmpty())
    }
    private fun grouped(name: String, value: String): UdlLexer {
        val lists = lang.lists.map { if (it.attrs["name"] == name) it.copy(text=value) else it }
        return UdlLexer.create(lang.copy(lists=lists)).getOrThrow()
    }
    @Test fun groupedQuotesAndEol() {
        val l = grouped("Delimiters","00((\" ')) 01\\ 02((\" EOL))")
        for (text in listOf("\"abc\" whěn","'abc\" whěn","\"abc\\\"x\" whěn")) {
            val t = Tokens()
            assertEquals(0,l.line(text,0,text.length,0,t))
            assertEquals("KEYWORDS1",t.list.last().style.name)
        }
        assertEquals(0,l.line("\"abc",0,4,0,Tokens()))
    }
    @Test fun eolOnly() {
        val l = grouped("Delimiters","00@ 01 02((EOL))")
        val t = Tokens()
        val state = l.line("@xx",0,3,0,t)
        assertEquals(0,state)
        l.line("whěn",0,4,state,t)
        assertEquals("KEYWORDS1",t.list.last().style.name)
    }
    @Test fun groupedComments() {
        val l = grouped("Comments","00((# //)) 01 02((! EOL)) 03((/* {-)) 04((*/ -}))")
        for (text in listOf("#a! whěn","//x! whěn","/*x*/ whěn","{-x-} whěn")) {
            val t = Tokens()
            assertEquals(0,l.line(text,0,text.length,0,t))
            assertEquals("KEYWORDS1",t.list.last().style.name)
        }
        assertTrue(l.line("{-x",0,3,0,Tokens())>0)
    }
    private fun looks(lexer: UdlLexer, text: String): List<Pair<String, String>> {
        val out = Tokens()
        lexer.line(text, 0, text.length, 0, out)
        return out.list.map { text.substring(it.start, it.end) to it.style.name }
    }
    @Test fun markdownOfNotepad() {
        val source = java.io.File("src/main/assets/udl/markdown._preinstalled.udl.xml").readText()
        val lexer = UdlLexer.create(UserLanguages.read(source).getOrThrow().single()).getOrThrow()
        assertTrue(looks(lexer, "# Title").all { it.second == "LINE COMMENTS" })
        assertEquals("DELIMITERS4", looks(lexer, "**bold**").single().second)
        assertEquals("DELIMITERS5", looks(lexer, "a *b* c").first { it.second != "DEFAULT" }.second)
        assertEquals("DELIMITERS2", looks(lexer, "`code`").single().second)
        assertTrue(looks(lexer, "https://example.com").first().second == "KEYWORDS1")
        // A list with a number.
        assertEquals("NUMBERS", looks(lexer, "1. text").first().second)
        val out = Tokens()
        assertTrue(lexer.line("```", 0, 3, 0, out) > 0)
        assertEquals(0, lexer.line("**x", 0, 3, 0, out))
    }
    private fun of(vararg lists: Pair<String, String>, change: UserLanguage.() -> UserLanguage = { this }) =
        UdlLexer.create(lists.fold(UserLanguage.empty("X")) { all, (key, text) -> all.withKeywords(key, text) }.let(change)).getOrThrow()
    @Test fun phrases() {
        fun UserLanguage.anyCase() = withSetting("Global", "caseIgnored", "yes")
        val lexer = of("Keywords1" to "\"end if\" \"end if now\" \"řež dál\"", "Keywords2" to "\"end if now\" \"end while\" end") { anyCase() }
        fun found(text: String) = looks(lexer, text).filter { it.second != "DEFAULT" }.map { it.second to it.first }
        // The first one that fits wins, not the longest one.
        assertEquals(listOf("KEYWORDS1" to "END \t if"), found("END \t if now"))
        assertEquals(listOf("KEYWORDS2" to "end While", "KEYWORDS1" to "ŘEŽ DÁL"), found("end While x ŘEŽ DÁL"))
        assertEquals(listOf("KEYWORDS2" to "end"), found("end iffy"))
        assertEquals(emptyList<Any>(), found("bend if"))
    }
    @Test(timeout = 20_000) fun thousandsOfPhrases() {
        val lexer = of("Keywords1" to (1..3000).joinToString(" ") { "\"word next$it\"" }) { withSetting("Global", "caseIgnored", "yes") }
        val text = "word other ".repeat(60_000) + "Word Next3000"
        val out = Tokens()
        lexer.line(text, 0, text.length, 0, out)
        assertEquals(text.length - 13, out.list.last { it.style.name == "KEYWORDS1" }.start)
    }
    @Test fun nestedParts() {
        val l = of("Delimiters" to "00( 01 02) 03\" 04 05\"", "Keywords1" to "word", "Operators1" to "+") {
            withStyle("DELIMITERS1", mapOf("nesting" to (Nesting.delimiter(1) + Nesting.delimiter(2) + Nesting.keywords(1)).toString()))
        }
        assertEquals(listOf("(a " to "DELIMITERS1", "word" to "KEYWORDS1", " " to "DELIMITERS1", "\"x)\"" to "DELIMITERS2", "+ " to "DELIMITERS1", "()" to "DELIMITERS1", ")" to "DELIMITERS1", "+" to "OPERATORS"),
            looks(l, "(a word \"x)\"+ ())+").let { all -> all.fold(emptyList<Pair<String, String>>()) { list, one -> list + one } }.let { joined ->
                // Pieces of the same style next to each other may be one token or several.
                if (joined.size == 8) joined else joined.flatMap { if (it.first == "+ ())") listOf("+ " to it.second, "()" to it.second, ")" to it.second) else listOf(it) }
            })
        assertTrue(l.line("((((((", 0, 6, 0, Tokens()) >= 0)
    }
    @Test fun numbersOfAllKinds() {
        val l = of("Numbers, prefix1" to "0x", "Numbers, extras1" to "a b c d e f A B C D E F", "Numbers, suffix1" to "px", "Numbers, range" to "..")
        for (text in listOf("12", "1.5", "0xFF", "12px", "1e5", "2.5E-3", "1..5")) assertEquals(text, listOf(text to "NUMBERS"), looks(l, text))
        for (text in listOf("a1", "1.", "12xy", "0x")) assertTrue(text, looks(l, text).none { it.second == "NUMBERS" })
    }
    @Test fun commentsOnlyAtTheStart() {
        fun l(place: String) = of("Comments" to "00# 01\\ 02 03 04") { withSetting("Global", "forcePureLC", place) }
        assertTrue(looks(l("0"), "a # b").any { it.second == "LINE COMMENTS" })
        assertTrue(looks(l("1"), " # b").none { it.second == "LINE COMMENTS" })
        assertTrue(looks(l("2"), " # b").any { it.second == "LINE COMMENTS" })
        assertTrue(looks(l("2"), "a # b").none { it.second == "LINE COMMENTS" })
        // The sign of continuation at the end keeps the comment open.
        assertTrue(l("0").line("# a\\", 0, 4, 0, Tokens()) > 0)
        assertEquals(0, l("0").line("# a", 0, 3, 0, Tokens()))
    }
    @Test fun signsOfBlocks() {
        val l = of("Folders in code1, open" to "{", "Folders in code1, close" to "}", "Folders in code2, open" to "begin", "Folders in code2, middle" to "\"else if\" else", "Folders in code2, close" to "end")
        assertTrue(l.folds)
        val found = ArrayList<Pair<Int, FoldSign>>()
        val text = "begin beginning {x} else  if end"
        l.scan(text, 0, text.length, 0, Tokens()) { at, sign -> found += at to sign }
        assertEquals(listOf(0 to FoldSign.OPEN, 16 to FoldSign.OPEN, 18 to FoldSign.CLOSE, 20 to FoldSign.MIDDLE, 29 to FoldSign.CLOSE), found)
    }
    @Test fun emptyLanguage() {
        val l = of()
        assertTrue(looks(l, "anything 12a # \"x").all { it.second == "DEFAULT" })
        assertFalse(l.folds)
        assertEquals(UserLanguage.empty("X"), UserLanguages.read(UserLanguages.write(listOf(UserLanguage.empty("X"))).getOrThrow()).getOrThrow().single())
    }
    @Test fun mixedXml() {
        val partial = xml.replace("<NotepadPlus>","<NotepadPlus><UserLang/><Unsupported/>")
            .replace("<Styles>","<Styles><WordsStyle name='a' fgColor='bad'/>")
            .replace("<KeywordLists>","<KeywordLists><Keywords/><Alien/>")
        val result = UserLanguages.read(partial).getOrThrow()
        assertEquals(5,result.warnings.size)
        assertEquals(lang,result.single())
        assertFalse(UserLanguages.read(xml.replace("Styles","Settings")).getOrThrow().warnings.isEmpty())
    }
    @Test fun malformed() {
        for (s in listOf("",xml.dropLast(5),"<!DOCTYPE x SYSTEM 'file:///bad'>$xml"))
            assertTrue(UserLanguages.read(s).isFailure)
        assertTrue(UserLanguages.write(listOf(lang.copy(attrs=mapOf("name" to "\u0000")))).isFailure)
    }
}
