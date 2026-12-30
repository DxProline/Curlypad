package com.dxproline.editor.syntax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Looking for a closing sign ends at the end of the line, or a long comment would take forever. */
class LineSearchTest {
    @Test fun firstMatchMustFitCompletelyInsideRange() {
        val text = "abc*/xyz*/"
        for (start in 0..text.length) for (end in start..text.length) {
            val part = text.substring(start, end)
            fun absolute(at: Int) = if (at < 0) -1 else at + start
            assertEquals(absolute(part.indexOf("*/")), text.lineIndexOf("*/", start, end))
            assertEquals(absolute(part.indexOf('/')), text.lineIndexOf('/', start, end))
        }
    }

    @Test fun stateCrossesTheLineButDelimiterCannot() {
        for ((language, marks) in mapOf("css" to "/*", "json5" to "/*", "latex" to "$$")) {
            val lexer = checkNotNull(Languages[language].lexer)
            val close = marks.reversed()
            val out = Tokens(false)
            val started = lexer.line(marks, 0, marks.length, 0, out)
            assertNotEquals(language, 0, started)
            val part = "abc$close"
            for (end in 0 until part.length) assertEquals(language, started, lexer.line(part, 0, end, started, out))
            assertEquals(language, 0, lexer.line(part, 0, part.length, started, out))
        }
    }
}
