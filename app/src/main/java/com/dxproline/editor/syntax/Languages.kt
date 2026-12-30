package com.dxproline.editor.syntax

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dxproline.editor.styles.Theme
import com.dxproline.editor.udl.UdlLexer
import com.dxproline.editor.udl.UserLanguage

/** One look of a token, also in the dark mode. A background is null for the usual one of the editor. */
class TokenStyle(
    val name: String, val color: Int, val background: Int?, val bold: Boolean, val italic: Boolean,
    val darkColor: Int = PLAIN, val darkBackground: Int? = null, val underline: Boolean = false,
    /** 1 bold, 2 italic, 4 underlined. */
    val darkFont: Int = (if (bold) 1 else 0) + (if (italic) 2 else 0) + if (underline) 4 else 0,
) {
    val font get() = (if (bold) 1 else 0) + (if (italic) 2 else 0) + if (underline) 4 else 0
    /** The color is the usual one of the editor. */
    companion object { const val PLAIN = -1 }
}

/** The looks set by the user. Null for what is built into the app. */
class Looks(val light: Theme? = null, val dark: Theme? = null) {
    /** Extensions and words belong to the theme too. Those of both modes count, a change of the mode does not take them away. */
    private val own = listOfNotNull(light?.own, dark?.own)
    fun extensions(language: String) = own.flatMap { it.extensions[language].orEmpty().split(' ') }.filter(String::isNotEmpty).distinct()
    fun words(language: String, style: String) = own.flatMap { it.named(language, style).firstOrNull()?.words.orEmpty().split(' ') }.filter(String::isNotEmpty).distinct()
}

/** A language of Notepad++. The rules come from its langs.model.xml and stylers.model.xml. */
class Language private constructor(
    val id: String, val menu: String, val description: String, val extensions: List<String>, private val looks: Looks, /** Defined by the user. */ val user: UserLanguage?,
) {
    constructor(id: String, menu: String, description: String, extensions: List<String>, looks: Looks = Looks()) : this(id, menu, description, extensions, looks, null)
    constructor(user: UserLanguage) : this(USER + user.name, user.name, "User Defined language file - " + user.name, user.extensions.map(String::lowercase), Looks(), user)

    private val rules by lazy { Rules.parse(if (user != null) "" else Languages.read(id), id, looks) }
    /** The styles in the order of Notepad++. */
    val allStyles: Collection<TokenStyle> get() = rules.styles.values
    fun wordsOf(style: String): String? = rules.words.firstOrNull { it.second.name == style }?.first
    private val styles get() = rules.styles

    /** The first existing style. The names of the same thing differ from language to language. */
    fun style(vararg names: String): TokenStyle? = names.firstNotNullOfOrNull(styles::get)

    /** Word lists with their styles, in the order of importance. */
    val words get() = rules.words
    fun list(name: String) = rules.lists[name].orEmpty()

    /** Shared by all tabs. It keeps no state of a document. */
    val lexer: Lexer? by lazy { if (user != null) UdlLexer.create(user).getOrNull() else lexerOf(this) }

    override fun toString() = id

    companion object { const val USER = "udl:" }
}

private class Rules(
    val styles: Map<String, TokenStyle>, val lists: Map<String, Set<String>>, val words: List<Pair<String, TokenStyle>>,
) {
    companion object {
        fun parse(source: String, language: String, looks: Looks): Rules {
            val styles = LinkedHashMap<String, TokenStyle>()
            val words = mutableListOf<Pair<String, TokenStyle>>()
            val lists = mutableMapOf<String, Set<String>>()
            for (line in source.lineSequence()) {
                if ('|' in line) {
                    val part = line.split('|')
                    val font = part[3].toInt()
                    fun look(theme: Theme?, color: Int, background: Int?) = theme?.look(language, part[0], color, background, font) ?: Triple(color, background, font)
                    val (light, lightPaper, bits) = look(looks.light, part[1].toInt(16).let { if (it == 0) TokenStyle.PLAIN else it }, part[2].takeIf(String::isNotEmpty)?.toInt(16))
                    val (night, nightPaper, nightBits) = look(looks.dark, part[4].toInt(16).let { if (it == 0xDCDCCC) TokenStyle.PLAIN else it }, part.getOrNull(5)?.takeIf(String::isNotEmpty)?.toInt(16))
                    val style = TokenStyle(part[0], light, lightPaper, bits and 1 != 0, bits and 2 != 0, night, nightPaper, bits and 4 != 0, nightBits)
                    styles[style.name] = style
                    part.getOrNull(6)?.let { words += it to style }
                } else if (line.isNotEmpty()) {
                    lists[line.substringBefore(' ')] = line.substringAfter(' ').split(' ').toHashSet()
                }
            }
            for ((list, style) in words) looks.words(language, style.name).let { if (it.isNotEmpty()) lists[list] = lists[list].orEmpty() + it }
            return Rules(styles, lists, words)
        }
    }
}

