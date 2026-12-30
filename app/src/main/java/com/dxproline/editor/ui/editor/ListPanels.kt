package com.dxproline.editor.ui.editor

import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.editor.DocumentManager
import com.dxproline.editor.functionlist.Kind
import com.dxproline.editor.functionlist.Outline
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.syntax.TokenStyle
import com.dxproline.editor.ui.components.Strip
import com.dxproline.editor.ui.theme.*
import com.dxproline.editor.utils.CharacterRow
import com.dxproline.editor.utils.readablePath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
private fun Cell(text: String, modifier: Modifier, color: Color = Ink) =
    Text(text, modifier.padding(horizontal = 4.dp), fontSize = 13.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** View > Document List. A tap on the head of a column sorts by it, the third one brings the order of the tabs back. */
@Composable
internal fun DocumentList(manager: DocumentManager, run: (String) -> Unit) {
    var by by rememberSaveable { mutableIntStateOf(0) }
    var menuOf by remember { mutableStateOf<String?>(null) }
    val tabs = manager.tabs.toList().let { all ->
        val order: Comparator<Document> = when (by) {
            1, -1 -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name.substringBeforeLast('.') }
            else -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name.substringAfterLast('.', "") }
        }
        if (by == 0) all else all.sortedWith(if (by > 0) order else order.reversed())
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Panel)) {
            listOf("Name", "Ext.").forEachIndexed { i, title ->
                val column = i + 1
                Box(Modifier.weight(if (i == 0) 3f else 1f).clickable(onClickLabel = "Sort by $title") {
                    by = when (by) { column -> -column; -column -> 0; else -> column }
                }.heightIn(min = 34.dp), contentAlignment = Alignment.CenterStart) {
                    Cell(title + if (by == column) " ▲" else if (by == -column) " ▼" else "", Modifier.padding(start = if (i == 0) 24.dp else 0.dp))
                }
            }
        }
        HorizontalDivider(color = Border)
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(tabs, { _, tab -> tab.id }) { _, tab ->
                val color = manager.colors[tab.id]?.let { tabColor(it, active = false) }
                Box {
                Row(Modifier.fillMaxWidth().background(if (tab === manager.current) PressedFill else color ?: Color.Transparent)
                    .combinedClickable(onLongClickLabel = "Menu of ${tab.name}", onLongClick = { manager.current = tab; menuOf = tab.id }) { manager.current = tab }
                    .semantics { contentDescription = "Document ${tab.name}" }.heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(start = 6.dp)) { DiskSign(tab.modified, tab.readOnly) }
                    Cell(tab.name.substringBeforeLast('.').ifEmpty { tab.name } + if (tab.id in manager.pinned) "  (pinned)" else "", Modifier.weight(3f))
                    Cell(if ('.' in tab.name.drop(1)) "." + tab.name.substringAfterLast('.') else "", Modifier.weight(1f))
                }
                PanelMenu(menuOf == tab.id, { menuOf = null }, NppMenu.ofTab(tab.id in manager.pinned).children.orEmpty()
                    .flatMap { if (it.label == "Copy to Clipboard") it.children.orEmpty() else listOf(it) }.mapNotNull { entry -> entry.command?.let { entry.label to { run(it) } } })
                }
            }
        }
    }
}

@Composable
private fun DiskSign(modified: Boolean, readOnly: Boolean) = Canvas(Modifier.size(14.dp)) {
    drawRect(if (readOnly) NumberColor else if (modified) FailureInk else Accent)
    drawRect(Paper, Offset(size.width * .25f, 0f), Size(size.width * .5f, size.height * .35f))
    drawRect(Paper, Offset(size.width * .2f, size.height * .55f), Size(size.width * .6f, size.height * .45f))
}

