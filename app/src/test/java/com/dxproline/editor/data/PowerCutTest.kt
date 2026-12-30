package com.dxproline.editor.data

import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.repository.FileOperationResult
import com.dxproline.editor.data.repository.FileRepository
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.data.storage.SaveJournal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** The process ends at any step of any save. Whatever was in a file before, or was being saved, has to be found again. */
class PowerCutTest {
    @get:Rule val folder = TemporaryFolder()

    private class PowerCut : Error()

    /** Every read is one step and a write has four: an empty file, a part of it, the whole and the return. After the cut nothing works. */
    private class Disk(val files: MutableMap<String, ByteArray>, val cutAt: Int, val random: Random, val slow: Boolean = false) : FileStorage {
        val steps = AtomicInteger()
        private fun step() { if (steps.incrementAndGet() >= cutAt) throw PowerCut() }
        override fun metadata(uri: String) = FileMetadata(uri, uri, canWrite = true)
        override fun retainAccess(file: FileMetadata) {}
        override fun canStillWrite(uri: String) = true
        override fun openRead(uri: String) = synchronized(files) { step(); (files[uri] ?: throw FileNotFoundException()).inputStream() }
        override fun write(uri: String, bytes: ByteArray) {
            for (part in listOf(0, if (bytes.isEmpty()) 0 else random.nextInt(bytes.size), bytes.size)) {
                synchronized(files) { step(); files[uri] = bytes.copyOf(part) }
                // Time for the other saves to do harm.
                if (slow) Thread.sleep(random.nextLong(3))
            }
            synchronized(files) { step() }
        }
    }

    private fun journal() = SaveJournal(File(folder.root, "journal"))
    /** All that the storage of the app still holds. */
    private fun kept() = folder.root.walk().filter { it.isFile }.map { it.readBytes().decodeToString() }.toList()

    @Test(timeout = 120_000) fun noTextIsLostAtAnyStep() {
        val old = mapOf("a" to "first old text", "b" to "x", "c" to "same", "d" to "ABCDEF", "e" to "")
        val new = mapOf("a" to "first new text, a longer one", "b" to "", "c" to "same", "d" to "ABC", "e" to "from nothing")
        var cuts = 0
        for (seed in 1..8) for (cut in 1..200) {
            folder.root.listFiles()!!.forEach { it.deleteRecursively() }
            val files = old.mapValuesTo(HashMap()) { it.value.encodeToByteArray() }
            val saved = java.util.Collections.synchronizedSet(HashSet<String>())
            val disk = Disk(files, cut, Random(seed * 1000 + cut), slow = true)
            val done = runBlocking(Dispatchers.IO) { supervisorScope {
                val repository = FileRepository(disk, journal = journal())
                old.keys.shuffled(Random(seed)).mapIndexed { i, name -> async {
                    Thread.sleep(i * (seed % 4).toLong())
                    try {
                        if (repository.save(name, new.getValue(name), FileEncoding.UTF8, old.getValue(name), retain = false) is FileOperationResult.Saved) saved += name
                        true
                    } catch (_: PowerCut) { false }
                } }.awaitAll()
            } }
            // The process may also end while an entry is being written.
            folder.root.listFiles()!!.firstOrNull { it.name.endsWith(".kept").not() }?.let { File(it.path + ".new").writeBytes(it.readBytes().let { all -> all.copyOf(all.size / (seed % 2 + 1)) }) }
            // The repair is interrupted as well, at a step after another.
            for (again in 1..4) runBlocking { try { FileRepository(Disk(files, again * 2, disk.random), journal = journal()).recover() } catch (_: PowerCut) { } }
            val told = runBlocking { FileRepository(Disk(files, Int.MAX_VALUE, disk.random), journal = journal()).recover() }
            for (name in old.keys) {
                val now = files.getValue(name).decodeToString()
                val where = "$name after step $cut, order $seed, told ${told.map { it.message }}"
                if (name in saved) assertEquals(where, new[name], now)
                else assertTrue("$where: $now", now == old[name] || now == new[name] || old[name]!!.isEmpty())
            }
            assertEquals("nothing is left to be repaired", 0, journal().entries().size)
            if (done.all { it }) break
            cuts++
        }
        assertTrue("$cuts", cuts > 100)
    }

