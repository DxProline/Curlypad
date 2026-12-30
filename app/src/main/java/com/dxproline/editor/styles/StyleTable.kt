package com.dxproline.editor.styles

import com.dxproline.editor.syntax.TokenStyle
import com.dxproline.editor.xml.*
import org.w3c.dom.Element

/** One style. Null [lexer] = a global one. Colors are RGB without alpha, what is null was not given. */
data class StyleRow(
    val lexer: String?, val name: String, val id: Int, val foreground: Int? = null, val background: Int? = null,
    val fontStyle: Int? = null, val colorStyle: Int? = null, val font: String? = null, val size: Int? = null,
    /** Words that the user has added to those of the language. */
    val words: String = "",
) {
    val bold get() = (fontStyle ?: 0) and 1 != 0
    val italic get() = (fontStyle ?: 0) and 2 != 0
    val underline get() = (fontStyle ?: 0) and 4 != 0
    val activeForeground get() = foreground.takeIf { (colorStyle ?: 3) and 1 != 0 }
    val activeBackground get() = background.takeIf { (colorStyle ?: 3) and 2 != 0 }

    /** A new color is shown, the other one stays hidden when it was. */
    fun withForeground(color: Int) = copy(foreground = color, colorStyle = colorStyle?.let { it or 1 })
    fun withBackground(color: Int) = copy(background = color, colorStyle = colorStyle?.let { it or 2 })
    /** The words as they are stored, with one space between them. */
    fun tidy() = copy(words = words.split(Regex("\\s+")).filter(String::isNotEmpty).joinToString(" "))
}

