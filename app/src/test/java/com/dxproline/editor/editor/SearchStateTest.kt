package com.dxproline.editor.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.search.SearchMode
import com.dxproline.editor.ui.editor.fitsEditor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class SearchStateTest {
    private val manager = DocumentManager()
    private val search = manager.search
    private val doc get() = manager.current
    private val selected get() = doc.value.run { text.substring(selection.min, selection.max) }
    private fun put(text: String, from: Int = 0, to: Int = from) = doc.edit(TextFieldValue(text, TextRange(from, to)))
    private fun run(block: suspend SearchState.() -> Unit) = runBlocking { block(search) }

    @Test fun findsForwardsBackwardsAndAroundTheEnds() {
        put("hůt Hůt hůt")
        search.needle = "hůt"
        run { find() }
        assertEquals(TextRange(0, 3), doc.value.selection)
        assertNull(search.status)
        run { find(); find() }
        assertEquals(TextRange(8, 11), doc.value.selection)
        run { find() }
        assertEquals(TextRange(0, 3), doc.value.selection)
        assertEquals("Find: Reached document end, first occurrence from the top found.", search.status!!.text)
        run { find(back = true) }
        assertEquals(TextRange(8, 11), doc.value.selection)
        assertEquals(SearchState.Tone.WRAPPED, search.status!!.tone)
        search.matchCase = true
        search.wrap = false
        run { find() }
        assertEquals("Find: Can't find the text \"hůt\" from caret to end-of-file", search.status!!.text)
        assertNotNull(search.status!!.hint)
        assertEquals(TextRange(8, 11), doc.value.selection)
        assertEquals(listOf("hůt"), search.history.toList())
    }

    @Test fun emptyMatchesAreAllVisited() {
        put("a\nb\nc")
        search.needle = "^"
        search.mode = SearchMode.REGEX
        val places = List(4) { run { find() }; doc.value.selection.end }
        assertEquals(listOf(0, 2, 4, 0), places)
    }

    @Test fun brokenExpressionOnlySaysSo() {
        put("abc", 1)
        search.needle = "("
        search.mode = SearchMode.REGEX
        run { find(); replaceAll(::fitsEditor); findAll(true); markAll(); count() }
        assertEquals("Count: Invalid Regular Expression", search.status!!.text)
        assertEquals("abc", doc.value.text)
        assertFalse(search.busy)
    }

    @Test fun replaceGoesStepByStepAndUndoReturnsIt() {
        put("cat cat cat")
        search.needle = "cat"
        search.replacement = "mačaw"
        run { replace(::fitsEditor) }
        assertEquals("cat cat cat", doc.value.text)
        assertEquals("cat", selected)
        run { replace(::fitsEditor) }
        assertEquals("mačaw cat cat", doc.value.text)
        assertEquals("cat", selected)
        assertEquals("Replace: 1 occurrence was replaced. The next occurrence found.", search.status!!.text)
        run { replace(::fitsEditor); replace(::fitsEditor) }
        assertEquals("mačaw mačaw mačaw", doc.value.text)
        assertEquals("Replace: 1 occurrence was replaced. No more occurrences were found.", search.status!!.text)
        doc.undo()
        assertEquals("mačaw mačaw cat", doc.value.text)
    }

    @Test fun replaceAllIsOneStepAndKeepsTheCaretAtItsText() {
        put("a.a.a|a", 6)
        search.needle = "a"
        search.replacement = "xyz"
        run { replaceAll(::fitsEditor) }
        assertEquals("xyz.xyz.xyz|xyz", doc.value.text)
        assertEquals(TextRange(12), doc.value.selection)
        assertEquals("Replace All: 4 occurrences were replaced in entire file", search.status!!.text)
        doc.undo()
        assertEquals("a.a.a|a", doc.value.text)
        // Only the selected part, which stays selected.
        doc.edit(doc.value.copy(selection = TextRange(2, 5)))
        search.inSelection = true
        run { replaceAll(::fitsEditor) }
        assertEquals("a.xyz.xyz|a", doc.value.text)
        assertEquals("xyz.xyz", selected)
        assertEquals("Replace All: 2 occurrences were replaced in selected text", search.status!!.text)
        search.inSelection = false
        search.wrap = false
        doc.edit(doc.value.copy(selection = TextRange(9)))
        run { replaceAll(::fitsEditor) }
        assertEquals("a.xyz.xyz|xyz", doc.value.text)
        run { replaceAll { false } }
        assertEquals("a.xyz.xyz|xyz", doc.value.text)
    }

    @Test fun groupsAndLineEndsInAReplacement() {
        put("Blačk Jim\r\nWalťér Pete")
        search.mode = SearchMode.REGEX
        search.needle = "^(\\S+) (\\S+)$"
        search.replacement = "$2 $1"
        run { replaceAll(::fitsEditor) }
        assertEquals("Jim Blačk\r\nPete Walťér", doc.value.text)
        search.mode = SearchMode.EXTENDED
        search.needle = "\\r\\n"
        search.replacement = "\\t"
        run { replaceAll(::fitsEditor) }
        assertEquals("Jim Blačk\tPete Walťér", doc.value.text)
    }

    @Test fun worksInAllOpenDocuments() {
        put("one two\ntwo two")
        val first = doc
        manager.create()
        put("nothing")
        manager.create()
        put("two")
        search.needle = "two"
        run { findAll(everywhere = true) }
        val report = search.reports.first()
        assertEquals(4L, report.total)
        assertEquals(3, report.searched)
        assertEquals(listOf(3, 1), report.files.map { it.count })
        val lines = report.files[0].lines
        assertEquals(listOf(1, 2), lines.map { it.number })
        assertEquals(listOf(4..6), lines[0].parts)
        assertEquals(listOf(0..2, 4..6), lines[1].parts)
        // The place is found also after the text before it has changed.
        first.edit(TextFieldValue("zero\n" + first.value.text))
        assertTrue(search.visit(report, report.files[0], lines[1].first))
        assertSame(first, doc)
        assertEquals(TextRange(13, 16), doc.value.selection)
        search.step(back = false) { report, file, index -> search.visit(report, file, index) }
        assertEquals(TextRange(17, 20), doc.value.selection)
        search.step(back = false) { report, file, index -> search.visit(report, file, index) }
        assertEquals("two", doc.value.text)
        search.step(back = false) { report, file, index -> search.visit(report, file, index) }
        assertEquals(TextRange(9, 12), doc.value.selection)

        search.replacement = "2"
        run { replaceInAll(::fitsEditor) }
        assertEquals(listOf("zero\none 2\n2 2", "nothing", "2"), manager.tabs.map { it.value.text })
        assertEquals("Replace in Opened Files: 4 occurrences were replaced.", search.status!!.text)
        manager.close(first)
        assertFalse(search.visit(report, report.files[0], 0))
    }

    @Test fun marksMoveWithTheTextAndJoin() {
        put("aa bb aa")
        search.needle = "aa"
        run { markAll() }
        fun places() = search.marks[doc.id to 0]!!.follow(doc.value.text).let { m -> m.starts.zip(m.ends).filter { it.first < it.second } }
        assertEquals(listOf(0 to 2, 6 to 8), places())
        put("x aa bb aa")
        assertEquals(listOf(2 to 4, 8 to 10), places())
        put("x aa b")
        assertEquals(listOf(2 to 4), places())
        search.needle = "b"
        run { markAll() }
        assertEquals(listOf(2 to 4, 5 to 6), places())
        assertEquals("aa\r\nb", search.marked(0))
        search.purge = true
        run { markAll() }
        assertEquals(listOf(5 to 6), places())
        search.clear(0)
        assertNull(search.marks[doc.id to 0])
    }

    @Test fun stylesOfTokens() {
        put("cat Cat category cat", 1)
        run { style(2, all = true) }
        val marks = search.marks[doc.id to 2]!!
        assertEquals(listOf(0, 4, 17), marks.starts.toList())
        search.jumpToMark(2, back = false)
        assertEquals("Cat", selected)
        search.jumpToMark(2, back = false)
        search.jumpToMark(2, back = false)
        assertEquals(TextRange(0, 3), doc.value.selection)
        search.jumpToMark(2, back = true)
        assertEquals(17, doc.value.selection.min)
        run { style(3, all = false) }
        assertEquals(1, search.marks[doc.id to 3]!!.size)
        assertEquals(4, search.marked(null).lines().size)
        search.clear(null)
        assertTrue(search.marks.isEmpty())
    }

    @Test fun windowTakesOverTheSelectionOrTheWord() {
        put("alfa beta\ngama", 7)
        search.open(SearchState.Page.FIND)
        assertEquals("beta", search.needle)
        doc.edit(doc.value.copy(selection = TextRange(0, 7)))
        search.open(SearchState.Page.REPLACE)
        assertEquals("alfa be", search.needle)
        doc.edit(doc.value.copy(selection = TextRange(0, 14)))
        search.open(SearchState.Page.FIND)
        assertEquals("alfa be", search.needle)
        put("x".repeat(2000), 0, 2000)
        search.open(SearchState.Page.FIND)
        assertTrue(search.inSelection)
        assertEquals("alfa be", search.needle)
    }

    @Test fun selectAndFindLeavesTheWordUnderTheCaret() {
        put("beta x beta y beta", 2)
        run { selectAndFind(back = false) }
        assertEquals(TextRange(7, 11), doc.value.selection)
        run { selectAndFind(back = false) }
        assertEquals(TextRange(14, 18), doc.value.selection)
        search.needle = "other"
        run { findVolatile(back = true) }
        assertEquals(TextRange(7, 11), doc.value.selection)
        assertEquals("other", search.needle)
    }

    @Test fun incrementalSearchStartsAtTheSamePlace() {
        put("ab abc abcd", 1)
        search.open(SearchState.Page.INCREMENTAL)
        for (typed in listOf("a", "ab", "abc", "abcd")) {
            search.needle = typed
            run { findWhileTyping() }
        }
        assertEquals(TextRange(7, 11), doc.value.selection)
        search.needle = "abc"
        run { findWhileTyping() }
        assertEquals(TextRange(3, 6), doc.value.selection)
        run { findIncremental(back = false) }
        assertEquals(TextRange(7, 10), doc.value.selection)
    }

    /** Random edits: a place keeps its text as long as nobody touches it. */
    @Test fun marksFollowRandomEdits() {
        val random = java.util.Random(5)
        repeat(300) {
            var text = "a<1>b<2>c<3>d".repeat(3)
            val starts = Regex("<\\d>").findAll(text).map { it.range.first }.toList().toIntArray()
            val marks = Marks(text, starts, IntArray(starts.size) { starts[it] + 3 })
            repeat(6) {
                val at = Regex("[abcd]").findAll(text).toList().let { it[random.nextInt(it.size)].range.first }
                text = if (random.nextBoolean() && text.count { it in "abcd" } > 2) text.removeRange(at, at + 1) else text.substring(0, at) + "xx" + text.substring(at)
                marks.follow(text)
            }
            for (i in starts.indices) assertTrue(text, Regex("<\\d>").matches(text.substring(marks.starts[i], marks.ends[i])))
        }
    }
}