    /** Errors of the storage do not end the process. The user saves again, other apps write too. */
    @Test(timeout = 600_000) fun noTextIsLostByErrors() {
        class Weak(val files: MutableMap<String, ByteArray>, val random: Random, var errors: Int) : FileStorage {
            private fun step() { if (random.nextInt(100) < errors) throw java.io.IOException("weak") }
            override fun metadata(uri: String) = step().let { FileMetadata(uri, uri, canWrite = true) }
            override fun retainAccess(file: FileMetadata) {}
            override fun canStillWrite(uri: String) = true
            override fun openRead(uri: String) = step().let { files.getValue(uri).inputStream() }
            override fun write(uri: String, bytes: ByteArray) {
                for (part in listOf(0, if (bytes.isEmpty()) 0 else random.nextInt(bytes.size), bytes.size)) { files[uri] = bytes.copyOf(part); step() }
            }
        }
        for (seed in 1..1500) runBlocking {
            folder.root.listFiles()!!.forEach { it.deleteRecursively() }
            val random = Random(seed)
            var last = "text 0"
            val files = mutableMapOf("a" to last.encodeToByteArray())
            val disk = Weak(files, random, 12)
            val handed = StringBuilder()
            for (n in 1..5) {
                val repository = FileRepository(disk, journal = journal())
                if (random.nextInt(4) == 0) repository.recover().forEach { handed.append(it.previous?.decodeToString()).append('\n') }
                val next = "text $n" + " more".repeat(random.nextInt(4))
                val result = repository.save("a", next, FileEncoding.UTF8, null, retain = false)
                val now = files.getValue("a").decodeToString()
                if (result is FileOperationResult.Saved) { assertEquals("seed $seed", next, now); last = next }
                else {
                    if (result is FileOperationResult.Failure) handed.append(result.lost?.decodeToString()).append('\n')
                    assertTrue("seed $seed, save $n: $last is gone, there is $now", now == last || now == next || last in handed || kept().any { last in it })
                    if (now == next) last = next
                }
                // Another app writes when nothing is broken.
                if (random.nextInt(5) == 0 && journal().entries().isEmpty()) { last = "foreign $n"; files["a"] = last.encodeToByteArray() }
            }
            disk.errors = 0
            FileRepository(disk, journal = journal()).recover().forEach { handed.append(it.previous?.decodeToString()).append('\n') }
            val now = files.getValue("a").decodeToString()
            assertTrue("seed $seed: $last is gone, there is $now", now == last || last in handed || kept().any { last in it })
            // Everything that was set aside can be handed over.
            FileRepository(disk, journal = journal()).releaseKept { _, _, _, content -> handed.append(content.decodeToString()).append('\n'); true }
            assertEquals(0, folder.root.listFiles()!!.count { it.name.endsWith(".kept") })
        }
    }

    /** The file holds a part of the first text. The second save got only as far as its entry. */
    @Test fun twoInterruptedSavesKeepThePreviousContent() = runBlocking {
        val files = mutableMapOf("x" to "first new".encodeToByteArray())
        journal().begin(SaveJournal.Entry("x", "x", "the old text".encodeToByteArray(), "second".encodeToByteArray()))
        val repository = FileRepository(Disk(files, Int.MAX_VALUE, Random(1)), journal = journal())
        assertTrue("Backup" in repository.recover().single().message)
        assertEquals("first new", files["x"]!!.decodeToString())
        val handed = ArrayList<String>()
        repository.releaseKept { _, _, _, content -> handed.add(content.decodeToString()) }
        assertEquals(listOf("the old text"), handed)
        assertEquals(0, folder.root.listFiles()!!.size)
    }

    /** The whole way to the same state, with an end of the process at every step of the second and the third save. */
    @Test fun aSecondPowerCutLosesNothing() {
        for (seed in 1..5) for (first in 3..6) for (second in 1..12) for (third in 1..12) runBlocking {
            folder.root.listFiles()!!.forEach { it.deleteRecursively() }
            val files = mutableMapOf("x" to "the old text".encodeToByteArray())
            for ((n, cut) in listOf(first, second, third).withIndex()) try {
                FileRepository(Disk(files, cut, Random(seed * 100 + n)), journal = journal()).save("x", "$n is a new text", FileEncoding.UTF8, null, retain = false)
            } catch (_: PowerCut) { }
            FileRepository(Disk(files, Int.MAX_VALUE, Random(1)), journal = journal()).recover()
            val now = files["x"]!!.decodeToString()
            assertTrue("$seed $first $second $third: $now", now == "the old text" || now.endsWith("is a new text") || kept().any { "the old text" in it })
        }
    }

    @Test fun tooLittleMemoryChangesNothing() = runBlocking {
        for (failAt in 1..5) {
            folder.root.listFiles()!!.forEach { it.deleteRecursively() }
            val files = mutableMapOf("x" to "old".encodeToByteArray())
            val inner = Disk(files, Int.MAX_VALUE, Random(1))
            var reads = 0
            val disk = object : FileStorage by inner {
                override fun openRead(uri: String) = if (++reads == failAt) throw OutOfMemoryError() else inner.openRead(uri)
            }
            val result = FileRepository(disk, journal = journal()).save("x", "new", FileEncoding.UTF8, null, retain = false)
            if (reads >= failAt) assertTrue("$failAt", result is FileOperationResult.Failure) else assertTrue("$failAt", result is FileOperationResult.Saved)
            val now = files["x"]!!.decodeToString()
            FileRepository(inner, journal = journal()).recover()
            assertEquals(now, files["x"]!!.decodeToString())
            assertTrue(now == "old" || now == "new")
            assertEquals(0, folder.root.listFiles()!!.size)
        }
    }

