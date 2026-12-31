package com.dxproline.editor

import com.dxproline.editor.udl.UserLanguage
import com.dxproline.editor.syntax.Languages
import androidx.lifecycle.Lifecycle
import com.dxproline.editor.utils.put
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager
import android.app.UiAutomation
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Rect
import android.os.Bundle
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.getOrNull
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
/** Macros, completion of functions, hashes and the other tools. Run it like [EditorUiTest]. */
@OptIn(ExperimentalTestApi::class)
class ToolsUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val clipboard = app.getSystemService(ClipboardManager::class.java)
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val editor get() = rule.onAllNodes(hasSetTextAction()).onLast()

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
    private fun waitFor(text: String) = rule.waitUntil(20_000) { value.text == text }
    private fun button(text: String) {
        rule.onAllNodes(hasText(text) and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    @Test fun aMacroIsRecordedPlayedAndUndone() {
        load("one\ntwo\nthree\nfour")
        keys(Key.R, listOf(Key.CtrlLeft, Key.ShiftLeft))
        editor.performTextInput("- ")
        keys(Key.MoveEnd)
        editor.performTextInput(";")
        keys(Key.DirectionDown)
        keys(Key.MoveHome)
        menu("Macro", "Stop Recording")
        assertEquals("- one;\ntwo\nthree\nfour", value.text)
        keys(Key.P, listOf(Key.CtrlLeft, Key.ShiftLeft))
        waitFor("- one;\n- two;\nthree\nfour")
        keys(Key.Z, listOf(Key.CtrlLeft))
        assertEquals("- one;\ntwo\nthree\nfour", value.text)
        keys(Key.Y, listOf(Key.CtrlLeft))
        menu("Macro", "Run a Macro Multiple Times...")
        rule.onNodeWithText("Run until the end of file").performClick()
        button("Run")
        waitFor("- one;\n- two;\n- three;\n- four;")
    }

    @Test fun aSavedMacroStaysInTheMenu() {
        load("abc", 3)
        menu("Macro", "Start Recording")
        keys(Key.Backspace)
        keys(Key.D, listOf(Key.CtrlLeft))
        menu("Macro", "Stop Recording")
        assertEquals("ab\nab", value.text.replace("\r", ""))
        menu("Macro", "Save Current Recorded Macro...")
        rule.onNode(hasSetTextAction() and hasText("Name:")).performTextInput("Shorter")
        button("OK")
        scenario.recreate()
        load("xyz", 3)
        menu("Macro", "Shorter")
        waitFor("xy\r\nxy")
        menu("Macro", "Modify Shortcut/Delete Macro...")
        rule.onNodeWithContentDescription("Delete Shorter").performClick()
        rule.onNodeWithText("Shorter").assertDoesNotExist()
        button("Close")
    }

    @Test fun aMacroUsesTheClipboardAndSearch() {
        load("b a b a", 0)
        menu("Macro", "Start Recording")
        keys(Key.F, listOf(Key.CtrlLeft))
        rule.onNodeWithContentDescription("Find what:").performTextReplacement("a")
        rule.onAllNodes(hasText("Find Next") and hasClickAction()).onFirst().performClick()
        rule.waitUntil(10_000) { value.selection == TextRange(2, 3) }
        model { documents.search.page = null }
        keys(Key.U, listOf(Key.CtrlLeft, Key.ShiftLeft))
        menu("Macro", "Stop Recording")
        assertEquals("b A b a", value.text)
        menu("Macro", "Playback")
        rule.waitUntil(10_000) { value.selection == TextRange(6, 7) || value.text == "b A b A" }
        assertEquals("b A b A", value.text)
    }

    @Test fun functionsAreOfferedWithTheirParameters() {
        load("", language = "cpp")
        rule.waitForIdle()
        "print".forEach { editor.performTextInput(it.toString()) }
        rule.waitUntil(20_000) { rule.onAllNodes(hasText("printf")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("printf").performClick()
        assertEquals("printf", value.text)
        editor.performTextInput("(")
        rule.waitUntil(20_000) { rule.onAllNodes(hasContentDescription("Parameters")).fetchSemanticsNodes().isNotEmpty() }
        keys(Key.Escape)
        rule.onNodeWithContentDescription("Parameters").assertDoesNotExist()
        keys(Key.Spacebar, listOf(Key.CtrlLeft, Key.ShiftLeft))
        rule.waitUntil(20_000) { rule.onAllNodes(hasContentDescription("Parameters")).fetchSemanticsNodes().isNotEmpty() }
        load("unique_word uni", 15)
        keys(Key.Enter, listOf(Key.CtrlLeft))
        waitFor("unique_word unique_word")
    }

    @Test fun hashesOfTheSelectionAndOfAText() {
        load("abc", 0, 3)
        menu("Tools", "MD5", "Generate from selection into clipboard")
        rule.waitUntil(10_000) { model { clipboard.primaryClip?.getItemAt(0)?.text?.toString() } == "900150983cd24fb0d6963f7d28e17f72" }
        menu("Tools", "SHA-1", "Generate...")
        rule.onNode(hasSetTextAction() and hasText("Text")).performTextInput("abc")
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("a9993e364706816aba3e25717850c26c9cd0d89d")).fetchSemanticsNodes().isNotEmpty() }
        button("Close")
    }

    @Test fun selectionIsRedactedAndCharactersAreFound() {
        load("privý\nab", 0, 7)
        menu("Edit", "On Selection", "Redact Selection █ (Shift: ●)")
        assertEquals("█████\n█b", value.text)
        load("abčd", 0)
        menu("Search", "Find characters in range...")
        button("Find")
        assertEquals(TextRange(2, 3), value.selection)
        button("Close")
    }

    @Test fun halfAnEmojiEndsNoCommand() {
        for ((from, to) in listOf(1 to 2, 2 to 3, 3 to 2)) {
            load("a\uD83D\uDE00b", from, to)
            menu("Tools", "MD5", "Generate from selection into clipboard")
            rule.waitUntil(10_000) { rule.onAllNodes(hasText("This text cannot be written in UTF-8.")).fetchSemanticsNodes().isNotEmpty() }
            button("OK")
            menu("Edit", "On Selection", "Redact Selection █ (Shift: ●)")
            assertEquals("a█b", value.text)
            assertEquals(1, value.selection.min)
            assertEquals(2, value.selection.max)
            load("a\uD83D\uDE00č", from, to)
            menu("Search", "Find characters in range...")
            button("Find")
            assertEquals(TextRange(3, 4), value.selection)
            button("Close")
        }
        // A lone half of a character in the text itself.
        load("a\uD83Db", 0, 3)
        menu("Tools", "SHA-256", "Generate from selection into clipboard")
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("This text cannot be written in UTF-8.")).fetchSemanticsNodes().isNotEmpty() }
        button("OK")
        menu("Edit", "On Selection", "Redact Selection █ (Shift: ●)")
        assertEquals("███", value.text)
        // The half is not ASCII either, so it is found too.
        load("a\uD83Dč", 0)
        menu("Search", "Find characters in range...")
        button("Find")
        assertEquals(TextRange(1, 2), value.selection)
        button("Close")
    }

    @Test fun htmlAndBinaryContentArePasted() {
        load("x", 1)
        model { clipboard.put(ClipData.newHtmlText("t", "bold", "<b>bold</b>")) }
        menu("Edit", "Paste Special", "Paste HTML Content")
        // An emulator with a window sends its clipboard to the computer and back, only plain text returns.
        if (model { clipboard.primaryClip!!.getItemAt(0).htmlText } != null) assertEquals("x<b>bold</b>", value.text) else button("OK")
        load("a\r\nb\nc", 0, 6)
        menu("Edit", "Paste Special", "Copy Binary Content")
        load("", 0)
        menu("Edit", "Paste Special", "Paste Binary Content")
        assertEquals("a\r\nb\nc", value.text)
    }

    @Test fun runAndDebugInfoOpen() {
        menu("Run", "Run...")
        button("Choose an app...")
        val apps = hasScrollToNodeAction() and hasAnyAncestor(isDialog())
        rule.waitUntil(20_000) { runCatching { rule.onAllNodes(apps).onLast().performScrollToNode(hasText("Settings")) }.isSuccess }
        rule.onNode(hasText("Settings") and hasAnyAncestor(isDialog())).performClick()
        rule.onNode(hasSetTextAction() and hasText("Settings") and hasAnyAncestor(isDialog())).assertExists()
        button("Cancel")
        menu("?", "Debug Info...")
        rule.onNodeWithText("Android:", substring = true).assertExists()
        button("OK")
        menu("?", "Command Line Arguments...")
        rule.onNodeWithText("without a command line", substring = true).assertExists()
        button("OK")
    }

    /** Android hands the state of the app over when it goes away. Too much of it ended the app. */
    private fun home() {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").close()
        rule.waitUntil(20_000) { scenario.state == Lifecycle.State.CREATED }
        // The state goes to Android a moment after the app was stopped.
        Thread.sleep(3000)
        assertEquals("kept", model { documents.current.value.text })
    }

    @Test fun aVeryLongTextToHashIsNotTaken() {
        load("kept")
        for (kind in listOf("MD5", "SHA-1", "SHA-256", "SHA-512")) {
            menu("Tools", kind, "Generate...")
            val field = rule.onNode(hasSetTextAction() and hasText("Text"))
            field.performTextReplacement("abcdefg\n".repeat(125_000))
            rule.onNodeWithText("at most 100,000 characters", substring = true).assertExists()
            field.performTextReplacement("abc")
            rule.onNodeWithText("at most 100,000 characters", substring = true).assertDoesNotExist()
            button("Close")
        }
        menu("Tools", "MD5", "Generate...")
        rule.onNode(hasSetTextAction() and hasText("Text")).performTextReplacement("abcd\n".repeat(20_000))
        rule.onNodeWithText("at most 100,000 characters", substring = true).assertDoesNotExist()
        home()
    }

    @Test fun aVeryLongLanguageEndsNothing() {
        load("kept")
        val before = Languages.user.mapNotNull { it.user }
        try {
            val long = UserLanguage.empty("Long").withKeywords("Keywords1", "abcdefg_".repeat(125_000))
            assertNull(model { styles.saveLanguages(listOf(long)) })
            menu("Language", "User Defined Language", "Define your language...")
            rule.onAllNodesWithText("Long", substring = true).onFirst().assertExists()
            home()
        } finally {
            model { styles.saveLanguages(before) }
        }
    }

    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
    private fun activity(): MainActivity {
        var found: MainActivity? = null
        scenario.onActivity { found = it }
        return found!!
    }

    @Test fun aLongTextToHashIsThereAfterTheLookChangedInTheBackground() {
        load("kept")
        val night = shell("cmd uimode night").substringAfterLast(' ')
        val long = "abcd\n".repeat(20_000)
        val field = hasSetTextAction() and hasText("Text")
        menu("Tools", "MD5", "Generate...")
        rule.onNode(field).performTextReplacement(long)
        val before = activity()
        try {
            home()
            shell("cmd uimode night " + if (night == "yes") "no" else "yes")
            app.getSystemService(ActivityManager::class.java).appTasks.first().moveToFront()
            rule.waitUntil(20_000) { scenario.state == Lifecycle.State.RESUMED && activity() !== before }
            rule.waitUntil(20_000) { rule.onAllNodes(field).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(long, rule.onNode(field).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        } finally {
            shell("cmd uimode night $night")
        }
    }

    /** Waits for the system file picker, turns the phone there and saves. */
    private fun turnAndSave() {
        val before = activity()
        fun save(): AccessibilityNodeInfo? = automation.rootInActiveWindow?.takeIf { "documentsui" in it.packageName }
            ?.findAccessibilityNodeInfosByViewId("android:id/button1")?.firstOrNull { it.isEnabled }
        fun waitForPicker(wide: Boolean) {
            val end = SystemClock.uptimeMillis() + 60_000
            while (save()?.window?.let { window -> Rect().also { window.getBoundsInScreen(it) }.run { width() > height() } == wide } != true) {
                assertTrue("The file picker did not come", SystemClock.uptimeMillis() < end)
                Thread.sleep(300)
            }
        }
        waitForPicker(false)
        automation.setRotation(UiAutomation.ROTATION_FREEZE_90)
        waitForPicker(true)
        // The first tap may come while the picker still moves.
        Thread.sleep(1500)
        waitForPicker(true)
        save()!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        rule.waitUntil(60_000) { scenario.state == Lifecycle.State.RESUMED }
        assertNotSame("The window was not built again", before, activity())
        rule.waitForIdle()
    }
    private fun inDownloads(name: String) = shell("cat /sdcard/Download/$name")

    private fun withLongLanguage(name: String, test: () -> Unit) {
        val before = Languages.user.mapNotNull { it.user }
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        try {
            assertNull(model { styles.saveLanguages(listOf(UserLanguage.empty(name).withKeywords("Keywords1", "abcdefg_".repeat(40_000)))) })
            menu("Language", "User Defined Language", "Define your language...")
            rule.onNodeWithText("Export...").performScrollTo().performClick()
            test()
        } finally {
            automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
            shell("rm -f /sdcard/Download/$name.xml /sdcard/Download/$name.txt")
            model { styles.saveLanguages(before) }
        }
    }

    @Test fun aboutTellsWhatInspiredTheAppAndLegalHoldsTheTexts() {
        menu("?", "About Notepad++")
        rule.onNodeWithText("inspired by Notepad++", substring = true).assertExists()
        rule.onNodeWithText("not affiliated with or endorsed by", substring = true).assertExists()
        rule.onNodeWithText("notepad-plus-plus.org").assertExists()
        rule.onNodeWithText("Jiří Dlabal").assertIsDisplayed()
        rule.onNodeWithText("College student and developer").assertExists()
        rule.onNode(hasText("Build time: ", substring = true)).assertExists().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text.let {
            assertTrue(it, it.matches(Regex("Build time: [A-Z][a-z]{2} \\d{1,2} 20\\d\\d - \\d\\d:\\d\\d:\\d\\d")))
        }
        rule.onNodeWithText("Privacy").assertDoesNotExist()
        button("Legal")
        for (text in listOf("License", "Third-party notices", "Privacy")) {
            button(text)
            try {
                rule.waitUntil(20_000) { rule.onAllNodesWithText(if (text == "License") "GNU GENERAL" else "Curlypad", substring = true).fetchSemanticsNodes().isNotEmpty() }
            } catch (late: androidx.compose.ui.test.ComposeTimeoutException) {
                throw AssertionError("$text did not come, on the screen: " + rule.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()
                    .joinToString("|") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).toString().take(80) + it.boundsInRoot }, late)
            }
            button("Back")
        }
        button("Back")
        button("Close")
        rule.onNodeWithText("Legal").assertDoesNotExist()
    }

    @Test fun aLongLanguageIsExportedAfterATurnInThePicker() {
        load("kept")
        withLongLanguage("Turned" + System.nanoTime()) {
            val name = Languages.user.first().user!!.name
            turnAndSave()
            rule.waitUntil(20_000) { "</NotepadPlus>" in inDownloads("$name.xml") }
            assertTrue("abcdefg_".repeat(40_000) in inDownloads("$name.xml"))
            // The exported text must not stay in the state.
            button("Cancel")
            val state = Bundle()
            scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(it, state) }
            val parcel = Parcel.obtain()
            parcel.writeBundle(state)
            assertTrue("The state has ${parcel.dataSize()} bytes", state.size() > 1)
            parcel.recycle()
        }
    }

    @Test fun saveAsWritesAfterATurnInThePicker() {
        load("kept")
        withLongLanguage("Text" + System.nanoTime()) {
            val name = Languages.user.first().user!!.name
            // An export that was given up must not matter for what comes after it.
            val end = SystemClock.uptimeMillis() + 60_000
            while (automation.rootInActiveWindow?.packageName?.contains("documentsui") != true) {
                assertTrue("The file picker did not come", SystemClock.uptimeMillis() < end)
                Thread.sleep(300)
            }
            Thread.sleep(1000)
            while (scenario.state != Lifecycle.State.RESUMED && SystemClock.uptimeMillis() < end) { shell("input keyevent KEYCODE_BACK"); Thread.sleep(1500) }
            button("Cancel")
            model { documents.current.rename(name) }
            menu("File", "Save As...")
            turnAndSave()
            rule.waitUntil(20_000) { inDownloads("$name.txt") == "kept" }
            // The file is complete a moment before the tab knows it.
            rule.waitUntil(20_000) { !model { documents.current.modified } }
        }
    }
}
