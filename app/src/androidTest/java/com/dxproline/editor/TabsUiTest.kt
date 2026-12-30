package com.dxproline.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.Lifecycle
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

/** Moving, coloring, renaming and restoring of tabs. Run it like [EditorUiTest]. */
@OptIn(ExperimentalTestApi::class)
class TabsUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun start() {
        bePatient(completeMenu = true)
        File(app.filesDir, "session").deleteRecursively()
        launch()
        model { repeat(3) { documents.create() } }
    }
    @After fun stop() = scenario.close()

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    /** Ends the activity with its model, so the next start reads the stored session. */
    private fun restart() {
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.close()
        launch()
    }
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        rule.waitForIdle()
        return result!!.getOrThrow()
    }
    private val order get() = model { documents.tabs.joinToString("") { it.name.removePrefix("new ") } }
    private val current get() = model { documents.current.name }
    private val editor get() = rule.onAllNodes(hasSetTextAction()).onLast()
    private fun put(name: String, text: String) = model { documents.tabs.first { it.name == name }.edit(TextFieldValue(text)) }
    private fun choose(vararg path: String) {
        path.forEach { rule.onNode(hasText(NppMenu.shown(it)) and hasClickAction()).performScrollTo().performClick() }
        rule.waitForIdle()
    }
    private fun menu(vararg path: String) {
        rule.onNodeWithText(NppMenu.shown(path[0])).performScrollTo().performClick()
        choose(*path.drop(1).toTypedArray())
    }
    private fun tabMenu(name: String, vararg path: String) {
        rule.onNodeWithText(name).performTouchInput { longClick() }
        rule.waitForIdle()
        choose(*path)
    }

    @Test fun theStripShowsTheActiveTab() {
        fun visible(name: String) = rule.onNode(hasText(name) and hasAnyAncestor(hasScrollAction())).assertIsDisplayed()
        model { repeat(5) { documents.create() } }
        visible("new 9")
        rule.onAllNodesWithContentDescription("New").onFirst().performScrollTo().performClick()
        assertEquals("new 10", current)
        visible("new 10")
        model { documents.current = documents.tabs.first() }
        visible("new 1")
        model { documents.current = documents.tabs.last() }
        visible("new 10")
        // A longer name moves the button that closes the tab, it must stay in sight.
        model { documents.current.rename("shopping list.txt") }
        rule.onNodeWithContentDescription("Close shopping list.txt").assertIsDisplayed()
    }

    @Test fun longPressOpensTheMenuOfThatTab() {
        tabMenu("new 2", "Move Document", "Move to End")
        assertEquals("new 2", current)
        assertEquals("1342", order)
        tabMenu("new 4", "Apply Color to Tab", "Apply Color 3")
        assertEquals(3, model { documents.colors[documents.current.id] })
        tabMenu("new 4", "Pin Tab")
        assertEquals("4132", order)
        put("new 1", "text")
        tabMenu("new 3", "Close Multiple Tabs", "Close All to the Left")
        rule.onNodeWithText("Save file \"new 1\"?").assertExists()
        rule.onNodeWithText("No").performClick()
        rule.waitForIdle()
        assertEquals("32", order)
        assertEquals("new 3", current)
    }

    @Test fun draggingMovesATab() {
        rule.onNodeWithText("new 1").performScrollTo()
        rule.onNodeWithText("new 1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(12) { moveBy(Offset(width / 8f, 0f)) }
            up()
        }
        rule.waitForIdle()
        assertTrue(order, order.startsWith("21") || order.startsWith("231"))
        assertEquals("new 1", current)
        rule.onNodeWithText("Pin Tab").assertDoesNotExist()
        // A swipe without holding only scrolls the row.
        val before = order
        rule.onNodeWithText("new 1").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertEquals(before, order)
    }

    @Test fun placeAndColorSurviveSwitchRotationAndRestart() {
        put("new 1", (1..400).joinToString("\n") { "row $it" })
        put("new 2", (1..40).joinToString("\n") { "line $it" })
        model { documents.tabs[0].edit(documents.tabs[0].value.copy(selection = TextRange(0))) }
        fun place(tab: Int) = model { documents.tabs[tab].place.row }
        val expected = FloatArray(2)
        for (tab in 0..1) {
            model { documents.current = documents.tabs[tab] }
            rule.onNodeWithContentDescription("Line numbers").performTouchInput { swipeUp(durationMillis = 400) }
            rule.waitForIdle()
            expected[tab] = place(tab)
            assertTrue("$tab scrolled to ${expected[tab]}", expected[tab] > 3)
        }
        fun check(step: String) {
            for (tab in 0..1) {
                model { documents.current = documents.tabs[tab] }
                rule.waitForIdle()
                assertEquals("$step, tab $tab", expected[tab], place(tab), .1f)
            }
        }
        check("switching")
        model { documents.colors[documents.tabs[0].id] = 5 }
        scenario.recreate()
        rule.waitForIdle()
        check("rotation")
        restart()
        check("restart")
        assertEquals(5, model { documents.colors[documents.tabs[0].id] })
        // The size of the letters is common, so the hidden tab has to follow it too.
        repeat(2) { rule.onNodeWithContentDescription("Zoom In").performScrollTo().performClick() }
        rule.waitForIdle()
        model { documents.current = documents.tabs[0] }
        rule.waitForIdle()
        assertEquals(expected[0], place(0), .1f)
        // Typing brings the caret back into view.
        editor.performTextInputSelection(TextRange(3))
        editor.performTextInput("x")
        rule.waitForIdle()
        assertEquals(0f, place(0), 1f)
    }

    @Test fun menuSortsClosesAndRenames() {
        menu("Window", "Sort By", "Name Z to A")
        assertEquals("4321", order)
        menu("View", "Tab", "2nd Tab")
        assertEquals("new 3", current)
        menu("Window", "Recent Window")
        assertEquals("new 4", current)
        menu("File", "Rename...")
        val field = rule.onAllNodes(hasSetTextAction()).onLast()
        field.performTextReplacement("bad/name")
        rule.onNodeWithText("OK").assertIsNotEnabled()
        field.performTextReplacement("new 1")
        rule.onNodeWithText("OK").performClick()
        rule.onNodeWithText("This name is already used by another tab.").assertExists()
        rule.onNodeWithText("OK").performClick()
        menu("File", "Rename...")
        rule.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("notes.py")
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals("notes.py", current)
        assertEquals("python", model { documents.current.language })
        menu("File", "Close Multiple Documents", "Close All but Active Document")
        assertEquals("notes.py", order)
        restart()
        assertEquals("notes.py", current)
    }

    @Test fun shortcutsSwitchAndMoveTabs() {
        fun ctrl(key: Key, shift: Boolean = false) {
            editor.performClick()
            editor.performKeyInput { withKeyDown(Key.CtrlLeft) { if (shift) withKeyDown(Key.ShiftLeft) { pressKey(key) } else pressKey(key) } }
            rule.waitForIdle()
        }
        ctrl(Key.PageDown)
        assertEquals("new 1", current)
        ctrl(Key.PageDown, shift = true)
        assertEquals("2134", order)
        ctrl(Key.PageUp)
        assertEquals("new 2", current)
        ctrl(Key.Tab)
        assertEquals("new 1", current)
    }

    @Test fun damagedTextDoesNotTakeOtherTabsAway() {
        put("new 1", "first text")
        put("new 2", "second text")
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.close()
        val folder = File(app.filesDir, "session")
        assertTrue("A loss of power could damage the session", com.dxproline.editor.data.storage.syncFolder(folder))
        File(folder, "text-1-1").writeBytes("without a tab".toByteArray(Charsets.UTF_16BE))
        folder.listFiles()!!.first { it.name.startsWith("text-") && it.readBytes().toString(Charsets.UTF_16BE) == "second text" }.writeBytes(byteArrayOf(1))
        launch()
        rule.onNodeWithText("could not be restored: new 2.", substring = true).assertExists()
        rule.onNodeWithText("OK").performClick()
        assertEquals("1342", order)
        assertEquals("without a tab", model { documents.tabs[3].value.text })
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.close()
        File(folder, "session").writeBytes(byteArrayOf(0, 0, 0, 2, 7))
        launch()
        rule.onNodeWithText("The list of open tabs was damaged.", substring = true).assertExists()
        assertEquals("first text", model { documents.tabs[0].value.text })
        app.filesDir.listFiles()!!.filter { it.name.startsWith("session-unreadable") }.forEach { it.deleteRecursively() }
    }
}
