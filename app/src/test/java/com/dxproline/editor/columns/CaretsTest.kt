package com.dxproline.editor.columns

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.storage.Typing
import com.dxproline.editor.ui.editor.*
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class CaretsTest {
    private fun doc(text: String, targets: Targets? = null) = Document("a", "Text", text).also { it.select(targets, 4) }
    private val typing = Typing(autoPair = true)

    /** As the keyboard does it: [piece] in place of the main selection, or so many letters removed before it. */
    private fun Document.key(piece: String, back: Int = 0) {
        val s = value.selection
        val from = if (s.collapsed) s.min - back else s.min
        assertTrue(editFromField(TextFieldValue(value.text.replaceRange(from, s.max, piece), TextRange(from + piece.length)), typing = typing))
    }

    @Test fun columnStaysAColumnWhileTyping() {
        val doc = doc("alpha\r\nb\r\n\r\ngamma", Rectangle(0, 3, 3, 3))
        doc.key("x")
        doc.key("(")
        assertEquals("alpx(ha\r\nb  x(\r\n   x(\r\ngamx(ma", doc.value.text)
        assertEquals(Rectangle(0, 5, 3, 5), doc.targets)
        doc.key("", back = 1)
        assertEquals("alpxha\r\nb  x\r\n   x\r\ngamxma", doc.value.text)
        // A keyboard that finishes the word replaces what it typed at all rows.
        doc.key("žesť", back = 1)
        assertEquals("alpžesťha\r\nb  žesť\r\n   žesť\r\ngamžesťma", doc.value.text)
        repeat(4) { doc.undo() }
        assertEquals("alpha\r\nb\r\n\r\ngamma", doc.value.text)
        assertEquals(Rectangle(0, 3, 3, 3), doc.targets)
        doc.redo()
        assertEquals(Rectangle(0, 4, 3, 4), doc.targets)
        doc.edit(doc.value.copy(selection = TextRange(0)))
        assertNull(doc.targets)
    }

    @Test fun selectedColumnIsReplacedCopiedAndPasted() {
        val doc = doc("abcd\nabcd\nab", Rectangle(0, 1, 2, 3))
        assertEquals("bc\nbc\nb ", doc.multiCopy(4))
        assertEquals(TextRange(11, 12), doc.value.selection)
        doc.key("Z")
        assertEquals("aZd\naZd\naZ", doc.value.text)
        assertTrue(doc.multiPaste("1\n2\n3\n", 4))
        assertEquals("aZ1d\naZ2d\naZ3", doc.value.text)
        doc.undo()
        assertTrue(doc.multiPaste("1\n2", 4))
        assertEquals("another number of lines goes everywhere", "aZ1\n2d\naZ1\n2d\naZ1\n2", doc.value.text)
        val plain = doc("one\ntwo")
        plain.edit(plain.value.copy(selection = TextRange(1)))
        assertTrue(plain.pasteColumn("11\n22\n33", 4))
        assertEquals("o11ne\nt22wo\n 33", plain.value.text)
        assertNull(plain.targets)
    }

    @Test fun aTooLargeColumnIsNotCopied() {
        val doc = doc("x".repeat(200) + "\n".repeat(89_999), Rectangle(0, 200, 89_998, 0))
        assertNull(doc.multiCopy(4))
        assertEquals("x\nx", doc("x\nx", Rectangle(0, 0, 1, 1)).multiCopy(4))
    }

    @Test fun charactersOfSeveralPartsStayWhole() {
        val text = "cafe cafe\u0301 cafe"
        val doc = doc(text)
        doc.select(Multiple(WordPicker(text, matchCase = true, wholeWord = false).all(Cursor(0, 4))!!), 4)
        doc.key("x")
        assertEquals("x cafe\u0301 x", doc.value.text)
        assertEquals(listOf(Cursor(5, 10)), WordPicker(text, matchCase = true, wholeWord = false).all(Cursor(7)))
        val family = "a\uD83D\uDC68\u200D\uD83D\uDC69b \uD83D\uDC69"
        assertEquals(listOf(Cursor(8, 10)), WordPicker(family, matchCase = true, wholeWord = false).all(Cursor(8, 10)))
        for (i in 0..family.length) for (j in 0..family.length) {
            val split = doc(family, Multiple(listOf(Cursor(i), Cursor(j))))
            split.key("x")
            assertTrue("$i $j ${split.value.text}", split.value.text.replace("x", "") == family)
        }
        // The quick look back finds the same places as a walk from the start.
        for (sample in listOf(text, family, "\r\n\n\r\u0301e\u0301\u0302", "\uD83C\uDDE8\uD83C\uDDFF\uD83C\uDDE8\uD83C\uDDFFa", "x\uD83D\uDC4D\uD83C\uDFFD\u200Da\u200D")) {
            val starts = generateSequence(0) { if (it < sample.length) sample.nextCell(it) else null }.toSet()
            for (i in 0..sample.length) assertEquals("$i in $sample", i !in starts, sample.insideCell(i))
        }
    }

    @Test fun severalCaretsTypeEnterAndDelete() {
        val doc = doc("a,b,c", Multiple(listOf(Cursor(4), Cursor(2))))
        doc.key("\n")
        assertEquals("a,\nb,\nc", doc.value.text)
        doc.key("", back = 1)
        assertEquals("a,b,c", doc.value.text)
        assertEquals(TextRange(4), doc.value.selection)
        doc.multiDelete(true, 4)
        assertEquals("a,,", doc.value.text)
        doc.undo()
        // At the very start the main caret has nothing to remove, the other one has.
        doc.select(Multiple(listOf(Cursor(0), Cursor(3))), 4)
        doc.multiDelete(false, 4)
        assertEquals("a,,c", doc.value.text)
        // A mere message of the keyboard keeps all carets.
        doc.select(Multiple(listOf(Cursor(1), Cursor(3))), 4)
        doc.editFromField(doc.value.copy(composition = TextRange(0, 1)))
        assertNotNull(doc.targets)
    }

    @Test fun theKeyboardCorrectsWholeWords() {
        // The caret stands inside the word at both places, and once in another one.
        val doc = doc("cap cap cat", Multiple(listOf(Cursor(1), Cursor(5), Cursor(9))))
        assertEquals(TextRange(1), doc.value.selection.let { TextRange(it.start) })
        assertTrue(doc.editFromField(TextFieldValue("\u010dat cap cat", TextRange(3)), typing = typing))
        assertEquals("\u010dat \u010dat \u010datat", doc.value.text)
        doc.undo()
        assertEquals("cap cap cat", doc.value.text)
    }

    @Test fun caretsMoveTogether() {
        val engine = ColumnEditor("ab\r\n🚀c\r\n")
        fun move(how: Move, extend: Boolean, vararg at: Cursor) = engine.move(at.toList(), how, extend).cursors
        assertEquals(listOf(Cursor(4), Cursor(0)), move(Move.LEFT, false, Cursor(6), Cursor(1)))
        assertEquals("CR LF is one step", listOf(Cursor(4), Cursor(6)), move(Move.RIGHT, false, Cursor(2), Cursor(4)))
        assertEquals(listOf(Cursor(6)), move(Move.DOWN, false, Cursor(1)))
        assertEquals("those that meet become one", listOf(Cursor(4)), move(Move.HOME, false, Cursor(6), Cursor(7)))
        assertEquals(listOf(Cursor(1, 2), Cursor(6, 7)), move(Move.END, true, Cursor(1), Cursor(6)))
        assertEquals(listOf(Cursor(1)), move(Move.LEFT, false, Cursor(1, 2)))
    }

    @Test fun wordsArePickedAsOnTheDesktop() {
        val text = "Cat cat concat cat"
        fun all(case: Boolean, whole: Boolean) = WordPicker(text, case, whole).all(Cursor(5))!!.map { it.start }.sorted()
        assertEquals(listOf(0, 4, 11, 15), all(case = false, whole = false))
        assertEquals(listOf(4, 11, 15), all(case = true, whole = false))
        assertEquals(listOf(0, 4, 15), all(case = false, whole = true))
        assertEquals(listOf(4, 15), all(case = true, whole = true))
        val picker = WordPicker(text, matchCase = false, wholeWord = true)
        var now = picker.next(listOf(Cursor(16)))!!
        assertEquals("first only the word itself", listOf(Cursor(15, 18)), now)
        now = picker.next(now)!!
        assertEquals("then from the start", listOf(Cursor(0, 3), Cursor(15, 18)), now)
        assertEquals(Cursor(4, 7), picker.next(now)!!.first())
        assertNull(WordPicker("a  b", matchCase = false, wholeWord = false).next(listOf(Cursor(2))))
        assertNull(WordPicker("abc", matchCase = false, wholeWord = false).next(listOf(Cursor(0, 3))))
    }

    @Test fun columnEditorNumbersLikeTheDesktop() {
        val form = ColumnForm()
        assertFalse(form.ready)
        form.numbers = true
        form.initial = "9"
        val doc = doc("a\nbcd\n")
        doc.edit(doc.value.copy(selection = TextRange(1)))
        assertTrue(doc.insertColumn(4, form.piece()))
        assertEquals("a9 \nb10cd\n 11", doc.value.text)
        doc.undo()
        form.leading = ColumnNumbers.Leading.ZEROS
        form.repeat = "2"
        doc.insertColumn(4, form.piece())
        assertEquals("a09\nb09cd\n 10", doc.value.text)
        form.repeat = "1"
        form.initial = "14"
        form.change(ColumnForm.Base.HEX, capital = true)
        assertEquals("E", form.initial)
        form.leading = ColumnNumbers.Leading.SPACES
        assertEquals(listOf(" E", " F", "10"), (0..2).map { i -> form.piece()(i, 3) })
        form.initial = "G"
        assertFalse(form.ready)
    }

    @Test fun manyCaretsAndControlCharacters() {
        val doc = doc("x\u0000y\n".repeat(20_000), Rectangle(0, 1, 19_999, 1))
        val started = System.nanoTime()
        doc.key("q")
        println("20000 carets: ${(System.nanoTime() - started) / 1_000_000} ms")
        assertEquals("xq\u0000y\n".repeat(20_000), doc.value.text)
        val lone = doc("\uD83D\na", Rectangle(0, 0, 1, 0))
        lone.key("b")
        assertEquals("b\uD83D\nba", lone.value.text)
    }
}
