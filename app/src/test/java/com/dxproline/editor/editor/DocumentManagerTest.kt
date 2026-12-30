package com.dxproline.editor.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.model.SessionState
import com.dxproline.editor.utils.readablePath
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class DocumentManagerTest {
    private fun Document.type(text: String) = edit(TextFieldValue(value.text + text, TextRange(value.text.length + text.length)))
    private val DocumentManager.names get() = tabs.map { it.name }

    @Test fun lastBlankTabStaysAsItIs() {
        val manager = DocumentManager()
        val first = manager.current
        repeat(20) { manager.close(manager.current) }
        assertSame(first, manager.current)
        assertEquals(listOf("new 1"), manager.names)
        // One with a text makes room for a new one.
        manager.current.type("text")
        manager.close(manager.current)
        assertEquals(listOf("new 1"), manager.names)
        assertEquals("", manager.current.value.text)
        manager.create()
        manager.close(manager.tabs.first())
        val second = manager.current
        repeat(3) { manager.close(manager.current) }
        manager.closeUnmodified()
        assertSame(second, manager.current)
        assertEquals(listOf("new 2"), manager.names)
        manager.current.type("text")
        manager.close(manager.current)
        assertEquals(listOf("new 1"), manager.names)
        // A renamed one too.
        manager.current.rename("list")
        manager.close(manager.current)
        assertEquals(listOf("new 1"), manager.names)
        // Close All goes from right to left, so the first tab is the last one.
        repeat(2) { manager.create() }
        manager.closeUnmodified()
        assertEquals(listOf("new 1"), manager.names)
    }

    @Test fun closeAllKeepsUnsavedTextAndEndsWithNew1() {
        val manager = DocumentManager()
        repeat(3) { manager.create() }
        manager.tabs[2].type("unsaved")
        manager.closeUnmodified()
        assertEquals(listOf("new 3"), manager.names)
        // A blank tab that the user has renamed is replaced, also when its name begins like an assigned one.
        val renamed = DocumentManager()
        renamed.current.rename("new notes.txt")
        renamed.close(renamed.current)
        assertEquals(listOf("new 1"), renamed.names)
        manager.close(manager.current)
        val last = manager.current
        repeat(5) { manager.closeUnmodified() }
        assertSame(last, manager.current)
        assertEquals(listOf("new 1"), manager.names)
    }

    @Test fun newTabTakesTheLowestFreeNumber() {
        val manager = DocumentManager()
        repeat(3) { manager.create() }
        assertEquals(listOf("new 1", "new 2", "new 3", "new 4"), manager.names)
        manager.close(manager.tabs[1])
        manager.create()
        assertEquals(listOf("new 1", "new 3", "new 4", "new 2"), manager.names)
        // A saved tab no longer occupies its number.
        val saved = manager.tabs[0]
        saved.type("x")
        saved.markSaved(saved.snapshot(), FileMetadata("content://test/1", "new 1", canWrite = true))
        manager.create()
        assertEquals("new 1", manager.current.name)
    }

    @Test fun restoredTabsKeepTheirNames() {
        fun state(vararg tabs: Document) = SessionState(tabs.map { it.state() }, tabs.last().id, emptyList())
        assertEquals(listOf("new 14"), DocumentManager(state(Document("new 14", "Text"))).names)
        val text = Document("new 14", "Text").apply { type("important") }
        val restored = DocumentManager(state(text))
        assertEquals(listOf("new 14"), restored.names)
        assertEquals("important", restored.current.value.text)
        restored.create()
        assertEquals(listOf("new 14", "new 1"), restored.names)
        assertEquals(listOf("new 3", "new 7"), DocumentManager(state(Document("new 3", "Text"), Document("new 7", "Text"))).names)
    }

    private fun manager(vararg names: String) = DocumentManager(SessionState(
        names.mapIndexed { i, name -> Document(name, "Text", "x".repeat(i), FileMetadata("content://t/" + name.reversed(), name,
            canWrite = true, lastModified = 100L - i), id = name).state() }, names.first(), emptyList()))

    @Test fun pinnedTabsStayInFront() {
        val manager = manager("a", "b", "c", "d")
        manager.togglePin(manager.tabs[2])
        assertEquals(listOf("c", "a", "b", "d"), manager.names)
        manager.togglePin(manager.tabs[3])
        assertEquals(listOf("c", "d", "a", "b"), manager.names)
        // Neither dragging nor sorting mixes the two groups.
        manager.move(manager.tabs[3], 0)
        assertEquals(listOf("c", "d", "b", "a"), manager.names)
        manager.move(manager.tabs[0], 3)
        assertEquals(listOf("d", "c", "b", "a"), manager.names)
        manager.sort("Name A to Z")
        assertEquals(listOf("c", "d", "a", "b"), manager.names)
        manager.togglePin(manager.tabs[0])
        assertEquals(listOf("d", "c", "a", "b"), manager.names)
        val restored = DocumentManager(manager.state().let { it.copy(tabs = it.tabs.reversed()) })
        assertEquals("d", restored.names.first())
    }

    @Test fun tabCommandsSwitchMoveAndColor() {
        val manager = manager("a", "b", "c")
        fun after(label: String) = manager.tabCommand(label).let { manager.current.name + ":" + manager.names.joinToString("") }
        assertEquals("c:abc", after("Previous Tab"))
        assertEquals("a:abc", after("Next Tab"))
        assertEquals("b:abc", after("2nd Tab"))
        assertEquals("b:abc", after("9th Tab"))
        assertEquals("b:acb", after("Move Tab Forward"))
        assertEquals("b:acb", after("Move Tab Forward"))
        assertEquals("b:bac", after("Move to Start"))
        assertEquals("b:bac", after("Move Tab Backward"))
        assertEquals("b:acb", after("Move to End"))
        assertEquals("a:acb", after("First Tab"))
        assertEquals("b", manager.previous()?.name)
        after("Apply Color 4")
        assertEquals(mapOf("a" to 4), manager.state().colors)
        assertEquals(mapOf("a" to 4), DocumentManager(manager.state()).colors.toMap())
        manager.close(manager.current)
        assertEquals(emptyMap<String, Int>(), manager.state().colors)
    }

    @Test fun closesTheRightGroupAndSorts() {
        val manager = manager("b.py", "C.txt", "a.txt", "d")
        manager.current = manager.tabs[1]
        fun closing(label: String) = manager.toClose(label).joinToString("") { it.name.take(1) }
        assertEquals("bad", closing("Close All but Active Document"))
        assertEquals("b", closing("Close All to the Left"))
        assertEquals("ad", closing("Close All to the Right"))
        manager.togglePin(manager.tabs[3])
        assertEquals("bCa", closing("Close All but Pinned Documents"))
        manager.tabs[0].type("!")
        assertEquals("bCa", closing("Close All Unchanged"))
        manager.togglePin(manager.tabs[0])
        fun sorted(label: String) = manager.sort(label).let { manager.names.joinToString("") { it.take(1) } }
        assertEquals("abCd", sorted("Name A to Z"))
        assertEquals("dCba", sorted("Name Z to A"))
        assertEquals("dbCa", sorted("Type A to Z").let { "d" + it.drop(1) })
        assertEquals("bCad", sorted("Modified Time Descending"))
        assertEquals("daCb", sorted("Modified Time Ascending"))
        assertEquals("C.txt", manager.current.name)
    }

    @Test fun pathsAreReadable() {
        assertEquals("/storage/emulated/0/Download/můsic +.txt",
            readablePath("content://com.android.externalstorage.documents/document/primary%3ADownload%2Fm%C5%AFsic%20+.txt"))
        assertEquals("/storage/1A2B-3C/a.txt", readablePath("content://com.android.externalstorage.documents/document/1A2B-3C%3Aa.txt"))
        assertEquals("content://x/100%", readablePath("content://x/100%"))
    }
}
