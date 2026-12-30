package com.dxproline.editor.ui.editor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.plugins.PluginCatalog
import com.dxproline.editor.plugins.Plugins
import com.dxproline.editor.wakatime.Coding
import com.dxproline.editor.wakatime.WakaTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun megabytes(bytes: Long) = "%.1f MB".format(java.util.Locale.ROOT, maxOf(bytes, 100_000L) / 1_000_000.0)

/** Plugins > Plugins... Nothing is downloaded before the user asks for it. [wanted] is the language that was to be run. */
@Composable
internal fun PluginsDialog(plugins: Plugins, wanted: String?, choose: () -> Unit, dismiss: () -> Unit) {
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val installed = plugins.installed
    val offers = remember(wanted) { PluginCatalog.offers.sortedByDescending { wanted != null && wanted in it.languages } }
    offers.firstOrNull { it.release.id == removing }?.let { one ->
        AlertDialog({ removing = null }, text = { Text("Remove ${one.name}? You can install it again.") },
            confirmButton = { TextButton({ plugins.remove(one.release.id); removing = null }) { Text("Remove") } }, dismissButton = { TextButton({ removing = null }) { Text("Cancel") } })
        return
    }
    AlertDialog(dismiss, title = { Text("Plugins", fontSize = 20.sp) }, text = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(if (wanted != null && installed != null && installed.none { wanted in it.languages }) "To run this code, install its plugin." else "Optional add-ons that run your code. Install only what you need.", fontSize = 14.sp)
                if (!PluginCatalog.published) Text("The packages cannot be downloaded yet. Install them from a file.", Modifier.padding(top = 6.dp), fontSize = 13.sp)
                plugins.note?.let { Text(it, Modifier.padding(top = 6.dp), MaterialTheme.colorScheme.primary, fontSize = 14.sp) }
                if (plugins.busy == "") Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator({ plugins.progress }, Modifier.weight(1f))
                    TextButton(plugins::cancel) { Text("Cancel") }
                }
            }
            items(offers.size, { offers[it].release.id }) { at ->
                val one = offers[at]
                val id = one.release.id
                val here = installed?.firstOrNull { it.id == id }
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(one.name, fontWeight = FontWeight.Medium)
                            Text(one.about, fontSize = 13.sp)
                            Text(if (here != null) "Installed, version ${here.version}, ${megabytes(one.unpacked)}, ${one.license}" else "${megabytes(one.release.size)}, installed ${megabytes(one.unpacked)}, ${one.license}", fontSize = 12.sp)
                        }
                        val update = here != null && plugins.updateOf(id)
                        if (plugins.busy == id) TextButton(plugins::cancel) { Text("Cancel") }
                        else if (here == null || update) { if (PluginCatalog.published) TextButton({ plugins.install(id) }, Modifier.semantics { contentDescription = "Install ${one.name}" }, plugins.busy == null) { Text(if (update) "Update" else "Install") } }
                        if (here != null && plugins.busy != id) TextButton({ removing = id }, Modifier.semantics { contentDescription = "Remove ${one.name}" }, plugins.busy == null) { Text("Remove") }
                    }
                    if (plugins.busy == id) LinearProgressIndicator({ plugins.progress }, Modifier.fillMaxWidth())
                }
            }
            item { Text("A plugin runs without the internet and cannot see your files. SQL works with an empty database in the memory.", fontSize = 12.sp) }
        }
    }, confirmButton = { TextButton(dismiss) { Text("Close") } }, dismissButton = { TextButton(choose, enabled = plugins.busy == null) { Text("Install from file...") } })
}

/** Plugins > WakaTime... It says what is sent before anything can be. */
@Composable
internal fun WakaTimeDialog(coding: Coding, dismiss: () -> Unit) {
    // Not kept with the state of the window, Android writes that to the storage.
    var key by remember { mutableStateOf("") }
    var hide by rememberSaveable { mutableStateOf(coding.hide) }
    var problem by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val on = coding.on
    val state by produceState(coding.state, on) { while (true) { value = coding.state; delay(500) } }
    AlertDialog(dismiss, title = { Text("WakaTime", fontSize = 20.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            Text("WakaTime measures the time you spend coding. It is a service of another company and needs its account.", fontSize = 14.sp)
            Text("Nothing is sent until you turn it on. Then the app sends the name of the file and its path in the open folder, the project (the name of the folder), the language, the time, the number of lines, " +
                "the place of the caret and whether the file was saved. The content of a file is never sent.", fontSize = 14.sp)
            if (on) Text(if (problem) "Could not save the key." else when (state) {
                WakaTime.State.READY -> "WakaTime is on."
                WakaTime.State.NEED_KEY -> "WakaTime did not accept the API key. Enter it again."
                WakaTime.State.RETRY -> "WakaTime is on. Records are waiting to be sent."
                WakaTime.State.STORAGE_ERROR -> "Records could not be saved. Check the free space."
                WakaTime.State.OFF -> "WakaTime is starting."
            }, fontWeight = FontWeight.Medium)
            else if (problem) Text("Could not save the key.", color = MaterialTheme.colorScheme.error)
            OutlinedTextField(key, { key = it; problem = false }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(if (on) "New API key" else "API key") },
                supportingText = { Text("From wakatime.com, Settings, API Key.") }, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password))
            Row(Modifier.fillMaxWidth().toggleable(hide, role = Role.Checkbox) { hide = it }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(hide, null)
                Text("Hide file names", Modifier.padding(start = 8.dp))
            }
        }
    }, confirmButton = {
        TextButton({ scope.launch { if (coding.enable(key, hide)) key = "" else problem = true } }, enabled = key.isNotBlank() || on && hide != coding.hide) { Text(if (on) "Save" else "Turn on") }
    }, dismissButton = { Row {
        if (on) TextButton({ coding.disable(); key = "" }) { Text("Turn off") }
        TextButton(dismiss) { Text("Close") }
    } })
}
