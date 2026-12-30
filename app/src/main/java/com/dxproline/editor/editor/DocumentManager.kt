package com.dxproline.editor.editor

import com.dxproline.editor.utils.sameObject
import com.dxproline.editor.utils.commonStart
import com.dxproline.editor.utils.commonEnd
import androidx.compose.runtime.*
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.data.model.LineEnding
import com.dxproline.editor.data.model.RecentFile
import com.dxproline.editor.data.model.SessionState
import com.dxproline.editor.data.model.TextLimits
import com.dxproline.editor.data.model.ViewState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.repository.FileOperationResult
import com.dxproline.editor.data.repository.FileRepository
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.utils.readablePath
import com.dxproline.editor.utils.sameFile

class DocumentManager(restored: SessionState? = null) {
    /** What Preferences > New Document says. Stands first, the tabs below already use it. */
    var newFormat: () -> FileEncoding = { FileEncoding.UTF8 }
    var newEnding: () -> LineEnding = { LineEnding.CRLF }
    /** How many characters all tabs may have together when another file is opened. */
    var room = TextLimits.toOpen
    val tabs = mutableStateListOf<Document>().apply {
        restored?.tabs?.mapTo(this, Document::restore)
        if (isEmpty()) add(newDocument(this))
        // Pinned tabs always stand first.
        restored?.pinned?.let { pinned -> sortByDescending { it.id in pinned } }
    }
    private var shown by mutableStateOf(tabs.firstOrNull { it.id == restored?.currentId } ?: tabs.first())
    /** Tabs in the order they were last used, the newest at the end. */
    private val used = ArrayList<Document>()
    var current: Document
        get() = shown
        set(tab) {
            if (split && !isIn(tab, view)) focus(1 - view)
            if (tab === shown) return
            keepCaret(shown, view)
            used.remove(shown)
            used.add(shown)
            shown = tab
            takeCaret(tab, view)
        }

    /** Tabs of two views by their ids: 1 the main one, 2 the other one, 3 both. A tab that is not here is in the main one. */
    private val places = mutableStateMapOf<String, Int>()
    /** What the view without the caret shows. Null while there is only one. */
    private var beside by mutableStateOf<Document?>(null)
    /** The view with the caret, 0 is the main one. */
    var view by mutableIntStateOf(0)
        private set
    val split get() = beside != null
    fun shownIn(view: Int): Document? = if (view == this.view) shown else beside
    private fun isIn(tab: Document, view: Int) = (places[tab.id] ?: 1) and (1 shl view) != 0
    fun tabsOf(view: Int): List<Document> = if (split) tabs.filter { isIn(it, view) } else tabs.toList()
    /** The tab is open in both views. */
    fun isClone(tab: Document) = split && places[tab.id] == 3

    /** The caret of a clone in the view that does not have the focus, with the text it belongs to. */
    private val carets = HashMap<Pair<String, Int>, TextFieldValue>()
    private fun keepCaret(tab: Document, view: Int) {
        if (isClone(tab)) carets[tab.id to view] = tab.value
    }
    private fun takeCaret(tab: Document, view: Int) = caretOf(tab, view)?.let { tab.edit(TextFieldValue(tab.value.text, it)) }
    /** Moved along with the text that has been changed in the other view. */
    fun caretOf(tab: Document, view: Int): TextRange? {
        if (!isClone(tab)) return null
        val kept = carets[tab.id to view] ?: return null
        val now = tab.value.text
        if (sameObject(now, kept.text)) return kept.selection
        val same = commonStart(kept.text, now)
        val tail = commonEnd(kept.text, now, same)
        fun follow(at: Int) = if (at <= same) at else if (at >= kept.text.length - tail) at + now.length - kept.text.length else same
        return TextRange(follow(kept.selection.start), follow(kept.selection.end))
    }

    /** Gives the caret to the other view. */
    fun focus(to: Int) {
        val next = beside ?: return
        if (to == view) return
        val before = shown
        keepCaret(before, view)
        used.remove(before)
        used.add(before)
        beside = before
        shown = next
        view = to
        takeCaret(next, to)
    }

