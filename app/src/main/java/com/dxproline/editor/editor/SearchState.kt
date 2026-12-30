package com.dxproline.editor.editor

import com.dxproline.editor.utils.sameObject
import androidx.compose.runtime.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.data.storage.FolderItem
import com.dxproline.editor.search.*
import com.dxproline.editor.utils.wordAt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lines found by Find All. */
class SearchReport(val query: SearchQuery, val total: Long, val searched: Int, val shown: Int, val files: List<File>) {
    /** [uri] is set for a file that was not open, its [hits] have no text then and are true for a content of [length] characters. */
    class File(val id: String, val name: String, val count: Int, var hits: Marks, val lines: List<Line>, val uri: String? = null, val length: Int = 0)
    /** [first] is the index of the first of [hits] places on this line. [parts] are the found words in [text]. */
    class Line(val number: Int, val text: String, val first: Int, val hits: Int, val parts: List<IntRange>)

    companion object {
        /** A long line is shown only around the first match. */
        private const val LONG_LINE = 240

        fun lines(text: String, hits: List<SearchHit>): List<Line> {
            val lines = ArrayList<Line>()
            var i = 0
            while (i < hits.size) {
                val first = i
                while (i < hits.size && hits[i].line == hits[first].line) i++
                val start = LineBreaks.start(text, hits[first].start)
                val end = LineBreaks.next(text, hits[first].start).let { if (it < 0) text.length else LineBreaks.separatorStart(text, it) }
                // A long line is shown only around the first match.
                val from = if (hits[first].start - start > LONG_LINE / 2) hits[first].start - LONG_LINE / 4 else start
                val to = minOf(end, from + LONG_LINE)
                val lead = if (from > start) "…" else ""
                lines.add(Line(hits[first].line, lead + text.substring(from, to) + if (to < end) "…" else "", first, i - first,
                    (first until i).filter { hits[it].start < to }.map { hits[it].start - from + lead.length until minOf(hits[it].end, to) - from + lead.length }))
            }
            return lines
        }
    }
}

/**
 * The Find window of Notepad++ and what it found. Lives as long as the open documents, so a rotation changes nothing.
 * The functions are called on the main thread. Only the work with texts runs elsewhere, and a document that was
 * changed in the meantime is left alone.
 */
class SearchState(private val manager: DocumentManager, private val worker: CoroutineDispatcher = Dispatchers.Default) {
    enum class Page { FIND, REPLACE, FILES, MARK, INCREMENTAL }
    enum class Tone { DONE, WRAPPED, FAILED }
    class Status(val text: String, val tone: Tone, val hint: String? = null)

    var page by mutableStateOf<Page?>(null)
    var needle by mutableStateOf("")
    var replacement by mutableStateOf("")
    var backwards by mutableStateOf(false)
    var wholeWord by mutableStateOf(false)
    var matchCase by mutableStateOf(false)
    var wrap by mutableStateOf(true)
    var inSelection by mutableStateOf(false)
    var purge by mutableStateOf(false)
    var mode by mutableStateOf(SearchMode.NORMAL)
    var dotMatchesNewline by mutableStateOf(false)

    var status by mutableStateOf<Status?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    /** Raised after every jump to a found text. */
    var jumps by mutableIntStateOf(0)
        private set
    val history = mutableStateListOf<String>()
    val replacements = mutableStateListOf<String>()

    /** The newest first. */
    val reports = mutableStateListOf<SearchReport>()
    var showReports by mutableStateOf(false)
    /** The last visited line of a report: its file, line and place on it. */
    private var visited: Triple<SearchReport, Int, Int>? = null

    /** Marked places by the document and the style. Style 0 is Find Mark Style. */
    val marks = mutableStateMapOf<Pair<String, Int>, Marks>()

    /** An empty match is more than a caret, it has to be skipped the next time. */
    private var last: Pair<String, Selection>? = null
    private var incrementalFrom = 0

