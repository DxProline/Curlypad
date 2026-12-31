package com.dxproline.editor.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.dxproline.editor.styles.Override
import com.dxproline.editor.syntax.Languages

/** The dark mode. All colors below are read while drawing, so a change shows at once. */
var dark by mutableStateOf(false)

private fun themed(lexer: String?, name: String, back: Boolean): Color? =
    (if (dark) Languages.looks.dark else Languages.looks.light)?.row(lexer, name)?.let { if (back) it.activeBackground else it.activeForeground }?.let { Color(0xFF000000 or it.toLong()) }
private fun color(rgb: Int) = Color(0xFF000000 or rgb.toLong())
private val Color.rgb get() = toArgb() and 0xFFFFFF
/** The colors of the chosen look, null for the classic one. */
private val palette get() = appearance.skin.takeIf { it != Skin.CLASSIC }?.palette(dark)
/** A color of the window. The first two are those of the classic look. */
private inline fun part(light: Long, night: Long, own: Palette.() -> Int) = palette?.let { color(it.own()) } ?: of(light, night)
/** A color of the text area. An own theme goes before the look. */
private inline fun area(name: String, back: Boolean, light: Long, night: Long, own: Palette.() -> Int) = themed(null, name, back) ?: part(light, night, own)
/** What the user has changed in the Style Configurator, without the theme. */
private fun changed(name: String, back: Boolean) = looks?.own?.named(null, name)?.firstOrNull()?.let { if (back) it.activeBackground else it.activeForeground }?.let(::color)
private val ownPaper get() = if (dark) appearance.darkPaper else appearance.lightPaper
private val looks get() = if (dark) Languages.looks.dark else Languages.looks.light
/** The background or the color of the text that the user has set in the Style Configurator. */
private fun set(back: Boolean): Color? = looks?.let { now ->
    if ((if (back) Override.BACKGROUND else Override.FOREGROUND) in now.global) color(if (back) now.paper else now.ink) else changed("Default Style", back)
}
/** The theme of Notepad++ chosen by the user. Without one, changes of single colors leave the rest to the look. */
private val chosen get() = looks?.takeIf { it.theme != null }
/** A margin or a line on the background that the user has chosen and may have changed in the Style Configurator, a bit of the ink in it. What was changed in the Style Configurator goes first. */
private fun onOwnPaper(name: String, back: Boolean, part: Float) = if (ownPaper == null) null else changed(name, back) ?: CanvasColor.rgb.let { color(mix(it, if (contrast(0, it) > contrast(0xFFFFFF, it)) 0 else 0xFFFFFF, part)) }
/** The color or the background of a style from the theme of the user, or the usual one. */
private fun ink(name: String, light: Long, night: Long, lexer: String? = null) = themed(lexer, name, false) ?: of(light, night)
private fun paper(name: String, light: Long, night: Long, lexer: String? = null) = themed(lexer, name, true) ?: of(light, night)

private fun of(light: Long, night: Long) = if (dark) Color(0xFF000000 or night) else Color(0xFF000000 or light)

