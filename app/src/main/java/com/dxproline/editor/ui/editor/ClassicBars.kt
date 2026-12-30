package com.dxproline.editor.ui.editor

import com.dxproline.editor.columns.Multiple
import com.dxproline.editor.columns.Rectangle
import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.*
import com.dxproline.editor.R
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.data.model.LineEnding
import com.dxproline.editor.editor.DocumentManager
import com.dxproline.editor.lines.EditMenu
import com.dxproline.editor.ui.theme.*
import com.dxproline.editor.utils.grouped
import kotlin.math.abs
import kotlin.math.roundToInt

/** From this width, the bars use the desktop proportions. Narrower ones are packed for a phone. */
internal val WideLayout = 800.dp

private class Tool(val name: String, @param:DrawableRes val icon: Int, val command: String? = null)

// Order and separators follow toolBarIcons in Notepad_plus.cpp. Run and Stop are of this app and stand where a phone shows them at once.
private val tools = listOf(
    listOf(Tool("New", R.drawable.npp_new_file, "New"), Tool("Open", R.drawable.npp_open_file, "Open"),
        Tool("Save", R.drawable.npp_save_file, "Save"), Tool("Save All", R.drawable.npp_save_all, "Save All")),
    listOf(Tool("Run Code", R.drawable.npp_run_code, "Run Code"), Tool("Stop Code", R.drawable.npp_stop_code, "Stop Code")),
    listOf(Tool("Close", R.drawable.npp_close_file, "Close"), Tool("Close All", R.drawable.npp_close_all, "Close All"),
        Tool("Print", R.drawable.npp_print, "Print")),
    listOf(Tool("Cut", R.drawable.npp_cut, "Cut"), Tool("Copy", R.drawable.npp_copy, "Copy"),
        Tool("Paste", R.drawable.npp_paste, "Paste")),
    listOf(Tool("Undo", R.drawable.npp_undo, "Undo"), Tool("Redo", R.drawable.npp_redo, "Redo")),
    listOf(Tool("Find", R.drawable.npp_find, "Find"), Tool("Replace", R.drawable.npp_find_replace, "Replace")),
    listOf(Tool("Zoom In", R.drawable.npp_zoom_in, "Zoom +"), Tool("Zoom Out", R.drawable.npp_zoom_out, "Zoom -")),
    listOf(Tool("Synchronize Vertical Scrolling", R.drawable.npp_sync_v, "Sync Vertical"),
        Tool("Synchronize Horizontal Scrolling", R.drawable.npp_sync_h, "Sync Horizontal")),
    listOf(Tool("Word wrap", R.drawable.npp_wrap, "Word wrap"),
        Tool("Show All Characters", R.drawable.npp_all_chars, NppMenu.SYMBOLS + "Show All Characters"),
        Tool("Show Indent Guide", R.drawable.npp_indent_guide, "Indent guide")),
    listOf(Tool("Define your language", R.drawable.npp_udl, "User Languages"), Tool("Document Map", R.drawable.npp_doc_map, "Document Map"),
        Tool("Document List", R.drawable.npp_doc_list, "Document List"), Tool("Function List", R.drawable.npp_func_list, "Function List"),
        Tool("Folder as Workspace", R.drawable.npp_file_browser, "Folder as Workspace")),
    listOf(Tool("Monitoring", R.drawable.npp_monitoring, "Monitoring")),
    listOf(Tool("Start Recording", R.drawable.npp_start_record, "Start Recording"), Tool("Stop Recording", R.drawable.npp_stop_record, "Stop Recording"),
        Tool("Playback", R.drawable.npp_play_record, "Playback"),
        Tool("Run a Macro Multiple Times", R.drawable.npp_play_record_m, "Multi Macro"),
        Tool("Save Current Recorded Macro", R.drawable.npp_save_record, "Save Macro"))
)
/** Commands of buttons that stay pressed, with the entry of the menu that is marked then. */
private val pressedTools = mapOf("Indent guide" to NppMenu.SYMBOLS + "Show Indent Guide", "Word wrap" to "View/Word wrap", "Folder as Workspace" to "View/Folder as Workspace", "Document Map" to "View/Document Map", "Document List" to "View/Document List", "Function List" to "View/Function List", "Sync Vertical" to "View/Synchronize Vertical Scrolling", "Sync Horizontal" to "View/Synchronize Horizontal Scrolling", "Monitoring" to "View/Monitoring (tail -f)",
    NppMenu.SYMBOLS + "Show All Characters" to NppMenu.SYMBOLS + "Show All Characters")
