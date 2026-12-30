package com.dxproline.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.styles.Override
import com.dxproline.editor.styles.StyleRow
import com.dxproline.editor.styles.StyleTable
import com.dxproline.editor.styles.Theme
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.ui.theme.Border
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun Int.color() = Color(0xFF000000 or toLong())

/** A box with one chosen value. A tap offers the others. */
@Composable
internal fun <T> Picker(label: String, all: List<T>, now: T, name: (T) -> String, modifier: Modifier = Modifier, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.DropdownList, onClickLabel = label) { open = true }.padding(vertical = 4.dp)) {
            Text(label, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth().border(1.dp, Border).padding(horizontal = 8.dp, vertical = 9.dp)) {
                Text(name(now), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("▾")
            }
        }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 360.dp)) {
            all.forEach { one -> DropdownMenuItem({ Text(name(one), fontWeight = if (one == now) FontWeight.Bold else null) }, { open = false; choose(one) }) }
        }
    }
}

@Composable
internal fun Ticked(label: String, on: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, change: (Boolean) -> Unit) =
    Row(modifier.toggleable(on, enabled, Role.Checkbox, onValueChange = change).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, null, enabled = enabled)
        Text(label, Modifier.padding(start = 6.dp), fontSize = 14.sp)
    }

private val Palette = listOf(
    0x000000, 0x993300, 0x333300, 0x003300, 0x003366, 0x000080, 0x333399, 0x333333, 0x800000, 0xFF6600, 0x808000, 0x008000, 0x008080, 0x0000FF, 0x666699, 0x808080,
    0xFF0000, 0xFF9900, 0x99CC00, 0x339966, 0x33CCCC, 0x3366FF, 0x800080, 0x969696, 0xFF00FF, 0xFFCC00, 0xFFFF00, 0x00FF00, 0x00FFFF, 0x00CCFF, 0x993366, 0xC0C0C0,
    0xFF99CC, 0xFFCC99, 0xFFFF99, 0xCCFFCC, 0xCCFFFF, 0x99CCFF, 0xCC99FF, 0xFFFFFF)

/** A color from a palette, mixed from three parts or written as a number. */
@Composable
internal fun ColorDialog(title: String, color: Int, pick: (Int) -> Unit, dismiss: () -> Unit) {
    var now by rememberSaveable { mutableIntStateOf(color) }
    var text by rememberSaveable { mutableStateOf(StyleTable.hex(color)) }
    fun set(next: Int) { now = next; text = StyleTable.hex(next) }
    AlertDialog(dismiss, title = { Text(title, fontSize = 20.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Palette.chunked(8).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { one ->
                        Box(Modifier.weight(1f).height(34.dp).padding(2.dp).background(one.color()).border(if (one == now) 3.dp else 1.dp, if (one == now) MaterialTheme.colorScheme.primary else Border)
                            .clickable(role = Role.Button) { set(one) }.semantics { contentDescription = "Color " + StyleTable.hex(one) })
                    }
                }
            }
            listOf("Red" to 16, "Green" to 8, "Blue" to 0).forEach { (name, shift) ->
                val part = now shr shift and 255
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.width(52.dp), fontSize = 13.sp)
                    Slider(part.toFloat(), { set(now and (255 shl shift).inv() or (it.toInt() shl shift)) }, Modifier.weight(1f).semantics { contentDescription = name }, valueRange = 0f..255f)
                    Text(part.toString(), Modifier.width(34.dp), fontSize = 13.sp)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(text, { next ->
                    text = next.filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }.take(6)
                    if (text.length == 6) now = text.toInt(16)
                }, Modifier.weight(1f), singleLine = true, label = { Text("RRGGBB") }, isError = text.length != 6)
                Box(Modifier.size(48.dp).background(now.color()).border(1.dp, Border))
            }
        }
    }, confirmButton = { TextButton({ pick(now) }, enabled = text.length == 6) { Text("OK") } }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

/** A field with a color. Without [color] the usual one is used. */
@Composable
internal fun ColorField(label: String, color: Int?, modifier: Modifier = Modifier, enabled: Boolean = true, pick: (Int) -> Unit) {
    var open by rememberSaveable(label) { mutableStateOf(false) }
    Row(modifier.clickable(enabled, role = Role.Button) { open = true }.heightIn(min = 44.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).background(if (enabled && color != null) color.color() else Color.Transparent).border(1.dp, Border), Alignment.Center) { if (color == null || !enabled) Text("–") }
        Text(label, Modifier.padding(start = 8.dp), fontSize = 14.sp)
    }
    if (open) ColorDialog(label, color ?: 0, { open = false; pick(it) }) { open = false }
}

