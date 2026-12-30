package com.dxproline.editor.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.LineEnding
import com.dxproline.editor.data.storage.Look
import com.dxproline.editor.data.storage.Settings
import com.dxproline.editor.data.storage.Typing
import com.dxproline.editor.editor.DocumentManager
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.ui.theme.CanvasColor
import com.dxproline.editor.ui.theme.dark
import com.dxproline.editor.ui.theme.tabColor
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class SettingsTest {
    @After fun light() { dark = false }

    private fun typed(text: String, piece: String, typing: Typing, from: Int = text.length, to: Int = from): Document {
        val doc = Document("a", "Text", text)
        doc.edit(TextFieldValue(text, TextRange(from, to)))
        doc.editFromField(TextFieldValue(text.replaceRange(from, to, piece), TextRange(from + piece.length)), typing = typing)
        return doc
    }

    @Test fun usualLookIsLight() {
        val settings = Settings()
        assertEquals(Look.LIGHT, settings.look)
        settings.look = Look.DARK
        assertEquals(Look.DARK, settings.look)
        val light = CanvasColor
        dark = true
        assertNotEquals(light, CanvasColor)
        for (number in 1..5) tabColor(number, false)
    }

    @Test fun indentationFollowsTheSettings() {
        assertEquals("  {\n    \n  }", typed("  {}", "\n", Typing(2), 3).value.text)
        assertEquals("\t{\n\t\t\n\t}", typed("\t{}", "\n", Typing(tabs = true), 2).value.text)
        val plain = typed("    a", "\n", Typing(autoIndent = false))
        assertEquals("    a\n", plain.value.text)
        assertEquals(TextRange(6), plain.value.selection)
        plain.undo()
        assertEquals("    a", plain.value.text)
        assertEquals("a  ", typed("a", "\t", Typing(2)).value.text)
        assertEquals("a\t", typed("a", "\t", Typing(tabs = true)).value.text)
        assertEquals("    c", typed("abc", "\t", Typing(), 0, 2).value.text)
        val strip = Document("a", "Text")
        strip.editFromStrip("TAB", Typing(8))
        strip.editFromStrip("(", Typing(autoPair = false))
        assertEquals("        (", strip.value.text)
    }

    @Test fun pairsCanBeSwitchedOff() {
        assertEquals("a()", typed("a", "(", Typing()).value.text)
        assertEquals("a(", typed("a", "(", Typing(autoPair = false)).value.text)
        assertEquals("(b", typed("ab", "(", Typing(autoPair = false), 0, 1).value.text)
    }

    @Test fun newTabsTakeTheChosenFormat() {
        val tabs = DocumentManager()
        tabs.newFormat = { FileEncoding.ANSI }
        tabs.newEnding = { LineEnding.LF }
        tabs.create()
        assertSame(FileEncoding.ANSI, tabs.current.format)
        assertEquals("\n", tabs.current.defaultNewline)
        assertFalse(tabs.current.modified)
    }

    /** One tab is one character of the layout, so nothing else has to know about it. */
    @Test fun tabsReachTheNextStop() {
        val text = "\tx\r\nab\ty\t\tz\r\n中\t|"
        fun widths(size: Int) = DisplayRows(LineIndex(text)).slice(0..2).transform(tabSize = size).filter(AnnotatedString(text)).text.let { shown ->
            assertEquals(text.length, shown.length)
            assertFalse('\t' in shown.text)
            text.indices.filter { text[it] == '\t' }.map { at ->
                shown.spanStyles.firstOrNull { it.start == at }?.item?.textGeometricTransform?.scaleX?.toInt() ?: 1
            }
        }
        assertEquals(listOf(4, 2, 3, 4, 2), widths(4))
        assertEquals(listOf(2, 2, 1, 2, 2), widths(2))
    }

    @Test fun everyLanguageHasDarkColors() {
        fun light(color: Int) = ((color shr 16 and 255) * 299 + (color shr 8 and 255) * 587 + (color and 255) * 114) / 1000
        val cpp = Languages["cpp"]
        assertEquals(0xDFC47D, cpp.style("INSTRUCTION WORD")!!.darkColor)
        assertEquals(0x0000FF, cpp.style("INSTRUCTION WORD")!!.color)
        assertTrue(cpp.words.isNotEmpty())
        // The dark theme of Notepad++ itself leaves BaanC with colors of the light one.
        for (language in Languages.all.filter { it.id != "baanc" }) for ((_, style) in language.words)
            assertTrue("${language.id} ${style.name}", light(style.darkColor) > 70 || style.darkBackground != null)
    }
}