/** View > Function List. */
@Composable
internal fun FunctionList(doc: Document, sortFirst: Boolean, keepSort: (Boolean) -> Unit, go: (Int, Int) -> Unit) {
    var sorted by rememberSaveable { mutableStateOf(sortFirst) }
    var wanted by rememberSaveable { mutableStateOf("") }
    var settings by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var folded by remember(doc.id) { mutableStateOf(emptySet<String>()) }
    var outline by remember(doc.id) { mutableStateOf<Pair<String, Outline?>?>(null) }
    val text = doc.value.text
    LaunchedEffect(doc.id, text, doc.language, reload) {
        if (outline != null) delay(400.milliseconds)
        val language = if (doc.name.endsWith(".kt") || doc.name.endsWith(".kts")) "kotlin" else doc.language
        outline = text to withContext(Dispatchers.Default) { Outline.of(text, language) }
    }
    val found = outline?.second
    val here = found?.at(doc.value.selection.end) ?: -1
    // Two classes may have the same name, so its order belongs to it.
    val keys = remember(found) { val seen = HashMap<String, Int>(); found?.entries.orEmpty().map { it.name + "\n" + seen.merge(it.name, 1, Int::plus) } }
    val shown = remember(found, sorted, wanted, folded) {
        val all = found?.entries.orEmpty()
        val asked = all.indices.filter { wanted.isBlank() || all[it].name.contains(wanted.trim(), ignoreCase = true) }.toSet()
        val inside = all.indices.groupBy { all[it].owner }
        val out = ArrayList<Pair<Int, Int>>()
        fun matches(i: Int): Boolean = i in asked || inside[i].orEmpty().any(::matches)
        fun add(owner: Int, depth: Int) {
            val children = inside[owner].orEmpty().filter(::matches)
            for (i in if (sorted) children.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { all[it].name }) else children) {
                out += i to depth
                if (keys[i] !in folded || wanted.isNotBlank()) add(i, depth + 1)
            }
        }
        add(-1, 0)
        out
    }
    val list = rememberLazyListState()
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(4.dp).background(Paper).border(1.dp, Border).padding(horizontal = 6.dp, vertical = 8.dp)) {
                BasicTextField(wanted, { wanted = it }, Modifier.fillMaxWidth().semantics { contentDescription = "Search functions" }, singleLine = true,
                    textStyle = TextStyle(fontSize = 13.sp, color = Ink), cursorBrush = SolidColor(Accent))
                if (wanted.isEmpty()) Text("Search", fontSize = 13.sp, color = DisabledInk)
            }
            Box(Modifier.background(if (sorted) PressedFill else Color.Transparent)) { PanelButton("A-Z", "Sort") { sorted = !sorted } }
            PanelButton("Reload") { reload++ }
            Box {
                PanelButton("⋮", "Preferences of the Function List") { settings = true }
                PanelMenu(settings, { settings = false }, listOf((if (sortFirst) "✓ " else "") + "Sort functions (A to Z) by default" to { keepSort(!sortFirst); sorted = !sortFirst }))
            }
        }
        HorizontalDivider(color = Border)
        Text(doc.name, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = Ink, fontWeight = FontWeight.Medium, maxLines = 1)
        if (outline != null && shown.isEmpty()) Text(when {
            found == null -> "There is no function list for the language of this document."
            found.entries.isEmpty() -> "Nothing was found in this document."
            else -> "No function has that name."
        }, Modifier.padding(horizontal = 12.dp), fontSize = 13.sp, color = SoftInk)
        LazyColumn(Modifier.fillMaxSize(), list) {
            itemsIndexed(shown) { _, (i, depth) ->
                val entry = found!!.entries[i]
                val holds = entry.kind == Kind.CLASS && found.entries.any { it.owner == i }
                Row(Modifier.fillMaxWidth().background(if (i == here) PressedFill else Color.Transparent).clickable {
                    // The list may be a moment older than the text.
                    val now = doc.value.text
                    val at = if (now.startsWith(entry.name, entry.offset)) entry.offset else now.indexOf(entry.name, maxOf(0, entry.offset - 5000))
                    if (at >= 0) go(at, at + entry.name.length)
                }.heightIn(min = 32.dp).padding(start = 4.dp + 14.dp * depth), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (!holds) "" else if (keys[i] in folded) "+" else "−", Modifier.clickable(holds, onClickLabel = "Fold ${entry.name}") {
                        folded = if (keys[i] in folded) folded - keys[i] else folded + keys[i]
                    }.width(22.dp).padding(start = 6.dp), fontSize = 15.sp, color = SoftInk)
                    Box(Modifier.size(15.dp).background(when (entry.kind) { Kind.CLASS -> ChangedLine; Kind.FUNCTION -> Accent; Kind.SECTION -> SavedLine }), Alignment.Center) {
                        Text(when (entry.kind) { Kind.CLASS -> "C"; Kind.FUNCTION -> "f"; Kind.SECTION -> "§" }, fontSize = 10.sp, lineHeight = 12.sp, color = Color.White)
                    }
                    Cell(entry.name, Modifier.padding(start = 2.dp))
                }
            }
        }
    }
}

