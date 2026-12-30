package com.dxproline.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.columns.*
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.editor.NppMenu
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** A selected column, several carets and the Column Editor. Run it like [EditorUiTest]. */
@OptIn(ExperimentalTestApi::class)
class ColumnUiTest {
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

    private val text get() = value.text
    private val targets get() = model { documents.current.targets }
    private val column = listOf(Key.AltLeft, Key.ShiftLeft)

    @Test fun columnFromTheMenuTypesInEveryRow() {
        load("alpha\nb\ngamma", 2)
        menu("Edit", "Begin/End Select in Column Mode")
        load(text, text.length - 3)
        menu("Edit", "Begin/End Select in Column Mode")
        assertEquals(Rectangle(0, 2, 2, 2), targets)
        editor.performTextInput("x")
        editor.performTextInput("y")
        rule.waitForIdle()
        assertEquals("alxypha\nb xy\ngaxymma", text)
        keys(Key.Backspace)
        assertEquals("alxpha\nb x\ngaxmma", text)
        rule.onNodeWithText("Sel 3: 0", substring = true).assertExists()
        keys(Key.Escape)
        assertEquals(null, targets)
        undo()
        undo()
        undo()
        assertEquals("alpha\nb\ngamma", text)
        assertEquals(Rectangle(0, 2, 2, 2), targets)
        editor.performTouchInput { click(Offset(20f, 10f)) }
        rule.waitForIdle()
        assertEquals("a tap ends it", null, targets)
    }

    @Test fun keysSelectCopyAndPasteAColumn() {
        load("abcd\nefgh\nij")
        keys(Key.DirectionRight)
        repeat(2) { keys(Key.DirectionDown, column) }
        repeat(2) { keys(Key.DirectionRight, column) }
        assertEquals(Rectangle(0, 1, 2, 3), targets)
        rule.onNodeWithText("Sel: 5 | 3", substring = true).assertExists()
        keys(Key.X, listOf(Key.CtrlLeft))
        assertEquals("ad\neh\ni", text)
        load(text, 0)
        keys(Key.V, listOf(Key.CtrlLeft))
        assertEquals("bcad\nfgeh\nj i", text)
        undo()
        assertEquals("one step", "ad\neh\ni", text)
    }

    @Test fun multiSelectAndMovingCarets() {
        load("cat Cat concat cat", 1, language = "normal")
        menu("Edit", "Multi-select Next", "Match Whole Word Only")
        assertEquals(TextRange(0, 3), value.selection)
        menu("Edit", "Multi-select Next", "Match Whole Word Only")
        assertEquals(listOf(Cursor(4, 7), Cursor(0, 3)), (targets as Multiple).cursors)
        menu("Edit", "Skip Current & Go to Next Multi-select")
        assertEquals(listOf(Cursor(15, 18), Cursor(0, 3)), (targets as Multiple).cursors)
        editor.performTextInput("dog")
        rule.waitForIdle()
        assertEquals("dog Cat concat dog", text)
        keys(Key.DirectionLeft)
        editor.performTextInput("-")
        rule.waitForIdle()
        assertEquals("do-g Cat concat do-g", text)
        menu("Edit", "Undo the Latest Added Multi-Select")
        assertEquals(null, targets)
        load(text, 6)
        menu("Edit", "Multi-select All", "Ignore Case & Whole Word")
        assertEquals(2, (targets as Multiple).cursors.size)
        keys(Key.Delete)
        assertEquals("do-g  con do-g", text)
    }

    @Test fun columnEditorInsertsNumbers() {
        load("a\nb\nc", 1)
        keys(Key.C, listOf(Key.AltLeft))
        rule.onNodeWithText("OK").assertIsNotEnabled()
        rule.onNodeWithText("Number to Insert").performScrollTo().performClick()
        rule.onNode(hasText("Initial number:") and hasSetTextAction()).performScrollTo().performTextReplacement("8")
        rule.onNodeWithText("Zeros").performScrollTo().performClick()
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals("a08\nb09\nc10", text)
        assertEquals(null, targets)
        load(text, 0)
        menu("Edit", "Column Editor...")
        rule.onNodeWithText("Text to Insert").performScrollTo().performClick()
        rule.onNode(hasText("Text") and hasSetTextAction()).performTextInput("> ")
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals("> a08\n> b09\n> c10", text)
    }

    /** The mouse of a tablet or of an emulator. */
    @Test fun mouseAddsCaretsAndColumns() {
        load("abcd\nefgh\nijkl")
        val height = rule.density.run { ((if (app.resources.configuration.screenWidthDp >= 720) 24 else 16) + 8).sp.toPx() }
        val letter = rule.density.run { (if (app.resources.configuration.screenWidthDp >= 720) 24 else 16).sp.toPx() * .6f }
        editor.requestFocus()
        editor.performKeyInput { keyDown(Key.CtrlLeft) }
        editor.performMouseInput { click(Offset(letter * 2, height * 1.5f)) }
        editor.performKeyInput { keyUp(Key.CtrlLeft) }
        rule.waitForIdle()
        assertEquals(listOf(Cursor(7), Cursor(0)), (targets as? Multiple)?.cursors)
        editor.performKeyInput { keyDown(Key.AltLeft) }
        editor.performMouseInput {
            moveTo(Offset(letter, height * .5f))
            press()
            moveTo(Offset(letter * 3, height * 2.5f))
            release()
        }
        editor.performKeyInput { keyUp(Key.AltLeft) }
        rule.waitForIdle()
        assertEquals(Rectangle(0, 1, 2, 3), targets)
    }
}
