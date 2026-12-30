package com.dxproline.editor.ui.editor

import android.annotation.SuppressLint
import kotlin.time.Duration.Companion.milliseconds
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.R
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.hash.Checksums
import com.dxproline.editor.hash.HashAlgorithm
import com.dxproline.editor.redact.CharacterRange
import com.dxproline.editor.utils.wordAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@Composable
private fun Check(label: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) =
    Row(Modifier.toggleable(on, enabled, Role.Checkbox, onValueChange = change).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, null, enabled = enabled)
        Text(label, Modifier.padding(start = 8.dp))
    }

@Composable
private fun Radio(label: String, on: Boolean, choose: () -> Unit) =
    Row(Modifier.selectable(on, role = Role.RadioButton, onClick = choose).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(on, null)
        Text(label, Modifier.padding(start = 8.dp))
    }

/** The hashes of a text, one for each line with [lines]. As in Notepad++, an empty line stays empty. */
internal fun digests(text: String, algorithm: HashAlgorithm, lines: Boolean, cancel: () -> Boolean = { false }): String =
    if (text.isEmpty()) "" else if (!lines) Checksums.text(text, algorithm, cancel)
    else text.replace("\r\n", "\n").replace('\r', '\n').split('\n').joinToString("\r\n") { if (it.isEmpty()) "" else Checksums.text(it, algorithm, cancel) }

