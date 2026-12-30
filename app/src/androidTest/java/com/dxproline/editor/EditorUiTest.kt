package com.dxproline.editor

import com.dxproline.editor.utils.put
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.editor.NppMenu
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
/**
 * Uses the real activity on a device. Run with
 * gradlew connectedDebugAndroidTest -PdxDebuggable=true. It replaces the installed app and its open tabs.
 */
@OptIn(ExperimentalTestApi::class)
class EditorUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun start() {
        bePatient()
        File(app.filesDir, "session").deleteRecursively()
        File(app.filesDir, "recent-files").delete()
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
    private val names get() = model { documents.tabs.map { it.name } }
    private val doc: Document get() = model { documents.current }
    private val text get() = doc.value.text
    private val editor get() = rule.onAllNodes(hasSetTextAction()).onLast()
    private val suggestions get() = rule.onAllNodes(hasAnyAncestor(hasContentDescription("Suggestions")) and hasClickAction() and !hasContentDescription("Close suggestions"))
    private fun status(label: String) { rule.onNode(hasText(label, substring = true) and hasClickAction()).performClick(); rule.waitForIdle() }

    private fun type(value: String) {
        // One character at a time, the way a keyboard sends them.
        value.forEach { editor.performTextInput(it.toString()) }
        rule.waitForIdle()
    }
    private fun caret(at: Int, end: Int = at) = editor.performTextInputSelection(TextRange(at, end))
    private fun tool(name: String) {
        rule.onAllNodes(hasContentDescription(name) and hasAnyAncestor(hasScrollAction()))[0].performScrollTo()
        rule.onAllNodes(hasContentDescription(name))[0].performClick()
        rule.waitForIdle()
    }
    @Test fun thePhoneHasNoKeysAndNothingForAComputerInItsMenus() {
        for ((menu, gone) in listOf("Settings" to "Shortcut Mapper...", "View" to "Post-It", "Run" to "Validate shortcuts.xml")) {
            rule.onNodeWithText(menu).performScrollTo().performClick()
            rule.waitForIdle()
            rule.onNodeWithText(gone).assertDoesNotExist()
            assertEquals(0, rule.onAllNodesWithText("Ctrl", substring = true).fetchSemanticsNodes().size)
            androidx.test.espresso.Espresso.pressBack()
            rule.waitForIdle()
        }
        assertEquals(1, rule.onAllNodesWithText("Plugins").fetchSemanticsNodes().size)
        menu("View", "Zoom", "Zoom In")
    }

    private fun menu(vararg path: String) {
        rule.onNodeWithText(NppMenu.shown(path[0])).performScrollTo().performClick()
        path.drop(1).forEach { rule.onNode(hasText(NppMenu.shown(it)) and hasClickAction()).performScrollTo().performClick() }
        rule.waitForIdle()
    }
    private fun clipboard() = app.getSystemService(ClipboardManager::class.java)

    @Test fun everyMenuEntryDoesSomething() {
        type("abc")
        val menus = NppMenu
        menus.complete = true
        val tree = menus.withPlugins(menus.parse(app.resources.openRawResource(R.raw.npp_menu).bufferedReader().use { it.readText() }))
        var checked = 0
        fun walk(path: List<String>, items: List<NppMenu>) {
            // One entry of a submenu proves that it works. Every third submenu is visited, all of them would take five minutes.
            items.filterNot { it.separator }.forEachIndexed { index, item ->
                val here = path + item.label
                if (item.children != null) { if (here.size == 1 || here.size == 2 && index % 3 == 0) walk(here, item.children) }
                else if (menus.command(here) == null && path.isNotEmpty() && (path.size == 1 || item === items.first { !it.separator && it.children == null })) {
                    // Labels may repeat between the way back and an entry, for example D in Language.
                    if (item.label != path.last()) {
                        rule.onAllNodesWithText(here[0])[0].performScrollTo().performClick()
                        here.drop(1).forEach { rule.onAllNodes(hasText(it) and hasClickAction()).onLast().performScrollTo().performClick() }
                        rule.onNodeWithText(menus.reason(here) ?: "\"${item.label}\" is not available yet.").assertExists("$here")
                        rule.onNodeWithText("OK").performClick()
                        checked++
                    }
                }
            }
        }
        walk(emptyList(), tree.take(13))
        assertTrue("checked $checked", checked > 5)
        assertEquals("abc", text)
    }

