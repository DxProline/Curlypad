package com.dxproline.editor.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.LineEnding
import com.dxproline.editor.lines.EditMenu
import com.dxproline.editor.syntax.Languages

/** One entry of the menu tree in res/raw/npp_menu.txt, converted from Notepad_plus.rc. */
internal class NppMenu(val label: String, val children: List<NppMenu>? = null, val command: String? = null) {
    val separator get() = label == "-"
    /** Without the keys and names of Windows. The label stays the name of the command. */
    val shown get() = if (complete) label else shownNames[label] ?: label

    companion object {
        /** The whole menu of the desktop with its keys. Only tests use it now, a phone gets what makes sense there. */
        var complete by mutableStateOf(false)

        /** [large] is a screen with room for two views next to each other. */
        fun fitting(menus: List<NppMenu>, large: Boolean): List<NppMenu> {
            if (complete) return menus
            fun keep(items: List<NppMenu>, path: String): List<NppMenu> {
                val left = items.mapNotNull { item ->
                    val here = path + item.label
                    if (item.separator) item
                    else if (here in computerOnly || here in reasons || !large && here in twoViews) null
                    else if (item.children == null) item
                    else keep(item.children, "$here/").takeIf { it.isNotEmpty() }?.let { NppMenu(item.label, it) }
                }
                // No line at an edge and never two of them together.
                return left.filterIndexed { i, item -> !item.separator || i > 0 && !left[i - 1].separator && left.drop(i).any { !it.separator } }
            }
            return keep(menus, "")
        }

        private val computerOnly = setOf("?/Notepad++ Home", "?/Notepad++ Project Page", "?/Notepad++ Community (Forum)", "?/Notepad++ Online User Manual",
            "Settings/Shortcut Mapper...", "View/Post-It", "File/Print Now", "Search/Find (Volatile) Next", "Search/Find (Volatile) Previous") +
            listOf("1st", "2nd", "3rd", "4th", "5th", "6th", "7th", "8th", "9th").map { "View/Tab/$it Tab" }
        private val twoViews = setOf("View/Move/Clone Current Document", "View/Focus on Another View", "View/Synchronize Vertical Scrolling",
            "View/Synchronize Horizontal Scrolling", "View/Zoom/Synchronize Across Views")

        /** Depth is the number of leading tabs. A leading '>' opens a submenu, '-' is a separator. */
        fun parse(source: String): List<NppMenu> {
            val root = mutableListOf<NppMenu>()
            val open = ArrayDeque(listOf(root))
            source.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                val depth = line.takeWhile { it == '\t' }.length
                val text = line.substring(depth)
                while (open.size > depth + 1) open.removeLast()
                if (text.startsWith(">")) {
                    val children = mutableListOf<NppMenu>()
                    open.last().add(NppMenu(text.substring(1), children))
                    open.addLast(children)
                } else open.last().add(NppMenu(text))
            }
            return root
        }

        const val CHANGE_MACRO = "Modify Shortcut/Delete Macro..."
        const val CHANGE_COMMAND = "Modify Shortcut/Delete Command..."
        private val shownNames = mapOf("Zoom In (Ctrl+Mouse Wheel Up)" to "Zoom In", "Zoom Out (Ctrl+Mouse Wheel Down)" to "Zoom Out",
            "Redact Selection █ (Shift: ●)" to "Redact Selection █ (hold: ●)", "Read-Only in Notepad++" to "Read-Only",
            "Explorer" to "File Manager", "About Notepad++" to "About", "Window" to "Tabs", "Windows..." to "Documents...", "Recent Window" to "Recent Tab", "Search Results Window" to "Search Results", "?" to "Help",
            "Move to Recycle Bin" to "Delete File...", "Run..." to "Run App or Link...", "Monitoring (tail -f)" to "Monitoring", "Open in Default Viewer" to "Open in Another App...",
            "Notepad++ User Defined Languages Collection" to "More Languages (online)", "Open Containing Folder in Explorer" to "Open Containing Folder",
            CHANGE_MACRO to "Rename/Delete Macro...", CHANGE_COMMAND to "Rename/Delete Command...")
        fun shown(label: String) = NppMenu(label).shown

        const val RECENT = "Recent file "