/** A theme of Notepad++: stylers.xml or a file from the folder themes. */
class StyleTable(val rows: List<StyleRow>, /** Extensions the user has added to a language. */ val extensions: Map<String, String> = emptyMap(),
                 val warnings: List<XmlWarning> = emptyList()) {
    private val byName = rows.groupBy { it.lexer to it.name }
    private val byId = rows.groupBy { it.lexer to it.id }
    private val lexers = rows.mapTo(HashSet()) { it.lexer }
    fun named(lexer: String?, name: String) = byName[lexer to name].orEmpty()
    fun numbered(lexer: String?, id: Int) = byId[lexer to id].orEmpty()
    fun has(lexer: String?) = lexer in lexers

    fun write(): Result<String> = xmlResult {
        val doc = SafeXml.parse("<NotepadPlus><LexerStyles/><GlobalStyles/></NotepadPlus>")
        val (lexers, globals) = doc.documentElement.elements()
        fun Element.row(tag: String, row: StyleRow) {
            val e = add(tag, "name" to row.name, "styleID" to row.id)
            fun put(key: String, value: String?) { if (value != null) e.setAttribute(key, value) }
            put("fgColor", row.foreground?.let(::hex))
            put("bgColor", row.background?.let(::hex))
            put("fontName", row.font)
            put("fontStyle", row.fontStyle?.toString())
            put("fontSize", row.size?.toString())
            put("colorStyle", row.colorStyle?.toString())
            if (row.words.isNotEmpty()) e.textContent = row.words
        }
        for (name in (rows.mapNotNull { it.lexer } + extensions.keys).distinct()) {
            val lexer = lexers.add("LexerType", "name" to name, "ext" to extensions[name].orEmpty())
            rows.filter { it.lexer == name }.forEach { lexer.row("WordsStyle", it) }
        }
        rows.filter { it.lexer == null }.forEach { globals.row("WidgetStyle", it) }
        SafeXml.render(doc).also { require(read(it).getOrThrow().rows.toSet() == rows.toSet()) }
    }

    companion object {
        fun hex(color: Int) = "%06X".format(java.util.Locale.ROOT, color)

        fun read(xml: String): Result<StyleTable> = xmlResult {
            val root = SafeXml.parse(xml).documentElement
            require(root.tagName == "NotepadPlus")
            val rows = mutableListOf<StyleRow>()
            val extensions = HashMap<String, String>()
            val d = Diagnostics()
            d.children(root, "NotepadPlus", "LexerStyles", "GlobalStyles") { section, path ->
                if (section.tagName == "LexerStyles") d.children(section, path, "LexerType") { lexer, at ->
                    val name = lexer.required("name")
                    lexer.getAttribute("ext").trim().let { if (it.isNotEmpty()) extensions[name] = it }
                    d.children(lexer, at, "WordsStyle") { word, _ -> rows += parse(word, name) }
                } else d.children(section, path, "WidgetStyle") { widget, _ -> rows += parse(widget, null) }
            }
            StyleTable(rows, extensions, d.warnings.toList())
        }

        private fun parse(e: Element, lang: String?): StyleRow {
            fun optional(k: String) = e.getAttribute(k).trim().ifEmpty { null }
            fun color(k: String) = optional(k)?.let {
                require(it.length == 6 && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' }) { k }
                it.toInt(16)
            }
            fun number(k: String) = optional(k)?.toInt()?.also { require(it >= 0) { k } }
            return StyleRow(lang, e.required("name"), e.required("styleID").toInt(), color("fgColor"), color("bgColor"), number("fontStyle"), number("colorStyle"),
                optional("fontName"), number("fontSize")?.coerceIn(5, 28), e.textContent.orEmpty().split(Regex("\\s+")).filter(String::isNotEmpty).joinToString(" "))
        }
    }
}

/** Parts of the look that one style gives to everything, the boxes "Enable global ..." of the Style Configurator. */
enum class Override { FOREGROUND, BACKGROUND, BOLD, ITALIC, UNDERLINE, SIZE }

/**
 * The look of one mode, light or dark. What the user has changed goes before the theme. Without a [theme] everything
 * else looks as Notepad++ does after the installation, those colors are built into the app.
 */
class Theme(val theme: StyleTable?, val own: StyleTable, private val ids: StyleTable?, dark: Boolean, val global: Set<Override> = emptySet()) {
    private val overriding = row(null, "Global override")

    fun row(lexer: String?, name: String): StyleRow? = own.named(lexer, name).firstOrNull() ?: themed(lexer, name)

    /** A style of the theme, without the changes of the user. */
    fun themed(lexer: String?, name: String): StyleRow? = theme?.let { table ->
        val lang = when (lexer) { "json5" -> "json"; "jsp" -> "html"; else -> lexer }
        // Notepad++ goes by the number. Names in older themes differ.
        table.named(lang, name).firstOrNull() ?: if (lang == null) null else ids?.named(lang, name)?.firstOrNull()?.let { table.numbered(lang, it.id).firstOrNull() }
    }

    val ink = overriding?.activeForeground?.takeIf { Override.FOREGROUND in global } ?: row(null, "Default Style")?.activeForeground ?: if (dark) 0xDCDCCC else 0
    val paper = overriding?.activeBackground?.takeIf { Override.BACKGROUND in global } ?: row(null, "Default Style")?.activeBackground ?: if (dark) 0x3F3F3F else 0xFFFFFF
    val size = (if (Override.SIZE in global) overriding?.size else null) ?: row(null, "Default Style")?.size ?: 10

    /** Color, background and the bits of the font for a style of a language. The arguments are the built-in ones. */
    fun look(lexer: String, name: String, color: Int, background: Int?, font: Int): Triple<Int, Int?, Int> {
        val row = row(lexer, name)
        var (ink, paper, bits) = when {
            row != null -> Triple(row.activeForeground?.takeIf { it != this.ink } ?: TokenStyle.PLAIN, row.activeBackground?.takeIf { it != this.paper }, row.fontStyle ?: 0)
            // Notepad++ writes a language that the theme does not know as a plain text.
            theme != null -> Triple(TokenStyle.PLAIN, null, 0)
            else -> Triple(color, background, font)
        }
        if (Override.FOREGROUND in global) ink = TokenStyle.PLAIN
        if (Override.BACKGROUND in global) paper = null
        for ((part, bit) in listOf(Override.BOLD to 1, Override.ITALIC to 2, Override.UNDERLINE to 4))
            if (part in global) bits = bits and bit.inv() or ((overriding?.fontStyle ?: 0) and bit)
        return Triple(ink, paper, bits)
    }
}
