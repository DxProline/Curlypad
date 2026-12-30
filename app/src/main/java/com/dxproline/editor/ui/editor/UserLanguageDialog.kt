package com.dxproline.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.styles.StyleTable
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.udl.Nesting
import com.dxproline.editor.udl.UserLanguage
import com.dxproline.editor.udl.UserLanguages
import com.dxproline.editor.utils.eachMatch
import com.dxproline.editor.ui.theme.PressedFill

/** The signs behind one number of "00// 01 02((EOL)) 03", as the fields of the window show them. */
internal fun readSlot(text: String, slot: Int): String = pieces(text).filter { it.startsWith("%02d".format(java.util.Locale.ROOT, slot)) }.joinToString(" ") { it.drop(2) }.trim()

/** Puts the text of a field back, each of its signs gets the number. */
internal fun writeSlot(text: String, slot: Int, value: String, slots: Int): String = (0 until slots).joinToString(" ") { n ->
    val number = "%02d".format(java.util.Locale.ROOT, n)
    pieces(if (n == slot) value else readSlot(text, n)).ifEmpty { listOf("") }.joinToString(" ") { number + it }
}

/** Words divided by spaces. A group in (( )) is one of them. */
private fun pieces(text: String): List<String> = buildList { Regex("""\S*?\(\((?:(?!\)\)).)*\)\)+|\S+""").eachMatch(text) { add(it.group()) } }

private val LanguagesSaver = Saver<SnapshotStateList<UserLanguage>, String>({ UserLanguages.write(it.toList()).getOrNull() }, { UserLanguages.read(it).getOrNull()?.toMutableStateList() })

