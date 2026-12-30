package com.dxproline.editor.search

import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class RegexSearchTest {
    private fun regex(pattern: String, wrap: Boolean = true) =
        TextSearch(SearchQuery(pattern, SearchMode.REGEX, wrap = wrap))

    @Test fun multilineCaseAndDotOptions() {
        val text = "Čap\r\nčap\nČAP"
        assertEquals(3, regex("^čap$").count(text).valueOrFail())
        val exact = TextSearch(SearchQuery("^čap$", SearchMode.REGEX, matchCase = true))
        assertEquals(1, exact.count(text).valueOrFail())
        assertEquals(0, regex("p..č").count(text).valueOrFail())
        val dot = TextSearch(SearchQuery("p..č", SearchMode.REGEX, dotMatchesNewline = true))
        assertEquals(1, dot.count(text).valueOrFail())
        assertEquals("Čap|čap|ČAP", regex("\\R").replaceAll(text, "|").valueOrFail().text)
    }

    @Test fun numericNamedAndOptionalCapturesAreCopiedFromOriginalText() {
        val s = regex("(?<word>\\p{L}+)-(\\d+)(!)?")
        val edit = s.replaceAll("Čap-42! ž-1", $$"$2:\\1:${word}:$3").valueOrFail()
        assertEquals("42:Čap:Čap:! 1:ž:ž:", edit.text)
        assertEquals("ab/ab/$/\\\r\n", regex("ab").replaceAll("ab", "$&/$0/$$/\\\\\\r\\n").valueOrFail().text)
    }

    @Test fun lettersChangeTheirCaseAndSignsStandForThemselves() {
        fun change(replacement: String) = regex("(?<one>\\p{L}+) (\\p{L}+)").replaceAll("čAP croße", replacement).valueOrFail().text
        assertEquals("ČAP-croße", change($$"\\U$1\\E-$2"))
        assertEquals("čap CROSSE", change($$"\\L$1 \\U$2"))
        assertEquals("ČAP čAP x", change($$"\\u$1 \\l$1 x"))
        assertEquals("Čap Croße", change($$"\\L\\u$1 \\u$2"))
        assertEquals("Čap", change($$"\\u\\L${one}"))
        assertEquals("čAP:čAP croße", change("$+{one}:$&"))
        assertEquals("(A).-/\ud83d\ude00[]", change("\\(\\x41\\)\\.\\-\\/\\x{1F600}\\[\\]"))
        assertEquals("XY\tz", change("\\Ux\\E\\uy\\tz"))
        for (wrong in listOf("\\x4", "\\x{", "\\xZZ", "\\x{110000}", "$+", "$+{", "$+{}", "\\d")) {
            assertEquals(wrong, SearchProblem.INVALID_REPLACEMENT, regex("(a)").replaceAll("a", wrong).problemOrFail())
        }
    }

    @Test fun replaceRetainsLookaroundContextAndChecksTheExactSelection() {
        val s = regex("(?<=x)(\\d+)(?=;)")
        val edit = s.replace("x123;x4;", Selection(1, 4), "[$1]").valueOrFail()
        assertEquals("x[123];x4;", edit.text)
        assertEquals(Found(8, 9), edit.next)
        assertEquals(0, s.replace("z123;", Selection(1, 4), "[$1]").valueOrFail().replaced)
        assertNull(regex("^b", false).findNext("ab", Selection(1)).valueOrFail())
    }

    @Test fun invalidPatternAndBadGroupsNeverReturnPartialOutput() {
        assertEquals(SearchProblem.INVALID_EXPRESSION, regex("[").findNext("x").problemOrFail())
        assertEquals(SearchProblem.INVALID_EXPRESSION, regex("(").replaceAll("abc", "").problemOrFail())
        for (replacement in listOf("$2", $$"${gone}", $$"${", "\\", "\\q", "$")) {
            assertEquals(SearchProblem.INVALID_REPLACEMENT, regex("(a)").replaceAll("aba", replacement).problemOrFail())
        }
        assertEquals(SearchProblem.TOO_COMPLEX, regex("a".repeat(4097)).count("a").problemOrFail())
    }

    @Test fun zeroWidthNavigationSkipsSurrogateAndCrLfInteriorsInBothDirections() {
        val s = regex("(?=)")
        val text = "🚀\r\nx"
        val offsets = listOf(0, 2, 4, 5)
        assertEquals(offsets.size, s.count(text).valueOrFail())
        var cursor = Selection(0)
        for (at in offsets) {
            val hit = s.findNext(text, cursor).valueOrFail()!!
            assertEquals(Found(at, at), hit)
            cursor = hit.selection
        }
        assertEquals(Found(0, 0, true), s.findNext(text, cursor).valueOrFail())
        cursor = Selection(text.length)
        for (at in offsets.reversed()) {
            val hit = s.findPrevious(text, cursor).valueOrFail()!!
            assertEquals(Found(at, at), hit)
            cursor = hit.selection
        }
        assertEquals(Found(5, 5, true), s.findPrevious(text, cursor).valueOrFail())
        assertEquals("|🚀|\r\n|x|", s.replaceAll(text, "|").valueOrFail().text)
    }

    @Test fun singleEmptyHitCannotLoopAndIsNotReplacedByAnOrdinaryCaret() {
        val s = regex("(?=)")
        val first = s.replace("", Selection(0), "x").valueOrFail()
        assertEquals(0, first.replaced)
        assertEquals(Selection(0, emptyMatch = true), first.selection)
        assertNull(s.findNext("", first.selection).valueOrFail())
        assertNull(s.findPrevious("", first.selection).valueOrFail())
        assertEquals("x", s.replace("", first.selection, "x").valueOrFail().text)
        assertEquals(1, s.replaceAll("", "x").valueOrFail().replaced)
    }

    @Test fun noWrapEmptyMatchAtTheEndStops() {
        val s = regex("(?=x)", false)
        val match = s.findNext("xx").valueOrFail()!!
        val edit = s.replace("xx", match.selection, "✓").valueOrFail()
        assertEquals("✓xx", edit.text)
        assertEquals(Found(2, 2), edit.next)
        assertNull(s.findNext(edit.text, edit.selection).valueOrFail())
        assertEquals("✓x✓x", s.replaceAll("xx", "✓").valueOrFail().text)
    }

    @Test fun previousMatchesAndWholeWordUseDocumentContext() {
        val s = TextSearch(SearchQuery("ž+", SearchMode.REGEX, wholeWord = true))
        assertEquals(Found(5, 7), s.findPrevious("až Ž žž").valueOrFail())
        assertEquals(1, s.count("xŽ ž yž").valueOrFail())
        assertEquals(Found(3, 4), s.findPrevious("až Ž žž", Selection(5, 7)).valueOrFail())
    }

    @Test(timeout = 6000) fun pathologicalRegexTimesOutAndNextRequestStillWorks() {
        val s = TextSearch(SearchQuery("(a+)+$", SearchMode.REGEX), SearchLimits(regexTimeoutMs = 30))
        val text = "a".repeat(60_000) + "!"
        val error = s.replaceAll(text, "lost").problemOrFail()
        assertTrue(error == SearchProblem.TIMEOUT || error == SearchProblem.TOO_COMPLEX)
        assertEquals(1, regex("OK").count("ok").valueOrFail())
        assertEquals(60_000, TextSearch(SearchQuery("a")).count(text).valueOrFail())
    }

    @Test fun previousTakesWholeWordsAndOverlappingMatches() {
        fun previous(pattern: String, text: String, at: Int = text.length, whole: Boolean = false) =
            TextSearch(SearchQuery(pattern, SearchMode.REGEX, wholeWord = whole, wrap = false))
                .findPrevious(text, Selection(at)).valueOrFail()?.let { text.substring(it.start, it.end) + "@" + it.start }
        assertEquals("světe@5", previous("\\p{L}+", "ahoj světe"))
        assertEquals("world@6", previous("\\w+", "hello world"))
        assertEquals("123@4", previous("\\d+", "abc 123 x"))
        assertEquals("two three@4", previous(".+", "one\ntwo three\n"))
        assertEquals("\"bye\"@11", previous("\".*?\"", "say \"hi\" a \"bye\"."))
        assertEquals("aba@2", previous("aba", "ababa"))
        assertEquals("aba@2", previous("aba", "ababa."))
        assertEquals("aba@0", previous("aba", "ababa", 4))
        assertEquals("aba@0", previous("^aba", "ababa"))
        assertEquals("aba@3", previous("(?<=b)aba", "bababa"))
        assertEquals("b@1", previous("abcde|b", "abcde", 3))
        assertEquals("a a@5", previous("a a", "xa a a a", whole = true))
        assertEquals("🐟🐟@2", previous("🐟🐟", "🐟🐟🐟"))
        assertNull(previous("x", "ababa"))
        // Counting and replacing still take one after another.
        assertEquals(1, regex("aba").count("ababa").valueOrFail())
        assertEquals("-ba", regex("aba").replaceAll("ababa", "-").valueOrFail().text)
    }

    @Test fun previousStaysFastInLongLines() {
        val text = "a".repeat(1_000_000) + "\n" + "ab ".repeat(100_000) + "\n"
        val started = System.nanoTime()
        assertEquals(1_000_001, regex(".+").findPrevious(text).valueOrFail()!!.start)
        assertEquals(0, regex("a{9,}").findPrevious(text).valueOrFail()!!.start)
        assertEquals("ab".length, regex("\\w+").findPrevious(text).valueOrFail()!!.let { it.end - it.start })
        assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000)
    }
}
