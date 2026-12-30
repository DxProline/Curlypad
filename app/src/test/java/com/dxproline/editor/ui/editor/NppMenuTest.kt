package com.dxproline.editor.ui.editor

import java.io.File
import com.dxproline.editor.lines.EditMenu
import org.junit.Assert.*
import org.junit.Test

class NppMenuTest {
    private val menus = NppMenu.parse(File("src/main/res/raw/npp_menu.txt").readText())

    @Test fun hasTheDesktopMenuBar() {
        assertEquals(listOf("File", "Edit", "Search", "View", "Encoding", "Language", "Settings",
            "Tools", "Macro", "Run", "Plugins", "Window", "?"), menus.map { it.label }.take(13))
        val view = menus.first { it.label == "View" }.children!!
        assertTrue(view.first { it.label == "Zoom" }.children!!.size > 3)
        assertTrue(view.last().children == null)
    }

    @Test fun aPhoneGetsOnlyWhatItCanUse() {
        fun paths(items: List<NppMenu>, path: String): List<String> = items.flatMap { if (it.children != null) paths(it.children, path + it.label + "/") else listOf(path + it.label) }
        val all = menus.take(13)
        val phone = NppMenu.fitting(all, large = false)
        val large = NppMenu.fitting(all, large = true)
        fun gone(from: List<NppMenu>, to: List<NppMenu>) = paths(from, "").filterNot { it.endsWith("/-") }.toSet() - paths(to, "").toSet()
        assertEquals(gone(all, phone).joinToString("\n"), 41, gone(all, phone).size)
        assertEquals(gone(large, phone).joinToString("\n"), 6, gone(large, phone).size)
        assertTrue("Plugins has nothing left", phone.none { it.label == "Plugins" })
        // Every entry that is left does something, and no line stands at an edge or next to another one.
        fun walk(items: List<NppMenu>, path: List<String>) {
            assertTrue(path.toString(), items.isNotEmpty() && !items.first().separator && !items.last().separator)
            assertTrue(path.toString(), items.zipWithNext().none { (a, b) -> a.separator && b.separator })
            for (item in items) if (item.children != null) walk(item.children, path + item.label)
                else if (!item.separator) assertNotNull(item.label, NppMenu.command(path + item.label))
        }
        val own = NppMenu.withPlugins(phone)
        assertEquals(listOf("Run", "Plugins", "Window"), own.map { it.label }.takeLast(4).take(3))
        assertEquals(1, NppMenu.withPlugins(all).count { it.label == "Plugins" })
        assertEquals(listOf("Plugins", "WakaTime"), (NppMenu.withPlugins(phone, true) - own.toSet()).map { it.label }.filter { it != "Run" })
        assertEquals(listOf("Run Code", "Stop Code", "Output", "-", "Run..."), own.first { it.label == "Run" }.children!!.map { it.label })
        val run = own.first { it.label == "Run" }
        fun left(runs: Boolean, running: Boolean) = NppMenu.withRun(run, runs, running).children!!.map { it.label }
        assertEquals(listOf("Run Code", "Stop Code", "Output", "-", "Run..."), left(true, false))
        assertEquals(listOf("Output", "-", "Run..."), left(false, false))
        assertEquals(listOf("Stop Code", "Output", "-", "Run..."), left(false, true))
        for (menu in own + large) if (menu.command == null) walk(menu.children!!, listOf(menu.label))
        for (path in paths(phone, "")) for (part in path.split("/")) assertFalse(part, Regex("Ctrl|Alt\\+|Shift[:+]|Mouse|Windows$").containsMatchIn(NppMenu.shown(part)))
        for (menu in phone) assertFalse(menu.shown, "Window" in menu.shown || "?" in menu.shown)
    }

