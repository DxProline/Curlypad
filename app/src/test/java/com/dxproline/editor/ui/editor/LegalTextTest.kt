package com.dxproline.editor.ui.editor

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class LegalTextTest {
    @Test fun allTextsAreInTheApp() {
        fun text(one: LegalText) = paragraphs(File("src/main/assets/legal/" + one.file).readText())
        val license = text(LegalText.LICENSE)
        assertEquals("GNU GENERAL PUBLIC LICENSE Version 3, 29 June 2007", license.first())
        assertTrue(license.any { "ABSENCE OF WARRANTY" in it || "THERE IS NO WARRANTY FOR THE PROGRAM" in it })
        val notices = text(LegalText.NOTICES).joinToString("\n")
        for (part in listOf("Don HO", "Copyright (c) 2012 - present Edditoria", "THE SOFTWARE IS PROVIDED \"AS IS\"", "Apache License Version 2.0",
            "https://notepad-plus-plus.org/", "not affiliated with or endorsed by Notepad++ or Don Ho", "Fabio Zendhi Nagao", "Paul Neubauer")) assertTrue(part, part in notices)
        val name = Regex("\"app_name\"[^>]*>([^<]+)<").find(File("src/main/res/values/strings.xml").readText())!!.groupValues[1]
        assertTrue(notices.startsWith("$name uses the work"))
        val privacy = text(LegalText.PRIVACY)
        assertTrue("$name (com.dxproline.editor)" in privacy.first())
        assertTrue(privacy.any { "receives no data" in it })
        assertTrue(privacy.none { "[" in it } && "@" in privacy.last())
        assertTrue("https://github.com/DxProline/Curlypad" in notices)
    }

    @Test fun everyThemeIsInTheNotices() {
        val notices = File("src/main/assets/legal/notices.txt").readText()
        for (theme in File("src/main/assets/themes").list()!!) assertTrue(theme, theme.removeSuffix(".xml") in notices)
    }

    @Test fun printedLinesBecomeParagraphs() {
        assertEquals(listOf("Title", "one two", "- a\n- b c"), paragraphs("   Title\n\none\r\ntwo\n \n\n- a\n- b\n  c\n"))
    }
}