/** Commands that change the text. A read-only document has them gray. */
private fun changesText(command: String?) = command != null && (command in setOf("Cut", "Paste", "Delete", "Undo", "Redo", "Duplicate", "Split Lines", "Column Editor", "Paste HTML", "Cut Binary", "Paste Binary", "Redact", "Function Completion", "Word Completion",
    "Date short", "Date long", "Date custom") || command.startsWith(NppMenu.EDIT) && command.removePrefix(NppMenu.EDIT) in EditMenu.labels ||
    command.startsWith(NppMenu.EOL) || command in listOf("Cut", "Paste to (Replace)", "Remove").map { NppMenu.BOOKMARK + it + " Bookmarked Lines" } ||
    command == NppMenu.BOOKMARK + "Remove Non-Bookmarked Lines")
private val gray = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** Compose forgets a loaded picture whenever memory is cleaned, which happens with every letter in a huge text. */
private val pictures = HashMap<Int, ImageVector>()

/** Icons of lines have one color. Only those that mean something have another one. */
private fun inkOf(@DrawableRes icon: Int) = when (icon) {
    R.drawable.npp_tab_unsaved, R.drawable.npp_start_record, R.drawable.npp_tab_close -> CloseMark
    R.drawable.npp_tab_saved, R.drawable.npp_tab_pin_pinned -> Accent
    else -> Ink
}

/** The icons are vectors redrawn after the 16 px originals, so they stay sharp at any size. */
@Composable
private fun NppIcon(@DrawableRes icon: Int, description: String?, size: Dp, enabled: Boolean = true) {
    val resources = LocalResources.current
    val set = appearance.icons
    val shown = iconOf(icon, set)
    Image(pictures.getOrPut(shown) { ImageVector.vectorResource(null, resources, shown) }, description, Modifier.size(size),
        colorFilter = if (set == IconSet.LINES) ColorFilter.tint(inkOf(icon)) else if (enabled) null else gray, alpha = if (enabled) 1f else .45f)
}

/** A row that scrolls sideways. Its content fades out at an edge where more follows. */
@Composable
private fun SwipeRow(background: Color, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val state = rememberScrollState()
    Row(modifier.drawWithContent {
        drawContent()
        val fade = 20.dp.toPx()
        // The fade grows with the hidden part, so it does not jump at either end.
        val left = minOf(fade, state.value.toFloat())
        val right = if (state.maxValue == Int.MAX_VALUE) 0f else minOf(fade, (state.maxValue - state.value).toFloat())
        val clear = background.copy(alpha = 0f)
        if (left > 0f) drawRect(Brush.horizontalGradient(listOf(background, clear), 0f, left), size = Size(left, size.height))
        if (right > 0f) drawRect(Brush.horizontalGradient(listOf(clear, background), size.width - right, size.width),
            Offset(size.width - right, 0f), Size(right, size.height))
    }.horizontalScroll(state), verticalAlignment = Alignment.CenterVertically, content = content)
}

/** Largest text scale, at most 1, with which all [labels] fit beside [reserved] in [width]. */
@Composable
private fun fitScale(labels: List<String>, style: TextStyle, width: Dp, reserved: Dp): Float {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val natural = remember(labels, style, density) {
        labels.sumOf { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width }
    }
    val room = with(density) { (width - reserved).toPx() }
    // Glyph widths are rounded up per label, keep a small margin for it.
    return (room * .985f / natural.coerceAtLeast(1)).coerceIn(.5f, 1f)
}

/**
 * A long press and the drag that may follow. It sees every touch before the buttons on the tab, so it works on the
 * whole tab and a button does not react when the finger is lifted. [move] gets the position across the tab.
 */
private suspend fun PointerInputScope.detectHold(start: () -> Unit, move: (Float) -> Unit, end: (moved: Boolean) -> Unit) =
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val slop = viewConfiguration.touchSlop
        val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == first.id }
            } while (change != null && change.pressed && event.changes.size == 1 && (change.position - first.position).getDistance() < slop)
        }
        if (released != null) return@awaitEachGesture
        start()
        var travelled = 0f
        try {
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == first.id } ?: break
                change.consume()
                if (!change.pressed) break
                travelled += abs(change.position.x - change.previousPosition.x)
                if (travelled >= slop) move(change.position.x)
            }
        } finally {
            end(travelled >= slop)
        }
    }

