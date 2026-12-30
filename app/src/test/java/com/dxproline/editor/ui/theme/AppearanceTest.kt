package com.dxproline.editor.ui.theme

import com.dxproline.editor.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @Test fun everyLookCanBeRead() {
        val low = buildList {
            for (skin in Skin.entries) for (night in listOf(false, true)) skin.palette(night).run {
                fun check(name: String, ink: Int, back: Int, least: Double) { if (contrast(ink, back) < least) add("$skin night=$night $name %.2f".format(contrast(ink, back))) }
                for ((where, back) in listOf("panel" to panel, "paper" to paper, "canvas" to canvas)) {
                    check("ink on $where", ink, back, 7.0)
                    check("soft on $where", soft, back, 4.5)
                    check("accent on $where", accent, back, 4.5)
                }
                check("ink on pressed", ink, pressed, 4.5)
                check("ink on selection", ink, selection, 4.5)
                check("ink on line", ink, line, 7.0)
                check("quiet on margin", quiet, margin, 3.0)
                check("quiet on tab", quiet, tab, 3.0)
            }
        }
        // The classic colors stand in Colors.kt, these ones are only for its preview.
        assertEquals("", low.filter { !it.startsWith("CLASSIC") }.joinToString("\n"))
    }

    @Test fun anyAccentIsMadeReadable() {
        for (accent in listOf(0, 0xFFFFFF, 0xFFFF00, 0x0000FF, 0x808080, 0xFF00FF, 0x00FF00)) for (skin in Skin.entries) for (night in listOf(false, true)) {
            val back = skin.palette(night).paper
            assertTrue("%06X on %06X".format(accent, back), contrast(readable(accent, back), back) >= 4.5)
        }
        assertEquals(0x135EA4, readable(0x135EA4, 0xFFFFFF))
    }

    @Test fun contrastIsThatOfWcag() {
        assertEquals(21.0, contrast(0, 0xFFFFFF), .001)
        assertEquals(1.0, contrast(0x123456, 0x123456), .001)
        assertEquals(4.54, contrast(0x767676, 0xFFFFFF), .01)
    }

    @Test fun everyIconIsInEverySet() {
        val classic = R.drawable::class.java.fields.filter { it.name.startsWith("npp_") }.map { it.name to it.getInt(null) }
        assertTrue(classic.size >= 38)
        for (set in IconSet.entries.filter { it != IconSet.CLASSIC }) {
            val icons = classic.map { (name, id) -> iconOf(id, set).also { assertTrue("$name in $set", it != id) } }
            assertEquals(icons.size, icons.toSet().size)
        }
    }
}