    @Test fun iconsOfTheLastToolsWork() {
        NppMenu.complete = true
        tool("Synchronize Vertical Scrolling")
        tool("Synchronize Horizontal Scrolling")
        rule.onNodeWithText("OK").assertDoesNotExist()
        tool("Define your language")
        rule.onNodeWithText("User Defined Language v2.1").assertExists()
        rule.onNodeWithText("Cancel").performClick()
    }

    /** Goes through single frames, because a margin that is empty for one frame looks like flicker. */
    @Test fun marginAndCurrentLineStayInEveryFrameWhileTyping() {
        fun pixels(node: SemanticsNodeInteraction, wanted: (Int, Int, Int) -> Boolean): Int {
            val image = node.captureToImage().asAndroidBitmap()
            val row = IntArray(image.width)
            return (0 until image.height step 2).sumOf { y ->
                image.getPixels(row, 0, image.width, 0, y, image.width, 1)
                row.count { wanted(it shr 16 and 255, it shr 8 and 255, it and 255) }
            }
        }
        fun step(name: String, change: (Document) -> TextFieldValue) {
            scenario.onActivity { ViewModelProvider(it)[EditorViewModel::class.java].documents.current.let { doc -> doc.edit(change(doc)) } }
            repeat(4) { frame ->
                rule.mainClock.advanceTimeByFrame()
                val margin = rule.onNodeWithContentDescription("Line numbers")
                assertTrue("numbers, $name, frame $frame", pixels(margin) { r, g, b -> r < 190 && g < 190 && b < 190 } > 0)
                assertTrue("marker, $name, frame $frame", pixels(margin) { r, g, b -> r > 200 && g in 90..190 && b < 90 } > 0)
                assertTrue("current line, $name, frame $frame", pixels(rule.onRoot()) { r, g, b -> r == 0xE8 && g == 0xE8 && b == 0xFF } > 0)
            }
        }
        fun insert(doc: Document, piece: String): TextFieldValue {
            val at = doc.value.selection.end
            return TextFieldValue(doc.value.text.replaceRange(at, at, piece), TextRange(at + piece.length))
        }
        for (lines in listOf(3, 5000)) {
            val content = (1..lines).joinToString("\n") { "line $it" }
            model { documents.current.edit(TextFieldValue(content, TextRange(8))) }
            type("a")
            rule.mainClock.autoAdvance = false
            step("letter in $lines lines") { insert(it, "b") }
            step("Enter in $lines lines") { insert(it, "\n") }
            step("long line in $lines lines") { insert(it, "word ".repeat(40)) }
            step("Backspace in $lines lines") {
                val at = it.value.selection.end
                TextFieldValue(it.value.text.removeRange(at - 1, at), TextRange(at - 1))
            }
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
        }
    }

    @Test fun commandsActOnTheVisibleTab() {
        type("first")
        rule.onAllNodesWithContentDescription("New").onLast().performClick()
        type("second")
        rule.onNodeWithText("new 1").performClick()
        tool("Undo")
        assertEquals("firs", text)
        tool("Redo")
        assertEquals("first", text)
        rule.onNodeWithText("new 2").performClick()
        assertEquals("second", text)
        menu("Edit", "Select All")
        tool("Cut")
        assertEquals("", text)
        rule.onNodeWithText("new 1").performClick()
        menu("Edit", "Select All")
        tool("Paste")
        assertEquals("second", text)
    }

    @Test fun newTabIsReadyForTyping() {
        type("a")
        rule.onAllNodesWithContentDescription("New").onLast().performClick()
        rule.waitForIdle()
        editor.assertIsFocused()
        rule.onNodeWithText("new 1").performClick()
        rule.waitForIdle()
        editor.assertIsFocused()
    }

    @Test fun closingInEveryWayEndsWithNew1() {
        repeat(6) { tool("Close"); assertEquals(listOf("new 1"), names) }
        repeat(6) { tool("Close All"); assertEquals(listOf("new 1"), names) }
        repeat(6) { rule.onAllNodesWithContentDescription("Close").onLast().performClick(); assertEquals(listOf("new 1"), names) }
        rule.mainClock.advanceTimeBy(500)
        Thread.sleep(400)
        repeat(6) { rule.onNodeWithContentDescription("Close new 1").performClick(); assertEquals(listOf("new 1"), names) }
        repeat(3) { menu("File", "Close"); menu("File", "Close All") }
        assertEquals(listOf("new 1"), names)
    }

