package com.dxproline.editor.ui.editor

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.editor.SearchReport
import com.dxproline.editor.editor.SearchState
import com.dxproline.editor.editor.SearchState.Page
import com.dxproline.editor.editor.SearchState.Tone
import com.dxproline.editor.search.SearchMode
import com.dxproline.editor.ui.components.Strip
import com.dxproline.editor.ui.theme.*
import com.dxproline.editor.utils.readablePath

/** Commands of the window that change texts or start a longer work. */
internal enum class SearchCommand { NEXT, PREVIOUS, COUNT, FIND_ALL, FIND_ALL_OPEN, REPLACE, REPLACE_ALL, REPLACE_ALL_OPEN, FIND_IN_FILES, REPLACE_IN_FILES, STOP, CHOOSE_FOLDER, FOLDER_OF_FILE, MARK_ALL, CLEAR_MARKS, COPY_MARKS }

/**
 * The Find window of Notepad++ with its pages Find, Replace and Mark. On a phone it stands above the text, so found
 * places stay visible. Options and buttons can be swiped to the side.
 */
@Composable
internal fun SearchPanel(state: SearchState, focus: FocusRequester, run: (SearchCommand) -> Unit, close: () -> Unit) {
    val page = state.page ?: return
    val screen = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    // A phone on its side has room for three rows, the buttons then stand beside the names of the pages.
    val low = screen < 480.dp
    Column(Modifier.fillMaxWidth().background(Panel).onPreviewKeyEvent { event ->
        val name = event.key
        if (name != Key.Escape && name != Key.F3) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown) {
            if (name == Key.Escape) close() else run(if (event.isShiftPressed) SearchCommand.PREVIOUS else SearchCommand.NEXT)
        }
        true
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(if (low) Modifier else Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                listOf(Page.FIND to "Find", Page.REPLACE to "Replace", Page.FILES to "Find in Files", Page.MARK to "Mark").forEach { (target, name) ->
                    Box(Modifier.selectable(page == target, role = Role.Tab) { state.page = target }
                        .background(if (page == target) Paper else Color.Transparent).height(34.dp).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center) { Text(name, fontSize = 13.sp, color = Ink) }
                }
            }
            if (low) Box(Modifier.weight(1f)) { Strip { Buttons(state, run) } }
            CloseButton("Close search", close)
        }
        HorizontalDivider(color = Border)
        Column(Modifier.heightIn(max = (screen / 2 - 60.dp).coerceAtLeast(120.dp)).verticalScroll(rememberScrollState())) {
            Row {
                Box(Modifier.weight(1f)) {
                    SearchField("Find what:", state.needle, { state.needle = it }, state.history, focus) { run(SearchCommand.NEXT) }
                }
                if ((page == Page.REPLACE || page == Page.FILES) && low) Box(Modifier.weight(1f)) { Replacement(state, run) }
            }
            if ((page == Page.REPLACE || page == Page.FILES) && !low) Replacement(state, run)
            if (page == Page.FILES) {
                if (low) Row {
                    Box(Modifier.weight(1f)) { Filters(state, run) }
                    Box(Modifier.weight(1f)) { Directory(state, run) }
                } else {
                    Filters(state, run)
                    Directory(state, run)
                }
            }
            if (low) Strip { Options(state); Modes(state) }
            else {
                Strip { Options(state) }
                Strip { Modes(state) }
                Strip { Buttons(state, run) }
            }
            StatusLine(state)
        }
        HorizontalDivider(color = Border)
    }
}

@Composable
private fun Replacement(state: SearchState, run: (SearchCommand) -> Unit) =
    SearchField("Replace with:", state.replacement, { state.replacement = it }, state.replacements) {
        if (state.page != Page.FILES) run(SearchCommand.REPLACE)
    }

@Composable
private fun Filters(state: SearchState, run: (SearchCommand) -> Unit) =
    SearchField("Filters:", state.filters, { state.filters = it }, state.earlierFilters, hint = "*.*   or   *.txt *.py !*.log !\\folder") { run(SearchCommand.FIND_IN_FILES) }

