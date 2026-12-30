package com.dxproline.editor

import com.dxproline.editor.utils.put
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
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

/** The rest of the View menu, bookmarks, read-only documents and change history. Run it like [EditorUiTest]. */
@OptIn(ExperimentalTestApi::class)
class ViewUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val editor get() = rule.onAllNodes(hasSetTextAction()).onLast()

    @Before fun start() {
        bePatient(completeMenu = true)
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
    private val caret get() = value.selection.end
    private val bookmarks get() = model { documents.current.bookmarks }
    private val lineHeight get() = rule.density.run { ((if (app.resources.configuration.screenWidthDp >= 720) 24 else 16) + 8).sp.toPx() }
    private fun tapNumber(row: Int) {
        rule.onNodeWithContentDescription("Line numbers").performTouchInput { click(Offset(8f, lineHeight * (row - 0.5f))) }
        rule.waitForIdle()
    }
    private fun tapFirstSign() {
        rule.onNodeWithContentDescription("Line numbers").performTouchInput { click(Offset(width - 6f, lineHeight * 0.5f)) }
        rule.waitForIdle()
    }
    private fun clip() = app.getSystemService(android.content.ClipboardManager::class.java)
    /** The emulator shares the clipboard with Windows and that may change the line endings of the test. */
    private fun copied(): String {
        var result = ""
        scenario.onActivity { result = clip().primaryClip!!.getItemAt(0).text.toString() }
        return result.replace("\r\n", "\n")
    }
    private fun colors(): Map<Int, Int> {
        val image = rule.onRoot().captureToImage().asAndroidBitmap()
        val row = IntArray(image.width)
        val found = HashMap<Int, Int>()
        for (y in 0 until image.height) {
            image.getPixels(row, 0, image.width, 0, y, image.width, 1)
            row.forEach { found.merge(it, 1, Int::plus) }
        }
        return found
    }

    @Test fun bookmarksWithTheFingerTheMenuAndKeys() {
        load("one\r\ntwo\r\nthree\r\nfour\r\nfive")
        tapNumber(2)
        tapNumber(4)
        assertEquals(setOf(1, 3), bookmarks)
        keys(Key.F2)
        assertEquals(5, caret)
        keys(Key.F2)
        assertEquals(text.indexOf("four"), caret)
        keys(Key.F2, listOf(Key.ShiftLeft))
        assertEquals(5, caret)
        keys(Key.F2, listOf(Key.CtrlLeft))
        assertEquals("the line of the caret", setOf(3), bookmarks)
        menu("Search", "Bookmark", "Inverse Bookmarks")
        assertEquals(setOf(0, 1, 2, 4), bookmarks)
        menu("Search", "Bookmark", "Copy Bookmarked Lines")
        assertEquals("one\ntwo\nthree\nfive", copied())
        menu("Search", "Bookmark", "Remove Non-Bookmarked Lines")
        assertEquals("one\r\ntwo\r\nthree\r\nfive", text)
        undo()
        assertEquals("one\r\ntwo\r\nthree\r\nfour\r\nfive", text)
        menu("Search", "Bookmark", "Clear All Bookmarks")
        assertEquals(emptySet<Int>(), bookmarks)
        load(text, 1)
        menu("Search", "Bookmark", "Toggle Bookmark")
        scenario.onActivity { clip().put(android.content.ClipData.newPlainText("", "x\ny")) }
        menu("Search", "Bookmark", "Paste to (Replace) Bookmarked Lines")
        assertEquals("x\r\ny\r\ntwo\r\nthree\r\nfour\r\nfive", text)
        menu("Search", "Bookmark", "Cut Bookmarked Lines")
        assertEquals("the bookmark stays at the first of the new lines", "x\n", copied())
        assertEquals("y\r\ntwo\r\nthree\r\nfour\r\nfive", text)
    }

    @Test fun wrappedLinesKeepOneNumberAndTypingWorks() {
        val long = "word ".repeat(200)
        load("$long\nsecond", 0)
        val before = model { documents.current.viewColumns }
        assertTrue("columns $before", before > 10)
        rule.onAllNodes(hasContentDescription("Word wrap"))[0].performScrollTo().performClick()
        rule.waitForIdle()
        // Down goes to the next row of the same line.
        keys(Key.DirectionDown)
        assertTrue("$caret", caret in 1 until long.length)
        editor.performTextInput("X")
        rule.waitForIdle()
        assertEquals(long.length + 8, text.length)
        assertEquals(1, text.count { it == 'X' })
        // The bookmark of the second line is far below the first row.
        tapNumber(3)
        assertEquals("a tap beside a further row means its line", setOf(0), bookmarks)
        scenario.recreate()
        rule.waitForIdle()
        assertTrue(app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).all["wordWrap"].toString() == "true")
        load(long, 0, long.length)
        menu("Edit", "Line Operations", "Split Lines")
        val width = model { documents.current.viewColumns }
        assertTrue(text.lines().size > 5)
        assertTrue(text.lines().all { it.length <= width })
        assertEquals(long, text.replace("\r\n", ""))
    }

    @Test fun symbolsAreDrawnAndDoNotChangeTheText() {
        val content = "a b\tc\r\n\u00A0x\u0007y\u200Bz\r\nend"
        load(content, 1)
        val plain = colors()
        menu("View", "Show Symbol", "Show All Characters")
        val shown = colors()
        assertNotEquals(plain, shown)
        rule.onAllNodes(hasContentDescription("Show All Characters"))[0].performScrollTo()
        // Typing among the signs goes to the right place.
        editor.performTextInput("Q")
        rule.waitForIdle()
        assertEquals("aQ" + content.drop(1), text)
        load(text, text.length)
        editor.performTextInput("!")
        assertTrue(text.endsWith("end!"))
        for (entry in listOf("Show Space and Tab", "Show End of Line", "Show Non-Printing Characters", "Show Control Characters & Unicode EOL"))
            menu("View", "Show Symbol", entry)
        menu("View", "Show Symbol", "Show Control Characters & Unicode EOL")
        assertTrue(text.contains("\u0007y\u200B"))
    }

    @Test fun hiddenLinesComeBack() {
        load((1..8).joinToString("\n") { "line $it" }, 8, 20)
        menu("View", "Hide Lines")
        assertEquals(1, hidden)
        assertEquals("the text is untouched", 8, text.lines().size)
        tapFirstSign()
        assertEquals(0, hidden)
        load(text, 8, 20)
        keys(Key.H, listOf(Key.AltLeft))
        assertEquals(1, hidden)
        // A search result inside shows them.
        text.indexOf("line 3").let { load(text, it, it + 4) }
        assertEquals(0, hidden)
    }

    private val hidden get() = model { documents.current.currentFolding().hidden.from.size }

    @Test fun readOnlyDocumentIsSafe() {
        load("abc", 3)
        model { settings.symbolBar = true }
        menu("Edit", "Read-Only in Notepad++", "Read-Only on Current Document")
        editor.performTextInput("x")
        keys(Key.Backspace)
        keys(Key.X, listOf(Key.CtrlLeft))
        keys(Key.D, listOf(Key.CtrlLeft))
        undo()
        assertEquals("abc", text)
        rule.onAllNodesWithText("TAB")[0].performClick()
        assertEquals("abc", text)
        menu("Edit", "Read-Only in Notepad++", "Read-Only on Current Document")
        editor.performTextInput("x")
        rule.waitForIdle()
        assertEquals("abcx", text)
    }

    @Test fun modesWithoutBarsAlwaysHaveAWayBack() {
        load("abc")
        for (mode in listOf("Toggle Full Screen Mode", "Post-It", "Distraction Free Mode")) {
            menu("View", mode)
            rule.onNodeWithText("Encoding").assertDoesNotExist()
            editor.performTextInput("x")
            rule.onNodeWithContentDescription("Restore the window").performClick()
            rule.waitForIdle()
            rule.onNodeWithText("Encoding").assertExists()
        }
        keys(Key.F11)
        rule.onNodeWithText("Encoding").assertDoesNotExist()
        keys(Key.F11)
        rule.onNodeWithText("Encoding").assertExists()
        assertEquals("xxxabc", text)
    }

    @Test fun textFromTheRightAndChangeHistory() {
        load("a\nb\nc\nd")
        menu("View", "Text Direction RTL")
        assertTrue(model { documents.current.rightToLeft })
        editor.performTextInput("x")
        rule.waitForIdle()
        assertEquals("xa\nb\nc\nd", text)
        menu("View", "Text Direction LTR")
        model { documents.current.clearHistory() }
        load("xa\nb\nc!\nd", 0)
        menu("Search", "Change History", "Go to Next Change")
        assertEquals(text.indexOf("c!"), caret)
        menu("Search", "Change History", "Clear Change History")
        assertTrue(model { documents.current.changes.isEmpty() && !documents.current.canUndo })
        assertEquals("xa\nb\nc!\nd", text)
    }

    @Test fun ownDateFormat() {
        load("")
        menu("Edit", "Insert", "Date Time (customized)")
        assertTrue(text, text.matches(Regex("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d")))
    }
}