/** Tools > MD5 > Generate... and the same for SHA. */
@Composable
internal fun HashTextDialog(algorithm: HashAlgorithm, copy: (String) -> Unit, dismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var lines by rememberSaveable { mutableStateOf(false) }
    var tooLong by remember { mutableStateOf(false) }
    val result by produceState("", text, lines) {
        value = withContext(Dispatchers.Default) {
            try {
                digests(text, algorithm, lines) { !isActive }
            } catch (_: java.nio.charset.CharacterCodingException) {
                "This text cannot be written in UTF-8."
            }
        }
    }
    AlertDialog(dismiss, title = { Text("Generate ${algorithm.jca} digest", fontSize = 20.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(text, { next ->
                // Shorter is always allowed, longer texts would stop the field for seconds.
                if (next.length > maxOf(MOST_HASHED, text.length)) tooLong = true
                else if (next != text) {
                    // After a refusal the field reports its old text once more, the message must stay then.
                    text = next
                    tooLong = false
                }
            }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 6, label = { Text("Text") }, isError = tooLong,
                supportingText = if (tooLong) ({ Text("Not added: this field holds at most 100,000 characters.") }) else null)
            Check("Treat each line as a separate string", lines) { lines = it }
            SelectionContainer { Text(result.let { if (it.length > MOST_SHOWN) it.take(MOST_SHOWN) + "..." else it }, Modifier.fillMaxWidth().heightIn(min = 40.dp), fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
        }
    }, confirmButton = { TextButton({ copy(result) }, enabled = result.isNotEmpty()) { Text("Copy to Clipboard") } },
        dismissButton = { TextButton(dismiss) { Text("Close") } })
}
private const val MOST_SHOWN = 20_000
private const val MOST_HASHED = 100_000

/** Tools > MD5 > Generate from files... [digest] returns a line of the result. */
@Composable
internal fun HashFilesDialog(algorithm: HashAlgorithm, digest: suspend (uri: String, HashAlgorithm) -> String, copy: (String) -> Unit, dismiss: () -> Unit) {
    var files by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var working by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) files = uris.map { it.toString() } }
    val result = remember(files) { mutableStateListOf<String>() }
    LaunchedEffect(files) {
        working = true
        for (uri in files) result += digest(uri, algorithm)
        working = false
    }
    AlertDialog(dismiss, title = { Text("Generate ${algorithm.jca} digest from files", fontSize = 20.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            TextButton({ try { picker.launch(arrayOf("*/*")) } catch (_: android.content.ActivityNotFoundException) { } }, enabled = !working) { Text("Choose files to generate ${algorithm.jca}...") }
            SelectionContainer { Text(result.joinToString("\n"), Modifier.fillMaxWidth().heightIn(min = 40.dp), fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }, confirmButton = { TextButton({ copy(result.joinToString("\r\n")) }, enabled = result.isNotEmpty() && !working) { Text("Copy to Clipboard") } },
        dismissButton = { TextButton(dismiss) { Text("Close") } })
}

/** Search > Find characters in range... It stays open and [find] selects one character after another. */
@Composable
internal fun CharacterRangeDialog(find: (IntRange, backwards: Boolean, wrap: Boolean) -> String?, dismiss: () -> Unit) {
    var kind by rememberSaveable { mutableIntStateOf(0) }
    var from by rememberSaveable { mutableStateOf("0") }
    var to by rememberSaveable { mutableStateOf("255") }
    var backwards by rememberSaveable { mutableStateOf(false) }
    var wrap by rememberSaveable { mutableStateOf(true) }
    var status by rememberSaveable { mutableStateOf("") }
    val range = when (kind) {
        0 -> CharacterRange.UNICODE_NON_ASCII
        1 -> CharacterRange.ASCII
        else -> try { CharacterRange.decimal(from, to) } catch (_: IllegalArgumentException) { null }
    }
    AlertDialog(dismiss, title = { Text("Find Characters in Range...", fontSize = 20.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Radio("Non-ASCII characters (128 and above)", kind == 0) { kind = 0 }
            Radio("ASCII characters (0-127)", kind == 1) { kind = 1 }
            Radio("Custom range (0-255):", kind == 2) { kind = 2 }
            if (kind == 2) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val number = KeyboardOptions(keyboardType = KeyboardType.Number)
                OutlinedTextField(from, { from = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f), singleLine = true, isError = range == null, keyboardOptions = number, label = { Text("From") })
                OutlinedTextField(to, { to = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f), singleLine = true, isError = range == null, keyboardOptions = number, label = { Text("To") })
            }
            FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                Text("Direction", Modifier.padding(end = 12.dp))
                Radio("Up", backwards) { backwards = true }
                Spacer(Modifier.width(12.dp))
                Radio("Down", !backwards) { backwards = false }
            }
            Check("Wrap around", wrap) { wrap = it }
            if (status.isNotEmpty()) Text(status)
        }
    }, confirmButton = { TextButton({ status = find(range!!, backwards, wrap) ?: "" }, enabled = range != null) { Text("Find") } },
        dismissButton = { TextButton(dismiss) { Text("Close") } })
}

/** Run a Macro Multiple Times. An empty name stands for the current macro. */
@Composable
internal fun MultiMacroDialog(macros: Macros, run: (name: String, times: Int?) -> Unit, dismiss: () -> Unit) {
    val names = remember(macros.saved.toList(), macros.current) { (if (macros.current.isEmpty()) emptyList() else listOf("")) + macros.saved.map { it.name } }
    var chosen by rememberSaveable { mutableStateOf(names.firstOrNull()) }
    var toEnd by rememberSaveable { mutableStateOf(false) }
    var times by rememberSaveable { mutableStateOf("1") }
    val count = times.toIntOrNull()?.takeIf { it > 0 }
    AlertDialog(dismiss, title = { Text("Run a Macro Multiple Times", fontSize = 20.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Macro to run")
            names.forEach { name -> Radio(name.ifEmpty { "Current recorded macro" }, name == chosen) { chosen = name } }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Radio("Run", !toEnd) { toEnd = false }
            OutlinedTextField(times, { times = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(), enabled = !toEnd, singleLine = true,
                isError = !toEnd && count == null, label = { Text("times") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Radio("Run until the end of file", toEnd) { toEnd = true }
        }
    }, confirmButton = { TextButton({ run(chosen!!, if (toEnd) null else count) }, enabled = chosen in names && (toEnd || count != null)) { Text("Run") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

private val KeysSaver = listSaver<MutableState<Shortcut?>, Any>({ state -> state.value?.let { listOf(it.code, it.ctrl, it.alt, it.shift) } ?: emptyList() }, {
    mutableStateOf(if (it.isEmpty()) null else Shortcut.of(it[0] as Int, it[1] as Boolean, it[2] as Boolean, it[3] as Boolean))
})

/** The Shortcut window: a name and the keys of a hardware keyboard. [save] returns what went wrong. */
@Composable
internal fun ShortcutDialog(title: String, name: String, keys: Shortcut?, command: String?, named: Boolean = true, taken: (String) -> Boolean, save: (String, Shortcut?) -> String?, dismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(name) }
    var chosen by rememberSaveable(saver = KeysSaver) { mutableStateOf(keys) }
    var held by rememberSaveable { mutableStateOf(listOf(keys?.ctrl == true, keys?.alt == true, keys?.shift == true)) }
    var choosing by remember { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val result = chosen?.copy(ctrl = held[0], alt = held[1], shift = held[2])
    val clash = result?.let { Shortcuts.usedBy(it, command) }
    // A letter alone would make it impossible to write that letter.
    val plain = result != null && command?.startsWith(Macros.EDITOR) != true && !result.ctrl && !result.alt && (Shortcut.nameOf(result.key).length == 1 || Shortcut.nameOf(result.key) in setOf("Enter", "Tab", "Space", "Up", "Down", "Left", "Right", "Home", "End", "Del", "PgUp", "PgDn") || Shortcut.nameOf(result.key).startsWith("Num"))
    val used = text.trim() != name && taken(text.trim())
    AlertDialog(dismiss, title = { Text(title, fontSize = 20.sp) }, text = {
        val active = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(active) { if (active && named) focus.requestWhenDrawn() }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (!named) Text(name, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
            else OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, label = { Text("Name:") }, isError = used,
                supportingText = if (used) ({ Text("This name is already used.") }) else null)
            // On a phone a name is enough. Keys that were chosen before stay.
            if (!named || NppMenu.complete) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("Ctrl", "Alt", "Shift").forEachIndexed { i, label -> Check(label, held[i]) { on -> held = held.mapIndexed { j, old -> if (i == j) on else old } } }
            }
            Box {
                TextButton({ choosing = true }) { Text("Key: " + (chosen?.let { Shortcut.nameOf(it.key) } ?: "None") + "  ▼") }
                DropdownMenu(choosing, { choosing = false }, Modifier.heightIn(max = 300.dp)) {
                    DropdownMenuItem({ Text("None") }, { chosen = null; choosing = false })
                    Shortcut.keys.forEach { key -> DropdownMenuItem({ Text(Shortcut.nameOf(key)) }, { chosen = Shortcut(key); choosing = false }) }
                }
            }
            Text("The keys work with a hardware keyboard.", fontSize = 12.sp)
            if (plain) Text("Without Ctrl or Alt this key could not be used for writing.", color = MaterialTheme.colorScheme.error)
            else if (clash != null) Text("${result.label} is already used by \"${clash.substringAfterLast('/')}\". It will do this instead.")
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton({ problem = save(text.trim(), result) }, enabled = text.isNotBlank() && !used && !plain) { Text("OK") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

/** Modify Shortcut/Delete Macro... and the same for the commands of the Run menu. */
@Composable
internal fun SavedDialog(title: String, names: List<String>, modify: (String) -> Unit, delete: (String) -> Unit, dismiss: () -> Unit) {
    AlertDialog(dismiss, title = { Text(title, fontSize = 20.sp) }, text = {
        if (names.isEmpty()) Text("Nothing is saved here.")
        LazyColumn {
            items(names.size) { at ->
                val name = names[at]
                val label = name.substringAfter(": ")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(label)
                        if (NppMenu.complete) Shortcuts.of(name)?.let { Text(it, fontSize = 12.sp) }
                    }
                    PanelButton("Modify", "Modify $label") { modify(name) }
                    PanelButton("Delete", "Delete $label") { delete(name) }
                }
            }
        }
    }, confirmButton = { TextButton(dismiss) { Text("Close") } })
}

/** Run > Run... An address of a page goes to the browser, anything else is the name of an app. */
@Composable
internal fun RunDialog(apps: suspend () -> List<String>, run: (String) -> Unit, save: (String) -> Unit, dismiss: () -> Unit) {
    var line by rememberSaveable { mutableStateOf("") }
    var all by remember { mutableStateOf<List<String>?>(null) }
    var listing by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(listing) { if (listing && all == null) all = apps() }
    AlertDialog(dismiss, title = { Text("Run...", fontSize = 20.sp) }, text = {
        val active = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(active) { if (active) focus.requestWhenDrawn() }
        Column {
            OutlinedTextField(line, { line = it }, Modifier.fillMaxWidth().focusRequester(focus), maxLines = 4, label = { Text("App or web address") },
                supportingText = { Text("The name of an app or the address of a page. It may contain $(CURRENT_WORD), $(FILE_NAME), $(FULL_CURRENT_PATH), $(CURRENT_LINESTR) and others.") })
            TextButton({ listing = !listing }) { Text(if (listing) "Hide the apps" else "Choose an app...") }
            if (listing) {
                if (all == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(all.orEmpty().size) { at -> val app = all.orEmpty()[at]; Text(app, Modifier.fillMaxWidth().clickable(role = Role.Button) { line = app; listing = false }.padding(vertical = 10.dp)) }
                }
            }
        }
    }, confirmButton = { TextButton({ run(line) }, enabled = line.isNotBlank()) { Text("Run") } },
        dismissButton = { Row {
            TextButton({ save(line.trim()) }, enabled = line.isNotBlank()) { Text("Save...") }
            TextButton(dismiss) { Text("Cancel") }
        } })
}

/** Fills in the variables of RunDlg.cpp of Notepad++. In an address of a page they are encoded. */
internal fun expandVariables(line: String, doc: Document, path: String): String {
    val value = doc.value
    val text = value.text
    val name = doc.name
    val lines = LineIndex(text)
    val at = lines.lineAt(value.selection.end)
    val folder = path.substringBeforeLast('/', "")
    val values = mapOf(
        "FULL_CURRENT_PATH" to path, "CURRENT_DIRECTORY" to folder, "FILE_NAME" to name, "NAME_PART" to name.substringBeforeLast('.'),
        "EXT_PART" to if ('.' in name) "." + name.substringAfterLast('.') else "", "NPP_DIRECTORY" to "", "NPP_FULL_FILE_PATH" to "",
        "CURRENT_LINE" to at.toString(), "CURRENT_COLUMN" to (value.selection.end - lines.starts[at]).toString(),
        "CURRENT_LINESTR" to text.substring(lines.starts[at], lines.end(at)),
        "CURRENT_WORD" to if (value.selection.collapsed) wordAt(text, value.selection.end) else text.substring(value.selection.min, value.selection.max))
    val address = isAddress(line)
    // One pass, so a value that looks like a variable stays as it is.
    return Regex("""\$\(([A-Z_]+)\)""").replace(line) { found ->
        val given = values[found.groupValues[1]]?.take(4000) ?: return@replace found.value
        if (address) java.net.URLEncoder.encode(given, "UTF-8").replace("+", "%20") else given
    }.trim()
}

internal fun isAddress(line: String) = line.trim().let { it.startsWith("https://", true) || it.startsWith("http://", true) }

/** ? > Debug Info... Nothing in it says who the user is or what is open. */
@SuppressLint("ConfigurationScreenWidthHeight") // The information is about the screen, not about the window.
@Composable
internal fun DebugInfoDialog(manager: com.dxproline.editor.editor.DocumentManager, settings: com.dxproline.editor.data.storage.Settings, copy: (String) -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    val screen = LocalConfiguration.current
    val text = remember {
        val app = context.packageManager.getPackageInfo(context.packageName, 0)
        val memory = Runtime.getRuntime()
        listOf(
            "${context.getString(R.string.app_name)} ${app.versionName} (build ${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(app)})",
            "Installed: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(app.lastUpdateTime))}",
            "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SUPPORTED_ABIS.firstOrNull()}",
            "Screen: ${screen.screenWidthDp} x ${screen.screenHeightDp} dp, ${screen.densityDpi} dpi, font x${screen.fontScale}",
            "Memory: ${(memory.totalMemory() - memory.freeMemory()) shr 20} of ${memory.maxMemory() shr 20} MB",
            "Languages: ${screen.locales.toLanguageTags()}",
            "Open tabs: ${manager.tabs.size}, unsaved ${manager.tabs.count { it.modified }}",
            "Current text: ${manager.current.value.text.length} characters, ${manager.current.language}, ${manager.current.format.label}",
            "Dark mode: ${settings.look}, zoom ${settings.zoom}, word wrap ${settings.wordWrap}, tab size ${settings.tabSize}",
            "Backup: ${settings.backup}",
        ).joinToString("\n")
    }
    AlertDialog(dismiss, title = { Text("Debug Info", fontSize = 20.sp) }, text = { SelectionContainer { Text(text, Modifier.verticalScroll(rememberScrollState())) } },
        confirmButton = { TextButton(dismiss) { Text("OK") } }, dismissButton = { TextButton({ copy(text) }) { Text("Copy debug info into clipboard") } })
}

/** Shown when a macro takes longer. */
@Composable
internal fun PlayingDialog(cancel: () -> Unit) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(400.milliseconds); late = true }
    if (late) AlertDialog({}, title = { Text("Playback", fontSize = 20.sp) }, text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(cancel) { Text("Cancel") } })
}
