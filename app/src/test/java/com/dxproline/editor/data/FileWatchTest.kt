package com.dxproline.editor.data

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.model.RecentFile
import com.dxproline.editor.data.repository.DiskState
import com.dxproline.editor.data.repository.FileOperationResult
import com.dxproline.editor.data.repository.FileRepository
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.data.storage.RecentStore
import com.dxproline.editor.data.storage.SaveJournal
import com.dxproline.editor.editor.DocumentManager
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Files that change, disappear or break while they are open. */
class FileWatchTest {
    private val folder: File = Files.createTempDirectory("dx").toFile()
    private val journal = SaveJournal(File(folder, "journal"))

    @After fun clean() {
        folder.deleteRecursively()
    }

    private class Disk : FileStorage {
        val files = HashMap<String, ByteArray>()
        val times = HashMap<String, Long>()
        var clock = 1L
        var reads = 0
        var tellsTime = true
        var tellsSize = true
        var writable = true
        var refuse: Exception? = null
        /** The next write stores this many bytes and then the process "dies". */
        var dieAfter: Int? = null
        /** So many writes store two bytes and fail. */
        var failures = 0
        /** How many reads still return the old content, as a slow cloud provider does. */
        var stale = 0
        private var old = ByteArray(0)
        val retained = ArrayList<String>()

        fun put(uri: String, text: String) {
            files[uri] = text.toByteArray()
            times[uri] = clock++
        }
        fun text(uri: String) = String(files.getValue(uri))
        override fun metadata(uri: String): FileMetadata {
            refuse?.let { throw it }
            val bytes = files[uri] ?: throw FileNotFoundException()
            return FileMetadata(uri, uri.substringAfterLast('/'), bytes.size.toLong().takeIf { tellsSize },
                canWrite = writable, lastModified = times[uri].takeIf { tellsTime })
        }
        override fun openRead(uri: String) = run {
            reads++
            refuse?.let { throw it }
            (if (stale > 0) old.also { stale-- } else files[uri] ?: throw FileNotFoundException()).inputStream()
        }
        override fun write(uri: String, bytes: ByteArray) {
            old = files[uri] ?: ByteArray(0)
            if (failures > 0) {
                failures--
                files[uri] = bytes.copyOf(2)
                throw IOException("disconnected")
            }
            val limit = dieAfter
            files[uri] = if (limit == null) bytes else bytes.copyOf(limit)
            times[uri] = clock++
            if (limit != null) throw ThreadDeath()
        }
        override fun retainAccess(file: FileMetadata) { retained.add(file.uri) }
        override fun canStillWrite(uri: String) = writable
    }

    private val disk = Disk()
    private val repo = FileRepository(disk, journal = journal)
    private val a = "content://t/a.txt"
    private val b = "content://t/b.txt"

    private fun Document.type(text: String) {
        val at = value.selection.start
        edit(TextFieldValue(value.text.replaceRange(at, value.selection.end, text), TextRange(at + text.length)))
    }
    private suspend fun open(vararg uris: String) = DocumentManager().also { tabs ->
        assertNull(tabs.open(uris.toList(), repo))
    }
    private fun opened() = runBlocking { open(a) }
    private fun check(doc: Document) = runBlocking { repo.check(doc.file!!, doc.originalFormat, doc.original, doc.format, doc.value.text) }

    @Test fun tellsHowTheFileDiffers() {
        disk.put(a, "one")
        val doc = opened().current
        val reads = disk.reads
        assertTrue(check(doc) is DiskState.Same)
        assertEquals("an untouched file is not read again", reads, disk.reads)
        // Only the time is new, or a restored tab does not know it.
        disk.put(a, "one")
        assertTrue(check(doc) is DiskState.Same)
        disk.put(a, "two")
        assertTrue(check(doc) is DiskState.Changed)
        doc.edit(TextFieldValue("two"))
        assertTrue(check(doc) is DiskState.HoldsText)
        disk.files[a] = ByteArray(5_000_000)
        disk.times[a] = 99
        assertTrue(check(doc) is DiskState.Changed)
        disk.files.remove(a)
        assertEquals(DiskState.Missing, check(doc))
        disk.refuse = SecurityException()
        assertEquals(DiskState.Missing, check(doc))
        disk.refuse = IOException("offline")
        assertEquals(DiskState.Unknown, check(doc))
    }

