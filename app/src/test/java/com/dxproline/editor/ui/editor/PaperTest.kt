package com.dxproline.editor.ui.editor

import androidx.compose.ui.graphics.toArgb
import com.dxproline.editor.data.storage.Settings
import com.dxproline.editor.styles.StyleRow
import com.dxproline.editor.styles.StyleTable
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.syntax.Looks
import com.dxproline.editor.ui.theme.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

class PaperTest {
    private val dir = Files.createTempDirectory("paper").toFile()
    private val store = StyleStore(dir, null, Settings())

    @Before fun start() { dark = false; Languages.change(Looks(), emptyList()) }
    @After fun reset() { appearance = Appearance(); dark = false; Languages.change(Looks(), emptyList()); dir.deleteRecursively() }

    private fun style(background: Int) = assertTrue(store.save(false, StyleStore.LIGHT, StyleTable(listOf(StyleRow(null, "Default Style", 0, background = background))), emptySet()))

    @Test fun marginsAndLinesFollowTheBackgroundFromTheStyleConfigurator() {
        for ((paper, later) in listOf(0x000000 to 0xFFFFFF, 0xFFFFFF to 0x101010, 0x000000 to 0x171717, 0xFFF9E8 to 0x000000)) {
            appearance = Appearance(lightPaper = paper)
            style(later)
            fun ratio(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color) = contrast(a.toArgb() and 0xFFFFFF, b.toArgb() and 0xFFFFFF)
            assertTrue("text on the current line, $paper $later: " + ratio(CodeInk, CurrentLine), ratio(CodeInk, CurrentLine) >= 4.5)
            assertTrue("selected text, $paper $later: " + ratio(CodeInk, SelectedText), ratio(CodeInk, SelectedText) >= 3)
            assertTrue("numbers, $paper $later: " + ratio(MarginInk, NumberMargin), ratio(MarginInk, NumberMargin) >= 3)
            assertNotEquals(CanvasColor, CurrentLine)
        }
    }

    @Test fun aRefusedWriteIsTold() {
        style(0x010101)
        val block = dir.resolve("changes/${StyleStore.LIGHT}.xml.new")
        assertTrue(block.mkdir() && block.resolve("busy").createNewFile())
        assertFalse(store.forgetPaper(false))
        assertTrue(block.deleteRecursively())
        assertTrue(store.forgetPaper(false))
        assertTrue(store.forgetPaper(false))
    }

    @Test fun theOtherModeKeepsTheGlobalBackground() {
        val row = StyleRow(null, "Global override", 0, background = 0x004488)
        assertTrue(store.save(true, StyleStore.DARK, StyleTable(listOf(row)), setOf(com.dxproline.editor.styles.Override.BACKGROUND)))
        assertTrue(store.forgetPaper(false))
        appearance = Appearance(lightPaper = 0xFFF9E8)
        assertEquals(0xFFF9E8, CanvasColor.toArgb() and 0xFFFFFF)
        dark = true
        assertEquals(0x004488, CanvasColor.toArgb() and 0xFFFFFF)
    }

    @Test fun theBackgroundOfTheThemeComesBack() {
        dir.resolve("themes").mkdirs()
        dir.resolve("themes/Night.xml").writeText("<NotepadPlus><GlobalStyles><WidgetStyle name=\"Default Style\" styleID=\"32\" fgColor=\"F8F8F2\" bgColor=\"272822\"/></GlobalStyles></NotepadPlus>")
        val row = StyleRow(null, "Default Style", 32, 0xF8F8F2, 0x301030)
        assertTrue(store.save(false, "Night", StyleTable(listOf(row)), emptySet()))
        assertEquals(0x301030, CanvasColor.toArgb() and 0xFFFFFF)
        assertTrue(store.forgetPaper(false))
        assertEquals(0x272822, CanvasColor.toArgb() and 0xFFFFFF)
        assertEquals(0xF8F8F2, CodeInk.toArgb() and 0xFFFFFF)
    }
}
