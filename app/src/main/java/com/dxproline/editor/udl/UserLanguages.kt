package com.dxproline.editor.udl

import com.dxproline.editor.xml.add
import com.dxproline.editor.xml.Diagnostics
import com.dxproline.editor.xml.elements
import com.dxproline.editor.xml.required
import com.dxproline.editor.xml.SafeXml
import com.dxproline.editor.xml.XmlItems
import com.dxproline.editor.xml.xmlResult

import com.dxproline.editor.syntax.TokenStyle
import org.w3c.dom.Element

data class UdlItem(val tag: String, val attrs: Map<String,String>, val text: String = "")
data class UserLanguage(val attrs: Map<String,String>, val settings: List<UdlItem>,
                        val lists: List<UdlItem>, val styles: List<UdlItem>) {
    val name get() = attrs.getValue("name")
    val extensions get() = attrs["ext"].orEmpty().split(' ').filter(String::isNotEmpty)
    fun keywords(key: String) = lists.firstOrNull { it.attrs["name"] == key }?.text.orEmpty()
    fun setting(tag: String, key: String) = settings.firstOrNull { it.tag == tag }?.attrs?.get(key).orEmpty()
    /** Notepad++ offers such a language only in the dark mode. */
    val dark get() = attrs["darkModeTheme"] == "yes"
    private fun item(style: String) = styles.firstOrNull { it.attrs["name"] == style }?.attrs.orEmpty()
    fun nesting(style: String) = item(style)["nesting"]?.toIntOrNull() ?: 0

    /** A part that is not set looks like the plain text of the editor. */
    fun look(style: String): TokenStyle {
        val item = item(style)
        val used = item["colorStyle"]?.toIntOrNull() ?: 3
        fun color(key: String, flag: Int) = item[key]?.takeIf { it.length == 6 && used and flag != 0 }?.toIntOrNull(16)
        val font = item["fontStyle"]?.toIntOrNull() ?: 0
        val ink = color("fgColor", 1)
        val paper = color("bgColor", 2)
        return TokenStyle(style, ink ?: TokenStyle.PLAIN, paper, font and 1 != 0, font and 2 != 0, ink ?: TokenStyle.PLAIN, paper, font and 4 != 0)
    }

    fun withKeywords(key: String, text: String) = copy(lists = lists.with("Keywords", key) { it.copy(text = text) })
    fun withSetting(tag: String, key: String, value: String) = copy(settings = (if (settings.any { it.tag == tag }) settings else settings + UdlItem(tag, emptyMap()))
        .map { if (it.tag == tag) it.copy(attrs = it.attrs + (key to value)) else it })
    fun withStyle(name: String, change: Map<String, String>) = copy(styles = styles.with("WordsStyle", name) { it.copy(attrs = it.attrs + change) })
    private fun List<UdlItem>.with(tag: String, name: String, change: (UdlItem) -> UdlItem) =
        (if (any { it.attrs["name"] == name }) this else this + UdlItem(tag, mapOf("name" to name))).map { if (it.attrs["name"] == name) change(it) else it }

    companion object {
        fun empty(name: String) = UserLanguage(mapOf("name" to name, "ext" to "", "udlVersion" to "2.1"),
            listOf(UdlItem("Global", mapOf("caseIgnored" to "no", "allowFoldOfComments" to "no", "foldCompact" to "no", "forcePureLC" to "0", "decimalSeparator" to "0")),
                UdlItem("Prefix", (1..8).associate { "Keywords$it" to "no" })),
            listOf("Comments", "Numbers, prefix1", "Numbers, prefix2", "Numbers, extras1", "Numbers, extras2", "Numbers, suffix1", "Numbers, suffix2", "Numbers, range",
                "Operators1", "Operators2", "Folders in code1, open", "Folders in code1, middle", "Folders in code1, close", "Folders in code2, open", "Folders in code2, middle",
                "Folders in code2, close", "Folders in comment, open", "Folders in comment, middle", "Folders in comment, close", "Keywords1", "Keywords2", "Keywords3",
                "Keywords4", "Keywords5", "Keywords6", "Keywords7", "Keywords8", "Delimiters").map { UdlItem("Keywords", mapOf("name" to it)) },
            STYLES.map { UdlItem("WordsStyle", mapOf("name" to it, "fgColor" to "000000", "bgColor" to "FFFFFF", "colorStyle" to "0", "fontName" to "", "fontStyle" to "0", "nesting" to "0")) })
        val STYLES = listOf("DEFAULT", "COMMENTS", "LINE COMMENTS", "NUMBERS") + (1..8).map { "KEYWORDS$it" } +
            listOf("OPERATORS", "FOLDER IN CODE1", "FOLDER IN CODE2", "FOLDER IN COMMENT") + (1..8).map { "DELIMITERS$it" }
    }
}

