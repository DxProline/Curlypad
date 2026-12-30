package com.dxproline.editor.styles

import java.io.File
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class StyleTableTest {
    private val xml = """<NotepadPlus>
        <LexerStyles><LexerType name="čustom">
          <WordsStyle name="😀" styleID="1" fgColor="aa00FF" bgColor="00CDEF" fontStyle="3"/>
          <WordsStyle name="Sečond" styleID="1" fontStyle="4" fgColor="000000" colorStyle="2"/>
          <WordsStyle name="Sečond" styleID="2" fontStyle="10"/>
        </LexerType></LexerStyles>
        <GlobalStyles><WidgetStyle name="Líne" styleID="1" bgColor="123456"/></GlobalStyles>
        </NotepadPlus>"""
    private val table = StyleTable.read(xml).getOrThrow()

    @Test fun rgbAndBits() {
        val r = table.named("čustom","😀").single()
        assertTrue(r.bold && r.italic && !r.underline)
        assertEquals(0xAA00FF,r.foreground)
        assertEquals(0x00CDEF,r.background)
        assertEquals(r.foreground,r.activeForeground)
    }
    @Test fun duplicatesAndDisabledColors() {
        assertEquals(2,table.numbered("čustom",1).size)
        val rows = table.named("čustom","Sečond")
        assertEquals(2,rows.size)
        assertTrue(rows.first().underline)
        assertEquals(0,rows.first().foreground)
        assertNull(rows.first().activeForeground)
        assertTrue(rows.last().italic && !rows.last().bold)
    }
    @Test fun global() {
        val style = table.numbered(null,1).single()
        assertNull(style.foreground)
        assertEquals(0x123456,style.background)
        assertNull(style.fontStyle)
        assertTrue(table.named(null,"").isEmpty())
    }
    @Test fun damaged() {
        for (s in listOf("", "<x/>",xml.dropLast(2),"<!DOCTYPE x SYSTEM 'file:///bad'>$xml"))
            assertTrue(StyleTable.read(s).isFailure)
    }
    @Test fun recoverItems() {
        val result = StyleTable.read(xml.replace("aa00FF","xx00FF").replace("<GlobalStyles>","<GlobalStyles><Unknown/>")).getOrThrow()
        assertEquals(3,result.rows.size)
        assertEquals(2,result.warnings.size)
        assertTrue(result.warnings.first().path.contains("WordsStyle"))
        assertEquals(4,StyleTable.read(xml.replace("styleID","bad")).getOrThrow().warnings.size)
    }
    @Test fun mixedAndLarge() {
        val custom = xml.replace("<LexerStyles>", "\r\n \r \n".repeat(30000)+"<LexerStyles>")
        val t = StyleTable.read(custom).getOrThrow()
        assertEquals(table.rows,t.rows)
        repeat(90000) { assertTrue(t.named("čustom","😀").single().bold) }
    }
    @Test fun installedIfAvailable() {
        val home = File("C:/Program Files/Notepad++")
        val sources = listOf(File(home,"stylers.model.xml"),File(home,"stylers.xml")) +
            File(home,"themes").listFiles().orEmpty().filter { it.extension=="xml" }
        var n = 0
        var rows = 0
        var issues = 0
        for (f in sources.filter { it.isFile && it.canRead() }) {
            val table = StyleTable.read(f.readBytes().decodeToString(throwOnInvalidSequence=true)).getOrThrow()
            n++
            issues += table.warnings.size
            rows += table.rows.size
        }
        println("BENCH_STYLES files=$n rows=$rows warnings=$issues")
        assertTrue(n==0 || rows>=n)
    }
}
