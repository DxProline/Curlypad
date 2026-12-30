package com.dxproline.editor.data

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.repository.FileRepository
import com.dxproline.editor.data.storage.*
import com.dxproline.editor.editor.*
import com.dxproline.editor.search.SearchMode
import com.dxproline.editor.ui.editor.LineIndex
import com.dxproline.editor.ui.editor.pathAt
import com.dxproline.editor.ui.editor.printRows
import com.dxproline.editor.utils.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.net.URLEncoder

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
/** Folders, sessions and printing. The storage in memory names documents by their path, as the storage of a phone does. */
class FoldersTest {
    private val tree = "content://com.android.externalstorage.documents/tree/primary%3ADocs/document/"
    private fun address(path: String) = tree + URLEncoder.encode("primary:Docs$path", "UTF-8").replace("+", "%20")

    private inner class Disk : FileStorage {
        val files = sortedMapOf<String, ByteArray>()
        val refused = HashSet<String>()
        var writes = 0
        fun put(path: String, text: String) { files[address(path)] = text.toByteArray() }
        fun text(path: String) = String(files.getValue(address(path)))
        private fun path(uri: String) = documentPath(uri)!!.second
        override fun children(folder: String): List<FolderItem> {
            if (folder in refused) throw IOException()
            val base = path(folder) + "/"
            return files.keys.asSequence().map(::path).filter { it.startsWith(base) }.map { it.removePrefix(base) }.map { it.substringBefore('/') to ('/' in it) }.distinct()
                .map { (name, folder) -> FolderItem(address(base.removePrefix("primary:Docs") + name), name, folder) }.toList()
        }
        override fun metadata(uri: String) = FileMetadata(uri, path(uri).substringAfterLast('/'), (files[uri] ?: throw FileNotFoundException()).size.toLong(), canWrite = true, lastModified = 1)
        override fun openRead(uri: String) = (files[uri] ?: throw FileNotFoundException()).inputStream()
        override fun write(uri: String, bytes: ByteArray) {
            writes++
            files[uri] = bytes
        }
        override fun retainAccess(file: FileMetadata) {}
        override fun canStillWrite(uri: String) = true
    }

    private val disk = Disk()
    private val repository = FileRepository(disk)
    private val manager = DocumentManager()
    private val old = ArrayList<String>()
    private val engine = FolderSearch(disk, repository, manager) { _, name, content, _ -> old += name + ":" + String(content) }
    private val root = FolderItem(address(""), "Docs", folder = true)
    private val search = manager.search