object UserLanguages {
    private fun attributes(e: Element) = (0 until e.attributes.length)
        .map(e.attributes::item).associate { it.nodeName to it.nodeValue }

    fun read(xml: String): Result<XmlItems<UserLanguage>> = xmlResult {
        val root = SafeXml.parse(xml).documentElement
        require(root.tagName == "NotepadPlus")
        val d = Diagnostics()
        val accepted = mutableListOf<UserLanguage>()
        d.children(root,"NotepadPlus","UserLang") { lang,path ->
            require(lang.required("name").isNotBlank())
            val sections = mutableMapOf<String,List<UdlItem>>()
            d.children(lang,path,"Settings","KeywordLists","Styles") { group,groupPath ->
                val key = group.tagName
                require(key !in sections && !group.hasAttributes())
                val tags = when (key) {
                    "Settings" -> arrayOf("Global","Prefix","TreatAsSymbol")
                    "KeywordLists" -> arrayOf("Keywords")
                    else -> arrayOf("WordsStyle")
                }
                val items = mutableListOf<UdlItem>()
                val seen = hashSetOf<String>()
                d.children(group,groupPath,*tags) { e,_ ->
                    require(e.elements().isEmpty())
                    val name = if (key == "Settings") e.tagName else e.required("name")
                    val attrs = attributes(e)
                    if (key == "Styles") {
                        for (attr in listOf("fgColor","bgColor")) {
                            val value = attrs[attr].orEmpty()
                            require(value.isEmpty() || value.matches(Regex("[0-9a-fA-F]{6}"))) { attr }
                        }
                        attrs["fontStyle"]?.takeIf { it.isNotEmpty() }?.let { require(it.toInt() >= 0) }
                    }
                    val body = e.textContent.orEmpty()
                    if (name == "Delimiters" || name == "Comments") udlSlots(body)
                    require(seen.add(name)) { "Duplicate $name" }
                    items += UdlItem(e.tagName,attrs,body)
                }
                sections[key] = items
            }
            accepted += UserLanguage(attributes(lang),sections.getValue("Settings"),
                sections.getValue("KeywordLists"),sections.getValue("Styles"))
        }
        XmlItems(accepted.toList(),d.warnings.toList())
    }

    fun write(languages: List<UserLanguage>): Result<String> = xmlResult {
        val doc = SafeXml.parse("<NotepadPlus/>")
        fun Element.child(name: String, attrs: Map<String,String>) = add(name).also { e ->
            attrs.forEach { (k,v) -> e.setAttribute(k,v) }
        }
        for ((attrs, settings, lists, styles) in languages) {
            val lang = doc.documentElement.child("UserLang",attrs)
            fun group(tag: String, items: List<UdlItem>) {
                val section = lang.add(tag)
                for ((name, values, content) in items) section.child(name,values).textContent = content
            }
            group("Settings",settings)
            group("KeywordLists",lists)
            group("Styles",styles)
        }
        SafeXml.render(doc).also { val check = read(it).getOrThrow(); require(check.warnings.isEmpty() && check.items == languages) }
    }
}