// Values follow Notepad++ 8.9.9.1. Light: stylers.model.xml and TabBar.cpp. Dark: DarkModeDefault.xml and NppDarkMode.cpp.
val CanvasColor get() = set(true) ?: ownPaper?.let(::color) ?: chosen?.let { color(it.paper) } ?: part(0xFFFFFF, 0x3F3F3F) { canvas }
val Panel get() = part(0xF0F0F0, 0x202020) { panel }
/** Menus, bars, fields and lists. */
val Paper get() = part(0xFFFFFF, 0x383838) { paper }
val NumberMargin get() = onOwnPaper("Line number margin", true, .05f) ?: area("Line number margin", true, 0xE4E4E4, 0x0C0C0C) { margin }
val NumberColor get() = part(0x808080, 0x8A8A8A) { quiet }
/** The numbers of lines. The color above is also that of thin lines in the window. */
val MarginInk get() = changed("Line number margin", false) ?: onOwnPaper("Line number margin", false, .55f)?.let { color(readable(it.rgb, NumberMargin.rgb, 3f)) } ?: area("Line number margin", false, 0x808080, 0x8A8A8A) { quiet }
val BookmarkMargin get() = onOwnPaper("Bookmark margin", true, .08f) ?: area("Bookmark margin", true, 0xE0E0E0, 0x0C0C0C) { marks }
val ChangedLine get() = ink("Change History modified", 0xFF8000, 0xFF8000)
val SavedLine get() = ink("Change History saved", 0x00A000, 0x00A000)
/** A usual selection can be too close to the text on a background chosen by the user. */
val SelectedText get() = area("Selected text colour", true, 0xC0C0C0, 0x585858) { selection }
    .let { usual ->
        if (ownPaper == null || changed("Selected text colour", true) != null) return@let usual
        val paper = CanvasColor.rgb
        val ink = CodeInk.rgb
        fun suitable(rgb: Int) = contrast(ink, rgb) >= 4.5 && contrast(paper, rgb) >= 1.2
        if (suitable(usual.rgb)) return@let usual
        val tint = mix(paper, ink, .25f)
        if (suitable(tint)) return@let color(tint)
        val end = if (contrast(ink, 0) > contrast(ink, 0xFFFFFF)) 0 else 0xFFFFFF
        val shade = mix(paper, end, .35f)
        color(if (suitable(shade)) shade else end)
    }
val Caret get() = area("Caret colour", false, 0x8000FF, 0x8FAF9F) { accent }
val IndentGuide get() = ink("Indent guideline style", 0xC0C0C0, 0x4F5F5F)
/** Text of the window and text of a document. */
val Ink get() = part(0x000000, 0xE0E0E0) { ink }
val CodeInk get() = (set(false) ?: chosen?.let { color(it.ink) } ?: part(0x000000, 0xDCDCCC) { ink })
    // A plain text that could not be read at all gets a clear color, not only the least one.
    .let { ink -> readingPaper?.let { if (contrast(ink.rgb, it) >= readingContrast) ink else color(readable(ink.rgb, it, 10f)) } ?: ink }
/**
 * The background on which the colors of a language are made readable, because they were not chosen for it. Null for
 * the classic look and for a theme on its own background, their colors stay as their author wanted them.
 */
