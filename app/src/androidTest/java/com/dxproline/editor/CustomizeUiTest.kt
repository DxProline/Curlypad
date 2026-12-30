package com.dxproline.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.syntax.Looks
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.editor.NppMenu
import com.dxproline.editor.ui.editor.Shortcuts
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Themes, own languages and changed shortcuts. Run it like [EditorUiTest]. */
@OptIn(ExperimentalTestApi::class)
class CustomizeUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val editor get() = rule.onAllNodes(hasSetTextAction()).onLast()

    @Before fun start() {
        bePatient(completeMenu = true)
        File(app.filesDir, "session").deleteRecursively()
        clean()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    @After fun stop() {
        scenario.close()
        clean()
        forgetSettings()
    }
    /** The tests share one process, so what is kept in memory has to go too. */
    private fun clean() {
        File(app.filesDir, "shortcuts.xml").delete()
        File(app.filesDir, "styles").deleteRecursively()
        Languages.change(Looks(), emptyList())
        Shortcuts.changed = emptyMap()
        Shortcuts.editor = emptyMap()
        Shortcuts.own = emptyList()
    }
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        rule.waitForIdle()
        return result!!.getOrThrow()
    }
    private val value get() = model { documents.current.value }
    private fun load(text: String, from: Int = 0, to: Int = from, language: String? = null) = model {
        language?.let { documents.current.chooseLanguage(it) }
        documents.current.edit(TextFieldValue(text, TextRange(from, to)))
    }
    private fun menu(vararg path: String) {
        rule.onNodeWithText(NppMenu.shown(path[0])).performScrollTo().performClick()
        path.drop(1).forEach { rule.onAllNodes(hasText(NppMenu.shown(it)) and hasClickAction()).onLast().performScrollTo().performClick() }
        rule.waitForIdle()
    }
    private fun keys(key: Key, held: List<Key> = emptyList()) {
        editor.requestFocus()
        editor.performKeyInput {
            held.forEach { keyDown(it) }
            pressKey(key)
            held.reversed().forEach { keyUp(it) }
        }
        rule.waitForIdle()
    }
    private fun button(text: String) {
        rule.onAllNodes(hasText(text) and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    /** Chooses [value] in the box [label]. */
    private fun pick(label: String, value: String) {
        rule.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
        rule.onAllNodes(hasText(value) and hasClickAction()).onLast().performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test fun aThemeIsChosenAndStays() {
        load("int a; // note", language = "cpp")
        menu("Settings", "Style Configurator...")
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Select theme:").fetchSemanticsNodes().isNotEmpty() }
        pick("Select theme:", "Monokai")
        // Nothing changes before it is saved.
        assertNull(Languages.looks.light)
        button("Save & Close")
        assertEquals(0x272822, Languages.looks.light!!.paper)
        scenario.recreate()
        assertEquals(0x272822, Languages.looks.light!!.paper)
        menu("Settings", "Style Configurator...")
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Monokai").fetchSemanticsNodes().isNotEmpty() }
        button("Cancel")
        assertEquals("int a; // note", value.text)
    }

    @Test fun oneStyleIsChanged() {
        load("int a;", language = "cpp")
        menu("Settings", "Style Configurator...")
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Language:").fetchSemanticsNodes().isNotEmpty() }
        pick("Language:", "C++")
        pick("Style:", "TYPE WORD")
        rule.onNode(hasText("Foreground color") and hasClickAction()).performScrollTo().performClick()
        rule.onNodeWithContentDescription("Color FF0000").performClick()
        button("OK")
        rule.onNode(hasText("Underline") and hasClickAction()).performScrollTo().performClick()
        button("Save & Close")
        val style = Languages["cpp"].style("TYPE WORD")!!
        assertEquals(0xFF0000, style.color)
        assertTrue(style.underline)
        menu("Settings", "Style Configurator...")
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Undo all my changes").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Undo all my changes").performScrollTo().performClick()
        button("Save & Close")
        assertNull(Languages.looks.light)
    }

    @Test fun whatWasBegunIsNotLost() {
        load("a = 1", language = "python")
        menu("Settings", "Style Configurator...")
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Language:").fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText("Foreground color") and hasClickAction()).performScrollTo().performClick()
        rule.onNodeWithContentDescription("Color FF0000").performClick()
        button("OK")
        // Another theme and back.
        pick("Select theme:", "Monokai")
        pick("Select theme:", "Default (stylers.xml)")
        // The phone is turned while a word is written, with a space at its end.
        pick("Language:", "Python")
        pick("Style:", "KEYWORDS")
        rule.onNode(hasSetTextAction() and hasText("User-defined keywords:")).performScrollTo().performTextInput("alpha  beta ")
        scenario.recreate()
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Save & Close").fetchSemanticsNodes().isNotEmpty() }
        // A theme that comes meanwhile is offered at once, and the dark mode of the phone gets nothing of the light one.
        model { styles.importTheme("Fresh.xml", styles.table("Monokai")!!.write().getOrThrow()) }
        rule.onNodeWithText("Select theme:").performScrollTo()
        rule.waitUntil(5_000) { model { settings.look = com.dxproline.editor.data.storage.Look.DARK }; true }
        button("Save & Close")
        val light = Languages.looks.light!!
        assertEquals(0xFF0000, light.ink)
        assertEquals(listOf("alpha", "beta"), Languages.looks.words("python", "KEYWORDS"))
        assertNull(Languages.looks.dark)
        assertTrue("Fresh" in model { styles.names() })
        model { settings.look = com.dxproline.editor.data.storage.Look.LIGHT }
    }

    @Test fun anOwnLanguageIsDefinedAndUsed() {
        menu("Language", "User Defined Language", "Define your language...")
        button("Create New...")
        rule.onNode(hasSetTextAction() and hasText("Name:")).performTextInput("Mine")
        button("OK")
        rule.onNode(hasSetTextAction() and hasText("Ext.:")).performScrollTo().performTextInput("mine")
        rule.onNodeWithText("Keyword Lists").performScrollTo().performClick()
        rule.onAllNodes(hasSetTextAction() and hasText("Keywords")).onFirst().performScrollTo().performTextInput("alpha beta")
        rule.onNodeWithText("Comment & Number").performScrollTo().performClick()
        rule.onAllNodes(hasSetTextAction() and hasText("Open")).onFirst().performScrollTo().performTextInput("//")
        button("Save & Close")
        assertEquals("udl:Mine", Languages.detect("x.mine").id)
        load("alpha\nx", 0)
        menu("Language", "Mine")
        assertEquals("udl:Mine", model { documents.current.language })
        keys(Key.Q, listOf(Key.CtrlLeft))
        assertTrue(value.text, value.text.startsWith("//"))
        scenario.recreate()
        assertEquals("udl:Mine", model { documents.current.language })
    }

    @Test fun aShortcutIsChangedAndRestored() {
        load("abc", 3)
        editor.performTextInput("d")
        menu("Settings", "Shortcut Mapper...")
        rule.onNode(hasSetTextAction() and hasText("Filter:")).performTextInput("undo")
        rule.onNodeWithContentDescription("Clear Edit/Undo").performClick()
        button("Close")
        keys(Key.Z, listOf(Key.CtrlLeft))
        assertEquals("abcd", value.text)
        menu("Settings", "Shortcut Mapper...")
        button("Restore defaults")
        button("Close")
        keys(Key.Z, listOf(Key.CtrlLeft))
        assertEquals("abc", value.text)
    }

    @Test fun aKeyOfTheTextIsTaken() {
        load("one\ntwo\nthree", 5)
        keys(Key.L, listOf(Key.CtrlLeft, Key.ShiftLeft))
        assertEquals("one\nthree", value.text)
        menu("Settings", "Shortcut Mapper...")
        rule.onNodeWithText("Scintilla commands").performScrollTo().performClick()
        rule.onNode(hasSetTextAction() and hasText("Filter:")).performTextInput("LINEDELETE")
        rule.onNodeWithContentDescription("Clear SCI_LINEDELETE").performClick()
        button("Close")
        keys(Key.L, listOf(Key.CtrlLeft, Key.ShiftLeft))
        assertEquals("one\nthree", value.text)
    }
}
