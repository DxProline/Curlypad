package com.dxproline.editor.ui.editor

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.data.storage.FolderItem
import com.dxproline.editor.editor.Workspace
import com.dxproline.editor.ui.components.Strip
import com.dxproline.editor.ui.theme.*
import kotlinx.coroutines.launch

/** The docked window of Notepad++. More panels in it have their names under it, as there. */
@Composable
internal fun PanelDock(names: List<String>, shown: String, show: (String) -> Unit, close: (String) -> Unit, modifier: Modifier, content: @Composable (String) -> Unit) {
    Column(modifier.background(Paper)) {
        HorizontalDivider(color = Border)
        Row(Modifier.fillMaxWidth().background(Panel), verticalAlignment = Alignment.CenterVertically) {
            Text(shown, Modifier.weight(1f).padding(start = 8.dp), fontSize = 13.sp, color = Ink, maxLines = 1)
            CloseButton("Close $shown") { close(shown) }
        }
        Box(Modifier.weight(1f)) { key(shown) { content(shown) } }
        if (names.size > 1) Strip {
            names.forEach { name ->
                Box(Modifier.clickable(role = Role.Tab) { show(name) }.background(if (name == shown) Paper else Panel).height(34.dp).padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center) { Text(name, fontSize = 12.sp, color = Ink) }
            }
        }
    }
}

@Composable
internal fun PanelButton(label: String, name: String = label, enabled: Boolean = true, click: () -> Unit) =
    Box(Modifier.clickable(enabled, role = Role.Button, onClick = click).semantics { contentDescription = name }.heightIn(min = 36.dp).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center) { Text(label, fontSize = 13.sp, color = if (enabled) Accent else DisabledInk) }

/** View > Folder as Workspace, after fileBrowser.cpp. A long press stands for the right button. */
@Composable
internal fun FolderPanel(
    workspace: Workspace, current: String?, add: () -> Unit, open: (FolderItem) -> Unit, find: (FolderItem) -> Unit, copy: (String) -> Unit,
    path: (FolderItem) -> String, run: (FolderItem) -> Unit, explore: (FolderItem) -> Unit, removed: () -> Unit, tell: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val rows = workspace.rows
    LaunchedEffect(workspace.locations) {
        val at = workspace.rows.indexOfFirst { it.item.uri == workspace.located }
        if (at >= 0) list.scrollToItem(maxOf(0, at - 3))
    }
    Column(Modifier.fillMaxSize()) {
        Strip {
            PanelButton("Add folder...", click = add)
            PanelButton("Unfold all", enabled = rows.isNotEmpty()) { scope.launch { workspace.unfoldAll() } }
            PanelButton("Fold all", enabled = rows.isNotEmpty()) { workspace.foldAll() }
            PanelButton("Locate current file", enabled = rows.isNotEmpty() && current != null) {
                scope.launch { if (current != null && workspace.locate(current) == null) tell("The current file is not in any of the folders.") }
            }
            PanelButton("Refresh", enabled = rows.isNotEmpty()) { scope.launch { workspace.refresh() } }
            PanelButton("Remove all", enabled = rows.isNotEmpty()) { workspace.clear(); removed() }
        }
        if (rows.isEmpty()) Text("No folder is open. Android lets the app see only the folders you add here.", Modifier.padding(12.dp), fontSize = 13.sp, color = SoftInk)
        LazyColumn(Modifier.fillMaxSize(), list) {
            itemsIndexed(rows) { _, row ->
                var menu by remember { mutableStateOf(false) }
                val item = row.item
                Box {
                    Row(Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = "Menu of ${item.name}", onLongClick = { menu = true }) {
                        if (item.folder) scope.launch { workspace.toggle(item) } else open(item)
                    }.background(if (item.uri == workspace.located) PressedFill else Color.Transparent)
                        .heightIn(min = 34.dp).padding(start = 6.dp + 16.dp * row.depth.coerceAtMost(12), end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (!item.folder) "" else if (row.open) "−" else "+", Modifier.width(14.dp), fontSize = 14.sp, color = SoftInk)
                        FileIcon(item.folder)
                        Text(item.name + if (row.failed) "  (cannot be read)" else "", Modifier.padding(start = 6.dp), fontSize = 13.sp,
                            color = if (row.failed) FailureInk else Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    PanelMenu(menu, { menu = false }, buildList {
                        if (row.root) add("Remove" to { workspace.remove(item); removed() })
                        if (!item.folder) add("Open" to { open(item) })
                        add("Copy path" to { copy(path(item)) })
                        if (!item.folder) {
                            add("Copy file name" to { copy(item.name) })
                            add("Open in Another App" to { run(item) })
                        } else add("Find in Files..." to { find(item) })
                        add("Show in File Manager" to { explore(item) })
                    })
                }
            }
        }
    }
}

@Composable
internal fun PanelMenu(open: Boolean, dismiss: () -> Unit, entries: List<Pair<String, () -> Unit>>) =
    DropdownMenu(open, dismiss, shape = RectangleShape, containerColor = Paper, border = BorderStroke(1.dp, Border)) {
        entries.forEach { (label, click) ->
            DropdownMenuItem({ Text(label, fontSize = 13.sp, color = Ink) }, { dismiss(); click() }, Modifier.height(38.dp))
        }
    }

@Composable
internal fun FileIcon(folder: Boolean) = Canvas(Modifier.size(16.dp)) {
    val unit = size.width / 16
    if (folder) {
        drawRoundRect(Color(0xFFD9A520), Offset(unit, 3 * unit), Size(6 * unit, 4 * unit), CornerRadius(unit))
        drawRoundRect(Color(0xFFF5C84C), Offset(unit, 5 * unit), Size(14 * unit, 9 * unit), CornerRadius(unit))
    } else {
        drawRect(NumberColor, Offset(3 * unit, unit), Size(10 * unit, 14 * unit))
        drawRect(Paper, Offset(4 * unit, 2 * unit), Size(8 * unit, 12 * unit))
        for (line in 0..2) drawRect(Accent, Offset(5 * unit, (4 + 3 * line) * unit), Size(6 * unit, unit))
    }
}
