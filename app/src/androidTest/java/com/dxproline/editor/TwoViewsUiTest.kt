package com.dxproline.editor

import android.content.pm.ActivityInfo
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

/** Two views of the texts. Run it like [EditorUiTest]. */
@OptIn(ExperimentalTestApi::class)
class TwoViewsUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun start() {
        bePatient(completeMenu = true)
        File(app.filesDir, "session").deleteRecursively()
        File(app.filesDir, "shortcuts.xml").delete()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    @After fun stop() {
        scenario.close()
        File(app.filesDir, "shortcuts.xml").delete()
        forgetSettings()
    }
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        rule.waitForIdle()
        return result!!.getOrThrow()
    }
    private val value get() = model { documents.current.value }
    private fun menu(vararg path: String) {
        rule.onNodeWithText(NppMenu.shown(path[0])).performScrollTo().performClick()
        path.drop(1).forEach { rule.onAllNodes(hasText(NppMenu.shown(it)) and hasClickAction()).onLast().performScrollTo().performClick() }
        rule.waitForIdle()
    }
    private fun pressF8(field: SemanticsNodeInteraction) {
        field.requestFocus()
        field.performKeyInput { pressKey(Key.F8) }
        rule.waitForIdle()
    }

    private val main get() = rule.onAllNodes(hasSetTextAction()).onFirst()
    private val second get() = rule.onAllNodes(hasSetTextAction()).onLast()
    private fun open(vararg texts: String) = model {
        texts.forEach { documents.create(); documents.current.edit(TextFieldValue(it)) }
        documents.close(documents.tabs.first())
    }

    @Test fun aTabMovesToTheOtherViewAndBack() {
        open("first", "second")
        menu("View", "Move/Clone Current Document", "Move to Other View")
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(2)
        main.assertTextContains("first")
        second.assertTextContains("second")
        assertEquals(1, model { documents.view })
        main.performClick()
        assertEquals(0, model { documents.view })
        main.performTextInput("1")
        assertTrue(value.text, value.text.length == 6 && '1' in value.text)
        pressF8(main)
        assertEquals("second", value.text)
        scenario.recreate()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(2)
        assertEquals("second", value.text)
        menu("View", "Move/Clone Current Document", "Move to Other View")
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        assertEquals(2, model { documents.tabs.size })
    }

    @Test fun theTextWithTheKeyboardMovesToTheOtherView() {
        try {
            for (turn in listOf(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)) {
                scenario.onActivity { it.requestedOrientation = turn }
                rule.waitForIdle()
                for (how in listOf("Move to Other View", "Clone to Other View")) {
                    open("first", "second")
                    main.performClick()
                    main.performTextInput("x")
                    menu("View", "Move/Clone Current Document", how)
                    rule.onAllNodes(hasSetTextAction()).assertCountEquals(2)
                    assertEquals(1, model { documents.view })
                    second.assertIsFocused()
                    second.performTextInput("y")
                    assertTrue(value.text, 'x' in value.text && 'y' in value.text)
                    menu("View", "Move/Clone Current Document", "Move to Other View")
                    rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
                    main.assertIsFocused()
                }
            }
        } finally {
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        }
    }

    @Test fun aCloneIsOneTextWithTwoCarets() {
        open("one two")
        model { documents.current.edit(TextFieldValue("one two", TextRange(3))) }
        menu("View", "Move/Clone Current Document", "Clone to Other View")
        model { documents.current.edit(TextFieldValue("one two", TextRange(7))) }
        second.performTextInput("!")
        main.assertTextContains("one two!")
        second.assertTextContains("one two!")
        model { documents.focus(0) }
        assertEquals(TextRange(3), value.selection)
        // Closing the clone asks nothing, the text is still open.
        rule.onAllNodes(hasContentDescription("Close new 2")).onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Save file", substring = true).assertDoesNotExist()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        assertEquals("one two!", value.text)
    }

    @Test fun viewsScrollTogether() {
        val long = (1..600).joinToString("\n") { "line $it" }
        open(long, long)
        menu("View", "Move/Clone Current Document", "Move to Other View")
        fun rows() = model { documents.shownIn(0)!!.place.row to documents.shownIn(1)!!.place.row }
        menu("View", "Synchronize Vertical Scrolling")
        rule.onNodeWithContentDescription("Main view").performTouchInput { swipeUp() }
        rule.waitUntil(10_000) { rows().let { (a, b) -> a > 5 && kotlin.math.abs(a - b) < 1.5f } }
        assertEquals(0, model { documents.view })
        rule.onNodeWithContentDescription("Other view").performTouchInput { swipeUp() }
        val before = rows().first
        rule.waitUntil(10_000) { rows().let { (a, b) -> a >= before && kotlin.math.abs(a - b) < 1.5f } }
        menu("View", "Synchronize Vertical Scrolling")
        val kept = rows().second
        rule.onNodeWithContentDescription("Main view").performTouchInput { swipeDown() }
        rule.waitForIdle()
        assertEquals(kept, rows().second, .1f)
    }

    @Test fun zoomOfEachViewAndTogether() {
        open("a", "b")
        menu("View", "Move/Clone Current Document", "Move to Other View")
        val zoom = { model { settings.zoom to settings.secondZoom } }
        menu("View", "Zoom", "Zoom In (Ctrl+Mouse Wheel Up)")
        assertEquals(0 to 2, zoom())
        menu("View", "Zoom", "Synchronize Across Views")
        assertEquals(2 to 2, zoom())
        menu("View", "Zoom", "Restore Default Zoom")
        assertEquals(0 to 0, zoom())
    }

    @Test fun theBorderMoves() {
        open("a", "b")
        menu("View", "Move/Clone Current Document", "Move to Other View")
        val before = rule.onNodeWithContentDescription("Main view").fetchSemanticsNode().size
        rule.onNodeWithContentDescription("Border of the views").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, 300f)); up() }
        rule.waitForIdle()
        val after = rule.onNodeWithContentDescription("Main view").fetchSemanticsNode().size
        assertTrue("$before $after", after.height > before.height + 100)
    }
}