/** View > Document Map. The whole text in small, the frame shows the part on the screen. It scrolls with the text when it is longer. */
@Composable
internal fun DocumentMap(doc: Document, index: LineIndex, vertical: ScrollState) {
    val scope = rememberCoroutineScope()
    val language = Languages[doc.language]
    val kept = remember(doc.id, language) { arrayOfNulls<Highlighter>(1) }
    val colors by produceState<Highlighter?>(null, doc.id, language, index) {
        val lexer = language.lexer ?: return@produceState run { value = null }
        val before = kept[0]
        if (before != null) delay(120.milliseconds)
        value = withContext(Dispatchers.Default) { before?.edited(index, Int.MAX_VALUE)?.upTo(index.lines) ?: Highlighter(lexer, index).upTo(index.lines) }.also { kept[0] = it }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(CanvasColor).semantics { contentDescription = "Document Map" }) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val height = constraints.maxHeight
        val pitch = with(density) { 3.dp.toPx() }
        val wide = with(density) { 1.5.dp.toPx() }
        fun total() = (vertical.maxValue.takeIf { it != Int.MAX_VALUE } ?: 0) + vertical.viewportSize
        /** The first line of the map, so that the frame goes from its top to its bottom. */
        fun first(lines: Int): Float {
            val more = lines - height / pitch
            return if (more <= 0 || vertical.maxValue <= 0) 0f else more * vertical.value / vertical.maxValue
        }
        val current by rememberUpdatedState(index)
        fun go(y: Float) {
            val lines = current.lines
            val place = (first(lines) + y / pitch) / lines
            val to = (place * total() - vertical.viewportSize / 2f).roundToInt().coerceIn(0, maxOf(0, vertical.maxValue))
            scope.launch { vertical.scrollTo(to) }
        }
        Canvas(Modifier.fillMaxSize().pointerInput(doc.id) { detectTapGestures { go(it.y) } }.pointerInput(doc.id) {
            // The map moves too while the text scrolls, so the way of the finger counts and not its place.
            var way = 0f
            detectVerticalDragGestures(onDragStart = { way = vertical.value.toFloat() }) { change, by ->
                change.consume()
                val room = minOf(height.toFloat(), current.lines * pitch) * (1 - vertical.viewportSize / total().toFloat().coerceAtLeast(1f))
                way = (way + by * vertical.maxValue / room.coerceAtLeast(1f)).coerceIn(0f, vertical.maxValue.toFloat())
                scope.launch { vertical.scrollTo(way.roundToInt()) }
            }
        }) {
            val map = colors
            val lines = map?.index ?: index
            val from = first(lines.lines)
            val plain = CodeInk.copy(alpha = .55f)
            val marks = BookmarkInk
            for (line in from.toInt()..minOf(lines.lines - 1, (from + size.height / pitch).toInt())) {
                val y = (line - from) * pitch
                val start = lines.starts[line]
                val end = minOf(lines.end(line), start + (size.width / wide).toInt())
                val tokens = map?.tokens(line..line)
                var next = 0
                var i = start
                var x = 0
                while (i < end) {
                    val c = lines.text[i]
                    if (c == '\t') { x += 4 - x % 4; i++; continue }
                    if (c == ' ') { x++; i++; continue }
                    while (tokens != null && next < tokens.size && tokens[next].end <= i) next++
                    val token = tokens?.getOrNull(next)?.takeIf { it.start <= i }
                    val stop = minOf(end, token?.end ?: tokens?.getOrNull(next)?.start ?: end)
                    var to = i + 1
                    while (to < stop && lines.text[to] != ' ' && lines.text[to] != '\t') to++
                    val color = token?.style?.let { if (dark) it.darkColor else it.color }?.takeIf { it != TokenStyle.PLAIN }?.let { Color(0xFF000000 or it.toLong()).copy(alpha = .6f) } ?: plain
                    drawRect(color, Offset(x * wide + 4, y), Size((to - i) * wide, pitch * .7f))
                    x += to - i
                    i = to
                }
                if (line in doc.bookmarks) drawCircle(marks, pitch, Offset(size.width - pitch * 2, y + pitch / 2))
            }
            val all = total().toFloat()
            if (all > 0) {
                val top = (vertical.value / all * lines.lines - from) * pitch
                val high = vertical.viewportSize / all * lines.lines * pitch
                drawRect(ActiveEdge.copy(alpha = .28f), Offset(0f, top), Size(size.width, high))
            }
        }
    }
}

/** Edit > Clipboard History, the newest text first. */
@Composable
internal fun ClipboardHistory(clips: List<String>, clear: () -> Unit, paste: (String) -> Unit) = Column(Modifier.fillMaxSize()) {
    Strip { PanelButton("Clear", "Clear the history", clips.isNotEmpty()) { clear() } }
    if (clips.isEmpty()) Text("Texts copied from now on appear here. Tap one to paste it.", Modifier.padding(12.dp), fontSize = 13.sp, color = SoftInk)
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(clips) { _, clip ->
            Text(clip.take(300).trim().replace(Regex("\\s*[\r\n]+\\s*"), " ⏎ ").ifEmpty { "(spaces)" }, Modifier.fillMaxWidth().clickable(onClickLabel = "Paste") { paste(clip) }
                .padding(horizontal = 10.dp, vertical = 9.dp), fontSize = 13.sp, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            HorizontalDivider(color = Border.copy(alpha = .5f))
        }
    }
}

