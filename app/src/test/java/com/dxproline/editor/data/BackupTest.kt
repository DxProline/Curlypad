package com.dxproline.editor.data

import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.storage.BackupReason
import com.dxproline.editor.data.storage.BackupStore
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class BackupTest {
    private val folder = Files.createTempDirectory("backup").toFile()
    private val store = BackupStore(folder)
    @After fun clean() { folder.deleteRecursively() }
    private fun add(source: String, text: String, time: Long, to: BackupStore = store) =
        to.add(source, "$source.txt", text, FileEncoding.ANSI, BackupReason.SAVED, time, versions = 3)

    @Test fun keepsTheTextTheEncodingAndTheReason() {
        val text = "Šhříne\r\n😀 \uD83D " + "x".repeat(20_000)
        assertTrue(store.add("u", "a.txt", text, FileEncoding.UTF16_LE, BackupReason.CLOSED, 5))
        val one = BackupStore(folder).list().single()
        assertEquals(listOf("u", "a.txt", 5L, BackupReason.CLOSED, text.length), listOf(one.source, one.name, one.time, one.reason, one.length))
        val back = store.read(one.id)!!
        assertEquals(text, back.text)
        assertSame(FileEncoding.UTF16_LE, back.format)
        assertEquals(1, folder.list()!!.size)
        // Many equal letters take little space.
        assertTrue(folder.listFiles()!!.single().length() < 1000)
        assertFalse(store.add("u", "a.txt", "", FileEncoding.UTF8, BackupReason.CLOSED))
        store.clear()
        assertTrue(store.list().isEmpty())
        assertNull(store.read(one.id))
    }

    @Test fun keepsAFewVersionsOfEveryFileAndNoCopies() {
        add("b", "only", 1)
        for (i in 1..6) assertTrue(add("a", "text $i", 10L + i))
        assertFalse(add("a", "text 6", 99))
        assertEquals(listOf("text 6", "text 5", "text 4", "only"), store.list().map { store.read(it.id)!!.text })
        // The same moment is no reason to lose one of them.
        add("c", "x", 50)
        add("c", "y", 50)
        assertEquals(listOf("y", "x"), store.list().filter { it.source == "c" }.map { store.read(it.id)!!.text })
    }

    @Test fun limitOfSpaceTakesTheOldestButNotTheLastVersion() {
        val random = java.util.Random(3)
        fun noise() = String(CharArray(5000) { (32 + random.nextInt(5000)).toChar() })
        val small = BackupStore(folder, maxBytes = 45_000)
        val texts = List(4) { noise() }
        add("a", texts[0], 1, small)
        add("b", texts[1], 2, small)
        add("b", texts[2], 3, small)
        add("b", texts[3], 4, small)
        assertTrue(folder.listFiles()!!.sumOf { it.length() } <= 45_000)
        val left = small.list()
        assertTrue(left.any { it.source == "a" })
        assertEquals(texts[3], small.read(left.first().id)!!.text)
        // One text over the limit is still kept.
        add("c", noise() + noise() + noise() + noise() + noise() + noise(), 9, small)
        assertEquals(listOf("c"), small.list().map { it.source })
    }

    @Test fun damagedAndUnfinishedFilesDoNotHarmTheOthers() {
        add("a", "good", 1)
        add("b", "bad one", 2)
        val (bad, good) = folder.listFiles()!!.sortedByDescending { it.name }
        bad.writeBytes(bad.readBytes().also { it[it.size - 6] = (it[it.size - 6] + 1).toByte() })
        File(folder, "1.part").writeText("cut off")
        File(folder, "zero.bak.gz").writeText("")
        val list = store.list()
        assertEquals(2, list.size)
        assertNull(store.read(list[0].id))
        assertEquals("good", store.read(list[1].id)!!.text)
        assertNull(store.read("../" + good.name))
        assertTrue(add("b", "new", 3))
    }
}