@Composable
internal fun ClassicBars(
    manager: DocumentManager, macros: Macros, opening: Boolean, saving: Boolean, runs: Boolean, running: Boolean, wakaTime: Boolean, checked: Set<String>,
    action: (String) -> Unit, unavailable: (List<String>) -> Unit, close: (Document) -> Unit
) {
    val tabs = manager.tabs.toList()
    fun enabled(command: String?) = when (command) {
        "Run Code" -> !running
        "Stop Code" -> running
        else -> enabled(command, manager, macros, opening, saving)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().background(Paper)) {
        MenuRow(maxWidth, manager, macros, tabs, opening || saving, runs, running, wakaTime, checked, ::enabled, action, unavailable, close)
    }
    HorizontalDivider(color = Panel)
    BoxWithConstraints(Modifier.fillMaxWidth().background(Paper)) {
        val wide = maxWidth >= WideLayout
        // On a phone the last visible icon is cut in half. It hints at the rest, which follows by swiping.
        val shown = (maxWidth / 48.dp).roundToInt() - .5f
        val cell = if (wide) 23.dp else (maxWidth - 7.dp) / shown
        val height = if (wide) 24.dp else 44.dp
        val round = appearance.skin != Skin.CLASSIC
        SwipeRow(Paper, Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
            tools.filter { NppMenu.complete || wide || manager.split || it.first().command != "Sync Vertical" }
                .map { group -> group.filter { NppMenu.runnable(it.command, runs, running) } }.filter { it.isNotEmpty() }.forEachIndexed { index, group ->
                if (index > 0) Box(Modifier.width(7.dp), contentAlignment = Alignment.Center) {
                    VerticalDivider(Modifier.height(if (wide) 18.dp else 22.dp), color = Border)
                }
                group.forEach { tool ->
                    val available = enabled(tool.command)
                    val pressed = tool.command in pressedTools && pressedTools[tool.command] in checked
                    val look = if (!pressed) Modifier else if (round) Modifier.background(PressedFill, RoundedCornerShape(8.dp)) else Modifier.background(PressedFill).border(1.dp, PressedEdge)
                    Box(Modifier.width(cell).height(height).clickable(enabled = available, onClickLabel = tool.name) {
                        if (tool.command != null) action(tool.command) else unavailable(listOf(tool.name))
                    }.semantics { if (tool.command in pressedTools) selected = pressed }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(if (wide) cell else 36.dp).then(look), contentAlignment = Alignment.Center) {
                            NppIcon(tool.icon, tool.name, if (wide) 16.dp else 24.dp, available)
                        }
                    }
                    if (tool.icon == R.drawable.npp_all_chars)
                        Text("▾", Modifier.width(if (wide) 7.dp else 10.dp), fontSize = if (wide) 8.sp else 11.sp,
                            color = Ink, maxLines = 1)
                }
            }
        }
    }
    HorizontalDivider(color = Border)
    // With two views each of them has its own tabs above its text.
    if (!manager.split) TabStrip(manager, 0, { enabled(it) }, action, close)
}

