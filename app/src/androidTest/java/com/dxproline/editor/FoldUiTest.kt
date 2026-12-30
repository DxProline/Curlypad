package com.dxproline.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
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

/** Folding of blocks in the margin, in the View menu and with keys. Run it like [EditorUiTest]. */
@OptIn(ExperimentalTestApi::class)
class FoldUiTest {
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

    private val code = "void a() {\r\n  b();\r\n  if (c) {\r\n    d();\r\n  }\r\n}\r\nint e;\r\nvoid f() {\r\n  g();\r\n}\r\n"

    private fun waitForBlocks(count: Int) = rule.waitUntil(20_000) {
        model { documents.current.let { it.folding.text == it.value.text && it.folding.language == it.language && it.folding.size == count } }
    }
    private val hidden get() = model { documents.current.currentFolding().hidden.from.size }
    private fun tapMargin(row: Int) {
        val height = rule.density.run { ((if (app.resources.configuration.screenWidthDp >= 720) 24 else 16) + 8).sp.toPx() }
        rule.onNodeWithContentDescription("Line numbers").performTouchInput { click(Offset(width - 6f, height * (row - 0.5f))) }
        rule.waitForIdle()
    }

    @Test fun marginFoldsAndOpensABlock() {
        load(code, language = "cpp")
        waitForBlocks(3)
        tapMargin(3)
        assertEquals(1, hidden)
        // Now the line of e stands two rows higher and the header of f is the sixth row.
        tapMargin(6)
        assertEquals(2, hidden)
        // The outer block hides the inner one with it. When it opens, the inner one stays folded.
        tapMargin(1)
        assertEquals(2, hidden)
        assertEquals(code.indexOf('{') + 1, model { documents.current.currentFolding().hidden.from[0] })
        tapMargin(1)
        assertEquals(code.indexOf("(c) {") + 5, model { documents.current.currentFolding().hidden.from[0] })
        tapMargin(3)
        assertEquals(1, hidden)
        // A line without a sign does nothing.
        tapMargin(2)
        assertEquals(1, hidden)
        // The place under the text belongs to no line, even when the last one is folded.
        load("int a;\nvoid f() {\n  g();\n}", language = "cpp")
        waitForBlocks(1)
        tapMargin(2)
        assertEquals(1, hidden)
        tapMargin(6)
        assertEquals(1, hidden)
        load(code)
        assertEquals(code, value.text)
        assertFalse(model { documents.current.canUndo && documents.current.value.text != code })
    }

    @Test fun menuAndKeysFold() {
        load(code, code.indexOf("d()"), language = "cpp")
        waitForBlocks(3)
        menu("View", "Fold All")
        rule.waitUntil(20_000) { hidden == 2 }
        assertEquals(code.indexOf('{') + 1, value.selection.end)
        keys(Key.DirectionDown)
        assertEquals(code.indexOf("int e") + 6, value.selection.end)
        keys(Key.DirectionUp)
        keys(Key.MoveEnd)
        keys(Key.DirectionRight)
        assertEquals(code.indexOf("int e"), value.selection.end)
        keys(Key.DirectionLeft)
        assertEquals(code.indexOf('{') + 1, value.selection.end)
        assertEquals(2, hidden)
        keys(Key.Zero, listOf(Key.AltLeft, Key.ShiftLeft))
        rule.waitUntil(20_000) { hidden == 0 }
        keys(Key.Two, listOf(Key.AltLeft))
        rule.waitUntil(20_000) { hidden == 1 }
        load(code, code.indexOf("g()"))
        rule.waitUntil(20_000) { hidden == 1 }
        keys(Key.F, listOf(Key.CtrlLeft, Key.AltLeft))
        rule.waitUntil(20_000) { hidden == 2 }
        keys(Key.F, listOf(Key.CtrlLeft, Key.AltLeft, Key.ShiftLeft))
        rule.waitUntil(20_000) { hidden == 1 }
        assertEquals(code, value.text)
    }

    @Test fun typingAroundAFoldedBlockChangesOnlyWhatIsSeen() {
        load(code, language = "cpp")
        waitForBlocks(3)
        menu("View", "Fold All")
        rule.waitUntil(20_000) { hidden == 2 }
        load(code, code.indexOf('{') + 1)
        editor.requestFocus()
        editor.performTextInput(" x")
        rule.waitForIdle()
        assertEquals(code.replaceFirst("{", "{ x"), value.text)
        assertEquals(2, hidden)
        load(value.text, value.text.indexOf("int e"))
        editor.performTextInput("y")
        rule.waitForIdle()
        assertEquals(code.replaceFirst("{", "{ x").replace("int e", "yint e"), value.text)
        assertEquals(2, hidden)
        // Backspace at the start of the line joins it with the hidden brace, so the block opens.
        load(value.text, value.text.indexOf("yint"))
        keys(Key.Backspace)
        assertTrue(value.toString(), "}yint e;" in value.text)
        // Only the block inside it stays folded.
        assertEquals(value.text.indexOf("(c) {") + 5, model { documents.current.currentFolding().hidden.from[0] })
        undo()
        assertTrue("}\r\nyint e;" in value.text)
    }

    @Test fun foundTextOpensItsBlockAndCopyTakesEverything() {
        load(code, language = "cpp")
        waitForBlocks(3)
        menu("View", "Fold All")
        rule.waitUntil(20_000) { hidden == 2 }
        load(code, code.indexOf("d()"), code.indexOf("d()") + 1)
        assertEquals(1, hidden)
        menu("View", "Fold All")
        rule.waitUntil(20_000) { hidden == 2 }
        keys(Key.A, listOf(Key.CtrlLeft))
        assertEquals(TextRange(0, code.length), value.selection)
        assertEquals(2, hidden)
        keys(Key.X, listOf(Key.CtrlLeft))
        assertEquals("", value.text)
        undo()
        assertEquals(code, value.text)
    }

    @Test fun longDocumentKeepsItsPlace() {
        val long = "f() {\n  a;\n}\n".repeat(5_000)
        load(long, language = "cpp")
        waitForBlocks(5_000)
        load(long, 13 * 2_500)
        val top = { model { documents.current.place.row } }
        menu("View", "Fold All")
        rule.waitUntil(20_000) { hidden == 5_000 }
        rule.waitForIdle()
        // 5000 headers and the last empty line.
        rule.waitUntil(20_000) { top() in 2_450f..2_510f }
        menu("View", "Unfold All")
        rule.waitUntil(20_000) { hidden == 0 }
        rule.waitUntil(20_000) { top() in 7_350f..7_530f }
    }

    @Test fun textWithoutBlocksSaysSo() {
        load("{\n}", language = "normal")
        menu("View", "Fold All")
        rule.onNodeWithText("The language of this document has no blocks to fold.").assertExists()
        rule.onNodeWithText("OK").performClick()
    }
}
