package com.dxproline.editor.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.dxproline.editor.R

/** Colors of one mode of a [Skin]. The others are mixed from them. */
class Palette(val panel: Int, val paper: Int, val canvas: Int, val ink: Int, val accent: Int) {
    val soft = mix(ink, paper, .3f)
    val border = mix(ink, panel, .8f)
    /** Numbers of lines, names of the tabs in the background and thin lines. */
    val quiet = readable(mix(ink, panel, .45f), panel, 3f)
    val disabled = mix(ink, paper, .6f)
    val pressed = mix(accent, paper, .78f)
    val tab = mix(ink, panel, .92f)
    val margin = mix(ink, canvas, .96f)
    val marks = mix(ink, canvas, .93f)
    val line = mix(accent, canvas, .88f)
    val selection = mix(accent, canvas, .68f)
}

/** The looks of the window. Classic has its colors directly in Colors.kt, they follow Notepad++. */
enum class Skin(val label: String, val light: Palette, val night: Palette) {
    CLASSIC("Classic", Palette(0xF0F0F0, 0xFFFFFF, 0xFFFFFF, 0x000000, 0x135EA4), Palette(0x202020, 0x383838, 0x3F3F3F, 0xE0E0E0, 0x80D4B2)),
    MODERN("Modern", Palette(0xF3F3F8, 0xFFFFFF, 0xFFFFFF, 0x1C1B22, 0x5B3FDB), Palette(0x17171C, 0x22222A, 0x1B1B21, 0xE7E6EE, 0xB9A8FF)),
    OCEAN("Ocean", Palette(0xE6F1F8, 0xF7FBFE, 0xFDFEFF, 0x0F2633, 0x00658C), Palette(0x0C1B26, 0x142A39, 0x0F212D, 0xDCEBF4, 0x6CCBF5)),
    FOREST("Forest", Palette(0xE9F1E6, 0xF8FBF6, 0xFDFEFC, 0x18261A, 0x2C6B35), Palette(0x121C14, 0x1D2B20, 0x162219, 0xDFEBDF, 0x8FD694)),
    SUNSET("Sunset", Palette(0xFBEBE2, 0xFFF8F4, 0xFFFDFB, 0x33190F, 0xAD3B0B), Palette(0x211512, 0x32211C, 0x281A16, 0xF6E3DA, 0xFFB08A)),
    ROSE("Rose", Palette(0xFBE9F0, 0xFFF7FA, 0xFFFDFE, 0x331322, 0xA82A62), Palette(0x21131A, 0x331F28, 0x29181F, 0xF7E0E9, 0xFFA9C8)),
    CONTRAST("High contrast", Palette(0xFFFFFF, 0xFFFFFF, 0xFFFFFF, 0x000000, 0x0033CC), Palette(0x000000, 0x000000, 0x000000, 0xFFFFFF, 0xFFE14D));

    fun palette(dark: Boolean) = if (dark) night else light
    /** The icons that are chosen together with the look. */
    val icons get() = if (this == CLASSIC) IconSet.CLASSIC else IconSet.LINES
}

enum class IconSet(val label: String) { CLASSIC("Classic"), LINES("Lines"), SOFT("Soft") }

/** What is drawn behind the text. */
enum class Backdrop(val label: String) { PLAIN("Plain"), DOTS("Dots"), GRID("Grid"), PICTURE("Picture") }

/** What the user has chosen in Settings > Appearance, with colors as RRGGBB. Null is the usual color of the look. */
data class Appearance(
    val skin: Skin = Skin.CLASSIC, val icons: IconSet = IconSet.CLASSIC, val accent: Int? = null,
    val lightPaper: Int? = null, val darkPaper: Int? = null, val backdrop: Backdrop = Backdrop.PLAIN, val strength: Int = 25)

/** Read while drawing like [dark], so a change shows at once. */
var appearance by mutableStateOf(Appearance())
/** The picture of the user behind the text. */
var picture by mutableStateOf<ImageBitmap?>(null)

/** The picture of an icon in the chosen set. */
@DrawableRes
internal fun iconOf(@DrawableRes classic: Int, set: IconSet): Int = when (set) {
    IconSet.CLASSIC -> classic
    IconSet.LINES -> Others[classic]?.first ?: classic
    IconSet.SOFT -> Others[classic]?.second ?: classic
}