    /** View > Move/Clone Current Document. False when it would leave the only view without a tab. */
    fun toOtherView(clone: Boolean): Boolean {
        val tab = shown
        val from = view
        if (!split) {
            if (!clone && tabs.size == 1) return false
            val left = tabs - tab
            if (clone) {
                places[tab.id] = 3
                beside = tab
                carets[tab.id to 0] = tab.value
                carets[tab.id to 1] = tab.value
            } else {
                places[tab.id] = 2
                val next = previous() ?: left[minOf(tabs.indexOf(tab), left.lastIndex)]
                shown = next
                beside = tab
            }
            focus(1)
            return true
        }
        val known = places[tab.id] ?: 1
        if (known != 3) carets[tab.id to 1 - from] = tab.value
        places[tab.id] = 3
        focus(1 - from)
        current = tab
        if (!clone) leave(tab, from)
        return true
    }

    /** Takes a clone out of one of its views. The document stays open in the other one. */
    fun leave(tab: Document, from: Int) {
        if (!isClone(tab)) return
        val before = tabsOf(from)
        if (view == from && shown === tab) keepCaret(tab, from)
        val inFront = shown === tab && view == from
        places[tab.id] = 1 shl (1 - from)
        showNeighbour(before, tab, from)
        // The document now has only the caret of the other view.
        if (inFront) carets[tab.id to 1 - from]?.let { kept ->
            places[tab.id] = 3
            caretOf(tab, 1 - from)?.let { tab.edit(TextFieldValue(tab.value.text, it)) }
            places[tab.id] = 1 shl (1 - from)
        }
        carets.keys.removeAll { it.first == tab.id }
        joinEmpty()
    }

    private fun showNeighbour(before: List<Document>, gone: Document, view: Int) {
        if (shownIn(view) !== gone) return
        val left = before - gone
        val next = left.getOrNull(minOf(before.indexOf(gone), left.lastIndex)) ?: return
        if (view == this.view) { shown = next; takeCaret(next, view) } else beside = next
    }

    /** A view without tabs goes away and the other one takes its place. */
    private fun joinEmpty() {
        val empty = (0..1).firstOrNull { tabsOf(it).isEmpty() } ?: return
        shownIn(1 - empty)?.let { shown = it }
        single()
    }
    private fun single() {
        beside = null
        view = 0
        places.clear()
        carets.clear()
    }

    /** Puts tabs into views as a session says. [shown] are the tabs that the two views show. */
    fun arrange(places: Map<String, Int>, shown: List<Document?>, active: Int) {
        single()
        val known = tabs.associate { it.id to (places[it.id] ?: 1) }.filterValues { it in 1..3 }
        val lists = (0..1).map { view -> tabs.filter { (known[it.id] ?: 1) and (1 shl view) != 0 } }
        if (lists.any { it.isEmpty() }) return shown.getOrNull(active).let { if (it != null && it in tabs) this.shown = it }
        this.places.putAll(known)
        val fronts = (0..1).map { view -> shown.getOrNull(view)?.takeIf { it in lists[view] } ?: lists[view].first() }
        view = active.coerceIn(0, 1)
        this.shown = fronts[view]
        beside = fronts[1 - view]
        for (tab in tabs) if (known[tab.id] == 3) carets[tab.id to 1 - view] = tab.value
    }
    init { restored?.views?.let { views -> if (views.places.isNotEmpty()) {
        val other = tabs.firstOrNull { it.id == views.otherId }
        arrange(views.places, if (views.active == 1) listOf(other, shown) else listOf(shown, other), views.active)
    } } }
    /** Ids of pinned tabs. */
    val pinned = mutableStateListOf<String>().apply { restored?.pinned?.let(::addAll) }
    /** Colors 1 to 5 by the id of the tab. */
    val colors = mutableStateMapOf<String, Int>().apply { restored?.colors?.let(::putAll) }

    /** Files that were closed, the last one first. As in Notepad++, an open file is not in the list. */
    val recent = mutableStateListOf<RecentFile>()


    /** Edit > Clipboard History, the newest first. Kept only while the app runs, there may be anything in it. */
    val clips = mutableStateListOf<String>()
    fun keepClip(text: String) {
        if (text.isEmpty() || clips.firstOrNull() == text) return
        clips.remove(text)
        clips.add(0, text)
        while (clips.size > MAX_CLIPS || clips.size > 1 && clips.sumOf { it.length } > MAX_CLIP_CHARS) clips.removeAt(clips.lastIndex)
    }

    /** Told about every tab that is closed with unsaved text. */
    var discarded: (Document) -> Unit = {}

    /** The Find window. It works with these documents and lives as long as they do. */
    val search = SearchState(this)

    fun forget(uri: String) = recent.removeAll { sameFile(it.uri, uri) }

