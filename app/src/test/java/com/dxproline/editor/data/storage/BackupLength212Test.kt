package com.dxproline.editor.data.storage

import java.io.DataOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupLength212Test {
    @get:Rule val folder = TemporaryFolder()

    @Test fun invalidLengthIsNotAnAllocationSize() {
        val dir = folder.root
        val store = BackupStore(dir)
        val r = Random(21203)
        for (size in listOf(-1,Int.MIN_VALUE,Int.MAX_VALUE) + List(30) { r.nextInt(-5000,0) }) {
            DataOutputStream(GZIPOutputStream(dir.resolve("f.bak.gz").outputStream())).use {
                it.writeInt(1)
                it.writeLong(1)
                it.writeByte(0)
                it.writeUTF("f")
                it.writeUTF("f")
                it.writeUTF("UTF-8")
                it.writeBoolean(false)
                it.writeInt(size)
            }
            assertNull(store.read("f"))
            assertTrue(store.list().isEmpty())
        }
    }
}