        /** The File menu with the closed files above Exit, as lastRecentFileList.cpp in Notepad++ builds it. */
        fun withRecent(menu: NppMenu, names: List<String>): NppMenu {
            if (names.isEmpty()) return menu
            val children = menu.children.orEmpty()
            val at = children.indexOfLast { it.label == "Exit" }.let { if (it < 0) children.size else it }
            val added = names.mapIndexed { i, name -> NppMenu("${i + 1}: $name", command = RECENT + i) } +
                listOf("Restore Recent Closed File", "Open All Recent Files", "Empty Recent Files List").map { NppMenu(it, command = it) } +
                NppMenu("-")
            return NppMenu(menu.label, children.take(at) + added + children.drop(at))
        }

        /** The Macro or the Run menu with the saved ones and a way to change them. */
        fun withSaved(menu: NppMenu, commands: List<String>, change: String): NppMenu = if (commands.isEmpty()) menu else NppMenu(menu.label, menu.children.orEmpty() +
            NppMenu("-") + commands.map { NppMenu(it.substringAfter(": "), command = it) } + NppMenu("-") + NppMenu(change, command = change))

        /** The Settings menu with the window that Notepad++ does not have. */
        fun withAppearance(menu: NppMenu): NppMenu = NppMenu(menu.label, menu.children.orEmpty().flatMap { if (it.label == "Preferences...") listOf(it, NppMenu("Appearance...")) else listOf(it) })

        /**
         * What Notepad++ does not have: running the code in the Run menu, and the plugins of this app, those of Notepad++
         * do not run on Android. An entry with a command and without a menu opens its window at once. [wakaTime] tells whether it is installed.
         */
        fun withPlugins(menus: List<NppMenu>, wakaTime: Boolean = false): List<NppMenu> {
            val run = listOf("Run Code", "Stop Code", "Output", "-").map { NppMenu(it) }
            val own = listOfNotNull(NppMenu(PLUGINS, command = PLUGINS), if (wakaTime) NppMenu("WakaTime", command = "WakaTime") else null)
            return menus.flatMap { when (it.label) {
                "Run" -> listOf(NppMenu("Run", run + it.children.orEmpty()))
                PLUGINS -> emptyList()
                "Window" -> own + it
                else -> listOf(it)
            } }
        }
        /** Run Code and Stop Code are only for a language that can be run, but a running program can always be stopped. */
        fun runnable(name: String?, runs: Boolean, running: Boolean) = when (name) {
            "Run Code" -> runs
            "Stop Code" -> runs || running
            else -> true
        }
        fun withRun(menu: NppMenu, runs: Boolean, running: Boolean): NppMenu = NppMenu(menu.label, menu.children.orEmpty().filter { runnable(it.label, runs, running) })
        private const val PLUGINS = "Plugins"

        /** The Language menu with own languages at its end. */
        fun withLanguages(menu: NppMenu, names: List<String>): NppMenu =
            if (names.isEmpty()) menu else NppMenu(menu.label, menu.children.orEmpty() + names.map { NppMenu(it, command = LANGUAGE + it) })

        const val TOOLS = "Tools/"

        /** Entries that make no sense on a phone. They say why instead of doing nothing. */
        fun reason(path: List<String>): String? = reasons[path.joinToString("/")]

        private val reasons = buildMap {
            listOf("cmd", "PowerShell").forEach { put("File/Open Containing Folder/$it", "Android has no command line of Windows.") }
            put("View/Always on Top", "Android does not let an app stay above the others. Use the split screen of the phone instead.")
            listOf("Move to New Instance", "Open in New Instance").forEach {
                put("View/Move/Clone Current Document/$it", "On Android the app runs only once and all tabs are in one window.")
            }
            put("View/View Current File in/IE", "Internet Explorer does not exist for Android.")
            put("Edit/Read-Only Attribute in Windows", "This is an attribute of files in Windows. Android decides itself which files an app may change.")
            put("Edit/Auto-Completion/Path Completion", "Android shows an app only the files you choose, so there are no paths to offer.")
            put("Edit/Paste Special/Paste RTF Content", "The clipboard of Android does not hold RTF.")
            listOf("Settings/Import/Import plugin(s)...", "Plugins/Open Plugins Folder...").forEach {
                put(it, "Plugins of Notepad++ are DLL libraries for Windows. Android cannot run them.")
            }
            put("Settings/Edit Popup ContextMenu", "This edits contextMenu.xml of the Windows version. On Android the menu of a selected text belongs to the system.")
            put("Run/Validate shortcuts.xml", "This checks a file of the Windows version. Here the shortcuts are kept in the app and are always valid.")
            put("?/Command Line Arguments...", "Android starts apps without a command line. What the arguments of Notepad++ do is here in the menus: open files from any app with Open or Share, " +
                "a line or a position with Go to, a session with Load Session, a language in the Language menu, Read-Only and Monitoring in Edit and View.")
            put("?/Update Notepad++", "This private app has no updates on the internet. A new version is installed over the old one and your texts stay.")
            put("?/Set Updater Proxy...", "This private app has no updates on the internet, so it needs no proxy.")
            put("Language/User Defined Language/Open User Defined Language folder...",
                "Own languages are kept inside the app. Use Import and Export in Define your language.")
        }