    fun state() = SessionState(tabs.map { it.state() }, current.id, pinned.toList(), colors.toMap(),
        views = beside?.let { ViewState(tabs.associate { tab -> tab.id to (places[tab.id] ?: 1) }, it.id, view) } ?: ViewState())

    fun togglePin(tab: Document) {
        val from = tabs.indexOf(tab)
        if (from < 0) return
        if (!pinned.remove(tab.id)) pinned.add(tab.id)
        // As in Notepad++, the tab moves to the border between pinned and other tabs.
        val border = tabs.count { it !== tab && it.id in pinned }
        if (from != border) tabs.add(border, tabs.removeAt(from))
    }

    /** Moves [tab] among the tabs of its kind, pinned ones never mix with the others. */
    fun move(tab: Document, to: Int) {
        val from = tabs.indexOf(tab)
        if (from < 0) return
        val border = tabs.count { it.id in pinned }
        val at = if (tab.id in pinned) to.coerceIn(0, border - 1) else to.coerceIn(border, tabs.lastIndex)
        if (from != at) tabs.add(at, tabs.removeAt(from))
    }

    /** Performs an entry of View > Tab. */
    fun tabCommand(label: String) {
        val all = tabs
        val tabs = tabsOf(view)
        val at = tabs.indexOf(current)
        /** The place among all tabs. */
        fun near(step: Int) = tabs.getOrNull(at + step)?.let(all::indexOf) ?: all.indexOf(current)
        when (label) {
            "First Tab" -> current = tabs.first()
            "Last Tab" -> current = tabs.last()
            "Next Tab" -> current = tabs[(at + 1) % tabs.size]
            "Previous Tab" -> current = tabs[(at + tabs.size - 1) % tabs.size]
            "Move to Start" -> move(current, 0)
            "Move to End" -> move(current, all.lastIndex)
            "Move Tab Forward" -> move(current, near(1))
            "Move Tab Backward" -> move(current, near(-1))
            "Remove Color" -> colors.remove(current.id)
            else -> if (label.startsWith("Apply Color ")) colors[current.id] = label.last().digitToInt()
            else tabs.getOrNull(label.first().digitToInt() - 1)?.let { current = it }
        }
    }

    /** The tab that was shown before the current one. */
    fun previous() = used.lastOrNull { it !== current && it in tabs }

    /** Tabs that an entry of File > Close Multiple Documents closes. */
    fun toClose(label: String): List<Document> {
        val here = tabsOf(view)
        val at = here.indexOf(current)
        return when (label) {
            "Close All but Active Document" -> tabs - current
            "Close All but Pinned Documents" -> tabs.filter { it.id !in pinned }
            "Close All to the Left" -> here.take(at)
            "Close All to the Right" -> here.drop(at + 1)
            "Close All Unchanged" -> tabs.filter { !it.modified }
            else -> tabs.toList()
        }
    }

