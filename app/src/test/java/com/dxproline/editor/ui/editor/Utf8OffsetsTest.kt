package com.dxproline.editor.ui.editor

import com.dxproline.editor.utils.utf8Length
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class Utf8OffsetsTest {
    @Test fun bytesAfterEdits() {
        val r = Random(5011)
        var s = ("č".repeat(4095) + "🌲\r\n" + "漢\n".repeat(300)).repeat(4)
        var lines = LineIndex(s)
        val inserts = listOf("", "X", "🌲", "\uD83C", "\uDF32", "\r", "\n", "ě".repeat(4097))
        repeat(140) { n ->
            assertEquals(utf8Length(s), lines.bytesTo(s.length))
            val at = when (n % 5) { 0 -> 4096; 1 -> 0; 2 -> s.length; else -> r.nextInt(s.length + 1) }
            s = s.replaceRange(at, minOf(s.length, at + r.nextInt(8)), inserts.random(r))
            lines = lines.updated(s)
            for (p in listOf(at - 1, at, at + 1, 4095, 4096, 4097, r.nextInt(s.length), s.length))
                if (p in 0..s.length) assertEquals("$n at $p", utf8Length(s, 0, p), lines.bytesTo(p))
        }
        assertEquals(0, lines.updated("").bytesTo(0))
    }
}
