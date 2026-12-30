package com.dxproline.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.storage.Backup
import com.dxproline.editor.data.storage.BackupMode
import com.dxproline.editor.data.storage.CompletionMode
import com.dxproline.editor.data.storage.Look
import com.dxproline.editor.data.storage.PrintColors
import com.dxproline.editor.data.storage.SearchEngine
import com.dxproline.editor.data.storage.Settings
import com.dxproline.editor.ui.theme.PressedFill
import com.dxproline.editor.utils.grouped
import java.text.DateFormat
import java.util.Date

internal enum class Page(val label: String) { GENERAL("General"), EDITING("Editing"), NEW("New Document"), PRINT("Print"), BACKUP("Backup"), SEARCH("Search Engine"), MISC("Date and Time") }

@Composable
private fun Title(text: String) = Text(text, Modifier.padding(top = 10.dp, bottom = 2.dp), fontWeight = FontWeight.Medium)

@Composable
private fun <T> Choices(title: String, all: List<T>, now: T, label: (T) -> String, note: (T) -> String? = { null }, choose: (T) -> Unit) {
    Title(title)
    all.forEach { one ->
        Row(Modifier.fillMaxWidth().selectable(one == now, role = Role.RadioButton) { choose(one) }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RadioButton(one == now, null)
            Column(Modifier.padding(start = 8.dp)) {
                Text(label(one))
                note(one)?.let { Text(it, fontSize = 12.sp) }
            }
        }
    }
}

@Composable
private fun Switched(label: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = change).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, null)
        Text(label, Modifier.padding(start = 8.dp))
    }
}

/** Null for an empty or a wrong format. The letters are those of Windows, t and tt stand for AM and PM. */
internal fun formatDate(format: String, date: Date): String? = try {
    if (format.isBlank()) null else java.text.SimpleDateFormat(windowsFormat(format), java.util.Locale.getDefault()).format(date)
} catch (_: IllegalArgumentException) {
    null
}

/** Windows and Java differ in the day of the week, which is ddd or dddd in Windows, and in AM and PM. */
private fun windowsFormat(format: String): String = format.split("'").mapIndexed { i, part ->
    if (i % 2 == 1) part else part.replace("dddd", "EEEE").replace("ddd", "EEE").replace(Regex("t+"), "a").replace(Regex("g+"), "G")
}.joinToString("'")