/** Language > User Defined Language > Define your language... */
@Composable
internal fun UserLanguageDialog(store: StyleStore, start: String?, imports: EditorImports?, read: () -> Unit, export: (name: String, xml: String) -> Unit, dismiss: () -> Unit) {
    val all = rememberSaveable(saver = LanguagesSaver) { Languages.user.mapNotNull { it.user }.toMutableStateList() }
    var name by rememberSaveable { mutableStateOf(start ?: all.firstOrNull()?.name) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    var naming by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val at = all.indexOfFirst { it.name == name }
    val now = all.getOrNull(at)
    fun change(edit: UserLanguage.() -> UserLanguage) { if (at >= 0) { all[at] = all[at].edit(); problem = null } }
    /** A name that is not used yet. */
    fun free(wanted: String) = generateSequence(1) { it + 1 }.map { if (it == 1) wanted else "$wanted ($it)" }.first { one -> one != "User-Defined" && all.none { it.name.equals(one, true) } && Languages.all.none { it.user == null && it.menu == one } }

    val received = imports?.result
    LaunchedEffect(received) {
        if (received != null && received.languages.isNotEmpty()) {
            imports.receive(received) { result ->
                result.languages.forEach { one ->
                    all += one.copy(attrs = one.attrs + ("name" to free(one.name)))
                    name = all.last().name
                }
                problem = null
            }
        }
    }

    @Composable fun words(label: String, key: String) {
        OutlinedTextField(now!!.keywords(key), { text -> change { withKeywords(key, text) } }, Modifier.fillMaxWidth(), maxLines = 6, label = { Text(label) })
    }
    @Composable fun slots(label: String, key: String, slot: Int, count: Int, modifier: Modifier) {
        // The field keeps what is written, also a space at the end that the format would lose.
        val stored = readSlot(now!!.keywords(key), slot)
        var text by remember(name, key, slot) { mutableStateOf(stored) }
        OutlinedTextField(text, { next -> text = next; change { withKeywords(key, writeSlot(keywords(key), slot, next, count)) } }, modifier, singleLine = true, label = { Text(label, maxLines = 1) })
    }
    @Composable fun setting(label: String, tag: String, key: String) = Ticked(label, now!!.setting(tag, key) == "yes") { on -> change { withSetting(tag, key, if (on) "yes" else "no") } }
    @Composable fun title(text: String) = Text(text, Modifier.padding(top = 12.dp), fontWeight = FontWeight.Medium)
    @Composable fun folders(label: String, key: String, style: String) {
        title(label)
        words("Open:", "Folders in $key, open")
        words("Middle:", "Folders in $key, middle")
        words("Close:", "Folders in $key, close")
        Styler(style, now!!) { change { withStyle(style, it) } }
    }

    AlertDialog(dismiss, title = { Text("User Defined Language v2.1", fontSize = 20.sp) }, text = {
        Column {
            if (now != null) Picker("User language:", all.map { it.name }, now.name, { it }) { name = it } else Text("You have no languages of your own yet.")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton({ naming = "" }) { Text("Create New...") }
                TextButton({ naming = now?.name }, enabled = now != null) { Text("Rename") }
                TextButton({ removing = true }, enabled = now != null) { Text("Remove") }
                TextButton(read) { Text("Import...") }
                TextButton({ UserLanguages.write(listOf(now!!)).onSuccess { export(now.name, it) }.onFailure { problem = "This language could not be saved." } }, enabled = now != null) { Text("Export...") }
            }
            if (now != null) key(now.name) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("Folder & Default", "Keyword Lists", "Comment & Number", "Operators & Delimiters").forEachIndexed { i, label ->
                        Box(Modifier.selectable(i == page, role = Role.Tab) { page = i }.background(if (i == page) PressedFill else Color.Transparent).padding(horizontal = 7.dp, vertical = 10.dp)) { Text(label, fontSize = 14.sp) }
                    }
                }
                key(page) { Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    when (page) {
                        0 -> {
                            OutlinedTextField(now.attrs["ext"].orEmpty(), { text -> change { copy(attrs = attrs + ("ext" to text.replace(".", ""))) } }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Ext.:") },
                                supportingText = { Text("Files with these extensions open in this language.") })
                            setting("Ignore case", "Global", "caseIgnored")
                            Ticked("For the dark mode", now.dark) { on -> change { copy(attrs = if (on) attrs + ("darkModeTheme" to "yes") else attrs - "darkModeTheme") } }
                            title("Default style")
                            Styler("DEFAULT", now) { change { withStyle("DEFAULT", it) } }
                            folders("Folding in code 1 style", "code1", "FOLDER IN CODE1")
                            folders("Folding in code 2 style (separators needed)", "code2", "FOLDER IN CODE2")
                            folders("Folding in comment style", "comment", "FOLDER IN COMMENT")
                        }
                        1 -> for (n in 1..8) {
                            title(listOf("1st", "2nd", "3rd").getOrElse(n - 1) { "${n}th" } + " group")
                            words("Keywords", "Keywords$n")
                            setting("Prefix mode", "Prefix", "Keywords$n")
                            Styler("KEYWORDS$n", now) { change { withStyle("KEYWORDS$n", it) } }
                        }
                        2 -> {
                            title("Line comment position")
                            Picker("Allowed", listOf("0", "1", "2"), now.setting("Global", "forcePureLC").takeIf { it in "0".."2" && it.length == 1 } ?: "0", { listOf("Allow anywhere", "Force at beginning of line", "Allow preceding whitespace")[it.toInt()] }) {
                                change { withSetting("Global", "forcePureLC", it) }
                            }
                            setting("Allow folding of comments", "Global", "allowFoldOfComments")
                            title("Comment line style")
                            slots("Open", "Comments", 0, 5, Modifier.fillMaxWidth())
                            slots("Continue character", "Comments", 1, 5, Modifier.fillMaxWidth())
                            slots("Close", "Comments", 2, 5, Modifier.fillMaxWidth())
                            Styler("LINE COMMENTS", now, nesting = true) { change { withStyle("LINE COMMENTS", it) } }
                            title("Comment style")
                            slots("Open", "Comments", 3, 5, Modifier.fillMaxWidth())
                            slots("Close", "Comments", 4, 5, Modifier.fillMaxWidth())
                            Styler("COMMENTS", now, nesting = true) { change { withStyle("COMMENTS", it) } }
                            title("Number style")
                            listOf("prefix1" to "Prefix 1", "prefix2" to "Prefix 2", "extras1" to "Extras 1", "extras2" to "Extras 2", "suffix1" to "Suffix 1", "suffix2" to "Suffix 2", "range" to "Range")
                                .forEach { (key, label) -> words(label, "Numbers, $key") }
                            Picker("Decimal separator", listOf("0", "1", "2"), now.setting("Global", "decimalSeparator").takeIf { it in "0".."2" && it.length == 1 } ?: "0", { listOf("Dot", "Comma", "Both")[it.toInt()] }) {
                                change { withSetting("Global", "decimalSeparator", it) }
                            }
                            Styler("NUMBERS", now) { change { withStyle("NUMBERS", it) } }
                        }
                        else -> {
                            title("Operators style")
                            words("Operators 1", "Operators1")
                            words("Operators 2 (separators required)", "Operators2")
                            Styler("OPERATORS", now) { change { withStyle("OPERATORS", it) } }
                            for (n in 1..8) {
                                title("Delimiter $n style")
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    slots("Open", "Delimiters", 3 * n - 3, 24, Modifier.weight(1f))
                                    slots("Escape", "Delimiters", 3 * n - 2, 24, Modifier.weight(1f))
                                    slots("Close", "Delimiters", 3 * n - 1, 24, Modifier.weight(1f))
                                }
                                Styler("DELIMITERS$n", now, nesting = true) { change { withStyle("DELIMITERS$n", it) } }
                            }
                        }
                    }
                } }
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton({ problem = store.saveLanguages(all.toList()); if (problem == null) dismiss() }) { Text("Save & Close") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })

    naming?.let { old ->
        var text by rememberSaveable { mutableStateOf(old) }
        val used = text.trim() != old && all.any { it.name.equals(text.trim(), true) } || Languages.all.any { it.menu == text.trim() } || text.trim() == "User-Defined"
        AlertDialog({ naming = null }, title = { Text(if (old.isEmpty()) "Create New Language..." else "Rename Current Language Name", fontSize = 20.sp) }, text = {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name:") }, isError = used, supportingText = if (used) ({ Text("This name is already used.") }) else null)
        }, confirmButton = { TextButton({
            val wanted = text.trim()
            if (old.isEmpty()) all += UserLanguage.empty(wanted) else change { copy(attrs = attrs + ("name" to wanted)) }
            name = wanted
            naming = null
        }, enabled = text.isNotBlank() && !used) { Text("OK") } }, dismissButton = { TextButton({ naming = null }) { Text("Cancel") } })
    }
    if (removing) Question("Remove the current language", "Do you want to remove \"$name\"? It is gone after Save & Close.", no = { removing = false }) {
        removing = false
        all.removeAt(at)
        name = all.firstOrNull()?.name
    }
}

