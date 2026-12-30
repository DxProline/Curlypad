package com.dxproline.editor.macro

import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class MacrosTest {
    private val next = Macro("néxt",listOf(Step.Menu(1)))
    private val write = Macro("č&á",listOf(Step.Text("ř😀\r\n\n\r\t&\"<>")))
    @Test fun roundTrip() {
        val m = write.copy(steps=write.steps + Step.Menu(7) + Step.Search("č","&",2,3,1609) +
            Step.Editor(2300,0,0),ctrl=true,key=68)
        val xml = MacroXml.save(m).getOrThrow()
        assertEquals(m,MacroXml.load(xml).getOrThrow().single())
    }
    @Test fun preserved() {
        val old = MacroXml.save(next,"<NotepadPlus><Other x='4'/><Macros/></NotepadPlus>").getOrThrow()
        assertTrue(MacroXml.save(next,old).isFailure)
        val saved = MacroXml.save(write,old).getOrThrow()
        assertTrue(saved.contains("Other"))
        assertEquals(listOf(next,write),MacroXml.load(saved).getOrThrow())
        assertEquals(2,MacroXml.load(MacroXml.save(next,saved,true).getOrThrow()).getOrThrow().size)
    }
    @Test fun damaged() {
        for (s in listOf("", "<q>", "<!DOCTYPE a [<!ENTITY x SYSTEM 'file:///bad'>]><a>&x;</a>"))
            assertTrue(MacroXml.load(s).isFailure)
    }
    @Test fun mixedImport() {
        val xml = """<NotepadPlus><Macros>
          <Macro name="ok"><Action type="2" message="0" wParam="1"/></Macro>
          <Macro name="bad" Key="abc"><Action type="2" message="0" wParam="2"/></Macro>
          <Unknown/>
          <Macro name="partial">
            <Action type="1" message="2170" sParam="ř"/>
            <Action type="99" message="0"/>
            <Action type="1" message="2170" sParam="😀"/>
          </Macro>
          <Macro name="last"><Action type="2" message="0" wParam="3"/></Macro>
        </Macros></NotepadPlus>"""
        val result = MacroXml.load(xml).getOrThrow()
        assertEquals(listOf("ok","partial","last"), result.map { it.name })
        assertEquals(3,result.warnings.size)
        assertEquals(2,result[1].steps.size)
        assertTrue(result[1].incomplete)
        assertTrue(MacroXml.save(result[1]).isFailure)
        assertFalse(result.last().incomplete)
    }
    @Test fun incompleteSearch() {
        val result = MacroXml.load("<NotepadPlus><Macros><Macro name='x'><Action type='3' message='1700'/></Macro></Macros></NotepadPlus>").getOrThrow()
        assertTrue(result.isEmpty() && result.warnings.isNotEmpty())
    }

    @Test fun commandsOfTheRunMenu() {
        val commands = listOf(RunCommand("Wiki & co", "https://en.wikipedia.org/wiki/Special:Search?search=$(CURRENT_WORD)&a=<b>", 114, alt = true), RunCommand("app", "Calčulator"))
        val xml = MacroXml.write(listOf(next, write), commands).getOrThrow()
        assertEquals(commands, MacroXml.loadCommands(xml).getOrThrow())
        assertEquals(listOf(next, write), MacroXml.load(xml).getOrThrow())
    }

    private val context = com.dxproline.editor.lines.EditContext("cpp", "\n", 4)
    private fun play(text: String, caret: Int, steps: List<Step>) = MacroText(text, caret, caret, context).apply { steps.forEach { step ->
        when (step) {
            is Step.Text -> type(step.text)
            is Step.Editor -> assertTrue(send(step.message, step.w))
            is Step.Search -> assertEquals(true, search(step))
            is Step.Menu -> fail()
        }
    } }

    /** Whatever the keyboard did, the recorded steps do the same. */
    @Test fun recordedTypingRepeatsTheEdit() {
        fun check(before: String, from: Int, to: Int, after: String, caret: Int) {
            val text = MacroText(before, from, to, context)
            for (step in typedSteps(before, from, to, after, caret)) if (step is Step.Text) text.type(step.text) else (step as Step.Editor).let { text.send(it.message) }
            assertEquals("$before > $after", after to caret, text.text to text.caret)
        }
        check("", 0, 0, "a", 1)
        check("ab", 1, 1, "a(", 2)
        check("ab", 1, 1, "a()b", 2)
        check("a()b", 2, 2, "ab", 1)
        check("teh", 3, 3, "the ", 4)
        check("a😀", 3, 3, "a", 1)
        check("a\r\nb", 3, 3, "ab", 1)
        check("a\r\nb", 1, 1, "ab", 1)
        check("hello world", 0, 5, "x world", 1)
        check("hello world", 0, 5, " world", 0)
        check("hello world", 6, 11, "hello (world)", 13)
        check("aaaa", 2, 2, "aaa", 1)
        check("aaaa", 2, 2, "aaaaa", 3)
        check("aa", 0, 1, "aa", 1)
        check("  if {", 6, 6, "  if {\n      ", 13)
        check("abc", 1, 1, "axc", 2)
        check("(x)", 2, 2, "(x)", 3)
        check("😀", 0, 0, "😁", 2)
    }

    @Test fun aRecordingKeepsOnlyTheResult() {
        val steps = mutableListOf<Step>()
        listOf(Step.Text("t"), Step.Text("eh"), Step.Editor(Sci.DELETE_BACK, 0, 0), Step.Editor(Sci.DELETE_BACK, 0, 0), Step.Text("he"), Step.Editor(Sci.HOME, 0, 0), Step.Text("x")).forEach(steps::record)
        assertEquals(listOf(Step.Text("the"), Step.Editor(Sci.HOME, 0, 0), Step.Text("x")), steps)
    }

    @Test fun keysMoveAsInTheEditor() {
        fun at(text: String, caret: Int, vararg messages: Int) = play(text, caret, messages.map { Step.Editor(it, 0, 0) }).caret
        assertEquals(9, at("abcd\nx\nabcd", 3, Sci.LINE_DOWN, Sci.LINE_DOWN).minus(1))
        assertEquals(6, at("abcd\nx\nabcd", 3, Sci.LINE_DOWN))
        assertEquals(1, at("\tx\nabcdef", 7, Sci.LINE_UP))
        assertEquals(3, at("abc", 1, Sci.LINE_DOWN, Sci.LINE_END))
        assertEquals(2, at("  ab", 4, Sci.VC_HOME))
        assertEquals(0, at("  ab", 2, Sci.VC_HOME))
        assertEquals(4, at("foo bar", 0, Sci.WORD_RIGHT))
        assertEquals(4, at("foo bar", 7, Sci.WORD_LEFT))
        assertEquals(3, at("a\r\nb", 1, Sci.CHAR_RIGHT))
        assertEquals(0, at("a\r\nb", 4, Sci.DOCUMENT_START))
        val selected = play("one two", 0, listOf(Step.Editor(Sci.WORD_RIGHT + 1, 0, 0), Step.Editor(Sci.UPPER, 0, 0), Step.Editor(Sci.CUT, 0, 0), Step.Editor(Sci.DOCUMENT_END, 0, 0), Step.Editor(Sci.PASTE, 0, 0)))
        assertEquals("twoONE ", selected.text)
        assertTrue(selected.clipChanged)
    }

    @Test fun searchesOfAMacro() {
        val flags = Finding.DOWN or Finding.WRAP
        val text = play("a b a b", 0, listOf(Step.Search("b", null, 0, flags, Finding.NEXT), Step.Text("x"), Step.Search("a", "yy", 0, flags, Finding.REPLACE_ALL)))
        assertEquals("yy x yy b", text.text)
        assertNull(MacroText("", 0, 0, context).search(Step.Search("a", null, 0, flags, Finding.MARK_ALL)))
        assertEquals(false, MacroText("a", 0, 0, context).search(Step.Search("(", null, 2, flags, Finding.NEXT)))
    }

    @Test(expected = MacroTooLarge::class) fun aMacroCannotGrowWithoutLimit() {
        MacroText("", 0, 0, context, maxLength = 100).run { repeat(200) { type("a") } }
    }
}
