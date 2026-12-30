package com.dxproline.editor.editor

import com.dxproline.editor.data.model.TextLimits
import com.dxproline.editor.columns.insideCell
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.data.repository.FileOperationResult
import com.dxproline.editor.data.repository.FileRepository
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.findinfiles.*
import com.dxproline.editor.search.*
import com.dxproline.editor.utils.readablePath
import com.dxproline.editor.utils.sameFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Find in Files and Replace in Files. A file that is open in a tab is searched as it stands in the editor, and a replacement
 * changes only the editor then, so nobody loses an unsaved work and Undo brings it back.
 */
class FolderSearch(
    private val storage: FileStorage, private val repository: FileRepository, private val manager: DocumentManager,
    /** Gets the previous content of every file that was changed. */
    private val replaced: suspend (uri: String, name: String, content: ByteArray, format: FileEncoding) -> Unit = { _, _, _, _ -> },
) {
    class Request(val folder: String, val query: SearchQuery, val masks: String, val subfolders: Boolean, val hidden: Boolean, val replacement: String? = null)
    /** [unread] were no text or could not be opened, [refused] could not be changed. */
    class Outcome(val files: List<SearchReport.File>, val total: Long, val searched: Int, val shown: Int, val unread: Int, val refused: List<String>,
                  val written: Int, val changedTabs: Int, val stopped: Boolean, /** The search did not even start. */ val problem: SearchProblem? = null, val unreadable: String? = null)

    private class Open(val tab: Document, val uri: String, val text: String, val name: String)
    private class Edit(val tab: Document, val uri: String, val before: String, val after: String)

    suspend fun run(request: Request, stop: () -> Boolean, progress: (Int) -> Unit): Outcome {
        val open = manager.tabs.mapNotNull { tab -> tab.file?.let { Open(tab, it.uri, tab.value.text, tab.name) } }
        val edits = ArrayList<Edit>()
        val files = ArrayList<SearchReport.File>()
        val refused = ArrayList<String>()
        var unread = 0
        var shown = 0
        var searched = 0
        var problem: SearchProblem? = null
        var unreadable: String? = null
        val totals = withContext(Dispatchers.IO) {
            var content = FileOperationResult.Opened(com.dxproline.editor.data.model.FileMetadata("", ""), com.dxproline.editor.data.model.DecodedText(""))
            var name = ""
            var tab: Open? = null
            val tree = object : FileTree {
                override fun children(folder: String) = storage.children(folder).asSequence()
                    .filter { !it.folder || request.hidden || !it.name.startsWith('.') }.map { Entry(it.uri, it.name, it.folder) }

                override fun read(id: String, maxChars: Int): String {
                    tab = open.firstOrNull { sameFile(it.uri, id) }
                    tab?.let {
                        name = it.name
                        return it.text
                    }
                    when (val result = runBlocking { repository.open(id, retain = false) }) {
                        is FileOperationResult.Opened -> content = result
                        is FileOperationResult.Failure -> throw IOException(result.message)
                        else -> throw IOException()
                    }
                    name = content.file.name
                    return content.content.text
                }

                override fun replaceIfCurrent(id: String, text: String): Boolean {
                    if (text.length > MOST_CHARS || LineBreaks.countLines(text) > MOST_LINES) return false
                    tab?.let {
                        if (it.tab.readOnly) return false
                        edits += Edit(it.tab, it.uri, it.text, text)
                        return true
                    }
                    val old = content.content
                    // It writes only when the file still holds the same bytes, and through the journal.
                    val result = runBlocking { repository.save(id, text, old.format, old.text, old.format, retain = false) }
                    val before = (result as? FileOperationResult.Saved)?.replaced ?: (result as? FileOperationResult.Failure)?.lost
                    if (before != null && before.isNotEmpty()) runBlocking { replaced(id, name, before, old.format) }
                    return result is FileOperationResult.Saved
                }
            }
            FindInFiles(tree, FileMasks(request.masks), request.subfolders, sampleLimit = SearchState.MOST_HITS).run(request.folder, request.query, request.replacement, stop) { event ->
                val error = event.error
                if (error != null && error != "CONFLICT") {
                    if (event.id == request.folder) {
                        problem = SearchProblem.entries.firstOrNull { it.name == error }
                        if (problem == null) unreadable = error
                    } else unread++
                } else searched++
                if (event.count > 0) {
                    val path = readablePath(event.id)
                    if (error != null) refused += path
                    val text = tab?.text ?: content.content.text
                    val sample = event.sample.take(SearchState.MOST_HITS - shown)
                    shown += sample.size
                    val hits = hits(text, sample)
                    val own = tab
                    files += SearchReport.File(own?.tab?.id ?: event.id, path, event.count,
                        // Texts of closed files are not kept, all of them together could fill the memory.
                        Marks(if (own != null) text else "", IntArray(hits.size) { hits[it].start }, IntArray(hits.size) { hits[it].end }),
                        SearchReport.lines(text, hits), event.id.takeIf { own == null }, text.length)
                }
                progress(searched)
            }
        }
        var changed = 0
        for (edit in edits) {
            // The tab may belong to another file by now.
            if (edit.tab in manager.tabs && edit.tab.file?.uri == edit.uri && edit.tab.value.text == edit.before && !edit.tab.readOnly) {
                var caret = edit.tab.value.selection.end.coerceAtMost(edit.after.length)
                while (edit.after.insideCell(caret)) caret++
                edit.tab.edit(androidx.compose.ui.text.input.TextFieldValue(edit.after, androidx.compose.ui.text.TextRange(caret)))
                changed++
            } else refused += edit.tab.name
        }
        return Outcome(files.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }), totals.matches, searched, shown, unread, refused,
            totals.saved - edits.size, changed, totals.stopped, problem, unreadable)
    }

    private fun hits(text: String, found: List<Found>): List<SearchHit> {
        var line = 1
        var next = LineBreaks.next(text, 0)
        var start = 0
        return found.map {
            while (next in 0 until it.start) {
                line++
                start = next + 1
                next = LineBreaks.next(text, start)
            }
            SearchHit(it.start, it.end, line, it.start - start + 1)
        }
    }

    private companion object {
        const val MOST_CHARS = TextLimits.CHARS
        const val MOST_LINES = TextLimits.LINES
    }
}