        /** Entries this app can already perform. Everything else reports that it is not available. */
        fun command(path: List<String>): String? {
            val full = path.joinToString("/")
            if (path[0] == "Language" && Languages.ofMenu(path.last()) != null) return LANGUAGE + path.last()
            if (path[0] == "Encoding" && encodingOf(full) != null) return full
            if (full.startsWith(EDIT) && full.removePrefix(EDIT) in EditMenu.labels) return full
            if (full in ownNames) return ownNames[full]
            return commands[full] ?: full.takeIf { path.dropLast(1).joinToString("/") in groups }
        }

        /** The encoding of a command and whether the text is converted to it. Null for other commands. */
        fun encodingOf(command: String): Pair<FileEncoding, Boolean>? {
            val name = command.removePrefix("Encoding/")
            if (name == command) return null
            val target = name.removePrefix("Convert to ")
            return FileEncoding.ofMenu(target)?.let { it to (target != name) }
        }

        /** The number in "Using 2nd Style" or "Clear 2nd Style", 0 for Find Mark Style, null for all styles. */
        fun styleOf(command: String): Int? = command.substringAfterLast('/').let { label ->
            if (label == "Find Mark Style") 0 else label.firstOrNull { it.isDigit() }?.digitToInt()
        }

        const val TAB = "View/Tab/"
        const val CLOSE = "File/Close Multiple Documents/"
        const val LANGUAGE = "Language/"
        const val SORT = "Window/Sort By/"
        const val EDIT = "Edit/"
        const val EOL = "Edit/EOL Conversion/"
        const val BOOKMARK = "Search/Bookmark/"
        const val CHANGES = "Search/Change History/"
        const val READ_ONLY = "Edit/Read-Only in Notepad++/"
        const val SELECT_ALL = "Edit/Multi-select All/"
        const val SELECT_NEXT = "Edit/Multi-select Next/"
        const val SYMBOLS = "View/Show Symbol/"
        const val FULL_SCREEN = "View/Toggle Full Screen Mode"
        const val POST_IT = "View/Post-It"
        const val DISTRACTION_FREE = "View/Distraction Free Mode"
        val lineEndings = mapOf(LineEnding.CRLF to "Windows (CR LF)", LineEnding.LF to "Unix (LF)", LineEnding.CR to "Macintosh (CR)")
        const val FOLD_LEVEL = "View/Fold Level/"
        const val UNFOLD_LEVEL = "View/Unfold Level/"
        const val STYLE_ALL = "Search/Style All Occurrences of Token/"
        const val STYLE_ONE = "Search/Style One Token/"
        const val CLEAR_STYLE = "Search/Clear Style/"
        const val JUMP_UP = "Search/Jump Up/"
        const val JUMP_DOWN = "Search/Jump Down/"
        const val COPY_STYLED = "Search/Copy Styled Text/"
        /** All entries of these submenus work. Their command is the whole path. */
        private val groups = setOf(TAB, CLOSE, SORT, EOL, STYLE_ALL, STYLE_ONE, CLEAR_STYLE, JUMP_UP, JUMP_DOWN, COPY_STYLED, FOLD_LEVEL, UNFOLD_LEVEL,
            BOOKMARK, CHANGES, READ_ONLY, SYMBOLS, SELECT_ALL, SELECT_NEXT, "Tools/MD5/", "Tools/SHA-1/", "Tools/SHA-256/", "Tools/SHA-512/").map { it.dropLast(1) }

