package com.dxproline.editor.autocomplete

import com.dxproline.editor.xml.Diagnostics
import com.dxproline.editor.xml.elements
import com.dxproline.editor.xml.required
import com.dxproline.editor.xml.SafeXml
import com.dxproline.editor.xml.XmlItems
import com.dxproline.editor.xml.xmlResult

import org.w3c.dom.Element

data class Environment(val ignoreCase: Boolean = false, val open: Char = '(', val close: Char = ')',
                       val separator: Char = ',', val terminal: Char? = null, val extra: String = "") {
    init {
        val special = listOfNotNull(open,close,separator,terminal)
        require(special.distinct().size == special.size && special.none { it.isSurrogate() })
        require(extra.length <= 1024)
    }
}
data class Signature(val returnType: String, val description: String, val parameters: List<String>,
                     val incomplete: Boolean = false)
data class Keyword(val name: String, val function: Boolean, val signatures: List<Signature>)
data class Dictionary(val language: String, val environment: Environment, val words: List<Keyword>)

object CompletionXml {
    private fun flag(e: Element, key: String) = when (e.getAttribute(key).lowercase()) {
        "yes","true","1" -> true
        "no","false","0","" -> false
        else -> error("Invalid $key")
    }

    private fun environment(e: Element): Environment {
        fun one(key: String) = e.getAttribute(key).takeIf { it.isNotEmpty() }?.single()
        return Environment(flag(e,"ignoreCase"),one("startFunc") ?: '(',one("stopFunc") ?: ')',
            one("paramSeparator") ?: ',',one("terminal"),e.getAttribute("additionalWordChar"))
    }

    private fun keyword(e: Element, path: String, d: Diagnostics): Keyword {
        val name = e.required("name")
        require(name.isNotBlank())
        val function = flag(e,"func")
        val signatures = mutableListOf<Signature>()
        d.children(e,path,"Overload") { overload,at ->
            val before = d.warnings.size
            val params = mutableListOf<String>()
            d.children(overload,at,"Param") { p,_ ->
                require(p.elements().isEmpty())
                params += p.required("name").also { require(it.isNotBlank()) }
            }
            signatures += Signature(overload.getAttribute("retVal"),overload.getAttribute("descr"),
                params.toList(),before != d.warnings.size)
        }
        return Keyword(name,function || signatures.isNotEmpty(),signatures.toList())
    }

    fun read(xml: String, fallbackLanguage: String = ""): Result<XmlItems<Dictionary>> = xmlResult {
        val root = SafeXml.parse(xml).documentElement
        require(root.tagName == "NotepadPlus")
        val result = mutableListOf<Dictionary>()
        val d = Diagnostics()
        d.children(root,"NotepadPlus","AutoComplete") { section,path ->
            var env: Environment? = null
            val words = mutableListOf<Keyword>()
            d.children(section,path,"Environment","KeyWord") { e,at ->
                if (e.tagName == "Environment") {
                    require(env == null) { "Duplicate environment" }
                    env = environment(e)
                } else words += keyword(e,at,d)
            }
            result += Dictionary(section.getAttribute("language").ifBlank { fallbackLanguage },
                env ?: Environment(),words.toList())
        }
        XmlItems(result.toList(),d.warnings.toList())
    }
}
