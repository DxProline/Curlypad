package com.dxproline.editor.ui.editor

import com.dxproline.editor.utils.sameObject
import com.dxproline.editor.utils.commonStart
import com.dxproline.editor.utils.commonEnd
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextGeometricTransform
import com.dxproline.editor.ui.theme.CodeInk
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.editor.Hidden
import com.dxproline.editor.syntax.Token
import com.dxproline.editor.syntax.TokenStyle
import androidx.compose.ui.graphics.toArgb
import com.dxproline.editor.ui.theme.CodeInk
import com.dxproline.editor.ui.theme.dark
import com.dxproline.editor.ui.theme.readable
import com.dxproline.editor.ui.theme.readingContrast
import com.dxproline.editor.ui.theme.readingPaper
import com.dxproline.editor.utils.utf8Length
import java.text.BreakIterator
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Bold letters are drawn twice. Compose turns no blur into the smallest number there is, and Android 8 then draws solid blocks. */
private const val BLUR = 1e-6f

/** Index into the original UTF-16 text. Scrolling never scans the document. */
internal class LineIndex private constructor(
    val text: String, val starts: IntArray, val widest: Int, private val ascii: Boolean, /** Every character is one column wide. */ private val plain: Boolean,
) {
    private constructor(text: String, all: Scan) : this(text, all.starts(), all.widest, all.ascii, all.plain)
    constructor(text: String) : this(text, Scan(text, 0, text.length))
    val lines get() = starts.size
    @Volatile private var offsets: Utf8Offsets? = null

    fun bytesTo(offset: Int): Int {
        if (ascii) return offset
        if (offset < Utf8Offsets.STEP) return utf8Length(text, 0, offset)
        val known = offsets ?: Utf8Offsets.of(text).also { offsets = it }
        return known.count(text, offset)
    }

    /** The lines of [from] until [to], which starts with a line. */
    private class Scan(text: String, from: Int, to: Int) {
        private var offsets = IntArray(64)
        var count = 1
            private set
        var widest = 0
            private set
        var ascii = true
            private set
        var plain = true
            private set
        fun starts() = offsets.copyOf(count)

        init {
            offsets[0] = from
            var width = 0
            for (i in from until to) {
                val c = text[i]
                if (c.code > 127) ascii = false
                if (c !in ' '..'~' && c != '\r' && c != '\n') plain = false
                if (LineBreaks.endsAt(text, i)) {
                    if (count == offsets.size) offsets = offsets.copyOf(count * 2)
                    offsets[count++] = i + 1
                    widest = maxOf(widest, width)
                    width = 0
                } else if (c != '\r') width += widest(c)
            }
            widest = maxOf(widest, width)
        }
    }

    /** The index after an edit. Only the lines that the edit touched are read again. */
    fun updated(next: String): LineIndex {
        if (sameObject(next, text)) return this
        val known = offsets
        if (lines <= 256 && known == null) return LineIndex(next)
        val head = commonStart(text, next)
        val tail = commonEnd(text, next, head)
        val result = if (lines <= 256) LineIndex(next) else updateLines(next, head, tail)
        if (!result.ascii && known != null) result.offsets = known.updated(next, head, tail)
        return result
    }

    private fun updateLines(next: String, head: Int, tail: Int): LineIndex {
        val shift = next.length - text.length
        // A lone CR before the edit may become a part of a Windows line break, or the other way round.
        val first = lineAt(head).let { if (it > 0 && starts[it] == head) it - 1 else it }
        val last = lineAt(text.length - tail)
        val stop = if (last + 1 < lines) starts[last + 1] else text.length
        if (stop - starts[first] > SMALL || stop + shift - starts[first] > SMALL) return LineIndex(next)
        val before = Scan(text, starts[first], stop)
        val after = Scan(next, starts[first], stop + shift)
        // The widest line got shorter, so another one may be the widest now.
        if (before.widest == widest && after.widest < widest) return LineIndex(next)
        val fresh = after.starts()
        // The scan ends with the start of the line after it, except at the end of the text.
        val rest = if (last + 1 < lines) last + 2 else lines
        val all = IntArray(first + fresh.size + lines - rest)
        starts.copyInto(all, 0, 0, first)
        fresh.copyInto(all, first)
        for (i in rest until lines) all[first + fresh.size + i - rest] = starts[i] + shift
        return LineIndex(next, all, maxOf(widest, after.widest), ascii && after.ascii, plain && after.plain)
    }

    fun lineAt(offset: Int) = starts.floorIndex(offset)

    /** True when the whole line has at most [limit] columns, and this is known without looking at its characters. */
    fun fits(line: Int, limit: Int) = plain && end(line) - starts[line] <= limit

    /** End of content, excluding both halves of a Windows line break. */
    fun end(line: Int): Int {
        if (line == lines - 1) return text.length
        val lf = starts[line + 1] - 1
        return LineBreaks.separatorStart(text, lf)
    }
}

