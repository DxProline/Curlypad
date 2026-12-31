package com.dxproline.editor.findinfiles

import com.dxproline.editor.search.SearchQuery
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class MaskCodePoint212Test {
    @Test fun exclusionAlsoProtectsSupplementaryCharacters() {
        var value = "a"
        val files = object : FileTree {
            override fun children(folder: String) = sequenceOf(Entry("1","😀"))
            override fun read(id: String, maxChars: Int) = value
            override fun replaceIfCurrent(id: String, text: String): Boolean {
                value = text
                return true
            }
        }
        FindInFiles(files,FileMasks("!?")).run("/",SearchQuery("a"),"b")
        assertEquals("a",value)
        val r = Random(21202)
        repeat(250) {
            val text = List(r.nextInt(1,8)) { listOf("💡","č","b","𐐷").random(r) }.joinToString("")
            val n = r.nextInt(1,8)
            val entry = Entry("1",text)
            assertEquals(text.codePointCount(0,text.length) == n,FileMasks("?".repeat(n)).accepts(entry))
            assertEquals(text.codePointCount(0,text.length) >= n,FileMasks("*" + "?".repeat(n)).accepts(entry))
        }
    }
}
