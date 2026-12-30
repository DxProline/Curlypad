package com.dxproline.editor

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.data.storage.AndroidFileStorage
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.editor.NppMenu
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The panels beside or under the text and the list of windows. Run it like [EditorUiTest]. */
class PanelsUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val disk = FolderUiTest.Disk()

    @Before fun start() {
        bePatient()
        listOf("session", "recent-files", "backups").forEach { File(app.filesDir, it).deleteRecursively() }
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        EditorViewModel.openStorage = { disk }
        disk.put("b.txt", "beta")
        disk.put("a.java", "class Bird {\n    void sing() {\n    }\n    void fly() {\n    }\n}\n")
        disk.put("c.md", "gamma")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    @After fun stop() {
        scenario.close()
        EditorViewModel.openStorage = ::AndroidFileStorage
        forgetSettings()
    }
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        rule.waitForIdle()
        return result!!.getOrThrow()
    }
    private fun until(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!condition()) {
            assertTrue("$what did not happen", System.currentTimeMillis() < end)
            Thread.sleep(50)
            rule.waitForIdle()
        }
    }
    private fun open(vararg names: String) {
        model { open(names.map(::treeUri)) }
        until("opening") { model { !opening } }
    }
    private fun menu(vararg path: String) {
        rule.onNodeWithText(NppMenu.shown(path[0])).performScrollTo().performClick()
        path.drop(1).forEach { rule.onAllNodes(hasText(NppMenu.shown(it)) and hasClickAction()).onLast().performScrollTo().performClick() }
        rule.waitForIdle()
    }
    private fun press(name: String) {
        rule.onNodeWithContentDescription(name).performClick()
        rule.waitForIdle()
    }
    private fun choose(entry: String) {
        rule.onAllNodesWithText(entry).onLast().performClick()
        rule.waitForIdle()
    }
    private fun hold(name: String) {
        rule.onNodeWithText(name).performTouchInput { longClick() }
        rule.waitForIdle()
    }
    private fun sees(part: String) = rule.onAllNodesWithText(part, substring = true).fetchSemanticsNodes().isNotEmpty()
    private val names get() = model { documents.tabs.map { it.name } }
    private val current get() = model { documents.current.name }
    private val text get() = model { documents.current.value.text }
    private fun listed() = rule.onAllNodes(hasContentDescription("Document ", substring = true) and hasClickAction()).fetchSemanticsNodes()
        .sortedBy { it.boundsInRoot.top }.map { it.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].single().removePrefix("Document ") }.filter { '.' in it }

    @Test fun documentListSwitchesSortsAndCloses() {
        open("b.txt", "a.java", "c.md")
        menu("View", "Document List")
        assertEquals(listOf("b.txt", "a.java", "c.md"), listed())
        press("Document b.txt")
        assertEquals("b.txt", current)
        rule.onNodeWithText("Name").performClick()
        assertEquals(listOf("a.java", "b.txt", "c.md"), listed())
        rule.onNodeWithText("Name ▲").performClick()
        assertEquals(listOf("c.md", "b.txt", "a.java"), listed())
        rule.onNodeWithText("Ext.").performClick()
        assertEquals(listOf("a.java", "c.md", "b.txt"), listed())
        rule.onNodeWithText("Ext. ▲").performClick()
        rule.onNodeWithText("Ext. ▼").performClick()
        assertEquals("the order of the tabs", listOf("b.txt", "a.java", "c.md"), listed())
        rule.onNodeWithContentDescription("Document a.java").performTouchInput { longClick() }
        choose("Close")
        assertEquals(listOf("b.txt", "c.md"), names)
        scenario.recreate()
        rule.waitForIdle()
        assertEquals("the panel stays open", listOf("b.txt", "c.md"), listed())
        press("Close Document List")
        assertEquals(0, listed().size)
    }

    @Test fun functionListGoesToAFunction() {
        open("a.java")
        menu("View", "Function List")
        until("reading") { sees("sing") && sees("Bird") }
        rule.onNodeWithText("fly").performClick()
        assertEquals("fly", model { documents.current.value.run { text.substring(selection.min, selection.max) } })
        press("Sort")
        fun top(name: String) = rule.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.top
        assertTrue(top("fly") < top("sing"))
        press("Sort")
        assertTrue(top("sing") < top("fly"))
        rule.onNodeWithContentDescription("Search functions").performTextReplacement("SIN")
        assertTrue(sees("sing") && rule.onAllNodes(hasText("fly") and hasClickAction()).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithContentDescription("Search functions").performTextReplacement("")
        model { documents.current.edit(TextFieldValue(documents.current.value.text.replace("fly", "jump"))) }
        // The keyboard of the search leaves room only for the first rows.
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        rule.mainClock.advanceTimeBy(500)
        until("following the text") { rule.onAllNodes(hasText("jump") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        open("b.txt")
        until("the other document") { sees("There is no function list") }
    }

    @Test fun documentMapScrollsTheText() {
        model { documents.current.edit(TextFieldValue((1..600).joinToString("\n") { "line $it" })) }
        menu("View", "Document Map")
        val map = rule.onNode(hasContentDescription("Document Map") and hasNoClickAction())
        fun shown() = rule.onAllNodes(hasContentDescription("Document Map") and hasNoClickAction()).fetchSemanticsNodes().size
        assertEquals(1, shown())
        map.performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX, bottom - 10)) }
        rule.waitForIdle()
        map.performTouchInput { swipeUp() }
        rule.waitForIdle()
        // The map reads another document without a trace of the last one.
        open("a.java")
        assertEquals(1, shown())
        menu("View", "Document Map")
        assertEquals("the same entry closes it", 0, shown())
    }

    @Test fun clipboardHistoryAndCharacterPanelInsert() {
        menu("Edit", "Clipboard History")
        // What was in the clipboard before is there too.
        model { documents.clips.clear() }
        assertTrue(sees("Texts copied from now on"))
        model { documents.current.edit(TextFieldValue("one two", TextRange(0, 3))) }
        menu("Edit", "Copy")
        until("keeping the first") { model { documents.clips.firstOrNull() } == "one" }
        model { documents.current.edit(TextFieldValue("one two", TextRange(4, 7))) }
        menu("Edit", "Cut")
        until("keeping the second") { model { documents.clips.take(2) } == listOf("two", "one") }
        assertEquals("one ", text)
        rule.onAllNodes(hasText("one") and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        assertEquals("one one", text)
        menu("Edit", "Character Panel")
        rule.onNodeWithText("HTML Decimal").assertExists()
        rule.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToIndex(65)
        rule.onAllNodesWithText("41").onFirst().performClick()
        rule.waitForIdle()
        assertEquals("a cell inserts its text", "one one41", text)
        rule.onAllNodesWithText("&#65;").onFirst().performClick()
        rule.waitForIdle()
        assertEquals("one one41&#65;", text)
        rule.onNode(hasText("Clipboard History") and hasClickAction()).performClick()
        press("Clear the history")
        assertTrue(sees("Texts copied from now on"))
    }

    @Test fun projectPanelKeepsFilesAndFindsInThem() {
        menu("View", "Project Panels", "Project Panel 1")
        rule.onNodeWithText("Workspace").performClick()
        choose("Add New Project")
        hold("Project Name")
        choose("Rename")
        rule.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("Birds & co")
        choose("OK")
        hold("Birds & co")
        choose("Add Folder")
        choose("OK")
        assertTrue(sees("Folder Name") && sees("Workspace *"))
        model { addToProject(projects[0], projects[0].projects[0].children[0], listOf("b.txt", "a.java").map(::treeUri)) }
        until("adding") { sees("a.java") }
        rule.onNodeWithText("a.java").performClick()
        until("opening") { current == "a.java" }
        hold("b.txt")
        choose("Move Down")
        assertEquals(listOf("a.java", "b.txt"), model { projects[0].projects[0].children[0].children.map { it.name } })
        disk.put("w.xml", "")
        model { saveProject(projects[0], treeUri("w.xml"), false) }
        until("saving") { "Birds &amp; co" in disk.text("w.xml") && model { !projects[0].modified } }
        rule.onNodeWithText("w.xml").performClick()
        choose("New Workspace")
        assertTrue(sees("Tap Workspace"))
        model { loadProject(projects[0], treeUri("w.xml")) }
        until("loading") { sees("Birds & co") }
        rule.onNodeWithText("w.xml").performClick()
        choose("Find in Projects...")
        rule.onNodeWithContentDescription("Find what:").performTextReplacement("beta")
        rule.onNodeWithText("Find All").performScrollTo().performClick()
        until("finding") { sees("1 hit in 1 of 2 files") || sees("1 hits in 1 of 2 files") }
    }

    @Test fun windowsDialogWorksWithMoreTabs() {
        open("b.txt", "a.java", "c.md")
        menu("Window", "Windows...")
        assertTrue(sees("Documents: 3"))
        press("Sort by Name")
        press("Choose b.txt")
        press("Copy names")
        val clipboard = app.getSystemService(ClipboardManager::class.java)
        var copied: ClipData? = null
        scenario.onActivity { copied = clipboard.primaryClip }
        assertEquals("b.txt\r\nc.md", copied!!.getItemAt(0).text.toString())
        rule.onNode(hasText("Close") and hasAnyAncestor(isDialog())).performClick()
        rule.waitForIdle()
        assertEquals(listOf("a.java"), names)
        open("b.txt")
        menu("Window", "Windows...")
        press("Choose b.txt")
        press("Choose a.java")
        press("Show")
        assertEquals("a.java", current)
    }
}
