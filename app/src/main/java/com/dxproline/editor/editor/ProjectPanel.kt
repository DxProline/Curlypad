package com.dxproline.editor.editor

import androidx.compose.runtime.*
import com.dxproline.editor.data.storage.FolderItem
import com.dxproline.editor.utils.documentPath
import com.dxproline.editor.utils.readablePath
import com.dxproline.editor.xml.SafeXml
import com.dxproline.editor.xml.elements
import org.w3c.dom.Element

/** One of the three Project Panels. The tree and the format of its file are those of ProjectPanel.cpp, files stand there by their address. */
class ProjectPanel(val number: Int) {
    enum class Kind { PROJECT, FOLDER, FILE }

    class Node(val kind: Kind, name: String, uri: String = "") {
        var name by mutableStateOf(name)
        var uri by mutableStateOf(uri)
        var open by mutableStateOf(true)
        val children = mutableStateListOf<Node>()
    }
    class Row(val node: Node, val parent: Node?, val depth: Int)

    val title = "Project Panel $number"
    /** The file of the workspace, null for one that was never saved. */
    var file by mutableStateOf<FolderItem?>(null)
    var modified by mutableStateOf(false)
    val projects = mutableStateListOf<Node>()

    val rows: List<Row> by derivedStateOf {
        val out = ArrayList<Row>()
        fun add(node: Node, parent: Node?, depth: Int) {
            out += Row(node, parent, depth)
            if (node.open) node.children.forEach { add(it, node, depth + 1) }
        }
        projects.forEach { add(it, null, 1) }
        out
    }

    private fun siblings(row: Row) = row.parent?.children ?: projects
    private fun changed() { modified = true }

    fun addProject(name: String = "Project Name") { projects += Node(Kind.PROJECT, name); changed() }
    /** Null in a folder that is as deep as the file of the workspace can hold. */
    fun addFolder(parent: Node, name: String = "Folder Name"): Node? = if (depth(parent) >= MOST_DEPTH) null else Node(Kind.FOLDER, name).also { parent.children += it; parent.open = true; changed() }

    private fun depth(node: Node): Int {
        fun find(all: List<Node>, depth: Int): Int = all.firstNotNullOfOrNull { if (it === node) depth else find(it.children, depth + 1).takeIf { found -> found > 0 } } ?: 0
        return find(projects, 1)
    }

    fun addFiles(parent: Node, uris: List<String>) {
        val known = parent.children.mapTo(HashSet()) { it.uri }
        uris.filter(known::add).mapTo(parent.children) { Node(Kind.FILE, nameOf(it), it) }
        parent.open = true
        changed()
    }

    /** False when only a part of a large folder was added. */
    suspend fun addTree(parent: Node, folder: FolderItem, read: suspend (String) -> List<FolderItem>): Boolean {
        var left = MOST_FILES
        var whole = true
        val base = depth(parent)
        suspend fun add(into: Node, uri: String, depth: Int) {
            val all = read(uri).sortedWith(compareByDescending<FolderItem> { it.folder }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            for ((address, name, isFolder) in all) {
                if (left-- <= 0) return
                if (!isFolder) into.children += Node(Kind.FILE, name, address)
                else if (!name.startsWith('.')) if (base + depth >= MOST_DEPTH) whole = false else Node(Kind.FOLDER, name).let { into.children += it; it.open = false; add(it, address, depth + 1) }
            }
        }
        changed()
        parent.open = true
        add(parent, folder.uri, 0)
        return whole && left >= 0
    }

    fun rename(node: Node, name: String) { node.name = name; changed() }
    fun point(node: Node, uri: String) { node.uri = uri; node.name = nameOf(uri); changed() }
    fun remove(row: Row) { siblings(row).remove(row.node); changed() }
    fun canMove(row: Row, by: Int) = siblings(row).let { it.indexOf(row.node) + by in it.indices }
    fun move(row: Row, by: Int) {
        val all = siblings(row)
        val at = all.indexOf(row.node)
        if (at < 0 || at + by !in all.indices) return
        all.add(at + by, all.removeAt(at))
        changed()
    }

    /** One file may be there under two addresses. It must not be changed twice. */
    fun files(): List<String> {
        val out = ArrayList<String>()
        fun add(node: Node) { if (node.kind == Kind.FILE) out += node.uri else node.children.forEach(::add) }
        projects.forEach(::add)
        return out.distinctBy { documentPath(it) ?: it }
    }

    fun clear() {
        projects.clear()
        file = null
        modified = false
    }

    fun write(): String = buildString {
        fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;").replace("\n", " ").replace("\r", " ").replace("\t", "&#9;")
        fun add(node: Node, depth: Int) {
            append("    ".repeat(depth))
            val tag = when (node.kind) { Kind.PROJECT -> "Project"; Kind.FOLDER -> "Folder"; Kind.FILE -> "File" }
            append("<$tag name=\"${escape(if (node.kind == Kind.FILE) node.uri else node.name)}\"")
            if (node.children.isEmpty()) return append(" />\r\n").let {}
            append(">\r\n")
            node.children.forEach { add(it, depth + 1) }
            append("    ".repeat(depth) + "</$tag>\r\n")
        }
        append("<NotepadPlus>\r\n")
        projects.forEach { add(it, 1) }
        append("</NotepadPlus>\r\n")
    }

    /** False when the text is no workspace, then nothing changes. */
    fun read(text: String): Boolean {
        fun node(element: Element, kind: Kind): Node = Node(kind, element.getAttribute("name")).also { node ->
            if (kind == Kind.FILE) node.apply { uri = name; name = nameOf(uri) }
            else for (child in element.elements()) when (child.tagName) {
                "Folder" -> node.children += node(child, Kind.FOLDER)
                "File" -> if (child.getAttribute("name").isNotEmpty()) node.children += node(child, Kind.FILE)
            }
        }
        val found = try {
            val root = SafeXml.parse(text).documentElement.takeIf { it.tagName == "NotepadPlus" } ?: return false
            root.elements("Project").map { node(it, Kind.PROJECT) }.ifEmpty { if (root.elements().isEmpty()) emptyList() else return false }
        } catch (_: Exception) {
            return false
        }
        projects.clear()
        projects.addAll(found)
        modified = false
        return true
    }

    /** What stays in the settings. A workspace that was not saved is there whole. */
    fun state() = if (file == null && projects.isEmpty()) emptyList() else listOf(file?.uri.orEmpty(), file?.name.orEmpty(), modified.toString(), write())
    fun restore(state: List<String>) {
        if (state.size != 4 || !read(state[3])) return
        file = state[0].takeIf(String::isNotEmpty)?.let { FolderItem(it, state[1]) }
        modified = state[2] == "true"
    }

    /** Find in Projects sees a panel as a folder with this address. */
    val address = ADDRESS + number

    companion object {
        const val ADDRESS = "project:"
        const val MOST_FILES = 3000
        /** The reader of the file takes 64 levels. */
        const val MOST_DEPTH = 50
        fun nameOf(uri: String) = readablePath(uri).replace('\\', '/').substringAfterLast('/').substringAfterLast(':').ifEmpty { uri }
    }
}