private const val SMALL = 64 * 1024

/** Only compress the scroll range, never the glyphs. At large font scales the document may
 * exceed Compose's 24-bit layout bound. Anchor both ends exactly, including the last line. */
internal class ScrollGeometry(count: Int, val rowHeight: Int, val viewport: Int) {
    val extent = (count.toLong() * rowHeight).coerceIn(viewport.toLong(), 16_000_000L).toInt()
    private val maxScroll = extent - viewport
    private val logicalMax = maxOf(0L, count.toLong() * rowHeight - viewport)
    private val scale = if (maxScroll == 0) 1.0 else logicalMax.toDouble() / maxScroll
    fun logical(scroll: Int) = (scroll.coerceIn(0, maxScroll) * scale).roundToInt()
    fun physical(y: Int) = (y / scale).roundToInt().coerceIn(0, maxScroll)
    fun origin(firstRow: Int, scroll: Int) = firstRow * rowHeight + (scroll - logical(scroll))
}

private fun columns(c: Char) = when {
    c == '\t' -> 8
    c.code < 0x530 -> 1
    else -> 2
}

/** For the widest line. A character without a look of its own may be shown by its name. */
private fun widest(c: Char) = if (c in ' '..'~') 1 else if (c == '\t') 8 else if (Signs.controlName(c) != null || c in Signs.NonPrinting) 6 else columns(c)

private fun IntArray.floorIndex(at: Int) = binarySearch(at).let { if (it >= 0) it else -it - 2 }