    @Test fun theLastBlankTabKeepsItsNumber() {
        repeat(2) { rule.onAllNodesWithContentDescription("New").onLast().performClick(); rule.waitForIdle() }
        for (name in listOf("new 1", "new 2")) {
            rule.onNodeWithText(name).performScrollTo().performClick()
            rule.waitForIdle()
            Thread.sleep(400)
            rule.onNodeWithContentDescription("Close $name").performClick()
            rule.waitForIdle()
        }
        assertEquals(listOf("new 3"), names)
        Thread.sleep(400)
        repeat(3) { rule.onNodeWithContentDescription("Close new 3").performClick(); assertEquals(listOf("new 3"), names) }
        rule.onAllNodesWithContentDescription("Close").onLast().performClick()
        for (name in listOf("Close", "Close All")) { tool(name); menu("File", name); assertEquals(listOf("new 3"), names) }
        type("text")
        tool("Close")
        rule.onNodeWithText("No").performClick()
        rule.waitForIdle()
        assertEquals(listOf("new 1"), names)
    }

    @Test fun closeAsksAboutUnsavedText() {
        type("important")
        tool("Close")
        rule.onNodeWithText("Cancel").performClick()
        assertEquals("important", text)
        tool("Close")
        rule.onNodeWithText("No").performClick()
        assertEquals("", text)
        assertEquals(listOf("new 1"), names)
    }

    @Test fun closeAllAsksOneByOne() {
        type("one")
        repeat(2) { rule.onAllNodesWithContentDescription("New").onLast().performClick(); type("text") }
        rule.onAllNodesWithContentDescription("New").onLast().performClick()
        tool("Close All")
        assertEquals(3, names.size)
        rule.onNodeWithText("Save file \"new 1\"?").assertExists()
        rule.onNodeWithText("No").performClick()
        rule.onNodeWithText("Save file \"new 2\"?").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(listOf("new 2", "new 3"), names)
        rule.onNodeWithText("Cancel").assertDoesNotExist()
        tool("Close All")
        repeat(2) { rule.onNodeWithText("No").performClick(); rule.waitForIdle() }
        assertEquals(listOf("new 1"), names)
    }

    @Test fun manyTabsPinAndSwitch() {
        repeat(11) { rule.onAllNodesWithContentDescription("New").onLast().performClick() }
        rule.waitForIdle()
        assertEquals("new 12", doc.name)
        rule.onNodeWithText("new 12").assertIsDisplayed()
        Thread.sleep(400)
        rule.onNodeWithContentDescription("Pin new 12").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("new 12").assertIsDisplayed()
        rule.onNodeWithContentDescription("Tabs").performClick()
        rule.onNodeWithText("8: new 7").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("new 7", doc.name)
        rule.onNodeWithText("new 7").assertIsDisplayed()
        // The pinned tab comes first and shows a mark without a button.
        rule.onNodeWithContentDescription("Pinned", useUnmergedTree = true).assertExists().assertHasNoClickAction()
        scenario.recreate()
        rule.waitForIdle()
        assertEquals("new 7", doc.name)
        rule.onNodeWithContentDescription("Pinned", useUnmergedTree = true).assertExists()
    }

    @Test fun pasteFollowsTheLineEndingsOfTheDocument() {
        type("x\n")
        assertEquals("x\r\n", text)
        clipboard().put(ClipData.newPlainText("", "a\nb\r\nc"))
        tool("Paste")
        assertEquals("x\r\na\r\nb\r\nc", text)
        // The paste of the keyboard and of the text menu arrives as one change of the field.
        editor.performTextInput("1\n2\n3")
        assertEquals("x\r\na\r\nb\r\nc1\r\n2\r\n3", text)
        tool("Undo")
        assertEquals("x\r\na\r\nb\r\nc", text)
    }

