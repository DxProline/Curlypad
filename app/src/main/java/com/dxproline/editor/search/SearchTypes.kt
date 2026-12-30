package com.dxproline.editor.search

import com.dxproline.editor.data.model.TextLimits

enum class SearchMode { NORMAL, EXTENDED, REGEX }

data class SearchQuery(
    val needle: String,
    val mode: SearchMode = SearchMode.NORMAL,
    val matchCase: Boolean = false,
    val wholeWord: Boolean = false,
    val wrap: Boolean = true,
    val dotMatchesNewline: Boolean = false,
)

/** UTF-16 offsets, exclusive end. Preserve a reversed selection from the editor. */
data class Selection(val anchor: Int, val caret: Int = anchor, val emptyMatch: Boolean = false) {
    val start get() = minOf(anchor, caret)
    val end get() = maxOf(anchor, caret)
}

data class Found(val start: Int, val end: Int, val wrapped: Boolean = false) {
    /** Even a zero-length match is different from an ordinary caret. */
    val selection get() = Selection(start, end, start == end)
}

/** A plan for a single undo step. Apply only if the tab and the input selection are still current. */
data class EditPlan(val text: String, val selection: Selection, val replaced: Int, val next: Found? = null)

data class SearchDocument(val id: String, val text: String)
data class SearchHit(val start: Int, val end: Int, val line: Int, val column: Int)
data class DocumentHits(val id: String, val count: Int, val hits: List<SearchHit>)
data class SearchPage(val documents: List<DocumentHits>, val total: Long, val nextSkip: Long?)

data class SearchLimits(
    val regexTimeoutMs: Long = 1_500,
    val maxChars: Int = TextLimits.CHARS,
    val maxLines: Int = TextLimits.LINES,
) {
    init {
        require(regexTimeoutMs in 1..60_000 && maxChars >= 0 && maxLines > 0)
    }
}

enum class SearchProblem {
    EMPTY_QUERY, INVALID_EXPRESSION, INVALID_ESCAPE, INVALID_REPLACEMENT, INVALID_SELECTION,
    INVALID_PAGE, OUTPUT_LIMIT, TIMEOUT, TOO_COMPLEX, BUSY, CANCELLED
}

sealed interface SearchResult<out T> {
    data class Ok<T>(val value: T) : SearchResult<T>
    data class Error(val problem: SearchProblem, val detail: String) : SearchResult<Nothing>
}

internal class SearchFailure(val problem: SearchProblem, message: String) : RuntimeException(message)
internal fun fail(problem: SearchProblem, message: String): Nothing = throw SearchFailure(problem, message)

internal fun String.insidePair(offset: Int) = offset in 1 until length &&
    this[offset - 1].isHighSurrogate() && this[offset].isLowSurrogate()

internal fun String.insideCrLf(offset: Int) = offset in 1 until length &&
    this[offset - 1] == '\r' && this[offset] == '\n'

internal fun Selection.check(text: String) {
    if (start < 0 || end > text.length || text.insidePair(start) || text.insidePair(end) ||
        (emptyMatch && start != end)) fail(SearchProblem.INVALID_SELECTION, "Invalid UTF-16 selection")
}
