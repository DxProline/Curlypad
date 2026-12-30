package com.dxproline.editor.data

import org.junit.Assert.*
import org.junit.Test

import com.dxproline.editor.data.model.*
import com.dxproline.editor.data.storage.*
import java.io.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class SessionOrderTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun activeLastAndInterleavedWaiters() {
        val tabs = listOf("a".repeat(90), "bb", "č🐟".repeat(40), "dd").mapIndexed { i, text ->
            Document("$i", "normal", "old", id = "$i").state().copy(text = text, selectionStart = 1, selectionEnd = 1)
        }
        val dir = folder.root
        SessionStore(dir).save(SessionState(tabs, "3", listOf("0"), mapOf("2" to 4)), 1)
        for (limit in listOf(5L, 7L, 7L)) {
            val store = SessionStore(dir, limit)
            val state = store.load()!!
            assertEquals(if (limit == 5L) listOf("3") else listOf("1", "3"), state.tabs.map { it.id })
            store.save(state.copy(pinned = emptyList(), colors = emptyMap()), 1)
        }
        val all = SessionStore(dir).load()!!
        assertEquals(tabs, all.tabs)
        assertEquals(listOf("0"), all.pinned)
        assertEquals(4, all.colors["2"])
        assertEquals("3", all.currentId)
    }

    @Test fun oldIndexWithoutLookOrChecksums() {
        val dir = folder.root
        File(dir, "text-old").writeBytes("Č🐟".toByteArray(Charsets.UTF_16BE))
        DataOutputStream(File(dir, "session").outputStream()).use { out ->
            out.writeInt(1)
            out.writeInt(0)
            out.writeUTF("id")
            out.writeInt(0)
            out.writeInt(1)
            listOf("id", "old", "normal", "UTF-8", "\n").forEach(out::writeUTF)
            out.writeBoolean(false)
            out.writeBoolean(false)
            repeat(2) { out.writeUTF("text-old") }
            repeat(5) { out.writeInt(0) }
        }
        val store = SessionStore(dir)
        val state = store.load()!!
        assertEquals("Č🐟", state.tabs.single().text)
        store.save(state, 1)
        assertEquals(state.tabs, SessionStore(dir).load()!!.tabs)
    }
}
