package com.dxproline.editor.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.utils.position
import com.dxproline.editor.utils.utf8Length
import org.junit.Assert.*
import org.junit.Test
import kotlin.system.measureNanoTime

/**
 * Reproducible host comparison. Includes model edit, status calculations, text transformation
 * and row indexing. Does not include Android layout, drawing, keyboard, disk or frame scheduling.
 * Assert the amount of work passed to layout, never a timing threshold on a shared machine.
 */
class ViewportWorkTest {
    private data class Work(val width: Int, val lines: Int, val line: Int, val bytes: Int, val pos: Int, val drawn: Int)

    // Reference loops from 45c6071: EditorArea.widestLine, TextRows, EditorScreen and ClassicStatus.
    private fun original(text: String, cursor: Int): Work {
        var widest = 0
        var columns = 0
        for (c in text) when (c) {
            '\n' -> { widest = maxOf(widest, columns); columns = 0 }
            '\t' -> columns += 8
            else -> columns += if (c.code < 0x530) 1 else 2
        }
        val part = AnnotatedString(text)
        val starts = IntArray(text.count { it == '\n' } + 1)
        var line = 0
        text.forEachIndexed { i, c -> if (c == '\n') starts[++line] = i + 1 }
        val current = position(text, cursor).first
        check(starts[current - 1] <= cursor)
        return Work(maxOf(widest, columns), text.count { it == '\n' } + 1, current,
            utf8Length(text), utf8Length(text, 0, cursor), part.length)
    }

    private fun virtual(previous: LineIndex, text: String, cursor: Int): Work {
        val index = previous.updated(text)
        val rows = DisplayRows(index)
        val line = index.lineAt(cursor)
        val slice = rows.slice(rows.window((line - 12) * 24, 600, 24))
        val part = slice.transform().filter(AnnotatedString(text)).text
        return Work(index.widest, index.lines, line + 1, index.bytesTo(text.length), index.bytesTo(cursor), part.length)
    }

    @Test fun compareTypingAndScrollWork() {
        for (n in listOf(1000, 5000, 20000, 90000)) {
            val text = (1..n).joinToString("\n") { "line $it" }
            val index = LineIndex(text)
            val at = index.starts[n / 2]
            val rows = DisplayRows(index)
            val doc = Document("test", "Text", text)
            doc.edit(doc.value.copy(selection = TextRange(at)))
            val times = Array(2) { mutableListOf<Long>() }
            val work = arrayOfNulls<Work>(2)
            val warmup = if (n <= 5000) 300 else 30
            repeat(warmup + 31) { round ->
                for (i in 0..1) {
                    val variant = (round + i) % 2
                    val ns = measureNanoTime {
                        val input = TextFieldValue(text.replaceRange(at, at, "7"), TextRange(at + 1))
                        check(doc.editFromField(input))
                        check(doc.lineEnding == com.dxproline.editor.data.model.LineEnding.LF)
                        work[variant] = if (variant == 0) original(doc.value.text, at + 1)
                            else virtual(index, doc.value.text, at + 1)
                    }
                    if (round >= warmup) times[variant].add(ns)
                    doc.undo()
                    check(doc.value.text == text)
                }
            }
            val before = work[0]!!
            val after = work[1]!!
            assertEquals(before.copy(drawn = after.drawn), after)
            val maxRows = (0..n - 25 step 13).maxOf { rows.window(it * 24, 600, 24).count() }
            assertTrue(maxRows <= 79)
            assertTrue(after.drawn < 1000)
            val us = times.map { it.sorted()[15] / 1000 }
            println("DxHost lines=$n median_us_before=" + us[0] + " after=" + us[1] +
                " chars_before=" + before.drawn + " after=" + after.drawn + " max_rows=$maxRows")
        }
    }

    @Test fun historyRestoresEveryStateExactly() {
        val random = java.util.Random(7)
        repeat(30) {
            val doc = Document("new 1", "Text", "a\r\nb\naab\n\n")
            fun state() = listOf(doc.value.text, doc.value.selection, doc.changes, doc.savedChanges)
            val states = mutableListOf(state())
            while (states.size < 90) {
                val old = doc.value.text
                val from = random.nextInt(old.length + 1)
                val to = minOf(old.length, from + random.nextInt(4))
                val piece = listOf("", "a", "aa", "\n", "\r\nb", "\uD83C\uDF32")[random.nextInt(6)]
                val next = old.replaceRange(from, to, piece)
                if (next == old) continue
                doc.edit(TextFieldValue(next, TextRange(from + piece.length)))
                states += state()
            }
            repeat(3) {
                for (i in states.indices.reversed().drop(1)) { doc.undo(); assertEquals(states[i], state()) }
                assertFalse(doc.canUndo)
                for (i in 1 until states.size) { doc.redo(); assertEquals(states[i], state()) }
                assertFalse(doc.canRedo)
            }
        }
    }

    @Test fun longFileKeepsAHundredSteps() {
        val text = (1..90000).joinToString("\r\n") { "line $it" }
        val doc = Document("a.txt", "Text", text)
        repeat(100) { doc.edit(TextFieldValue(doc.value.text.replaceRange(500_000, 500_000, "x"), TextRange(500_001))) }
        val typed = doc.value.text
        repeat(100) { doc.undo() }
        assertEquals(text, doc.value.text)
        assertFalse(doc.modified)
        repeat(100) { doc.redo() }
        assertEquals(typed, doc.value.text)
    }
}
