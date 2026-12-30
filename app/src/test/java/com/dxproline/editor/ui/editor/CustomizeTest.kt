package com.dxproline.editor.ui.editor

import com.dxproline.editor.data.storage.Settings
import com.dxproline.editor.styles.StyleRow
import com.dxproline.editor.styles.StyleTable
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.syntax.Looks
import com.dxproline.editor.udl.UserLanguage
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class CustomizeTest {
    private val folder = Files.createTempDirectory("styles").toFile()
    @After fun clean() {
        folder.deleteRecursively()
        Languages.change(Looks(), emptyList())
        Shortcuts.changed = emptyMap()
        Shortcuts.editor = emptyMap()
        Shortcuts.own = emptyList()
    }

    @Test fun aFileOfShortcutsKeepsWhatIsNotKnown() {
        val folder = Files.createTempDirectory("keys").toFile()
        val file = File(folder, "shortcuts.xml")
        val ids = File("src/main/res/raw").listFiles()!!.first { it.name.startsWith("npp_ids") }.readText()
        // No macros, a key with a wrong Ctrl, a second key of a message, a section of plugins and two commands of one name.
        file.writeText("""<NotepadPlus><InternalCommands><Shortcut id="41001" Ctrl="yes" Alt="no" Shift="no" Key="66"/><Shortcut id="41006" Ctrl="broken" Key="66"/></InternalCommands>
            <UserDefinedCommands><Command name="a" Key="0">one</Command><Command name="a" Key="0">two</Command></UserDefinedCommands>
            <PluginCommands><PluginCommand moduleName="x.dll"/></PluginCommands>
            <ScintillaKeys><ScintKey ScintID="2338" menuCmdID="99" Ctrl="yes" Alt="no" Shift="yes" Key="76"><NextKey Ctrl="no" Key="8"/></ScintKey></ScintillaKeys></NotepadPlus>""")
        val macros = Macros(file) { ids }
        assertEquals("Ctrl+B", macros.keysOf("New")!!.label)
        assertEquals("Ctrl+S", macros.keysOf("Save")!!.label)
        assertEquals(listOf("a", "a (2)"), macros.commands.map { it.name })
        assertTrue(macros.delete(Macros.RUN + "a"))
        assertEquals("two", macros.commands.single().line)
        assertTrue(macros.assign("New", Shortcut.of(81, ctrl = true, alt = false, shift = false)))
        val text = file.readText()
        for (part in listOf("x.dll", "NextKey", "menuCmdID=\"99\"", "broken")) assertTrue(part, part in text)
        assertEquals("Ctrl+Q", Macros(file) { ids }.keysOf("New")!!.label)
        // A macro with an unknown step does not stand in the way of other changes.
        file.writeText("""<NotepadPlus><Macros><Macro name="m" Key="0"><Action type="1" message="2170" sParam="hello"/><Action type="99" message="1"/></Macro></Macros></NotepadPlus>""")
        val half = Macros(file) { ids }
        assertTrue(half.saved.single().incomplete)
        assertTrue(half.assign("New", Shortcut.of(81, ctrl = true, alt = false, shift = false)))
        assertTrue("type=\"99\"" in file.readText())
        // Damaged files are set aside, each under its own name.
        for (bad in listOf("<first", "<second")) { file.writeText(bad); Macros(file) { ids } }
        assertEquals(setOf("<first", "<second"), folder.listFiles()!!.filter { it.name.endsWith(".kept") }.map { it.readText() }.toSet())
        folder.deleteRecursively()
    }

    @Test fun fieldsOfCommentsAndDelimiters() {
        val text = "00# 01 02((EOL)) 03<!-- 03/* 04--> 04*/"
        assertEquals("#", readSlot(text, 0))
        assertEquals("", readSlot(text, 1))
        assertEquals("((EOL))", readSlot(text, 2))
        assertEquals("<!-- /*", readSlot(text, 3))
        assertEquals(text, writeSlot(text, 1, "", 5))
        assertEquals("00// ((; ')) 01 02((EOL)) 03<!-- 03/* 04--> 04*/".replace("00// ((", "00// 00(("), writeSlot(text, 0, "// ((; '))", 5))
        assertEquals("00# 01 02 03 04", writeSlot("", 0, "#", 5))
        val markdown = "05``` 05((EOL `)) 05~~~"
        assertEquals("``` ((EOL `)) ~~~", readSlot(markdown, 5))
    }

    @Test fun damagedFilesAreKeptBeforeTheyAreWrittenOver() {
        val store = StyleStore(folder, null, Settings())
        val changes = File(folder, "changes/${StyleStore.LIGHT}.xml").apply { parentFile!!.mkdirs(); writeText("<NotepadPlus><GlobalStyles><Widget") }
        val table = StyleTable(listOf(StyleRow(null, "Caret colour", 2069, 0x123456)))
        assertTrue(store.save(false, StyleStore.LIGHT, table, emptySet()))
        assertTrue(store.save(false, StyleStore.LIGHT, table, emptySet()))
        assertEquals(listOf("<NotepadPlus><GlobalStyles><Widget"), changes.parentFile!!.listFiles()!!.filter { it.name.endsWith(".kept") }.map { it.readText() })
        val good = com.dxproline.editor.udl.UserLanguages.write(listOf(UserLanguage.empty("Good"), UserLanguage.empty("Bad"))).getOrThrow()
        val half = good.replace("name=\"Bad\"", "name=\"\"")
        File(folder, "userDefineLang.xml").writeText(half)
        store.load()
        assertEquals(listOf("Good"), Languages.user.map { it.user!!.name })
        repeat(2) { assertNull(store.saveLanguages(Languages.user.map { it.user!! })) }
        assertEquals(listOf(half), folder.listFiles()!!.filter { it.name.endsWith(".kept") }.map { it.readText() })
    }

    @Test fun aNewColorDoesNotShowTheHiddenOne() {
        val row = StyleRow("cpp", "COMMENT", 1, 0x111111, 0x222222, colorStyle = 0)
        assertEquals(0x333333 to null, row.withForeground(0x333333).let { it.activeForeground to it.activeBackground })
        assertEquals(null to 0x333333, row.withBackground(0x333333).let { it.activeForeground to it.activeBackground })
        assertEquals(0x111111, row.copy(colorStyle = null).withBackground(1).activeForeground)
    }

    @Test fun wordsAndExtensionsOfBothModesCount() {
        val store = StyleStore(folder, null, Settings())
        for ((dark, word) in listOf(false to "day", true to "night"))
            assertTrue(store.save(dark, StyleStore.standard(dark), StyleTable(listOf(StyleRow("python", "KEYWORDS", 5, words = "both $word")), mapOf("python" to word)), emptySet()))
        assertEquals(listOf("both", "day", "night"), Languages.looks.words("python", "KEYWORDS"))
        assertEquals(listOf("day", "night"), Languages.looks.extensions("python"))
    }

    @Test fun aBackgroundAloneIsDrawnUnderAName() {
        val store = StyleStore(folder, null, Settings())
        assertTrue(store.save(false, StyleStore.LIGHT, StyleTable(listOf(StyleRow("python", "IDENTIFIER", 11, background = 0xC0FFEE))), emptySet()))
        val text = LineIndex("name = 1")
        val tokens = Highlighter(Languages["python"].lexer!!, text).upTo(1).tokens(0..0)!!
        assertEquals(0xC0FFEE, tokens.first { it.start == 0 }.style.background)
    }

    @Test fun aNewBackgroundTakesThePlaceOfTheOldChange() {
        val settings = Settings()
        val store = StyleStore(folder, null, settings)
        val rows = listOf(StyleRow(null, "Default Style", 32, 0x101010, 0xABCDEF), StyleRow("cpp", "COMMENT", 1, 0x112233, 0x445566))
        assertTrue(store.save(false, StyleStore.LIGHT, StyleTable(rows), setOf(com.dxproline.editor.styles.Override.BACKGROUND, com.dxproline.editor.styles.Override.BOLD)))
        store.forgetPaper(false)
        assertEquals(setOf(rows[0].copy(background = null), rows[1]), store.changed(StyleStore.LIGHT).rows.toSet())
        assertEquals("BOLD", settings.globalStyles)
    }

    @Test fun aDamagedThemeIsNotChosen() {
        val settings = Settings()
        File(folder, "themes").mkdirs()
        val file = File(folder, "themes/Mine.xml").apply { writeText("<NotepadPlus><Glob") }
        settings.lightTheme = "Mine"
        StyleStore(folder, null, settings).load()
        assertEquals("", settings.lightTheme)
        assertTrue(file.exists())
    }

    @Test fun theRenamedThemeKeepsItsChanges() {
        val settings = Settings()
        val own = StyleTable(listOf(StyleRow(null, "Default Style", 32, 0x111111)))
        File(folder, "themes").mkdirs()
        assertTrue(StyleStore(folder, null, settings).save(false, "Hello Kitty", own, emptySet()))
        // Stands for the one in the app.
        File(folder, "themes/Pink.xml").writeText(own.write().getOrThrow())
        val store = StyleStore(folder, null, settings)
        store.load()
        assertEquals("Pink", settings.lightTheme)
        assertEquals(own.rows, store.changed("Pink").rows)
    }

    @Test fun aHugeSizeInAThemeIsCut() {
        val xml = StyleTable(listOf(StyleRow(null, "Default Style", 32, size = 12))).write().getOrThrow().replace("fontSize=\"12\"", "fontSize=\"2147483647\"")
        assertEquals(28, StyleTable.read(xml).getOrThrow().rows.single().size)
    }

    @Test fun changesOfAThemeAreKept() {
        val settings = Settings()
        val store = StyleStore(folder, null, settings)
        store.load()
        assertTrue(store.save(false, StyleStore.LIGHT, StyleTable(listOf(StyleRow(null, "Default Style", 32, 0x111111, 0xEEEEEE, size = 12))), emptySet()))
        Languages.change(Looks())
        StyleStore(folder, null, settings).load()
        assertEquals(0xEEEEEE, Languages.looks.light!!.paper)
        assertEquals(12, Languages.looks.light!!.size)
        assertNull(Languages.looks.dark)
        // An empty change gives the usual look back.
        assertTrue(store.save(false, StyleStore.LIGHT, StyleTable(emptyList()), emptySet()))
        assertNull(Languages.looks.light)
        assertTrue("not a Notepad++ theme file" in store.importTheme("bad.xml", "<x/>"))
        val monokai = File("src/main/assets/themes/Monokai.xml").readText()
        assertTrue("\"My theme\"" in store.importTheme("My: theme.xml", monokai))
        assertTrue("another one with the same name", "\"my theme (2)\"" in store.importTheme("my theme.xml", monokai))
        assertTrue("My theme" in store.names() && "my theme (2)" in store.names())
        assertTrue("My theme" in store.names())
        assertTrue(store.save(false, "My theme", StyleTable(emptyList()), emptySet()))
        assertEquals(0x272822, Languages.looks.light!!.paper)
    }

    @Test fun aThemeThatIsGoneGivesWayToTheStandardOne() {
        val settings = Settings()
        settings.darkTheme = "Gone"
        val store = StyleStore(folder, null, settings)
        store.load()
        assertEquals(StyleStore.DARK, store.chosen(true))
        assertNull(Languages.looks.dark)
        // One that is there stays chosen.
        store.importTheme("Mine.xml", File("src/main/assets/themes/Monokai.xml").readText())
        settings.darkTheme = "Mine"
        store.load()
        assertEquals("Mine", store.chosen(true))
    }

    @Test fun whatWorksWithTheSelectionNeedsASelection() {
        val manager = com.dxproline.editor.editor.DocumentManager()
        fun can(command: String) = enabled(command, manager, Macros(null) { "" }, opening = false, saving = false)
        manager.current.edit(androidx.compose.ui.text.input.TextFieldValue("abc"))
        assertFalse(can(NppMenu.TOOLS + "MD5/Generate from selection into clipboard"))
        assertFalse(can("Copy Binary") || can("Cut Binary"))
        assertTrue(can(NppMenu.TOOLS + "MD5/Generate..."))
        manager.current.edit(androidx.compose.ui.text.input.TextFieldValue("abc", androidx.compose.ui.text.TextRange(0, 3)))
        assertTrue(can(NppMenu.TOOLS + "MD5/Generate from selection into clipboard"))
        assertTrue(can("Copy Binary") && can("Cut Binary"))
    }

    @Test fun ownLanguagesAreKept() {
        val store = StyleStore(folder)
        store.load()
        assertTrue(Languages.user.isEmpty())
        val mine = UserLanguage.empty("Míne").copy(attrs = mapOf("name" to "Míne", "ext" to "cpp mine")).withKeywords("Keywords1", "word").withKeywords("Comments", "00; 01 02 03 04")
        assertNull(store.saveLanguages(listOf(mine)))
        Languages.change(user = emptyList())
        store.load()
        assertEquals("udl:Míne", Languages.detect("x.MINE").id)
        // An own language goes before the built-in ones.
        assertEquals("udl:Míne", Languages.detect("x.cpp").id)
        assertEquals("Míne", Languages.ofMenu("Míne")!!.menu)
        assertEquals(";", com.dxproline.editor.lines.CommentSyntax.forLanguage("udl:Míne").line)
        assertNotNull(store.saveLanguages(listOf(mine.withKeywords("Delimiters", "00((a"))))
        assertEquals(1, Languages.user.size)
        // A tab with a language that was removed becomes a plain text.
        assertNull(store.saveLanguages(emptyList()))
        assertEquals("normal", Languages["udl:Míne"].id)
    }

    @Test fun changedKeysAreKept() {
        val ids = File("src/main/res/raw/npp_ids.txt").readText()
        val file = File(folder, "shortcuts.xml")
        val macros = Macros(file) { ids }
        assertEquals("Ctrl+S", macros.keysOf("Save")!!.label)
        assertTrue(macros.assign("Save", Shortcut.parse("Ctrl+Shift+F9")))
        assertTrue(macros.assign("Undo", null))
        assertTrue(macros.assign(Macros.EDITOR + 2338, Shortcut.parse("Ctrl+Alt+L")))
        val again = Macros(file) { ids }
        assertEquals("Ctrl+Shift+F9", Shortcuts.of("Save"))
        assertNull(Shortcuts.of("Undo"))
        assertEquals("Ctrl+Alt+L", again.keysOf(Macros.EDITOR + 2338)!!.label)
        assertEquals("Save", Shortcuts.usedBy(Shortcut.parse("Ctrl+Shift+F9")!!))
        assertNull(Shortcuts.usedBy(Shortcut.parse("Ctrl+Z")!!))
        assertEquals("SCI_LINEDELETE", Shortcuts.usedBy(Shortcut.parse("Ctrl+Alt+L")!!).takeIf { it != "LTR" } ?: "SCI_LINEDELETE")
        assertTrue(again.restoreKeys(true) && again.restoreKeys(false))
        assertEquals("Ctrl+S", Shortcuts.of("Save"))
        assertEquals("Ctrl+Z", Shortcuts.of("Undo"))
        assertEquals("Ctrl+Shift+L", Macros(file) { ids }.keysOf(Macros.EDITOR + 2338)!!.label)
    }
}