        /** The menu of a tab, after NppNotification.cpp. It has only entries that work. */
        fun ofTab(pinned: Boolean): NppMenu {
            fun group(label: String, prefix: String, vararg entries: Pair<String, String>) =
                NppMenu(label, entries.map { (name, command) -> NppMenu(name, command = prefix + command) })
            return NppMenu("Tab menu", listOf(
                NppMenu("Close", command = "Close"),
                group("Close Multiple Tabs", CLOSE, "Close All BUT This" to "Close All but Active Document",
                    "Close All BUT Pinned" to "Close All but Pinned Documents", "Close All to the Left" to "Close All to the Left",
                    "Close All to the Right" to "Close All to the Right", "Close All Unchanged" to "Close All Unchanged"),
                NppMenu(if (pinned) "Unpin Tab" else "Pin Tab", command = "Pin"),
                NppMenu("Save", command = "Save"), NppMenu("Save As...", command = "Save As"),
                NppMenu("Rename", command = "Rename"), NppMenu("Reload", command = "Reload from Disk"), NppMenu("-"),
                group("Copy to Clipboard", "", "Copy Full File Path" to "Copy path", "Copy Filename" to "Copy name",
                    "Copy Current Dir. Path" to "Copy folder"),
                group("Move Document", TAB, *listOf("Move to Start", "Move to End", "Move Tab Forward", "Move Tab Backward")
                    .map { it to it }.toTypedArray()),
                group("Apply Color to Tab", TAB, *((1..5).map { "Apply Color $it" } + "Remove Color").map { it to it }.toTypedArray()),
            ))
        }

        private val ownNames = mapOf(SYMBOLS + "Show Indent Guide" to "Indent guide")

