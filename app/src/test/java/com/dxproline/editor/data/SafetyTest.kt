package com.dxproline.editor.data

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.*
import com.dxproline.editor.data.repository.*
import com.dxproline.editor.data.storage.*
import com.dxproline.editor.search.*
import java.io.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
/** Rare situations in which a text could be lost. Found by a review of 0.8.1. */
class SafetyTest {
    @get:Rule val folder = TemporaryFolder()

    private class Disk(var raw: ByteArray = "old".toByteArray()) : FileStorage {
        /** The number of the read after which another app writes. */
        var foreignAfterRead = 0
        var foreignAfterWrite = false
        var denied = false
        val now get() = raw.decodeToString()
        override fun metadata(uri: String) = FileMetadata(uri, "x", canWrite = true)
        override fun retainAccess(file: FileMetadata) {}
        override fun canStillWrite(uri: String) = true
        override fun openRead(uri: String): InputStream {
            if (denied) throw SecurityException()
            return raw.inputStream().also { if (foreignAfterRead > 0 && --foreignAfterRead == 0) raw = "foreign".toByteArray() }
        }
        override fun write(uri: String, bytes: ByteArray) {
            raw = if (foreignAfterWrite) "foreign".toByteArray() else bytes
            foreignAfterWrite = false
        }
    }
    private fun journal() = SaveJournal(File(folder.root, "journal")).apply {
        begin(SaveJournal.Entry("x", "x", "old".toByteArray(), "new".toByteArray()))
    }

    @Test fun contentOfAnotherAppIsNeverReplaced() = runBlocking {
        val before = Disk().apply { foreignAfterRead = 1 }
        assertEquals(FileOperationResult.ChangedElsewhere, FileRepository(before).save("x", "new", FileEncoding.UTF8, "old"))
        assertEquals("foreign", before.now)
        val after = Disk().apply { foreignAfterWrite = true }
        val result = FileRepository(after).save("x", "new", FileEncoding.UTF8, "old") as FileOperationResult.Failure
        assertEquals("foreign", after.now)
        assertEquals("old", result.lost!!.decodeToString())
    }

    @Test fun aTextWrittenJustBeforeThePreviousContentIsPutBackStays() = runBlocking {
        for (journal in listOf(null, SaveJournal(File(folder.root, "late")))) {
            val disk = Disk()
            var failing = true
            val weak = object : FileStorage by disk {
                override fun write(uri: String, bytes: ByteArray) {
                    if (!failing) return disk.write(uri, bytes)
                    failing = false
                    disk.raw = "n".toByteArray()
                    // The next read still finds our own unfinished text, then the other app writes.
                    disk.foreignAfterRead = 1
                    throw IOException("ENOSPC")
                }
            }
            val result = FileRepository(weak, journal = journal).save("x", "new", FileEncoding.UTF8, "old") as FileOperationResult.Failure
            assertEquals("foreign", disk.now)
            assertEquals("old", result.lost!!.decodeToString())
        }
    }

    @Test fun aStreamWithoutAnEndIsNotReadWhole() {
        var given = 0L
        val endless = object : InputStream() {
            override fun read() = 'a'.code.also { given++ }
            override fun read(b: ByteArray, off: Int, len: Int) = len.also { b.fill(97, off, off + len); given += len }
        }
        assertNull(readBounded(endless, 100_000))
        assertEquals(100_001, given)
        assertEquals(3, readBounded("abc".byteInputStream(), 3)!!.size)
    }

    @Test fun recoveryHandsOverWhatItCannotPutBack() = runBlocking {
        val journal = journal()
        val lost = Disk(ByteArray(0)).apply { denied = true }
        val repo = FileRepository(lost, journal = journal)
        assertTrue(repo.save("x", "newer", FileEncoding.UTF8, null) is FileOperationResult.Failure && journal.pending("x") != null)
        repo.settled(repo.recover().single(), safe = false)
        assertEquals("not asked again, but the content is still there", 0, repo.recover().size)
        assertTrue(folder.root.listFiles()!!.single().readBytes().decodeToString().contains("old"))
        val cut = Disk("ne".toByteArray())
        assertEquals("ne", FileRepository(cut, journal = journal()).recover().single().cut!!.decodeToString())
        assertEquals("old", cut.now)
    }

