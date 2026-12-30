package com.dxproline.editor.editor

import com.dxproline.editor.data.storage.SessionStore
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class BlankSession105Test {
    @Test fun loneThirdBlankTabSurvivesTwoRestarts() {
        val dir = Files.createTempDirectory("blank-session").toFile()
        try {
            var manager = DocumentManager()
            repeat(2) { manager.create() }
            repeat(2) { manager.close(manager.tabs.first()) }
            assertEquals("new 3", manager.current.name)
            val id = manager.current.id
            manager.pinned.add(id)
            repeat(2) {
                SessionStore(dir).save(manager.state(), it + 1L)
                manager = DocumentManager(requireNotNull(SessionStore(dir).load()))
                assertEquals("new 3", manager.tabs.single().name)
                assertEquals(id, manager.current.id)
                assertTrue(manager.current.isBlank)
                assertEquals(listOf(id), manager.pinned.toList())
            }
            manager.create()
            assertEquals("new 1", manager.current.name)
        } finally {
            dir.deleteRecursively()
        }
    }
}
