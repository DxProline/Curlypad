package com.dxproline.editor.ui.editor

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.dp
import com.dxproline.editor.ui.theme.EolInk
import com.dxproline.editor.ui.theme.SpaceInk

/** Which characters without a look of their own are shown, View > Show Symbol. */
internal data class Signs(
    val spaces: Boolean = false, val lineEnds: Boolean = false, /** Unusual spaces and invisible marks. */ val nonPrinting: Boolean = false,
    /** Control characters and the line ends of Unicode. */ val controls: Boolean = false, val wrap: Boolean = false,
) {
    val any get() = spaces || lineEnds || nonPrinting || controls || wrap

    /** The short name shown in place of the character, or null. */
    fun label(c: Char): String? = when {
        c in ' '..'~' -> null
        controls && controlName(c) != null -> controlName(c)
        nonPrinting -> NonPrinting[c]
        else -> null
    }

    companion object {
        private val C0 = "NUL SOH STX ETX EOT ENQ ACK BEL BS HT LF VT FF CR SO SI DLE DC1 DC2 DC3 DC4 NAK SYN ETB CAN EM SUB ESC FS GS RS US".split(' ')
        private val C1 = ("PAD HOP BPH NBH IND NEL SSA ESA HTS HTJ VTS PLD PLU RI SS2 SS3 DCS PU1 PU2 STS CCH MW SPA EPA SOS SGCI SCI CSI ST OSC " +
            "PM APC").split(' ')

        fun controlName(c: Char): String? = when (c) {
            '\t', '\r', '\n' -> null
            in '\u0000'..'\u001F' -> C0[c.code]
            '\u007F' -> "DEL"
            in '\u0080'..'\u009F' -> C1[c.code - 0x80]
            '\u2028' -> "LS"
            '\u2029' -> "PS"
            else -> null
        }

        /** g_nonPrintingChars in ScintillaEditView.cpp. */
        val NonPrinting: Map<Char, String> = buildMap {
            fun range(first: Int, names: String) = names.split(' ').forEachIndexed { i, name -> put((first + i).toChar(), name) }
            range(0x00A0, "NBSP")
            range(0x00AD, "SHY")
            range(0x061C, "ALM")
            range(0x070F, "SAM")
            range(0x1680, "OSPM")
            range(0x180E, "MVS")
            range(0x2000, "NQSP MQSP ENSP EMSP 3/MSP 4/MSP 6/MSP FSP PSP THSP HSP ZWSP ZWNJ ZWJ LRM RLM")
            range(0x202A, "LRE RLE PDF LRO RLO NNBSP")
            range(0x205F, "MMSP WJ (FA) (IT) (IS) (IP)")
            range(0x2066, "LRI RLI FSI PDI ISS ASS IAFS AAFS NADS NODS")
            range(0x3000, "IDSP")
            range(0xFEFF, "ZWNBSP")
            range(0xFFF9, "IAA IAS IAT")
        }
    }
}

