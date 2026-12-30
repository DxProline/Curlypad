package com.dxproline.editor.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.ui.editor.editFromField
import com.dxproline.editor.ui.editor.editFromStrip
import org.junit.Assert.assertEquals
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class EditorControllerTest {
    private fun assertResult(expected: EditResult, actual: EditResult) = assertEquals(expected, actual)

    @Test fun deletingHalfOfWindowsNewlineRemovesAllOfItInOneStep() {
        val back = Document("test", "Text", "a\r\nb")
        back.edit(back.value.copy(selection = TextRange(3)))
        back.editFromField(TextFieldValue("a\rb", TextRange(2)))
        assertEquals("ab", back.value.text)
        assertEquals(TextRange(1), back.value.selection)
        back.undo()
        assertEquals("a\r\nb", back.value.text)
        val forward = Document("test", "Text", "a\r\nb")
        forward.edit(forward.value.copy(selection = TextRange(1)))
        forward.editFromField(TextFieldValue("a\nb", TextRange(1)))
        assertEquals("ab", forward.value.text)
        val letter = Document("test", "Text", "a\r\nb")
        letter.edit(letter.value.copy(selection = TextRange(4)))
        letter.editFromField(TextFieldValue("a\r\n", TextRange(3)))
        assertEquals("a\r\n", letter.value.text)
    }

    @Test fun duplicatingTheOnlyLineUsesTheDefaultNewline() {
        assertEquals("ab\r\nab", EditorController.duplicate("ab", 1, 1, "\r\n").text)
        assertEquals("a\nb\nb", EditorController.duplicate("a\nb", 3, 3, "\r\n").text)
    }

    @Test fun enterUsesTheDefaultNewlineOnlyWithoutAnExistingOne() {
        assertEquals("a\r\n", EditorController.enter("a", 1, 1, "\r\n").text)
        assertEquals("a\n\nb", EditorController.enter("a\nb", 1, 1, "\r\n").text)
    }

    @Test fun arrowsSkipWholeWindowsNewline() {
        val text = "a\r\nb"
        assertEquals(3, EditorController.symbol(text, 1, 1, "\u2192").end)
        assertEquals(1, EditorController.symbol(text, 3, 3, "\u2190").end)
    }

    @Test fun historyKeepsNewestLargeEditsAndInvalidatesRedo() {
        val doc = Document("large", "Text", "a".repeat(6000000))
        for (c in "123") doc.edit(TextFieldValue(c.toString().repeat(6000000)))
        repeat(3) { doc.undo() }
        assertEquals('1', doc.value.text.last())
        assertEquals(false, doc.canUndo)
        doc.redo()
        assertEquals('2', doc.value.text.last())
        doc.edit(TextFieldValue("changed"))
        assertEquals(false, doc.canRedo)
    }

    @Test fun syntaxDoesNotChangeSourceOrOffsets() {
        val input = androidx.compose.ui.text.AnnotatedString("def f():\n    return 42 # test")
        val index = com.dxproline.editor.ui.editor.LineIndex(input.text)
        val tokens = com.dxproline.editor.ui.editor.Highlighter(com.dxproline.editor.syntax.Languages["python"].lexer!!, index).upTo(2).tokens(0..1)!!
        val result = com.dxproline.editor.ui.editor.DisplayRows(index).slice(0..1).transform(tokens).filter(input)
        assertEquals(input.text, result.text.text)
        // def, f, ():, return, 42 and the comment.
        assertEquals(6, result.text.spanStyles.size)
        assertEquals(8, result.offsetMapping.originalToTransformed(8))
    }

    @Test fun fieldPairThenEnterAreTwoUndoSteps() {
        val doc = Document("test", "Kotlin")
        val pair = TextFieldValue("{}", TextRange(1))
        val block = TextFieldValue("{\n    \n}", TextRange(6))
        doc.editFromField(TextFieldValue("{", TextRange(1)))
        assertEquals(pair, doc.value)
        doc.editFromField(TextFieldValue("{\n}", TextRange(2)))
        assertEquals(block, doc.value)
        doc.undo()
        assertEquals(pair, doc.value)
        doc.undo()
        assertEquals(TextFieldValue(""), doc.value)
        doc.redo()
        assertEquals(pair, doc.value)
        doc.redo()
        assertEquals(block, doc.value)
    }

    @Test fun fieldQuoteWrapsBackwardUtf16Selection() {
        val doc = Document("test", "Text", "a🚀č")
        doc.edit(doc.value.copy(selection = TextRange(4, 1)))
        doc.editFromField(TextFieldValue("a\"", TextRange(2)))
        assertEquals(TextFieldValue("a\"🚀č\"", TextRange(5, 2)), doc.value)
    }

    @Test fun stripAndFieldSkipExistingClosers() {
        val doc = Document("test", "Text")
        doc.editFromStrip("[")
        assertEquals(TextFieldValue("[]", TextRange(1)), doc.value)
        doc.editFromField(TextFieldValue("[]]", TextRange(2)))
        assertEquals(TextFieldValue("[]", TextRange(2)), doc.value)
        doc.editFromStrip("'")
        doc.editFromStrip("'")
        assertEquals(TextFieldValue("[]''", TextRange(4)), doc.value)
    }

    @Test fun fieldLeavesPastedPairsAndUnmatchedOpenersAlone() {
        val doc = Document("test", "Text")
        val paste = TextFieldValue("č(x)[{", TextRange(6))
        doc.editFromField(paste)
        assertEquals(paste, doc.value)
    }

    @Test fun fieldDoesNotPairComposingQuoteOrImeCorrection() {
        val doc = Document("test", "Text", "c")
        doc.edit(doc.value.copy(selection = TextRange(1)))
        val composing = TextFieldValue("c'", TextRange(2), TextRange(0, 2))
        doc.editFromField(composing)
        assertEquals(composing, doc.value)
        doc.undo()
        val corrected = TextFieldValue("č(", TextRange(2))
        doc.editFromField(corrected)
        assertEquals(corrected, doc.value)
    }

    @Test fun fieldEnterBetweenBracesIsOneUndoStep() {
        val doc = Document("test", "Kotlin", "{}")
        val before = TextFieldValue("{}", TextRange(1))
        doc.edit(before)
        doc.editFromField(TextFieldValue("{\n}", TextRange(2)))
        val after = TextFieldValue("{\n    \n}", TextRange(6))
        assertEquals(after, doc.value)
        doc.undo()
        assertEquals(before, doc.value)
        doc.redo()
        assertEquals(after, doc.value)
    }

    @Test fun fieldEnterReplacesBackwardSelectionAndPreservesCrlf() {
        val doc = Document("test", "Text", "x\r\n\tabc")
        doc.edit(doc.value.copy(selection = TextRange(7, 5)))
        doc.editFromField(TextFieldValue("x\r\n\ta\n", TextRange(6)))
        assertEquals(TextFieldValue("x\r\n\ta\r\n\t", TextRange(8)), doc.value)
    }

    @Test fun collapsingSelectedNewlineDoesNotIndent() {
        val doc = Document("test", "Text", "{\n}")
        doc.edit(doc.value.copy(selection = TextRange(1, 2)))
        val collapsed = doc.value.copy(selection = TextRange(2))
        doc.editFromField(collapsed)
        assertEquals(collapsed, doc.value)
    }

    @Test fun fieldLeavesMultilinePasteUnchanged() {
        val doc = Document("test", "Text", "  {")
        doc.edit(doc.value.copy(selection = TextRange(3)))
        val paste = TextFieldValue("  {\na\nb", TextRange(7))
        doc.editFromField(paste)
        assertEquals(paste, doc.value)
    }

    @Test fun fieldPreservesCompositionAndCombinedImeChanges() {
        val doc = Document("test", "Text", "  č")
        doc.edit(doc.value.copy(selection = TextRange(3)))
        val composing = TextFieldValue("  č\n", TextRange(4), TextRange(2, 4))
        doc.editFromField(composing)
        assertEquals(composing, doc.value)
        doc.undo()
        val corrected = TextFieldValue("  Č\n", TextRange(4))
        doc.editFromField(corrected)
        assertEquals(corrected, doc.value)
    }

    @Test fun enterInEmptyDocument() {
        assertResult(EditResult("\n", 1), EditorController.enter("", 0, 0))
    }

    @Test fun enterKeepsMixedIndentAndLineSuffix() {
        assertResult(EditResult("\t  a\n\t  b", 8), EditorController.enter("\t  ab", 4, 4))
    }

    @Test fun enterAfterBraceAddsOneLevel() {
        assertResult(EditResult("  {\n      ", 10), EditorController.enter("  {", 3, 3))
    }

    @Test fun enterBetweenBracesUsesFirstLineCrlf() {
        assertResult(EditResult("\t{\r\n\t    \r\n\t}\r\nx", 9),
            EditorController.enter("\t{}\r\nx", 2, 2))
    }

    @Test fun enterReplacesBackwardSelectionOnLastLine() {
        assertResult(EditResult("x\r\n  a\r\n  d", 10),
            EditorController.enter("x\r\n  abcd", 8, 6))
    }

    @Test fun openingCharactersInsertPairsAtCaret() {
        for (pair in listOf("()", "[]", "{}", "\"\"", "''")) {
            assertResult(EditResult("a${pair}b", 2), EditorController.autoPair("ab", 1, 1, pair.first()))
        }
    }

    @Suppress("SpellCheckingInspection") // A quote inside a word.
    @Test fun pairKeepsSelectionAndDirection() {
        assertResult(EditResult("a[bc]d", 2, 4), EditorController.autoPair("abcd", 1, 3, '['))
        assertResult(EditResult("a'bc'd", 4, 2), EditorController.autoPair("abcd", 3, 1, '\''))
    }

    @Test fun matchingCloserOrQuoteMovesCaretWithoutInserting() {
        for (closer in ")]}\"'") {
            val text = "a$closer"
            assertResult(EditResult(text, 2), EditorController.autoPair(text, 1, 1, closer))
        }
    }

    @Test fun unmatchedCloserIsInsertedNormally() {
        assertResult(EditResult("a)]", 2), EditorController.autoPair("a]", 1, 1, ')'))
    }

    @Test fun middleLineKeepsColumn() {
        assertResult(EditResult("a\nbc\nbc\nd", 6), EditorController.duplicate("a\nbc\nd", 3, 3))
    }

    @Test fun lastLineKeepsWindowsSeparators() {
        assertResult(EditResult("a\r\nb\r\nb", 7), EditorController.duplicate("a\r\nb", 4, 4))
    }

    @Test fun windowsLineBeforeEnd() {
        assertResult(EditResult("a\r\na\r\nb", 4), EditorController.duplicate("a\r\nb", 1, 1))
    }

    @Test fun emptyFileAndTrailingBlankLine() {
        assertResult(EditResult("\n", 1), EditorController.duplicate("", 0, 0))
        assertResult(EditResult("a\n\n", 3), EditorController.duplicate("a\n", 2, 2))
    }

    @Test fun backwardSelectionKeepsDirection() {
        assertResult(EditResult("abcbcan", 5, 3),
            EditorController.duplicate("abcan", 3, 1))
    }

    @Test fun multilineSelection() {
        assertResult(EditResult("a\nb\nbc", 3, 5), EditorController.duplicate("a\nbc", 1, 3))
    }

    @Test fun tabReplacesSelection() {
        assertResult(EditResult("a    d", 5), EditorController.symbol("abcd", 3, 1, "TAB"))
    }

    @Test fun arrowsRespectEmojiAndDocumentEdges() {
        val text = "a🚀"
        assertResult(EditResult(text, 1), EditorController.symbol(text, 3, 3, "←"))
        assertResult(EditResult(text, 3), EditorController.symbol(text, 1, 1, "→"))
        assertResult(EditResult(text, 3), EditorController.symbol(text, 3, 3, "→"))
        assertResult(EditResult(text, 0), EditorController.symbol(text, 0, 0, "←"))
    }

    @Test fun arrowsCollapseSelection() {
        assertResult(EditResult("abc", 1), EditorController.symbol("abc", 3, 1, "←"))
        assertResult(EditResult("abc", 3), EditorController.symbol("abc", 3, 1, "→"))
    }

    @Test fun deleteTakesTheSelectionOrOneWholeCharacter() {
        assertResult(EditResult("ad", 1), EditorController.delete("abcd", 1, 3))
        assertResult(EditResult("ab", 1), EditorController.delete("a\r\nb", 1, 1))
        assertResult(EditResult("a", 1), EditorController.delete("a🚀", 1, 1))
        assertResult(EditResult("a", 1), EditorController.delete("a", 1, 1))
        assertResult(EditResult("", 0), EditorController.delete("", 0, 0))
    }
}
