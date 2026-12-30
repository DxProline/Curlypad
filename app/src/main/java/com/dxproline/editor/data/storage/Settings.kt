package com.dxproline.editor.data.storage

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.LineEnding
import com.dxproline.editor.ui.theme.Backdrop
import com.dxproline.editor.ui.theme.IconSet
import com.dxproline.editor.ui.theme.Skin
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import org.json.JSONArray
import org.json.JSONException

/** Backup on save as in the Preferences of Notepad++, [versions] of every file are kept. */
enum class BackupMode(val label: String, val versions: Int) {
    NONE("None", 0), SIMPLE("Simple backup", 1), VERBOSE("Verbose backup", 10)
}

enum class Look(val label: String) { LIGHT("Light mode"), DARK("Dark mode"), PHONE("Follow the phone") }

/** Edit > On Selection > Search on Internet. */
enum class SearchEngine(val label: String, val address: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=$(CURRENT_WORD)"), GOOGLE("Google", "https://www.google.com/search?q=$(CURRENT_WORD)"),
    BING("Bing", "https://www.bing.com/search?q=$(CURRENT_WORD)"), YAHOO("Yahoo!", "https://search.yahoo.com/search?q=$(CURRENT_WORD)"),
    OWN("Set your search engine here:", "")
}

enum class PrintColors(val label: String) { WYSIWYG("WYSIWYG"), INVERT("Invert"), BLACK("Black on white"), PLAIN("No background color") }

/** What typing adds by itself. */
class Typing(val tabSize: Int = 4, val tabs: Boolean = false, val autoIndent: Boolean = true, val autoPair: Boolean = true) {
    val indent = if (tabs) "\t" else " ".repeat(tabSize)
}

/** What is offered while typing. */
enum class CompletionMode(val label: String) { FUNCTIONS("Function completion"), WORDS("Word completion"), BOTH("Function and word completion") }