    /** Performs an entry of Window > Sort By. Equal tabs keep their order. */
    fun sort(label: String) {
        fun type(tab: Document) = tab.name.substringAfterLast('.', "").lowercase()
        val order: Comparator<Document> = when {
            label.startsWith("Name") -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            label.startsWith("Path") -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.file?.uri?.let(::readablePath) ?: it.name }
            label.startsWith("Type") -> compareBy { type(it) }
            label.startsWith("Content") -> compareBy { it.value.text.length }
            else -> compareBy { it.file?.lastModified ?: 0L }
        }
        val down = label.endsWith("Descending") || label.endsWith("Z to A")
        val sorted = tabs.sortedWith(compareByDescending<Document> { it.id in pinned }.then(if (down) order.reversed() else order))
        tabs.clear()
        tabs.addAll(sorted)
    }

    /** Like Notepad++, a new tab gets the lowest number that no other unsaved tab uses. */
    private fun newDocument(open: List<Document>): Document {
        val used = open.filter { it.isNew }.mapTo(HashSet()) { it.name }
        val name = generateSequence(1) { it + 1 }.map { "new $it" }.first { it !in used }
        return Document(name, "Text", format = newFormat(), defaultNewline = LineBreaks.separator(newEnding()))
    }

    fun byFile(uri: String) = tabs.firstOrNull { it.file != null && sameFile(it.file?.uri, uri) }

    private fun activate(uri: String): Boolean {
        current = byFile(uri) ?: return false
        return true
    }

    /** Opens all files and returns one message about those that failed. */
    suspend fun open(uris: List<String>, repository: FileRepository): String? {
        val failed = uris.distinct().mapNotNull { uri -> open(uri, repository)?.let { uri to it } }
        if (failed.size == 1 && uris.size == 1) return failed.single().second
        return failed.takeIf { it.isNotEmpty() }?.joinToString("\n\n", "Some files could not be opened.\n\n") { (uri, reason) ->
            readablePath(uri).substringAfterLast('/').substringAfterLast(':') + ": " + reason
        }
    }

    suspend fun open(uri: String, repository: FileRepository): String? {
        if (activate(uri)) return null
        when (val result = repository.open(uri)) {
            is FileOperationResult.Failure -> {
                if (result.gone) forget(uri)
                return result.message
            }
            is FileOperationResult.Opened -> {
                // A tab may have appeared while the provider was reading.
                if (activate(uri)) return null
                val file = result.file
                val content = result.content
                // The unsaved text of a tab is a second copy. A short file never makes the difference.
                val open = tabs.sumOf { it.value.text.length + if (it.modified) it.original.length.toLong() else 0L }
                if (content.text.length > SHORT && open + content.text.length > room)
                    return "There is not enough memory for another large file. Close some large tabs first."
                val tab = Document(file.name, Languages.detect(file.name, content.text).id, content.text, file,
                    content.format, content.lineEnding, defaultNewline = Document.firstNewline(content.text, LineBreaks.separator(newEnding())))
                // Like Notepad++, a file takes the place of a lone empty tab.
                val blank = tabs.singleOrNull()?.takeIf { it.isBlank && it.id !in pinned }
                add(tab)
                tabs.remove(blank)
                forget(uri)
                return null
            }
            else -> error("Unexpected result of opening")
        }
    }

    /** A new tab belongs to the view with the caret. */
    private fun add(tab: Document) {
        if (split) places[tab.id] = 1 shl view
        tabs.add(tab)
        current = tab
    }

    fun create() = add(newDocument(tabs))

    /** Opens an older text as a new unsaved tab. The file it came from is not touched. */
    fun openBackup(name: String, text: String, format: FileEncoding) {
        val dot = name.lastIndexOf('.').let { if (it > 0) it else name.length }
        val taken = tabs.mapTo(HashSet()) { it.name }
        val free = generateSequence(1) { it + 1 }.map { name.take(dot) + " - Backup" + (if (it == 1) "" else " $it") + name.drop(dot) }.first { it !in taken }
        val empty = Document(free, Languages.detect(free, text).id, format = format,
            defaultNewline = LineBreaks.separatorAt(text, LineBreaks.next(text, 0), "\r\n"))
        add(Document.restore(empty.state().copy(text = text)))
    }

    /** Tabs with unsaved text stay open, the user has to decide about them. From right to left, as in Notepad++. */
    fun closeUnmodified(among: List<Document> = tabs.toList()) = among.filterNot { it.modified }.reversed().forEach(::close)

    fun close(tab: Document) {
        val i = tabs.indexOf(tab)
        if (i < 0) return
        // The last blank tab has nothing to close, so it stays as it is, also with its number. Notepad++ replaces only a renamed one.
        if (tabs.size == 1 && tab.isBlank && ASSIGNED.matches(tab.name)) {
            pinned.remove(tab.id)
            return
        }
        if (tab.modified && tab.value.text.isNotEmpty()) discarded(tab)
        val lists = (0..1).map(::tabsOf)
        tabs.removeAt(i)
        used.remove(tab)
        pinned.remove(tab.id)
        colors.remove(tab.id)
        tab.file?.let {
            forget(it.uri)
            recent.add(0, RecentFile(it.uri, tab.name))
            if (recent.size > MAX_RECENT) recent.removeRange(MAX_RECENT, recent.size)
        }
        // A clone was the only document.
        if (split && tabs.isEmpty()) single()
        if (split) {
            for (one in 0..1) showNeighbour(lists[one], tab, one)
            places.remove(tab.id)
            carets.keys.removeAll { it.first == tab.id }
            joinEmpty()
        }
        else if (tabs.isEmpty()) create()
        else if (current === tab) current = tabs[minOf(i, tabs.lastIndex)]
        used.remove(tab)
    }

    private companion object {
        /** A name that a new tab gets, not one the user chose. */
        val ASSIGNED = Regex("new \\d+")
        const val MAX_RECENT = 10
        const val SHORT = 1_000_000
        const val MAX_CLIPS = 50
        const val MAX_CLIP_CHARS = 2_000_000
    }
}
