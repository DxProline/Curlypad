package com.dxproline.editor

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.storage.AndroidFileStorage
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.data.storage.FolderItem
import com.dxproline.editor.utils.documentPath
import android.content.Intent
import androidx.core.net.toUri
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.editor.NppMenu
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Folders, sessions and files from other apps, with a tree in memory. Run it like [EditorUiTest]. */
class FolderUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    internal class Disk : FileStorage {
        val files = ConcurrentHashMap<String, ByteArray>()
        val times = ConcurrentHashMap<String, Long>()
        val readOnly: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val full: MutableSet<String> = ConcurrentHashMap.newKeySet()
        @Volatile var clock = 1L
        fun put(name: String, text: String) {
            files[treeUri(name)] = text.toByteArray()
            times[treeUri(name)] = clock++
        }
        fun text(name: String) = String(files.getValue(treeUri(name)))
        override fun metadata(uri: String): FileMetadata {
            val bytes = files[uri] ?: throw FileNotFoundException()
            return FileMetadata(uri, documentPath(uri)!!.second.substringAfterLast('/'), bytes.size.toLong(), canWrite = uri !in readOnly, lastModified = times[uri])
        }
        /** Holds back a read that has already taken the content. */
        @Volatile var slow: CountDownLatch? = null
        override fun openRead(uri: String) = (files[uri] ?: throw FileNotFoundException()).inputStream().also {
            slow?.await(10, TimeUnit.SECONDS)
        }
        override fun write(uri: String, bytes: ByteArray) {
            if (uri in full) {
                files[uri] = ByteArray(0)
                full.remove(uri)
                throw IOException("No space left on device")
            }
            files[uri] = bytes
            times[uri] = clock++
        }
        override fun retainAccess(file: FileMetadata) {}
        override fun openFolder(tree: String) = FolderItem(tree, "Docs", folder = true)
        override fun children(folder: String): List<FolderItem> {
            val base = documentPath(folder)!!.second + "/"
            return files.keys.asSequence().map { documentPath(it)!!.second }.filter { it.startsWith(base) }.map { it.removePrefix(base) }
                .map { it.substringBefore('/') to ('/' in it) }.distinct().map { (name, folder) -> FolderItem(treeUri(base.removePrefix("primary:Docs/") + name), name, folder) }.toList()
        }
        override fun delete(uri: String) = uri !in readOnly && files.remove(uri) != null
        override fun rename(uri: String, name: String): String? {
            if (uri in readOnly) return null
            val target = uri.substringBeforeLast('/') + "/" + name
            files[target] = files.remove(uri) ?: throw FileNotFoundException()
            times[target] = times.remove(uri)!!
            return target
        }
        override fun canStillWrite(uri: String) = uri !in readOnly
    }

    private val disk = Disk()

    @Before fun start() {
        bePatient()
        listOf("session", "recent-files", "interrupted-save", "backups").forEach { File(app.filesDir, it).deleteRecursively() }
        EditorViewModel.openStorage = { disk }
        disk.put("a.txt", "alpha\nsecond")
        disk.put("b.py", "beta")
        disk.put("sub/c.txt", "gamma alpha")
        app.getSharedPreferences("settings", 0).edit().clear().commit()
    }

    @After fun stop() {
        scenario.close()
        EditorViewModel.openStorage = ::AndroidFileStorage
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
    private val names get() = model { documents.tabs.map { it.name } }
    private val text get() = model { documents.current.value.text }
    private val editor get() = rule.onAllNodes(hasSetTextAction()).onLast()
    private fun type(value: String) {
        value.forEach { editor.performTextInput(it.toString()) }
        rule.waitForIdle()
    }
    private fun menu(vararg path: String) {
        rule.onNodeWithText(NppMenu.shown(path[0])).performScrollTo().performClick()
        path.drop(1).forEach { rule.onNode(hasText(NppMenu.shown(it)) and hasClickAction()).performScrollTo().performClick() }
        rule.waitForIdle()
    }
    private fun answer(button: String) {
        rule.onNodeWithText(button).performClick()
        rule.waitForIdle()
    }
    private fun sees(part: String) = rule.onAllNodesWithText(part, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun expect(part: String) = until("\"$part\"") { sees(part) }

    private val root = "content://com.android.externalstorage.documents/tree/primary%3ADocs/document/primary%3ADocs"
    private fun addFolder() = model { openFolder(root) { workspace.add(it); documents.search.folder = it } }

    @Test fun workspaceOpensFilesAndFindsInThem() {
        launch()
        addFolder()
        menu("View", "Folder as Workspace")
        rule.onNodeWithText("sub").performClick()
        until("unfolding") { sees("c.txt") }
        rule.onNodeWithText("c.txt").performClick()
        until("opening") { names == listOf("c.txt") }
        rule.onNodeWithText("sub").performTouchInput { longClick() }
        rule.onNodeWithText("Find in Files...").performClick()
        rule.onNodeWithContentDescription("Directory:").assertTextContains("/storage/emulated/0/Docs/sub")
        addFolder()
        rule.onNodeWithContentDescription("Find what:").performTextReplacement("alpha")
        rule.onNodeWithText("Find All").performScrollTo().performClick()
        expect("2 hits in 2 of 3 files")
        until("the results above the keyboard") { sees("Line 1: alpha") }
        rule.onNode(hasText("Line 1: alpha")).performClick()
        until("opening the found file") { model { documents.current.name } == "a.txt" }
        assertEquals(TextRange(0, 5), model { documents.current.value.selection })
        // The open files change in the editor, the closed one on the disk.
        model { documents.close(documents.byFile(treeUri("sub/c.txt"))!!) }
        rule.onNodeWithContentDescription("Replace with:").performTextReplacement("omega")
        rule.onNodeWithText("Replace in Files").performScrollTo().performClick()
        answer("Yes")
        expect("2 occurrences were replaced in 2 files")
        assertEquals("omega\nsecond", text)
        assertEquals("alpha\nsecond", disk.text("a.txt"))
        assertEquals("gamma omega", disk.text("sub/c.txt"))
        // The older text of the closed file can be opened again.
        val kept = kotlinx.coroutines.runBlocking { model { this }.backups() }.first { it.name == "c.txt" }
        model { restore(kept) }
        until("opening the backup") { text == "gamma alpha" }
        model { documents.close(documents.current) }
        menu("View", "Folder as Workspace")
        assertFalse(sees("Locate current file"))
    }

    @Test fun sessionComesBackWithItsMarks() {
        launch()
        open("a.txt", "b.py")
        model { documents.current = documents.tabs.first { it.name == "a.txt" } }
        model { documents.current.bookmarks = setOf(1); documents.togglePin(documents.current); documents.colors[documents.current.id] = 2
            documents.current.edit(documents.current.value.copy(selection = TextRange(3, 6))) }
        disk.put("s.xml", "")
        model { saveSession(treeUri("s.xml")) }
        until("saving the session") { "tabPinned" in disk.text("s.xml") }
        model { documents.tabs.toList().forEach(documents::close) }
        model { loadSession(treeUri("s.xml")) }
        until("loading") { names == listOf("a.txt", "b.py") && model { !opening } }
        model {
            val tab = documents.current
            assertEquals("a.txt", tab.name)
            assertEquals(setOf(1), tab.bookmarks)
            assertEquals(TextRange(3, 6), tab.value.selection)
            assertEquals(2, documents.colors[tab.id])
            assertTrue(tab.id in documents.pinned)
        }
        model { loadSession(treeUri("a.txt")) }
        expect("not valid")
    }

    @Test fun aSessionScrollsTheTextOnTheScreen() {
        disk.put("a.txt", (1..300).joinToString("\n") { "$it " + "wide ".repeat(80) })
        launch()
        open("a.txt")
        disk.put("s.xml", "")
        model { saveSession(treeUri("s.xml")) }
        until("saving the session") { "xOffset=" in disk.text("s.xml") }
        val saved = disk.text("s.xml")
        // Zero is the first line. The tab is open the first time and closed the second time.
        for ((round, row) in listOf(0, 120, 0, 120).withIndex()) {
            disk.put("s.xml", saved.replace(Regex("firstVisibleLine=\"\\d+\" xOffset=\"\\d+\""), "firstVisibleLine=\"$row\" xOffset=\"400\""))
            if (round > 1) model { documents.tabs.toList().forEach(documents::close) }
            model { loadSession(treeUri("s.xml")) }
            until("loading") { names == listOf("a.txt") && model { !opening && documents.current.sessionScroll > 0 } }
            rule.waitForIdle()
            // The editor writes here where it really stands.
            until("scrolling to $row") { model { documents.current.place.let { it.row.toInt() == row && it.left == 400 } } }
            Thread.sleep(500)
            model { assertEquals(400, documents.current.place.left); assertEquals(row, documents.current.place.row.toInt()) }
        }
    }

    @Test fun aSessionNeverSelectsHalfACharacter() {
        launch()
        open("a.txt")
        model { documents.current.edit(documents.current.value.copy(selection = TextRange(3, 6))) }
        disk.put("s.xml", "")
        model { saveSession(treeUri("s.xml")) }
        until("saving the session") { "startPos=\"3\"" in disk.text("s.xml") }
        model { documents.tabs.toList().forEach(documents::close) }
        // Now 3 is inside an emoji and 6 between CR and LF.
        disk.put("a.txt", "ab\uD83D\uDE00x\r\nend")
        model { loadSession(treeUri("s.xml")) }
        until("loading") { names == listOf("a.txt") && model { !opening } }
        model { assertEquals(TextRange(2, 5), documents.current.value.selection) }
    }

    @Test fun recycledFileStaysInTheBackups() {
        launch()
        open("a.txt")
        menu("File", "Move to Recycle Bin")
        expect("where you can open it again")
        answer("No")
        assertEquals(listOf("a.txt"), names)
        disk.readOnly += treeUri("a.txt")
        menu("File", "Move to Recycle Bin")
        answer("Yes")
        expect("does not allow deleting")
        answer("OK")
        disk.readOnly.clear()
        menu("File", "Move to Recycle Bin")
        answer("Yes")
        until("deleting") { names == listOf("new 1") }
        assertFalse(disk.files.containsKey(treeUri("a.txt")))
        assertTrue(model { documents.recent.isEmpty() })
        val backup = kotlinx.coroutines.runBlocking { model { this }.backups() }.first()
        model { restore(backup) }
        until("restoring") { text == "alpha\nsecond" }
    }

    @Test fun monitoringFollowsTheFile() {
        launch()
        open("a.txt")
        type("x")
        menu("View", "Monitoring (tail -f)")
        expect("The document has unsaved changes")
        answer("OK")
        model { documents.current.undo() }
        menu("View", "Monitoring (tail -f)")
        val long = "alpha\nsecond\n" + "line\n".repeat(200)
        disk.put("a.txt", long)
        until("following") { text == long }
        assertEquals(TextRange(long.length), model { documents.current.value.selection })
        type("y")
        assertEquals("it is read-only", long, text)
        menu("View", "Monitoring (tail -f)")
        type("z")
        assertEquals(long + "z", text)
    }

    @Test fun otherAppsOpenAndShareTexts() {
        launch()
        fun send(intent: Intent) = scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, intent) }
        send(Intent(Intent.ACTION_VIEW, treeUri("b.py").toUri()))
        until("opening") { names == listOf("b.py") }
        send(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "shared\ntext"))
        until("sharing") { names == listOf("b.py", "new 1") }
        assertEquals("shared\r\ntext", text)
        scenario.recreate()
        rule.waitForIdle()
        assertEquals("a rotation does not repeat it", 2, names.size)
    }

    @Test fun pathInTheTextOpensAndPreferencesFollow() {
        launch()
        addFolder()
        open("a.txt")
        model { documents.current.edit(androidx.compose.ui.text.input.TextFieldValue("see sub/c.txt now", TextRange(8))) }
        menu("Edit", "On Selection", "Open File")
        until("opening") { names == listOf("a.txt", "c.txt") }
        menu("Edit", "On Selection", "Open File")
        expect("doesn't exist")
        answer("OK")
        menu("Edit", "On Selection", "Change Search Engine...")
        rule.onNodeWithText("DuckDuckGo").performScrollTo().performClick()
        answer("Close")
        assertTrue(model { settings.searchFor("x") }.startsWith("https://duckduckgo.com"))
        menu("Search", "Find in Files...")
        rule.onNodeWithContentDescription("Directory:").assertExists()
    }
}

internal fun treeUri(name: String) = "content://com.android.externalstorage.documents/tree/primary%3ADocs/document/" +
    java.net.URLEncoder.encode("primary:Docs/$name", "UTF-8").replace("+", "%20")