    @Test fun providersWithoutDetailsAreNotReadEachTime() {
        disk.tellsTime = false
        disk.put(a, "1".repeat(70_000))
        val doc = opened().current
        val reads = disk.reads
        disk.put(a, "2".repeat(70_000))
        assertTrue("same size and no time, saving will notice", check(doc) is DiskState.Same)
        assertEquals(reads, disk.reads)
        disk.put(a, "longer")
        assertTrue(check(doc) is DiskState.Changed)
        disk.tellsSize = false
        assertEquals(DiskState.Unknown, check(doc))
        doc.type("mine")
        assertEquals(FileOperationResult.ChangedElsewhere, runBlocking { repo.save(a, doc.value.text, FileEncoding.UTF8, doc.original) })
        disk.files.remove(a)
        assertEquals(DiskState.Missing, check(doc))
    }

    @Test fun reloadCanBeUndoneAndKeepsTheLine() {
        disk.put(a, "a\r\nbb\r\nc")
        val doc = opened().current
        doc.edit(doc.value.copy(selection = TextRange(5)))
        doc.type("X")
        disk.put(a, "\uFEFFfirst\r\nb\r\nc\r\nd")
        doc.setDisk(differs = true)
        val result = runBlocking { repo.open(a) } as FileOperationResult.Opened
        doc.reload(result.content, result.file)
        assertEquals("first\r\nb\r\nc\r\nd", doc.value.text)
        assertTrue(doc.format.hasBom)
        assertFalse(doc.modified)
        assertEquals("end of the second line, not inside CR LF", 8, doc.value.selection.end)
        assertEquals(emptySet<Int>(), doc.changes + doc.savedChanges)
        doc.undo()
        assertEquals("a\r\nbbX\r\nc", doc.value.text)
        assertTrue(doc.modified)
        assertTrue(doc.changes.isNotEmpty())
        doc.redo()
        assertFalse(doc.modified)
        // A shorter file leaves the caret at its end.
        doc.edit(doc.value.copy(selection = TextRange(doc.value.text.length)))
        disk.put(a, "")
        val empty = runBlocking { repo.open(a) } as FileOperationResult.Opened
        doc.reload(empty.content, empty.file)
        assertEquals(TextRange(0), doc.value.selection)
    }

    @Test fun keptTextOfAChangedFileCountsAsUnsaved() {
        disk.put(a, "one")
        val doc = opened().current
        doc.setDisk(differs = true)
        assertTrue(doc.modified)
        assertFalse(doc.canUndo)
        val snapshot = doc.snapshot()
        val saved = runBlocking { repo.save(a, snapshot.text, FileEncoding.UTF8, doc.original) } as FileOperationResult.Saved
        doc.markSaved(snapshot, saved.file)
        assertFalse(doc.modified)
    }

    /** Runs a save that is cut off after [bytes] bytes, as if the phone was switched off. */
    private fun dieWhileSaving(text: String, expected: String, bytes: Int) {
        disk.dieAfter = bytes
        assertThrows(ThreadDeath::class.java) { runBlocking { repo.save(a, text, FileEncoding.UTF8, expected) } }
        disk.dieAfter = null
    }

