package com.dxproline.editor.ui.editor

import com.dxproline.editor.utils.commonEnd
import com.dxproline.editor.utils.commonStart
import com.dxproline.editor.utils.lineEdit
import com.dxproline.editor.utils.samePart
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class LongLinesTest {
    @Test fun rangesAndMarks() {
        val r = Random(2211)
        val base = "ž".repeat(170_000)
        for (i in listOf(0, 16383, 16384, 16385, 90000, base.lastIndex)) {
            val next = base.replaceRange(i, i + 1, "x")
            assertEquals(i, commonStart(base, next))
            assertEquals(base.length - i - 1, commonEnd(base, next, i))
            assertTrue(samePart(base, 0, next, 0, i))
            assertFalse(samePart(base, 0, next, 0, i + 1))
        }
        repeat(500) {
            val n = r.nextInt(70)
            val sep = listOf("\n", "\r\n", "\r").random(r)
            val s = ("z" + sep).repeat(n) + "a".repeat(100) + sep + "tail"
            val at = n * (1 + sep.length) + r.nextInt(100)
            val edit = lineEdit(s, s.replaceRange(at, at, "a"), at)
            assertEquals(listOf(n,n,n),listOf(edit.first,edit.oldLast,edit.newLast))
            assertEquals(setOf(n),edit.mark(emptySet()))
        }
        assertEquals(2, lineEdit("a\n\nb", "a\n\n\nb", 2).first)
    }
}
