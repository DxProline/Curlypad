package com.dxproline.editor.search

/** Stateless, blocking operations on immutable strings. Call from a background dispatcher. */
class TextSearch(private val query: SearchQuery, private val limits: SearchLimits = SearchLimits()) {
    private fun <T> run(block: SearchPattern.() -> T): SearchResult<T> {
        val timeout = if (query.mode == SearchMode.REGEX) limits.regexTimeoutMs else null
        return SearchRuntime.run(timeout) { guard -> block(SearchPattern(query, guard)) }
    }

    fun findNext(text: String, selection: Selection = Selection(0)): SearchResult<Found?> =
        run { navigate(text, selection, false) }

    fun findPrevious(text: String, selection: Selection = Selection(text.length)): SearchResult<Found?> =
        run { navigate(text, selection, true) }

    private fun SearchPattern.navigate(text: String, selection: Selection, backwards: Boolean): Found? {
        selection.check(text)
        val point = if (backwards) selection.start else selection.end
        fun seek(from: Int, to: Int, wrapped: Boolean): Found? {
            if (backwards) return last(text, to, point.takeIf { selection.emptyMatch })?.let { Found(it.first, it.last + 1, wrapped) }
            var hit: Found? = null
            scan(text, from, to) { a, b, _ ->
                if (selection.emptyMatch && a == point && b == point) return@scan true
                hit = Found(a, b, wrapped)
                false
            }
            return hit
        }
        val first = if (backwards) seek(0, point, false) else seek(point, text.length, false)
        return if (first != null || !query.wrap) first else seek(0, text.length, true)
    }

    /** With wrap off the selection is included, followed by the rest of the chosen direction. */
    private fun scope(text: String, selection: Selection?, backwards: Boolean, inside: Boolean): Pair<Int, Int> {
        selection?.check(text)
        return when {
            inside && selection != null -> selection.start to selection.end
            selection == null || query.wrap -> 0 to text.length
            backwards -> 0 to selection.end
            else -> selection.start to text.length
        }
    }

    /** With [inside] only the selected text counts. */
    fun count(
        text: String, selection: Selection? = null, backwards: Boolean = false, inside: Boolean = false,
    ): SearchResult<Int> = run {
        val (from, to) = scope(text, selection, backwards, inside)
        var count = 0
        scan(text, from, to) { _, _, _ -> count++; true }
        count
    }

    /** All places, in the whole text or only in [inside]. */
    fun forEach(text: String, inside: Selection? = null, visit: (start: Int, end: Int) -> Unit): SearchResult<Unit> = run {
        inside?.check(text)
        scan(text, inside?.start ?: 0, inside?.end ?: text.length) { a, b, _ -> visit(a, b); true }
    }

    /**
     * Replace only a verified selection. Otherwise, the first click only selects the next match.
     * A zero-length match may be replaced only if returned by an earlier navigation.
     */
    fun replace(
        text: String, selection: Selection, replacement: String, backwards: Boolean = false,
    ): SearchResult<EditPlan> = run {
        selection.check(text)
        val template = Replacement(replacement, query.mode)
        var result: String? = null
        var after = selection.start
        if (selection.start != selection.end || selection.emptyMatch) {
            scan(text, selection.start) { a, b, match ->
                if (a == selection.start && b == selection.end) {
                    val out = SearchOutput(limits)
                    out.append(text, 0, a)
                    template.appendTo(out, text, match, guard)
                    after = out.length
                    out.append(text, b)
                    result = out.finish(guard).also { if (it.insideCrLf(after) || it.insidePair(after)) after++ }
                }
                false
            }
        }
        val updated = result ?: text
        val point = if (backwards) selection.start else after
        // As in Notepad++, a match inside a larger selection is the next one.
        val origin = when {
            result != null -> Selection(point, emptyMatch = selection.emptyMatch)
            selection.start == selection.end -> selection
            else -> Selection(if (backwards) selection.end else selection.start)
        }
        val next = navigate(updated, origin, backwards)
        EditPlan(updated, next?.selection ?: if (result == null) selection else origin, if (result == null) 0 else 1, next)
    }

    /** Single forward pass over the original range. Inserted text is never searched again. The caret stays at its text. */
    fun replaceAll(
        text: String, replacement: String, selection: Selection? = null, backwards: Boolean = false, inside: Boolean = false,
    ): SearchResult<EditPlan> = run {
        val (from, to) = scope(text, selection, backwards, inside)
        val places = intArrayOf(selection?.anchor ?: 0, selection?.caret ?: 0)
        val moved = places.copyOf()
        val template = Replacement(replacement, query.mode)
        val out = SearchOutput(limits)
        var copied = 0
        var count = 0
        scan(text, from, to) { a, b, match ->
            out.append(text, copied, a)
            val began = out.length
            template.appendTo(out, text, match, guard)
            copied = b
            for (i in places.indices) if (places[i] >= b) moved[i] = places[i] + out.length - b
                else if (places[i] > a) moved[i] = began
            count++
            true
        }
        if (count == 0) EditPlan(text, selection ?: Selection(0), 0)
        else {
            out.append(text, copied)
            val updated = out.finish(guard)
            fun whole(at: Int) = if (updated.insideCrLf(at) || updated.insidePair(at)) at + 1 else at
            EditPlan(updated, Selection(whole(moved[0]), whole(moved[1])), count)
        }
    }

    /**
     * All open tabs, in supplied order, or only the range [inside] of a single one. Counts are exact even when the hit list is paged.
     * Numbering starts at 1 for both lines and Unicode code-point columns.
     */
    fun findAll(
        documents: List<SearchDocument>, skip: Long = 0, limit: Int = 1_000, inside: Selection? = null,
    ): SearchResult<SearchPage> {
        if (skip < 0 || limit !in 1..10_000)
            return SearchResult.Error(SearchProblem.INVALID_PAGE, "Use skip >= 0 and a page size of 1..10000")
        val snapshot = documents.toList()
        return run {
            var total = 0L
            var shown = 0
            val results = snapshot.map { doc ->
                val hits = mutableListOf<SearchHit>()
                var count = 0
                val text = doc.text
                var at = 0
                var line = 1
                var column = 1
                inside?.check(text)
                scan(text, inside?.start ?: 0, inside?.end ?: text.length) { a, b, _ ->
                    if (total >= skip && shown < limit) {
                        while (at < a) {
                            guard.tick()
                            val c = text[at++]
                            when {
                                c == '\n' || (c == '\r' && text.getOrNull(at) != '\n') -> {
                                    line++
                                    column = 1
                                }
                                c != '\r' && !c.isLowSurrogate() -> column++
                            }
                        }
                        hits.add(SearchHit(a, b, line, column))
                        shown++
                    }
                    count++
                    total++
                    true
                }
                DocumentHits(doc.id, count, hits)
            }
            SearchPage(results, total, if (total - skip > shown) skip + shown else null)
        }
    }
}
