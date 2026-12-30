package com.dxproline.editor.ui.theme

import androidx.compose.ui.graphics.toArgb
import com.dxproline.editor.styles.StyleRow
import com.dxproline.editor.styles.StyleTable
import com.dxproline.editor.styles.Theme
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.syntax.Looks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** The order of colors: a change in the Style Configurator, an own background, a theme, the look, the classic colors. */
class ColorOrderTest {
    @After fun back() { Languages.change(Looks()); appearance = Appearance(); dark = false }

    private fun change(vararg rows: StyleRow, theme: StyleTable? = null) = Languages.change(
        Looks(Theme(theme, StyleTable(rows.toList()), null, false), Theme(theme, StyleTable(rows.toList()), null, true)))
    private fun now() = listOf(CanvasColor, CodeInk, CurrentLine, SelectedText, NumberMargin).map { it.toArgb() and 0xFFFFFF } + readingPaper

    @Test fun changeOfOneColorLeavesTheRestToTheLook() {
        for (skin in Skin.entries) for (night in listOf(false, true)) {
            Languages.change(Looks()); dark = night; appearance = Appearance(skin)
            val before = now()
            change(StyleRow("cpp", "COMMENT LINE", 2, foreground = 0x112233))
            assertEquals("$skin night=$night", before, now())
        }
    }

    @Test fun changesGoBeforeOwnBackground() {
        appearance = Appearance(Skin.OCEAN, lightPaper = 0xFFF9E8)
        change(StyleRow(null, "Default Style", 32, 0x101010, 0xABCDEF), StyleRow(null, "Current line background colour", 0, null, 0x102030), StyleRow(null, "Line number margin", 33, 0x112233, 0x223344))
        assertEquals(listOf(0xABCDEF, 0x102030, 0x223344, 0x112233), listOf(CanvasColor, CurrentLine, NumberMargin, MarginInk).map { it.toArgb() and 0xFFFFFF })
        assertEquals(0xABCDEF, readingPaper)
    }

    @Test fun ownBackgroundGoesBeforeATheme() {
        appearance = Appearance(Skin.OCEAN)
        val theme = StyleTable(listOf(StyleRow(null, "Default Style", 32, 0xF8F8F2, 0x272822)))
        change(theme = theme)
        assertEquals(0x272822, CanvasColor.toArgb() and 0xFFFFFF)
        assertEquals(null, readingPaper)
        appearance = Appearance(Skin.OCEAN, lightPaper = 0xFFF9E8)
        assertEquals(0xFFF9E8, CanvasColor.toArgb() and 0xFFFFFF)
    }

    @Test fun textStaysReadableOnAnyOwnBackground() {
        for (skin in Skin.entries) for (night in listOf(false, true)) for (paper in listOf(0, 0xFFFFFF, 0xFFF9E8, 0x26272C, 0x31546F, 0xFFFF00, 0xC62828)) {
            dark = night; appearance = Appearance(skin, lightPaper = paper, darkPaper = paper)
            fun check(name: String, one: androidx.compose.ui.graphics.Color, back: androidx.compose.ui.graphics.Color, least: Double) =
                assertEquals("$name $skin night=$night %06X".format(paper), true, contrast(one.toArgb() and 0xFFFFFF, back.toArgb() and 0xFFFFFF) >= least)
            check("text", CodeInk, CanvasColor, 4.5)
            check("selection", CodeInk, SelectedText, 3.0)
            check("numbers", MarginInk, NumberMargin, 3.0)
        }
    }
}
