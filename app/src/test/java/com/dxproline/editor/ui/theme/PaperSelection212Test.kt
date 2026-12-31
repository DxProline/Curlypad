package com.dxproline.editor.ui.theme

import androidx.compose.ui.graphics.toArgb
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class PaperSelection212Test {
    @Test fun choosingTheSelectionAsPaperStillShowsSelection() {
        val before = appearance
        val night = dark
        val r = Random(21205)
        try {
            for (skin in Skin.entries) for (mode in listOf(false,true)) {
                dark = mode
                appearance = Appearance(skin = skin)
                val same = SelectedText.toArgb() and 0xffffff
                for (paper in listOf(same) + List(120) { r.nextInt(0x1000000) }) {
                    appearance = Appearance(skin = skin, lightPaper = paper, darkPaper = paper)
                    assertEquals(paper,CanvasColor.toArgb() and 0xffffff)
                    val selected = SelectedText.toArgb() and 0xffffff
                    assertNotEquals(paper,selected)
                    assertTrue(contrast(CodeInk.toArgb() and 0xffffff,selected) >= 4.5)
                }
            }
        } finally {
            dark = night
            appearance = before
        }
    }
}
