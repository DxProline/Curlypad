package com.dxproline.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.macro.Sci
import com.dxproline.editor.ui.theme.PressedFill

/** A command of Scintilla that moves the caret or changes the text, with the keys it has in Notepad++. */
internal class EditorKey(val name: String, val message: Int, vararg keys: String) {
    val defaults = keys.map { Shortcut.parse(it)!! }
}

/** Keys of the text itself. The text field and the editor know their defaults, this list only changes them. */
internal object EditorKeys {
    val all: List<EditorKey> = listOf(
        EditorKey("SCI_LINEDOWN", Sci.LINE_DOWN, "Down"), EditorKey("SCI_LINEDOWNEXTEND", Sci.LINE_DOWN + 1, "Shift+Down"),
        EditorKey("SCI_LINEUP", Sci.LINE_UP, "Up"), EditorKey("SCI_LINEUPEXTEND", Sci.LINE_UP + 1, "Shift+Up"),
        EditorKey("SCI_CHARLEFT", Sci.CHAR_LEFT, "Left"), EditorKey("SCI_CHARLEFTEXTEND", Sci.CHAR_LEFT + 1, "Shift+Left"),
        EditorKey("SCI_CHARRIGHT", Sci.CHAR_RIGHT, "Right"), EditorKey("SCI_CHARRIGHTEXTEND", Sci.CHAR_RIGHT + 1, "Shift+Right"),
        EditorKey("SCI_WORDLEFT", Sci.WORD_LEFT, "Ctrl+Left"), EditorKey("SCI_WORDLEFTEXTEND", Sci.WORD_LEFT + 1, "Ctrl+Shift+Left"),
        EditorKey("SCI_WORDRIGHT", Sci.WORD_RIGHT, "Ctrl+Right"), EditorKey("SCI_WORDRIGHTEXTEND", Sci.WORD_RIGHT + 1, "Ctrl+Shift+Right"),
        EditorKey("SCI_VCHOME", Sci.VC_HOME, "Home"), EditorKey("SCI_VCHOMEEXTEND", Sci.VC_HOME + 1, "Shift+Home"),
        EditorKey("SCI_HOME", Sci.HOME), EditorKey("SCI_HOMEEXTEND", Sci.HOME + 1),
        EditorKey("SCI_LINEEND", Sci.LINE_END, "End"), EditorKey("SCI_LINEENDEXTEND", Sci.LINE_END + 1, "Shift+End"),
        EditorKey("SCI_DOCUMENTSTART", Sci.DOCUMENT_START, "Ctrl+Home"), EditorKey("SCI_DOCUMENTSTARTEXTEND", Sci.DOCUMENT_START + 1, "Ctrl+Shift+Home"),
        EditorKey("SCI_DOCUMENTEND", Sci.DOCUMENT_END, "Ctrl+End"), EditorKey("SCI_DOCUMENTENDEXTEND", Sci.DOCUMENT_END + 1, "Ctrl+Shift+End"),
        EditorKey("SCI_PAGEUP", Sci.PAGE_UP, "PgUp"), EditorKey("SCI_PAGEUPEXTEND", Sci.PAGE_UP + 1, "Shift+PgUp"),
        EditorKey("SCI_PAGEDOWN", Sci.PAGE_DOWN, "PgDn"), EditorKey("SCI_PAGEDOWNEXTEND", Sci.PAGE_DOWN + 1, "Shift+PgDn"),
        EditorKey("SCI_CLEAR", Sci.CLEAR, "Del"), EditorKey("SCI_DELETEBACKNOTLINE", Sci.DELETE_BACK_NOT_LINE), EditorKey("SCI_NEWLINE", Sci.NEW_LINE),
        EditorKey("SCI_DELWORDLEFT", Sci.DELETE_WORD_LEFT), EditorKey("SCI_DELWORDRIGHT", Sci.DELETE_WORD_RIGHT, "Ctrl+Del"),
        EditorKey("SCI_DELLINELEFT", Sci.DELETE_LINE_LEFT), EditorKey("SCI_DELLINERIGHT", Sci.DELETE_LINE_RIGHT, "Ctrl+Shift+Del"),
        EditorKey("SCI_LINECUT", Sci.LINE_CUT, "Ctrl+L"), EditorKey("SCI_LINEDELETE", Sci.LINE_DELETE, "Ctrl+Shift+L"),
        EditorKey("SCI_LINEDUPLICATE", Sci.LINE_DUPLICATE), EditorKey("SCI_SELECTIONDUPLICATE", Sci.SELECTION_DUPLICATE),
        EditorKey("SCI_LOWERCASE", Sci.LOWER), EditorKey("SCI_UPPERCASE", Sci.UPPER))
    /** These are not done by the text field itself. */
    private val missing = setOf(Sci.LINE_CUT, Sci.LINE_DELETE, Sci.DELETE_LINE_RIGHT)

