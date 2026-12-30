package com.dxproline.editor.lines

import com.dxproline.editor.editor.EditResult
import com.dxproline.editor.lines.LineCommand.*
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class CaseCommentTest {
    private fun same(expected: EditResult, actual: EditResult) = assertEquals(expected, actual)
    private fun all(op: LineCommand, text: String, lang: String = "java") =
        LineCommands.apply(op, text, text.length, 0, lang)

    @Test fun accentedAndEmojiAllCases() {
        val s = "žIPPĚRED fŮŇ! 🚀nĚXT LÍNE.\r\nřÁNGE"
        assertEquals(s.uppercase(), all(UPPER, s).text)
        assertEquals(s.lowercase(), all(LOWER, s).text)
        assertEquals("Žippěred Fůň! 🚀Něxt Líne.\r\nŘánge", all(PROPER, s).text)
        assertEquals("Žippěred fůň! 🚀Něxt líne.\r\nŘánge", all(SENTENCE, s).text)
        assertEquals("Žippěred Fůň! 🚀Něxt líne.\r\nŘánge", all(INVERT, s).text)
        assertEquals(s, all(INVERT, all(INVERT, s).text).text)
    }

    @Test fun blendPreservesInteriorCapitalization() {
        assertEquals("FooBar XML TEst", all(PROPER_BLEND, "fooBar XML tEst").text)
        assertEquals("FooBar test? ČAp", all(SENTENCE_BLEND, "fooBar test? čAp").text)
        assertEquals("Č\u030Cap", all(PROPER, "č\u030CAP").text)
        assertEquals("🚀\r\n", all(RANDOM, "🚀\r\n").text)
    }

    @Test fun expansionPreservesCaretAndPartialReversedSelection() {
        same(EditResult("xSSČz", 4, 1), LineCommands.apply(UPPER, "xßčz", 3, 1))
        same(EditResult("ßč\nx", 1), LineCommands.apply(UPPER, "ßč\nx", 1))
        same(EditResult("x\r\nHappý day", 3, 12), LineCommands.apply(SENTENCE, "x\r\nhAPPÝ DAY", 3, 12))
    }

    @Test fun pythonPreservesIndentAndFinalUnterminatedLine() {
        val s = "  č\r\n\t🚀\n  \rx"
        val marked = all(COMMENT, s, "Python")
        assertEquals("  # č\r\n\t# 🚀\n  \r# x", marked.text)
        same(EditResult(s, s.length, 0), all(UNCOMMENT, marked.text, "Python"))
        same(EditResult("  # č", 5), LineCommands.apply(COMMENT, "  č", 3, language = "Python"))
    }

    @Test fun togglingSelectionDoesNotChangeLineAtExclusiveEnd() {
        val s = "x\r\ny"
        val edit = LineCommands.apply(TOGGLE_COMMENT, s, 3, 0, "cpp")
        same(EditResult("// x\r\ny", 6, 0), edit)
        same(EditResult(s, 3, 0), LineCommands.apply(TOGGLE_COMMENT, edit.text, edit.start, edit.end, "cpp"))
        assertEquals("// a\n// b", all(TOGGLE_COMMENT, "// a\nb").text)
        assertEquals("a\nb", all(UNCOMMENT, "//a\n// b").text)
    }

    @Test fun commentSyntaxAndUnknownLanguages() {
        assertEquals("-- x", all(COMMENT, "x", "SQL").text)
        assertEquals("; x", all(COMMENT, "x", "ini").text)
        for (lang in listOf("Text", "JSON", "unknown")) {
            assertEquals("x", all(COMMENT, "x", lang).text)
            assertEquals("x", all(BLOCK_COMMENT, "x", lang).text)
        }
        assertEquals("print(1)", all(BLOCK_COMMENT, "print(1)", "Python").text)
    }

    @Test fun blockRoundTripMultilineAndReversed() {
        val s = "č\r\n🚀\nx"
        for (lang in listOf("HTML", "java", "CSS")) {
            val marked = all(BLOCK_COMMENT, s, lang)
            assertEquals(marked.text.length, marked.start)
            assertEquals(0, marked.end)
            assertNotEquals(s, marked.text)
            same(EditResult(s, s.length, 0), all(BLOCK_UNCOMMENT, marked.text, lang))
        }
        assertEquals("a<!--bc-->d", LineCommands.apply(BLOCK_COMMENT, "abcd", 1, 3, "html").text)
    }

    @Test fun blockCaretAndInnerSelection() {
        val edit = LineCommands.apply(BLOCK_COMMENT, "a\nbc", 3, language = "C")
        same(EditResult("a\n/*bc*/", 5), edit)
        same(EditResult("a\nbc", 3), LineCommands.apply(BLOCK_UNCOMMENT, edit.text, 5, language = "C"))
        same(EditResult("abc", 3, 0), LineCommands.apply(BLOCK_UNCOMMENT, "/*abc*/", 5, 2, "C"))
        assertEquals("a*/b", all(BLOCK_COMMENT, "a*/b").text)
        assertEquals("<!--x--> <!--y-->", all(BLOCK_UNCOMMENT, "<!--x--> <!--y-->", "HTML").text)
    }
}