/** The tabs of one view with their buttons. */
@Composable
internal fun TabStrip(manager: DocumentManager, view: Int, enabled: (String?) -> Boolean, action: (String) -> Unit, close: (Document) -> Unit) {
    val doc = manager.shownIn(view) ?: return
    val pinned = manager.pinned
    val tabs = manager.tabsOf(view)
    BoxWithConstraints(Modifier.fillMaxWidth().background(Panel)) {
    val wide = maxWidth >= WideLayout
    Row(verticalAlignment = Alignment.CenterVertically) {
    val requester = remember { BringIntoViewRequester() }
    // The name counts too, a file saved under a longer one has a wider tab.
    LaunchedEffect(doc.id, tabs, doc.name) {
        // A new tab gets its place in the row with the next frame.
        withFrameNanos { }
        requester.bringIntoView()
    }
    val haptics = LocalHapticFeedback.current
    /** Left edge and width of the tabs inside the scrolled row. */
    val places = remember { HashMap<String, IntRange>() }
    var menuOf by remember { mutableStateOf<String?>(null) }
    var dragged by remember { mutableStateOf<String?>(null) }
    SwipeRow(Panel, Modifier.weight(1f)) {
        tabs.forEach { tab -> key(tab.id) {
            fun drag(x: Float) {
                val own = places[tab.id] ?: return
                val at = own.first + x
                val width = own.last - own.first
                val from = manager.tabs.indexOf(tab)
                // A tab changes place only when it then lies under the finger, so different widths do not make it jump back.
                val to = manager.tabs.indices.firstOrNull { i ->
                    val other = places[manager.tabs[i].id].takeIf { manager.tabs[i] in tabs }
                    other != null && at >= other.first && at < other.last &&
                        (i > from && at >= other.last - width || i < from && at <= other.first + width)
                } ?: return
                manager.move(tab, to)
            }
            val selected = tab === doc
            // A quick second tap on a gray tab would otherwise hit the button that has just appeared under the finger.
            val shownAt = remember(selected) { SystemClock.uptimeMillis() }
            fun button(action: () -> Unit) { if (SystemClock.uptimeMillis() - shownAt > 300) action() }
            val base = if (selected) Modifier.bringIntoViewRequester(requester) else Modifier.padding(top = 2.dp)
            val color = manager.colors[tab.id]
            val round = appearance.skin != Skin.CLASSIC
            Row(base.onPlaced { places[tab.id] = it.positionInParent().x.roundToInt().let { x -> x..x + it.size.width } }
                .alpha(if (dragged == tab.id) .7f else 1f)
                .then(if (round) Modifier.padding(horizontal = 1.dp).clip(RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp)) else Modifier)
                .background(if (selected) if (round) Paper else Panel else if (color != null) tabColor(color, false) else InactiveTab).drawBehind {
                val line = 1.dp.toPx()
                if (!round) {
                drawRect(if (dark) Border else Paper, size = Size(line, size.height))
                drawRect(NumberColor, Offset(size.width - line, 0f), Size(line, size.height))
                }
                if (selected) drawRect(if (color != null) tabColor(color, true) else if (view == manager.view) ActiveEdge else QuietEdge, size = Size(size.width, (if (round) 3.dp else 4.dp).toPx()))
            }.clickable(enabled = !selected, onClickLabel = tab.name) { manager.current = tab }
                .semantics { onLongClick("Tab menu") { manager.current = tab; menuOf = tab.id; true } }
                .pointerInput(tab.id) {
                    detectHold(start = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        manager.current = tab
                        dragged = tab.id
                    }, move = ::drag) { moved ->
                        // Without a movement it was a long press, which stands for the right button of a mouse.
                        if (!moved) menuOf = tab.id
                        dragged = null
                    }
                }.height(maxOf(if (wide) 28.dp else 34.dp, with(LocalDensity.current) { (if (wide) 26.sp else 30.sp).toDp() }) + if (selected) 2.dp else 0.dp).padding(top = if (selected) 4.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.fillMaxHeight().padding(start = 4.dp, end = 3.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    NppIcon(when {
                        tab.readOnly || tab.file?.canWrite == false -> R.drawable.npp_tab_readonly
                        tab.modified -> R.drawable.npp_tab_unsaved
                        else -> R.drawable.npp_tab_saved
                    }, (if (tab.readOnly || tab.file?.canWrite == false) "Read-only, " else "") + if (tab.modified) "Modified" else "Unchanged", if (wide) 16.dp else 18.dp)
                    Text(tab.name, Modifier.padding(start = 5.dp), fontSize = if (wide) 12.sp else 14.sp,
                        color = if (selected) Ink else if (round) SoftInk else NumberColor, maxLines = 1)
                }
                // Only the active tab has buttons. A gray tab keeps their space, so its width does not jump,
                // and shows the pin merely as a sign.
                val fixed = tab.id in pinned
                Box(Modifier.size(if (wide) 24.dp else 28.dp, 30.dp), contentAlignment = Alignment.Center) {
                    if (selected || fixed) {
                        val label = (if (fixed) "Unpin " else "Pin ") + tab.name
                        Box(Modifier.fillMaxSize().then(if (selected) Modifier.clickable(onClickLabel = label) {
                            button { manager.togglePin(tab) }
                        } else Modifier), contentAlignment = Alignment.Center) {
                            NppIcon(if (fixed) R.drawable.npp_tab_pin_pinned else R.drawable.npp_tab_pin,
                                if (selected) label else "Pinned", if (wide) 13.dp else 15.dp)
                        }
                    }
                }
                Box(Modifier.size(if (wide) 24.dp else 28.dp, 30.dp), contentAlignment = Alignment.Center) {
                    if (selected) Box(Modifier.fillMaxSize()
                        .clickable(onClickLabel = "Close " + tab.name) { button { close(tab) } },
                        contentAlignment = Alignment.Center) {
                        NppIcon(R.drawable.npp_tab_close, "Close " + tab.name, if (wide) 13.dp else 15.dp)
                    }
                }
                if (menuOf == tab.id && selected) NppDropdown(remember(fixed) { NppMenu.ofTab(fixed) }, emptyList(), emptyList(), doc,
                    emptySet(), enabled, {}, run = { command, _ -> menuOf = null; command?.let(action) }) { menuOf = null }
            }
        } }
    }
        // On a phone these buttons sit beside the tabs they control, so the menu gets the whole row.
        if (!wide) DocumentButtons(false, manager, tabs, action, close)
    } }
    HorizontalDivider(color = if (appearance.skin == Skin.CLASSIC) NumberColor else Border)
}