/** What the user has set in Preferences and in the View menu. Without [stored] it lasts only as long as this object. */
class Settings(private val stored: SharedPreferences? = null) {
    /** A value that Compose watches. What is stored but not understood counts as not set. */
    private inner class Setting<T : Any>(private val name: String, default: T, private val write: (T) -> String, read: (String) -> T?) : ReadWriteProperty<Any?, T> {
        private var value by mutableStateOf(try { stored?.getString(name, null)?.let(read) } catch (_: ClassCastException) { null } ?: default)
        override fun getValue(thisRef: Any?, property: KProperty<*>) = value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            if (value == this.value) return
            this.value = value
            stored?.edit { putString(name, write(value)) }
        }
    }
    private fun flag(name: String, default: Boolean) = Setting(name, default, Boolean::toString, String::toBooleanStrictOrNull)
    private inline fun <reified E : Enum<E>> choice(name: String, default: E) =
        Setting(name, default, { it.name }, { found -> enumValues<E>().firstOrNull { it.name == found } })
    private fun number(name: String, default: Int, allowed: (Int) -> Boolean) =
        Setting(name, default, Int::toString) { it.toIntOrNull()?.takeIf(allowed) }

    var look by choice("look", Look.LIGHT)
    /** WakaTime is a plugin without a package. Its code is in the app, but nothing of it is seen or started before it is installed. */
    var wakaAdded by flag("wakaAdded", false)
    /** Nothing is sent before the user turns it on. */
    var wakaTime by flag("wakaTime", false)
    var wakaHide by flag("wakaHide", false)
    /** Settings > Appearance. */
    var skin by choice("skin", Skin.CLASSIC)
    var icons by choice("icons", IconSet.CLASSIC)
    /** Colors as RRGGBB, -1 for the one of the look. */
    var accent by number("accent", -1) { it in -1..0xFFFFFF }
    var lightPaper by number("lightPaper", -1) { it in -1..0xFFFFFF }
    var darkPaper by number("darkPaper", -1) { it in -1..0xFFFFFF }
    var backdrop by choice("backdrop", Backdrop.PLAIN)
    /** How much the pattern or the picture behind the text is seen, in percent. */
    var strength by number("strength", 25) { it in 5..60 }
    var symbolBar by flag("symbolBar", false)
    var indentGuides by flag("indentGuides", true)
    /** Added to the usual size of the letters. */
    var zoom by number("zoom", 0) { it in -40..40 }
    /** The size in the other view. */
    var secondZoom by number("secondZoom", 0) { it in -40..40 }
    var syncZoom by flag("syncZoom", false)

    var wordWrap by flag("wordWrap", false)
    var showSpaces by flag("showSpaces", false)
    var showLineEnds by flag("showLineEnds", false)
    var showNonPrinting by flag("showNonPrinting", false)
    var showControls by flag("showControls", true)
    var showWrapSymbol by flag("showWrapSymbol", false)

    var dateFormat by Setting("dateFormat", "yyyy-MM-dd HH:mm:ss", { it }, { it.ifBlank { null } })

    /** Themes, empty for the usual one. */
    var lightTheme by Setting("lightTheme", "", { it }, { it })
    var darkTheme by Setting("darkTheme", "", { it }, { it })
    /** Which parts of the global style are used everywhere. */
    var globalStyles by Setting("globalStyles", "", { it }, { it })

    var tabSize by number("tabSize", 4) { it in TAB_SIZES }
    var indentWithTabs by flag("indentWithTabs", false)
    var autoIndent by flag("autoIndent", true)
    var autoPair by flag("autoPair", true)
    var suggestions by flag("suggestions", true)
    /** Enter takes the highlighted word. Switched off, only after a move to it with the arrows. */
    var enterTakesWord by flag("enterTakesWord", true)
    var completion by choice("completion", CompletionMode.BOTH)
    var parameterHints by flag("parameterHints", true)
    var smartHighlighting by flag("smartHighlighting", true)
    val typing get() = Typing(tabSize, indentWithTabs, autoIndent, autoPair)

    var newEnding by Setting("newEnding", LineEnding.CRLF, { it.name }) { found -> NEW_ENDINGS.firstOrNull { it.name == found } }
    var newFormat by Setting("newFormat", FileEncoding.UTF8, { it.path }) { found -> FileEncoding.basic.firstOrNull { it.path == found } }

    var searchEngine by choice("searchEngine", SearchEngine.GOOGLE)
    var ownSearch by Setting("ownSearch", "", { it }, { it })
    /** The address that looks for [text]. As in Notepad++, an own one that is no address of a page falls back to Google. */
    fun searchFor(text: String): String {
        val own = ownSearch.filterNot(Char::isWhitespace).takeIf { searchEngine == SearchEngine.OWN && (it.startsWith("http://") || it.startsWith("https://")) }
        val address = own ?: searchEngine.address.ifEmpty { SearchEngine.GOOGLE.address }
        return address.replace("$(CURRENT_WORD)", java.net.URLEncoder.encode(text, "UTF-8"))
    }

    var printNumbers by flag("printNumbers", true)
    var printColors by choice("printColors", PrintColors.PLAIN)

    var sortFunctions by flag("sortFunctions", false)

    var backup by choice("backup", BackupMode.VERBOSE)
    var keepSearches by flag("keepSearches", true)

    /** Earlier texts of the Find window, the newest first. */
    fun texts(name: String): List<String> = try {
        stored?.getString("texts.$name", null)?.let { JSONArray(it) }?.let { list -> List(list.length()) { list.getString(it) } }.orEmpty()
    } catch (_: JSONException) {
        emptyList()
    }
    fun keepTexts(name: String, texts: List<String>) { stored?.edit { putString("texts.$name", JSONArray(texts).toString()) } }

    companion object {
        val TAB_SIZES = listOf(2, 4, 8)
        val NEW_ENDINGS = listOf(LineEnding.CRLF, LineEnding.LF, LineEnding.CR)
    }
}
