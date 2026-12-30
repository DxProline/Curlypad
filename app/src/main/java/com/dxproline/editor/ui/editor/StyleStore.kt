package com.dxproline.editor.ui.editor

import android.content.res.AssetManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.dxproline.editor.data.storage.Settings
import com.dxproline.editor.data.storage.replaceFile
import com.dxproline.editor.styles.Override
import com.dxproline.editor.styles.StyleRow
import com.dxproline.editor.styles.StyleTable
import com.dxproline.editor.styles.Theme
import com.dxproline.editor.syntax.Language
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.syntax.Looks
import com.dxproline.editor.udl.UserLanguage
import com.dxproline.editor.udl.UserLanguages
import com.dxproline.editor.udl.UdlLexer
import java.io.File
import java.io.IOException

/** Themes, own changes of them and own languages. All of it is kept in [dir] in the formats of Notepad++. */
class StyleStore(private val dir: File? = null, private val assets: AssetManager? = null, private val settings: Settings = Settings()) {
    private val themes = dir?.let { File(it, "themes") }
    private val changes = dir?.let { File(it, "changes") }
    private val languages = dir?.let { File(it, "userDefineLang.xml") }

    /** Grows with every new theme, so an open window shows it at once. */
    var imported by mutableIntStateOf(0)
        private set

    private fun asset(name: String): String? = try { assets?.open(name)?.use { it.readBytes().decodeToString() } } catch (_: IOException) { null }

    fun names(): List<String> = (assets?.list("themes").orEmpty().toList() + themes?.list().orEmpty()).filter { it.endsWith(".xml") }.map { it.dropLast(4) }
        .distinct().sortedWith(compareBy<String> { it != LIGHT }.thenBy(String.CASE_INSENSITIVE_ORDER) { it })

    fun table(name: String): StyleTable? = ((themes?.let { File(it, "$name.xml") }?.takeIf(File::exists)?.let { try { it.readText() } catch (_: IOException) { null } }) ?: asset("themes/$name.xml"))
        ?.let { StyleTable.read(it).getOrNull() }
    /** The original values of everything that is built into the app. */
    fun base(dark: Boolean): StyleTable = table(standard(dark)) ?: StyleTable(emptyList())
    fun chosen(dark: Boolean) = (if (dark) settings.darkTheme else settings.lightTheme).ifEmpty { standard(dark) }

    fun changed(name: String): StyleTable = changes?.let { File(it, "$name.xml") }?.takeIf(File::exists)?.let { try { StyleTable.read(it.readText()).getOrNull() } catch (_: IOException) { null } } ?: StyleTable(emptyList())

    private fun theme(dark: Boolean): Theme? {
        val name = chosen(dark)
        val own = changed(name)
        val table = if (name == standard(dark)) null else table(name)
        val global = settings.globalStyles.split(',').mapNotNull { part -> Override.entries.firstOrNull { it.name == part } }.toSet()
        if (table == null && own.rows.isEmpty() && own.extensions.isEmpty() && global.isEmpty()) return null
        // The global style without a change of its own is that of the theme.
        val complete = if (global.isEmpty() || table != null || own.named(null, "Global override").isNotEmpty()) own else StyleTable(own.rows + base(dark).named(null, "Global override"), own.extensions)
        return Theme(table, complete, if (table == null) null else base(false), dark, global)
    }

    /** Reads everything. It has to be done before the first document is opened. */
    fun load() {
        // A theme that a newer version no longer has or that is damaged gives way to the standard one.
        val there = names()
        rename(there)
        fun usable(name: String) = name in there && (themes == null || !File(themes, "$name.xml").exists() || table(name) != null)
        if (!usable(settings.lightTheme)) settings.lightTheme = ""
        if (!usable(settings.darkTheme)) settings.darkTheme = ""
        Languages.change(Looks(theme(false), theme(true)), userLanguages().map(::Language))
    }

    /** The theme Pink had the name of a trademark until 1.0.4. The choice of the user and the changes in it stay. */
    private fun rename(there: List<String>) {
        if (OLD_PINK in there) return
        if (settings.lightTheme == OLD_PINK) settings.lightTheme = PINK
        if (settings.darkTheme == OLD_PINK) settings.darkTheme = PINK
        val old = changes?.let { File(it, "$OLD_PINK.xml") } ?: return
        val new = File(changes, "$PINK.xml")
        if (old.exists() && !new.exists()) old.renameTo(new)
    }

    /** What cannot be read completely is copied before it is written over, so nothing of the user is lost. */
    private fun keepDamaged(file: File, whole: (String) -> Boolean) {
        if (!file.exists() || file.readText().let { '\uFFFD' !in it && whole(it) }) return
        file.copyTo(generateSequence(1) { it + 1 }.map { File(file.path + "-$it.kept") }.first { !it.exists() })
    }