/** Android gives an app only folders that were chosen in the system window, so the directory cannot be written by hand. */
@Composable
private fun Directory(state: SearchState, run: (SearchCommand) -> Unit) {
    val folder = state.folder
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Directory:", Modifier.padding(end = 6.dp).widthIn(min = 78.dp), fontSize = 13.sp, color = Ink)
        Row(Modifier.weight(1f).height(34.dp).background(Paper).border(1.dp, Border), verticalAlignment = Alignment.CenterVertically) {
            Text(folder?.let { readablePath(it.uri) } ?: "Tap ... to choose a folder", Modifier.weight(1f).padding(horizontal = 6.dp).semantics { contentDescription = "Directory:" },
                fontSize = 14.sp, color = if (folder == null) SoftInk else Ink, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            listOf("..." to SearchCommand.CHOOSE_FOLDER, "<<" to SearchCommand.FOLDER_OF_FILE).forEach { (label, command) ->
                VerticalDivider(color = Border)
                Text(label, Modifier.clickable(onClickLabel = if (label == "...") "Choose a folder" else "Folder of the current file", role = Role.Button) { run(command) }
                    .padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 13.sp, color = Ink)
            }
        }
    }
}

@Composable
private fun Options(state: SearchState) {
    val page = state.page
    val regex = state.mode == SearchMode.REGEX
    if (page == Page.MARK) Check("Purge for each search", state.purge) { state.purge = it }
    if (page == Page.FILES) {
        Check("In all sub-folders", state.subfolders) { state.subfolders = it }
        Check("In hidden folders", state.hiddenFolders) { state.hiddenFolders = it }
    } else if (page != Page.MARK) Check("Backward direction", state.backwards) { state.backwards = it }
    Check("Match whole word only", state.wholeWord && !regex, !regex) { state.wholeWord = it }
    Check("Match case", state.matchCase) { state.matchCase = it }
    if (page == Page.FILES) return
    Check("Wrap around", state.wrap) { state.wrap = it }
    Check("In selection", state.inSelection) { state.inSelection = it }
}

@Composable
private fun Modes(state: SearchState) {
    listOf(SearchMode.NORMAL to "Normal", SearchMode.EXTENDED to "Extended (\\n, \\r, \\t, \\0, \\x...)",
        SearchMode.REGEX to "Regular expression").forEach { (mode, name) ->
        Row(Modifier.selectable(state.mode == mode, role = Role.RadioButton) { state.mode = mode }.height(34.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RadioButton(state.mode == mode, null, Modifier.size(20.dp))
            Text(name, Modifier.padding(start = 6.dp), fontSize = 13.sp, color = Ink)
        }
    }
    Check(". matches newline", state.dotMatchesNewline, state.mode == SearchMode.REGEX) { state.dotMatchesNewline = it }
}

@Composable
private fun Buttons(state: SearchState, run: (SearchCommand) -> Unit) {
    @Composable fun button(name: String, command: SearchCommand) {
        val active = !state.busy && (state.needle.isNotEmpty() || command == SearchCommand.CLEAR_MARKS || command == SearchCommand.COPY_MARKS)
        Box(Modifier.padding(4.dp).border(1.dp, if (active || dark) Border else Color(0xFFDDDDDD)).background(Paper)
            .clickable(active, role = Role.Button) { run(command) }.height(34.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(name, fontSize = 13.sp, color = if (active) Ink else DisabledInk, maxLines = 1)
        }
    }
    when (state.page) {
        Page.FIND -> {
            button("Find Next", SearchCommand.NEXT)
            button("Count", SearchCommand.COUNT)
            button("Find All in Current Document", SearchCommand.FIND_ALL)
            button("Find All in All Opened Documents", SearchCommand.FIND_ALL_OPEN)
        }
        Page.REPLACE -> {
            button("Find Next", SearchCommand.NEXT)
            button("Replace", SearchCommand.REPLACE)
            button("Replace All", SearchCommand.REPLACE_ALL)
            button("Replace All in All Opened Documents", SearchCommand.REPLACE_ALL_OPEN)
        }
        Page.FILES -> {
            button("Find All", SearchCommand.FIND_IN_FILES)
            button("Replace in Files", SearchCommand.REPLACE_IN_FILES)
            if (state.scanned >= 0) {
                PanelButton("Stop") { run(SearchCommand.STOP) }
                Text("${state.scanned} files", Modifier.padding(8.dp), fontSize = 13.sp, color = SoftInk)
            }
        }
        else -> {
            button("Mark All", SearchCommand.MARK_ALL)
            button("Clear all marks", SearchCommand.CLEAR_MARKS)
            button("Copy Marked Text", SearchCommand.COPY_MARKS)
        }
    }
    if (state.busy) CircularProgressIndicator(Modifier.padding(8.dp).size(16.dp), strokeWidth = 2.dp)
}

/** Search > Incremental Search, a single row under the text. */
@Composable
internal fun IncrementalBar(state: SearchState, focus: FocusRequester, typed: () -> Unit, step: (back: Boolean) -> Unit, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Panel).onPreviewKeyEvent { event ->
        if (event.key != Key.Escape) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown) close()
        true
    }) {
        HorizontalDivider(color = Border)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SearchField("Find:", state.needle, { state.needle = it; typed() }, emptyList(), focus) { step(false) }
            }
            Text("<", Modifier.clickable(onClickLabel = "Previous match") { step(true) }.padding(12.dp).semantics { contentDescription = "Previous match" }, color = Ink)
            Text(">", Modifier.clickable(onClickLabel = "Next match") { step(false) }.padding(12.dp).semantics { contentDescription = "Next match" }, color = Ink)
            Check("Match case", state.matchCase) { state.matchCase = it; typed() }
            CloseButton("Close search", close)
        }
        StatusLine(state)
    }
}