    @Test fun eachFileHasItsOwnJournal() = runBlocking {
        // The storage of another file does not answer, which must not take the protection from this one.
        val journal = journal()
        journal.begin(SaveJournal.Entry("y", "y", "first".toByteArray(), "second".toByteArray()))
        assertEquals(listOf("x", "y"), journal.entries().map { it.uri }.sorted())
        fun offline(disk: Disk) = object : FileStorage by disk {
            override fun openRead(uri: String) = if (uri == "z") disk.openRead(uri) else throw IOException("offline")
        }
        val disk = Disk().apply { foreignAfterRead = 1 }
        assertEquals(FileOperationResult.ChangedElsewhere, FileRepository(offline(disk), journal = journal).save("z", "new", FileEncoding.UTF8, "old"))
        assertEquals("foreign", disk.now)
        assertTrue(FileRepository(offline(Disk()), journal = journal).save("z", "new", FileEncoding.UTF8, "old") is FileOperationResult.Saved)
        assertEquals(listOf("x", "y"), journal.entries().map { it.uri }.sorted())
    }

    @Test fun anEntryThatWasNotCompletedIsNotUsed() = runBlocking {
        val journal = journal()
        val entry = folder.root.listFiles()!!.single()
        assertTrue(entry.renameTo(File(entry.path + ".new")))
        assertEquals(0, journal.entries().size)
        val disk = Disk("ol".toByteArray())
        assertEquals(0, FileRepository(disk, journal = journal).recover().size)
        assertEquals("a shortened text stays", "ol", disk.now)
        assertEquals(0, folder.root.listFiles()!!.size)
    }

    @Test fun whatWasSetAsideStays() {
        val journal = journal()
        journal.setAside("x")
        journal.begin(SaveJournal.Entry("x", "x", "second".toByteArray(), "new".toByteArray()))
        journal.setAside("x")
        assertEquals(0, journal.entries().size)
        val kept = folder.root.listFiles()!!.map { it.readBytes().decodeToString() }
        assertEquals(2, kept.size)
        assertTrue(kept.any { "old" in it } && kept.any { "second" in it })
    }

    @Test fun anUnchangedTextIsNotWritten() = runBlocking {
        val disk = Disk()
        val raw = disk.raw
        assertTrue(FileRepository(disk, journal = SaveJournal(File(folder.root, "journal"))).save("x", "old", FileEncoding.UTF8, "old") is FileOperationResult.Saved)
        assertSame(raw, disk.raw)
        // The end of an earlier save is missing, so now it has to be written.
        val cut = Disk("ol".toByteArray())
        assertTrue(FileRepository(cut, journal = journal()).save("x", "old", FileEncoding.UTF8, null) is FileOperationResult.Saved)
        assertEquals("old", cut.now)
    }

    @Test fun anotherAppIsNoticedAlsoAfterAnInterruptedSave() = runBlocking {
        val journal = journal()
        // The repair reads twice and gives up. After the read of the save another app writes.
        val disk = Disk("ne".toByteArray())
        var reads = 0
        val storage = object : FileStorage by disk {
            override fun openRead(uri: String): InputStream {
                if (++reads == 1) throw IOException("offline")
                return disk.openRead(uri).also { if (reads == 3) disk.raw = "external".toByteArray() }
            }
        }
        FileRepository(storage, journal = journal).save("x", "latest", FileEncoding.UTF8, null)
        assertEquals("external", disk.now)
        assertTrue(folder.root.listFiles()!!.any { "old" in it.readBytes().decodeToString() })
    }

    @Test fun aDamagedEntryIsKept() {
        val journal = journal()
        val file = folder.root.listFiles()!!.single()
        file.writeBytes(file.readBytes().let { it.copyOf(it.size - 2) })
        journal.tidy()
        assertEquals(0, journal.entries().size)
        assertTrue("old" in folder.root.listFiles()!!.single().readBytes().decodeToString())
    }