object Languages {
    internal fun read(name: String) = checkNotNull(javaClass.getResourceAsStream("/syntax/$name.txt")) { name }
        .use { it.readBytes().decodeToString() }

    /** An own language that nobody has defined yet. */
    const val UNDEFINED = "User-Defined"

    /** Everything known about languages at one moment. A change of the looks makes a new one, so nothing old is mixed with it. */
    private class Table(val looks: Looks, val user: List<Language>) {
        val all: List<Language> = read("index").lineSequence().filter(String::isNotEmpty).map { line ->
            val (id, menu, description, extensions) = line.split('|')
            Language(id, menu, description, looks.extensions(id) + extensions.split(' ').filter(String::isNotEmpty), looks)
        }.toList()
        private val undefined = Language(UserLanguage.empty(UNDEFINED))
        val byId = (all + undefined + user).associateBy(Language::id)
        val byMenu = (listOf(undefined) + user + all.filter { it.menu.isNotEmpty() }).associateBy(Language::menu)
        /** Own extensions go before those of Notepad++, those of own languages before all. */
        val byExtension = buildMap {
            for (language in all) for (extension in looks.extensions(language.id)) putIfAbsent(extension.lowercase(), language)
            for (language in all) for (extension in language.extensions) putIfAbsent(extension, language)
        }
        val byUser = user.flatMap { language -> language.extensions.map { it to language } }.groupBy({ it.first }, { it.second })
    }
    private var table by mutableStateOf(Table(Looks(), emptyList()))

    val all: List<Language> get() = table.all
    val user: List<Language> get() = table.user
    val looks: Looks get() = table.looks
    fun change(looks: Looks = table.looks, user: List<Language> = table.user) { table = Table(looks, user) }
    /** Which of two languages with the same extension is wanted. */
    @Volatile var inDark = false

    val normal get() = table.byId.getValue("normal")

    /** Older sessions stored the names Text, HTML, Python and JSON. */
    operator fun get(id: String): Language = table.let { it.byId[id] ?: it.byId[id.lowercase()] ?: normal }
    fun ofMenu(label: String): Language? = table.byMenu[label]

    /** Buffer::setFileName and FileManager::detectLanguageFromTextBeginning in Notepad++. */
    fun detect(name: String, text: String = ""): Language {
        val special = when (name.lowercase()) {
            "makefile", "gnumakefile" -> "makefile"
            "cmakelists.txt" -> "cmake"
            "sconstruct", "sconscript", "wscript" -> "python"
            "rakefile", "vagrantfile" -> "ruby"
            "crontab", "pkgbuild", "apkbuild" -> "bash"
            else -> null
        }
        if (special != null) return get(special)
        val extension = if ('.' in name) name.substringAfterLast('.').lowercase() else ""
        table.byUser[extension]?.let { same -> return same.firstOrNull { it.user!!.dark == inDark } ?: same.first() }
        val known = table.byExtension[extension]
        return if (known == null || known === normal) ofBeginning(text) else known
    }

    private fun ofBeginning(text: String): Language {
        val from = text.indices.firstOrNull { text[it] !in " \t\r\n\uFEFF" } ?: return normal
        val line = text.substring(from, minOf(text.length, from + 40)).substringBefore('\n').substringBefore('\r')
        val id = if (line.startsWith("#!")) when {
            "sh" in line -> "bash"
            "python" in line -> "python"
            "perl" in line -> "perl"
            "php" in line -> "php"
            "ruby" in line -> "ruby"
            "node" in line -> "javascript.js"
            else -> null
        } else when {
            line.startsWith("<?xml") -> "xml"
            line.startsWith("<?php") -> "php"
            line.startsWith("<html") || line.startsWith("<!DOCTYPE html") -> "html"
            line.startsWith("<?") -> "php"
            else -> null
        }
        return if (id == null) normal else get(id)
    }
}
