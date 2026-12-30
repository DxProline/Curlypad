package com.dxproline.editor.ui.editor

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.editor.ProjectPanel
import com.dxproline.editor.editor.ProjectPanel.Kind
import com.dxproline.editor.editor.ProjectPanel.Node
import com.dxproline.editor.ui.theme.Ink
import com.dxproline.editor.ui.theme.SoftInk

/** What a Project Panel needs from the system windows. */
internal class ProjectCalls(
    val open: (String) -> Unit, val addFiles: (ProjectPanel, Node) -> Unit, val addTree: (ProjectPanel, Node) -> Unit, val changePath: (ProjectPanel, Node) -> Unit,
    val load: (ProjectPanel) -> Unit, val reload: (ProjectPanel) -> Unit, val save: (ProjectPanel) -> Unit, val saveAs: (ProjectPanel, Boolean) -> Unit, val find: (ProjectPanel) -> Unit,
)

/** View > Project Panels, after ProjectPanel.cpp. The menus come up by a long press. */
@Composable
internal fun ProjectList(panel: ProjectPanel, calls: ProjectCalls) {
    var menuOf by remember { mutableStateOf<Any?>(null) }
    var renaming by remember { mutableStateOf<Node?>(null) }
    /** What to do after the changed workspace may be given up. */
    var leaving by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun leave(then: () -> Unit) { if (panel.modified) leaving = then else then() }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Box {
                Line(0, panel.file?.let { ProjectPanel.nameOf(it.uri) } ?: "Workspace", if (panel.modified) " *" else "", null, "Menu of the workspace", { menuOf = panel }, { menuOf = panel })
                PanelMenu(menuOf === panel, { menuOf = null }, buildList {
                    add("New Workspace" to { leave { panel.clear() } })
                    add("Open Workspace" to { leave { calls.load(panel) } })
                    if (panel.file != null) add("Reload Workspace" to { leave { calls.reload(panel) } })
                    add("Save" to { if (panel.file == null) calls.saveAs(panel, false) else calls.save(panel) })
                    add("Save As..." to { calls.saveAs(panel, false) })
                    add("Save a Copy As..." to { calls.saveAs(panel, true) })
                    add("Add New Project" to { panel.addProject() })
                    if (panel.files().isNotEmpty()) add("Find in Projects..." to { calls.find(panel) })
                })
            }
            if (panel.projects.isEmpty()) Text("Tap Workspace to add a project or to open a saved workspace.", Modifier.padding(12.dp), fontSize = 13.sp, color = SoftInk)
        }
        itemsIndexed(panel.rows) { _, row ->
            val node = row.node
            Box {
                Line(row.depth, node.name, "", node.kind == Kind.FILE, "Menu of ${node.name}", { menuOf = node }) {
                    if (node.kind == Kind.FILE) calls.open(node.uri) else node.open = !node.open
                }
                PanelMenu(menuOf === node, { menuOf = null }, buildList {
                    add("Rename" to { renaming = node })
                    if (node.kind != Kind.FILE) {
                        add("Add Folder" to { panel.addFolder(node)?.let { renaming = it } })
                        add("Add Files..." to { calls.addFiles(panel, node) })
                        add("Add Files from Directory..." to { calls.addTree(panel, node) })
                    }
                    add("Remove" to { panel.remove(row) })
                    if (node.kind == Kind.FILE) add("Modify File Path" to { calls.changePath(panel, node) })
                    if (panel.canMove(row, -1)) add("Move Up" to { panel.move(row, -1) })
                    if (panel.canMove(row, 1)) add("Move Down" to { panel.move(row, 1) })
                })
            }
        }
    }
    renaming?.let { node -> NameDialog("Rename", node.name, { renaming = null }) { renaming = null; panel.rename(node, it) } }
    leaving?.let { then ->
        Question("Workspace", "The current workspace was modified. Do you want to continue without saving it?", no = { leaving = null }) { leaving = null; then() }
    }
}

@Composable
private fun Line(depth: Int, name: String, sign: String, file: Boolean?, menuLabel: String, menu: () -> Unit, click: () -> Unit) =
    Row(Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = menuLabel, onLongClick = menu, onClick = click)
        .heightIn(min = 36.dp).padding(start = 8.dp + 16.dp * depth.coerceAtMost(12), end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        FileIcon(folder = file != true)
        Text(name + sign, Modifier.padding(start = 6.dp), fontSize = 13.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

/** Asks for a name. */
@Composable
internal fun NameDialog(title: String, before: String, dismiss: () -> Unit, label: String = "Name:", done: (String) -> Unit) {
    var name by androidx.compose.runtime.saveable.rememberSaveable(stateSaver = androidx.compose.ui.text.input.TextFieldValue.Saver) {
        mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(before, androidx.compose.ui.text.TextRange(0, before.length)))
    }
    AlertDialog(dismiss, title = { Text(title) }, text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(label) }) },
        confirmButton = { TextButton({ done(name.text.trim()) }, enabled = name.text.isNotBlank()) { Text("OK") } }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}