    private val query get() = SearchQuery(needle, mode, matchCase, wholeWord && mode != SearchMode.REGEX, wrap, dotMatchesNewline)
    private val TextFieldValue.place get() =
        last?.takeIf { sameObject(it.first, text) && TextRange(it.second.anchor, it.second.caret) == selection }?.second
            ?: Selection(selection.start, selection.end)

    /** Opens the window. As in Notepad++ it takes over the selected text or the word at the caret. */
    fun open(wanted: Page) {
        page = wanted
        status = null
        val value = manager.current.value
        incrementalFrom = value.selection.min
        if (value.selection.length > LONG_SELECTION) inSelection = true
        else {
            if (value.selection.collapsed) inSelection = false
            token(value)?.let { needle = it }
        }
    }

    private fun token(value: TextFieldValue): String? {
        val text = if (value.selection.collapsed) wordAt(value.text, value.selection.end)
            else if (value.selection.length <= LONG_SELECTION) value.text.substring(value.selection.min, value.selection.max) else ""
        return text.takeIf { it.isNotEmpty() && '\n' !in it && '\r' !in it }
    }

    private fun remember(list: MutableList<String>, text: String) {
        if (text.isEmpty()) return
        list.remove(text)
        list.add(0, text)
        while (list.size > 10) list.removeAt(list.lastIndex)
    }

    private val scope get() = when {
        inSelection && !manager.current.value.selection.collapsed -> "in selected text"
        wrap -> "in entire file"
        backwards -> "from start-of-file to caret"
        else -> "from caret to end-of-file"
    }
    private val hint get() = if (wrap && !matchCase && !wholeWord) null else
        "You may have forgotten to turn on \"Wrap around\" or to turn off \"Match case\" or \"Match whole word only\"."

    private fun say(text: String, tone: Tone = Tone.DONE, hint: String? = null) { status = Status(text, tone, hint) }

    /** Runs [block] elsewhere. Null means that the reason is already in [status]. */
    private suspend fun <T : Any> ask(query: SearchQuery, title: String, block: TextSearch.() -> SearchResult<T?>): Answer<T>? {
        if (busy) return null
        busy = true
        status = null
        try {
            return when (val result = withContext(worker) { block(TextSearch(query)) }) {
                is SearchResult.Ok -> Answer(result.value)
                is SearchResult.Error -> {
                    when (result.problem) {
                        SearchProblem.EMPTY_QUERY, SearchProblem.CANCELLED -> {}
                        SearchProblem.INVALID_EXPRESSION -> say("$title: Invalid Regular Expression", Tone.FAILED, result.detail)
                        SearchProblem.INVALID_ESCAPE -> say("$title: Invalid \\ sequence", Tone.FAILED, result.detail)
                        SearchProblem.INVALID_REPLACEMENT -> say("$title: This cannot be put into the text", Tone.FAILED, result.detail)
                        SearchProblem.OUTPUT_LIMIT -> say("$title: The text would be too large for the editor. Nothing was changed.", Tone.FAILED)
                        SearchProblem.BUSY -> say("$title: Earlier regular expressions are still running. Close the app and open it again to stop them.", Tone.FAILED)
                        SearchProblem.TIMEOUT, SearchProblem.TOO_COMPLEX ->
                            say("$title: The regular expression takes too long. Try a simpler one.", Tone.FAILED)
                        else -> say("$title: ${result.detail}", Tone.FAILED)
                    }
                    null
                }
            }
        } finally {
            busy = false
        }
    }
    private class Answer<T>(val value: T?)

    /** False when the user went on writing or to another tab, the result would then surprise. */
    private fun same(tab: Document, before: TextFieldValue) =
        tab === manager.current && tab.value.text == before.text && tab.value.selection == before.selection

    private fun jump(tab: Document, found: Found) {
        tab.edit(TextFieldValue(tab.value.text, TextRange(found.start, found.end)))
        last = tab.value.text to found.selection
        jumps++
    }

