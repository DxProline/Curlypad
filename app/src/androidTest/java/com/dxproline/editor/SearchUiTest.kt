package com.dxproline.editor

import android.content.ClipboardManager
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.search.*
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.editor.NppMenu
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
/** The Find window, results and marks. Run it like [EditorUiTest]. */
@OptIn(ExperimentalTestApi::class)
class SearchUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun start() {
        bePatient()
        File(app.filesDir, "session").deleteRecursively()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    @After fun stop() = scenario.close()
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        rule.waitForIdle()
        return result!!.getOrThrow()
    }
    private val doc get() = model { documents.current }
    private val selection get() = doc.value.selection
    private fun put(text: String, at: TextRange = TextRange.Zero) = model { documents.current.edit(TextFieldValue(text, at)) }
    private fun menu(vararg path: String) {
        rule.onNodeWithText(NppMenu.shown(path[0])).performScrollTo().performClick()
        path.drop(1).forEach { rule.onAllNodes(hasText(NppMenu.shown(it)) and hasClickAction()).onLast().performScrollTo().performClick() }
        rule.waitForIdle()
    }
    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasContentDescription(label))
    /** Buttons and options lie in rows that can be longer than the screen. */
    private fun press(name: String) {
        rule.onNode(hasText(name) and hasClickAction()).performScrollTo().performClick()
        rule.waitUntil(10_000) { !model { documents.search.busy } }
        rule.waitForIdle()
    }
    private fun says(text: String) = rule.onNodeWithText(text, substring = true).assertExists()

    @Test fun aSlowExpressionBlocksNoOther() {
        val slow = "a".repeat(40) + "b"
        fun found(pattern: String) = TextSearch(SearchQuery(pattern, SearchMode.REGEX)).findNext(slow)
        val first = found("(a+)+$")
        assertTrue(first.toString(), first is SearchResult.Error)
        val next = found("ab")
        assertTrue(next.toString(), next is SearchResult.Ok && next.value?.start == 39)
    }

    @Test fun findReplaceAndUndo() {
        put("cat dog cat\ncat")
        menu("Search", "Find...")
        field("Find what:").assertIsFocused().performTextReplacement("cat")
        press("Count")
        says("Count: 3 matches in entire file")
        field("Find what:").performImeAction()
        rule.waitForIdle()
        assertEquals(TextRange(0, 3), selection)
        rule.onNodeWithText("Replace").performClick()
        field("Replace with:").performTextInput("mačaw")
        press("Replace All")
        says("Replace All: 3 occurrences were replaced in entire file")
        assertEquals("mačaw dog mačaw\nmačaw", doc.value.text)
        scenario.recreate()
        rule.waitForIdle()
        field("Replace with:").assertTextContains("mačaw")
        model { documents.current.undo() }
        assertEquals("cat dog cat\ncat", doc.value.text)
        press("Match case")
        field("Find what:").performTextReplacement("CAT")
        press("Find Next")
        says("Can't find the text \"CAT\"")
        rule.onNodeWithContentDescription("Close search").performClick()
        field("Find what:").assertDoesNotExist()
        rule.onAllNodes(hasSetTextAction()).onLast().assertIsFocused()
    }

    @Test fun resultsOfAllDocumentsLeadToTheirPlaces() {
        put((1..3000).joinToString("\r\n") { if (it % 1000 == 0) "needle $it" else "line $it" })
        model { documents.create() }
        put("needle here")
        menu("Search", "Find...")
        field("Find what:").performTextReplacement("needle")
        press("Find All in All Opened Documents")
        says("(4 hits in 2 files of 2 searched) [Normal]")
        rule.onNodeWithContentDescription("Close search").performClick()
        // Above an open keyboard only a few of the results fit.
        rule.onNode(hasScrollToNodeAction() and hasAnyDescendant(hasText("Line 1000: needle 1000"))).performScrollToNode(hasText("Line 2000: needle 2000"))
        rule.onNodeWithText("Line 2000: needle 2000").performClick()
        rule.waitForIdle()
        assertEquals("new 1", doc.name)
        assertEquals("needle", doc.value.text.substring(selection.min, selection.max))
        rule.waitUntil(5_000) { rule.onAllNodes(hasSetTextAction() and hasText("needle 2000", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasSetTextAction()).onLast().performClick().performKeyInput { pressKey(Key.F4) }
        rule.waitForIdle()
        assertTrue(doc.value.text.startsWith("needle 3000", selection.min))
    }

    @Test fun selectionSurvivesTheFindWindowAndRotation() {
        val line = "word and more words of one line\n"
        put(line.repeat(100))
        rule.onAllNodes(hasSetTextAction()).onLast().performClick()
        val part = TextRange(line.length * 10, line.length * 60)
        model { documents.current.edit(documents.current.value.copy(selection = part)) }
        scenario.recreate()
        rule.waitForIdle()
        assertEquals(part, selection)
        menu("Search", "Replace...")
        assertEquals(part, selection)
        rule.onNodeWithText("In selection").assertIsOn()
        field("Find what:").performTextReplacement("word and")
        field("Replace with:").performTextInput("text")
        press("Replace All")
        says("Replace All: 50 occurrences were replaced in selected text")
        assertEquals(line.repeat(10), doc.value.text.take(line.length * 10))
        assertEquals("text more words", doc.value.text.substring(selection.min).take(15))
        rule.onNodeWithContentDescription("Close search").performClick()
        // A tap into the text still ends the selection.
        rule.onAllNodes(hasSetTextAction()).onLast().performTouchInput { click(topLeft + androidx.compose.ui.geometry.Offset(20f, 20f)) }
        rule.waitForIdle()
        assertTrue(selection.collapsed)
    }

    @Test fun aJumpIntoAnotherTabScrollsToTheMatch() {
        put("x".repeat(300) + " end\n" + "line\n".repeat(500) + "needle")
        val vertical = "needle"
        model { documents.create() }
        put("other")
        menu("Search", "Find...")
        field("Find what:").performTextReplacement(vertical)
        press("Find All in All Opened Documents")
        rule.onNodeWithContentDescription("Close search").performClick()
        // The first tab was left at its beginning and far to the right.
        model { documents.tabs[0].place = documents.tabs[0].place.copy(left = 2000) }
        rule.onNodeWithText("Line 502: needle").performClick()
        rule.waitForIdle()
        rule.waitUntil(5_000) { model { documents.current.place.left == 0 && documents.current.place.row > 400 } }
    }

    @Test fun marksAreDrawnAndCopied() {
        put("xx yy xx\r\nxx")
        menu("Search", "Mark...")
        field("Find what:").performTextReplacement("xx")
        press("Mark All")
        says("Mark: 3 matches in entire file")
        fun red(): Int {
            val pixels = rule.onAllNodes(hasSetTextAction()).onLast().captureToImage().toPixelMap()
            var count = 0
            for (y in 0 until minOf(pixels.height, 200) step 3) for (x in 0 until minOf(pixels.width, 400) step 3)
                pixels[x, y].let { if (it.red > .85f && it.green in .5f..0.7f && it.blue in .5f.. .75f) count++ }
            return count
        }
        assertTrue(red() > 20)
        press("Copy Marked Text")
        assertEquals("xx\r\nxx\r\nxx", app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        press("Clear all marks")
        assertEquals(0, red())
    }

    @Test fun incrementalSearchFollowsTheTyping() {
        put("alfa beta\nbetaXYZ")
        menu("Search", "Incremental Search")
        field("Find:").performTextReplacement("")
        "betax".forEach { field("Find:").performTextInput(it.toString()); rule.waitForIdle(); rule.waitUntil(5_000) { !model { documents.search.busy } } }
        assertEquals(TextRange(10, 15), selection)
        rule.onNodeWithContentDescription("Close search").performClick()
        field("Find:").assertDoesNotExist()
    }
}
