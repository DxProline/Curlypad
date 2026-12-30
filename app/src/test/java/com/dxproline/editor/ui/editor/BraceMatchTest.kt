package com.dxproline.editor.ui.editor

import com.dxproline.editor.syntax.Languages
import org.junit.Assert.*
import org.junit.Test

class BraceMatchTest {
    private fun match(text: String, at: Int, language: String = "normal"): Int? {
        val index = LineIndex(text)
        val colors = Languages[language].lexer?.let { Highlighter(it, index).upTo(index.lines) }
        return matchingBrace(index, colors, at)?.also { assertEquals(at, matchingBrace(index, colors, it)) }
    }

    @Test fun nestedBracesOverLines() {
        val text = "f(a, (b), [c]) {\r\n  g();\r\n}"
        assertEquals(13, match(text, 1))
        assertEquals(7, match(text, 5))
        assertEquals(text.lastIndex, match(text, 15))
        assertNull(match("((a)", 0))
        assertNull(match("a)", 1))
    }

    @Test fun bracesInTextsAndCommentsCountApart() {
        val text = "if (a == \")\") { // }\n  x = \"(b)\";\n}"
        assertEquals(12, match(text, 3, "cpp"))
        assertEquals(text.lastIndex, match(text, 14, "cpp"))
        val inside = text.indexOf("(b)")
        assertEquals(inside + 2, match(text, inside, "cpp"))
    }

    @Test fun braceBeforeTheCaretComesFirst() {
        assertEquals(0, braceAt("()", 1))
        assertEquals(1, braceAt("()", 2))
        assertEquals(0, braceAt("()", 0))
        assertNull(braceAt("a b", 1))
        assertNull(braceAt("", 0))
    }

    @Test fun longDocuments() {
        val text = "{" + "a(b)\n".repeat(90_000) + "}"
        assertEquals(text.lastIndex, match(text, 0))
        assertNull(matchingBrace(LineIndex(text), null, 0, limit = 10_000))
    }
}
