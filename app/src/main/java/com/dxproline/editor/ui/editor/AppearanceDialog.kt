package com.dxproline.editor.ui.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.R
import com.dxproline.editor.data.storage.Look
import com.dxproline.editor.data.storage.Settings
import com.dxproline.editor.styles.StyleTable
import com.dxproline.editor.styles.Theme
import com.dxproline.editor.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun rgb(color: Int) = Color(0xFF000000 or color.toLong())
private fun Int.chosen() = takeIf { it >= 0 }

/** What the settings say about the window, for the colors in ui/theme. */
internal val Settings.appearance get() = Appearance(skin, icons, accent.chosen(), lightPaper.chosen(), darkPaper.chosen(), backdrop, strength)

private val Accents = listOf("Violet" to 0x5B3FDB, "Blue" to 0x1565C0, "Teal" to 0x00796B, "Green" to 0x2E7D32, "Orange" to 0xC75300, "Red" to 0xC62828, "Pink" to 0xAD1457, "Gray" to 0x546E7A)
private val LightPapers = listOf("White" to 0xFFFFFF, "Cream" to 0xFFF9E8, "Sand" to 0xF5EBDC, "Mint" to 0xEDF8F1, "Sky" to 0xEDF5FC, "Lilac" to 0xF4F0FC, "Pearl" to 0xF1F1F1)
private val DarkPapers = listOf("Black" to 0x000000, "Coal" to 0x16161A, "Graphite" to 0x26272C, "Navy" to 0x0E1A2B, "Pine" to 0x10201A, "Plum" to 0x21162B, "Cocoa" to 0x251A15)

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 16.dp, bottom = 6.dp), fontWeight = FontWeight.Medium)

/** One of several things to choose from, with a frame around the chosen one. */
@Composable
private fun Card(label: String, chosen: Boolean, width: Int, choose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.width(width.dp).selectable(chosen, role = Role.RadioButton, onClick = choose), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.fillMaxWidth().clip(shape).border(if (chosen) 3.dp else 1.dp, if (chosen) Accent else Border, shape), content = content)
        Text(label, Modifier.padding(vertical = 4.dp), fontSize = 12.sp, fontWeight = if (chosen) FontWeight.Bold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Sideways(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), content = content)

/** Chosen words side by side, as long as they fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Words(all: List<T>, now: T, label: (T) -> String, choose: (T) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    all.forEach { one ->
        val shape = RoundedCornerShape(20.dp)
        Box(Modifier.clip(shape).background(if (one == now) PressedFill else Color.Transparent).border(1.dp, if (one == now) Accent else Border, shape)
            .selectable(one == now, role = Role.RadioButton) { choose(one) }.heightIn(min = 40.dp).padding(horizontal = 14.dp), Alignment.Center) {
            Text(label(one), color = Ink, fontSize = 14.sp, fontWeight = if (one == now) FontWeight.Bold else null)
        }
    }
}

/** Colors as circles. The first one takes the color from the look, the last one opens the palette. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Dots(title: String, usual: Color, all: List<Pair<String, Int>>, now: Int?, choose: (Int?) -> Unit) {
    // Closed when the phone goes dark meanwhile, a color begun for one mode must not come to the other.
    var mixing by rememberSaveable(title, dark) { mutableStateOf(false) }
    val own = now != null && all.none { it.second == now }
    @Composable fun dot(name: String, color: Color?, chosen: Boolean, sign: String, press: () -> Unit) {
        Box(Modifier.size(44.dp).selectable(chosen, role = Role.RadioButton, onClick = press).semantics { contentDescription = "$title: $name" }, Alignment.Center) {
            Box(Modifier.size(if (chosen) 40.dp else 34.dp).clip(CircleShape).background(color ?: Color.Transparent).border(if (chosen) 3.dp else 1.dp, if (chosen) Accent else NumberColor, CircleShape), Alignment.Center) {
                val back = color?.let { it.toArgb() and 0xFFFFFF }
                Text(sign, color = if (back == null) Ink else rgb(readable(0x808080, back)), fontSize = 14.sp)
            }
        }
    }
    FlowRow {
        dot("Match look", usual, now == null, "A") { choose(null) }
        all.forEach { (name, color) -> dot(name, rgb(color), now == color, "") { choose(color) } }
        dot("Custom color", now?.takeIf { own }?.let(::rgb), own, "+") { mixing = true }
    }
    if (mixing) ColorDialog(title, now ?: (usual.toArgb() and 0xFFFFFF), { mixing = false; choose(it) }) { mixing = false }
}

/** A small window with the colors of a look. */
@Composable
private fun Preview(skin: Skin) {
    val one = skin.palette(dark)
    val classic = skin == Skin.CLASSIC
    Column(Modifier.fillMaxWidth().background(rgb(one.paper))) {
        Row(Modifier.fillMaxWidth().height(20.dp).padding(horizontal = 6.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            listOf(one.accent, one.ink, one.ink, one.ink).forEach { Box(Modifier.size(8.dp).background(rgb(it), RoundedCornerShape(if (classic) 1.dp else 3.dp))) }
        }
        Row(Modifier.fillMaxWidth().background(rgb(one.panel)).padding(top = 3.dp)) {
            val shape = if (classic) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp)
            Column(Modifier.padding(start = 4.dp).width(38.dp).clip(shape).background(rgb(one.canvas))) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(if (classic && !dark) Color(0xFFFAAA3C) else rgb(one.accent)))
                Spacer(Modifier.height(9.dp))
            }
        }
        Column(Modifier.fillMaxWidth().background(rgb(one.canvas)).padding(6.dp), Arrangement.spacedBy(5.dp)) {
            listOf(.55f to one.accent, .85f to one.ink, .7f to one.soft).forEach { (wide, color) -> Box(Modifier.fillMaxWidth(wide).height(4.dp).background(rgb(color), RoundedCornerShape(2.dp))) }
        }
    }
}