    suspend fun find(back: Boolean = backwards) = navigate(query, back)

    private suspend fun navigate(query: SearchQuery, back: Boolean, quiet: Boolean = false, from: Selection? = null) {
        val tab = manager.current
        val before = tab.value
        if (!quiet) remember(history, query.needle)
        val place = from ?: before.place
        val answer = ask(query, "Find") { if (back) findPrevious(before.text, place) else findNext(before.text, place) } ?: return
        if (!same(tab, before)) return
        val found = answer.value
        when {
            found == null -> say("Find: Can't find the text \"${short(query.needle)}\" " + if (quiet) "" else scopeOfFind(query, back),
                Tone.FAILED, if (quiet) null else hint)
            found.wrapped && back -> say("Find: Reached document beginning, first occurrence from the bottom found.", Tone.WRAPPED)
            found.wrapped -> say("Find: Reached document end, first occurrence from the top found.", Tone.WRAPPED)
            found.start == found.end -> say("Find: Zero length match")
        }
        if (found != null) jump(tab, found)
    }

    private fun scopeOfFind(query: SearchQuery, back: Boolean) =
        if (query.wrap) "in entire file" else if (back) "from start-of-file to caret" else "from caret to end-of-file"

    private fun short(text: String) = if (text.length > 32) text.take(28) + "..." else text

    /** Search > Select and Find Next. The selected text also becomes the text of the window. */
    suspend fun selectAndFind(back: Boolean) {
        val value = manager.current.value
        needle = token(value) ?: return
        navigate(query.copy(mode = SearchMode.NORMAL), back, from = if (value.selection.collapsed) wordRange(value) else null)
    }

    /** Search > Find (Volatile) Next. It leaves the window alone. */
    suspend fun findVolatile(back: Boolean) {
        val value = manager.current.value
        if (!value.selection.collapsed) navigate(SearchQuery(value.text.substring(value.selection.min, value.selection.max)), back, quiet = true)
    }

    /** Without this the search from inside a word would find the same word. */
    private fun wordRange(value: TextFieldValue): Selection {
        var from = value.selection.end
        while (from > 0 && wordAt(value.text, from - 1) == needle && value.selection.end - from < needle.length) from--
        val start = value.text.indexOf(needle, from).coerceAtLeast(0)
        return Selection(start, start + needle.length)
    }

    /** Search > Incremental Search looks from the place where it was opened with every letter. */
    suspend fun findWhileTyping() {
        if (needle.isEmpty()) {
            status = null
            return
        }
        val from = Selection(incrementalFrom.coerceAtMost(manager.current.value.text.length))
        navigate(SearchQuery(needle, matchCase = matchCase), back = false, quiet = true, from = from)
    }
    suspend fun findIncremental(back: Boolean) {
        navigate(SearchQuery(needle, matchCase = matchCase), back, quiet = true)
        incrementalFrom = manager.current.value.selection.min
    }

    suspend fun replace(fits: (String) -> Boolean) {
        val tab = manager.current
        val before = tab.value
        val back = backwards
        remember(history, needle)
        remember(replacements, replacement)
        val with = replacement
        val place = before.place
        val plan = (ask(query, "Replace") { replace(before.text, place, with, back) } ?: return).value!!
        if (!same(tab, before)) return
        if (!fits(plan.text)) return tooLarge("Replace")
        tab.edit(TextFieldValue(plan.text, TextRange(plan.selection.anchor, plan.selection.caret)))
        last = tab.value.text to plan.selection
        jumps++
        val next = plan.next
        when {
            plan.replaced == 0 && next == null ->
                say("Replace: no occurrence was found " + scopeOfFind(query, back), Tone.FAILED, hint)
            plan.replaced == 0 -> {}
            next == null -> say("Replace: 1 occurrence was replaced. No more occurrences were found.")
            next.wrapped -> say(if (back) "Replace: Reached document beginning, started from bottom."
                else "Replace: Reached document end, started from top.", Tone.WRAPPED)
            else -> say("Replace: 1 occurrence was replaced. The next occurrence found.")
        }
    }