/** Whether a command can be used now. The others are gray. */
internal fun enabled(command: String?, manager: DocumentManager, macros: Macros, opening: Boolean, saving: Boolean): Boolean {
    val doc = manager.current
    val pinned = manager.pinned
    val tabs = manager.tabs
    val here = manager.tabsOf(manager.view)
    val selected = doc.targets == null && !doc.value.selection.collapsed
    return !(doc.readOnly && changesText(command)) && when (command) {
        "Open" -> !opening
        "Save" -> doc.modified && !saving
        "Save As", "Save a Copy As", "Rename" -> !saving
        "Copy path", "Copy folder", "Explorer", "Folder of File", "Default Viewer", "Firefox", "Chrome", "Edge" -> !doc.isNew
        "Recycle" -> !doc.isNew && !saving && !opening
        "Monitoring" -> doc.monitoring || !doc.isNew
        "Load Session" -> !opening
        "Recent Window" -> manager.previous() != null
        NppMenu.CLOSE + "Close All to the Left" -> here.first() !== doc
        NppMenu.CLOSE + "Close All to the Right" -> here.last() !== doc
        NppMenu.CLOSE + "Close All but Pinned Documents" -> pinned.isNotEmpty()
        NppMenu.TAB + "Remove Color" -> doc.id in manager.colors
        "Save All" -> !saving && tabs.any { it.modified }
        "Reload from Disk" -> !doc.isNew && !opening && !saving
        "Restore Recent Closed File", "Open All Recent Files" -> !opening
        "Find Next", "Find Previous" -> manager.search.needle.isNotEmpty() && !manager.search.busy
        "Next Result", "Previous Result" -> manager.search.reports.isNotEmpty()
        "Start Recording" -> !macros.recording
        "Stop Recording" -> macros.recording
        "Playback" -> !macros.recording && macros.current.isNotEmpty()
        "Save Macro" -> !macros.recording && macros.current.isNotEmpty() && !macros.currentSaved
        "Multi Macro" -> !macros.recording && (macros.current.isNotEmpty() || macros.saved.isNotEmpty())
        "Other View" -> manager.split
        "Move to Other View" -> manager.split || tabs.size > 1
        "Undo" -> doc.canUndo
        "Redo" -> doc.canRedo
        "Copy Binary", "Cut Binary" -> selected
        else -> command == null || !(command.startsWith(NppMenu.TOOLS) && command.endsWith("from selection into clipboard")) ||
            selected
    }
}

private val TabList = NppMenu("Tabs", listOf(NppMenu("Recent Window", command = "Recent Window")))

/** The + ▼ ✕ buttons from the right end of the Notepad++ menu bar. */
@Composable
private fun DocumentButtons(
    wide: Boolean, manager: DocumentManager, tabs: List<Document>, action: (String) -> Unit, close: (Document) -> Unit
) {
    val size = if (wide) DpSize(26.dp, 24.dp) else DpSize(34.dp, 36.dp)
    val ink = if (wide) Ink else SoftInk
    var open by remember { mutableStateOf(false) }
    Box(Modifier.size(size).clickable(onClickLabel = "New") { action("New") }, contentAlignment = Alignment.Center) {
        Glyph("New", wide) { line, r ->
            drawLine(ink, center - Offset(r, 0f), center + Offset(r, 0f), line)
            drawLine(ink, center - Offset(0f, r), center + Offset(0f, r), line)
        }
    }
    Box {
        Box(Modifier.size(size).clickable(onClickLabel = "Tabs") { open = true }, contentAlignment = Alignment.Center) {
            Glyph("Tabs", wide) { _, r ->
                drawPath(Path().apply {
                    moveTo(center.x - r, center.y - r * .6f); lineTo(center.x + r, center.y - r * .6f)
                    lineTo(center.x, center.y + r * .7f); close()
                }, ink)
            }
        }
        if (open) NppDropdown(TabList, emptyList(), tabs, manager.current, emptySet(), { manager.previous() != null },
            select = { manager.current = it; open = false }, run = { command, _ -> open = false; command?.let(action) }) { open = false }
    }
    Box(Modifier.size(size).clickable(onClickLabel = "Close") { close(manager.current) }, contentAlignment = Alignment.Center) {
        Glyph("Close", wide) { line, r ->
            drawLine(CloseMark, center - Offset(r, r), center + Offset(r, r), line)
            drawLine(CloseMark, center + Offset(-r, r), center + Offset(r, -r), line)
        }
    }
}