/** Draws the signs under the text. Their places are measured once for a layout and only for the rows on the screen. */
internal class SignPainter(private val slice: TextSlice, private val index: LineIndex, private val signs: Signs,
                           private val measurer: TextMeasurer, style: TextStyle) {
    private class Sign(val kind: Char, val left: Float, val right: Float, val label: String = "")
    private val small = style.copy(fontSize = style.fontSize * 0.75f)
    private var measured: TextLayoutResult? = null
    private val rows = HashMap<Int, List<Sign>>()

    fun draw(scope: DrawScope, layout: TextLayoutResult, row: Int) {
        if (!signs.any) return
        if (measured !== layout) {
            measured = layout
            rows.clear()
        }
        val top = layout.getLineTop(row)
        val bottom = layout.getLineBottom(row)
        for (sign in rows.getOrPut(row) { measure(layout, row) }) scope.paint(sign, top, bottom)
    }

    private fun measure(layout: TextLayoutResult, row: Int): List<Sign> = buildList {
        val start = layout.getLineStart(row)
        val end = layout.getLineEnd(row, visibleEnd = false)
        var last = start
        var at = slice.transformedToOriginal(start)
        while (last < end) {
            val c = index.text.getOrNull(at) ?: break
            if (slice.originalToTransformed(at) != last) break
            val label = signs.label(c)
            if (signs.spaces && (c == ' ' || c == '\t') || label != null) {
                val left = layout.getHorizontalPosition(last, true)
                val right = layout.getBoundingBox(last).right
                add(if (label != null) Sign('#', left, right, label) else Sign(c, left, right))
            } else if (c == '\n' || c == '\r') break
            at++
            last++
        }
        val line = index.lineAt(slice.transformedToOriginal(start))
        val ends = slice.transformedToOriginal(layout.getLineEnd(row)) >= index.end(line)
        // Spaces at the end of a row do not count into its width.
        val rightToLeft = layout.getParagraphDirection(start) == ResolvedTextDirection.Rtl
        val edge = when {
            rightToLeft -> layout.getLineLeft(row)
            at >= index.end(line) && last > start -> layout.getBoundingBox(last - 1).right
            else -> layout.getLineRight(row)
        }
        if (signs.wrap && !ends) add(Sign('w', if (rightToLeft) edge - measurer.measure("LF", small).size.width else edge, edge))
        if (signs.lineEnds && ends && line + 1 < index.lines) {
            var left = edge
            for (i in index.end(line) until index.starts[line + 1]) {
                val label = if (index.text[i] == '\r') "CR" else "LF"
                val width = measurer.measure(label, small).size.width * 1.5f
                if (rightToLeft) left -= width
                add(Sign('e', left, left, label))
                if (!rightToLeft) left += width
            }
        }
    }

    private fun DrawScope.paint(sign: Sign, top: Float, bottom: Float) {
        val middle = (top + bottom) / 2
        val thin = 1.dp.toPx()
        when (sign.kind) {
            ' ' -> drawCircle(SpaceInk, 1.2.dp.toPx(), Offset((sign.left + sign.right) / 2, middle))
            '\t' -> {
                val tip = sign.right - 2.dp.toPx()
                val wing = 3.dp.toPx()
                drawLine(SpaceInk, Offset(sign.left + 2.dp.toPx(), middle), Offset(tip, middle), thin)
                drawLine(SpaceInk, Offset(tip - wing, middle - wing), Offset(tip, middle), thin)
                drawLine(SpaceInk, Offset(tip - wing, middle + wing), Offset(tip, middle), thin)
            }
            'w' -> {
                val x = sign.left + 3.dp.toPx()
                val wing = 3.dp.toPx()
                drawPath(Path().apply {
                    moveTo(x + 2 * wing, middle - wing)
                    lineTo(x + 2 * wing, middle + wing / 2)
                    lineTo(x, middle + wing / 2)
                    moveTo(x + wing, middle - wing / 2)
                    lineTo(x, middle + wing / 2)
                    lineTo(x + wing, middle + 1.5f * wing)
                }, SpaceInk, style = Stroke(thin))
            }
            else -> {
                val text = measurer.measure(sign.label, small.copy(color = if (sign.kind == 'e') EolInk else SpaceInk))
                val pad = 1.dp.toPx()
                val width = if (sign.kind == 'e') text.size.width + 2 * pad else sign.right - sign.left - pad
                val left = sign.left + if (sign.kind == 'e') 2 * pad else pad / 2
                drawRoundRect(if (sign.kind == 'e') EolInk else SpaceInk, Offset(left, middle - text.size.height / 2f), Size(width, text.size.height.toFloat()),
                    CornerRadius(2.dp.toPx()), Stroke(thin))
                drawText(text, topLeft = Offset(left + (width - text.size.width) / 2, middle - text.size.height / 2f))
            }
        }
    }
}
