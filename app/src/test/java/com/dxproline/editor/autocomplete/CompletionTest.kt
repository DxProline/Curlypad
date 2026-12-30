package com.dxproline.editor.autocomplete

import java.io.File
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class CompletionTest {
    private val source = """
        <NotepadPlus><AutoComplete language="custóm">
        <Environment ignoreCase="yes" terminal=";" additionalWordChar="."/>
        <KeyWord name="čan" func="yes">
          <Overload retVal="řesúlt" descr="A &amp; B 😀"><Param name="file"/><Param name="mode"/></Overload>
          <Overload retVal="čóunt"><Param name="id"/></Overload>
        </KeyWord>
        <KeyWord name="čabín"/><KeyWord name="obj.čóunt"/>
        <KeyWord name="test"><Overload retVal="bool"><Param name="ěnabled"/></Overload></KeyWord>
        </AutoComplete></NotepadPlus>"""
    private val dict = CompletionXml.read(source).getOrThrow().single()
    private val index = CompletionIndex(dict)
    private fun tip(text: String) = index.hint(text,text.length)

    @Test fun caseAndRange() {
        val result = index.suggest("😀 ČA",5)
        assertEquals(3,result.from)
        assertEquals(5,result.to)
        assertEquals(listOf("čabín","čan"),result.words.map { it.name })
        assertEquals("obj.čóunt",index.suggest("obj.Č",5).words.single().name)
        assertEquals(1,index.prefix("Č",1).size)
        assertTrue(CompletionIndex(dict.copy(environment=Environment())).prefix("Č").isEmpty())
    }
    @Test fun overloads() {
        val h = tip("ČAN (\"x,y\", ")!!
        assertEquals(1,h.parameter)
        assertEquals(4,h.openOffset)
        assertEquals("mode",h.hints.first().active)
        assertEquals("A & B 😀",h.hints.first().signature.description)
        assertNull(h.hints.last().active)
        assertEquals("čóunt",h.hints.last().signature.returnType)
    }
    @Test fun nestedAndEscaped() {
        assertEquals("ěnabled",tip("čan(test(")!!.hints.first().active)
        val t = "čan(test(1,2) + [1,2] + \"x\\\",y\" /* , */ , // ,\r\n"
        assertEquals(1,index.hint(t,t.length,lineComments=listOf("//"),blockComment="/*" to "*/")!!.parameter)
        assertNull(tip("čan(1);"))
        assertNull(tip("čan(1;"))
        assertNull(tip("čan(1)"))
    }
    private fun forLanguage(language: String, text: String) =
        CompletionIndex(dict.copy(language = language)).hint(text,text.length)

    @Test fun pythonCommentApostropheAndFloorDivision() {
        for (eol in listOf("\n","\r","\r\n")) {
            val text = "# don't čan(, 😀" + eol + "a // b + čan(a // b, "
            val result = forLanguage("Python",text)!!
            assertEquals(text.lastIndexOf('('),result.openOffset)
            assertEquals("mode",result.hints.first().active)
            assertNull(forLanguage("python","x # čan("))
        }
    }

    @Test fun brokenSingleAndDoubleQuotesStopAtEveryLineEnd() {
        for (eol in listOf("\n","\r","\r\n")) for (q in listOf("'","\"")) {
            for (escape in listOf("","\\")) {
                val text = q + "wrong čan(" + escape + eol + "čan(1, "
                assertEquals(1,forLanguage("python",text)!!.parameter)
                assertEquals(1,forLanguage("java","čan("+q+"x"+escape+eol+",")!!.parameter)
            }
        }
        assertNull(forLanguage("javascript","`text\nčan("))
    }

    @Test fun languageSpecificMarkers() {
        for ((language,marker) in listOf("sql" to "--","asm" to ";","ini" to ";",
                "php" to "#","php" to "//","java" to "//")) {
            assertNull(forLanguage(language,"$marker čan("))
            val text = "čan(\"$marker\", $marker ' , )\r\n"
            assertEquals(1,forLanguage(language,text)!!.parameter)
        }
        assertEquals(1,forLanguage("sql","čan(/* )\r\n, */ 3,")!!.parameter)
        assertEquals(1,forLanguage("lua","čan(--[[\n ) , ]] 3,")!!.parameter)
        assertNull(forLanguage("java","/* čan(\n čan("))
        assertEquals(1,forLanguage("python","čan(/* 3,")!!.parameter)
    }

    @Test fun explicitMarkersAndPartialDelimiterAtCaret() {
        val lines = listOf("--","#")
        val block = "<!--" to "-->"
        val t = "čan(<!-- ,\r\n ) --> x, -- ) ,\n # ) ,\r\n"
        assertEquals(1,index.hint(t,t.length,lineComments=lines,blockComment=block)!!.parameter)
        val unfinished = "čan(1,xyz"
        assertEquals(1,index.hint(unfinished,6,lineComments=listOf(",x"),blockComment=null)!!.parameter)
        assertEquals(0,index.hint(unfinished,7,lineComments=listOf(",x"),blockComment=null)!!.parameter)
        assertTrue(runCatching { index.hint("",0,lineComments=listOf("")) }.isFailure)
        assertTrue(runCatching { index.hint("",0,blockComment="/*" to "") }.isFailure)
    }

    @Test fun custom() {
        val custom = source.replace("terminal=", "startFunc='[' stopFunc=']' paramSeparator='|' terminal=")
        val i = CompletionIndex(CompletionXml.read(custom).getOrThrow().single())
        val s = "čan[(a|b)|"
        assertEquals(1,i.hint(s,s.length)!!.parameter)
        assertNull(i.hint("$s]",s.length+1))
    }
    @Test fun emptyAndLarge() {
        assertTrue(index.suggest("",0).words.isEmpty())
        assertNull(tip(""))
        val t = "č😀\r\nx\ry\n".repeat(29999)+"\r\nčan(\n"
        assertEquals(90000,t.lineSequence().count())
        assertTrue(tip(t)!!.truncatedContext)
        assertEquals("file",tip(t)!!.hints[0].active)
        assertEquals(2,index.suggest(t+"ČA",t.length+2).words.size)
    }
    @Test fun partialImport() {
        val mixed = source.replace("<KeyWord name=\"čabín\"/>","<KeyWord/><KeyWord name='A' func='bad'/><alien/>")
            .replace("<Param name=\"file\"/>","<Param/>")
        val r = CompletionXml.read(mixed).getOrThrow()
        assertEquals(4,r.warnings.size)
        assertEquals(3,r.single().words.size)
        val h = CompletionIndex(r.single()).hint("čan(",4)!!
        assertTrue(h.hints.first().signature.incomplete)
        assertNull(h.hints.first().active)
        assertEquals("id",h.hints.last().active)
    }
    @Test fun fallbackAndBadEnvironment() {
        val r = CompletionXml.read("<NotepadPlus><AutoComplete><Environment paramSeparator='abc'/><KeyWord name='x'/></AutoComplete></NotepadPlus>","abc").getOrThrow()
        assertEquals(1,r.warnings.size)
        assertEquals("abc",r.single().language)
        assertEquals("x",r.single().words.single().name)
    }
    @Test fun unsafe() {
        for (s in listOf("",source.dropLast(5),"<!DOCTYPE x SYSTEM 'file:///bad'>$source",
            "<!DOCTYPE a [<!ENTITY x 'boom'>]>$source","<a>".repeat(80)+"</a>".repeat(80)))
            assertTrue(CompletionXml.read(s).isFailure)
    }
    @Test fun installedIfAvailable() {
        var count = 0
        var loaded = 0
        var words = 0
        var signatures = 0
        var issues = 0
        val dir = File("C:/Program Files/Notepad++/autoCompletion")
        for (f in dir.listFiles().orEmpty().filter { it.extension=="xml" }) {
            count++
            val result = CompletionXml.read(f.readBytes().decodeToString(throwOnInvalidSequence=true),f.nameWithoutExtension)
                .getOrNull() ?: continue
            loaded++
            issues += result.warnings.size
            for (d in result) {
                words += d.words.size
                signatures += d.words.sumOf { it.signatures.size }
                if (d.words.isNotEmpty()) assertTrue(CompletionIndex(d).prefix(d.words.first().name).isNotEmpty())
            }
        }
        println("BENCH_AC count=$count loaded=$loaded words=$words signatures=$signatures warnings=$issues")
        assertTrue(loaded==0 || words>0)
    }
}
