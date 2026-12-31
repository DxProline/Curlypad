package com.dxproline.editor.ui.editor

import com.dxproline.editor.autocomplete.*
import com.dxproline.editor.columns.Rectangle
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.storage.FolderItem
import com.dxproline.editor.data.storage.SessionFile
import com.dxproline.editor.editor.ProjectPanel
import com.dxproline.editor.editor.Workspace
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SmallFaultsTest {
    private fun typed(text: String, at: Int, vararg pieces: String): String {
        val tab = Document("x", "normal", text)
        tab.select(Rectangle(0, at, 1, at), 4)
        for (piece in pieces) assertTrue(tab.multiType(piece, 4))
        return tab.value.text
    }

    @Test fun accentTypedAfterItsLetterInAColumn() {
        assertEquals("c\u030Cx\nc\u030Cx", typed("\n", 0, "c", "\u030C", "x"))
        assertEquals("abc\u030Cxd\nabc\u030Cxd", typed("abd\nabd", 2, "c", "\u030C", "x"))
        // At the start of a line it has no letter, so it takes a column of its own.
        assertEquals("\u030Cx\n\u030Cx", typed("\n", 0, "\u030C", "x"))
        assertEquals("\t\u030Cx\n\t\u030Cx", typed("\t\n\t", 4, "\u030C", "x"))
    }

    @Test fun sessionKeepsWhiteSpaceInNames() {
        val name = "a\tb\r\nc d"
        assertEquals(name, SessionFile.read(SessionFile.write(SessionFile.Content(listOf(SessionFile.Tab(name)), 0)))!!.tabs.single().uri)
    }

    @Test fun functionAfterAnEmojiAndAroundALambda() {
        val index = CompletionIndex(Dictionary("cpp", Environment(terminal = ';'),
            listOf("f", "foo").map { Keyword(it, true, listOf(Signature("int", "", listOf("x", "y")))) }))
        assertEquals(2, index.suggest("❤️fo", 4).from)
        fun active(text: String) = index.hint(text, text.length)?.let { it.function to it.hints.single().active }
        assertEquals("foo" to "x", active("❤️foo("))
        assertEquals("f" to "y", active("f([]{ a; b; }, "))
        assertEquals("foo" to "y", active("f([]{ a; foo(1, "))
        // The next statement of the lambda, or the one after a call that was not finished.
        assertNull(active("f([]{ a; "))
        assertNull(active("f(1; "))
        assertNull(active("void m() { f(1; "))
        assertEquals("f" to "x", active("void m() { a; f("))
        assertNull(active("void m() { a; } b"))
    }

    @Test fun projectNameKeepsItsTab() {
        val panel = ProjectPanel(1).apply { addProject("a\tb & \"c\"") }
        assertEquals("a\tb & \"c\"", ProjectPanel(1).apply { restore(panel.state()) }.projects.single().name)
    }

    @Test fun removedFolderTakesTheLocatedFileAlong() = runBlocking {
        val (a, b) = listOf("a", "b").map { FolderItem("content://p/document/$it", it, true) }
        val file = FolderItem("content://p/document/a%2Fx", "x")
        val workspace = Workspace { if (it == a.uri) listOf(file) else emptyList() }
        workspace.add(a)
        workspace.add(b)
        workspace.locate(file.uri)
        workspace.remove(b)
        assertEquals(file.uri, workspace.located)
        // The list scrolls to the same file again.
        val before = workspace.locations
        workspace.locate(file.uri)
        assertEquals(before + 1, workspace.locations)
        workspace.add(b)
        workspace.remove(a)
        assertNull(workspace.located)
    }
}