    @Test fun everyWorkingCommandHasItsMenuEntry() {
        val found = mutableSetOf<String>()
        fun walk(items: List<NppMenu>, path: List<String>) {
            items.forEach { item ->
                val here = path + item.label
                if (item.children != null) walk(item.children, here) else NppMenu.command(here)?.let(found::add)
            }
        }
        walk(menus, emptyList())
        assertEquals(setOf("New", "Open", "Save", "Save As", "Save a Copy As", "Save All", "Reload from Disk",
            "Delete", "Begin/End Select", "Close", "Close All", "Go to", "Summary", "Undo", "Redo", "Cut", "Copy", "Paste", "Select all",
            "Duplicate", "Find", "Indent guide", "Zoom +", "Zoom -", "Zoom 0", "About", "Rename", "Recent Window",
            "Copy path", "Copy name", "Copy folder", "Copy all names", "Copy all paths", "Preferences",
            "Replace", "Mark", "Find Next", "Find Previous", "Select and Find Next", "Select and Find Previous", "Volatile Next",
            "Volatile Previous", "Incremental Search", "Search Results", "Next Result", "Previous Result",
            "Date short", "Date long", "Brace", "In braces",
            "Fold All", "Unfold All", "Fold Current Level", "Unfold Current Level",
            "Word wrap", "Hide Lines", "RTL", "LTR", "Split Lines", "Date custom",
            "Select Column", "Column Mode", "Column Editor", "Undo Multi-select", "Skip Multi-select",
            "Add Folder", "Folder of File", "Explorer", "Default Viewer", "Recycle", "Load Session", "Save Session", "Print", "Exit", "Open Selected", "Explore Selected",
            "Search on Internet", "Search Engine", "Find in Files", "Folder as Workspace", "Monitoring", "Firefox", "Chrome", "Edge",
            "Character Panel", "Clipboard History", "Document Map", "Document List", "Function List", "Windows", "Project Panel 1", "Project Panel 2", "Project Panel 3",
            "Function Completion", "Word Completion", "Parameters Hint", "Previous Hint", "Next Hint", "Paste HTML", "Copy Binary", "Cut Binary", "Paste Binary", "Redact", "Characters in Range",
            "Start Recording", "Stop Recording", "Playback", "Save Macro", "Multi Macro", "Run", "Npp Home", "Npp Project", "Npp Manual", "Npp Forum", "Debug Info",
            "Style Configurator", "Shortcut Mapper", "Import Theme", "User Languages", "Npp Languages",
            "Other View", "Move to Other View", "Clone to Other View", "Sync Zoom", "Sync Vertical", "Sync Horizontal"), found.filterNot { '/' in it && it != "Begin/End Select" }.toSet())
        // All languages except of the JavaScript inside a page, and User-Defined.
        assertEquals(95, found.count { it.startsWith(NppMenu.LANGUAGE) })
        assertEquals(48, found.count { it.startsWith("Search/") })
        assertEquals(EditMenu.labels.map { NppMenu.EDIT + it }.toSet(), found.filter { it.startsWith(NppMenu.EDIT) && it.removePrefix(NppMenu.EDIT) in EditMenu.labels }.toSet())
        assertEquals(24, found.count { it.startsWith(NppMenu.TAB) })
        assertEquals(5, found.count { it.startsWith(NppMenu.CLOSE) })
        assertEquals(10, found.count { it.startsWith(NppMenu.SORT) })
        assertEquals(16, found.count { it.startsWith(NppMenu.FOLD_LEVEL) || it.startsWith(NppMenu.UNFOLD_LEVEL) })
    }

    /** An entry works, or it says why it cannot, or it still waits. The number of the last ones may only fall. */
    @Test fun waitingEntriesAreCounted() {
        val waiting = ArrayList<String>()
        fun walk(items: List<NppMenu>, path: List<String>): Unit = items.forEach { item ->
            val here = path + item.label
            if (item.children != null) walk(item.children, here)
            else if (!item.separator && NppMenu.command(here) == null && NppMenu.reason(here) == null) waiting += here.joinToString("/")
        }
        walk(menus.take(13), emptyList())
        assertEquals(waiting.joinToString("\n"), WAITING, waiting.size)
    }

    private companion object { const val WAITING = 0 }

    @Test fun closedFilesStandAboveExit() {
        val file = menus.first { it.label == "File" }
        assertSame(file, NppMenu.withRecent(file, emptyList()))
        val labels = NppMenu.withRecent(file, listOf("a.txt", "b.py")).children!!.map { it.label }
        assertEquals(listOf("-", "1: a.txt", "2: b.py", "Restore Recent Closed File", "Open All Recent Files",
            "Empty Recent Files List", "-", "Exit"), labels.takeLast(8))
        assertEquals(file.children!!.size + 6, labels.size)
    }

    @Test fun menuOfATabUsesOnlyWorkingCommands() {
        val known = mutableSetOf<String>()
        fun walk(items: List<NppMenu>, path: List<String>) = items.forEach { item -> walkOne(item, path, known) }
        walk(menus, emptyList())
        fun commands(menu: NppMenu): List<String> = menu.children?.flatMap(::commands) ?: listOfNotNull(menu.command)
        assertEquals(emptyList<String>(), commands(NppMenu.ofTab(false)) - known - "Pin")
        assertEquals("Unpin Tab", NppMenu.ofTab(true).children!![2].label)
    }

    private fun walkOne(item: NppMenu, path: List<String>, known: MutableSet<String>) {
        if (item.children != null) item.children.forEach { walkOne(it, path + item.label, known) }
        else NppMenu.command(path + item.label)?.let(known::add)
    }
}