    private fun tooLarge(title: String) = say("$title: The text would be too large for the editor. Nothing was changed.", Tone.FAILED)

    /** The whole replacement is one step of Undo. */
    suspend fun replaceAll(fits: (String) -> Boolean) {
        val tab = manager.current
        val before = tab.value
        remember(history, needle)
        remember(replacements, replacement)
        val with = replacement
        val back = backwards
        val inside = inSelection && !before.selection.collapsed
        val where = scope
        val place = Selection(before.selection.start, before.selection.end)
        val plan = (ask(query, "Replace All") { replaceAll(before.text, with, place, back, inside) } ?: return).value!!
        if (!same(tab, before)) return say("Replace All: The text was changed meanwhile. Nothing was replaced.", Tone.FAILED)
        if (!fits(plan.text)) return tooLarge("Replace All")
        if (plan.replaced > 0) tab.edit(TextFieldValue(plan.text, TextRange(plan.selection.anchor, plan.selection.caret)))
        say(replaced(plan.replaced) + " " + where, if (plan.replaced == 0) Tone.FAILED else Tone.DONE, if (plan.replaced == 0) hint else null)
    }

    private fun replaced(count: Int) =
        if (count == 1) "Replace All: 1 occurrence was replaced" else "Replace All: $count occurrences were replaced"

    /** Every document gets its own step of Undo. */
    suspend fun replaceInAll(fits: (String) -> Boolean) {
        remember(history, needle)
        remember(replacements, replacement)
        val with = replacement
        val all = query.copy(wrap = true)
        val skipped = mutableListOf<String>()
        var count = 0
        for (tab in manager.tabs.toList()) {
            val before = tab.value
            val place = Selection(before.selection.start, before.selection.end)
            val plan = (ask(all, "Replace in Opened Files") { replaceAll(before.text, with, place) } ?: run {
                if (count > 0) status?.let { say(it.text + " $count occurrences were already replaced.", Tone.FAILED, it.hint) }
                return
            }).value!!
            if (plan.replaced == 0) continue
            if (tab !in manager.tabs || tab.value.text != before.text || !fits(plan.text)) {
                skipped.add(tab.name)
                continue
            }
            tab.edit(TextFieldValue(plan.text, TextRange(plan.selection.anchor, plan.selection.caret)))
            count += plan.replaced
        }
        val text = "Replace in Opened Files: " + if (count == 1) "1 occurrence was replaced" else "$count occurrences were replaced"
        if (skipped.isEmpty()) say("$text.", if (count == 0) Tone.FAILED else Tone.DONE)
        else say("$text. Left unchanged: ${skipped.joinToString()}", Tone.FAILED)
    }

    suspend fun count() {
        val value = manager.current.value
        remember(history, needle)
        val inside = inSelection && !value.selection.collapsed
        val where = scope
        val back = backwards
        val count = (ask(query, "Count") { count(value.text, Selection(value.selection.start, value.selection.end), back, inside) } ?: return).value!!
        say((if (count == 1) "Count: 1 match " else "Count: $count matches ") + where, if (count == 0) Tone.FAILED else Tone.DONE, if (count == 0) hint else null)
    }