    @Test fun caretNeverStopsInsideAWindowsNewline() {
        type("ab\ncd")
        assertEquals("ab\r\ncd", text)
        caret(3)
        type("X")
        assertEquals("abX\r\ncd", text)
        // A tap to the right of the first line.
        editor.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .9f, 30f)) }
        rule.waitForIdle()
        type("Y")
        assertEquals("abXY\r\ncd", text)
    }

    @Test fun arrowsBackspaceAndDeleteTreatTheNewlineAsOne() {
        type("ab\ncd")
        caret(4)
        editor.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionLeft) }
        assertEquals(TextRange(2), doc.value.selection)
        editor.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }
        assertEquals(TextRange(4), doc.value.selection)
        editor.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Backspace) }
        assertEquals("abcd", text)
        tool("Undo")
        caret(2)
        editor.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Delete) }
        assertEquals("abcd", text)
    }

    @Test fun accentedPairsIndentationAndUndo() {
        type("Ťhě qůíčk břówň fóx! júmpéd ďówň")
        assertEquals("Ťhě qůíčk břówň fóx! júmpéd ďówň", text)
        type("\nif (")
        assertTrue(text.endsWith("if ()"))
        type("a) {")
        assertTrue(text.endsWith("if (a) {}"))
        type("\n")
        assertTrue(text, text.endsWith("if (a) {\r\n    \r\n}"))
        tool("Undo")
        assertTrue(text.endsWith("if (a) {}"))
        tool("Redo")
        assertTrue(text.endsWith("{\r\n    \r\n}"))
        repeat(200) { if (doc.canUndo) tool("Undo") }
        assertEquals("", text)
        assertFalse(doc.modified)
    }

    @Test fun findShowsTheMatchAndWraps() {
        model { documents.current.edit(TextFieldValue((1..300).joinToString("\r\n") { "line $it" })) }
        tool("Find")
        fun next() {
            rule.onNodeWithText("Find Next").performScrollTo().performClick()
            rule.waitUntil(5_000) { !model { documents.search.busy } }
            rule.waitForIdle()
        }
        rule.onNode(hasSetTextAction() and hasContentDescription("Find what:")).performTextReplacement("line 250")
        next()
        assertEquals("line 250", text.substring(doc.value.selection.min, doc.value.selection.max))
        assertTrue("must scroll to the match", model { documents.current }.let { visibleTop() > 0 })
        next()
        assertEquals("line 250", text.substring(doc.value.selection.min, doc.value.selection.max))
        rule.onNode(hasSetTextAction() and hasContentDescription("Find what:")).performTextReplacement("nothing")
        next()
        rule.onNodeWithText("Can't find the text", substring = true).assertExists()
    }

    private fun visibleTop(): Float = rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes()
        .maxOf { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange) { null }?.value?.invoke() ?: 0f }

    @Test fun zoomFollowsEveryTapAndSurvivesRotation() {
        type("abc")
        fun height() = editor.fetchSemanticsNode().layoutInfo.let {
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            editor.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { a -> a(results) }
            results.first().getLineBottom(0)
        }
        val normal = height()
        repeat(3) { tool("Zoom In") }
        val larger = height()
        assertTrue("$normal $larger", larger > normal * 1.2f)
        scenario.recreate()
        rule.waitForIdle()
        assertEquals(larger, height(), .5f)
        menu("View", "Zoom", "Restore Default Zoom")
        assertEquals(normal, height(), .5f)
        repeat(20) { tool("Zoom Out") }
        assertTrue(height() > 20)
    }

    @Test fun symbolBarAndIndentGuide() {
        menu("View", "Symbol bar")
        listOf("TAB", "{", "→", "<").forEach { rule.onNode(hasText(it) and hasClickAction()).performScrollTo().performClick() }
        assertEquals("    {}<", text)
        menu("View", "Symbol bar")
        rule.onNodeWithText("TAB").assertDoesNotExist()
        tool("Show Indent Guide")
        tool("Show Indent Guide")
    }

    @Test fun duplicateCutAndCopyWithoutSelectionUseTheLine() {
        type("one\ntwo")
        caret(1)
        menu("Edit", "Line Operations", "Duplicate Current Line")
        assertEquals("one\r\none\r\ntwo", text)
        tool("Cut")
        assertEquals("one\r\ntwo", text)
        assertEquals("one\r\n", clipboard().primaryClip!!.getItemAt(0).text.toString())
        caret(6)
        tool("Copy")
        assertEquals("two", clipboard().primaryClip!!.getItemAt(0).text.toString())
        assertEquals("one\r\ntwo", text)
    }

    @Test fun rotationKeepsTextAndOpenSearch() {
        type("abc\ndef")
        tool("Find")
        val before = doc.state()
        scenario.recreate()
        rule.waitForIdle()
        assertEquals(before, doc.state())
        rule.onNodeWithText("Find Next").assertExists()
    }

    @Test fun suggestionsFollowTheTypedWord() {
        type("Also\nalso\nA")
        suggestions.assertCountEquals(1)
        rule.onNode(hasText("Also") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertEquals("Also\r\nalso\r\nAlso", text)
        suggestions.assertCountEquals(0)
        editor.assertIsFocused()
        tool("Undo")
        assertEquals("Also\r\nalso\r\nA", text)
        suggestions.assertCountEquals(0)
        // Switched off, Enter is a new line although words are offered.
        model { settings.enterTakesWord = false }
        type("l")
        suggestions.assertCountEquals(1)
        type("\n")
        assertEquals("Also\r\nalso\r\nAl\r\n", text)
        suggestions.assertCountEquals(0)
        type("Als")
        suggestions.assertCountEquals(1)
        type("x")
        suggestions.assertCountEquals(0)
    }

    @Test fun enterOfThePhoneKeyboardTakesTheWord() {
        type("Jimmy\n")
        editor.performClick()
        rule.waitUntil(10_000) { model { true }; rule.onAllNodesWithContentDescription("Close suggestions").fetchSemanticsNodes().isEmpty() }
        caret(text.length)
        type("J")
        suggestions.assertCountEquals(1)
        type("\n")
        assertEquals("Jimmy\r\nJimmy", text)
        suggestions.assertCountEquals(0)
        // Backspace right after it: only the word goes back, one step.
        editor.performTextInputSelection(TextRange(text.length))
        editor.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Backspace) }
        rule.waitForIdle()
        assertEquals("Jimmy\r\nJ", text)
        suggestions.assertCountEquals(0)
        type("i")
        suggestions.assertCountEquals(1)
        type("\n")
        type("\n")
        assertEquals("Jimmy\r\nJimmy\r\n", text)
        tool("Undo")
        tool("Undo")
        assertEquals("Jimmy\r\nJi", text)
        // A complete word offers nothing and Enter is a new line.
        type("mmy")
        suggestions.assertCountEquals(0)
        type("\n")
        assertEquals("Jimmy\r\nJimmy\r\n", text)
        // A pasted text is no Enter.
        type("J")
        editor.performTextInput("\nx")
        rule.waitForIdle()
        assertEquals("Jimmy\r\nJimmy\r\nJ\r\nx", text)
    }

    @Test fun suggestionsWithAHardwareKeyboard() {
        type("alfa\nalpaka\n")
        scenario.onActivity { androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime()) }
        Thread.sleep(1500)
        rule.waitForIdle()
        type("al")
        rule.onNodeWithContentDescription("Close suggestions").assertDoesNotExist()
        suggestions.assertCountEquals(2)
        fun press(key: androidx.compose.ui.input.key.Key) { editor.performKeyInput { pressKey(key) }; rule.waitForIdle() }
        press(androidx.compose.ui.input.key.Key.DirectionDown)
        press(androidx.compose.ui.input.key.Key.Enter)
        assertEquals("alfa\r\nalpaka\r\nalpaka", text)
        type("\nal")
        press(androidx.compose.ui.input.key.Key.Tab)
        assertEquals("alfa\r\nalpaka\r\nalpaka\r\nalfa", text)
        type("\nal")
        press(androidx.compose.ui.input.key.Key.Escape)
        suggestions.assertCountEquals(0)
        press(androidx.compose.ui.input.key.Key.DirectionUp)
        assertEquals(4, com.dxproline.editor.utils.position(text, doc.value.selection.end).first)
    }

    @Test fun suggestionsNearTheEndOfTheScreenStayVisible() {
        type((1..60).joinToString("") { "words$it\n" }.take(0) + "wordsA\nwordsB\n")
        model { documents.current.edit(TextFieldValue("wordsA wordsB" + "\r\n".repeat(80), TextRange(173))) }
        type("wor")
        suggestions.assertCountEquals(2)
        suggestions[0].assertIsDisplayed()
        suggestions[1].assertIsDisplayed()
        rule.onNode(hasText("wordsB") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertTrue(text.endsWith("\nwordsB"))
    }

    @Test fun summaryShowsRealNumbers() {
        type("Also\n\nalso\n\nA")
        model { settings.suggestions = false }
        rule.waitForIdle()
        val expected = "Characters (without line endings): 9\nWords: 3\nLines: 5\nDocument length: 17\n" +
            "0 selected characters (0 bytes) in 0 ranges"
        status("length: 17")
        rule.onNodeWithText(expected).assertExists()
        rule.onNodeWithText("OK").performClick()
        menu("View", "Summary...")
        rule.onNodeWithText(expected).assertExists()
        rule.onNodeWithText("OK").performClick()
    }

    @Test fun statusBarMenusAndGoTo() {
        type("a")
        status("Windows (CR LF)")
        rule.onAllNodes(hasText("Windows (CR LF)") and hasClickAction()).onLast().assertIsNotEnabled()
        rule.onNodeWithText("Unix (LF)").performClick()
        rule.waitForIdle()
        type("\n")
        assertEquals("a\n", text)
        tool("Undo")
        status("Unix (LF)")
        rule.onNodeWithText("Windows (CR LF)").performClick()
        rule.waitForIdle()
        status("UTF-8")
        rule.onNodeWithText("Character sets").performClick()
        rule.onNodeWithText("Central European").performClick()
        rule.onNodeWithText("Windows-1250").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("ANSI").assertExists()
        status("Ln: 1")
        rule.onNodeWithText("You can't go further than: 1").assertExists()
        // Without a number nothing happens.
        rule.onNodeWithText("Go").performClick()
        rule.onNodeWithText("You are here: 1").assertExists()
        rule.onNodeWithText("I'm going nowhere").performClick()
        menu("Search", "Go to...")
        rule.onNodeWithText("I'm going nowhere").performClick()
        assertEquals("a", text)
        rule.onNode(hasText("Windows (CR LF)") and hasClickAction()).assertExists()
    }

    @Test fun goToLineAndOffset() {
        model { documents.current.edit(TextFieldValue((1..3000).joinToString("\r\n") { "řánge $it" })) }
        fun go(number: String, offset: Boolean = false) {
            status("Ln: ")
            rule.onNodeWithText(if (offset) "Offset" else "Line").performClick()
            rule.waitUntil(5_000) { rule.onAllNodes(hasSetTextAction() and isFocused() and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty() }
            rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).assertIsFocused().performTextInput(number)
            rule.onNodeWithText("Go").performClick()
            rule.waitForIdle()
            rule.onNodeWithText("Go To...").assertDoesNotExist()
        }
        fun line() = com.dxproline.editor.utils.position(text, doc.value.selection.end)
        go("2500")
        assertEquals(2500 to 1, line())
        assertTrue(visibleTop() > 10000)
        editor.assertIsFocused()
        type("X")
        assertTrue(text.contains("\nXřánge 2500\r\n"))
        go("0")
        assertEquals(1 to 1, line())
        assertEquals(0f, visibleTop())
        go("99999999999999999999999999")
        assertEquals(text.length, doc.value.selection.end)
        assertTrue(visibleTop() > 10000)
        go("11", offset = true)
        assertEquals("řánge 1\r\n".length, doc.value.selection.end)
        go("1", offset = true)
        assertEquals("behind the two bytes of ř", 1, doc.value.selection.end)
        // The chosen kind and the number outlive a rotation, the kind also the window.
        status("Ln: ")
        rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("12a3")
        scenario.recreate()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).assertTextContains("123")
        rule.onNodeWithText("You are here: 2").assertExists()
        rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performImeAction()
        rule.waitForIdle()
        assertTrue(doc.value.selection.end in 100..123)
    }

    @Test fun overtypeSwitchesAndSurvivesRotation() {
        type("Also\nx")
        caret(0)
        status("INS")
        type("B")
        assertEquals("Blso\r\nx", text)
        scenario.recreate()
        rule.waitForIdle()
        rule.onNode(hasText("OVR") and hasClickAction()).assertExists()
        caret(4)
        type("!")
        assertEquals("Blso!\r\nx", text)
        editor.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Insert) }
        rule.waitForIdle()
        caret(0)
        type("C")
        assertEquals("CBlso!\r\nx", text)
    }

    @Test fun shortcutsOfAHardwareKeyboard() {
        fun ctrl(key: androidx.compose.ui.input.key.Key) {
            editor.performKeyInput { withKeyDown(androidx.compose.ui.input.key.Key.CtrlLeft) { pressKey(key) } }
            rule.waitForIdle()
        }
        type("ab")
        ctrl(androidx.compose.ui.input.key.Key.Z)
        assertEquals("a", text)
        ctrl(androidx.compose.ui.input.key.Key.Y)
        assertEquals("ab", text)
        ctrl(androidx.compose.ui.input.key.Key.D)
        assertEquals("ab\r\nab", text)
        ctrl(androidx.compose.ui.input.key.Key.N)
        assertEquals(listOf("new 1", "new 2"), names)
        ctrl(androidx.compose.ui.input.key.Key.W)
        assertEquals(listOf("new 1"), names)
        ctrl(androidx.compose.ui.input.key.Key.F)
        rule.onNodeWithText("Find Next").assertExists()
    }

    @Test fun dialogsSurviveRotation() {
        type("text")
        tool("Close")
        scenario.recreate()
        rule.waitForIdle()
        rule.onNodeWithText("Save file \"new 1\"?").assertExists()
        rule.onNodeWithText("No").performClick()
        rule.waitForIdle()
        assertEquals(listOf("new 1"), names)
        assertEquals("", text)
    }

    @Test fun cuttingMoreThanTheClipboardHoldsLosesNothing() {
        val large = "0123456789\n".repeat(99_000)
        model { documents.current.edit(TextFieldValue(large)) }
        model { documents.current.edit(documents.current.value.copy(selection = TextRange(0, large.length))) }
        tool("Cut")
        // Depending on the Android version it either fits or is refused, but it never disappears.
        if (text.isEmpty()) assertEquals(large.length, clipboard().primaryClip!!.getItemAt(0).text.length)
        else {
            rule.onNodeWithText("The selected text is too large for the clipboard.").assertExists()
            assertEquals(large.length, text.length)
        }
    }

    @Test fun longDocumentsDoNotCrash() {
        for (content in listOf((1..20000).joinToString("\n") { "line $it" }, "x".repeat(60000), "word ".repeat(200000), "\n".repeat(50000))) {
            model { documents.current.edit(TextFieldValue(content)) }
            rule.waitForIdle()
            val started = System.nanoTime()
            type("a")
            android.util.Log.i("DxTiming", "${content.length} chars ${content.count { it == '\n' }} lines: ${(System.nanoTime() - started) / 1_000_000} ms per key")
            assertEquals(content.length + 1, text.length)
        }
    }

    private fun key(key: androidx.compose.ui.input.key.Key, ctrl: Boolean = false, shift: Boolean = false) {
        editor.performKeyInput {
            if (ctrl) keyDown(androidx.compose.ui.input.key.Key.CtrlLeft)
            if (shift) keyDown(androidx.compose.ui.input.key.Key.ShiftLeft)
            pressKey(key)
            if (shift) keyUp(androidx.compose.ui.input.key.Key.ShiftLeft)
            if (ctrl) keyUp(androidx.compose.ui.input.key.Key.CtrlLeft)
        }
        rule.waitForIdle()
    }
    private fun load(content: String, at: Int = 0) {
        model { documents.current.edit(TextFieldValue(content, TextRange(at))) }
        editor.requestFocus()
        rule.waitForIdle()
    }
    private val scroller get() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties
        .VerticalScrollAxisRange) and hasAnyDescendant(hasSetTextAction())).onFirst()
    private val sideways get() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties
        .HorizontalScrollAxisRange) and hasAnyDescendant(hasSetTextAction())).onFirst()
    private fun left() = sideways.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.HorizontalScrollAxisRange].value()

    @Test fun keysWorkWhileTheCaretIsOffScreen() {
        val source = (1..5000).joinToString("\r\n") { "alpha beta $it" }
        val at = source.indexOf("alpha beta 2000\r")
        fun check(expected: TextRange, press: () -> Unit) {
            load(source, at + 7)
            scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 9000f) }
            rule.waitForIdle()
            press()
            assertEquals(expected, doc.value.selection)
        }
        val keys = androidx.compose.ui.input.key.Key
        check(TextRange(at)) { key(keys.MoveHome) }
        check(TextRange(at + 15)) { key(keys.MoveEnd) }
        check(TextRange(at + 7, at + 15)) { key(keys.MoveEnd, shift = true) }
        check(TextRange(at + 10)) { key(keys.DirectionRight, ctrl = true) }
        check(TextRange(at + 6)) { key(keys.DirectionLeft, ctrl = true) }
        check(TextRange(at + 6)) { key(keys.DirectionLeft) }
        check(TextRange(at + 24)) { key(keys.DirectionDown) }
        check(TextRange(0)) { key(keys.MoveHome, ctrl = true) }
        check(TextRange(source.length)) { key(keys.MoveEnd, ctrl = true) }
        check(TextRange(at + 6)) { key(keys.Backspace) }
        assertEquals(source.removeRange(at + 6, at + 7), text)
    }

    @Test fun scrollingDownKeepsTheSidewaysPosition() {
        load((1..3000).joinToString("\n") { "$it " + "word ".repeat(60) })
        sideways.performSemanticsAction(SemanticsActions.ScrollBy) { it(900f, 0f) }
        rule.waitForIdle()
        val before = left()
        assertTrue(before > 500)
        repeat(15) {
            scroller.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, 300f) }
            rule.waitForIdle()
            assertEquals("after ${it + 1}", before, left(), 1f)
        }
    }

    /** A CR is as wide as a letter, so it once needed a row of its own under the longest line. */
    @Test fun windowsLineEndsTakeNoPlace() {
        fun rows(source: String): Pair<Int, Int> {
            load(source)
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            editor.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.first()
            return layout.lineCount to (0 until layout.lineCount).count { layout.getLineStart(it) == layout.getLineEnd(it, true) }
        }
        assertEquals(4 to 0, rows("f".repeat(56) + "\r\nab\r\nab\r\nab"))
        repeat(4) { tool("Zoom In") }
        assertEquals(4 to 0, rows("f".repeat(57) + "\r\nab\r\nab\r\nab"))
        repeat(4) { tool("Zoom Out") }
        // Lines longer than the limit are wrapped. One of these lengths fills a row exactly.
        assertEquals(0, rows((30..50).joinToString("\r\n") { "f".repeat(it) } + "\r\n" + "g".repeat(9000)).second)
    }

    @Test fun arrowsKeepTheColumnBelowATab() {
        load("ab\tab\n" + "        ab\n".repeat(400), 4)
        fun x(): Float {
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            editor.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            return results.first().getCursorRect(doc.value.selection.end).left
        }
        val before = x()
        key(androidx.compose.ui.input.key.Key.DirectionDown)
        assertTrue(doc.value.selection.end > 5)
        assertEquals(before, x(), 15f)
        key(androidx.compose.ui.input.key.Key.DirectionUp)
        assertEquals(TextRange(4), doc.value.selection)
    }

    @Test fun longDocumentTypesAndUndoes() {
        // Otherwise Android sends the whole text to the autofill service and ends the app when it is too long.
        assertEquals(androidx.compose.ui.autofill.ContentDataType.None,
            editor.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDataType])
        val source = (1..90000).joinToString("\r\n") { "line $it" }
        val at = source.indexOf("line 45000\r")
        load(source, at)
        type("77777")
        assertEquals(source.replaceRange(at, at, "77777"), text)
        repeat(5) { tool("Undo") }
        assertEquals(source, text)
        repeat(5) { tool("Redo") }
        assertEquals(source.replaceRange(at, at, "77777"), text)
    }

    private fun firstRowOnScreen(): Int {
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        editor.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.first()
        // Where the field starts above the top edge of the view tells which of its lines is the first visible one.
        val above = scroller.fetchSemanticsNode().boundsInRoot.top - editor.fetchSemanticsNode().positionInRoot.y
        val start = layout.getLineStart(layout.getLineForVerticalPosition(above + 5))
        return layout.layoutInput.text.text.substring(start).substringBefore('\n').trim().substringAfter("line ").toInt()
    }

    @Test fun zoomAndLongPasteKeepThePlace() {
        val source = (1..20000).joinToString("\n") { "line $it" }
        load(source)
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 200_000f) }
        // The scrolling is animated. In a slow emulator the screen may rest for a moment before the end of it.
        var before = -1
        rule.waitUntil(20_000) { firstRowOnScreen().let { now -> (now == before && now > 2000).also { before = now; Thread.sleep(300) } } }
        repeat(3) { tool("Zoom In") }
        assertEquals(before.toFloat(), firstRowOnScreen().toFloat(), 1f)
        repeat(3) { tool("Zoom Out") }
        assertEquals(before.toFloat(), firstRowOnScreen().toFloat(), 1f)
        // A long paste ends with its last line in view.
        load("")
        clipboard().put(ClipData.newPlainText("", (1..5000).joinToString("\n") { "line $it" }))
        tool("Paste")
        assertTrue("${firstRowOnScreen()}", firstRowOnScreen() > 4900)
    }
}
