package com.dxproline.editor.xml

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

internal object SafeXml {
    private const val LIMIT = 8 * 1024 * 1024

    fun parse(xml: String): Document {
        require(xml.length <= LIMIT && xml.count { it == '<' } <= 150000)
        require("<!DOCTYPE" !in xml && "<!ENTITY" !in xml && '\u0000' !in xml)
        val clean = xml.removePrefix("\uFEFF")
        if (clean.startsWith("<?xml ")) {
            val header = clean.substringBefore("?>")
            require(header.length < 512)
            val enc = Regex("""encoding\s*=\s*['"]([^'"]+)""").find(header)?.groupValues?.get(1)
            require(enc == null || enc.equals("UTF-8", true))
        }
        val factory = DocumentBuilderFactory.newInstance()
        factory.isExpandEntityReferences = false
        factory.isValidating = false
        for ((key, value) in listOf(
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
            "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false
        )) try { factory.setFeature(key, value) } catch (_: Exception) { /* optional on Android */ }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> throw SAXException("External entity") }
        builder.setErrorHandler(object : DefaultHandler() {
            override fun error(e: SAXParseException) = throw e
            override fun fatalError(e: SAXParseException) = throw e
        })
        val bytes = clean.encodeToByteArray(throwOnInvalidSequence = true)
        val input = org.xml.sax.InputSource(ByteArrayInputStream(bytes)).apply { encoding = "UTF-8" }
        val doc = builder.parse(input)
        require(doc.doctype == null)
        var node: org.w3c.dom.Node = doc.documentElement
        var depth = 1
        while (true) {
            require(depth <= 64 && node.nodeType != org.w3c.dom.Node.ENTITY_REFERENCE_NODE)
            if (node.hasChildNodes()) {
                node = node.firstChild
                depth++
            } else {
                while (node.nextSibling == null) {
                    if (depth == 1) return doc
                    node = node.parentNode
                    depth--
                }
                node = node.nextSibling
            }
        }
    }

    fun render(doc: Document): String {
        val out = StringWriter()
        TransformerFactory.newInstance().newTransformer().transform(DOMSource(doc), StreamResult(out))
        return out.toString().also { parse(it) }
    }
}

internal fun Element.elements(tag: String? = null): List<Element> = buildList {
    var child = firstChild
    while (child != null) {
        if (child is Element && (tag == null || child.tagName == tag)) add(child)
        child = child.nextSibling
    }
}

internal fun Element.add(tag: String, vararg attrs: Pair<String, Any>): Element =
    ownerDocument.createElement(tag).also { e ->
        attrs.forEach { (k, v) -> e.setAttribute(k, v.toString()) }
        appendChild(e)
    }

internal fun Element.required(key: String) = getAttribute(key).also { require(it.isNotEmpty()) { key } }
internal fun <T> xmlResult(read: () -> T): Result<T> = try {
    Result.success(read())
} catch (e: Exception) {
    Result.failure(e)
} catch (_: StackOverflowError) {
    Result.failure(IllegalArgumentException("XML depth"))
}

data class XmlWarning(val path: String, val reason: String)
class XmlItems<T>(val items: List<T>, val warnings: List<XmlWarning>) : AbstractList<T>() {
    override val size get() = items.size
    override fun get(index: Int) = items[index]
}

internal class Diagnostics {
    val warnings = ArrayList<XmlWarning>()
    fun warn(path: String, reason: String = "Unsupported element") { warnings += XmlWarning(path,reason) }
    fun <T> item(path: String, parse: () -> T): T? = try {
        parse()
    } catch (e: Exception) {
        warn(path, e.message?.take(160) ?: e.javaClass.simpleName)
        null
    }
    fun children(parent: Element, path: String, vararg tags: String, read: (Element,String) -> Unit) {
        parent.elements().forEachIndexed { i,e ->
            val at = "$path/"+e.tagName+"["+(i+1)+"]"+e.getAttribute("name").take(80)
            if (e.tagName !in tags) warn(at) else item(at) { read(e,at) }
        }
    }
}