    /** Fills the Search results window. */
    suspend fun findAll(everywhere: Boolean) {
        remember(history, needle)
        val asked = query
        val current = manager.current
        val range = current.value.selection
        val inside = if (!everywhere && inSelection && !range.collapsed) Selection(range.min, range.max) else null
        val tabs = if (everywhere) manager.tabs.toList() else listOf(current)
        val names = tabs.associate { it.id to it.name }
        val documents = tabs.map { SearchDocument(it.id, it.value.text) }
        val report = (ask(asked, "Find") {
            when (val page = findAll(documents, limit = MOST_HITS, inside = inside)) {
                is SearchResult.Error -> page
                is SearchResult.Ok -> SearchResult.Ok(report(asked, page.value, documents, names))
            }
        } ?: return).value!!
        reports.add(0, report)
        while (reports.size > 5) reports.removeAt(reports.lastIndex)
        visited = null
        showReports = true
        say("Find All: ${report.total} " + if (report.total == 1L) "hit" else "hits", if (report.total == 0L) Tone.FAILED else Tone.DONE,
            if (report.total == 0L) hint else null)
    }

    private fun report(query: SearchQuery, page: SearchPage, documents: List<SearchDocument>, names: Map<String, String>): SearchReport {
        val files = page.documents.zip(documents).filter { it.first.count > 0 }.map { (found, document) ->
            val text = document.text
            val hits = found.hits
            val lines = SearchReport.lines(text, hits)
            SearchReport.File(document.id, names.getValue(document.id), found.count,
                Marks(text, IntArray(hits.size) { hits[it].start }, IntArray(hits.size) { hits[it].end }), lines)
        }
        return SearchReport(query, page.total, documents.size, page.documents.sumOf { it.hits.size }, files)
    }

    /** Opens the document and selects the [index]-th place of [file]. False when the document is closed. */
    fun visit(report: SearchReport, file: SearchReport.File, index: Int): Boolean {
        val tab = manager.tabs.firstOrNull { it.id == file.id } ?: file.uri?.let(manager::byFile) ?: return false
        manager.current = tab
        if (file.uri != null && file.hits.text.isEmpty()) {
            val text = tab.value.text
            if (text.length != file.length) {
                // The file is another one now, only the line may still be right.
                var start = 0
                repeat(file.lines.last { it.first <= index }.number - 1) { LineBreaks.next(text, start).let { if (it >= 0) start = it + 1 } }
                jump(tab, Found(start, start))
                visited = Triple(report, report.files.indexOf(file), index)
                return true
            }
            file.hits = Marks(text, file.hits.starts, file.hits.ends)
        }
        val hits = file.hits.follow(tab.value.text)
        jump(tab, Found(hits.starts[index], hits.ends[index]))
        visited = Triple(report, report.files.indexOf(file), index)
        return true
    }

    /** Search > Next Search Result goes through the newest report. [go] opens the place, see [visit]. */
    fun step(back: Boolean, go: (SearchReport, SearchReport.File, Int) -> Unit) {
        val report = visited?.first?.takeIf { it in reports } ?: reports.firstOrNull() ?: return
        val places = report.files.flatMapIndexed { f, file -> (0 until file.hits.size).map { f to it } }
        if (places.isEmpty()) return
        val at = visited?.takeIf { it.first === report }?.let { places.indexOf(it.second to it.third) }
        val next = if (at == null) (if (back) places.lastIndex else 0) else Math.floorMod(at + if (back) -1 else 1, places.size)
        val (file, index) = places[next]
        // Also a file that cannot be opened counts as visited, or the next step would stay at it.
        visited = Triple(report, file, index)
        go(report, report.files[file], index)
    }

    /** The Mark page. */
    suspend fun markAll() {
        val tab = manager.current
        val value = tab.value
        remember(history, needle)
        val inside = inSelection && !value.selection.collapsed
        val where = scope
        val found = places(query, value, inside) ?: return
        if (tab !in manager.tabs) return
        val key = tab.id to 0
        found.follow(tab.value.text)
        val before = marks[key]?.takeIf { !purge }?.follow(tab.value.text)
        marks[key] = if (before == null) found else Marks.join(before, found)
        val count = found.size
        say((if (count == 1) "Mark: 1 match " else "Mark: $count matches ") + where, if (count == 0) Tone.FAILED else Tone.DONE, if (count == 0) hint else null)
    }