    @Test fun interruptedSaveIsRepairedOnTheNextStart() = runBlocking {
        for (cut in listOf(0, 4)) {
            disk.put(a, "old content")
            dieWhileSaving("new content of the file", "old content", cut)
            assertTrue(repo.recover().single().message.contains("\"a.txt\" was interrupted. Its previous content was put back"))
            assertEquals("old content", disk.text(a))
            assertEquals("only once", 0, repo.recover().size)
        }
        // Everything was written, only the end of the process came before the check.
        disk.put(a, "old content")
        dieWhileSaving("new", "old content", 3)
        assertEquals(0, repo.recover().size)
        assertEquals("new", disk.text(a))
        // Somebody else has written the file since.
        dieWhileSaving("newer text", "new", 2)
        disk.put(a, "foreign")
        assertTrue("Backup" in repo.recover().single().message)
        assertEquals("foreign", disk.text(a))
        // The file is gone.
        dieWhileSaving("newer text", "foreign", 2)
        disk.files.remove(a)
        repeat(2) { assertEquals("it stays until the new tab is stored", "foreign", repo.recover().single().previous!!.decodeToString()) }
        repo.settled(repo.recover().single(), safe = true)
        assertEquals(0, repo.recover().size)
    }

    @Test fun contentThatCouldNotBePutBackSurvivesFurtherSaves() = runBlocking {
        disk.put("content://t/a", "original")
        disk.put("content://t/b", "other")
        // Neither the new text nor the previous content could be written.
        disk.failures = 2
        assertTrue((save("content://t/a", "changed", "original") as FileOperationResult.Failure).message.contains("may be incomplete"))
        assertEquals("or", disk.text("content://t/a"))
        // Saving another file works and does not throw away the only copy.
        assertTrue(save("content://t/b", "better", "other") is FileOperationResult.Saved)
        assertEquals("original", String(journal.pending("content://t/a")!!.before))
        repo.recover()
        assertEquals("original", disk.text("content://t/a"))

        disk.failures = 2
        save("content://t/a", "changed", "original")
        disk.failures = 3
        assertTrue(save("content://t/a", "changed again", "original") is FileOperationResult.Failure)
        assertEquals("original", String(journal.pending("content://t/a")!!.before))
        // The own damage is no foreign change, so the next save needs no question.
        disk.failures = 1
        assertTrue(save("content://t/a", "changed at last", "original") is FileOperationResult.Saved)
        assertEquals("changed at last", disk.text("content://t/a"))
        assertEquals(0, journal.entries().size)
    }

    @Test fun unreachableStorageKeepsTheJournal() = runBlocking {
        journal.begin(SaveJournal.Entry("content://t/a", "a", "original".toByteArray(), "changed".toByteArray()))
        disk.put("content://t/a", "cha")
        disk.refuse = IOException("offline")
        assertTrue(repo.recover().single().message.contains("cannot be opened now"))
        disk.refuse = null
        assertTrue(repo.recover().single().message.contains("was put back"))
        assertEquals("original", disk.text("content://t/a"))
    }

    @Test fun changeOfTheSameLengthIsNoticedWithoutATime() = runBlocking {
        disk.tellsTime = false
        disk.put("content://t/a", "one")
        val file = disk.metadata("content://t/a")
        assertTrue(repo.check(file, FileEncoding.UTF8, "one", FileEncoding.UTF8, "one") is DiskState.Same)
        disk.put("content://t/a", "two")
        assertTrue(repo.check(file, FileEncoding.UTF8, "one", FileEncoding.UTF8, "one") is DiskState.Changed)
    }

    private suspend fun save(uri: String, text: String, expected: String) = repo.save(uri, text, FileEncoding.UTF8, expected)

    @Test fun damagedJournalAndFullStorageAreSafe() = runBlocking {
        File(folder, "journal").writeBytes(byteArrayOf(0, 5, 1))
        assertEquals(0, repo.recover().size)
        disk.put(a, "old")
        // A folder in the way makes writing the journal fail, as a full storage does.
        File(folder, "journal-" + java.util.UUID.nameUUIDFromBytes(a.toByteArray()) + ".new").mkdir()
        val result = repo.save(a, "new", FileEncoding.UTF8, "old") as FileOperationResult.Failure
        assertTrue(result.message.contains("not enough free space"))
        assertEquals("old", disk.text(a))
        // A new file has nothing to lose, so there is still a way to save the text.
        disk.put(b, "")
        assertTrue(repo.save(b, "new", FileEncoding.UTF8, null) is FileOperationResult.Saved)
    }

