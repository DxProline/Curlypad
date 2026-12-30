package com.dxproline.editor.utils

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.data.model.LineEnding
import com.dxproline.editor.ui.editor.DisplayRows
import com.dxproline.editor.ui.editor.LineIndex
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class TextDiffTest {
    private val pieces = listOf("", "x", "\n", "\r", "\r\n", "word", "a\nb\nc", "č🌲", "\t")

    /** What is taken over from the text before the edit must be the same as when everything is read again. */
    @Test fun indexEndingAndMarksAfterRandomEdits() {
        val random = Random(90)
        for (newline in listOf("\n", "\r\n", "\r")) {
            var text = (1..12_000).joinToString(newline) { "line $it" }
            val doc = Document("a", "Text", text)
            var index = LineIndex(text)
            var rows = DisplayRows(index, 7, tabSize = 4)
            repeat(400) {
                val from = random.nextInt(text.length + 1).let { at -> if (random.nextInt(4) == 0) maxOf(0, LineBreaks.start(text, at) - random.nextInt(3)) else at }
                val to = minOf(text.length, from + if (random.nextBoolean()) 0 else random.nextInt(12))
                val piece = pieces.random(random)
                val next = text.replaceRange(from, to, piece)
                index = index.updated(next)
                val full = LineIndex(next)
                rows = DisplayRows(index, 7, tabSize = 4, before = rows)
                assertArrayEquals(DisplayRows(full, 7, tabSize = 4).let { all -> IntArray(all.size) { all.start(it) } }, IntArray(rows.size) { rows.start(it) })
                assertArrayEquals(full.starts, index.starts)
                assertEquals(full.widest, index.widest)
                assertEquals(full.bytesTo(next.length), index.bytesTo(next.length))
                val before = lineEdit(StringBuilder(text).toString(), next, from)
                val after = lineEdit(text, next, from)
                assertEquals(listOf(before.first, before.oldLast, before.newLast), listOf(after.first, after.oldLast, after.newLast))
                doc.lineEnding
                doc.edit(TextFieldValue(next, TextRange(minOf(from + piece.length, next.length))))
                assertEquals(LineEnding.detect(next), doc.lineEnding)
                text = next
            }
        }
    }
}