/** Extra display rows are necessary only for lines wider than Android can lay out. Lines in [hidden] have no row. */
internal class DisplayRows(val index: LineIndex, val wrapColumns: Int = 0, val hidden: Hidden = Hidden.NOTHING,
    private val tabSize: Int = 8, private val signs: Signs = Signs(), /** The rows before the last edit. */ before: DisplayRows? = null) {
    private val wrapped = if (wrapColumns <= 0) index.starts else before?.let(::wrappedAgain) ?: wrapped(wrapColumns, 0, index.lines)
    private val starts = wrapped.let { if (hidden.isEmpty) it else shown(it) }
    val size get() = starts.size
    val virtual get() = size > 256 || starts !== index.starts
    /** A hidden place belongs to the header above it. */
    fun rowAt(offset: Int) = starts.floorIndex(offset)

    private fun shown(all: IntArray): IntArray {
        val rows = IntArray(all.size)
        var count = 0
        var i = 0
        for (start in all) {
            while (i < hidden.from.size && hidden.to[i] < start) i++
            if (i == hidden.from.size || start <= hidden.from[i]) rows[count++] = start
        }
        return rows.copyOf(count)
    }

    /** Keyboard movement must not depend on the layout of a possibly distant viewport. */
    fun move(offset: Int, by: Int, column: Int): Int {
        val target = rowAt(offset) + by
        if (target < 0) return 0
        if (target >= size) return index.text.length
        val first = starts[target]
        val last = minOf(index.end(index.lineAt(first)), starts.getOrNull(target + 1) ?: index.text.length)
        val at = minOf(first + column, last)
        return if (at > first && index.text.getOrNull(at)?.isLowSurrogate() == true &&
            index.text[at - 1].isHighSurrogate()) at - 1 else at
    }

    fun column(offset: Int) = offset - starts[rowAt(offset)]

    fun start(row: Int) = starts[row]

    /** Last caret position of the row. A softly broken row ends before the character that starts the next one. */
    fun end(row: Int): Int {
        val end = index.end(index.lineAt(starts[row]))
        val next = starts.getOrNull(row + 1) ?: return end
        if (next > end) return end
        return if (index.text[next - 1].isLowSurrogate()) next - 2 else next - 1
    }

    /** Next end of a word, or the previous start of one. Line ends are stops of their own. */
    fun word(offset: Int, forward: Boolean): Int {
        val line = index.lineAt(offset)
        val start = index.starts[line]
        val end = index.end(line)
        if (forward && offset >= end) return if (line + 1 < index.lines) index.starts[line + 1] else end
        if (!forward && offset <= start) return if (line > 0) index.end(line - 1) else 0
        // A window around the caret is enough and keeps a line of a million characters fast.
        val from = maxOf(start, offset - 1000)
        val to = minOf(end, offset + 1000)
        val words = BreakIterator.getWordInstance().apply { setText(index.text.substring(from, to)) }
        var at = offset - from
        while (true) {
            val next = if (forward) words.following(at) else words.preceding(at)
            if (next == BreakIterator.DONE) return if (forward) to else from
            val piece = index.text.substring(from + minOf(at, next), from + maxOf(at, next))
            at = next
            if (piece.isNotBlank() || at == 0 || at == to - from) return from + at
        }
    }

    /** Only the edited lines are measured again. Null when the old rows are of no use. */
    private fun wrappedAgain(old: DisplayRows): IntArray? {
        if (old.wrapColumns != wrapColumns || old.tabSize != tabSize || old.signs != signs || index.lines <= 256 || old.index.lines <= 256) return null
        if (old.index === index) return old.wrapped
        val was = old.index
        val head = commonStart(was.text, index.text)
        val tail = commonEnd(was.text, index.text, head)
        val shift = index.text.length - was.text.length
        val first = maxOf(0, minOf(was.lineAt(head), index.lineAt(head)) - 1)
        val last = was.lineAt(was.text.length - tail)
        val next = last + 1 + index.lines - was.lines
        if (was.starts[first] != index.starts[first] || next < first || (next == index.lines) != (last + 1 == was.lines) ||
            next < index.lines && index.starts[next] != was.starts[last + 1] + shift) return null
        val fresh = wrapped(wrapColumns, first, next)
        val rows = old.wrapped
        val above = rows.binarySearch(was.starts[first])
        val below = if (last + 1 == was.lines) rows.size else rows.binarySearch(was.starts[last + 1])
        if (above < 0 || below < 0) return null
        val all = IntArray(above + fresh.size + rows.size - below)
        rows.copyInto(all, 0, 0, above)
        fresh.copyInto(all, above)
        for (i in below until rows.size) all[above + fresh.size + i - below] = rows[i] + shift
        return all
    }

    private fun wrapped(limit: Int, first: Int, last: Int): IntArray {
        val text = index.text
        var rows = IntArray(last - first + 64)
        var count = 0
        for (line in first until last) {
            var start = index.starts[line]
            val end = index.end(line)
            if (index.fits(line, limit)) {
                if (count == rows.size) rows = rows.copyOf(count * 2)
                rows[count++] = start
                continue
            }
            do {
                if (count == rows.size) rows = rows.copyOf(count * 2)
                rows[count++] = start
                var width = 0
                var space = start
                var at = start
                while (at < end) {
                    val c = text[at]
                    val pair = c.isHighSurrogate() && at + 1 < end && text[at + 1].isLowSurrogate()
                    width += if (pair) 2 else if (c == '\t') tabSize - width % tabSize else signs.label(c)?.length ?: columns(c)
                    // A space may hang over the edge, or the next row would start with it.
                    if (width > limit && at > start && !(c == ' ' && width == limit + 1)) break
                    at += if (pair) 2 else 1
                    if (c.isWhitespace()) space = at
                }
                start = if (at < end && space > start) space else at
            } while (start < end)
        }
        return rows.copyOf(count)
    }

    // One screen of overscan above and below. Retain the same layout between block boundaries.
    fun window(scroll: Int, height: Int, rowHeight: Int): IntRange {
        if (!virtual) return 0 until size
        val block = maxOf(16, ceil(height.toDouble() / rowHeight).toInt() + 1)
        val top = (scroll / rowHeight).coerceIn(0, size - 1) / block * block
        return maxOf(0, top - block)..minOf(size - 1, top + 2 * block)
    }

    fun slice(range: IntRange): TextSlice {
        val first = starts[range.first]
        val next = starts.getOrNull(range.last + 1)
        val end = when {
            next == null -> index.text.length
            LineBreaks.endsAt(index.text, next - 1) -> index.end(index.lineAt(next) - 1)
            else -> next
        }
        val breaks = if (starts === index.starts) intArrayOf() else
            (range.first + 1..range.last).map { starts[it] }.filter { !LineBreaks.endsAt(index.text, it - 1) }.toIntArray()
        val cuts = if (hidden.isEmpty) hidden else hidden.from.indices.filter { hidden.from[it] >= first && hidden.to[it] <= end }
            .let { inside -> Hidden(IntArray(inside.size) { hidden.from[inside[it]] }, IntArray(inside.size) { hidden.to[inside[it]] }) }
        return TextSlice(first, end, breaks, cuts)
    }
}