@Composable
private fun MenuRow(
    width: Dp, manager: DocumentManager, macros: Macros, tabs: List<Document>, opening: Boolean, runs: Boolean, running: Boolean, wakaTime: Boolean, marked: Set<String>,
    enabled: (String?) -> Boolean, action: (String) -> Unit,
    unavailable: (List<String>) -> Unit, close: (Document) -> Unit
) {
    val doc = manager.current
    val wide = width >= WideLayout
    val all = rememberMenus()
    // With two views their commands stay, also after the phone was turned.
    val large = wide || manager.split
    val menus = remember(all, large, wakaTime, NppMenu.complete) { NppMenu.withPlugins(NppMenu.fitting(all, large), wakaTime) }
    val recent = manager.recent.map { it.name }
    val fileMenu = remember(menus, recent) { NppMenu.withRecent(menus.first { it.label == "File" }, recent) }
    val savedMacros = macros.saved.map { Macros.MACRO + it.name }
    val macroMenu = remember(menus, savedMacros) { NppMenu.withSaved(menus.first { it.label == "Macro" }, savedMacros, NppMenu.CHANGE_MACRO) }
    val savedCommands = macros.commands.map { Macros.RUN + it.name }
    val runMenu = remember(menus, savedCommands, runs, running) { NppMenu.withSaved(NppMenu.withRun(menus.first { it.label == "Run" }, runs, running), savedCommands, NppMenu.CHANGE_COMMAND) }
    val own = Languages.user.map { it.menu }
    val languageMenu = remember(menus, own) { NppMenu.withLanguages(menus.first { it.label == "Language" }, own) }
    val settingsMenu = remember(menus) { NppMenu.withAppearance(menus.first { it.label == "Settings" }) }
    val padding = if (wide) 8.dp else 10.dp
    val style = TextStyle(fontSize = if (wide) 12.sp else 14.sp)
    val height = if (wide) 24.dp else 38.dp
    var open by remember { mutableStateOf<String?>(null) }

    @Composable fun entry(label: String, modifier: Modifier, click: () -> Unit, content: @Composable () -> Unit) {
        Box(modifier.height(height).background(if (open == label) PressedFill else Color.Transparent)
            .clickable(onClickLabel = NppMenu.shown(label), onClick = click), contentAlignment = Alignment.Center) { content() }
    }
    val checked = buildSet {
        add("Encoding/" + doc.format.path)
        // Some languages stand directly in the menu, the others under their first letter.
        val language = Languages[doc.language].menu
        add("Language/$language")
        add("Language/${language.first()}/$language")
        addAll(marked)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SwipeRow(Paper, Modifier.weight(1f)) {
            menus.forEach { menu ->
                Box {
                    entry(menu.label, Modifier, { if (menu.command != null) action(menu.command) else open = menu.label }) {
                        Text(menu.shown, Modifier.padding(horizontal = padding), style = style,
                            color = Ink, softWrap = false, maxLines = 1)
                    }
                    if (open == menu.label) NppDropdown(when (menu.label) { "File" -> fileMenu; "Language" -> languageMenu; "Macro" -> macroMenu; "Run" -> runMenu; "Settings" -> settingsMenu; else -> menu }, when (menu.label) {
                        "View" -> listOf(NppMenu("-"), NppMenu("Symbol bar"))
                        else -> emptyList()
                    }, if (menu.label == "Window") tabs else emptyList(), doc, checked, enabled,
                        select = { manager.current = it; open = null },
                        run = { command, path ->
                            open = null
                            if (command != null) action(command) else unavailable(path)
                        }, disabled = NppMenu.EOL + endingOf(doc)) { open = null }
                }
            }
        }
        if (opening) CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
        if (wide) DocumentButtons(true, manager, tabs, action, close)
    }
}


