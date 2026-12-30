package com.dxproline.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.editor.NppMenu
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
/** The groups of the Edit menu that work with lines, and matching braces. Run it like [EditorUiTest]. */
@OptIn(ExperimentalTestApi::class)
class LinesUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val editor get() = rule.onAllNodes(hasSetTextAction()).onLast()

    @Before fun start() {
        bePatient()
        File(app.filesDir, "session").deleteRecursively()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    @After fun stop() {
        scenario.close()
        forgetSettings()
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
    private fun undo() {
        keys(Key.Z, listOf(Key.CtrlLeft))
    }

    @Test fun linesAreSortedJoinedAndCleaned() {
        load("b 10\nA 9\n\nb 10")
        menu("Edit", "Line Operations", "Sort Lines Lexicographically Ascending")
        assertEquals("\nA 9\nb 10\nb 10", value.text)
        menu("Edit", "Line Operations", "Remove Consecutive Duplicate Lines")
        menu("Edit", "Line Operations", "Remove Empty Lines")
        assertEquals("A 9\nb 10", value.text)
        undo(); undo(); undo()
        assertEquals("b 10\nA 9\n\nb 10", value.text)
        menu("Edit", "Blank Operations", "EOL to Space")
        assertFalse('\n' in value.text)
    }

    @Test fun commentsFollowTheLanguage() {
        load("  int x;\ny();", 0, 13, "cpp")
        keys(Key.Q, listOf(Key.CtrlLeft))
        assertEquals("  // int x;\n// y();", value.text)
        keys(Key.Q, listOf(Key.CtrlLeft))
        assertEquals("  int x;\ny();", value.text)
        menu("Edit", "Comment/Uncomment", "Block Comment")
        assertTrue(value.text, value.text.startsWith("/*") && value.text.endsWith("*/"))
        load("abc", 0, 0, "normal")
        keys(Key.Q, listOf(Key.CtrlLeft))
        rule.onNodeWithText("no comments of this kind", substring = true).assertExists()
        rule.onNodeWithText("OK").performClick()
        assertEquals("abc", value.text)
    }

    @Test fun shortcutsMoveLinesAndChangeCase() {
        load("one\ntwo\nthree", 4)
        keys(Key.DirectionUp, listOf(Key.CtrlLeft, Key.ShiftLeft))
        assertEquals("two\none\nthree", value.text)
        assertEquals(0, value.selection.start)
        keys(Key.DirectionDown, listOf(Key.CtrlLeft, Key.ShiftLeft))
        keys(Key.DirectionDown, listOf(Key.CtrlLeft, Key.ShiftLeft))
        assertEquals("one\nthree\ntwo", value.text)
        load("Also Čap", 0, 8)
        keys(Key.U, listOf(Key.CtrlLeft, Key.ShiftLeft))
        assertEquals("ALSO ČAP", value.text)
        keys(Key.U, listOf(Key.CtrlLeft))
        assertEquals("also čap", value.text)
        keys(Key.Enter, listOf(Key.CtrlLeft, Key.AltLeft))
        assertEquals("also čap", value.text.trim())
        assertEquals(0, value.selection.start)
    }

    @Test fun tabMovesAllSelectedLines() {
        load("a\nb\nc", 0, 3)
        keys(Key.Tab)
        assertEquals("    a\n    b\nc", value.text)
        keys(Key.Tab, listOf(Key.ShiftLeft))
        assertEquals("a\nb\nc", value.text)
        load("  a", 3)
        keys(Key.Tab, listOf(Key.ShiftLeft))
        assertEquals("a", value.text)
        load("a\nb", 0, 3)
        menu("Edit", "Indent", "Increase Line Indent")
        assertEquals("    a\n    b", value.text)
    }

    @Test fun bracesFindEachOther() {
        load("f(a, \")\", (b) )", 1, 1, "cpp")
        keys(Key.B, listOf(Key.CtrlLeft))
        assertEquals(TextRange(14), value.selection)
        keys(Key.B, listOf(Key.CtrlLeft))
        assertEquals(TextRange(1), value.selection)
        menu("Search", "Select All In-between {} [] or ()")
        assertEquals("a, \")\", (b) ", value.text.substring(value.selection.min, value.selection.max))
    }

    @Test fun longTextIsWorkedOnInTheBackground() {
        load((1..20_000).joinToString("\n") { "x$it" })
        menu("Edit", "Convert Case to", "UPPERCASE")
        // Without a selection nothing changes, as in Notepad++.
        assertTrue(value.text.startsWith("x1\n"))
        load(value.text, 0, value.text.length)
        menu("Edit", "Convert Case to", "UPPERCASE")
        rule.waitUntil(20_000) { value.text.startsWith("X1\n") }
        assertTrue(value.text.endsWith("X20000"))
        undo()
        assertTrue(value.text.startsWith("x1\n"))
    }

    @Test fun dateIsInsertedOverTheSelection() {
        load("abcd", 1, 3)
        menu("Edit", "Insert", "Date Time (short)")
        assertTrue(value.text, value.text.length > 10 && value.text.startsWith("a") && value.text.endsWith("d"))
        undo()
        assertEquals("abcd", value.text)
    }
}
