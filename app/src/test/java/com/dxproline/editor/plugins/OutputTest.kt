package com.dxproline.editor.plugins

import org.junit.Assert.assertEquals
import org.junit.Test

class OutputTest {
    private fun Output.shown() = lines.map { (if (it.error) "!" else "") + it.text }

    @Test fun linesGrowUntilTheyEnd() {
        val out = Output()
        out.add("a", false); out.add("b\nc", false); out.add("\n", false); out.add("\nd\r\n", false)
        assertEquals(listOf("ab", "c", "", "d"), out.shown())
        out.add("e", true); out.add("f", false)
        assertEquals(listOf("ab", "c", "", "d", "!e", "f"), out.shown())
        out.clear(); out.add("x", false)
        assertEquals(listOf("x"), out.shown())
    }

    @Test fun nothingMakesItTooLarge() {
        val out = Output(most = 10)
        out.add("12345678", false); out.add("90ab", false); out.add("c", false)
        assertEquals("1234567890", out.text); assertEquals(true, out.cut)
        val many = Output(mostLines = 5)
        many.add("\n".repeat(9), false)
        assertEquals(5, many.lines.size); assertEquals(true, many.cut)
        val wide = Output()
        wide.add("x".repeat(4500), false)
        assertEquals(listOf(2000, 2000, 500), wide.lines.map { it.text.length })
    }

    @Test fun aCharacterOfTwoPartsIsNeverCut() {
        val out = Output(most = 10)
        out.add("123456789\uD83D\uDE00", false)
        assertEquals("123456789", out.text); assertEquals(true, out.cut)
        // The plugin cuts at the same length on its own.
        val done = Output(most = 10)
        done.add("123456789\uD83D", false); done.add("x", false)
        assertEquals("123456789x", done.text)
        val wide = Output()
        wide.add("a".repeat(1999) + "\uD83D\uDE00", false)
        assertEquals(listOf("a".repeat(1999), "\uD83D\uDE00"), wide.lines.map { it.text })
        assertEquals("a".repeat(1999) + "\uD83D\uDE00", wide.text)
    }

    @Test fun aWideLineIsCopiedWhole() {
        val out = Output()
        val wide = "y".repeat(4999)
        out.add(wide, false); out.add("z", false); out.add("\nnext\n", false); out.add("e".repeat(2000), true); out.add("f\nend", true)
        assertEquals(wide + "z\nnext\n" + "e".repeat(2000) + "f\nend", out.text)
    }

    @Test fun errorsTellTheirLine() {
        val all = mapOf("    at <eval> (main.js:2:5)" to 2, "  File \"main.py\", line 12, in f" to 12, "main.lua:7: attempt" to 7, "main.rb:3:in '<main>': x" to 3,
            "Fatal error: x in /code/main.php:4" to 4, "Warning: y in /code/main.php on line 30" to 30, "Error on line 5: no such table" to 5, "Error on time 5" to null,
            "main.asm:5: error: x" to 5, "main.cpp:4:5: error" to 4, "main.cs:3:13: error CS0029" to 3, "   at P.F() in main.cs:line 2" to 2, "chyba at main.pl line 3." to 3, "main.go:4:14: x" to 4, "error: main.coffee:7" to 7,
            "main.sh: line 12: nic: command not found" to 12, "echo main.sh: line 12: x" to null, "    (file \"main.tcl\" line 6)" to 6, "(procedure \"f\" line 3)" to null)
        for ((text, line) in all) assertEquals(text, line, Output.lineIn(text))
    }
}
