package com.dxproline.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.ui.editor.EditorViewModel
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Colors of the source code. Run it like [EditorUiTest]. */
class SyntaxUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun start() {
        bePatient()
        File(app.filesDir, "session").deleteRecursively()
        launch()
    }
    @After fun stop() = scenario.close()
    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        rule.waitForIdle()
        return result!!.getOrThrow()
    }
    private val editor get() = rule.onAllNodes(hasSetTextAction()).onLast()
    private fun language(vararg path: String) {
        rule.onNodeWithText("Language").performScrollTo().performClick()
        path.forEach { rule.onAllNodes(hasText(it) and hasClickAction()).onLast().performScrollTo().performClick() }
        rule.waitForIdle()
    }
    private fun layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        editor.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.first()
    }
    /** The color of the first letter of [word] in the drawn layout. */
    private fun color(word: String): Color {
        val text = layout().layoutInput.text
        val at = text.text.indexOf(word)
        assertTrue("$word is not in the layout", at >= 0)
        return text.spanStyles.lastOrNull { at >= it.start && at < it.end }?.item?.color ?: Color.Unspecified
    }

    @Test fun languageMenuColorsTheTextAndIsRemembered() {
        editor.performTextInput("def")
        assertEquals(Color.Unspecified, color("def"))
        language("P", "Python")
        rule.onNodeWithText("Python file").assertExists()
        assertEquals(Color(0xFF0000FF), color("def"))
        editor.performTextInput(" go(x): # note")
        assertEquals(Color(0xFFFF00FF), color("go"))
        assertEquals(Color(0xFF008000), color("# note"))
        // Bold letters are as wide as the others, otherwise columns would not stand below each other.
        val layout = layout()
        val widths = (0 until 14).map { layout.getHorizontalPosition(it + 1, true) - layout.getHorizontalPosition(it, true) }
        assertEquals(widths.min(), widths.max(), 0.6f)
        // The language is no change of the text.
        assertEquals(2, generateSequence { model { documents.current.canUndo }.takeIf { it }?.also { model { documents.current.undo() } } }.count().coerceAtMost(2))
        model { documents.current.redo() }
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.close()
        launch()
        assertEquals("python", model { documents.current.language })
        assertEquals(Color(0xFF0000FF), color("def"))
        language("None (Normal Text)")
        rule.onNodeWithText("Normal text file").assertExists()
        assertEquals(Color.Unspecified, color("def"))
    }

    @Test fun largeFileIsColoredEverywhereAndFollowsAComment() {
        val text = (1..40_000).joinToString("\r\n") { "int value$it = $it; // note" }
        model { documents.current.chooseLanguage("cpp"); documents.current.edit(TextFieldValue(text, TextRange(text.length))) }
        fun until(what: String, check: () -> Boolean) = rule.waitUntil(what, 10_000) { check() }
        until("colors at the end") { color("int value40000") == Color(0xFF8000FF) }
        model { documents.current.edit(documents.current.value.copy(selection = TextRange(0))) }
        until("the start") { layout().layoutInput.text.text.startsWith("int value1 ") }
        editor.performTextInputSelection(TextRange(0))
        editor.performTextInput("/")
        editor.performTextInput("*")
        assertEquals(Color(0xFF008000), color("int value1 "))
        model { documents.current.edit(documents.current.value.copy(selection = TextRange(documents.current.value.text.length))) }
        until("a comment to the end") { "value40000" in layout().layoutInput.text.text && color("int value40000") == Color(0xFF008000) }
        model { documents.current.undo(); documents.current.undo() }
        model { documents.current.edit(documents.current.value.copy(selection = TextRange(documents.current.value.text.length))) }
        until("colors after undo") { "value40000" in layout().layoutInput.text.text && color("int value40000") == Color(0xFF8000FF) }
    }

    @Test fun backgroundsStayUnderTheSelection() {
        model { documents.current.chooseLanguage("ini"); documents.current.edit(TextFieldValue("[section]\na=b", TextRange(12))) }
        fun has(color: Color): Boolean {
            val pixels = editor.captureToImage().toPixelMap()
            return (0 until minOf(pixels.height, 60) step 2).any { y -> (0 until minOf(pixels.width, 200) step 2).any { x -> pixels[x, y] == color } }
        }
        assertNotNull(layout().layoutInput.text.spanStyles.first().item.shadow)
        assertTrue("section has no background", has(Color(0xFFF2F4FF)))
        model { documents.current.edit(documents.current.value.copy(selection = TextRange(0, 9))) }
        editor.performClick()
        editor.performTextInputSelection(TextRange(0, 9))
        assertFalse("the background covers the selection", has(Color(0xFFF2F4FF)))
    }
}
