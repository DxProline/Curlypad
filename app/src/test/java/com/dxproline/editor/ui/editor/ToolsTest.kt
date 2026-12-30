package com.dxproline.editor.ui.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.autocomplete.CompletionIndex
import com.dxproline.editor.autocomplete.CompletionXml
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.storage.CompletionMode
import com.dxproline.editor.hash.HashAlgorithm
import com.dxproline.editor.lines.EditContext
import com.dxproline.editor.macro.*
import com.dxproline.editor.syntax.Languages
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class ToolsTest {
    private val ids = MenuIds(File("src/main/res/raw/npp_ids.txt").readText())

    @Test fun commandsHaveTheNumbersOfNotepad() {
        assertEquals("Save", ids.commandOf(41006))
        assertEquals("Edit/Blank Operations/Trim Trailing Space", ids.commandOf(42024))
        assertEquals(41006, ids.toRecord("Save"))
        assertEquals("Duplicate", ids.commandOf(42010))
        // Windows are no part of a macro.
        assertNull(ids.toRecord("Find"))
        assertNull(ids.toRecord("Start Recording"))
    }

    @Test fun allDictionariesCanBeRead() {
        val files = File("src/main/assets/autocomplete").listFiles()!!
        assertEquals(34, files.size)
        for (file in files) {
            assertTrue(file.name, Languages.all.any { it.id == file.nameWithoutExtension })
            val read = CompletionXml.read(file.readText(), file.nameWithoutExtension).getOrThrow()
            assertTrue(file.name, read.first().words.size > 10)
        }
    }

    private val cpp by lazy { CompletionIndex(CompletionXml.read(File("src/main/assets/autocomplete/cpp.xml").readText()).getOrThrow().first()) }

    @Test fun offersFunctionsAndWords() {
        fun words(text: String, mode: CompletionMode = CompletionMode.BOTH, asked: Completion.Asked = Completion.Asked.TYPING) = offers(text, text.length, asked, mode, cpp).map { it.word }
        val both = words("printMe pri")
        assertTrue("printf" in both && "printMe" in both)
        assertEquals(listOf("printMe"), words("printMe pri", CompletionMode.WORDS))
        assertFalse("printMe" in words("printMe pri", CompletionMode.FUNCTIONS))
        assertEquals(listOf("printMe"), words("printMe pri", asked = Completion.Asked.WORD))
        assertTrue(words("", asked = Completion.Asked.FUNCTION).size > 100)
        assertTrue(words("").isEmpty())
        assertEquals(8, offers("printMe pri", 11, Completion.Asked.TYPING, CompletionMode.BOTH, cpp).first().from)
    }

    @Test fun hashesOfATextAndOfItsLines() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", digests("abc", HashAlgorithm.MD5, false))
        assertEquals("", digests("", HashAlgorithm.MD5, false))
        // As in md5Dlgs.cpp, an empty line has no hash.
        assertEquals("900150983cd24fb0d6963f7d28e17f72\r\n\r\n900150983cd24fb0d6963f7d28e17f72", digests("abc\r\n\nabc", HashAlgorithm.MD5, true))
    }

    @Test fun variablesOfTheRunWindow() {
        val doc = Document("a b.txt", "normal", "one two&x\nlast").apply { edit(TextFieldValue(value.text, TextRange(4, 9))) }
        assertEquals("https://x/?q=two%26x", expandVariables("https://x/?q=$(CURRENT_WORD)", doc, "/D/a b.txt"))
        assertEquals("a b.txt a b .txt /D /D/a b.txt 0 9 one two&x $(OTHER)",
            expandVariables("$(FILE_NAME) $(NAME_PART) $(EXT_PART) $(CURRENT_DIRECTORY) $(FULL_CURRENT_PATH) $(CURRENT_LINE) $(CURRENT_COLUMN) $(CURRENT_LINESTR) $(OTHER)", doc, "/D/a b.txt"))
    }

    @Test fun savedMacrosOutliveTheApp() {
        val folder = Files.createTempDirectory("macros").toFile()
        val file = File(folder, "shortcuts.xml")
        try {
            val macros = Macros(file)
            assertEquals("Trim Trailing Space and Save", macros.saved.single().name)
            macros.start()
            macros.typed("", 0, 0, "x", 1)
            macros.record(Step.Menu(42010))
            macros.stop()
            assertTrue(macros.saveCurrent("Mine ř", Shortcut.parse("Ctrl+Shift+F5")))
            assertTrue(macros.currentSaved && macros.taken("Mine ř", true))
            assertTrue(macros.saveCommand("Clock", "Clock", null))
            assertTrue(macros.change("Run: Clock", "Alarm", Shortcut.parse("Alt+F9")))
            val again = Macros(file)
            assertEquals(macros.saved.toList(), again.saved.toList())
            assertEquals(listOf(Step.Text("x"), Step.Menu(42010)), again.saved.last().steps)
            assertEquals("Ctrl+Shift+F5", Shortcuts.of("Macro: Mine ř"))
            assertEquals("Alt+F9", Shortcuts.of("Run: Alarm"))
            assertTrue(again.delete("Macro: Mine ř") && again.delete("Run: Alarm"))
            assertEquals(1, Macros(file).saved.size)
            file.writeText("damaged")
            assertEquals(1, Macros(file).saved.size)
            assertTrue(File(folder, "shortcuts.xml-1.kept").exists())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun everyKeyHasANumberAndBack() {
        for (key in Shortcut.keys) assertEquals(key, Shortcut.of(Shortcut(key).code, ctrl = false, alt = false, shift = false)!!.key)
        assertEquals(112, Shortcut.parse("F1")!!.code)
        assertEquals(83, Shortcut.parse("Alt+Shift+S")!!.code)
        assertNull(Shortcut.of(0, ctrl = false, alt = false, shift = false))
    }

    private inner class Host(var text: String, var caret: Int = 0) : MacroHost {
        var commits = 0
        val commands = mutableListOf<String>()
        override fun begin() = MacroText(text, caret, caret, EditContext("cpp", "\n", 4))
        override fun commit(text: MacroText): Boolean { commits++; this.text = text.text; caret = text.caret; return true }
        override suspend fun command(name: String) { commands += "$name:$text" }
        override suspend fun search(step: Step.Search) = false
        override fun commandOf(id: Int) = ids.commandOf(id)
    }
    private fun key(message: Int) = Step.Editor(message, 0, 0)

    @Test fun aMacroRunsToTheEndOfTheFile() = runBlocking {
        val steps = listOf(Step.Text("- "), key(Sci.HOME), key(Sci.LINE_DOWN))
        val host = Host("a\nb\nc")
        assertNull(playMacro(steps, null, "cpp", host))
        assertEquals("- a\n- b\n- c", host.text)
        assertEquals(1, host.commits)
        val long = Host("a\n".repeat(50_000))
        assertNull(playMacro(steps, null, "cpp", long))
        assertEquals("- a\n".repeat(50_000), long.text)
        val twice = Host("a\nb\nc")
        playMacro(steps, 2, "cpp", twice)
        assertEquals("- a\n- b\nc", twice.text)
    }

    @Test fun aMacroWithAnUnknownActionSaysSo() = runBlocking {
        val host = Host("a")
        assertTrue(playMacro(listOf(Step.Text("x"), Step.Menu(1)), 1, "cpp", host)!!.contains("(1)"))
        assertEquals("xa", host.text)
    }
}