    private fun fill() {
        disk.put("/a.txt", "one\r\ncat Cat\r\n")
        disk.put("/sub/b.py", "cat = 1")
        disk.put("/sub/deep/c.txt", "x\ncat")
        disk.put("/.git/d.txt", "cat")
        disk.files[address("/e.bin")] = byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 99, 97, 116)
        search.folder = root
        search.needle = "cat"
    }
    private fun find(replace: Boolean = false) = runBlocking { search.inFiles(engine, replace) }
    private val found get() = search.reports[0].files.associate { it.name.removePrefix("/storage/emulated/0/Docs/") to it.count }

    @Test fun oneFileHasTwoAddresses() {
        val picked = "content://com.android.externalstorage.documents/document/primary%3ADocs%2Fa.txt"
        assertTrue(sameFile(picked, address("/a.txt")))
        assertFalse(sameFile(picked, address("/b.txt")))
        assertFalse(sameFile("content://other/document/primary%3ADocs%2Fa.txt", picked))
        assertEquals("/storage/emulated/0/Docs/a.txt", readablePath(address("/a.txt")))
        fill()
        runBlocking { manager.open(listOf(picked), object : Any() { val r = FileRepository(object : FileStorage by disk {
            override fun openRead(uri: String) = disk.openRead(address("/a.txt"))
            override fun metadata(uri: String) = disk.metadata(address("/a.txt")).copy(uri = uri)
        }) }.r) }
        runBlocking { manager.open(listOf(address("/a.txt")), repository) }
        assertEquals(1, manager.tabs.size)
    }

    @Test fun anOpenedFileKeepsItsLineEndings() {
        disk.put("/w.txt", "ab\r\ncd\r\n")
        disk.put("/u.txt", "ab\ncd\n")
        for ((name, newline) in listOf("/w.txt" to "\r\n", "/u.txt" to "\n")) {
            runBlocking { manager.open(listOf(address(name)), repository) }
            val tab = manager.current
            assertEquals(newline, tab.defaultNewline)
            assertEquals(newline, com.dxproline.editor.data.model.Document.restore(tab.state().copy(defaultNewline = "?")).defaultNewline)
        }
    }

    @Test fun findsInFilesWithFilters() {
        fill()
        find()
        assertEquals(mapOf("a.txt" to 2, "sub/b.py" to 1, "sub/deep/c.txt" to 1), found)
        assertTrue(search.status!!.hint!!, "1 file is no text" in search.status!!.hint!!)
        assertEquals(2, search.reports[0].files[0].lines.single().number)
        search.hiddenFolders = true
        search.filters = "*.txt"
        search.matchCase = true
        find()
        assertEquals(mapOf("a.txt" to 1, "sub/deep/c.txt" to 1, ".git/d.txt" to 1), found)
        search.subfolders = false
        find()
        assertEquals(mapOf("a.txt" to 1), found)
        search.mode = SearchMode.REGEX
        search.needle = "("
        find()
        assertTrue("Invalid" in search.status!!.text)
        search.mode = SearchMode.NORMAL
        search.needle = "cat"
        search.filters = "!"
        find()
        assertTrue("filters" in search.status!!.text)
    }

    @Test fun foundPlaceOpensItsFile() {
        fill()
        find()
        val report = search.reports[0]
        val file = report.files.first { it.name.endsWith("a.txt") }
        assertFalse("it is not open yet", search.visit(report, file, 1))
        runBlocking { manager.open(listOf(file.uri!!), repository) }
        assertTrue(search.visit(report, file, 1))
        assertEquals(TextRange(9, 12), manager.current.value.selection)
        manager.current.edit(TextFieldValue("12" + manager.current.value.text))
        search.visit(report, file, 1)
        assertEquals("the place follows later edits", TextRange(11, 14), manager.current.value.selection)
        // The file became another one since the search.
        val other = report.files.first { it.name.endsWith("c.txt") }
        disk.put("/sub/deep/c.txt", "longer\nabc\ncat")
        runBlocking { manager.open(listOf(other.uri!!), repository) }
        assertTrue(search.visit(report, other, 0))
        assertEquals(TextRange(7), manager.current.value.selection)
    }

    @Test fun replacesInFilesAndKeepsTheOldContent() {
        fill()
        runBlocking { manager.open(listOf(address("/a.txt")), repository) }
        val tab = manager.current
        tab.edit(TextFieldValue("unsaved cat"))
        search.replacement = "dog"
        find(replace = true)
        assertEquals("unsaved dog", tab.value.text)
        assertEquals("the open file is not written", "one\r\ncat Cat\r\n", disk.text("/a.txt"))
        assertEquals("dog = 1", disk.text("/sub/b.py"))
        assertEquals("x\ndog", disk.text("/sub/deep/c.txt"))
        assertEquals("cat", disk.text("/.git/d.txt"))
        assertEquals(setOf("b.py:cat = 1", "c.txt:x\ncat"), old.toSet())
        assertTrue(search.status!!.text, "3 occurrences were replaced in 3 files" in search.status!!.text)
        assertTrue("changed only in the editor" in search.status!!.hint!!)
        tab.undo()
        assertEquals("unsaved cat", tab.value.text)
    }

    @Test fun aTabWithAnotherFileIsNotReplaced() {
        fill()
        disk.put("/other.md", "unsaved cat")
        runBlocking { manager.open(listOf(address("/a.txt")), repository) }
        val tab = manager.current
        tab.edit(TextFieldValue("cat"))
        val request = FolderSearch.Request(root.uri, com.dxproline.editor.search.SearchQuery("cat"), "*.txt", subfolders = false, hidden = false, replacement = "\uD83D\uDE00")
        val moved = runBlocking { engine.run(request, { false }) { tab.refresh(tab.file!!.copy(uri = address("/other.md"))) } }
        assertEquals("cat", tab.value.text)
        assertEquals(1, moved.refused.size)
        // The caret does not stay in the middle of a character.
        tab.refresh(tab.file!!.copy(uri = address("/a.txt")))
        tab.edit(TextFieldValue("cat", TextRange(1)))
        runBlocking { engine.run(request, { false }) {} }
        assertEquals(TextFieldValue("\uD83D\uDE00", TextRange(2)), tab.value)
    }

    @Test fun workspaceForgetsRemovedFoldersAndCycles() = runBlocking {
        val asked = ArrayList<String>()
        val space = Workspace { asked += it; listOf(FolderItem("a", "a", true)) }
        val a = FolderItem("a", "a", true)
        space.add(a)
        assertEquals(1, space.rows.size)
        space.remove(a)
        asked.clear()
        space.refresh()
        assertEquals(0, asked.size)
    }

    @Test fun fileChangedMeanwhileIsNotReplaced() {
        fill()
        val careless = FolderSearch(disk, FileRepository(object : FileStorage by disk {
            var reads = 0
            override fun openRead(uri: String): java.io.InputStream {
                // Another app writes between the search and the replacement.
                if (uri == address("/sub/b.py") && ++reads == 2) disk.put("/sub/b.py", "foreign cat")
                return disk.openRead(uri)
            }
        }), manager)
        search.replacement = "dog"
        runBlocking { search.inFiles(careless, replace = true) }
        assertEquals("foreign cat", disk.text("/sub/b.py"))
        assertTrue(search.status!!.hint!!, "sub/b.py" in search.status!!.hint!!)
        assertEquals("x\ndog", disk.text("/sub/deep/c.txt"))
    }

    @Test fun workspaceUnfoldsLocatesAndFindsPaths() = runBlocking {
        fill()
        val workspace = Workspace(disk::children)
        assertTrue(workspace.add(root))
        assertFalse(workspace.add(root))
        fun shown() = workspace.rows.map { "  ".repeat(it.depth) + it.item.name }
        assertEquals(listOf("Docs", "  .git", "  sub", "  a.txt", "  e.bin"), shown())
        assertEquals("c.txt", workspace.locate(address("/sub/deep/c.txt"))!!.name)
        assertEquals(listOf("Docs", "  .git", "  sub", "    deep", "      c.txt", "    b.py", "  a.txt", "  e.bin"), shown())
        disk.put("/sub/new.txt", "")
        workspace.refresh()
        assertTrue("    new.txt" in shown())
        workspace.foldAll()
        assertEquals(listOf("Docs"), shown())
        workspace.unfoldAll()
        assertTrue("    d.txt" in shown())
        assertNull(workspace.locate("content://com.android.externalstorage.documents/document/primary%3ADocs2%2Fa.txt"))
        val from = address("/sub/b.py")
        assertEquals("c.txt", workspace.find("deep\\c.txt", from)!!.name)
        assertEquals("a.txt", workspace.find("../A.TXT", from)!!.name)
        assertEquals("b.py", workspace.find("\"/storage/emulated/0/Docs/sub/b.py\"", null)!!.name)
        assertEquals("sub", workspace.folderOf(from)!!.name)
        assertNull(workspace.find("../../other.txt", from))
        disk.refused += root.uri
        workspace.toggle(root)
        workspace.toggle(root)
        assertTrue(workspace.rows.single().failed)
        workspace.remove(root)
        assertTrue(workspace.rows.isEmpty())
    }

    @Test fun sessionGoesThroughTheFormatOfTheDesktop() {
        val tabs = listOf(SessionFile.Tab(address("/a & <b>\".txt"), "Python", 3, 7, 2, 5, listOf(4, 1), listOf(9), readOnly = true, rightToLeft = true, pinned = true, color = 3),
            SessionFile.Tab(address("/c.txt")))
        val back = SessionFile.read(SessionFile.write(SessionFile.Content(tabs, 1)))!!
        assertEquals(1, back.active)
        with(back.tabs[0]) {
            assertEquals(tabs[0].uri, uri)
            assertEquals(listOf("Python", 3, 7, 2, 5, listOf(1, 4), listOf(9), true, true, true, 3), listOf(language, start, end, firstLine, xOffset, marks, folds, readOnly, rightToLeft, pinned, color))
        }
        assertEquals(0, back.tabs[1].color)
        val two = SessionFile.read(SessionFile.write(SessionFile.Content(tabs, 0, tabs.drop(1), 0, 1)))!!
        assertEquals(listOf(2, 1, 1), listOf(two.tabs.size, two.second.size, two.view))
        assertEquals(tabs[1].uri, two.second.single().uri)
        val desktop = SessionFile.read("""<?xml version="1.0" encoding="UTF-8" ?><NotepadPlus><Session activeView="0"><mainView activeIndex="7">
            <File startPos="-5" lang="None (Normal Text)" filename="C:\a.txt" tabColourId="-1"><Mark line="x"/></File></mainView><subView activeIndex="0"/></Session></NotepadPlus>""")!!
        assertEquals("C:\\a.txt", desktop.tabs.single().uri)
        assertEquals(0, desktop.active)
        assertNull(SessionFile.read("<html/>"))
        assertNull(SessionFile.read("no xml"))
    }

    @Test fun printedRowsAndPaths() {
        val rows = printRows(LineIndex("abcdefg\n\n\tab\n🚀🚀🚀🚀"), 3, 2)
        assertEquals(listOf("0:abc", "0:def", "0:g", "1:", "2:\ta", "2:b", "3:🚀🚀🚀", "3:🚀"), rows.map { "${it.line}:" + "abcdefg\n\n\tab\n🚀🚀🚀🚀".substring(it.start, it.end) })
        assertEquals(listOf(true, false, false, true, true, false, true, false), rows.map { it.first })
        val text = "see (sub/b.py), or \"C:\\x y\"."
        assertEquals("sub/b.py", pathAt(text, 8, 8))
        assertEquals("C:\\x y", pathAt(text, 20, 26))
        val settings = Settings()
        assertEquals("https://www.google.com/search?q=a+%26+%C5%BE", settings.searchFor("a & ž"))
        settings.searchEngine = SearchEngine.OWN
        settings.ownSearch = "https://x.cz/$(CURRENT_WORD)"
        assertEquals("https://x.cz/a", settings.searchFor("a"))
        settings.ownSearch = "calc.exe"
        assertTrue(settings.searchFor("a").startsWith("https://www.google.com"))
    }

    @Test fun monitoredFileShowsItsEnd() {
        val tab = com.dxproline.editor.data.model.Document("a.log", "Text", "one\n", FileMetadata(address("/a.log"), "a.log"))
        tab.monitoring = true
        tab.edit(TextFieldValue("typed"))
        assertEquals("one\n", tab.value.text)
        tab.follow(com.dxproline.editor.data.model.DecodedText("one\ntwo\n"), tab.file!!)
        assertEquals("one\ntwo\n", tab.value.text)
        assertEquals(TextRange(8), tab.value.selection)
        tab.monitoring = false
        assertFalse(tab.canUndo)
        assertFalse(tab.modified)
    }
}