@Composable
private fun Glyph(name: String, wide: Boolean, draw: DrawScope.(Float, Float) -> Unit) {
    val unit = if (wide) 1.dp else 1.2.dp
    Canvas(Modifier.size(unit * 10), contentDescription = name) { draw(unit.toPx() * 1.3f, unit.toPx() * 4) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NppDropdown(
    menu: NppMenu, extra: List<NppMenu>, tabs: List<Document>, current: Document, checked: Set<String>,
    enabled: (String?) -> Boolean, select: (Document) -> Unit, run: (command: String?, path: List<String>) -> Unit,
    disabled: String? = null, dismiss: () -> Unit
) {
    // A phone has no room for cascading menus, so a submenu replaces its parent and shows a way back.
    var path by remember(menu) { mutableStateOf(listOf(menu)) }
    @Composable fun line(text: String, mark: Boolean = false, active: Boolean = true, more: Boolean = false,
                         hint: String? = null, hold: (() -> Unit)? = null, click: () -> Unit) {
        Row(Modifier.fillMaxWidth().combinedClickable(enabled = active, onLongClick = hold, onClick = click)
            .heightIn(min = 34.dp).padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                if (mark) Text("●", fontSize = 8.sp, color = Ink)
            }
            Text(text, Modifier.weight(1f).alpha(if (active) 1f else .4f), fontSize = 13.sp, color = Ink)
            if (hint != null) Text(hint, Modifier.padding(start = 20.dp).alpha(if (active) 1f else .4f),
                fontSize = 13.sp, color = Ink)
            if (more) Text("›", Modifier.padding(start = 12.dp), fontSize = 16.sp, color = Ink)
        }
    }
    // The menu always fits under its bar, also above the keyboard. A higher one would cover the bar and then jump
    // when the keyboard hides, so a tap could hit the entry next to the intended one.
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize.height
    val bottom = maxOf(WindowInsets.safeDrawing.getBottom(density), WindowInsets.imeAnimationTarget.getBottom(density))
    val covered = WindowInsets.safeDrawing.getTop(density) + bottom
    val tallest = (with(density) { (window - covered).toDp() } - 190.dp).coerceAtLeast(160.dp)
    DropdownMenu(true, dismiss, Modifier.widthIn(min = 180.dp, max = 330.dp).heightIn(max = tallest), shape = RectangleShape,
        containerColor = if (dark) Paper else Color(0xFFF9F9F9), border = BorderStroke(1.dp, Border)) {
        val level = path.last()
        if (path.size > 1) {
            line("‹  " + level.shown) { path = path.dropLast(1) }
            HorizontalDivider(color = Border)
        }
        val entries = level.children.orEmpty() + if (path.size == 1) extra else emptyList()
        entries.forEach { item ->
            if (item.separator) HorizontalDivider(Modifier.padding(vertical = 3.dp), color = Border)
            else if (item.children != null) line(item.shown, more = true) { path = path + item }
            else {
                val full = (path + item).map { it.label }
                val command = item.command ?: NppMenu.command(full)
                line(item.shown, full.joinToString("/") in checked, enabled(command) && full.joinToString("/") != disabled, hint = if (NppMenu.complete) Shortcuts.of(command) else null,
                    // A finger has no Shift, so a long press stands for it.
                    hold = if (command == "Redact") ({ run("Redact Shift", full) }) else null) { run(command, full) }
            }
        }
        if (path.size == 1 && tabs.isNotEmpty()) {
            if (entries.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 3.dp), color = Border)
            tabs.forEachIndexed { i, tab -> line("${i + 1}: ${tab.name}", tab === current) { select(tab) } }
        }
    }
}

/** The name of the line ending in the status bar and in Edit > EOL Conversion, where the current one is gray. */
private fun endingOf(doc: Document): String {
    val actual = if (doc.lineEnding == LineEnding.NONE) LineEnding.detect(doc.defaultNewline) else doc.lineEnding
    return NppMenu.lineEndings[actual] ?: actual.label
}

private val lineEndings = NppMenu("EOL", NppMenu.lineEndings.values.map { NppMenu(it, command = NppMenu.EOL + it) })