        private val commands = mapOf(
            "Run/Run Code" to "Run Code", "Run/Stop Code" to "Stop Code", "Run/Output" to "Output",
            "View/Focus on Another View" to "Other View", "View/Move/Clone Current Document/Move to Other View" to "Move to Other View",
            "View/Move/Clone Current Document/Clone to Other View" to "Clone to Other View", "View/Zoom/Synchronize Across Views" to "Sync Zoom",
            "View/Synchronize Vertical Scrolling" to "Sync Vertical", "View/Synchronize Horizontal Scrolling" to "Sync Horizontal",
            "Settings/Style Configurator..." to "Style Configurator", "Settings/Shortcut Mapper..." to "Shortcut Mapper",
            "Settings/Import/Import style theme(s)..." to "Import Theme", "Language/User Defined Language/Define your language..." to "User Languages",
            "Language/User Defined Language/Notepad++ User Defined Languages Collection" to "Npp Languages",
            "Edit/Auto-Completion/Function Completion" to "Function Completion", "Edit/Auto-Completion/Word Completion" to "Word Completion",
            "Edit/Auto-Completion/Function Parameters Hint" to "Parameters Hint", "Edit/Auto-Completion/Function Parameters Previous Hint" to "Previous Hint",
            "Edit/Auto-Completion/Function Parameters Next Hint" to "Next Hint", "Edit/Paste Special/Paste HTML Content" to "Paste HTML",
            "Edit/Paste Special/Copy Binary Content" to "Copy Binary", "Edit/Paste Special/Cut Binary Content" to "Cut Binary",
            "Edit/Paste Special/Paste Binary Content" to "Paste Binary", "Edit/On Selection/Redact Selection █ (Shift: ●)" to "Redact",
            "Search/Find characters in range..." to "Characters in Range",
            "Macro/Start Recording" to "Start Recording", "Macro/Stop Recording" to "Stop Recording", "Macro/Playback" to "Playback",
            "Macro/Save Current Recorded Macro..." to "Save Macro", "Macro/Run a Macro Multiple Times..." to "Multi Macro", "Run/Run..." to "Run",
            "?/Notepad++ Home" to "Npp Home", "?/Notepad++ Project Page" to "Npp Project", "?/Notepad++ Online User Manual" to "Npp Manual",
            "?/Notepad++ Community (Forum)" to "Npp Forum", "?/Debug Info..." to "Debug Info",
            "Edit/Begin/End Select in Column Mode" to "Select Column", "Edit/Column Mode..." to "Column Mode", "Edit/Column Editor..." to "Column Editor",
            "Edit/Undo the Latest Added Multi-Select" to "Undo Multi-select", "Edit/Skip Current & Go to Next Multi-select" to "Skip Multi-select",
            "File/Open Folder as Workspace..." to "Add Folder", "File/Open Containing Folder/Folder as Workspace" to "Folder of File",
            "File/Open Containing Folder/Explorer" to "Explorer", "File/Open in Default Viewer" to "Default Viewer",
            "File/Move to Recycle Bin" to "Recycle", "File/Load Session..." to "Load Session", "File/Save Session..." to "Save Session",
            "File/Print..." to "Print", "File/Print Now" to "Print", "File/Exit" to "Exit",
            "Edit/On Selection/Open File" to "Open Selected", "Edit/On Selection/Open Containing Folder in Explorer" to "Explore Selected",
            "Edit/On Selection/Search on Internet" to "Search on Internet", "Edit/On Selection/Change Search Engine..." to "Search Engine",
            "Search/Find in Files..." to "Find in Files", "View/Folder as Workspace" to "Folder as Workspace", "View/Monitoring (tail -f)" to "Monitoring",
            "View/View Current File in/Firefox" to "Firefox", "View/View Current File in/Chrome" to "Chrome", "View/View Current File in/Edge" to "Edge",
            "Edit/Character Panel" to "Character Panel", "Edit/Clipboard History" to "Clipboard History", "View/Document Map" to "Document Map",
            "View/Document List" to "Document List", "View/Function List" to "Function List", "Window/Windows..." to "Windows",
            "View/Project Panels/Project Panel 1" to "Project Panel 1", "View/Project Panels/Project Panel 2" to "Project Panel 2",
            "View/Project Panels/Project Panel 3" to "Project Panel 3",
            "File/New" to "New", "File/Open..." to "Open", "File/Save" to "Save", "File/Save As..." to "Save As",
            "File/Save a Copy As..." to "Save a Copy As", "File/Save All" to "Save All",
            "File/Reload from Disk" to "Reload from Disk",
            "File/Rename..." to "Rename", "Window/Recent Window" to "Recent Window",
            "Edit/Copy to Clipboard/Copy Current Full File path" to "Copy path",
            "Edit/Copy to Clipboard/Copy Current Filename" to "Copy name",
            "Edit/Copy to Clipboard/Copy Current Dir. Path" to "Copy folder",
            "Edit/Copy to Clipboard/Copy All Filenames" to "Copy all names",
            "Edit/Copy to Clipboard/Copy All File Paths" to "Copy all paths",
            "File/Close" to "Close", "File/Close All" to "Close All",
            "Edit/Undo" to "Undo", "Edit/Redo" to "Redo", "Edit/Cut" to "Cut", "Edit/Copy" to "Copy",
            "Edit/Paste" to "Paste", "Edit/Delete" to "Delete", "Edit/Begin/End Select" to "Begin/End Select", "Edit/Select All" to "Select all",
            "Edit/Line Operations/Duplicate Current Line" to "Duplicate",
            "Edit/Insert/Date Time (short)" to "Date short", "Edit/Insert/Date Time (long)" to "Date long",
            "Search/Go to Matching Brace" to "Brace", "Search/Select All In-between {} [] or ()" to "In braces",
            "Search/Find..." to "Find", "Search/Replace..." to "Replace", "Search/Mark..." to "Mark",
            "Search/Find Next" to "Find Next", "Search/Find Previous" to "Find Previous",
            "Search/Select and Find Next" to "Select and Find Next", "Search/Select and Find Previous" to "Select and Find Previous",
            "Search/Find (Volatile) Next" to "Volatile Next", "Search/Find (Volatile) Previous" to "Volatile Previous",
            "Search/Incremental Search" to "Incremental Search", "Search/Search Results Window" to "Search Results",
            "Search/Next Search Result" to "Next Result", "Search/Previous Search Result" to "Previous Result",
            "Search/Go to..." to "Go to", "View/Summary..." to "Summary",
            "View/Fold All" to "Fold All", "View/Unfold All" to "Unfold All",
            "View/Fold Current Level" to "Fold Current Level", "View/Unfold Current Level" to "Unfold Current Level",
            FULL_SCREEN to FULL_SCREEN, POST_IT to POST_IT, DISTRACTION_FREE to DISTRACTION_FREE,
            "View/Word wrap" to "Word wrap", "View/Hide Lines" to "Hide Lines",
            "View/Text Direction RTL" to "RTL", "View/Text Direction LTR" to "LTR",
            "Edit/Line Operations/Split Lines" to "Split Lines", "Edit/Insert/Date Time (customized)" to "Date custom",
            "View/Zoom/Zoom In (Ctrl+Mouse Wheel Up)" to "Zoom +",
            "View/Zoom/Zoom Out (Ctrl+Mouse Wheel Down)" to "Zoom -",
            "View/Zoom/Restore Default Zoom" to "Zoom 0",
            "View/Symbol bar" to "Symbol bar",
            "Settings/Preferences..." to "Preferences", "Settings/Appearance..." to "Appearance",
            "?/About Notepad++" to "About"
        )
    }
}
