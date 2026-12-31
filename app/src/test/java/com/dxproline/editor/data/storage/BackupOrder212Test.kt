package com.dxproline.editor.data.storage

import com.dxproline.editor.data.model.FileEncoding
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupOrder212Test {
    @get:Rule val folder = TemporaryFolder()

    @Test fun lastWriteSurvivesClockRollback() {
        val random = Random(21201)
        repeat(24) { i ->
            val time = if (i == 0) 2L else random.nextLong(2, 100000)
            val dir = folder.newFolder()
            fun save(text: String, t: Long) = BackupStore(dir).add("f","f",text,FileEncoding.UTF8,BackupReason.CLOSED,t,1)
            assertTrue(save("a",time))
            assertTrue(save("b",time - 1))
            val restored = BackupStore(dir)
            val item = restored.list().single()
            assertEquals("b",restored.read(item.id)?.text)
            assertEquals(time - 1,item.time)
        }
    }
}