    /** Another device writes its version between the look at the file and its repair. */
    @Test fun aVersionWrittenDuringTheRepairStays() = runBlocking {
        for (offline in listOf(false, true)) {
            folder.root.listFiles()!!.forEach { it.deleteRecursively() }
            val files = mutableMapOf("x" to "ne".encodeToByteArray())
            journal().begin(SaveJournal.Entry("x", "x", "old".encodeToByteArray(), "new".encodeToByteArray()))
            val inner = Disk(files, Int.MAX_VALUE, Random(1))
            var reads = 0
            val disk = object : FileStorage by inner {
                override fun openRead(uri: String) = if (++reads == 2 && offline) throw java.io.IOException() else inner.openRead(uri).also { files["x"] = "from another phone".encodeToByteArray() }
            }
            val told = FileRepository(disk, journal = journal()).recover().single()
            assertEquals("from another phone", files["x"]!!.decodeToString())
            assertTrue(told.message, offline || "Backup" in told.message)
            assertTrue(kept().any { "old" in it })
        }
    }

    @Test fun aRenamedFileKeepsItsNewAddressWithoutAnAnswer() = runBlocking {
        val disk = object : FileStorage by Disk(HashMap(), Int.MAX_VALUE, Random(1)) {
            override fun rename(uri: String, name: String) = "new address"
            override fun metadata(uri: String): FileMetadata = throw java.io.IOException()
            override fun retainAccess(file: FileMetadata) = throw SecurityException()
        }
        val file = (FileRepository(disk).rename("x", "b.txt") as FileOperationResult.Saved).file
        assertEquals("new address" to "b.txt", file.uri to file.name)
    }

    @Test fun aSaveLeavesTheEntryOfAnotherFile() = runBlocking {
        val files = mutableMapOf("a" to "old".encodeToByteArray(), "b" to "b".encodeToByteArray())
        val journal = journal()
        journal.begin(SaveJournal.Entry("a", "a", "old".encodeToByteArray(), "new".encodeToByteArray()))
        FileRepository(Disk(files, Int.MAX_VALUE, Random(1)), journal = journal).save("b", "b", FileEncoding.UTF8, "b")
        assertNotNull(journal.pending("a"))
    }

    @Test fun aLateAnswerLeavesANewerEntry() = runBlocking {
        val files = HashMap<String, ByteArray>()
        val journal = journal()
        val repository = FileRepository(Disk(files, Int.MAX_VALUE, Random(1)), journal = journal)
        for (safe in listOf(true, false)) {
            journal.begin(SaveJournal.Entry("x", "x", "old".encodeToByteArray(), "new".encodeToByteArray()))
            val found = repository.recover().single()
            assertEquals("old", found.previous!!.decodeToString())
            journal.begin(SaveJournal.Entry("x", "x", "later".encodeToByteArray(), "new".encodeToByteArray()))
            repository.settled(found, safe)
            assertEquals("later", journal.pending("x")!!.before.decodeToString())
        }
    }

    @Test fun nothingUnreadableIsThrownAway() {
        val journal = journal()
        fun begin(text: String) = journal.begin(SaveJournal.Entry("x", "x", text.encodeToByteArray(), "new".encodeToByteArray()))
        fun damage() = folder.root.listFiles()!!.single { !it.name.endsWith(".kept") }.let { file -> file.writeBytes(file.readBytes().let { it.copyOf(it.size - 1) }) }
        begin("first"); damage(); journal.setAside("x")
        begin("second"); damage(); begin("third")
        File(folder.root, "journal-notes.new").writeText("another file")
        journal.tidy()
        for (text in listOf("first", "second", "third", "another file")) assertTrue(text, kept().any { text in it })
    }

    @Test fun aShortTextOfAnotherAppIsKept() = runBlocking {
        val files = mutableMapOf("x" to "n".encodeToByteArray())
        val journal = journal()
        journal.begin(SaveJournal.Entry("x", "x", "old".encodeToByteArray(), "new".encodeToByteArray()))
        val found = FileRepository(Disk(files, Int.MAX_VALUE, Random(1)), journal = journal).recover().single()
        assertEquals("old", files["x"]!!.decodeToString())
        assertEquals("n", found.cut!!.decodeToString())
        assertEquals("n", SaveJournal.Entry("x", "x", "n".encodeToByteArray(), ByteArray(0)).before.decodeToString())
        assertEquals(1, folder.root.listFiles()!!.count { it.name.endsWith(".kept") })
    }
}