/** Settings > Preferences. Every change takes effect at once, as in Notepad++. */
@Composable
internal fun PreferencesDialog(settings: Settings, showBackups: () -> Unit, start: Page = Page.GENERAL, dismiss: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(start) }
    AlertDialog(dismiss, title = { Text("Preferences") }, text = {
        Column {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Page.entries.forEach { one ->
                    Box(Modifier.selectable(one == page, role = Role.Tab) { page = one }
                        .background(if (one == page) PressedFill else Color.Transparent).padding(horizontal = 7.dp, vertical = 10.dp)) { Text(one.label) }
                }
            }
            key(page) { Column(Modifier.verticalScroll(rememberScrollState())) {
                when (page) {
                    Page.GENERAL -> {
                        Choices("Dark mode", Look.entries, settings.look, Look::label) { settings.look = it }
                        Title("View")
                        Switched("Symbol bar above the keyboard", settings.symbolBar) { settings.symbolBar = it }
                        Switched("Indent guide", settings.indentGuides) { settings.indentGuides = it }
                        Title("Searching")
                        Switched("Remember searched texts", settings.keepSearches) { settings.keepSearches = it }
                    }
                    Page.EDITING -> {
                        Choices("Tab size", Settings.TAB_SIZES, settings.tabSize, Int::toString) { settings.tabSize = it }
                        Choices("Indent using", listOf(false, true), settings.indentWithTabs, { if (it) "Tab character" else "Space characters" }) {
                            settings.indentWithTabs = it
                        }
                        Title("While typing")
                        Switched("Auto-indent", settings.autoIndent) { settings.autoIndent = it }
                        Switched("Auto-insert ( [ { \" '", settings.autoPair) { settings.autoPair = it }
                        Switched("Auto-completion on each input", settings.suggestions) { settings.suggestions = it }
                        Switched("Enter confirms the offered word", settings.enterTakesWord) { settings.enterTakesWord = it }
                        if (settings.suggestions) Choices("Offer", CompletionMode.entries, settings.completion, CompletionMode::label) { settings.completion = it }
                        Switched("Function parameters hint on input", settings.parameterHints) { settings.parameterHints = it }
                        Switched("Smart highlighting", settings.smartHighlighting) { settings.smartHighlighting = it }
                    }
                    Page.NEW -> {
                        Choices("Format (Line ending)", Settings.NEW_ENDINGS, settings.newEnding, { NppMenu.lineEndings.getValue(it) }) { settings.newEnding = it }
                        Choices("Encoding", FileEncoding.basic, settings.newFormat, { it.label }, { if (it === FileEncoding.ANSI) "Windows-1250" else null }) {
                            settings.newFormat = it
                        }
                    }
                    Page.PRINT -> {
                        Title("Print")
                        Switched("Print line number", settings.printNumbers) { settings.printNumbers = it }
                        Choices("Color Options", PrintColors.entries, settings.printColors, PrintColors::label) { settings.printColors = it }
                    }
                    Page.SEARCH -> {
                        Choices("Search Engine (for command \"Search on Internet\")", SearchEngine.entries, settings.searchEngine, SearchEngine::label) { settings.searchEngine = it }
                        OutlinedTextField(settings.ownSearch, { settings.ownSearch = it }, Modifier.fillMaxWidth(), settings.searchEngine == SearchEngine.OWN, singleLine = true,
                            supportingText = { Text("Example: https://www.google.com/search?q=$(CURRENT_WORD)") })
                    }
                    Page.MISC -> {
                        Title("Customize insert Date Time")
                        var format by rememberSaveable { mutableStateOf(settings.dateFormat) }
                        val sample = formatDate(format, Date())
                        OutlinedTextField(format, {
                            format = it
                            if (formatDate(it, Date()) != null) settings.dateFormat = it
                        }, Modifier.fillMaxWidth(), singleLine = true, isError = sample == null,
                            supportingText = { Text(sample ?: "This is not a valid date format.") })
                    }
                    Page.BACKUP -> {
                        Choices("Backup on save", BackupMode.entries, settings.backup, BackupMode::label, { mode ->
                            when (mode) {
                                BackupMode.NONE -> "Previous versions are not kept."
                                BackupMode.SIMPLE -> "The previous version of every file"
                                BackupMode.VERBOSE -> "Up to ${mode.versions} previous versions of every file"
                            }
                        }) { settings.backup = it }
                        Text("Unless None is chosen, texts of tabs closed without saving and texts from longer editing are kept too. They stay in this app and " +
                            "disappear when it is uninstalled.", Modifier.padding(top = 8.dp), fontSize = 12.sp)
                        TextButton(showBackups) { Text("Show backups...") }
                    }
                }
            } }
        }
    }, confirmButton = { TextButton(dismiss) { Text("Close") } })
}

/** Older texts, the newest first. A tap opens one in a new tab, so nothing is overwritten. */
@Composable
internal fun BackupsDialog(actions: EditorActions, dismiss: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    val backups by produceState<List<Backup>?>(null) { value = actions.backups() }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    if (asking) Question("Backups", "Delete all backups? This cannot be undone.", no = { asking = false }) {
        actions.clearBackups()
        dismiss()
    } else AlertDialog(dismiss, title = { Text("Backups") }, text = {
        val list = backups
        when {
            list == null -> CircularProgressIndicator()
            list.isEmpty() -> Text("There are no backups yet.")
            else -> LazyColumn(Modifier.fillMaxWidth()) {
                items(list.size, { list[it].id }) { at ->
                    val one = list[at]
                    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Open in a new tab") { dismiss(); actions.restore(one) }.padding(vertical = 8.dp)) {
                        Text(one.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text("${format.format(Date(one.time))}, ${one.reason.label}, ${grouped(one.length)} characters", fontSize = 12.sp)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(dismiss) { Text("Close") } },
        dismissButton = { TextButton({ asking = true }, enabled = !backups.isNullOrEmpty()) { Text("Delete all") } })
}