    /** The Find in Files page. */
    var filters by mutableStateOf("")
    val earlierFilters = mutableStateListOf<String>()
    var folder by mutableStateOf<FolderItem?>(null)
    var subfolders by mutableStateOf(true)
    var hiddenFolders by mutableStateOf(false)
    /** Files looked through so far, or -1 when no such search runs. */
    var scanned by mutableIntStateOf(-1)
        private set
    @Volatile private var stopping = false
    fun stop() { stopping = true }

    /** Without [replace] it only fills the Search results window. Changed files get no step of Undo, but their old content goes to the backups. */
    suspend fun inFiles(engine: FolderSearch, replace: Boolean) {
        val where = folder ?: return say("Find in Files: Choose the directory first.", Tone.FAILED)
        if (busy) return
        val asked = query
        val title = if (replace) "Replace in Files" else "Find in Files"
        remember(history, needle)
        if (replace) remember(replacements, replacement)
        remember(earlierFilters, filters)
        busy = true
        stopping = false
        scanned = 0
        status = null
        val outcome = try {
            engine.run(FolderSearch.Request(where.uri, asked, filters, subfolders, hiddenFolders, if (replace) replacement else null), { stopping }) { scanned = it }
        } catch (_: IllegalArgumentException) {
            return say("$title: The filters are not valid.", Tone.FAILED)
        } finally {
            busy = false
            scanned = -1
        }
        with(outcome) {
            if (problem != null) return say(when (problem) {
                SearchProblem.INVALID_EXPRESSION -> "$title: Invalid Regular Expression"
                SearchProblem.INVALID_ESCAPE -> "$title: Invalid \\ sequence"
                SearchProblem.INVALID_REPLACEMENT -> "$title: This cannot be put into the text"
                else -> "$title: The regular expression takes too long. Try a simpler one."
            }, Tone.FAILED)
            if (unreadable != null && searched == 0) return say("$title: The directory cannot be read. Choose it again.", Tone.FAILED)
            val hint = listOfNotNull(
                "Stopped before the end.".takeIf { stopped },
                "$unread ${if (unread == 1) "file is" else "files are"} no text or could not be read.".takeIf { unread > 0 },
                "Some folders could not be read.".takeIf { unreadable != null },
                "$changedTabs open ${if (changedTabs == 1) "file was" else "files were"} changed only in the editor, save them.".takeIf { changedTabs > 0 },
                ("Not changed: " + refused.take(5).joinToString() + if (refused.size > 5) " and ${refused.size - 5} more" else "").takeIf { refused.isNotEmpty() },
            ).joinToString(" ").ifEmpty { null }
            if (!replace) {
                reports.add(0, SearchReport(asked, total, searched, shown, files))
                while (reports.size > 5) reports.removeAt(reports.lastIndex)
                visited = null
                showReports = total > 0 || showReports
            }
            val done = files.sumOf { it.count }
            val failed = refused.isNotEmpty() || total == 0L
            if (replace) say("Replace in Files: " + (if (refused.isEmpty()) (if (done == 1) "1 occurrence was replaced" else "$done occurrences were replaced") + " in " else "Changed ") +
                (written + changedTabs).let { if (it == 1) "1 file" else "$it files" }, if (failed) Tone.FAILED else Tone.DONE, hint)
            else say("Find in Files: $total ${if (total == 1L) "hit" else "hits"} in ${files.size} of $searched files", if (failed) Tone.FAILED else Tone.DONE, hint)
        }
    }