/**
 * Only the layout sees the slice. BasicTextField, the IME, clipboard, history and session all keep
 * document offsets. Soft breaks are visual only and both sides map to the same original offset.
 */
internal class TextSlice(val start: Int, val end: Int, private val breaks: IntArray, val hidden: Hidden = Hidden.NOTHING) : OffsetMapping {
    /** How many characters are hidden in front of each hidden part, and in the end all of them. */
    private val before = IntArray(hidden.from.size + 1).also { for (i in hidden.from.indices) it[i + 1] = it[i] + hidden.to[i] - hidden.from[i] }
    val length = end - start + breaks.size - before.last()

    override fun originalToTransformed(offset: Int): Int {
        val at = offset.coerceIn(start, end)
        val cut = hidden.from.floorIndex(at)
        val removed = if (cut < 0) 0 else before[cut] + minOf(at, hidden.to[cut]) - hidden.from[cut]
        return at - start + breaks.floorIndex(at) + 1 - removed
    }

    /** Where the hidden parts are in the layout. */
    private val places = IntArray(hidden.from.size) { originalToTransformed(hidden.from[it]) }

    /** Visible pieces of the original text in their order. */
    inline fun pieces(use: (from: Int, to: Int) -> Unit) {
        var at = start
        for (i in hidden.from.indices) {
            use(at, hidden.from[i])
            at = hidden.to[i]
        }
        use(at, end)
    }

    override fun transformedToOriginal(offset: Int): Int {
        val within = offset.coerceIn(0, length)
        // The end of a header belongs to the header, not to the end of what is hidden behind it.
        val cut = if (places.isEmpty() || within == 0) 0 else places.floorIndex(within - 1) + 1
        var at = start + within + before[cut]
        for (br in breaks) if (at > br) at-- else break
        return at
    }