    fun keysOf(key: EditorKey): Shortcut? = Shortcuts.editor.let { if (key.message in it) it[key.message] else key.defaults.firstOrNull() }

    /** The message for a key, 0 when the key has lost its usual one, and null when nothing was changed about it. */
    fun message(event: KeyEvent): Int? {
        val changed = Shortcuts.editor
        changed.entries.firstOrNull { it.value?.matches(event) == true }?.let { return it.key }
        val usual = all.firstOrNull { key -> key.defaults.any { it.matches(event) } } ?: return null
        return if (usual.message in changed) 0 else if (usual.message in missing) usual.message else null
    }

    /** The key only moves the caret. */
    fun moves(message: Int) = message in Sci.LINE_DOWN..Sci.PAGE_DOWN + 1 || message in Sci.VC_HOME..Sci.VC_HOME + 1
}

/** Settings > Shortcut Mapper... */
@Composable
internal fun ShortcutMapperDialog(macros: Macros, modify: (String) -> Unit, dismiss: () -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf(false) }
    val menu = remember { macros.ids?.entries.orEmpty() }
    /** Names on the screen with their commands. */
    val entries: List<Pair<String, String>> = when (page) {
        0 -> menu
        1 -> macros.saved.map { it.name to Macros.MACRO + it.name }
        2 -> macros.commands.map { it.name to Macros.RUN + it.name }
        else -> EditorKeys.all.map { it.name to Macros.EDITOR + it.message }
    }
    val shown = entries.filter { (name, command) -> filter.trim().split(' ').all { part -> name.contains(part, true) || macros.keysOf(command)?.label.orEmpty().contains(part, true) } }
    AlertDialog(dismiss, title = { Text("Shortcut Mapper", fontSize = 20.sp) }, text = {
        Column {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf("Main menu", "Macros", "Run commands", "Scintilla commands").forEachIndexed { i, label ->
                    Box(Modifier.selectable(i == page, role = Role.Tab) { page = i }.background(if (i == page) PressedFill else Color.Transparent).padding(horizontal = 7.dp, vertical = 10.dp)) { Text(label, fontSize = 14.sp) }
                }
            }
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Filter:") })
            if (shown.isEmpty()) Text(if (entries.isEmpty()) "Nothing is saved here." else "Nothing was found.", Modifier.padding(vertical = 12.dp))
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(shown.size, { shown[it].second }) { at ->
                    val (name, command) = shown[at]
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Modify") { modify(command) }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
                            Text(name.substringAfterLast('/'), fontSize = 14.sp)
                            if ('/' in name) Text(name.substringBeforeLast('/').replace("/", " > "), fontSize = 11.sp)
                        }
                        val keys = macros.keysOf(command)
                        Text(keys?.label.orEmpty(), Modifier.padding(start = 6.dp), fontSize = 13.sp)
                        if (keys != null) PanelButton("Clear", "Clear $name") { problem = !macros.assign(command, null) }
                        if (page == 1 || page == 2) PanelButton("Delete", "Delete $name") { problem = !macros.delete(command) }
                    }
                }
            }
            if (problem) Text("Could not save. Check free storage space.", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton(dismiss) { Text("Close") } },
        dismissButton = { if (page == 0 || page == 3) TextButton({ problem = !macros.restoreKeys(page == 0) }, enabled = if (page == 0) Shortcuts.changed.isNotEmpty() else Shortcuts.editor.isNotEmpty()) { Text("Restore defaults") } })
}