    private suspend fun places(query: SearchQuery, value: TextFieldValue, inside: Boolean = false): Marks? {
        val selection = Selection(value.selection.start, value.selection.end)
        val back = backwards
        return ask(query, "Mark") {
            val range = when {
                inside -> Selection(selection.start, selection.end)
                query.wrap -> null
                back -> Selection(0, selection.end)
                else -> Selection(selection.start, value.text.length)
            }
            var starts = IntArray(256)
            var ends = IntArray(256)
            var size = 0
            when (val result = forEach(value.text, range) { a, b ->
                if (size == starts.size) {
                    starts = starts.copyOf(size * 2)
                    ends = ends.copyOf(size * 2)
                }
                starts[size] = a
                ends[size++] = b
            }) {
                is SearchResult.Error -> result
                is SearchResult.Ok -> SearchResult.Ok(Marks(value.text, starts.copyOf(size), ends.copyOf(size)))
            }
        }?.value
    }

    /** Search > Style All Occurrences of Token and Style One Token, 1 to 5. */
    suspend fun style(number: Int, all: Boolean) {
        val tab = manager.current
        val value = tab.value
        val word = token(value) ?: return
        val found = if (all) places(SearchQuery(word, wholeWord = value.selection.collapsed || isWord(value)), value) ?: return
        else {
            val at = if (value.selection.collapsed) wordStart(value.text, value.selection.end) else value.selection.min
            Marks(value.text, intArrayOf(at), intArrayOf(at + word.length))
        }
        if (tab !in manager.tabs) return
        found.follow(tab.value.text)
        val before = marks[tab.id to number]?.follow(tab.value.text)
        marks[tab.id to number] = if (before == null) found else Marks.join(before, found)
    }

    private fun wordStart(text: String, caret: Int) = caret - com.dxproline.editor.utils.wordBefore(text, caret).length
    private fun isWord(value: TextFieldValue) = isWholeWord(value.text, value.selection.min, value.selection.max)

    /** Null clears styles 1 to 5, as Clear all Styles in Notepad++. */
    fun clear(number: Int?) {
        val id = manager.current.id
        if (number == null) (1..5).forEach { marks.remove(id to it) } else marks.remove(id to number)
        status = null
    }

    fun jumpToMark(number: Int, back: Boolean) {
        val tab = manager.current
        val places = marks[tab.id to number]?.follow(tab.value.text) ?: return
        val order = places.starts.indices.filter { places.starts[it] < places.ends[it] }
        val at = tab.value.selection
        // Around the ends of the document, as in Notepad++.
        val next = (if (back) order.lastOrNull { places.starts[it] < at.min } ?: order.lastOrNull()
            else order.firstOrNull { places.starts[it] >= at.max && places.starts[it] > at.min } ?: order.firstOrNull()) ?: return
        jump(tab, Found(places.starts[next], places.ends[next]))
    }

    /** Texts of the marked places, every one on its own line. */
    fun marked(number: Int?): String {
        val tab = manager.current
        val text = tab.value.text
        val newline = LineBreaks.separatorAt(text, LineBreaks.next(text, 0), tab.defaultNewline)
        return (if (number == null) (1..5) else (number..number)).asSequence().mapNotNull { marks[tab.id to it]?.follow(text) }
            .flatMap { m -> m.starts.indices.map { m.starts[it] to m.ends[it] } }.filter { it.first < it.second }
            .sortedBy { it.first }.joinToString(newline) { text.substring(it.first, it.second) }
    }

    /** What belongs only to closed documents is not needed anymore. */
    fun forgetClosed() {
        val open = manager.tabs.mapTo(HashSet()) { it.id }
        marks.keys.filter { it.first !in open }.forEach(marks::remove)
    }

    companion object {
        /** Notepad++ then searches in the selection instead of for it. */
        const val LONG_SELECTION = 1024
        const val MOST_HITS = 10_000
        fun isWholeWord(text: String, from: Int, to: Int) = from < to && (from until to).all { isWordPart(text[it]) } &&
            (from == 0 || !isWordPart(text[from - 1])) && (to == text.length || !isWordPart(text[to]))
        private fun isWordPart(c: Char) = c.isLetterOrDigit() || c == '_'
    }
}
