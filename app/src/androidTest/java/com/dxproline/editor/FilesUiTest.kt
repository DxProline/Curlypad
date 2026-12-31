package com.dxproline.editor

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.model.SessionState
import com.dxproline.editor.data.storage.AndroidFileStorage
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.data.storage.SaveJournal
import com.dxproline.editor.data.storage.SessionStore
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

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
/** The File menu with files in memory, so that they can change, vanish and fail. Run it like [EditorUiTest]. */
class FilesUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    private class Disk : FileStorage {
        val files = ConcurrentHashMap<String, ByteArray>()
        val times = ConcurrentHashMap<String, Long>()
        val readOnly: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val full: MutableSet<String> = ConcurrentHashMap.newKeySet()
        @Volatile var clock = 1L
        fun put(name: String, text: String) {
            files[uri(name)] = text.toByteArray()
            times[uri(name)] = clock++
        }
        fun text(name: String) = String(files.getValue(uri(name)))
        override fun metadata(uri: String): FileMetadata {
            val bytes = files[uri] ?: throw FileNotFoundException()
            return FileMetadata(uri, uri.substringAfterLast('/'), bytes.size.toLong(), canWrite = uri !in readOnly, lastModified = times[uri])
        }
        /** Holds back a read that has already taken the content. */
        @Volatile var slow: CountDownLatch? = null
        override fun openRead(uri: String) = (files[uri] ?: throw FileNotFoundException()).inputStream().also {
            slow?.await(60, TimeUnit.SECONDS)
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
        app.filesDir.listFiles()?.filter { it.name in listOf("session", "recent-files", "backups") || it.name.startsWith("interrupted-save") }?.forEach { it.deleteRecursively() }
        EditorViewModel.openStorage = { disk }
        disk.put("a.txt", "alpha\nsecond")
        disk.put("b.py", "beta")
        disk.put("c.txt", "gamma")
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
        model { open(names.map(::uri)) }
        until("opening") { model { !opening } }
    }
    private val names get() = model { documents.tabs.map { it.name } }
    private val text get() = model { documents.current.value.text }
    private fun modified(name: String) = model { documents.tabs.first { it.name == name }.modified }
    private val editor get() = rule.onAllNodes(hasSetTextAction()).onLast()
    private fun type(value: String) {
        value.forEach { editor.performTextInput(it.toString()) }
        rule.waitForIdle()
    }
    private fun show(name: String) = model { documents.current = documents.tabs.first { it.name == name } }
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
    private fun leaveAndReturn() {
        scenario.moveToState(Lifecycle.State.STARTED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
    }

    @Test fun opensSeveralFilesInPlaceOfTheEmptyTab() {
        launch()
        open("a.txt", "b.py", "missing.txt")
        assertEquals(listOf("a.txt", "b.py"), names)
        expect("missing.txt: File not found")
        answer("OK")
        assertEquals("beta", text)
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test fun encodingsAreReadConvertedAndSaved() {
        disk.files[uri("old.txt")] = "\u0161h\u0159\u00edne\r\n".toByteArray(charset("windows-1250"))
        disk.files[uri("wide.txt")] = bytes(0xFF, 0xFE, 0x1B, 0x01, 0x0D, 0x00, 0x0A, 0x00)
        launch()
        open("old.txt", "wide.txt")
        assertEquals("ě\r\n", text)
        rule.onNodeWithText("UTF-16 LE BOM").assertExists()
        menu("Encoding", "Convert to UTF-8")
        assertTrue(modified("wide.txt"))
        menu("File", "Save")
        until("saving") { !modified("wide.txt") }
        assertEquals("ě\r\n", disk.text("wide.txt"))
        show("old.txt")
        assertEquals("šhříne\r\n", text)
        rule.onNodeWithText("ANSI").assertExists()
        // The same bytes with another meaning, and back.
        menu("Encoding", "Character sets", "Cyrillic", "Windows-1251")
        until("reading") { model { !opening } }
        assertEquals("љhшнne\r\n", text)
        assertFalse(modified("old.txt"))
        menu("Encoding", "UTF-8")
        expect("not valid UTF-8")
        answer("OK")
        assertEquals("љhшнne\r\n", text)
        menu("Encoding", "ANSI")
        until("reading") { model { !opening } }
        assertEquals("šhříne\r\n", text)
        type("日")
        menu("File", "Save")
        expect("日 (1×)")
        answer("OK")
        assertTrue(modified("old.txt"))
        menu("Encoding", "Convert to UTF-16 BE BOM")
        scenario.recreate()
        rule.waitForIdle()
        menu("File", "Save")
        until("saving") { !modified("old.txt") }
        assertEquals("日šhříne\r\n", String(disk.files.getValue(uri("old.txt")), Charsets.UTF_16))
        leaveAndReturn()
        assertFalse(model { external != null })
    }

    /** Every character set of the menu exists in Android and does not lose anything. */
    @Test fun characterSetsOfTheMenuExist() {
        launch()
        val missing = com.dxproline.editor.data.model.FileEncoding.entries.filter { it.charset == null }.map { it.label }
        assertEquals(emptyList<String>(), missing)
        val codec = com.dxproline.editor.data.storage.TextFileCodec
        for (format in com.dxproline.editor.data.model.FileEncoding.entries) for (byte in 32..255) {
            if (format.isUnicode) break
            val one = bytes(0x61, byte)
            val read = try { codec.decode(one, exact = format).text } catch (_: IOException) { continue }
            assertArrayEquals("$format $byte", one, codec.encode(read, format))
        }
    }

    @Test fun macintoshLinesAreShownAndConverted() {
        disk.put("mac.txt", "one\rtwo\rthree")
        launch()
        open("mac.txt")
        rule.onNodeWithText("lines: 3", substring = true).assertExists()
        rule.onNodeWithText("Macintosh (CR)").assertExists()
        type("\n")
        assertEquals("\rone\rtwo\rthree", text)
        menu("Edit", "EOL Conversion", "Windows (CR LF)")
        assertEquals("\r\none\r\ntwo\r\nthree", text)
        menu("Edit", "Undo")
        assertEquals("\rone\rtwo\rthree", text)
    }

    @Test fun backupsOfSavedAndClosedTextsReturn() {
        launch()
        open("a.txt", "b.py")
        show("a.txt")
        type("X")
        menu("File", "Save")
        until("saving") { !modified("a.txt") }
        type("Y")
        menu("File", "Close")
        answer("No")
        until("closing") { "a.txt" !in names }
        menu("Settings", "Preferences...")
        rule.onNodeWithText("Backup").performScrollTo()
        answer("Backup")
        answer("Show backups...")
        expect("before saving")
        rule.onAllNodesWithText("a.txt").assertCountEquals(2)
        rule.onNodeWithText("closed without saving", substring = true).performClick()
        until("restoring") { "a - Backup.txt" in names }
        assertEquals("XYalpha\nsecond", text)
        assertTrue(modified("a - Backup.txt"))
        menu("Settings", "Preferences...")
        rule.onNodeWithText("Backup").performScrollTo()
        answer("Backup")
        answer("None")
        answer("Show backups...")
        expect("before saving")
        rule.onNodeWithText("before saving", substring = true).performClick()
        until("restoring") { "a - Backup 2.txt" in names }
        assertEquals("alpha\nsecond", text)
        // Nothing more is kept now.
        show("b.py")
        type("Z")
        menu("File", "Save")
        until("saving") { !modified("b.py") }
        menu("Settings", "Preferences...")
        rule.onNodeWithText("Backup").performScrollTo()
        answer("Backup")
        answer("Verbose backup")
        answer("Show backups...")
        expect("before saving")
        assertFalse(rule.onAllNodes(hasText("b.py") and hasClickAction()).fetchSemanticsNodes().size > 1)
        answer("Delete all")
        answer("Yes")
        menu("Settings", "Preferences...")
        rule.onNodeWithText("Backup").performScrollTo()
        answer("Backup")
        answer("Show backups...")
        expect("There are no backups yet.")
        answer("Close")
    }

    @Test fun saveAllAsksAndWritesEveryFile() {
        launch()
        open("a.txt", "b.py", "c.txt")
        for (name in listOf("a.txt", "b.py")) { show(name); type("X") }
        menu("File", "Save All")
        expect("Are you sure you want to save all modified documents?")
        answer("No")
        assertEquals("beta", disk.text("b.py"))
        menu("File", "Save All")
        scenario.recreate()
        rule.waitForIdle()
        answer("Yes")
        until("saving") { !modified("a.txt") && !modified("b.py") }
        assertEquals("Xalpha\nsecond", disk.text("a.txt"))
        assertEquals("Xbeta", disk.text("b.py"))
        // A single modified document needs no question. The toolbar does the same as the menu.
        show("c.txt")
        type("Y")
        rule.onAllNodesWithContentDescription("Save All")[0].performScrollTo().performClick()
        until("saving") { !modified("c.txt") }
        assertEquals("Ygamma", disk.text("c.txt"))
    }

    @Test fun saveAllGoesOnAfterAForeignChangeAndAFullDisk() {
        launch()
        open("a.txt", "b.py", "c.txt")
        for (name in listOf("a.txt", "b.py", "c.txt")) { show(name); type("X") }
        disk.put("a.txt", "foreign")
        disk.full.add(uri("b.py"))
        menu("File", "Save All")
        answer("Yes")
        expect("was changed by another app")
        answer("Cancel")
        expect("Its previous content was put back")
        answer("OK")
        until("saving") { !modified("c.txt") }
        assertEquals("foreign", disk.text("a.txt"))
        assertEquals("beta", disk.text("b.py"))
        assertTrue(modified("a.txt") && modified("b.py"))
        assertEquals("Xgamma", disk.text("c.txt"))
    }

    @Test fun copyKeepsTheTabAndItsChanges() {
        launch()
        open("a.txt", "b.py")
        show("a.txt")
        type("X")
        disk.put("copy.txt", "")
        model { saveCopy(documents.current.id, uri("copy.txt")) }
        until("copying") { model { saving == null } }
        assertEquals("Xalpha\nsecond", disk.text("copy.txt"))
        assertEquals("alpha\nsecond", disk.text("a.txt"))
        assertEquals("a.txt", model { documents.current.name })
        assertTrue(modified("a.txt"))
        model { saveCopy(documents.current.id, uri("b.py")) }
        expect("This file is open in the editor")
        assertEquals("beta", disk.text("b.py"))
    }

    @Test fun reloadAsksOnlyAboutUnsavedChanges() {
        launch()
        menu("File")
        rule.onNode(hasText("Reload from Disk")).assertIsNotEnabled()
        rule.onNode(hasText("Reload from Disk")).performScrollTo()
        androidx.test.espresso.Espresso.pressBack()
        open("a.txt")
        disk.put("a.txt", "newer")
        menu("File", "Reload from Disk")
        until("reloading") { text == "newer" }
        type("mine ")
        menu("File", "Reload from Disk")
        expect("lose the changes made in")
        answer("No")
        assertEquals("mine newer", text)
        menu("File", "Reload from Disk")
        answer("Yes")
        until("reloading") { text == "newer" }
        model { documents.current.undo() }
        assertEquals("mine newer", text)
    }

    @Test fun textTypedDuringASlowReloadIsKept() {
        launch()
        open("a.txt")
        val latch = CountDownLatch(1)
        disk.slow = latch
        model { reload(documents.current) }
        type("typed ")
        val typed = text
        assertTrue(typed.contains("typed "))
        // A save now would be overwritten in the editor by the old content.
        model { save(documents.current, false) }
        answer("OK")
        assertEquals("alpha\nsecond", disk.text("a.txt"))
        disk.slow = null
        latch.countDown()
        until("reading") { model { !opening } }
        expect("was edited while it was being read")
        answer("OK")
        assertEquals(typed, text)
        assertTrue(modified("a.txt"))
        model { save(documents.current, false) }
        until("saving") { !modified("a.txt") }
        assertEquals(typed, disk.text("a.txt"))
    }

    @Test fun saveAllGoesOnAfterARotationWithTheFirstQuestion() {
        launch()
        open("a.txt", "b.py", "c.txt")
        for (name in listOf("a.txt", "b.py", "c.txt")) { show(name); type("!") }
        disk.put("a.txt", "foreign")
        menu("File", "Save All")
        answer("Yes")
        until("question") { model { conflict != null } }
        scenario.recreate()
        rule.waitForIdle()
        answer("Overwrite")
        until("saving") { names.none(::modified) }
        assertTrue(disk.text("a.txt").contains("!") && disk.text("b.py").contains("!") && disk.text("c.txt").contains("!"))
    }

    @Test fun changeByAnotherAppIsNoticedOnReturn() {
        launch()
        open("a.txt", "b.py")
        leaveAndReturn()
        assertFalse(sees("modified by another app"))
        disk.put("a.txt", "foreign")
        disk.put("b.py", "strange")
        leaveAndReturn()
        expect("modified by another app")
        assertEquals("the tab in question is shown", "a.txt", model { documents.current.name })
        answer("Yes")
        until("reloading") { model { documents.tabs[0].value.text } == "foreign" }
        // The second question follows. The kept text counts as unsaved and is never written without asking.
        expect("\"b.py\"")
        answer("No")
        assertEquals("beta", text)
        assertTrue(modified("b.py"))
        leaveAndReturn()
        Thread.sleep(500)
        assertFalse("asked only once", sees("modified by another app"))
        menu("File", "Save")
        expect("was changed by another app")
        assertEquals("strange", disk.text("b.py"))
        answer("Overwrite")
        until("saving") { !modified("b.py") }
        assertEquals("beta", disk.text("b.py"))
    }

    @Test fun questionSurvivesRotationAndWarnsAboutOwnChanges() {
        launch()
        open("a.txt")
        type("mine ")
        disk.put("a.txt", "foreign")
        leaveAndReturn()
        expect("lose the changes made in")
        scenario.recreate()
        rule.waitForIdle()
        answer("No")
        assertEquals("mine alpha\nsecond", text)
        // When the other app writes the same text, there is nothing to ask about.
        disk.put("a.txt", "mine alpha\nsecond")
        leaveAndReturn()
        until("noticing") { !modified("a.txt") }
    }

    @Test fun deletedAndReadOnlyFiles() {
        launch()
        open("a.txt", "b.py", "c.txt")
        disk.files.remove(uri("a.txt"))
        disk.files.remove(uri("b.py"))
        disk.readOnly.add(uri("c.txt"))
        leaveAndReturn()
        expect("The file \"a.txt\" doesn't exist anymore")
        answer("Yes")
        assertTrue(modified("a.txt"))
        expect("The file \"b.py\" doesn't exist anymore")
        answer("No")
        assertEquals(listOf("a.txt", "c.txt"), names)
        show("c.txt")
        until("read only") { sees("(read only)") }
        show("a.txt")
        Thread.sleep(300)
        assertFalse("asked only once", sees("doesn't exist anymore"))
        assertEquals("alpha\nsecond", text)
    }

    @Test fun recentFilesReturnFromTheMenu() {
        launch()
        open("a.txt", "b.py", "c.txt")
        menu("File", "Close All")
        assertEquals(listOf("new 1"), names)
        // The list outlives the end of the app.
        until("storing") { File(app.filesDir, "recent-files").length() > 60 }
        scenario.close()
        launch()
        // Close All goes from right to left, so the first tab was closed last.
        menu("File", "1: a.txt")
        until("opening") { names == listOf("a.txt") }
        menu("File", "Restore Recent Closed File")
        until("opening") { names == listOf("a.txt", "b.py") }
        menu("File", "Open All Recent Files")
        until("opening") { names == listOf("a.txt", "b.py", "c.txt") }
        menu("File", "Close All")
        menu("File", "Empty Recent Files List")
        menu("File")
        assertFalse(sees("Restore Recent"))
        rule.onNode(hasText("Exit")).assertExists()
    }

    @Test fun interruptedSaveIsRepairedAtStart() {
        SaveJournal(File(app.filesDir, "interrupted-save"))
            .begin(SaveJournal.Entry(uri("a.txt"), "a.txt", "alpha\nsecond".toByteArray(), "alpha and more".toByteArray()))
        disk.put("a.txt", "alpha an")
        launch()
        expect("Saving \"a.txt\" was interrupted. Its previous content was put back.")
        assertEquals("alpha\nsecond", disk.text("a.txt"))
        answer("OK")
        assertEquals(0, SaveJournal(File(app.filesDir, "interrupted-save")).entries().size)
    }

    /** Unsaved texts larger than the memory together, 30 MB each. The app has to start, work and keep them all. */
    @Test fun moreTextThanMemoryStillStarts() {
        val dir = File(app.filesDir, "session")
        val count = (Runtime.getRuntime().maxMemory() / 30_000_000).toInt() + 2
        fun tab(name: String, text: String) = Document(name, "Text", id = name).state().copy(text = text)
        for (n in 1..count) SessionStore(dir, 2).run {
            load()
            save(SessionState(listOf(tab("small", "x"), tab("t$n", "č$n ".padEnd(15_000_000, 'ž'))), "small", emptyList()), 1)
        }
        launch()
        expect("There is not enough memory for all open tabs.")
        answer("OK")
        assertEquals("small", model { documents.current.name })
        val open = names
        assertTrue("$open", open.size > 2)
        type("yz")
        show(open.last())
        type("!")
        scenario.close()
        val store = SessionStore(dir, 2)
        val found = store.load()!!
        assertEquals(open.last(), found.tabs.single().name)
        assertEquals(15_000_001, found.tabs.single().text.length)
        assertEquals((1..count).map { "t$it" }.toSet() + "small", (found.waiting + open.last()).toSet())
        dir.deleteRecursively()
        launch()
    }

    @Test fun contentOfAMissingFileIsOpenedAndThenForgotten() {
        val journal = SaveJournal(File(app.filesDir, "interrupted-save"))
        journal.begin(SaveJournal.Entry(uri("gone.txt"), "gone.txt", "old text".toByteArray(), "new text".toByteArray()))
        launch()
        expect("Its previous content was opened in a new tab.")
        answer("OK")
        assertEquals("old text", text)
        until("storing") { journal.entries().isEmpty() }
    }

    @Test fun renamingAFileKeepsUnsavedText() {
        launch()
        open("a.txt", "b.py")
        show("a.txt")
        type("!")
        fun rename(name: String) {
            menu("File", "Rename...")
            rule.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(name)
            rule.onNodeWithText("OK").performClick()
            until("renaming") { model { saving == null } }
        }
        rename("z.json")
        assertEquals(listOf("z.json", "b.py"), names)
        assertTrue(modified("z.json"))
        assertEquals("alpha\nsecond", disk.text("z.json"))
        menu("File", "Save")
        until("saving") { !modified("z.json") }
        assertEquals(text, disk.text("z.json"))
        assertFalse(disk.files.containsKey(uri("a.txt")))
        disk.readOnly.add(uri("z.json"))
        rename("y.json")
        rule.onNodeWithText("does not support renaming", substring = true).assertExists()
    }

    @Test fun deleteAndBeginEndSelect() {
        launch()
        open("a.txt")
        menu("Edit", "Begin/End Select")
        editor.performTextInputSelection(TextRange(6))
        menu("Edit", "Begin/End Select")
        assertEquals(TextRange(0, 6), model { documents.current.value.selection })
        menu("Edit", "Delete")
        assertEquals("second", text)
        menu("Edit", "Delete")
        assertEquals("econd", text)
    }

    private companion object { fun uri(name: String) = "content://memory/$name" }
}
