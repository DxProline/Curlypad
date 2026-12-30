package com.dxproline.editor.lines

import com.dxproline.editor.ui.editor.NppMenu
import java.io.File
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class EditMenuTest {
    private fun run(label: String, text: String, from: Int = 0, to: Int = from, context: EditContext = EditContext()) =
        EditMenu.run(EditMenu.labels.single { it.endsWith("/$label") }, text, from, to, context)
    private fun text(label: String, text: String, from: Int = 0, to: Int = from, context: EditContext = EditContext()) =
        run(label, text, from, to, context).text

    @Test fun everyLabelIsInTheMenu() {
        val menu = NppMenu.parse(File("src/main/res/raw/npp_menu.txt").readText()).first { it.label == "Edit" }
        val known = menu.children!!.filter { it.children != null }.flatMap { group -> group.children!!.map { "${group.label}/${it.label}" } }
        assertEquals(emptySet<String>(), EditMenu.labels - known.toSet())
    }

    /** Every command with every kind of text and selection gives a text and a valid selection. */
    @Test fun nothingBreaksOnOddTexts() {
        val texts = listOf("", "\n", "\r\n", "\r", "a", "a\r\n", "\r\n\r\na", "  x\t\r\n\r\n\ty  \r\n", "b\na\rc\r\n", "😀\r\nž\u0301 ", "a\r\r\nb", "\t\t", "// x\n/* y */")
        for (label in EditMenu.labels) for (one in texts) for (from in 0..one.length) for (to in 0..one.length) for (language in listOf("cpp", "html", "normal")) {
            val result = EditMenu.run(label, one, from, to, EditContext(language, "\r\n"))
            val what = "$label ${one.map { it.code }} $from $to"
            assertTrue(what, result.start in 0..result.text.length && result.end in 0..result.text.length)
            assertFalse(what, result.text.splitCharacter(result.start) && !one.splitCharacter(from) && !one.splitCharacter(to))
            if (from <= to) assertTrue(what, result.start <= result.end)
        }
    }

    /** Results read from the source of Notepad++ 8.9. */
    @Test fun resultsOfNotepadPlusPlus() {
        fun whole(label: String, text: String) = text(label, text, 0, text.length)
        assertEquals("Ěšč 😀. -5 Řánge", whole("Sentence case", "ěŠČ 😀. -5 řÁNGE"))
        assertEquals("ĚŠČ 😀. -5 ŘÁNGE", whole("Sentence case (blend)", "ěŠČ 😀. -5 ŘÁNGE"))
        assertEquals("😀\n\n", text("Insert Blank Line Below Current", "😀\n"))
        assertEquals("-5\na\nÁ\n", whole("Sort Lines Lexicographically Ascending", "Á\na\n-5\n"))
        assertEquals("Á\na\n-5\n", whole("Sort Lines Lexicographically Descending", "a\nÁ\n-5\n"))
        assertEquals("😀\n-5\něšč\n", whole("Reverse Line Order", "ěšč\n-5\n😀\n"))
        assertEquals("ěšč\n😀", text("Remove Empty Lines", "ěšč\n\n😀\n"))
        assertEquals("ěšč -5 😀 ", text("EOL to Space", "ěšč\n-5\n😀\n"))
        assertEquals("ěšč 😀\n-5\n", text("Join Lines", "ěšč\n😀\n-5\n", 0, 6))
        assertFalse(text("Trim both and EOL to Space", " ěšč  \n\n\t-5 \n").contains('\n'))
        assertEquals("a b", text("EOL to Space", "a \nb"))
        assertEquals("a b\nc", text("EOL to Space", "a\nb\nc", 0, 2))
        // Without a selection the empty last line is sorted and reversed as well.
        assertEquals("\na\nb", text("Sort Lines Lexicographically Ascending", "b\na\n"))
        assertEquals("a\n\nb", text("Remove Duplicate Lines", "a\n\nb\n"))
        assertEquals("\nb\na", text("Reverse Line Order", "a\nb\n"))
    }

    @Test fun duplicatesOrderAndJoin() {
        assertEquals("a\r\nb\r\nc", text("Remove Duplicate Lines", "a\r\nb\r\na\r\nc"))
        assertEquals("a\nb\na\n", text("Remove Consecutive Duplicate Lines", "a\na\nb\nb\na\n"))
        assertEquals("c\nb\na\n", text("Reverse Line Order", "a\nb\nc\n", 0, 6))
        assertEquals("c\nb\na", text("Reverse Line Order", "a\nb\nc"))
        assertEquals("x\nb\na\ny", text("Reverse Line Order", "x\na\nb\ny", 2, 5))
        assertEquals(listOf("1", "2", "3"), text("Randomize Line Order", "3\n1\n2").lines().sorted())
        assertEquals("a b c", text("Join Lines", "a\r\nb\r\nc", 0, 7))
        assertEquals("a\r\nb", text("Join Lines", "a\r\nb", 0))
        assertEquals("a b\nc", text("Join Lines", "a\nb\nc", 0, 3))
        assertEquals("a  b", text("EOL to Space", "a\n b"))
        assertEquals("a b", text("Trim both and EOL to Space", " a \n  b\t"))
        assertEquals("ž\nz\na", text("Sort Lines By Length Descending", "ž\nz\na"))
        assertEquals("a\nbb\nccc", text("Sort Lines By Length Ascending", "ccc\na\nbb"))
    }

    @Test fun blankLinesTakeTheEndingOfTheText() {
        val above = run("Insert Blank Line Above Current", "a\r\nb", 4)
        assertEquals("a\r\n\r\nb", above.text)
        assertEquals(3, above.end)
        val below = run("Insert Blank Line Below Current", "a\r\nb", 0)
        assertEquals("a\r\n\r\nb", below.text)
        assertEquals(3, below.end)
        assertEquals("a\r\n", run("Insert Blank Line Below Current", "a", 0, context = EditContext(newline = "\r\n")).text)
    }

    @Test fun indentation() {
        assertEquals("    a\n\n    b", text("Increase Line Indent", "a\n\nb", 0, 4))
        assertEquals("a\n b", text("Decrease Line Indent", "    a\n b", 5))
        assertEquals("    a", text("Decrease Line Indent", "      a"))
        assertEquals("\t\ta", text("Increase Line Indent", "    a", context = EditContext(tabs = true)))
        assertEquals("a", text("Decrease Line Indent", "\ta"))
        val kept = run("Increase Line Indent", "  ab", 3)
        assertEquals("    ab", kept.text)
        assertEquals(5, kept.end)
    }

    @Test fun tabsAndSpaces() {
        assertEquals("    a   b", text("TAB to Space", "\ta\tb"))
        assertEquals("\ta\tb c", text("Space to TAB (All)", "    a   b c"))
        assertEquals("\ta   b", text("Space to TAB (Leading)", "    a   b"))
        assertEquals("\t  a", text("Space to TAB (Leading)", "  \t  a", context = EditContext()).replace("  \t", "\t"))
    }

    @Test fun commentsOfTheLanguage() {
        val html = EditContext("html")
        assertEquals("  <!-- a -->\n<!-- b -->", text("Toggle Single Line Comment", "  a\nb", 0, 5, html))
        assertEquals("  a\nb", text("Toggle Single Line Comment", "  <!-- a -->\n<!-- b -->", 0, 23, html))
        assertEquals("// a", text("Toggle Single Line Comment", "a", context = EditContext("cpp")))
        assertEquals("REM a", text("Single Line Comment", "a", context = EditContext("batch")))
        assertEquals("a", text("Toggle Single Line Comment", "a"))
        assertTrue(canComment("Block Comment", "css"))
        assertFalse(canComment("Block Comment", "python"))
        assertFalse(canComment("Single Line Comment", "normal"))
    }
}
