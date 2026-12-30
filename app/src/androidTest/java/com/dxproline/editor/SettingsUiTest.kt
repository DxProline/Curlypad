package com.dxproline.editor

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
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

/** Settings > Preferences. Run it like [EditorUiTest]. */
class SettingsUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun start() {
        bePatient()
        File(app.filesDir, "session").deleteRecursively()
        launch()
    }
    @After fun stop() {
        scenario.close()
        forgetSettings()
    }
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
    private val text get() = model { documents.current.value.text }
    private fun type(value: String) {
        value.forEach { rule.onAllNodes(hasSetTextAction()).onLast().performTextInput(it.toString()) }
        rule.waitForIdle()
    }
    private fun menu(vararg path: String) {
        rule.onNodeWithText(NppMenu.shown(path[0])).performScrollTo().performClick()
        path.drop(1).forEach { rule.onNode(hasText(NppMenu.shown(it)) and hasClickAction()).performScrollTo().performClick() }
        rule.waitForIdle()
    }
    /** Opens [page], taps [choices] and closes the window. */
    private fun prefer(page: String, vararg choices: String) {
        menu("Settings", "Preferences...")
        rule.onNode(hasText(page) and hasClickAction() and hasAnyAncestor(isDialog())).performScrollTo().performClick()
        choices.forEach { rule.onNode(hasText(it) and hasClickAction() and hasAnyAncestor(isDialog())).performScrollTo().performClick() }
        rule.onNodeWithText("Close").performClick()
        rule.waitForIdle()
    }
    /** How light the middle of the text area is. */
    private fun brightness(): Int {
        val image = rule.onRoot().captureToImage().asAndroidBitmap()
        val color = image.getPixel(image.width * 3 / 4, image.height / 2)
        return color shr 8 and 255
    }

    @Test fun darkModeChangesAtOnceAndStays() {
        assertTrue(brightness() > 240)
        type("abc")
        prefer("General", "Dark mode")
        assertTrue("${brightness()}", brightness() < 80)
        scenario.recreate()
        rule.waitForIdle()
        assertTrue(brightness() < 80)
        scenario.close()
        launch()
        assertTrue(brightness() < 80)
        assertEquals("abc", text)
        prefer("General", "Light mode")
        assertTrue(brightness() > 240)
    }

    @Test fun typingFollowsTheSettings() {
        prefer("Editing", "2")
        type("{\n")
        assertEquals("{\r\n  \r\n}", text)
        menu("Edit", "Undo")
        menu("Edit", "Undo")
        prefer("Editing", "Auto-insert ( [ { \" '", "Auto-indent", "Tab character")
        type(" {\n\t")
        assertEquals(" {\r\n\t", text)
    }

    @Test fun suggestionsCanBeSwitchedOff() {
        type("longestword long")
        rule.onNodeWithContentDescription("Suggestions").assertExists()
        prefer("Editing", "Auto-completion on each input")
        type("e")
        rule.onNodeWithContentDescription("Suggestions").assertDoesNotExist()
    }

    @Test fun newDocumentsZoomAndSymbolsAreRemembered() {
        prefer("New Document", "Unix (LF)", "UTF-16 LE BOM")
        prefer("General", "Symbol bar above the keyboard")
        rule.onNodeWithContentDescription("Zoom In").performScrollTo().performClick()
        menu("File", "New")
        type("a\nb")
        assertEquals("a\nb", text)
        assertEquals("UTF-16 LE BOM", model { documents.current.format.label })
        val zoom = model { settings.zoom }
        assertTrue(zoom > 0)
        scenario.close()
        launch()
        assertEquals(zoom, model { settings.zoom })
        rule.onNodeWithText("TAB").assertExists()
    }

    /** The start of a line is special, Android 15 cuts off letter spacing there. */
    @Test fun tabsEndAtTheSameColumnAsSpaces() {
        for (size in listOf(4, 2, 8)) {
            prefer("Editing", "$size")
            val stop = " ".repeat(size)
            val source = "\tx\n${stop}x\na\tx\n\t\tx\n$stop${stop}x\n\t"
            model { documents.current.edit(TextFieldValue(source)) }
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onAllNodes(hasSetTextAction()).onLast().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            fun x(line: Int) = layouts.last().getHorizontalPosition(source.lines().take(line).sumOf { it.length + 1 } + source.lines()[line].indexOf('x'), true)
            assertEquals("size $size", x(1), x(0), 1.5f)
            assertEquals("size $size", x(1), x(2), 1.5f)
            assertEquals("size $size", x(4), x(3), 1.5f)
            assertEquals("size $size", x(1), layouts.last().getHorizontalPosition(source.length, true), 1.5f)
        }
    }

    @Test fun searchedTextsAreRemembered() {
        type("one two")
        menu("Search", "Find...")
        rule.onNode(hasContentDescription("Find what:") and hasSetTextAction()).performTextReplacement("two")
        rule.onNodeWithText("Find Next").performClick()
        rule.waitForIdle()
        scenario.close()
        launch()
        assertEquals(listOf("two"), model { documents.search.history.toList() })
        prefer("General", "Remember searched texts")
        scenario.close()
        launch()
        assertEquals(emptyList<String>(), model { documents.search.history.toList() })
    }
}