/** The styles of the window and the text that this app draws. */
private val Globals = listOf("Global override", "Default Style", "Indent guideline style", "Brace highlight style", "Current line background colour", "Selected text colour", "Caret colour",
    "Line number margin", "Bookmark margin", "Change History modified", "Change History saved", "Fold", "White space symbol", "EOL custom color", "Smart Highlighting",
    "Find Mark Style", "Mark Style 1", "Mark Style 2", "Mark Style 3", "Mark Style 4", "Mark Style 5", "Active tab focused indicator", "Inactive tabs")
/** What of a global style is used: 1 the color, 2 the background. */
private fun partsOf(name: String) = when (name) {
    "Global override", "Default Style", "Line number margin", "Fold" -> 3
    "Current line background colour", "Selected text colour", "Bookmark margin", "Smart Highlighting", "Find Mark Style", "Inactive tabs" -> 2
    else -> if (name.startsWith("Mark Style")) 2 else 1
}
private fun rowsOf(table: StyleTable) = mutableStateMapOf<Pair<String?, String>, StyleRow>().apply { table.rows.forEach { put(it.lexer to it.name, it) } }
private val RowsSaver = Saver<SnapshotStateMap<Pair<String?, String>, StyleRow>, String>({ rows -> StyleTable(rows.values.map(StyleRow::tidy)).write().getOrNull() }, { StyleTable.read(it).getOrNull()?.let(::rowsOf) })
private val WordsSaver = Saver<SnapshotStateMap<String, String>, HashMap<String, String>>({ HashMap(it) }, { saved -> mutableStateMapOf<String, String>().apply { putAll(saved) } })
private typealias Begun = HashMap<String, Pair<SnapshotStateMap<Pair<String?, String>, StyleRow>, SnapshotStateMap<String, String>>>
/** For each theme its changes as in a file, extensions included. */
private val BegunSaver = Saver<Begun, HashMap<String, String>>(
    { begun -> HashMap<String, String>().apply { begun.forEach { (theme, now) -> StyleTable(now.first.values.map(StyleRow::tidy), now.second).write().getOrNull()?.let { put(theme, it) } } } },
    { saved -> Begun().apply { saved.forEach { (theme, xml) -> StyleTable.read(xml).getOrNull()?.let { put(theme, rowsOf(it) to mutableStateMapOf<String, String>().apply { putAll(it.extensions) }) } } } })
private const val SEARCH = "searchResult"

