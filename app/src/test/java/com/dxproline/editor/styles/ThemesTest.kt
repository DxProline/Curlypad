package com.dxproline.editor.styles

import com.dxproline.editor.syntax.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ThemesTest {
    private val folder = File("src/main/assets/themes")
    private fun table(name: String) = StyleTable.read(File(folder, "$name.xml").readText()).getOrThrow()
    private val base = table("stylers.model")
    private fun none() = StyleTable(emptyList())
    @After fun reset() = Languages.change(Looks(), emptyList())

    @Test fun everyThemeCanBeUsed() {
        val files = folder.listFiles()!!
        assertEquals(22, files.size)
        for (file in files) {
            val theme = Theme(table(file.nameWithoutExtension), none(), base, false)
            assertNotEquals(file.name, theme.ink, theme.paper)
            assertNotNull(file.name, theme.row("cpp", "COMMENT"))
        }
    }

    @Test fun aThemeChangesTheColorsOfALanguage() {
        val before = Languages["cpp"].style("COMMENT LINE")!!
        assertEquals(0x008000, before.color)
        Languages.change(Looks(light = Theme(table("Monokai"), none(), base, false)))
        val after = Languages["cpp"].style("COMMENT LINE")!!
        assertEquals(table("Monokai").named("cpp", "COMMENT LINE").first().foreground, after.color)
        // The other mode stays.
        assertEquals(before.darkColor, after.darkColor)
        // A language that the theme does not know is a plain text.
        assertEquals(TokenStyle.PLAIN, Languages["raku"].let { l -> Theme(StyleTable(emptyList()), none(), base, false).look(l.id, "COMMENTLINE", 1, 2, 1).first })
    }

    @Test fun ownChangesGoFirst() {
        val own = StyleTable(listOf(StyleRow("cpp", "TYPE WORD", 16, 0x123456, null, 6, words = "MyType")), mapOf("cpp" to "zzz"))
        Languages.change(Looks(light = Theme(null, own, null, false)))
        val style = Languages["cpp"].style("TYPE WORD")!!
        assertEquals(0x123456, style.color)
        assertTrue(style.italic && style.underline && !style.bold)
        assertEquals("cpp", Languages.detect("a.zzz").id)
        val out = Tokens()
        Languages["cpp"].lexer!!.line("MyType x;", 0, 9, 0, out)
        assertEquals("TYPE WORD", out.list.first().style.name)
        val saved = StyleTable.read(own.write().getOrThrow()).getOrThrow()
        assertEquals(own.rows, saved.rows)
        assertEquals(own.extensions, saved.extensions)
    }

    @Test fun theGlobalStyleOverridesTheOthers() {
        val own = StyleTable(listOf(StyleRow(null, "Global override", 0, 0x111111, 0x222222, 1)))
        val theme = Theme(null, own, null, false, setOf(Override.FOREGROUND, Override.BOLD))
        assertEquals(0x111111, theme.ink)
        assertEquals(0xFFFFFF, theme.paper)
        assertEquals(Triple(TokenStyle.PLAIN, 5, 3), theme.look("cpp", "NUMBER", 7, 5, 2))
    }
}
