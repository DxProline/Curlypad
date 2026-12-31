package com.dxproline.editor.functionlist

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class XmlNames212Test {
    @Test fun literalMarkup() {
        assertTrue(Outline.of("""<a><![CDATA[<a id="x"/>]]></a>""","xml")!!.entries.isEmpty())
    }

    @Test fun quotedNamesAndLiteralMarkup() {
        val r = Random(21204)
        fun names(xml: String) = Outline.of(xml,"xml")!!.entries.map { it.name }
        assertEquals(listOf("'"),names("""<a id="'"/>"""))
        repeat(150) {
            val q = if (r.nextBoolean()) "'" else "\""
            val other = if (q == "'") "\"" else "'"
            val name = "n" + r.nextInt() + other + ">"
            val item = "<a name=" + q + name + q + "/>"
            val xml = "<r><!--" + item + "--><![CDATA[" + item + "]]>" + item + "</r>"
            assertEquals(listOf(name),names(xml))
            assertEquals(xml.lastIndexOf(name),Outline.of(xml,"xml")!!.entries.single().offset)
        }
    }
}
