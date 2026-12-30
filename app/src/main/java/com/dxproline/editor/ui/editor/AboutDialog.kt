package com.dxproline.editor.ui.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val NOTEPAD_PLUS_PLUS = "https://notepad-plus-plus.org/"

/** The texts in assets/legal. */
internal enum class LegalText(val label: String, val file: String) {
    LICENSE("License", "license.txt"),
    NOTICES("Third-party notices", "notices.txt"),
    PRIVACY("Privacy", "privacy.txt"),
}

/** Paragraphs without the line breaks of a printed page, so the text fits any width. Entries of a list stay apart. */
internal fun paragraphs(text: String): List<String> = text.replace("\r\n", "\n").split(Regex("\n[ \t]*\n+")).map { block ->
    block.trim('\n').lines().map { it.trim() }.filter { it.isNotEmpty() }.fold("") { all, line ->
        if (all.isEmpty()) line else if (line.startsWith("- ")) "$all\n$line" else "$all $line"
    }
}.filter { it.isNotEmpty() }

/** What the app is and what inspired it. The texts that have to go with it are behind one link. */
@Composable
internal fun AboutDialog(dismiss: () -> Unit) {
    val device = LocalContext.current
    val name = stringResource(R.string.app_name)
    val version = remember { device.packageManager.getPackageInfo(device.packageName, 0).versionName }
    val bits = if (android.os.Process.is64Bit()) "64-bit" else "32-bit"
    val built = remember { try { device.assets.open("build-time.txt").bufferedReader().use { it.readText().trim() } } catch (_: java.io.IOException) { "" } }
    var legal by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<LegalText?>(null) }
    val shown = open
    if (shown != null) {
        val text by produceState<List<String>?>(null, shown) {
            value = withContext(Dispatchers.IO) { paragraphs(device.assets.open("legal/" + shown.file).bufferedReader().use { it.readText() }) }
        }
        AlertDialog({ open = null }, title = { Text(shown.label) }, text = {
            text?.let { all ->
                SelectionContainer { LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { items(all.size) { Text(all[it], fontSize = 13.sp) } } }
            } ?: CircularProgressIndicator()
        }, confirmButton = { TextButton({ open = null }) { Text("Back") } })
        return
    }
    if (legal) {
        AlertDialog({ legal = false }, title = { Text("Legal") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$name uses some files of Notepad++, so it is also free software under the GNU General Public License, version 3 or later. " +
                    "It comes without any warranty. You may share and change it under that license, and whoever gives you the app also has to offer you its source code.")
                Column { LegalText.entries.forEach { one -> TextButton({ open = one }) { Text(one.label) } } }
            }
        }, confirmButton = { TextButton({ legal = false }) { Text("Back") } })
        return
    }
    AlertDialog(dismiss, text = {
        // All of it scrolls, also the name of the app, so nothing is cut off on a phone on its side or with large letters.
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            if (built.isNotEmpty()) Text("Build time: $built", Modifier.align(Alignment.End), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            // The picture of the launcher icon is wider than what the launcher shows of it.
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)).background(colorResource(R.color.launcher)), Alignment.Center) {
                Image(painterResource(R.drawable.dx_launcher_art), null, Modifier.requiredSize(108.dp))
            }
            val type = MaterialTheme.typography
            val links = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
            Centered("$name $version ($bits)", type.headlineSmall.copy(color = MaterialTheme.colorScheme.onSurface), Modifier.semantics { heading() })
            Centered("A text and code editor for advanced Android users.", type.bodyMedium)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Centered("Created by", type.labelLarge)
            Centered("Jiří Dlabal", type.headlineMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold))
            Centered("College student and developer", type.labelLarge)
            Centered("A passion for Notepad++ led to building a similar editor for phones.", type.bodyMedium)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Centered("$name is an independent app inspired by Notepad++, the text editor for Windows by Don Ho. " +
                "It is not affiliated with or endorsed by Notepad++ or Don Ho.", type.bodySmall)
            Centered("The original Notepad++ is a separate program with its own license, the GNU General Public License.", type.bodySmall)
            Text(buildAnnotatedString { withLink(LinkAnnotation.Url(NOTEPAD_PLUS_PLUS, links)) { append("notepad-plus-plus.org") } }, style = type.bodySmall)
            TextButton({ legal = true }) { Text("Legal", fontSize = 12.sp) }
        }
    }, confirmButton = { TextButton(dismiss) { Text("Close") } })
}

@Composable
private fun Centered(text: String, style: TextStyle, modifier: Modifier = Modifier) = Text(text, modifier, textAlign = TextAlign.Center, style = style)