/** Settings > Style Configurator. Nothing changes before Save & Close. */
@Composable
internal fun StyleConfigurator(store: StyleStore, night: Boolean, importTheme: () -> Unit, dismiss: () -> Unit) {
    // The phone can go dark meanwhile, what was begun for one mode is not saved for the other.
    val dark = rememberSaveable { night }
    var theme by rememberSaveable { mutableStateOf(store.chosen(dark)) }
    var language by rememberSaveable { mutableStateOf<String?>(null) }
    var style by rememberSaveable { mutableStateOf("Default Style") }
    var problem by remember { mutableStateOf(false) }
    // Changes of one theme, a change of the theme starts with what was saved for it.
    val begun = rememberSaveable(saver = BegunSaver) { HashMap() }
    val rows = rememberSaveable(theme, saver = RowsSaver) { begun[theme]?.first ?: rowsOf(store.changed(theme)) }
    val extensions = rememberSaveable(theme, saver = WordsSaver) { begun[theme]?.second ?: mutableStateMapOf<String, String>().apply { putAll(store.changed(theme).extensions) } }
    // They are there again when the user comes back to the theme.
    begun[theme] = rows to extensions
    var global by rememberSaveable { mutableStateOf((if (dark) Languages.looks.dark else Languages.looks.light)?.global.orEmpty()) }
    val names = remember(store.imported) { store.names() }
    val tables by produceState<Pair<StyleTable, Theme>?>(null, theme) {
        value = withContext(Dispatchers.IO) {
            val base = store.base(dark)
            val table = if (theme == StyleStore.standard(dark)) base else store.table(theme)
            base to Theme(table, StyleTable(emptyList()), store.base(false), dark)
        }
    }
    val (base, original) = tables ?: return
    fun now(name: String): StyleRow = rows[language to name] ?: original.themed(language, name)?.copy(lexer = language, name = name) ?: base.named(language, name).firstOrNull() ?: StyleRow(language, name, 0)
    fun change(edit: StyleRow.() -> StyleRow) { rows[language to style] = now(style).edit() }
    val languages = remember { listOf<String?>(null) + Languages.all.filter { it.allStyles.isNotEmpty() }.sortedBy { it.menu.lowercase() }.map { it.id } + SEARCH }
    val styles = when (language) {
        null -> Globals
        SEARCH -> listOf("Search Header", "File Header", "Line Number", "Hit Word")
        else -> Languages[language!!].allStyles.map { it.name }
    }
    val row = now(style)
    val parts = if (language == null) partsOf(style) else if (language == SEARCH && style == "Line Number") 1 else 3
    AlertDialog(dismiss, title = { Text("Style Configurator", fontSize = 20.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Picker(if (dark) "Select theme (dark mode):" else "Select theme:", names, theme, StyleStore::label) { theme = it }
            Picker("Language:", languages, language, { if (it == null) "Global Styles" else if (it == SEARCH) "Search result" else Languages[it].menu.ifEmpty { "JavaScript (embedded)" } }) {
                language = it
                style = when (it) { null -> "Default Style"; SEARCH -> "Hit Word"; else -> Languages[it].allStyles.first().name }
            }
            Picker("Style:", styles, style, { it.replace("colour", "color") }) { style = it }
            val default = original.themed(null, "Default Style").let { rows[null to "Default Style"] ?: it }
            Text("AaBbCc 0123 { }", Modifier.fillMaxWidth().padding(vertical = 6.dp).background((row.activeBackground ?: default?.activeBackground ?: 0xFFFFFF).color()).border(1.dp, Border).padding(10.dp),
                color = (row.activeForeground ?: default?.activeForeground ?: 0).color(), fontFamily = EditorFont, fontWeight = if (row.bold) FontWeight.Bold else null,
                fontSize = ((if (language == null) row.size else null) ?: default?.size ?: 10).let { (it + 6).coerceIn(12, 30).sp }, fontStyle = if (row.italic) FontStyle.Italic else null, textDecoration = if (row.underline) TextDecoration.Underline else null)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (parts and 1 != 0) ColorField("Foreground color", row.foreground) { color -> change { withForeground(color) } }
                if (parts and 2 != 0) ColorField("Background color", row.background) { color -> change { withBackground(color) } }
            }
            if (language != null && language != SEARCH || style == "Global override") FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("Bold" to 1, "Italic" to 2, "Underline" to 4).forEach { (name, bit) ->
                    val font = row.fontStyle ?: 0
                    Ticked(name, font and bit != 0) { on -> change { copy(fontStyle = if (on) font or bit else font and bit.inv()) } }
                }
            }
            if (language == null && (style == "Default Style" || style == "Global override"))
                Picker("Font size:", (5..28).toList(), row.size ?: 10, Int::toString) { size -> change { copy(size = size) } }
            if (style == "Global override" && language == null) listOf(Override.FOREGROUND to "Enable global foreground color", Override.BACKGROUND to "Enable global background color",
                Override.SIZE to "Enable global font size", Override.BOLD to "Enable global bold font style", Override.ITALIC to "Enable global italic font style",
                Override.UNDERLINE to "Enable global underline font style").forEach { (part, label) -> Ticked(label, part in global) { global = if (it) global + part else global - part } }
            val id = language
            if (id != null && id != SEARCH) {
                OutlinedTextField(extensions[id].orEmpty(), { extensions[id] = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("User ext.:") },
                    supportingText = { Text("Default ext.: " + Languages[id].extensions.joinToString(" ").ifEmpty { "none" }, maxLines = 2) })
                if (Languages[id].wordsOf(style) != null) OutlinedTextField(row.words, { words -> change { copy(words = words) } }, Modifier.fillMaxWidth(), maxLines = 5, label = { Text("User-defined keywords:") },
                    supportingText = { Text("Words are separated by spaces.") })
            }
            Row {
                TextButton({ rows.clear(); extensions.clear(); global = emptySet() }, enabled = rows.isNotEmpty() || extensions.isNotEmpty() || global.isNotEmpty()) { Text("Undo all my changes") }
                TextButton(importTheme) { Text("Import...") }
            }
            if (problem) Text("Could not save. Check free storage space.", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton({
        val words = extensions.mapValues { it.value.replace(".", " ").trim() }.filterValues { it.isNotEmpty() }
        if (store.save(dark, theme, StyleTable(rows.values.map(StyleRow::tidy), words), global)) dismiss() else problem = true
    }) { Text("Save & Close") } }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}