/** The icons of [IconSet.LINES] and [IconSet.SOFT]. */
private val Others = mapOf(
    R.drawable.npp_all_chars to Pair(R.drawable.line_all_chars, R.drawable.soft_all_chars),
    R.drawable.npp_close_all to Pair(R.drawable.line_close_all, R.drawable.soft_close_all),
    R.drawable.npp_close_file to Pair(R.drawable.line_close_file, R.drawable.soft_close_file),
    R.drawable.npp_copy to Pair(R.drawable.line_copy, R.drawable.soft_copy),
    R.drawable.npp_cut to Pair(R.drawable.line_cut, R.drawable.soft_cut),
    R.drawable.npp_doc_list to Pair(R.drawable.line_doc_list, R.drawable.soft_doc_list),
    R.drawable.npp_doc_map to Pair(R.drawable.line_doc_map, R.drawable.soft_doc_map),
    R.drawable.npp_file_browser to Pair(R.drawable.line_file_browser, R.drawable.soft_file_browser),
    R.drawable.npp_find to Pair(R.drawable.line_find, R.drawable.soft_find),
    R.drawable.npp_find_replace to Pair(R.drawable.line_find_replace, R.drawable.soft_find_replace),
    R.drawable.npp_func_list to Pair(R.drawable.line_func_list, R.drawable.soft_func_list),
    R.drawable.npp_indent_guide to Pair(R.drawable.line_indent_guide, R.drawable.soft_indent_guide),
    R.drawable.npp_monitoring to Pair(R.drawable.line_monitoring, R.drawable.soft_monitoring),
    R.drawable.npp_new_file to Pair(R.drawable.line_new_file, R.drawable.soft_new_file),
    R.drawable.npp_open_file to Pair(R.drawable.line_open_file, R.drawable.soft_open_file),
    R.drawable.npp_paste to Pair(R.drawable.line_paste, R.drawable.soft_paste),
    R.drawable.npp_play_record to Pair(R.drawable.line_play_record, R.drawable.soft_play_record),
    R.drawable.npp_run_code to Pair(R.drawable.line_run_code, R.drawable.soft_run_code),
    R.drawable.npp_stop_code to Pair(R.drawable.line_stop_code, R.drawable.soft_stop_code),
    R.drawable.npp_play_record_m to Pair(R.drawable.line_play_record_m, R.drawable.soft_play_record_m),
    R.drawable.npp_print to Pair(R.drawable.line_print, R.drawable.soft_print),
    R.drawable.npp_redo to Pair(R.drawable.line_redo, R.drawable.soft_redo),
    R.drawable.npp_save_all to Pair(R.drawable.line_save_all, R.drawable.soft_save_all),
    R.drawable.npp_save_file to Pair(R.drawable.line_save_file, R.drawable.soft_save_file),
    R.drawable.npp_save_record to Pair(R.drawable.line_save_record, R.drawable.soft_save_record),
    R.drawable.npp_start_record to Pair(R.drawable.line_start_record, R.drawable.soft_start_record),
    R.drawable.npp_stop_record to Pair(R.drawable.line_stop_record, R.drawable.soft_stop_record),
    R.drawable.npp_sync_h to Pair(R.drawable.line_sync_h, R.drawable.soft_sync_h),
    R.drawable.npp_sync_v to Pair(R.drawable.line_sync_v, R.drawable.soft_sync_v),
    R.drawable.npp_tab_close to Pair(R.drawable.line_tab_close, R.drawable.soft_tab_close),
    R.drawable.npp_tab_pin to Pair(R.drawable.line_tab_pin, R.drawable.soft_tab_pin),
    R.drawable.npp_tab_pin_pinned to Pair(R.drawable.line_tab_pin_pinned, R.drawable.soft_tab_pin_pinned),
    R.drawable.npp_tab_readonly to Pair(R.drawable.line_tab_readonly, R.drawable.soft_tab_readonly),
    R.drawable.npp_tab_saved to Pair(R.drawable.line_tab_saved, R.drawable.soft_tab_saved),
    R.drawable.npp_tab_unsaved to Pair(R.drawable.line_tab_unsaved, R.drawable.soft_tab_unsaved),
    R.drawable.npp_udl to Pair(R.drawable.line_udl, R.drawable.soft_udl),
    R.drawable.npp_undo to Pair(R.drawable.line_undo, R.drawable.soft_undo),
    R.drawable.npp_wrap to Pair(R.drawable.line_wrap, R.drawable.soft_wrap),
    R.drawable.npp_zoom_in to Pair(R.drawable.line_zoom_in, R.drawable.soft_zoom_in),
    R.drawable.npp_zoom_out to Pair(R.drawable.line_zoom_out, R.drawable.soft_zoom_out),
)
