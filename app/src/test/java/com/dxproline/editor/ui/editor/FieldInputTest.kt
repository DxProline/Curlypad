package com.dxproline.editor.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.editor.EditorController
import com.dxproline.editor.utils.Summary
import com.dxproline.editor.utils.utf8Length
import com.dxproline.editor.utils.wordSuggestions
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class FieldInputTest {
    private fun doc(text: String, caret: Int = 0, end: Int = caret, newline: String = "\r\n") =
        Document("t", "Text", text, defaultNewline = newline).apply { edit(value.copy(selection = TextRange(caret, end))) }

    /** What a keyboard without composition sends. */
    private fun Document.type(piece: String, overtype: Boolean = false) {
        val from = value.selection.min
        editFromField(TextFieldValue(value.text.replaceRange(from, value.selection.max, piece), TextRange(from + piece.length)), overtype)
    }
    private fun Document.select(at: Int, end: Int = at) = editFromField(value.copy(selection = TextRange(at, end)))

    @Test fun suggestionsMatchTheDesktop() {
        val text = "Also\r\n\r\nalso\r\n\r\nA"
        assertEquals(listOf("Also"), wordSuggestions(text, text.length))
        assertEquals(listOf("also"), wordSuggestions("Also also a", 11))
        // Sorted by character, each word once, neither the typed word nor numbers.
        assertEquals(listOf("Aa", "Ab", "Aha-1"), wordSuggestions("Ab Aa Ab Aha-1. A", 17))
        assertEquals(emptyList<String>(), wordSuggestions("Also Also", 9))
        assertEquals(emptyList<String>(), wordSuggestions("123 1", 5))
        assertEquals(emptyList<String>(), wordSuggestions("Also ", 5))
        // Only from the start of a word, accented letters are letters.
        assertEquals(emptyList<String>(), wordSuggestions("xAlso A", 7))
        assertEquals(listOf("Delíght"), wordSuggestions("Delíght Delí", 12))
        assertEquals(listOf("čašhier", "čořal"), wordSuggestions("čořal čašhier č", 15))
        // The caret inside a word continues its beginning.
        assertEquals(listOf("abcd"), wordSuggestions("abcd abX", 7))
        ((100..300).joinToString(" ") { "w$it" } + " w").let { assertEquals(100, wordSuggestions(it, it.length).size) }
    }

    @Test fun suggestionIsOneStepOfUndo() {
        val doc = doc("Delíght\r\nDel!", 12)
        doc.complete("Delíght", doc.value.selection.end - com.dxproline.editor.utils.wordBefore(doc.value.text, doc.value.selection.end).length)
        assertEquals("Delíght\r\nDelíght!", doc.value.text)
        assertEquals(TextRange(16), doc.value.selection)
        doc.undo()
        assertEquals("Delíght\r\nDel!", doc.value.text)
        // A list that no longer belongs to the typed text changes nothing.
        doc.complete("Xyz", doc.value.selection.end - com.dxproline.editor.utils.wordBefore(doc.value.text, doc.value.selection.end).length)
        assertEquals("Delíght\r\nDel!", doc.value.text)
    }

    @Test fun summaryMatchesTheDesktop() {
        with(Summary("Also\r\n\r\nalso\r\n\r\nA", 0, 0)) {
            assertEquals(listOf(9, 3, 5, 17, 0, 0, 0),
                listOf(characters, words, lines, length, selectedCharacters, selectedBytes, ranges))
        }
        with(Summary("Čap, 🚀 a-b\n", 0, 4)) {
            assertEquals(10, characters)
            assertEquals(4, words)
            assertEquals(2, lines)
            assertEquals("Čap, 🚀 a-b\n".toByteArray().size, length)
            assertEquals(4, selectedCharacters)
            assertEquals(5, selectedBytes)
            assertEquals(1, ranges)
        }
        assertEquals(0, utf8Length(""))
        assertEquals(0, Summary("", 0, 0).words)
    }

    @Test fun overtypeReplacesUpToTheEndOfTheLine() {
        val doc = doc("Also\r\nx")
        doc.type("B", overtype = true)
        assertEquals("Blso\r\nx", doc.value.text)
        "čap!".forEach { doc.type(it.toString(), overtype = true) }
        assertEquals("Bčap!\r\nx", doc.value.text)
        repeat(5) { doc.undo() }
        assertEquals("Also\r\nx", doc.value.text)
        assertFalse(doc.modified)
        repeat(5) { doc.redo() }
        assertEquals("Bčap!\r\nx", doc.value.text)
    }

    @Test fun overtypeKeepsSelectionPasteAndNewline() {
        val selection = doc("abcdef", 1, 3)
        selection.type("X", overtype = true)
        assertEquals("aXdef", selection.value.text)
        val paste = doc("abc")
        paste.type("12", overtype = true)
        assertEquals("12abc", paste.value.text)
        val enter = doc("abc", 1)
        enter.type("\n", overtype = true)
        assertEquals("a\r\nbc", enter.value.text)
        val emoji = doc("👨‍👩‍👧b")
        emoji.type("a", overtype = true)
        assertEquals("ab", emoji.value.text)
        emoji.type("🚀", overtype = true)
        assertEquals("a🚀", emoji.value.text)
        val back = doc("abc", 2)
        back.editFromField(TextFieldValue("ac", TextRange(1)), overtype = true)
        assertEquals("ac", back.value.text)
    }

    @Test fun overtypeWithBracketsAndComposition() {
        val pair = doc("abc")
        pair.type("(", overtype = true)
        assertEquals("()bc", pair.value.text)
        pair.type(")", overtype = true)
        assertEquals("()bc", pair.value.text)
        assertEquals(2, pair.value.selection.start)
        // A keyboard that composes a word sends it whole after every letter.
        val word = doc("12345\r\n")
        for (part in listOf("f", "fu", "fůň", "fů", "fůň")) {
            val rest = word.value.text.substring(word.value.selection.end)
            word.editFromField(TextFieldValue(AnnotatedString(part + rest), TextRange(part.length), TextRange(0, part.length)), overtype = true)
            assertTrue(word.value.composition == TextRange(0, part.length))
        }
        assertEquals("fůň5\r\n", word.value.text.replace("4", ""))
        // Committing the same word changes nothing more.
        val before = word.value.text
        word.editFromField(TextFieldValue(before, TextRange(3)), overtype = true)
        assertEquals(before, word.value.text)
    }

    @Test fun caretNeverStaysInsideAWindowsNewline() {
        val doc = doc("ab\r\ncd")
        doc.select(3)
        assertEquals(TextRange(2), doc.value.selection)
        doc.select(3)
        assertEquals("one step to the right crosses the newline", TextRange(4), doc.value.selection)
        doc.select(3)
        assertEquals("one step to the left as well", TextRange(2), doc.value.selection)
        doc.select(0)
        doc.select(0, 3)
        assertEquals(TextRange(0, 2), doc.value.selection)
        doc.select(0, 3)
        assertEquals("Shift+Right", TextRange(0, 4), doc.value.selection)
    }

    @Test fun pasteAndDeleteKeepNewlinesWhole() {
        val doc = doc("x\r\n", 3)
        doc.type("a\nb\r\nc\rd")
        assertEquals("x\r\na\r\nb\r\nc\r\nd", doc.value.text)
        val unix = doc("x\n", 2)
        unix.type("a\r\nb")
        assertEquals("x\na\nb", unix.value.text)
        // Ctrl+Backspace of a keyboard removes only LF and the word after it.
        val word = doc("ab\r\ncd", 6)
        word.editFromField(TextFieldValue("ab\r", TextRange(3)))
        assertEquals("ab", word.value.text)
        val forward = doc("ab\r\ncd", 0)
        forward.editFromField(TextFieldValue("\ncd", TextRange(0)))
        assertEquals("cd", forward.value.text)
        assertEquals("\r\n", doc("a\r\n\r\nb", 1).apply { editFromField(TextFieldValue("\r\n\r\nb", TextRange(0))) }.value.text.take(2))
    }

    @Test fun lateMessagesOfTheKeyboardKeepOurChanges() {
        val doc = doc("  a", 3)
        val sync = FieldSync(doc.value)
        fun send(next: TextFieldValue) { doc.editFromField(sync.rebase(next, doc.value)) }
        // Enter adds CR and the indentation. Before the field knows, the keyboard moves its composition and types on.
        send(TextFieldValue("  a\n", TextRange(4)))
        assertEquals("  a\r\n  ", doc.value.text)
        send(TextFieldValue("  a\n", TextRange(4)))
        assertEquals("  a\r\n  ", doc.value.text)
        send(TextFieldValue(AnnotatedString("  a\nb"), TextRange(5), TextRange(4, 5)))
        send(TextFieldValue(AnnotatedString("  a\nbc"), TextRange(6), TextRange(4, 6)))
        assertEquals("  a\r\n  bc", doc.value.text)
        send(TextFieldValue(AnnotatedString("  a\nb"), TextRange(5), TextRange(4, 5)))
        assertEquals("  a\r\n  b", doc.value.text)
        // With the next frame the field has caught up.
        sync.seen = doc.value
        send(TextFieldValue(doc.value.text + "x", TextRange(doc.value.text.length + 1)))
        assertEquals("  a\r\n  bx", doc.value.text)
    }

    @Test fun goToFollowsTheDesktop() {
        val text = "č1\r\n🚀x\r\n"
        fun line(n: Long) = EditorController.goToLine(text, n)
        assertEquals(listOf(0, 0, 4, 9, 9, 9), listOf(0L, 1L, 2L, 3L, 4L, Long.MAX_VALUE).map(::line))
        // Bytes: č 0-1, 1 2, CR 3, LF 4, rocket 5-8, x 9, CR 10, LF 11.
        val expected = listOf(0, 1, 1, 2, 4, 4, 6, 6, 6, 6, 7, 9, 9, 9)
        assertEquals(expected, (0L..13L).map { EditorController.goToOffset(text, it) })
        assertEquals(9, EditorController.goToOffset(text, Long.MAX_VALUE))
        assertEquals(0, EditorController.goToLine("", 5))
        assertEquals(0, EditorController.goToOffset("", 5))
        assertEquals(3, EditorController.goToLine("abc", 2))
    }

    @Test fun tooLargeTextIsRefused() {
        val doc = doc("a", 1)
        assertFalse(doc.editFromField(TextFieldValue("a" + "\n".repeat(MAX_LINES), TextRange(MAX_LINES + 1))))
        assertEquals("a", doc.value.text)
        assertTrue(doc.editFromField(TextFieldValue("ab", TextRange(2))))
    }

    @Test fun imeDiacriticsAndBackspaceUndoRedo() {
        for (overtype in listOf(false, true)) {
            val doc = doc("abc", 3, newline = "\n")
            doc.editFromField(TextFieldValue(AnnotatedString("abcč"), TextRange(4), TextRange(3, 4)), overtype)
            doc.editFromField(TextFieldValue(AnnotatedString("abcčí"), TextRange(5), TextRange(3, 5)), overtype)
            doc.editFromField(TextFieldValue("abcč", TextRange(4)), overtype)
            assertEquals("abcč", doc.value.text)
            for (expected in listOf("abcčí", "abcč", "abc")) { doc.undo(); assertEquals(expected, doc.value.text) }
            assertFalse(doc.canUndo)
            for (expected in listOf("abcč", "abcčí", "abcč")) { doc.redo(); assertEquals(expected, doc.value.text) }
        }
    }

    @Test fun aLetterWithEnterKeepsTheWindowsNewline() {
        val doc = Document("a", "Text", "  x\r\n")
        doc.editFromField(TextFieldValue("  xc\r\n", TextRange(4), TextRange(3, 4)))
        doc.editFromField(TextFieldValue("  x\u010d\n\r\n", TextRange(5)), typing = com.dxproline.editor.data.storage.Typing(autoIndent = true))
        assertEquals("  x\u010d\r\n  \r\n", doc.value.text)
        doc.undo()
        assertEquals("  x\u010d\r\n", doc.value.text)
    }

    @Test fun joinedEmojiAreDeletedWhole() {
        val flag = "\uD83C\uDFF3\uFE0F\u200D\uD83C\uDF08"
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66"
        val summary = Summary("$flag $family\n", 0, 0)
        assertEquals(2, summary.lines)
        assertEquals("$flag $family\n".toByteArray().size, summary.length)
        for (emoji in listOf(flag, family)) assertEquals("b", EditorController.delete(emoji + "b", 0, 0).text)
    }

    @Test fun lateEnterAfterAutoPairKeepsThePair() {
        val doc = doc("x\r\n  ", 5)
        val sync = FieldSync(doc.value)
        fun send(next: TextFieldValue) { doc.editFromField(sync.rebase(next, doc.value)) }
        send(TextFieldValue("x\r\n  {", TextRange(6)))
        assertEquals("x\r\n  {}", doc.value.text)
        // The keyboard does not know about the added brace yet.
        send(TextFieldValue("x\r\n  {\n", TextRange(7)))
        assertEquals(EditorController.enter("x\r\n  {}", 6, 6, "\r\n").text, doc.value.text)
    }
}