    /** False when it could not be written. */
    fun save(dark: Boolean, name: String, own: StyleTable, global: Set<Override>): Boolean {
        try {
            changes?.let { File(it.apply { mkdirs() }, "$name.xml") }?.let { file ->
                keepDamaged(file) { xml -> StyleTable.read(xml).getOrNull()?.warnings?.isEmpty() == true }
                replaceFile(file, own.write().getOrThrow().toByteArray())
            }
        } catch (_: Exception) {
            return false
        }
        if (dark) settings.darkTheme = name else settings.lightTheme = name
        settings.globalStyles = global.joinToString(",") { it.name }
        Languages.change(Looks(theme(false), theme(true)))
        return true
    }

    /** Another theme with everything that was changed in it before. False when it could not be written. */
    fun choose(dark: Boolean, name: String): Boolean =
        save(dark, name, changed(name), settings.globalStyles.split(',').mapNotNull { part -> Override.entries.firstOrNull { it.name == part } }.toSet())

    /** The background of the text set in the Style Configurator gives way, or a new one from Settings > Appearance would not be seen. False when it could not be written. */
    fun forgetPaper(dark: Boolean): Boolean {
        val own = changed(chosen(dark))
        // The changed style stands for the whole one of the theme, so it has to get the background of the theme back.
        val usual = if (chosen(dark) == standard(dark)) null else table(chosen(dark))?.named(null, "Default Style")?.firstOrNull()?.background
        val rows = own.rows.map { if (it.lexer == null && it.name == "Default Style") it.copy(background = usual) else it }
        val global = settings.globalStyles.split(',').mapNotNull { part -> Override.entries.firstOrNull { it.name == part } }.toSet()
        // The global background holds for both modes. The other one keeps it as its own.
        if (Override.BACKGROUND in global) theme(!dark)?.let { other ->
            val rest = changed(chosen(!dark))
            val kept = rest.rows.filterNot { it.lexer == null && it.name == "Default Style" } + (other.row(null, "Default Style") ?: StyleRow(null, "Default Style", 32)).withBackground(other.paper)
            if (!save(!dark, chosen(!dark), StyleTable(kept, rest.extensions), global)) return false
        }
        return rows == own.rows && Override.BACKGROUND !in global || save(dark, chosen(dark), StyleTable(rows, own.extensions), global - Override.BACKGROUND)
    }

    /** Returns what to tell the user. A theme with a name that is already there gets another one. */
    fun importTheme(file: String, xml: String): String {
        val wanted = file.removeSuffix(".xml").filter { it !in "\\/:*?\"<>|" && it >= ' ' }.trim().ifEmpty { "Theme" }
        val table = StyleTable.read(xml).getOrNull() ?: return "\"$file\" is not a Notepad++ theme file."
        if (table.rows.isEmpty()) return "\"$file\" is not a Notepad++ theme file."
        return try {
            val taken = names().mapTo(HashSet()) { it.lowercase() }
            val name = (sequenceOf(wanted) + generateSequence(2) { it + 1 }.map { "$wanted ($it)" }).first { it.lowercase() !in taken }
            replaceFile(File(themes!!.apply { mkdirs() }, "$name.xml"), xml.toByteArray())
            imported++
            "The theme was added as \"$name\". Choose it in Settings > Appearance." +
                table.warnings.size.let { if (it == 0) "" else " $it of its entries could not be read." }
        } catch (_: IOException) {
            "The theme could not be saved."
        }
    }

    private fun userLanguages(): List<UserLanguage> {
        languages?.takeIf(File::exists)?.let { file ->
            // A file that cannot be read now may be all right next time, so only a damaged one is set aside.
            val stored = try { file.readText() } catch (_: IOException) { null }
            if (stored != null) {
                UserLanguages.read(stored).getOrNull()?.let { return it.toList() }
                file.renameTo(generateSequence(1) { it + 1 }.map { File(file.path + "-$it.kept") }.first { !it.exists() })
            }
        }
        return assets?.list("udl").orEmpty().mapNotNull { asset("udl/$it") }.flatMap { UserLanguages.read(it).getOrNull().orEmpty() }
    }

    /** Returns what is wrong, or null when it was saved. */
    fun saveLanguages(all: List<UserLanguage>): String? {
        for (one in all) if (UdlLexer.create(one).isFailure) return "\"${one.name}\" could not be used. Look at its comments and delimiters, a group has to be closed with ))."
        return try {
            languages?.let { file ->
                keepDamaged(file) { xml -> UserLanguages.read(xml).getOrNull()?.warnings?.isEmpty() == true }
                replaceFile(file.apply { parentFile?.mkdirs() }, UserLanguages.write(all).getOrThrow().toByteArray())
            }
            Languages.change(user = all.map(::Language))
            null
        } catch (_: Exception) {
            "The languages could not be saved."
        }
    }

    companion object {
        const val LIGHT = "stylers.model"
        const val DARK = "DarkModeDefault"
        private const val PINK = "Pink"
        private const val OLD_PINK = "Hello Kitty"
        fun standard(dark: Boolean) = if (dark) DARK else LIGHT
        fun label(name: String) = if (name == LIGHT) "Default (stylers.xml)" else name
    }
}