val readingPaper: Int? get() = if (ownPaper != null || palette != null && chosen == null) CanvasColor.rgb else null
val readingContrast get() = if (appearance.skin == Skin.CONTRAST) 7f else 4.5f
val SoftInk get() = part(0x5A5A5A, 0xC0C0C0) { soft }
val DisabledInk get() = part(0xA0A0A0, 0x808080) { disabled }
val Accent get() = appearance.accent?.let { color(readable(it, appearance.skin.palette(dark).paper)) } ?: part(0x135EA4, 0x80D4B2) { accent }
val Border get() = part(0xC5C7CA, 0x646464) { border }
val InactiveTab get() = changed("Inactive tabs", true) ?: palette?.let { color(it.tab) } ?: if (dark) of(0, 0x383838) else paper("Inactive tabs", 0xC0C0C0, 0)
val ActiveEdge get() = if (appearance.accent != null) Accent else changed("Active tab focused indicator", false) ?: if (palette != null) Accent else if (dark) of(0, 0x80D4B2) else ink("Active tab focused indicator", 0xFAAA3C, 0)
/** The same line over the shown tab of the view without the caret. */
val QuietEdge get() = if (palette != null || appearance.accent != null) Accent.copy(alpha = .4f) else if (dark) of(0, 0x3FBA89) else ink("Active tab unfocused indicator", 0xFFCAB0, 0)
/** Signs of blocks that can be folded, and the line under a folded one. */
val FoldInk get() = ink("Fold", 0x808080, 0x909090)
val FoldPaper get() = onOwnPaper("Fold", true, .05f) ?: area("Fold", true, 0xF3F3F3, 0x101010) { margin }
/** Dots and arrows for spaces and tabs, and the signs of line ends. Darker than on the desktop in light mode, or they could not be seen on a phone. */
val SpaceInk get() = ink("White space symbol", 0xFFB56A, 0x8F8F8F)
val EolInk get() = ink("EOL custom color", 0xB0B0B0, 0x808080)
val BookmarkInk get() = of(0x3C78D8, 0x80B0FF)
val HiddenInk get() = of(0x00A000, 0x70C070)
val CurrentLine get() = onOwnPaper("Current line background colour", true, .09f) ?: area("Current line background colour", true, 0xE8E8FF, 0x101010) { line }
val PressedFill get() = appearance.accent?.let { color(mix(it, appearance.skin.palette(dark).paper, .75f)) } ?: part(0xCCE8FF, 0x454545) { pressed }
val PressedEdge get() = if (palette != null || appearance.accent != null) Accent else of(0x0078D7, 0x9B9B9B)
/** Text on [PressedEdge]. */
val EdgeInk get() = if (palette == null && appearance.accent == null) Color.White else color(readable(0xFFFFFF, Accent.rgb))
/** Tab colors 1 to 5 from Parameters.h. Hue, saturation and lightness go up to 240 there. */
private val TabHues = listOf(37, 70, 144, 255, 195)
private val DarkTabs = listOf(0x807848, 0x568048, 0x507094, 0x804849, 0x754880)
fun tabColor(number: Int, active: Boolean) = if (dark) Color(0xFF000000 or DarkTabs[number - 1].toLong()) else
    Color.hsl(TabHues[number - 1] % 240 * 1.5f, if (active) 1f else 210 / 240f, if (active) 140 / 240f else 150 / 240f)

private fun marks(vararg colors: Int) = colors.map { Color(0x64000000L or it.toLong()) }
private val LightMarks = marks(0xFF0000, 0x00FFFF, 0xFF8000, 0xFFFF00, 0x8000FF, 0x008000)
private val DarkMarks = marks(0xFF0080, 0x88B090, 0xF8F893, 0xF18C96, 0x408040, 0x968CF1)
/** Find Mark Style and the styles 1 to 5. Notepad++ draws them half transparent too. */
val MarkColors: List<Color> get() = (if (dark) DarkMarks else LightMarks).mapIndexed { i, usual -> themed(null, if (i == 0) "Find Mark Style" else "Mark Style $i", true)?.copy(alpha = usual.alpha) ?: usual }
val BraceFill get() = themed(null, "Brace highlight style", false)?.copy(alpha = .4f) ?: if (dark) Color(0x70F0F9F9) else Color(0x60FF0000)
val SmartHighlight get() = themed(null, "Smart Highlighting", true)?.copy(alpha = .4f) ?: if (dark) Color(0x64358A35) else Color(0x6400FF00)

val CloseMark get() = of(0xC04000, 0xFF8060)
val MessageInk get() = of(0x0000FF, 0x80B0FF)
val WrappedInk get() = of(0x007A00, 0x70C070)
val FailureInk get() = of(0xE00000, 0xFF8080)
// Search results, the styles of the language searchResult.
val ReportFill get() = paper("Search Header", 0xBBBBFF, 0x2F2F4F, "searchResult")
val ReportInk get() = ink("Search Header", 0x000080, 0xC0C0FF, "searchResult")
val FileFill get() = paper("File Header", 0xD5FFD5, 0x2B402B, "searchResult")
val FileInk get() = ink("File Header", 0x008000, 0xA0E0A0, "searchResult")
val LineNumberInk get() = ink("Line Number", 0xFF8040, 0xFFA070, "searchResult")
val HitInk get() = ink("Hit Word", 0xFF0000, 0xFFFFFF, "searchResult")
val HitFill get() = paper("Hit Word", 0xFFFFBF, 0x804000, "searchResult")
