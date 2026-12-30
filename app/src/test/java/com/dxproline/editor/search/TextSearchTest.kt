package com.dxproline.editor.search

import org.junit.Assert.*
import org.junit.Test

internal fun <T> SearchResult<T>.valueOrFail(): T = when (this) {
    is SearchResult.Ok -> value
    is SearchResult.Error -> throw AssertionError("$problem $detail")
}

internal fun SearchResult<*>.problemOrFail(): SearchProblem = (this as SearchResult.Error).problem

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class TextSearchTest {
    private val text = "fůň fůň FŮŇ"
    private val search = TextSearch(SearchQuery("fůň"))

    @Test fun forwardBackwardWrapAndReversedSelection() {
        assertEquals(Found(0, 3), search.findNext(text).valueOrFail())
        assertEquals(Found(8, 11), search.findPrevious(text).valueOrFail())
        val reversed = Selection(7, 4)
        assertEquals(Found(8, 11), search.findNext(text, reversed).valueOrFail())
        assertEquals(Found(0, 3), search.findPrevious(text, reversed).valueOrFail())
        assertEquals(Found(0, 3, true), search.findNext(text, Selection(11)).valueOrFail())
        assertEquals(Found(8, 11, true), search.findPrevious(text, Selection(0)).valueOrFail())
    }

    @Test fun noWrapStopsAtBothEnds() {
        val s = TextSearch(SearchQuery("fůň", wrap = false))
        assertNull(s.findNext(text, Selection(8, 11)).valueOrFail())
        assertNull(s.findPrevious(text, Selection(3, 0)).valueOrFail())
        assertNull(s.findNext("").valueOrFail())
        assertEquals(2, s.count(text, Selection(4, 7)).valueOrFail())
        assertEquals(1, s.count(text, Selection(3), backwards = true).valueOrFail())
    }

    @Test fun accentedCaseSensitiveAndInsensitive() {
        assertEquals(3, search.count(text).valueOrFail())
        val exact = TextSearch(SearchQuery("fůň", matchCase = true))
        assertEquals(2, exact.count(text).valueOrFail())
        assertEquals("x x FŮŇ", exact.replaceAll(text, "x").valueOrFail().text)
        assertEquals(0, search.count("fun").valueOrFail())
    }

    @Test fun wholeWordsIncludeDigitsUnderscoreAndCombiningMarks() {
        val whole = TextSearch(SearchQuery("fůň", wholeWord = true))
        val s = "fůňný 1fůň fůň_ _fůň fůň\u0301 (FŮŇ) 🚀fůň!"
        assertEquals(2, whole.count(s).valueOrFail())
        assertEquals("fůňný 1fůň fůň_ _fůň fůň\u0301 (X) 🚀X!", whole.replaceAll(s, "X").valueOrFail().text)
        assertEquals(0, whole.count("𐐀fůň").valueOrFail())
    }

    @Test fun overlappingPreviousIsRightmostButCountAndReplaceAreNonOverlapping() {
        val s = TextSearch(SearchQuery("aa"))
        assertEquals(Found(1, 3), s.findPrevious("aaa").valueOrFail())
        assertEquals(1, s.count("aaa").valueOrFail())
        assertEquals("Xa", s.replaceAll("aaa", "X").valueOrFail().text)
        assertEquals(1, TextSearch(SearchQuery("aaaab")).count("aaaaaaab").valueOrFail())
    }

    @Test fun normalModeTreatsBothFieldsLiterally() {
        val s = TextSearch(SearchQuery("\\n.*"))
        assertEquals(1, s.count("\n.*\\n.*").valueOrFail())
        assertEquals("$1\\r\\n", s.replaceAll("\\n.*", "$1\\r\\n").valueOrFail().text)
    }

    @Test fun extendedSupportsAllNumericEscapesAndSurrogatePairs() {
        val s = TextSearch(SearchQuery("\\b01000001\\o102\\d067\\x44\\u010D\\uD83D\\uDE80", SearchMode.EXTENDED))
        assertEquals(1, s.count("ABCDč🚀").valueOrFail())
        assertEquals("\r\n\t\\", s.replaceAll("ABCDč🚀", "\\r\\n\\t\\\\").valueOrFail().text)
        assertEquals(1, TextSearch(SearchQuery("\\0", SearchMode.EXTENDED)).count("a\u0000").valueOrFail())
    }

    @Test fun extendedDoesNotDoubleDecodeOrRewriteUnrelatedNewlines() {
        val s = TextSearch(SearchQuery("\\r\\n", SearchMode.EXTENDED))
        val before = "a\r\nb\nc\rd"
        assertEquals("a\\nb\nc\rd", s.replaceAll(before, "\\\\n").valueOrFail().text)
        assertEquals("a\nb\nc\rd", s.replaceAll(before, "\\n").valueOrFail().text)
        assertEquals(1, TextSearch(SearchQuery("\\q", SearchMode.EXTENDED)).count("\\q").valueOrFail())
    }

    @Test fun invalidEscapesAreReportedWithoutAnEditPlan() {
        for (q in listOf("\\u123", "\\b00010002", "\\xGG", "\\d256", "\\o777")) {
            val s = TextSearch(SearchQuery(q, SearchMode.EXTENDED))
            assertEquals(SearchProblem.INVALID_ESCAPE, s.count(text).problemOrFail())
        }
        val s = TextSearch(SearchQuery("a", SearchMode.EXTENDED))
        assertEquals(SearchProblem.INVALID_REPLACEMENT, s.replaceAll("a", "\\uD800").problemOrFail())
        assertEquals(SearchProblem.INVALID_REPLACEMENT, s.replaceAll("a", "\\0").problemOrFail())
    }

    @Test fun replaceSelectsFirstThenChangesOnlyThatSelection() {
        val first = search.replace(text, Selection(0), "dog").valueOrFail()
        assertEquals(text, first.text)
        assertEquals(0, first.replaced)
        assertEquals(Selection(0, 3), first.selection)
        val edit = search.replace(text, first.selection, "cůp🚀").valueOrFail()
        assertEquals("cůp🚀 fůň FŮŇ", edit.text)
        assertEquals(Selection(6, 9), edit.selection)
        assertEquals(1, edit.replaced)
        assertEquals(text, search.replace(text, Selection(1, 3), "").valueOrFail().text)
    }

    @Test fun reverseReplaceSelectsPreviousAndSupportsDeletion() {
        val edit = search.replace(text, Selection(11, 8), "", backwards = true).valueOrFail()
        assertEquals("fůň fůň ", edit.text)
        assertEquals(Found(4, 7), edit.next)
        assertEquals(1, edit.replaced)
    }

    @Test fun replaceAllUsesSelectionEdgeWhenWrapOffAndNeverRescansInsertedText() {
        val s = TextSearch(SearchQuery("a", wrap = false))
        assertEquals("a aa aa", s.replaceAll("a a a", "aa", Selection(3, 2)).valueOrFail().text)
        assertEquals("aa aa a", s.replaceAll("a a a", "aa", Selection(2, 3), true).valueOrFail().text)
        val edit = search.replaceAll(text, "fůňfůň", Selection(4)).valueOrFail()
        assertEquals(3, edit.replaced)
        assertEquals("fůňfůň fůňfůň fůňfůň", edit.text)
        assertEquals("  ", search.replaceAll(text, "").valueOrFail().text)
    }

    @Test fun emptyQueryStaleOffsetsAndSplitSurrogateAreRejected() {
        assertEquals(SearchProblem.EMPTY_QUERY, TextSearch(SearchQuery("")).count("").problemOrFail())
        for (range in listOf(Selection(-1), Selection(3), Selection(1), Selection(0, 2, true))) {
            assertEquals(SearchProblem.INVALID_SELECTION, search.findNext("🚀", range).problemOrFail())
        }
        assertEquals(0, TextSearch(SearchQuery("\uDE80")).count("🚀").valueOrFail())
        assertEquals(Found(1, 3), TextSearch(SearchQuery("🚀")).findNext("a🚀b").valueOrFail())
    }

    @Test fun outputLimitsGuardWholePlanIncludingUnchangedSuffixAndCrLf() {
        val s = TextSearch(SearchQuery("a"), SearchLimits(maxChars = 5, maxLines = 2))
        assertEquals("x\r\nb", s.replaceAll("ab", "x\r\n").valueOrFail().text)
        assertEquals(SearchProblem.OUTPUT_LIMIT, s.replaceAll("ab", "12345").problemOrFail())
        assertEquals(SearchProblem.OUTPUT_LIMIT, s.replaceAll("a", "\rX\n").problemOrFail())
        assertEquals(SearchProblem.OUTPUT_LIMIT, s.replace("a", Selection(0, 1), "123456").problemOrFail())
    }
}
