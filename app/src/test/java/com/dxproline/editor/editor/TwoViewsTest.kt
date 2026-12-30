package com.dxproline.editor.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.SessionState
import com.dxproline.editor.data.storage.SessionStore
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import kotlin.random.Random

class TwoViewsTest {
    private fun manager(vararg names: String) = DocumentManager(names.map { Document(it, "Text", "text of $it") }.let { all -> SessionState(all.map { it.state() }, all.last().id, emptyList()) })
    private fun DocumentManager.names(view: Int) = tabsOf(view).joinToString(" ") { it.name }
    private fun DocumentManager.show() = "${names(0)}|${if (split) names(1) else ""}|${shownIn(0)?.name}|${shownIn(1)?.name}|$view"
    private fun DocumentManager.tab(name: String) = tabs.first { it.name == name }
    private fun DocumentManager.caret(at: Int) = current.edit(TextFieldValue(current.value.text, TextRange(at)))

    @Test fun aTabMovesThereAndBack() {
        val m = manager("a", "b", "c")
        assertTrue(m.toOtherView(clone = false))
        assertEquals("a b|c|b|c|1", m.show())
        m.focus(0)
        assertEquals("b", m.current.name)
        m.current = m.tab("c")
        assertEquals(1, m.view)
        m.focus(0)
        m.toOtherView(clone = false)
        assertEquals("a|b c|a|b|1", m.show())
        m.toOtherView(clone = false)
        m.current = m.tab("c")
        // The last tab of a view takes the view with it.
        m.toOtherView(clone = false)
        assertEquals("a b c||c|null|0", m.show())
    }

    @Test fun theOnlyTabStays() {
        val m = manager("a")
        assertFalse(m.toOtherView(clone = false))
        assertFalse(m.split)
        assertTrue(m.toOtherView(clone = true))
        assertEquals("a|a|a|a|1", m.show())
    }

    @Test fun aCloneHasItsOwnCaretAndTheSameText() {
        val m = manager("a", "b")
        m.caret(9)
        m.toOtherView(clone = true)
        val tab = m.current
        m.caret(2)
        assertTrue(m.caretOf(tab, 0) == TextRange(9))
        tab.edit(TextFieldValue("XX" + tab.value.text, TextRange(2)))
        // The other caret stays at its letter.
        assertTrue(m.caretOf(tab, 0) == TextRange(11))
        m.focus(0)
        assertEquals(TextRange(11), tab.value.selection)
        assertEquals("XXtext of b", tab.value.text)
        tab.undo()
        m.focus(1)
        assertTrue(tab.value.selection.end in 0..2)
        // Closing a clone keeps the document in the other view.
        m.leave(tab, 1)
        assertEquals("a b||b|null|0", m.show())
        assertTrue(tab in m.tabs)
    }

    @Test fun closingEndsAnEmptyView() {
        val m = manager("a", "b", "c")
        m.toOtherView(clone = false)
        m.create()
        assertEquals("a b|c new 1|b|new 1|1", m.show())
        m.close(m.current)
        assertEquals("a b|c|b|c|1", m.show())
        m.close(m.current)
        assertEquals("a b||b|null|0", m.show())
        m.toOtherView(clone = false)
        m.close(m.tab("a"))
        assertEquals("b||b|null|0", m.show())
    }

    @Test fun commandsOfTabsStayInTheirView() {
        val m = manager("a", "b", "c", "d")
        m.current = m.tab("b")
        m.toOtherView(clone = false)
        m.focus(0)
        m.current = m.tab("a")
        m.tabCommand("Next Tab")
        assertEquals("c", m.current.name)
        assertEquals(listOf("a"), m.toClose("Close All to the Left").map { it.name })
        m.tabCommand("Move Tab Backward")
        assertEquals("c a d", m.names(0))
        m.tabCommand("Move Tab Forward")
        m.tabCommand("Move Tab Forward")
        assertEquals("a d c", m.names(0))
    }

    @Test fun viewsSurviveTheEndOfTheApp() {
        val folder = Files.createTempDirectory("views").toFile()
        try {
            val m = manager("a", "b", "c")
            m.toOtherView(clone = false)
            m.current = m.tab("a")
            m.toOtherView(clone = true)
            m.focus(0)
            SessionStore(folder).save(m.state(), 1)
            val back = DocumentManager(SessionStore(folder).load())
            assertEquals(m.show(), back.show())
            // A tab that got lost does not break the rest.
            val state = m.state()
            val part = DocumentManager(state.copy(tabs = state.tabs.filter { it.name == "b" }))
            assertEquals("b||b|null|0", part.show())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun anythingInAnyOrder() {
        val random = Random(8)
        repeat(300) {
            val m = manager("a", "b", "c")
            repeat(40) {
                when (random.nextInt(8)) {
                    0 -> m.toOtherView(clone = false)
                    1 -> m.toOtherView(clone = true)
                    2 -> m.focus(random.nextInt(2))
                    3 -> m.current = m.tabs.random(random)
                    4 -> m.close(m.tabs.random(random))
                    5 -> m.create()
                    6 -> m.leave(m.tabs.random(random), random.nextInt(2))
                    else -> m.current.edit(TextFieldValue(m.current.value.text + "x", TextRange(random.nextInt(m.current.value.text.length + 2))))
                }
                for (view in 0..if (m.split) 1 else 0) {
                    assertTrue(m.shownIn(view) in m.tabsOf(view))
                    for (tab in m.tabsOf(view)) m.caretOf(tab, view)?.let { assertTrue(it.max <= tab.value.text.length) }
                }
                assertEquals(m.tabs.toSet(), (m.tabsOf(0) + if (m.split) m.tabsOf(1) else emptyList()).toSet())
                if (!m.split) assertEquals(0, m.view)
            }
        }
    }
}
