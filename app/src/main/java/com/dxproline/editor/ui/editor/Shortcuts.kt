package com.dxproline.editor.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.*

/** A key with the keys held together with it. */
internal data class Shortcut(val key: Key, val ctrl: Boolean = false, val alt: Boolean = false, val shift: Boolean = false) {
    val label get() = (if (ctrl) "Ctrl+" else "") + (if (alt) "Alt+" else "") + (if (shift) "Shift+" else "") + (names[key] ?: "?")

    val code get() = codes.getValue(key)

    fun matches(event: KeyEvent) = !event.isMetaPressed && event.key == key && event.isCtrlPressed == ctrl &&
        event.isAltPressed == alt && event.isShiftPressed == shift

    companion object {
        private val names: Map<Key, String> = buildMap {
            listOf(Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M, Key.N, Key.O, Key.P, Key.Q,
                Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z).forEachIndexed { i, key -> put(key, ('A' + i).toString()) }
            listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
                .forEachIndexed { i, key -> put(key, i.toString()) }
            listOf(Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6, Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12)
                .forEachIndexed { i, key -> put(key, "F${i + 1}") }
            listOf(Key.NumPad0, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8,
                Key.NumPad9).forEachIndexed { i, key -> put(key, "Num $i") }
            putAll(mapOf(Key.Enter to "Enter", Key.Tab to "Tab", Key.Spacebar to "Space", Key.Insert to "Ins", Key.Delete to "Del",
                Key.PageUp to "PgUp", Key.PageDown to "PgDn", Key.DirectionUp to "Up", Key.DirectionDown to "Down", Key.DirectionLeft to "Left",
                Key.DirectionRight to "Right", Key.MoveHome to "Home", Key.MoveEnd to "End", Key.NumPadAdd to "Num +",
                Key.NumPadSubtract to "Num -", Key.NumPadDivide to "Num /", Key.Minus to "-", Key.Equals to "=", Key.Comma to ",",
                Key.Period to ".", Key.Slash to "/", Key.Semicolon to ";", Key.Backslash to "\\", Key.LeftBracket to "[", Key.RightBracket to "]"))
        }

        /** Null for text that is no shortcut, for example one with a key that cannot be used. */
        fun parse(label: String): Shortcut? {
            var rest = label
            fun held(name: String) = rest.startsWith(name).also { if (it) rest = rest.removePrefix(name) }
            val ctrl = held("Ctrl+")
            val alt = held("Alt+")
            val shift = held("Shift+")
            return names.entries.firstOrNull { it.value == rest }?.let { Shortcut(it.key, ctrl, alt, shift) }
        }
        fun known(key: Key) = key in names

        /** The numbers of keys in Windows, shortcuts.xml uses them. */
        private val codes: Map<Key, Int> = buildMap {
            for ((key, name) in names) when {
                name.length == 1 && (name[0] in 'A'..'Z' || name[0] in '0'..'9') -> put(key, name[0].code)
                name.startsWith("F") && name.drop(1).toIntOrNull() != null -> put(key, 111 + name.drop(1).toInt())
                name.startsWith("Num ") && name.last().isDigit() -> put(key, 96 + name.last().digitToInt())
            }
            putAll(mapOf(Key.Enter to 13, Key.Tab to 9, Key.Spacebar to 32, Key.PageUp to 33, Key.PageDown to 34, Key.MoveEnd to 35, Key.MoveHome to 36,
                Key.DirectionLeft to 37, Key.DirectionUp to 38, Key.DirectionRight to 39, Key.DirectionDown to 40, Key.Insert to 45, Key.Delete to 46,
                Key.NumPadAdd to 107, Key.NumPadSubtract to 109, Key.NumPadDivide to 111, Key.Semicolon to 186, Key.Equals to 187, Key.Comma to 188,
                Key.Minus to 189, Key.Period to 190, Key.Slash to 191, Key.LeftBracket to 219, Key.Backslash to 220, Key.RightBracket to 221))
        }
        /** Null for 0, which means no shortcut, and for a key this app does not know. */
        fun of(code: Int, ctrl: Boolean, alt: Boolean, shift: Boolean): Shortcut? =
            codes.entries.firstOrNull { it.value == code }?.let { Shortcut(it.key, ctrl, alt, shift) }
        /** The keys to choose from, in the order of the window of Notepad++. */
        val keys: List<Key> get() = names.keys.filter { it in codes }
        fun nameOf(key: Key) = names.getValue(key)
    }
}

