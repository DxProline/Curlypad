package com.dxproline.editor.editor

import android.annotation.SuppressLint
import androidx.compose.runtime.*
import com.dxproline.editor.data.storage.FolderItem
import com.dxproline.editor.utils.documentPath
import com.dxproline.editor.utils.readablePath
import com.dxproline.editor.utils.sameFile
import java.io.IOException

/** View > Folder as Workspace. Only folders the user has chosen, a folder is read when it is unfolded. */
class Workspace(private val read: suspend (String) -> List<FolderItem> = { emptyList() }) {
    class Row(val item: FolderItem, val depth: Int, val root: Boolean, val open: Boolean, val failed: Boolean)

    val roots = mutableStateListOf<FolderItem>()
    private val content = mutableStateMapOf<String, List<FolderItem>>()
    private val failed = mutableStateMapOf<String, Boolean>()
    private val open = mutableStateMapOf<String, Boolean>()
    /** The file shown by Locate Current File. */
    var located by mutableStateOf<String?>(null)
        private set
    /** Grows with every Locate Current File, also when it shows the same file again. */
    var locations by mutableIntStateOf(0)
        private set

    val rows: List<Row> by derivedStateOf {
        val out = ArrayList<Row>()
        val above = HashSet<String>()
        fun add(item: FolderItem, depth: Int, root: Boolean) {
            // A provider could name a folder inside itself.
            if (!above.add(item.uri)) return
            val unfolded = item.folder && open[item.uri] == true
            out += Row(item, depth, root, unfolded, item.uri in failed)
            if (unfolded && depth < MAX_DEPTH) content[item.uri]?.forEach { add(it, depth + 1, false) }
            above.remove(item.uri)
        }
        roots.forEach { add(it, 0, true) }
        out
    }

    /** False when the folder is already there. */
    suspend fun add(folder: FolderItem): Boolean {
        if (roots.any { sameFile(it.uri, folder.uri) }) return false
        roots.add(folder)
        show(folder)
        return true
    }

    fun remove(folder: FolderItem) {
        roots.removeAll { it.uri == folder.uri }
        forget()
    }

    fun clear() {
        roots.clear()
        forget()
    }

    /** Folders of a removed root are not read anymore. */
    private fun forget() {
        val used = HashSet<String>()
        fun walk(uri: String) { if (used.add(uri)) content[uri]?.forEach { if (it.folder) walk(it.uri) } }
        roots.forEach { walk(it.uri) }
        for (map in listOf(content, failed, open)) map.keys.retainAll(used)
        if (content.values.none { all -> all.any { it.uri == located } }) located = null
    }

    private suspend fun children(folder: String): List<FolderItem>? = try {
        read(folder).sortedWith(compareByDescending<FolderItem> { it.folder }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }).also { failed.remove(folder) }
    } catch (_: IOException) {
        failed[folder] = true
        null
    }

    private suspend fun show(folder: FolderItem) {
        content[folder.uri] = children(folder.uri).orEmpty()
        open[folder.uri] = true
    }

    suspend fun toggle(folder: FolderItem) { if (open[folder.uri] == true) open[folder.uri] = false else show(folder) }

    /** Large trees are unfolded only partly, the user would not find anything there anyway. */
    suspend fun unfoldAll() {
        val waiting = ArrayDeque(roots)
        var left = MOST_FOLDERS
        while (waiting.isNotEmpty() && left-- > 0) {
            val folder = waiting.removeFirst()
            if (open[folder.uri] != true) show(folder)
            waiting.addAll(content[folder.uri].orEmpty().filter { it.folder })
        }
    }

    fun foldAll() = open.clear()

    /** Files may come and go while another app works with them. */
    suspend fun refresh() {
        for (uri in open.filterValues { it }.keys.toList()) children(uri)?.let { if (open[uri] == true) content[uri] = it }
    }

    /** Folders from a root down to the parent of [uri] and the names that lead to it, when its provider names documents by their path. */
    private fun way(uri: String): Pair<FolderItem, List<String>>? {
        val (provider, path) = documentPath(uri) ?: return null
        return roots.mapNotNull { root ->
            val (owner, base) = documentPath(root.uri) ?: return@mapNotNull null
            val start = if (base.endsWith(":")) base else "$base/"
            if (owner == provider && path.startsWith(start)) root to path.removePrefix(start).split('/') else null
        }.maxByOrNull { documentPath(it.first.uri)!!.second.length }
    }

    /** Unfolds the way to the file. Null when it is in none of the folders. */
    suspend fun locate(uri: String): FolderItem? {
        val (root, names) = way(uri) ?: return null
        var at = root
        for (name in names) {
            show(at)
            at = content[at.uri]?.firstOrNull { it.name == name } ?: return null
        }
        located = at.uri
        locations++
        return at
    }

    suspend fun folderOf(uri: String): FolderItem? {
        val (root, names) = way(uri) ?: return null
        return walk(root, names.dropLast(1))
    }

    private suspend fun walk(root: FolderItem, names: List<String>): FolderItem? {
        val at = arrayListOf(root)
        for (name in names) when (name) {
            "", "." -> {}
            ".." -> if (at.size > 1) at.removeAt(at.lastIndex) else return null
            else -> {
                val folder = at.last()
                if (!folder.folder) return null
                val all = children(folder.uri) ?: return null
                at += all.firstOrNull { it.name == name } ?: all.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return null
            }
        }
        return at.last()
    }

    /** What a path in a text means. It may be whole. Otherwise, it goes on from the folder of [from] or from one of the opened folders. */
    @SuppressLint("SdCardPath") // Only compared with what somebody wrote in a text.
    suspend fun find(path: String, from: String?): FolderItem? {
        val names = path.trim().trim('"', '\'').replace('\\', '/')
        if (names.isEmpty()) return null
        for (root in roots) {
            val base = readablePath(root.uri).removeSuffix("/")
            for (start in listOf(base, base.replace("/storage/emulated/0", "/sdcard")))
                if (names == start || names.startsWith("$start/")) return walk(root, names.removePrefix(start).split('/'))
        }
        if (names.startsWith('/')) return null
        // The way starts at the root, so two dots may leave the folder of the file.
        from?.let(::way)?.let { (root, way) -> walk(root, way.dropLast(1) + names.split('/')) }?.let { return it }
        return roots.firstNotNullOfOrNull { walk(it, names.split('/')) }
    }

    private companion object {
        const val MAX_DEPTH = 40
        const val MOST_FOLDERS = 300
    }
}
