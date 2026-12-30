package com.dxproline.editor.functionlist

import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.storage.FolderItem
import com.dxproline.editor.editor.DocumentManager
import com.dxproline.editor.editor.ProjectPanel
import com.dxproline.editor.utils.CharacterRow
import com.dxproline.editor.utils.readablePath
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class PanelsTest {
    /** Names in the order of the text, a member stands behind its class with a dot. */
    private fun outline(language: String, text: String) = Outline.of(text, language)!!.entries.let { all ->
        all.map { (if (it.owner >= 0) all[it.owner].name + "." else "") + it.name.also { name -> assertTrue(text.startsWith(name, it.offset)) } }
    }

    @Test fun functionsBelongToTheirClasses() {
        assertEquals(listOf("A", "A.run", "A.B", "B.go", "A.end", "C", "C.last"), outline("java",
            "class A {\n  void run() {\n  }\n  class B\n  {\n    int go() {\n    }\n  }\n  void end() {\n  }\n}\nclass C {\n  void last() {\n  }\n}\n"))
        assertEquals(listOf("K", "K.one", "K.two", "alone"), outline("python", "class K:\n    def one(self):\n        pass\n    def two(self):\n        pass\n\ndef alone():\n    pass\n"))
    }

    @Test fun otherLanguagesHaveTheirRules() {
        val samples = mapOf(
            "go" to ("// func no()\nfunc main() {\n}\nfunc (s *T) Do(x int) {\n}\ntype T struct {\n}" to "main Do T"),
            "rust" to ("pub struct P {\n}\nimpl P {\n    pub fn new() -> P {\n    }\n}\nasync fn go() {\n}" to "P P P.new go"),
            "swift" to ("class A {\n  func b() {\n  }\n}" to "A A.b"), "ruby" to ("class A\n  def b?\n  end\nend\ndef self.c; end" to "A A.b? self.c"),
            "perl" to ("package My::P;\nsub run {\n}" to "My::P run"), "lua" to ("function a.b()\nend\nlocal c = function() end" to "a.b c"),
            "pascal" to ("procedure TForm.Click(Sender: TObject);\nfunction Sum: Integer;" to "TForm.Click Sum"),
            "vb" to ("Public Class A\n  Private Sub B()\n  End Sub\nEnd Class" to "A A.B"), "powershell" to ("function Get-It {\n}" to "Get-It"),
            "batch" to ("@echo off\n:start\n:: note\ngoto start" to "start"), "toml" to ("[a.b]\nx=1\n[[c]]" to "a.b c"),
            "latex" to ("\\section{Intro}\n\\subsection*{More}" to "Intro More"), "css" to (".a, #b {\n  color: red;\n}\n@media x {\n}" to ".a, #b"),
            "erlang" to ("run(X) -> X." to "run"), "r" to ("f <- function(x) x" to "f"), "vhdl" to ("entity Adder is" to "Adder"),
            "xml" to ("<!-- <b name=\"No\"/> --><a><b name=\"One\"/><c x='1' id='Two'></c></a>" to "One Two"), "kotlin" to ("class A {\n fun b() = 1\n}" to "A b"),
        )
        for ((language, sample) in samples) assertEquals(language, sample.second, outline(language, sample.first).joinToString(" ").replace(", ", ", "))
        assertNull(Outline.of("text", "normal"))
        assertEquals(1, Outline.of("fun a() = 1\nfun b() = 2", "kotlin")!!.at(20))
        assertEquals(-1, Outline.of("\nfun a() = 1", "kotlin")!!.at(0))
    }

    @Test fun projectStaysReadable() = runBlocking {
        val panel = ProjectPanel(1)
        panel.addProject("p")
        assertFalse(panel.addTree(panel.projects[0], FolderItem("0", "Root", true)) { at -> listOf(FolderItem("f$at", "x.txt"), FolderItem("${at.toInt() + 1}", "d", true)) })
        var last = panel.projects[0]
        while (true) last = last.children.firstOrNull { it.kind == ProjectPanel.Kind.FOLDER } ?: break
        assertEquals("x.txt", last.children.single().name)
        assertNull(panel.addFolder(last))
        val copy = ProjectPanel(2)
        copy.restore(panel.state())
        assertEquals(panel.files(), copy.files())
        assertTrue(copy.files().size > 40)
        val path = "content://com.android.externalstorage.documents/"
        copy.clear()
        copy.addProject("p")
        copy.addFiles(copy.projects[0], listOf(path + "document/primary%3ADocs%2Fa.txt", path + "tree/primary%3ADocs/document/primary%3ADocs%2Fa.txt"))
        assertEquals(1, copy.files().size)
    }

    @Test fun projectKeepsItsTree() = runBlocking {
        val panel = ProjectPanel(2)
        panel.addProject("My <Project> & \"more\"")
        val project = panel.projects.single()
        val folder = panel.addFolder(project, "Src")!!
        val base = "content://com.android.externalstorage.documents/document/primary%3A"
        panel.addFiles(folder, listOf(base + "a.txt", base + "b.txt", base + "a.txt"))
        assertEquals(listOf("a.txt", "b.txt"), folder.children.map { it.name })
        assertTrue(panel.addTree(project, FolderItem("root", "Root", true)) { at ->
            if (at == "root") listOf(FolderItem("f", "f.py"), FolderItem("sub", "sub", true), FolderItem("x", ".git", true)) else if (at == "sub") listOf(FolderItem("g", "g.py")) else error(at)
        })
        assertEquals(listOf("My <Project> & \"more\"", "Src", "a.txt", "b.txt", "sub", "f.py"), panel.rows.map { it.node.name })
        val last = panel.rows.first { it.node.name == "b.txt" }
        assertFalse(panel.canMove(last, 1))
        panel.move(last, -1)
        assertEquals(listOf("b.txt", "a.txt"), folder.children.map { it.name })
        val copy = ProjectPanel(1)
        copy.restore(panel.state())
        assertTrue(copy.modified)
        assertEquals(panel.write(), copy.write())
        assertEquals(listOf(base + "b.txt", base + "a.txt", "g", "f"), copy.files())
        assertFalse(copy.read("<html/>"))
        assertFalse(copy.read("nothing"))
        assertEquals("a wrong file changes nothing", 1, copy.projects.size)
        copy.remove(copy.rows.first())
        assertTrue(copy.rows.isEmpty())
        assertTrue(copy.read("<NotepadPlus>\r\n</NotepadPlus>"))
        assertTrue(copy.read("""<NotepadPlus><Project name="p"><File name="C:\dir\x.txt"/></Project></NotepadPlus>"""))
        assertEquals("x.txt", copy.projects[0].children[0].name)
        assertEquals("Project Panel 2", readablePath(panel.address))
    }

    @Test fun charactersOfTheEncoding() {
        val rows = CharacterRow.table(FileEncoding.UTF8)
        assertEquals(256, rows.size)
        assertEquals(listOf("41", "A", "", "&#65;", "&#x41;"), with(rows[65]) { listOf(hex, shown, htmlName, decimal, hexadecimal) })
        assertEquals(listOf("ESC", ""), with(rows[27]) { listOf(shown, decimal) })
        assertEquals("&Scaron;", rows[0x8A].htmlName)
        assertEquals("Š", rows[0x8A].text)
        assertEquals("&NewLine;", rows[10].htmlName)
        assertEquals("NBSP", rows[160].shown)
        val cyrillic = FileEncoding.entries.first { it.charsetName == "windows-1251" }
        assertEquals("Ж", CharacterRow.table(cyrillic)[0xC6].text)
    }

    @Test fun clipboardHistoryHasLimits() {
        val manager = DocumentManager()
        manager.keepClip("")
        listOf("a", "b", "a").forEach(manager::keepClip)
        assertEquals(listOf("a", "b"), manager.clips)
        repeat(80) { manager.keepClip("n$it") }
        assertEquals(50, manager.clips.size)
        manager.keepClip("x".repeat(3_000_000))
        assertEquals(1, manager.clips.size)
    }
}