/** The colors of a theme as they look in a short text. */
private class Sample(val name: String, val paper: Int, val ink: Int, val word: Int, val text: Int, val note: Int, val number: Int)

private fun sampleOf(store: StyleStore, name: String, dark: Boolean): Sample? {
    val table = store.table(name) ?: return null
    val theme = Theme(table, store.changed(name), store.base(false), dark)
    fun of(style: String) = theme.row("cpp", style)?.activeForeground ?: theme.ink
    return Sample(name, theme.paper, theme.ink, of("INSTRUCTION WORD"), of("STRING"), of("COMMENT LINE"), of("NUMBER"))
}

@Composable
private fun Gallery(store: StyleStore, dark: Boolean, failed: () -> Unit) {
    var chosen by remember(dark) { mutableStateOf(store.chosen(dark)) }
    val samples by produceState(emptyList<Sample>(), dark, store.imported) {
        value = withContext(Dispatchers.IO) { store.names().mapNotNull { sampleOf(store, it, dark) } }
            // Themes for this mode first, each of them can be used in both.
            .sortedBy { (contrast(it.paper, 0) < contrast(it.paper, 0xFFFFFF)) != dark }
    }
    if (samples.isEmpty()) CircularProgressIndicator(Modifier.padding(12.dp))
    Sideways {
        samples.forEach { one ->
            Card(if (one.name == StyleStore.standard(dark)) "Default" else StyleStore.label(one.name), chosen == one.name, 132, { if (store.choose(dark, one.name)) chosen = one.name else failed() }) {
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(rgb(one.note))) { append("// sample\n") }
                    withStyle(SpanStyle(rgb(one.word))) { append("if") }
                    append(" (a > ")
                    withStyle(SpanStyle(rgb(one.number))) { append("10") }
                    append(")\n  b = ")
                    withStyle(SpanStyle(rgb(one.text))) { append("\"hi\"") }
                }, Modifier.fillMaxWidth().background(rgb(one.paper)).padding(8.dp), color = rgb(one.ink), fontFamily = EditorFont, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
    }
}

/** Settings > Appearance. Every change shows at once behind the window. */
@Composable
internal fun AppearanceDialog(settings: Settings, store: StyleStore, choosePicture: () -> Unit, editStyles: () -> Unit, dismiss: () -> Unit) {
    var problem by remember { mutableStateOf(false) }
    AlertDialog(dismiss, title = { Text("Appearance") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Words(Look.entries, settings.look, { when (it) { Look.LIGHT -> "Light"; Look.DARK -> "Dark"; Look.PHONE -> "Same as phone" } }) { settings.look = it }
            Heading("Look")
            Sideways {
                Skin.entries.forEach { one -> Card(one.label, settings.skin == one, 96, { settings.skin = one; settings.icons = one.icons }) { Preview(one) } }
            }
            Heading("Icons")
            Sideways {
                IconSet.entries.forEach { set ->
                    Card(set.label, settings.icons == set, 94, { settings.icons = set }) {
                        Row(Modifier.fillMaxWidth().background(Paper).padding(8.dp), Arrangement.SpaceBetween) {
                            listOf(R.drawable.npp_new_file, R.drawable.npp_save_file, R.drawable.npp_find).forEach {
                                Image(painterResource(iconOf(it, set)), null, Modifier.size(24.dp), colorFilter = if (set == IconSet.LINES) ColorFilter.tint(Ink) else null)
                            }
                        }
                    }
                }
            }
            Heading("Accent color")
            Dots("Accent color", rgb(settings.skin.palette(dark).accent), Accents, settings.accent.takeIf { it >= 0 }) { settings.accent = it ?: -1 }
            Heading(if (dark) "Text background (dark mode)" else "Text background (light mode)")
            val paper = (if (dark) settings.darkPaper else settings.lightPaper).takeIf { it >= 0 }
            Dots("Background", if (paper == null) CanvasColor else rgb(settings.skin.palette(dark).canvas), if (dark) DarkPapers else LightPapers, paper) { if (!store.forgetPaper(dark)) problem = true else if (dark) settings.darkPaper = it ?: -1 else settings.lightPaper = it ?: -1 }
            Spacer(Modifier.height(8.dp))
            Words(Backdrop.entries, settings.backdrop, Backdrop::label) { if (it == Backdrop.PICTURE && picture == null) choosePicture() else settings.backdrop = it }
            if (settings.backdrop != Backdrop.PLAIN) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Intensity", Modifier.padding(end = 10.dp), fontSize = 14.sp)
                Slider(settings.strength.toFloat(), { settings.strength = it.toInt() }, Modifier.weight(1f).semantics { contentDescription = "Intensity" }, valueRange = 5f..60f)
            }
            if (settings.backdrop == Backdrop.PICTURE) TextButton(choosePicture) { Text("Another picture...") }
            Heading("Text colors")
            Gallery(store, dark) { problem = true }
            if (problem) Text("Could not save. Check free storage space.", color = MaterialTheme.colorScheme.error)
            TextButton(editStyles) { Text("Edit individual colors...") }
            val usual = Appearance()
            TextButton({
                settings.skin = usual.skin; settings.icons = usual.icons; settings.accent = -1; settings.lightPaper = -1; settings.darkPaper = -1
                settings.backdrop = usual.backdrop; settings.strength = usual.strength
            }, enabled = settings.appearance != usual) { Text("Back to the classic look") }
        }
    }, confirmButton = { TextButton(dismiss) { Text("Close") } })
}