/** The Styler window of one style, opened by its button. */
@Composable
private fun Styler(style: String, language: UserLanguage, nesting: Boolean = false, change: (Map<String, String>) -> Unit) {
    var open by rememberSaveable(style) { mutableStateOf(false) }
    val item = language.styles.firstOrNull { it.attrs["name"] == style }?.attrs.orEmpty()
    val look = language.look(style)
    OutlinedButton({ open = true }, Modifier.padding(vertical = 4.dp)) {
        Text("Styler", color = if (look.color < 0) Color.Unspecified else Color(0xFF000000 or look.color.toLong()), fontWeight = if (look.bold) FontWeight.Bold else null,
            modifier = Modifier.background(look.background?.let { Color(0xFF000000 or it.toLong()) } ?: Color.Transparent))
    }
    if (open) AlertDialog({ open = false }, title = { Text("Styler Dialog: " + style.lowercase(), fontSize = 18.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            val used = item["colorStyle"]?.toIntOrNull() ?: 3
            val font = item["fontStyle"]?.toIntOrNull() ?: 0
            listOf(Triple("Foreground color", "fgColor", 1), Triple("Background color", "bgColor", 2)).forEach { (label, key, bit) ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ColorField(label, item[key]?.toIntOrNull(16)) { change(mapOf(key to StyleTable.hex(it), "colorStyle" to (used or bit).toString())) }
                    Ticked("Transparent", used and bit == 0) { on -> change(mapOf("colorStyle" to (if (on) used and bit.inv() else used or bit).toString())) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Bold" to 1, "Italic" to 2, "Underline" to 4).forEach { (label, bit) -> Ticked(label, font and bit != 0) { on -> change(mapOf("fontStyle" to (if (on) font or bit else font and bit.inv()).toString())) } }
            }
            if (nesting) {
                val inside = item["nesting"]?.toIntOrNull() ?: 0
                Text("Nesting", Modifier.padding(top = 8.dp), fontWeight = FontWeight.Medium)
                @Composable fun nested(label: String, bit: Int) = Ticked(label, inside and bit != 0) { on -> change(mapOf("nesting" to (if (on) inside or bit else inside and bit.inv()).toString())) }
                for (n in 1..8) nested("Delimiter $n", Nesting.delimiter(n))
                for (n in 1..8) nested("Keyword $n", Nesting.keywords(n))
                nested("Comment", Nesting.COMMENT)
                nested("Comment line", Nesting.LINE_COMMENT)
                nested("Operators 1", Nesting.OPERATORS_1)
                nested("Operators 2", Nesting.OPERATORS_2)
                nested("Numbers", Nesting.NUMBERS)
            }
        }
    }, confirmButton = { TextButton({ open = false }) { Text("OK") } })
}