    @Test fun slowCloudAndOversizedTargets() = runBlocking {
        disk.put(a, "old")
        // The first look after writing still shows the previous content.
        val slow = object : FileStorage by disk {
            override fun write(uri: String, bytes: ByteArray) {
                disk.write(uri, bytes)
                disk.stale = 2
            }
        }
        assertTrue(FileRepository(slow).save(a, "new", FileEncoding.UTF8, "old") is FileOperationResult.Saved)
        assertEquals("new", disk.text(a))
        disk.files[a] = ByteArray(49 * 1024 * 1024)
        assertEquals(FileOperationResult.ChangedElsewhere, repo.save(a, "x", FileEncoding.UTF8, "new"))
        assertTrue((repo.save(a, "x", FileEncoding.UTF8, null) as FileOperationResult.Failure).message.contains("too large"))
        assertEquals(49 * 1024 * 1024, disk.files.getValue(a).size)
    }

    @Test fun copyLeavesTheTabAlone() = runBlocking {
        disk.put(a, "one")
        disk.put(b, "")
        val doc = open(a).current
        doc.type("X")
        disk.retained.clear()
        assertTrue(repo.save(b, doc.value.text, doc.format, null, retain = false) is FileOperationResult.Saved)
        assertEquals("Xone", disk.text(b))
        assertEquals("one", disk.text(a))
        assertTrue(doc.modified)
        assertEquals(a, doc.file?.uri)
        assertEquals(emptyList<String>(), disk.retained)
    }

    @Test fun severalFilesOpenAndFailuresAreListed() = runBlocking {
        disk.put(a, "one")
        disk.put(b, "PK\u0003\u0004\u0000\u0000\u0000")
        disk.put("content://t/c.py", "c")
        val tabs = DocumentManager()
        val message = tabs.open(listOf(a, b, "content://t/primary%3AMine%2Ff%C5%AF%C5%88.txt", "content://t/c.py", a), repo)!!
        assertEquals(listOf("a.txt", "c.py"), tabs.tabs.map { it.name })
        assertEquals("c.py was opened before the last repeated address", "c.py", tabs.current.name)
        assertTrue(message, message.contains("b.txt: This looks like a binary file"))
        assertTrue(message, message.contains("f\u016F\u0148.txt: File not found"))
        // A typed text is never replaced by the opened file.
        val typed = DocumentManager()
        typed.current.type("mine")
        assertNull(typed.open(a, repo))
        assertEquals(listOf("new 1", "a.txt"), typed.tabs.map { it.name })
    }

    @Test fun recentFilesFollowTheDesktop() = runBlocking {
        val uris = (1..12).map { "content://t/$it.txt" }
        uris.forEach { disk.put(it, it) }
        val tabs = open(*uris.toTypedArray())
        assertTrue("open files are not listed", tabs.recent.isEmpty())
        tabs.tabs.toList().forEach(tabs::close)
        assertEquals((12 downTo 3).map { "$it.txt" }, tabs.recent.map { it.name })
        assertEquals(listOf("new 1"), tabs.tabs.map { it.name })
        tabs.create()
        tabs.close(tabs.current)
        assertEquals("a new tab without a file leaves no trace", 10, tabs.recent.size)
        assertNull(tabs.open(uris[4], repo))
        assertFalse(tabs.recent.any { it.uri == uris[4] })
        disk.files.remove(uris[5])
        assertNotNull(tabs.open(uris[5], repo))
        assertFalse("a file that is gone leaves the list", tabs.recent.any { it.uri == uris[5] })
        val store = RecentStore(File(folder, "recent"))
        assertEquals(emptyList<RecentFile>(), store.load())
        store.save(tabs.recent.toList())
        assertEquals(tabs.recent.toList(), store.load())
        File(folder, "recent").writeBytes(byteArrayOf(0, 0, 0, 9))
        assertEquals(emptyList<RecentFile>(), store.load())
    }
}