    /** The text of the slice with [tokens] in their colors. Backgrounds are drawn under the text, where they do not cover a selection. */
    fun transform(tokens: List<Token> = emptyList(), stroke: Float = 1f, tabSize: Int = 0, stretch: Float = 1f, signs: Signs = Signs()): VisualTransformation = VisualTransformation { source ->
        if (source.length < end) return@VisualTransformation TransformedText(source, OffsetMapping.Identity)
        val text = if (breaks.isEmpty() && hidden.isEmpty) source.text.substring(start, end) else buildString(length) {
            var next = 0
            pieces { from, to ->
                var at = from
                while (next < breaks.size && breaks[next] <= to) {
                    append(source.text, at, breaks[next])
                    append('\n')
                    at = breaks[next++]
                }
                append(source.text, at, to)
            }
        }
        val spans = tokens.mapNotNull { token ->
            val from = maxOf(token.start, start)
            val to = minOf(token.end, end)
            val look = token.style.span(stroke)
            if (from >= to || look == null) null
            else AnnotatedString.Range(look, originalToTransformed(from), originalToTransformed(to))
        }
        val shown = LineBreaks.forLayout(text)
        val named = (signs.controls || signs.nonPrinting) && text.any { signs.label(it) != null }
        if (tabSize == 0 || '\t' !in shown && !named) TransformedText(AnnotatedString(shown, spans), this)
        else TransformedText(AnnotatedString(if (!named) shown.replace('\t', TAB) else
            String(CharArray(shown.length) { i -> shown[i].let { if (it == '\t' || signs.label(it) != null) TAB else it } }), spans + tabs(shown, tabSize, stretch, signs)), this)
    }
}

/** Android moves a tab only to the next multiple of 20 pixels. A space as wide as needed takes its place in the layout. */
internal const val TAB = '\u00A0'

/** The widths of tabs in [text], so that each of them ends at a multiple of [size] characters. */
private fun tabs(text: String, size: Int, stretch: Float, signs: Signs): List<AnnotatedString.Range<SpanStyle>> = buildList {
    val widths = arrayOfNulls<SpanStyle>(maxOf(size, 8) + 1)
    var column = 0
    for (i in text.indices) {
        val c = text[i]
        val label = signs.label(c)
        if (c == '\t' || label != null) {
            val width = label?.length ?: (size - column % size)
            // Not letter spacing, which Android 15 cuts off at both ends of a line.
            if (width > 1) add(AnnotatedString.Range(widths[width] ?: SpanStyle(textGeometricTransform = TextGeometricTransform(scaleX = width * stretch))
                .also { widths[width] = it }, i, i + 1))
            column += width
        } else if (c == '\n') column = 0
        else if (!c.isLowSurrogate()) column += columns(c)
    }
}

private var looks = IdentityHashMap<TokenStyle, SpanStyle?>()
private var looksStroke = 0f
private var looksDark = false
private var looksPaper: Int? = null
private var looksContrast = 0f

/**
 * Null for the look of a plain text. Bold letters are drawn twice, [stroke] pixels apart. The font has no bold letters,
 * so Android would only thicken them too, but it measures every bold piece alone and the layout took six times longer.
 */
private fun TokenStyle.span(stroke: Float): SpanStyle? {
    val paper = readingPaper
    val least = readingContrast
    if (looksStroke != stroke || looksDark != dark || looksPaper != paper || looksContrast != least || looks.size > 2000) {
        looks = IdentityHashMap()
        looksStroke = stroke
        looksDark = dark
        looksPaper = paper
        looksContrast = least
    }
    return looks.getOrPut(this) {
        val color = (if (dark) darkColor else color).let {
            val back = if (dark) darkBackground else background
            if (paper == null || it == TokenStyle.PLAIN && back == null) it
            else if (it == TokenStyle.PLAIN) (CodeInk.toArgb() and 0xFFFFFF).let { ink -> readable(ink, back!!, least).takeIf { one -> one != ink } ?: it }
            else readable(it, back ?: paper, least)
        }
        val font = if (dark) darkFont else font
        val usual = color == TokenStyle.PLAIN
        if (usual && font == 0) null
        else (if (usual) CodeInk else Color(0xFF000000 or color.toLong())).let { ink ->
            SpanStyle(color = if (usual) Color.Unspecified else ink, fontStyle = if (font and 2 != 0) FontStyle.Italic else null,
                shadow = if (font and 1 != 0) Shadow(ink, Offset(stroke, 0f), BLUR) else null, textDecoration = if (font and 4 != 0) TextDecoration.Underline else null)
        }
    }
}
