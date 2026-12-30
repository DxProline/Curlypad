package com.dxproline.editor.data

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.model.ScrollPlace
import com.dxproline.editor.data.repository.FileOperationResult
import com.dxproline.editor.data.repository.FileRepository
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.data.storage.SessionStore
import com.dxproline.editor.editor.DocumentManager
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class FileSaveTest {
    private val uri = "content://test/1"

    private class Disk(var bytes: ByteArray?) : FileStorage {
        /** How many bytes the next writes manage before they fail. */
        val failures = ArrayDeque<Int>()
        var writes = 0
        override fun metadata(uri: String) = FileMetadata(uri, "main.py", canWrite = true)
        override fun openRead(uri: String) = (bytes ?: throw FileNotFoundException()).inputStream()
        override fun write(uri: String, bytes: ByteArray) {
            writes++
            val limit = failures.removeFirstOrNull()
            this.bytes = if (limit == null) bytes else bytes.copyOf(limit)
            if (limit != null) throw IOException("disk full")
        }
        override fun retainAccess(file: FileMetadata) {}
        override fun canStillWrite(uri: String) = true
    }

    private fun Document.type(text: String) {
        val at = value.selection.start
        edit(TextFieldValue(value.text.replaceRange(at, value.selection.end, text), TextRange(at + text.length)))
    }

    private suspend fun save(disk: Disk, doc: Document, expected: String? = doc.original): FileOperationResult {
        val snapshot = doc.snapshot()
        return FileRepository(disk).save(uri, snapshot.text, doc.format, expected).also {
            if (it is FileOperationResult.Saved) doc.markSaved(snapshot, it.file)
        }
    }

    @Test fun keepsBomLineEndingsAndUnicode() = runBlocking {
        val disk = Disk("﻿fůň\r\nb\n".toByteArray())
        val tabs = DocumentManager()
        assertNull(tabs.open(uri, FileRepository(disk)))
        val doc = tabs.current
        doc.type("🚀")
        assertTrue(save(disk, doc) is FileOperationResult.Saved)
        assertArrayEquals("﻿🚀fůň\r\nb\n".toByteArray(), disk.bytes)
        assertFalse(doc.modified)
        assertEquals("python", doc.language)
    }

    @Test fun failedWriteLeavesTheOldFileAndTheText() = runBlocking {
        val disk = Disk("old".toByteArray())
        val doc = Document("a", "Text", "old")
        doc.type("new ")
        disk.failures.add(2)
        val result = save(disk, doc)
        assertTrue((result as FileOperationResult.Failure).message.contains("put back"))
        assertEquals("old", String(disk.bytes!!))
        assertTrue(doc.modified)
        assertEquals("new old", doc.value.text)
        // Not even the old content could be written back.
        disk.failures.addAll(listOf(2, 0))
        assertTrue((save(disk, doc) as FileOperationResult.Failure).message.contains("may be incomplete"))
        assertTrue(doc.modified)
    }

    @Test fun neverOverwritesAForeignChangeSilently() = runBlocking {
        val disk = Disk("changed by another app".toByteArray())
        val doc = Document("a", "Text", "old")
        doc.type("new ")
        assertEquals(FileOperationResult.ChangedElsewhere, save(disk, doc))
        assertEquals(0, disk.writes)
        assertTrue(save(disk, doc, expected = null) is FileOperationResult.Saved)
        assertEquals("new old", String(disk.bytes!!))
        disk.bytes = null
        doc.type("x")
        assertTrue((save(disk, doc) as FileOperationResult.Failure).message.contains("no longer exists"))
        assertEquals(1, disk.writes)
    }

    @Test fun incompleteCharacterIsNotReplacedInTheFile() = runBlocking {
        val disk = Disk("old".toByteArray())
        val doc = Document("a", "Text", "old")
        doc.type("\uD83D")
        assertTrue(save(disk, doc) is FileOperationResult.Failure)
        assertEquals("old", String(disk.bytes!!))
    }

    @Test fun savedLinesTurnGreenAndNewEditsOrange() = runBlocking {
        val disk = Disk("a\nb\nc".toByteArray())
        val doc = Document("t", "Text", "a\nb\nc")
        doc.type("1")
        assertEquals(setOf(0), doc.changes)
        save(disk, doc)
        assertEquals(emptySet<Int>(), doc.changes)
        assertEquals(setOf(0), doc.savedChanges)
        // Only the new empty line is orange, the line pushed down keeps its color.
        doc.edit(doc.value.copy(selection = TextRange(3)))
        doc.type("\n")
        assertEquals(setOf(1), doc.changes)
        assertEquals(setOf(0), doc.savedChanges)
        doc.undo()
        assertEquals(emptySet<Int>(), doc.changes)
        assertEquals(setOf(0), doc.savedChanges)
        // Undo beyond the save differs from the file again.
        doc.undo()
        assertEquals("a\nb\nc", doc.value.text)
        assertTrue(doc.modified)
        assertEquals(setOf(0), doc.changes)
        doc.redo()
        assertFalse(doc.modified)
        assertEquals(setOf(0), doc.savedChanges)
    }

    @Test fun typingDuringSaveStaysUnsaved() {
        val doc = Document("t", "Text", "a\nb")
        doc.type("1")
        val snapshot = doc.snapshot()
        doc.edit(doc.value.copy(selection = TextRange(doc.value.text.length)))
        doc.type("2")
        doc.markSaved(snapshot, FileMetadata(uri, "t", canWrite = true))
        assertTrue(doc.modified)
        assertEquals(setOf(1), doc.changes)
        assertEquals(setOf(0), doc.savedChanges)
    }

    @Test fun sessionBringsBackEverything() {
        val folder = Files.createTempDirectory("dx").toFile()
        try {
            val dir = File(folder, "session")
            val tabs = DocumentManager()
            tabs.current.type("šhříne\r\n🚀 \uD83D")
            tabs.create()
            tabs.current.type("saved")
            tabs.current.markSaved(tabs.current.snapshot(), FileMetadata(uri, "main.py", 5, null, true))
            tabs.current.type("!\n")
            tabs.togglePin(tabs.current)
            tabs.colors[tabs.current.id] = 2
            tabs.current.place = ScrollPlace(12.5f, 30)
            val store = SessionStore(dir)
            assertNull(store.load())
            store.save(tabs.state(), 1)
            val restored = DocumentManager(SessionStore(dir).load())
            assertEquals(tabs.state(), restored.state())
            assertEquals("main.py", restored.current.name)
            assertTrue(restored.current.modified)
            assertEquals("saved", restored.current.original)
            // "new 1" is still open and "new 2" became main.py. Unused texts are removed.
            restored.create()
            assertEquals("new 2", restored.current.name)
            assertEquals(tabs.state().tabs.flatMap { listOf(it.text, it.original) }.toSet().size,
                dir.listFiles()!!.count { it.name.startsWith("text-") })
            // The phone went off and only the deletions of the last save reached the storage, not its new index.
            val index = File(dir, "session")
            val before = index.readBytes()
            val earlier = tabs.state()
            tabs.current.type(" more")
            store.save(tabs.state(), 2)
            val after = index.readBytes()
            index.writeBytes(before)
            assertEquals(earlier, SessionStore(dir).load())
            index.writeBytes(after)
            assertEquals(tabs.state(), SessionStore(dir).load())
            // Only the texts of the last two saves are kept.
            tabs.current.type(" and more")
            store.save(tabs.state(), 3)
            assertEquals((earlier.tabs + tabs.state().tabs).flatMap { listOf(it.text, it.original) }.toSet().size,
                dir.listFiles()!!.count { it.name.startsWith("text-") })
            // An older state that arrives late does not win.
            tabs.current.type("newest")
            store.save(tabs.state(), 5)
            store.save(restored.state(), 4)
            assertEquals(tabs.state(), SessionStore(dir).load())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun interruptedOrDamagedSessionIsNotDestroyed() {
        val folder = Files.createTempDirectory("dx").toFile()
        try {
            val dir = File(folder, "session")
            val tabs = DocumentManager()
            tabs.current.type("important")
            SessionStore(dir).save(tabs.state(), 1)
            // The process ended while the next version was being written.
            File(dir, "session.new").writeBytes(byteArrayOf(0, 0))
            File(dir, "text-half").writeText("x")
            assertEquals(tabs.state(), SessionStore(dir).load())
            File(dir, "session").writeBytes(byteArrayOf(0, 0, 0, 1, 7))
            val store = SessionStore(dir)
            assertThrows(Exception::class.java) { store.load() }
            store.setAside()
            assertFalse(dir.exists())
            assertTrue(folder.listFiles()!!.single().listFiles()!!.any { it.name.startsWith("text-") })
        } finally {
            folder.deleteRecursively()
        }
    }
}
