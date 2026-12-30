package com.dxproline.editor.search

import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class OpenDocumentSearchTest {
    private val docs = listOf(
        SearchDocument("tab-1", "🚀a\r\na\ra\na"),
        SearchDocument("tab-2", ""),
        SearchDocument("unsaved", "aA"),
    )
    private val search = TextSearch(SearchQuery("a"))

    @Test fun allTabsKeepTheirIdsAndCountsWithUnicodeLinePositions() {
        val page = search.findAll(docs).valueOrFail()
        assertEquals(6L, page.total)
        assertNull(page.nextSkip)
        assertEquals(listOf("tab-1", "tab-2", "unsaved"), page.documents.map { it.id })
        assertEquals(listOf(4, 0, 2), page.documents.map { it.count })
        assertEquals(listOf(
            SearchHit(2, 3, 1, 2), SearchHit(5, 6, 2, 1),
            SearchHit(7, 8, 3, 1), SearchHit(9, 10, 4, 1),
        ), page.documents.first().hits)
    }

    @Test fun pageCanCrossTabBoundaryWithoutLosingTotalCounts() {
        val first = search.findAll(docs, limit = 3).valueOrFail()
        assertEquals(3L, first.nextSkip)
        val second = search.findAll(docs, first.nextSkip!!, limit = 3).valueOrFail()
        assertNull(second.nextSkip)
        assertEquals(6L, second.total)
        assertEquals(listOf(1, 0, 2), second.documents.map { it.hits.size })
        assertEquals(4, second.documents[0].hits.single().line)
        assertEquals(0, search.findAll(docs, Long.MAX_VALUE).valueOrFail().documents.sumOf { it.hits.size })
    }

    @Test fun emptyWorkspaceAndInvalidPage() {
        assertEquals(0L, search.findAll(emptyList()).valueOrFail().total)
        assertEquals(SearchProblem.INVALID_PAGE, search.findAll(docs, -1).problemOrFail())
        assertEquals(SearchProblem.INVALID_PAGE, search.findAll(docs, limit = 0).problemOrFail())
        assertEquals(SearchProblem.INVALID_PAGE, search.findAll(docs, limit = 10_001).problemOrFail())
    }

    @Test fun regexEmptyMatchesAreCountedIndependentlyPerTab() {
        val s = TextSearch(SearchQuery("(?=)", SearchMode.REGEX))
        assertEquals(listOf(9, 1, 3), s.findAll(docs).valueOrFail().documents.map { it.count })
    }

    @Test fun ninetyThousandLinesIncludingLastUnterminatedLine() {
        val row = "Čap 🚀\r\n"
        val text = row.repeat(89_999) + row.dropLast(2)
        val s = TextSearch(SearchQuery("čap"))
        assertEquals(90_000, s.count(text).valueOrFail())
        val offset = row.length * 89_999
        assertEquals(Found(offset, offset + 3), s.findPrevious(text).valueOrFail())
        val hits = s.findAll(listOf(SearchDocument("large", text)), 89_999, 1).valueOrFail()
        assertEquals(90_000L, hits.total)
        assertEquals(SearchHit(offset, offset + 3, 90_000, 1), hits.documents.single().hits.single())
        val edit = s.replaceAll(text, "Happý day").valueOrFail()
        assertEquals(90_000, edit.replaced)
        assertEquals(text.replace("Čap", "Happý day"), edit.text)
        val regex = TextSearch(SearchQuery("^čap", SearchMode.REGEX), SearchLimits(regexTimeoutMs = 5000))
        assertEquals(90_000, regex.count(text).valueOrFail())
    }

    @Test fun millionsOfHitsHaveBoundedPageSizeAndExactCounts() {
        val source = "a".repeat(1_000_000)
        val page = search.findAll(listOf(SearchDocument("one", source)), limit = 5).valueOrFail()
        assertEquals(1_000_000L, page.total)
        assertEquals(5, page.documents.single().hits.size)
        assertEquals(5L, page.nextSkip)
    }
}