    /** 0.8.2 kept one entry in the file itself. */
    @Test fun theJournalOfAnOlderVersionIsUsed() {
        journal()
        val file = File(folder.root, "journal")
        folder.root.listFiles()!!.single().renameTo(file)
        val journal = SaveJournal(file)
        assertEquals("old", journal.pending("x")!!.before.decodeToString())
        assertNull(journal.pending("y"))
        journal.clear("x")
        assertEquals(0, journal.entries().size)
        assertFalse(file.exists())
    }

    @Test fun anEmptyNewTabIsNotModifiedByItsEncoding() {
        val tab = Document("new 1", "Text")
        tab.edit(TextFieldValue("a"))
        tab.edit(TextFieldValue(""))
        tab.convertEncoding(FileEncoding.UTF16_LE)
        assertFalse(tab.modified)
        tab.undo()
        assertFalse(tab.modified)
    }

    @Test fun damagedJournalDoesNotEndTheApp() {
        for (length in listOf(-1, Int.MAX_VALUE)) {
            val file = folder.newFile()
            DataOutputStream(file.outputStream()).use { it.writeUTF("x"); it.writeUTF("x"); it.writeInt(length) }
            SaveJournal(file).run {
                assertEquals(0, entries().size)
                tidy()
            }
            assertFalse(file.exists())
        }
    }

    @Test fun everythingSavedOpensAgain() = runBlocking {
        val disk = Disk()
        val repo = FileRepository(disk)
        for (text in listOf("ž".repeat(1_048_577), "a\u0000b", "\u001B[31mred\u001B[0m", "€".repeat(4 * 1024 * 1024))) {
            assertTrue(repo.save("x", text, FileEncoding.UTF8, null) is FileOperationResult.Saved)
            assertEquals(text, (repo.open("x") as FileOperationResult.Opened).content.text)
        }
        val before = disk.raw
        assertTrue(repo.save("x", "\u0000\u0001".repeat(10), FileEncoding.UTF8, null) is FileOperationResult.Failure)
        assertSame(before, disk.raw)
        // The mark at the start is what a file with a byte order mark holds, the bytes stay the same.
        val raw = TextFileCodec.encode("\uFEFFč🚀", FileEncoding.UTF8)
        TextFileCodec.decode(raw).let { assertArrayEquals(raw, TextFileCodec.encode(it.text, it.format)) }
    }

    @Test fun shortenedTextOfTheSessionCountsAsDamaged() {
        val tab = Document("x", "Text")
        tab.edit(TextFieldValue("č🚀z"))
        SessionStore(folder.root).save(SessionState(listOf(tab.state()), tab.id, emptyList()), 1)
        val file = folder.root.listFiles()!!.single { it.name.startsWith("text-") && it.length() > 0 }
        file.writeBytes(file.readBytes().dropLast(2).toByteArray())
        assertEquals(listOf("x"), SessionStore(folder.root).load()!!.damaged)
    }

    @Test fun formatOfABlankTabStaysAfterRedo() {
        val tab = Document("new 1", "Text")
        tab.edit(TextFieldValue("abc"))
        tab.undo()
        tab.convertEncoding(FileEncoding.UTF16_LE)
        tab.redo()
        assertSame(FileEncoding.UTF16_LE, tab.format)
        assertFalse(tab.modified)
    }

    @Test fun reloadIsFastWithTheCaretAtTheEnd() {
        val old = "a\n".repeat(89_999)
        val tab = Document("x", "Text", old)
        tab.edit(TextFieldValue(old, TextRange(old.length)))
        val start = System.nanoTime()
        tab.reload(DecodedText("x".repeat(8192)), FileMetadata("x", "x"))
        assertTrue(System.nanoTime() - start < 300_000_000)
    }

    @Test fun replacedTextDoesNotLeaveTheCaretInsideALineEnding() {
        val result = (TextSearch(SearchQuery("x", wrap = false)).replace("x\n", Selection(0, 1), "\r") as SearchResult.Ok).value
        assertEquals(2, result.selection.caret)
    }
}