/** Taps do what a double click does on the desktop, a tap on INS or OVR switches the typing mode. */
@Composable
internal fun ClassicStatus(
    doc: Document, index: LineIndex, line: Int, col: Int, overtype: Boolean, tabSize: Int, action: (String) -> Unit, unavailable: (List<String>) -> Unit
) {
    val value = doc.value
    val lines = index.lines
    val length = remember(index) { index.bytesTo(value.text.length) }
    val ending = endingOf(doc)
    val encodings = rememberMenus().first { it.label == "Encoding" }
    var open by remember { mutableIntStateOf(-1) }
    BoxWithConstraints(Modifier.fillMaxWidth().background(Panel)) {
        val wide = maxWidth >= WideLayout
        val gap = if (wide) "    " else "  "
        val selection = value.selection
        val place = remember(value.text, selection, doc.targets) {
            val many = doc.targets
            if (many is Rectangle && many.left != many.right) {
                // As on the desktop, only real characters count, not the empty space behind short lines.
                val rows = many.bottom - many.top + 1
                "Sel: " + grouped(doc.multiCount(tabSize)) + " | " + grouped(rows)
            } else if (many is Multiple && many.cursors.any { it.start != it.end })
                "Sel ${many.cursors.size}: " + grouped(doc.multiCount(tabSize)) + " | " + grouped(many.cursors.sumOf { index.lineAt(it.end) - index.lineAt(it.start) + 1 })
            else if (many != null) "Sel ${doc.cursors(tabSize).size}: 0"
            else if (selection.collapsed) "Pos: " + grouped(index.bytesTo(selection.end) + 1)
            else "Sel: " + grouped(value.text.codePointCount(selection.min, selection.max)) + " | " +
                grouped(index.lineAt(selection.max) - index.lineAt(selection.min) + 1)
        }
        val fields = listOf(
            Languages[doc.language].description +
                if (doc.readOnly || doc.file?.canWrite == false) " (read only)" else "",
            "length: ${grouped(length)}${gap}lines: ${grouped(lines)}",
            "Ln: ${grouped(line)}${gap}Col: ${grouped(col)}$gap$place",
            ending, doc.format.label, if (overtype) "OVR" else "INS"
        )
        val style = TextStyle(fontSize = 12.sp)
        val padding = if (wide) 4.dp else 3.dp
        val scale = if (wide) 1f else fitScale(fields, style, maxWidth, padding * 2 * fields.size + 6.dp)
        // Fixed part widths from Notepad_plus.cpp, the first field takes the rest.
        val parts = listOf(0.dp, 220.dp, 260.dp, 110.dp, 120.dp, 45.dp)
        Row(Modifier.fillMaxWidth().height(24.dp).then(if (wide) Modifier else Modifier.horizontalScroll(rememberScrollState())),
            verticalAlignment = Alignment.CenterVertically) {
            fields.forEachIndexed { i, label ->
                if (i > 0) VerticalDivider(Modifier.height(18.dp), color = Border)
                Box((if (!wide) Modifier else if (i == 0) Modifier.weight(1f) else Modifier.width(parts[i])).fillMaxHeight()
                    .then(if (i == 0) Modifier else Modifier.clickable(onClickLabel = label) {
                        when (i) {
                            1 -> action("Summary")
                            2 -> action("Go to")
                            5 -> action("Overtype")
                            else -> open = i
                        }
                    }).padding(horizontal = padding), contentAlignment = Alignment.CenterStart) {
                    Text(label, color = Ink, style = style, fontSize = style.fontSize * scale, softWrap = false, maxLines = 1)
                    if (open == i) NppDropdown(if (i == 3) lineEndings else encodings, emptyList(), emptyList(), doc,
                        setOf("Encoding/" + doc.format.path), { true }, {},
                        run = { command, path -> open = -1; if (command != null) action(command) else unavailable(path) }, disabled = "EOL/$ending") { open = -1 }
                }
            }
        }
    }
}

@Composable
private fun rememberMenus(): List<NppMenu> {
    val resources = LocalResources.current
    return remember(resources) {
        val source = resources.openRawResource(R.raw.npp_menu).bufferedReader().use { it.readText() }
        // The last three entries are the + ▼ ✕ buttons on the right.
        NppMenu.parse(source).let { all -> all.take(all.indexOfFirst { it.label == "?" } + 1) }
    }
}

/** The horizontal scroll bar of the edit area. It shows the position, dragging the text moves it. */
@Composable
internal fun EditorScrollBar(state: ScrollState) {
    Canvas(Modifier.fillMaxWidth().height(12.dp).background(Panel)) {
        val inset = 12.dp.toPx()
        val track = size.width - 2 * inset
        val total = (state.viewportSize + state.maxValue).coerceAtLeast(1)
        val thumb = (track * state.viewportSize / total).coerceIn(24.dp.toPx().coerceAtMost(track), track)
        val start = if (state.maxValue in 1 until Int.MAX_VALUE) (track - thumb) * state.value / state.maxValue else 0f
        val thick = 2.dp.toPx().roundToInt().toFloat()
        drawRect(NumberColor, Offset(inset + start, (size.height - thick) / 2), Size(thumb, thick))
    }
}