@Composable
internal fun CloseButton(name: String, click: () -> Unit) =
    Box(Modifier.size(40.dp, 34.dp).clickable(role = Role.Button, onClick = click).semantics { contentDescription = name },
        contentAlignment = Alignment.Center) { Text("×", fontSize = 20.sp, color = CloseMark) }

@Composable
private fun StatusLine(state: SearchState) {
    val status = state.status ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(status.text, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = when (status.tone) {
            Tone.DONE -> MessageInk
            Tone.WRAPPED -> WrappedInk
            Tone.FAILED -> FailureInk
        })
        if (status.hint != null) Text(status.hint, fontSize = 11.sp, color = SoftInk)
    }
}

@Composable
private fun Check(name: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.toggleable(on, enabled, Role.Checkbox, onValueChange = change).height(34.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, null, Modifier.size(20.dp), enabled)
        Text(name, Modifier.padding(start = 6.dp), fontSize = 13.sp, color = if (enabled) Ink else DisabledInk, maxLines = 1)
    }
}

/** One line with a list of earlier texts. A pasted end of a line stays, the search then looks for it. */
@Composable
private fun SearchField(
    label: String, text: String, change: (String) -> Unit, earlier: List<String>, focus: FocusRequester? = null, hint: String = "", enter: () -> Unit,
) {
    var value by remember { mutableStateOf(TextFieldValue(text, TextRange(0, text.length))) }
    // The window may take over another text while it is open.
    if (value.text != text) value = TextFieldValue(text, TextRange(0, text.length))
    var focused by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.padding(end = 6.dp).widthIn(min = if (earlier.isEmpty() && label == "Find:") 0.dp else 78.dp), fontSize = 13.sp, color = Ink)
        Row(Modifier.weight(1f).height(34.dp).background(Paper).border(1.dp, if (focused) PressedEdge else Border),
            verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(value, { next ->
                // Compared with the last letter, not with the text of the last frame. Several may come between two frames.
                val typed = next.text != value.text
                value = next
                if (typed) change(next.text)
            },
                Modifier.weight(1f).padding(horizontal = 6.dp).then(if (focus == null) Modifier else Modifier.focusRequester(focus))
                    .onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
                singleLine = true, textStyle = TextStyle(fontSize = 15.sp, color = Ink), cursorBrush = SolidColor(Ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { enter() }), decorationBox = { field ->
                    Box {
                        if (value.text.isEmpty() && hint.isNotEmpty()) Text(hint, fontSize = 13.sp, color = DisabledInk, maxLines = 1)
                        field()
                    }
                })
            if (earlier.isNotEmpty()) Box {
                Text("▼", Modifier.clickable(onClickLabel = "Earlier texts") { open = true }.padding(8.dp)
                    .semantics { contentDescription = "Earlier texts of $label" }, fontSize = 10.sp, color = Ink)
                DropdownMenu(open, { open = false }) {
                    earlier.forEach { one ->
                        DropdownMenuItem({ Text(one, maxLines = 1, overflow = TextOverflow.Ellipsis) }, { open = false; change(one) })
                    }
                }
            }
        }
    }
}