/** Edit > Character Panel. A tap on the value or on the character inserts the character, elsewhere the text of the cell. */
@Composable
internal fun CharacterPanel(doc: Document, insert: (String) -> Unit) {
    val rows = remember(doc.format) { CharacterRow.table(doc.format) }
    val widths = listOf(52.dp, 44.dp, 78.dp, 92.dp, 92.dp, 112.dp)
    Column(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
        Row(Modifier.background(Panel)) {
            listOf("Value", "Hex", "Character", "HTML Name", "HTML Decimal", "HTML Hexadecimal").forEachIndexed { i, title ->
                Text(title, Modifier.width(widths[i]).padding(horizontal = 4.dp, vertical = 6.dp), fontSize = 12.sp, lineHeight = 14.sp, color = Ink)
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(rows) { _, row ->
                Row {
                    listOf(row.value.toString(), row.hex, row.shown, row.htmlName, row.decimal, row.hexadecimal).forEachIndexed { i, cell ->
                        val piece = if (i == 0 || i == 2) row.text.orEmpty() else cell
                        Box(Modifier.width(widths[i]).clickable(piece.isNotEmpty(), role = Role.Button) { insert(piece) }.heightIn(min = 36.dp), Alignment.CenterStart) {
                            Cell(cell, Modifier, if (i == 2) Accent else Ink)
                        }
                    }
                }
            }
        }
    }
}

/** The list of the open tabs, Window > Windows... in Notepad++. */
@Composable
internal fun WindowsDialog(manager: DocumentManager, save: (List<Document>) -> Unit, close: (List<Document>) -> Unit, copy: (String) -> Unit, dismiss: () -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(listOf(manager.current.id)) }
    var by by rememberSaveable { mutableStateOf("") }
    var last by remember { mutableStateOf("" to 0L) }
    val picked = manager.tabs.filter { it.id in chosen }
    fun path(tab: Document) = tab.file?.let { readablePath(it.uri) } ?: tab.name
    val columns: Map<String, Comparator<Document>> = remember { linkedMapOf(
        "Name" to compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }, "Path" to compareBy(String.CASE_INSENSITIVE_ORDER, ::path),
        "Type" to compareBy { Languages[it.language].menu }, "Size" to compareBy { it.value.text.length }, "Modified time" to compareBy { it.file?.lastModified ?: 0L }) }
    val tabs = manager.tabs.toList().let { all -> columns[by.removeSuffix("-")]?.let { all.sortedWith(if (by.endsWith("-")) it.reversed() else it) } ?: all }
    val format = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT) }
    AlertDialog(dismiss, title = { Text("Documents: ${tabs.size}", fontSize = 18.sp) }, text = {
        Column {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                columns.keys.forEach { name -> PanelButton(name + if (by == name) " ▲" else if (by == "$name-") " ▼" else "", "Sort by $name") {
                    by = when (by) { name -> "$name-"; "$name-" -> ""; else -> name } } }
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                itemsIndexed(tabs, { _, tab -> tab.id }) { _, tab ->
                    val on = tab.id in chosen
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) {
                        // A double tap goes to the document. The first tap must not wait for a second one.
                        val now = android.os.SystemClock.uptimeMillis()
                        if (last.first == tab.id && now - last.second < 300) { manager.current = tab; dismiss() }
                        last = tab.id to now
                        chosen = if (on) chosen - tab.id else chosen + tab.id
                    }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, null, Modifier.semantics { contentDescription = "Choose ${tab.name}" })
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(tab.name + if (tab.modified) " *" else "", maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            tab.file?.let { Text(path(tab), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.StartEllipsis) }
                            Text(listOfNotNull(Languages[tab.language].menu, com.dxproline.editor.utils.grouped(tab.value.text.length),
                                tab.file?.lastModified?.let { format.format(java.util.Date(it)) }).joinToString("   "), fontSize = 12.sp)
                        }
                    }
                }
            }
            HorizontalDivider(color = Border)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                PanelButton("Show", enabled = picked.size == 1) { manager.current = picked.single(); dismiss() }
                PanelButton("Save", "Save the chosen", picked.any { it.modified }) { dismiss(); save(picked) }
                PanelButton("Close", enabled = picked.isNotEmpty()) { dismiss(); close(picked) }
                PanelButton("Copy names", enabled = picked.isNotEmpty()) { copy(picked.joinToString("\r\n") { it.name }) }
                PanelButton("Copy paths", enabled = picked.isNotEmpty()) { copy(picked.joinToString("\r\n", transform = ::path)) }
            }
        }
    }, confirmButton = { androidx.compose.material3.TextButton(dismiss) { Text("OK") } })
}
