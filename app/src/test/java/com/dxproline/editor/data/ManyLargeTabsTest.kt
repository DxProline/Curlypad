package com.dxproline.editor.data

import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.DocumentState
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.model.SessionState
import com.dxproline.editor.data.repository.FileRepository
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.data.storage.SessionStore
import com.dxproline.editor.editor.DocumentManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
/** More text than the memory takes must neither stop the start of the app nor get lost. */
class ManyLargeTabsTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = File(folder.root, "session")

    private fun tab(name: String, text: String, original: String = "", uri: String? = null): DocumentState =
        Document(name, "Text", original, uri?.let { FileMetadata(it, name, canWrite = true) }, id = name).state().copy(text = text)
    private fun state(current: String, vararg tabs: DocumentState) = SessionState(tabs.toList(), current, emptyList())
    private fun names(state: SessionState?) = state!!.tabs.map { it.name }

    @Test fun tabsWithoutRoomComeBackLater() {
        val a = tab("a", "a".repeat(100), uri = "a", original = "a".repeat(100))
        val b = tab("b", "b".repeat(100), original = "old b", uri = "b").copy(selectionStart = 7, selectionEnd = 7, changes = setOf(0))
        val c = tab("c", "c".repeat(100))
        val d = tab("d", "d")
        SessionStore(dir).save(state("d", a, b, c, d).copy(pinned = listOf("c"), colors = mapOf("c" to 3)), 1)
        // The current tab and unsaved work come first, the order of the tabs stays.
        val store = SessionStore(dir, 250)
        val first = store.load()!!
        assertEquals(listOf("b", "c", "d"), names(first))
        assertEquals(listOf("a"), first.waiting)
        val small = SessionStore(dir, 50)
        val less = small.load()!!
        assertEquals(listOf("d"), names(less))
        assertEquals(listOf("a", "b", "c"), less.waiting)
        // Later saves, also from later starts, leave them alone.
        for (n in 1L..3L) small.save(state("d", tab("d", "d$n")), n)
        val again = SessionStore(dir, 50)
        assertEquals(listOf("a", "b", "c"), again.load()!!.waiting)
        for (n in 1L..3L) again.save(state("d", tab("d", "e$n")), n)
        val all = SessionStore(dir).load()!!
        assertEquals(emptyList<String>(), all.waiting)
        assertEquals(setOf(a, b, c, tab("d", "e3")), all.tabs.toSet())
        assertEquals(listOf("c"), all.pinned)
        assertEquals(mapOf("c" to 3), all.colors)
    }

    @Test fun aTabThatIsTooLargeAloneStillOpens() {
        SessionStore(dir).save(state("a", tab("a", "a".repeat(100))), 1)
        assertEquals(listOf("a"), names(SessionStore(dir, 1).load()))
    }

    @Test fun theSameFileOpenedAgainIsNotDoubled() {
        val a = tab("a", "a".repeat(100), "a".repeat(100), "a")
        SessionStore(dir).save(state("d", a, tab("d", "d")), 1)
        val store = SessionStore(dir, 50)
        assertEquals(listOf("a"), store.load()!!.waiting)
        store.save(state("d", tab("d", "d"), a.copy(id = "other")), 1)
        assertEquals(listOf("d", "other"), SessionStore(dir).load()!!.tabs.map { it.id })
    }

    @Test fun aDamagedTabDoesNotTakeTheWaitingOnesAway() {
        SessionStore(dir).save(state("d", tab("a", "a".repeat(100)), tab("bad", "damaged"), tab("d", "d")), 1)
        dir.listFiles()!!.single { it.readBytes().toString(Charsets.UTF_16BE) == "damaged" }.writeBytes(byteArrayOf(0))
        val store = SessionStore(dir, 50)
        val found = store.load()!!
        assertEquals(listOf("bad"), found.damaged)
        assertEquals(listOf("a"), found.waiting)
        assertEquals(emptyList<String>(), store.rescue())
        store.setAside()
        store.save(found, 1)
        assertEquals("a".repeat(100), SessionStore(dir).load()!!.tabs.single { it.name == "a" }.text)
    }

    /** The clock of the files is coarse, so texts written at once have the same time. */
    @Test fun rescuedTextsKeepTheirOrder() {
        val names = List(12) { "text $it" }
        SessionStore(dir).save(state("0", *names.map { tab(it, it) }.toTypedArray()), 1)
        dir.listFiles()!!.forEach { it.setLastModified(1_800_000_000_000) }
        assertEquals(names, SessionStore(dir).rescue())
    }

    @Test fun aDamagedListRestoresOnlyWhatFits() {
        SessionStore(dir).save(state("a", *Array(5) { tab("$it", "$it".repeat(100)) }), 1)
        File(dir, "session").writeBytes(byteArrayOf(0, 0, 0, 6, 0, 0, 0, 0, 0, 0, 0x7F, -1, -1, -1))
        val store = SessionStore(dir, 250)
        assertThrows(Exception::class.java) { store.load() }
        assertEquals(2, store.rescue().size)
        store.setAside()
        assertEquals(5, folder.root.walk().count { it.length() == 200L })
    }

    /** More than the whole memory of this process, 30 MB for each tab. */
    @Test(timeout = 300_000) fun moreTextThanMemory() {
        val memory = Runtime.getRuntime().maxMemory()
        val count = (memory / 30_000_000).toInt() + 3
        if (count > 60) return
        fun text(n: Int) = "č$n".padEnd(15_000_000, 'ž')
        for (n in 0 until count) SessionStore(dir, 2).run {
            assertEquals(n, load()?.waiting.orEmpty().size)
            save(state("small", tab("small", "x"), tab("$n", text(n))), 1)
        }
        for (room in listOf(null, Long.MAX_VALUE)) {
            val store = if (room == null) SessionStore(dir) else SessionStore(dir, room)
            val found = store.load()!!
            assertEquals(emptyList<String>(), found.damaged)
            assertTrue("${found.tabs.size}", found.tabs.size > 2 && found.waiting.isNotEmpty())
            assertEquals((0 until count).map { "$it" }.toSet() + "small", names(found).toSet() + found.waiting)
            if (room == null) {
                assertEquals("x", found.tabs.first { it.name == "small" }.text)
                // There is still room for work and the next save loses nothing.
                store.save(found.copy(tabs = found.tabs.map { if (it.name == "small") it.copy(text = "y") else it }), 1)
            }
        }
        val found = SessionStore(dir, 2).load()!!
        assertEquals("y", found.tabs.single().text)
        assertEquals(count, found.waiting.size)
    }

    @Test fun anotherLargeFileIsRefused() = runBlocking {
        val files = mapOf("a" to "a".repeat(1_500_000), "b" to "b".repeat(1_500_000), "c" to "short")
        val storage = object : FileStorage {
            override fun metadata(uri: String) = FileMetadata(uri, uri, canWrite = true)
            override fun retainAccess(file: FileMetadata) {}
            override fun canStillWrite(uri: String) = true
            override fun openRead(uri: String) = (files[uri] ?: throw FileNotFoundException()).byteInputStream()
            override fun write(uri: String, bytes: ByteArray) = error("nothing is written")
        }
        val tabs = DocumentManager().apply { room = 2_000_000 }
        val repository = FileRepository(storage)
        assertNull(tabs.open("a", repository))
        assertTrue("Close" in tabs.open("b", repository)!!)
        assertNull(tabs.open("c", repository))
        assertEquals(listOf("a", "c"), tabs.tabs.map { it.name })
    }
}