/** The Search results window. The newest search is unfolded, tapping a line goes to the place. */
@Composable
internal fun SearchResults(state: SearchState, font: TextStyle, visit: (SearchReport, SearchReport.File, Int) -> Unit, modifier: Modifier) {
    val folded = remember { mutableStateMapOf<Any, Boolean>() }
    val small = font.copy(fontSize = 13.sp, lineHeight = 20.sp)
    Column(modifier.background(Paper)) {
        HorizontalDivider(color = Border)
        Row(Modifier.fillMaxWidth().background(Panel), verticalAlignment = Alignment.CenterVertically) {
            Text("Search results", Modifier.weight(1f).padding(start = 8.dp), fontSize = 13.sp, color = Ink)
            if (state.reports.isNotEmpty()) Text("Clear all", Modifier.clickable { state.reports.clear() }.padding(8.dp), fontSize = 13.sp, color = Accent)
            CloseButton("Close search results") { state.showReports = false }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            state.reports.forEachIndexed { i, report ->
                val closed = folded[report] ?: (i > 0)
                item {
                    val options = listOfNotNull(when (report.query.mode) {
                        SearchMode.NORMAL -> "Normal"
                        SearchMode.EXTENDED -> "Extended"
                        SearchMode.REGEX -> "RegEx"
                    }, "Case".takeIf { report.query.matchCase }, "Word".takeIf { report.query.wholeWord }).joinToString("/")
                    Text((if (closed) "+ " else "− ") + "Search \"${report.query.needle.take(80)}\" (${report.total} ${if (report.total == 1L) "hit" else "hits"} in " +
                        "${report.files.size} ${if (report.files.size == 1) "file" else "files"} of ${report.searched} searched) [$options]" +
                        if (report.shown < report.total) " First ${report.shown} are listed." else "",
                        Modifier.fillMaxWidth().background(ReportFill).clickable { folded[report] = !closed }.padding(4.dp),
                        style = small, fontWeight = FontWeight.Bold, color = ReportInk)
                }
                if (!closed) report.files.forEach { file ->
                    val hidden = folded[file] ?: false
                    item {
                        Text((if (hidden) "+ " else "− ") + "${file.name} (${file.count} ${if (file.count == 1) "hit" else "hits"})",
                            Modifier.fillMaxWidth().background(FileFill).clickable { folded[file] = !hidden }.padding(4.dp),
                            style = small, fontWeight = FontWeight.Bold, color = FileInk)
                    }
                    if (!hidden) items(file.lines.size) { at ->
                        val line = file.lines[at]
                        Text(buildAnnotatedString {
                            append("Line ")
                            withStyle(SpanStyle(color = LineNumberInk)) { append(line.number.toString()) }
                            append(": ")
                            val start = length
                            append(line.text)
                            line.parts.forEach { addStyle(SpanStyle(HitInk, background = HitFill), start + it.first, start + it.last + 1) }
                        }, Modifier.fillMaxWidth().clickable { visit(report, file, line.first) }.padding(horizontal = 12.dp, vertical = 5.dp),
                            style = small, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