/** The keys of commands, as winKeyDefs and scintKeyDefs in Parameters.cpp of Notepad++. The first one of a command stands in its menu. */
internal object Shortcuts {
    private const val LINES = NppMenu.EDIT + "Line Operations/"
    private const val CASE = NppMenu.EDIT + "Convert Case to/"
    private const val COMMENTS = NppMenu.EDIT + "Comment/Uncomment/"

    val defaults: List<Pair<String, Shortcut>> = buildList {
        fun put(command: String, vararg keys: String) = keys.forEach { add(command to Shortcut.parse(it)!!) }
        put("New", "Ctrl+N")
        put("Open", "Ctrl+O")
        put("Reload from Disk", "Ctrl+R")
        put("Save", "Ctrl+S")
        put("Save As", "Ctrl+Alt+S")
        put("Save All", "Ctrl+Shift+S")
        put("Close", "Ctrl+W")
        put("Close All", "Ctrl+Shift+W")
        put("Restore Recent Closed File", "Ctrl+Shift+T")
        put("Undo", "Ctrl+Z")
        put("Redo", "Ctrl+Y", "Ctrl+Shift+Z")
        put("Cut", "Ctrl+X", "Shift+Del")
        put("Copy", "Ctrl+C", "Ctrl+Ins")
        put("Paste", "Ctrl+V", "Shift+Ins")
        put("Select all", "Ctrl+A")
        put("Begin/End Select", "Ctrl+Shift+B")
        put("Select Column", "Alt+Shift+B")
        put("Column Editor", "Alt+C")
        put("Print", "Ctrl+P")
        put("Exit", "Alt+F4")
        put("Find in Files", "Ctrl+Shift+F")
        put("Duplicate", "Ctrl+D")
        put("Overtype", "Ins")
        put(CASE + "UPPERCASE", "Ctrl+Shift+U")
        put(CASE + "lowercase", "Ctrl+U")
        put(CASE + "Proper Case", "Alt+U")
        put(CASE + "Proper Case (blend)", "Alt+Shift+U")
        put(CASE + "Sentence case", "Ctrl+Alt+U")
        put(CASE + "Sentence case (blend)", "Ctrl+Alt+Shift+U")
        put("Split Lines", "Ctrl+I")
        put(LINES + "Join Lines", "Ctrl+J")
        put(LINES + "Move Up Current Line", "Ctrl+Shift+Up")
        put(LINES + "Move Down Current Line", "Ctrl+Shift+Down")
        put(LINES + "Insert Blank Line Above Current", "Ctrl+Alt+Enter")
        put(LINES + "Insert Blank Line Below Current", "Ctrl+Alt+Shift+Enter")
        put(COMMENTS + "Toggle Single Line Comment", "Ctrl+Q")
        put(COMMENTS + "Single Line Comment", "Ctrl+K")
        put(COMMENTS + "Single Line Uncomment", "Ctrl+Shift+K")
        put(COMMENTS + "Block Comment", "Ctrl+Shift+Q")
        put("Find", "Ctrl+F")
        put("Find Next", "F3")
        put("Find Previous", "Shift+F3")
        put("Select and Find Next", "Ctrl+F3")
        put("Select and Find Previous", "Ctrl+Shift+F3")
        put("Volatile Next", "Ctrl+Alt+F3")
        put("Volatile Previous", "Ctrl+Alt+Shift+F3")
        put("Replace", "Ctrl+H")
        put("Incremental Search", "Ctrl+Alt+I")
        put("Search Results", "F7")
        put("Next Result", "F4")
        put("Previous Result", "Shift+F4")
        put("Go to", "Ctrl+G")
        put("Brace", "Ctrl+B")
        put("In braces", "Ctrl+Alt+B")
        put("Mark", "Ctrl+M")
        for ((i, name) in listOf("Find Mark Style", "1st Style", "2nd Style", "3rd Style", "4th Style", "5th Style").withIndex()) {
            put(NppMenu.JUMP_DOWN + name, "Ctrl+$i")
            put(NppMenu.JUMP_UP + name, "Ctrl+Shift+$i")
        }
        put(NppMenu.BOOKMARK + "Toggle Bookmark", "Ctrl+F2")
        put(NppMenu.BOOKMARK + "Next Bookmark", "F2")
        put(NppMenu.BOOKMARK + "Previous Bookmark", "Shift+F2")
        put(NppMenu.FULL_SCREEN, "F11")
        put(NppMenu.POST_IT, "F12")
        put("Zoom +", "Ctrl+Num +")
        put("Other View", "F8")
        put("Zoom -", "Ctrl+Num -")
        put("Zoom 0", "Ctrl+Num /")
        listOf("1st", "2nd", "3rd", "4th", "5th", "6th", "7th", "8th", "9th").forEachIndexed { i, name -> put(NppMenu.TAB + "$name Tab", "Ctrl+Num ${i + 1}") }
        put(NppMenu.TAB + "Next Tab", "Ctrl+PgDn")
        put(NppMenu.TAB + "Previous Tab", "Ctrl+PgUp", "Ctrl+Shift+Tab")
        put(NppMenu.TAB + "Move Tab Forward", "Ctrl+Shift+PgDn")
        put(NppMenu.TAB + "Move Tab Backward", "Ctrl+Shift+PgUp")
        put("Recent Window", "Ctrl+Tab")
        put("Hide Lines", "Alt+H")
        put("Fold All", "Alt+0")
        put("Unfold All", "Alt+Shift+0")
        put("Fold Current Level", "Ctrl+Alt+F")
        put("Unfold Current Level", "Ctrl+Alt+Shift+F")
        for (level in 1..8) {
            put(NppMenu.FOLD_LEVEL + level, "Alt+$level")
            put(NppMenu.UNFOLD_LEVEL + level, "Alt+Shift+$level")
        }
        put("Function Completion", "Ctrl+Space")
        put("Word Completion", "Ctrl+Enter")
        put("Parameters Hint", "Ctrl+Shift+Space")
        put("Previous Hint", "Alt+Up")
        put("Next Hint", "Alt+Down")
        put("Start Recording", "Ctrl+Shift+R")
        put("Playback", "Ctrl+Shift+P")
        put("Run", "F5")
        put("About", "F1")
        put("RTL", "Ctrl+Alt+R")
        put("LTR", "Ctrl+Alt+L")
    }

    /** Keys of saved macros and commands. They go before the others. */
    var own by mutableStateOf(emptyList<Pair<String, Shortcut>>())

    /** Commands with other keys than the usual ones, or without any. */
    var changed by mutableStateOf(emptyMap<String, Shortcut?>())
    /** The same for the keys of the text, by the numbers of their messages. */
    var editor by mutableStateOf(emptyMap<Int, Shortcut?>())
    private val menu: Sequence<Pair<String, Shortcut>> get() = changed.asSequence().mapNotNull { (command, keys) -> keys?.let { command to it } } + defaults.asSequence().filter { it.first !in changed }

    fun keysOf(command: String?): Shortcut? = (menu + own).firstOrNull { it.first == command }?.second
    fun of(command: String?): String? = keysOf(command)?.label

    fun command(event: KeyEvent): String? = (own.asSequence() + menu).firstOrNull { it.second.matches(event) }?.first

    /** The other command that already has [keys]. */
    fun usedBy(keys: Shortcut, except: String? = null): String? = (own.asSequence() + menu).firstOrNull { it.second == keys && it.first != except }?.first
        ?: EditorKeys.all.firstOrNull { EditorKeys.keysOf(it) == keys && Macros.EDITOR + it.message != except }?.name
}
