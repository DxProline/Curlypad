package com.dxproline.editor.redact

import com.dxproline.editor.search.Found
import com.dxproline.editor.search.Selection
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class RedactionTest {
    @Test fun reversedSelection() {
        val s = "ař😀 \t\r\nč\nx\rb"
        val plan = Redaction.plan(s,Selection(s.length-1,1))
        assertEquals("a████\r\n█\n█\rb",plan.text)
        assertEquals(Selection(plan.text.length-1,1),plan.selection)
        assertEquals(1,plan.replaced)
    }
    @Test fun shiftAndCombining() {
        val plan = Redaction.plan("A\u0301😀",Selection(0,4),true)
        assertEquals("●●●",plan.text)
        assertEquals(Selection(0,3),plan.selection)
    }
    @Test fun unchanged() {
        for (s in listOf("","\r\n","\r█\n")) assertSame(s,Redaction.plan(s,Selection(0,s.length)).text)
        assertEquals(0,Redaction.plan("xyz",Selection(2)).replaced)
        assertNull(CharacterRange.find("",Selection(0)))
    }
    /** A selection that cuts a character in half counts as if it held all of it. */
    @Test fun halvesOfCharacters() {
        assertEquals("a█b",Redaction.plan("a😀b",Selection(1,2)).text)
        assertEquals("a█b",Redaction.plan("a😀b",Selection(3,2)).text)
        assertEquals(Selection(2,1),Redaction.plan("a😀b",Selection(3,2)).selection)
        assertEquals(Found(3,4),CharacterRange.find("a😀b",Selection(2),98..98))
        assertEquals(Found(0,1),CharacterRange.find("a😀b",Selection(2),97..97,backwards=true))
    }
    @Test fun bounds() {
        val s = "\u0000\u007f\u0080ÿř😀"
        assertEquals(Found(0,1),CharacterRange.find(s,Selection(0),CharacterRange.ASCII))
        assertEquals(Found(2,3),CharacterRange.find(s,Selection(0)))
        assertEquals(Found(3,4),CharacterRange.find(s,Selection(s.length),backwards=true))
        assertEquals(Found(5,7),CharacterRange.find(s,Selection(5),CharacterRange.UNICODE_NON_ASCII))
        assertEquals(Found(3,4),CharacterRange.find(s,Selection(0),CharacterRange.decimal("255","255")))
    }
    @Test fun directions() {
        val s = "abc😀b"
        assertEquals(Found(5,6),CharacterRange.find(s,Selection(2,1),98..98))
        assertEquals(Found(5,6,true),CharacterRange.find(s,Selection(2,1),98..98,true))
        assertEquals(Found(1,2,true),CharacterRange.find(s,Selection(5,6),98..98))
        assertNull(CharacterRange.find(s,Selection(6),98..98,wrap=false))
        assertNull(CharacterRange.find(s,Selection(0),98..98, backwards = true, wrap = false))
    }
    @Test fun decimalValidation() {
        for ((a,b) in listOf("-1" to "1","5" to "4","x" to "x","0" to "256","" to "1"))
            assertTrue(runCatching { CharacterRange.decimal(a,b) }.isFailure)
    }
    @Test fun bytes() {
        for (s in listOf("ř","ž","€","😀")) for (v in s.toByteArray()) {
            val byte = v.toInt() and 255
            assertEquals(Found(1,s.length+1),CharacterRange.find("a$s",Selection(0),byte..byte,
                mode=CharacterRange.UnitMode.UTF8_BYTES))
        }
    }
    @Test fun large() {
        val s = "ř😀\r\n".repeat(89999)+"z"
        assertEquals(s.lastIndex,CharacterRange.find(s,Selection(0),122..122)!!.start)
        assertEquals("██\r\n".repeat(89999)+"█",Redaction.plan(s,Selection(0,s.length)).text)
    }
}
