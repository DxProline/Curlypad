package com.dxproline.editor.editor

import com.dxproline.editor.utils.sameObject
import com.dxproline.editor.utils.commonEnd
import com.dxproline.editor.utils.commonStart
/** Parts of the text that are not shown. Each starts at the end of a header line and ends at the end of the last line under it. */
class Hidden(val from: IntArray, val to: IntArray) {
    val isEmpty get() = from.isEmpty()

    /** The part that hides the place, or -1. The end of the header itself is visible. */
    fun at(offset: Int): Int {
        val i = from.binarySearch(offset).let { if (it >= 0) it - 1 else -it - 2 }
        return if (i >= 0 && offset <= to[i]) i else -1
    }

    /** The next visible place to the side of a caret that stands next to a hidden part. Null for all other places. */
    fun skip(text: String, offset: Int, forward: Boolean): Int? {
        for (i in from.indices) {
            val next = to[i] + when {
                to[i] >= text.length -> 0
                text.startsWith("\r\n", to[i]) -> 2
                else -> 1
            }
            if (forward && offset == from[i]) return if (next == to[i]) offset else next
            if (!forward && offset == next && next > to[i]) return from[i]
        }
        return null
    }

    override fun equals(other: Any?) = other is Hidden && from.contentEquals(other.from) && to.contentEquals(other.to)
    override fun hashCode() = 31 * from.contentHashCode() + to.contentHashCode()

    companion object {
        val NOTHING = Hidden(IntArray(0), IntArray(0))
    }
}

/**
 * Blocks of a text that can be folded, in the order of their headers and at most one for a line. [from] is the end of the
 * header line, [to] the end of the last line, both without the line break. It never changes the text and is never changed itself.
 */
class Folding(
    val text: String, val language: String, val from: IntArray, val to: IntArray, /** 1 for a block in no other. */ val levels: IntArray,
    private val closed: BooleanArray = BooleanArray(from.size),
    /** Lines hidden by View > Hide Lines, whatever blocks they belong to. They are in order and do not touch. */
    val cuts: Hidden = Hidden.NOTHING,
) {
    val size get() = from.size
    fun isClosed(i: Int) = closed[i]

    /** The block whose header line ends at [offset], or -1. */
    fun at(offset: Int) = from.binarySearch(offset).coerceAtLeast(-1)

    val hidden: Hidden by lazy {
        val starts = ArrayList<Int>()
        val ends = ArrayList<Int>()
        for (i in from.indices) if (closed[i] && (ends.isEmpty() || from[i] > ends.last())) {
            starts += from[i]
            ends += to[i]
        }
        when {
            starts.isEmpty() -> cuts
            cuts.isEmpty -> Hidden(starts.toIntArray(), ends.toIntArray())
            else -> joined(starts.indices.map { Triple(starts[it], ends[it], false) } + cuts.from.indices.map { Triple(cuts.from[it], cuts.to[it], true) })
        }
    }

    /** The cut under the line that ends at [offset], or -1. */
    fun cutAt(offset: Int) = cuts.from.binarySearch(offset).coerceAtLeast(-1)

    /** Hides everything from the end of one line to the end of another one below it. */
    fun hide(first: Int, last: Int) = if (first >= last) this else
        with(joined(cuts.from.indices.map { Triple(cuts.from[it], cuts.to[it], true) } + Triple(first, last, true))) { cutting(this) }

    /** Shows the lines of a cut again. */
    fun show(cut: Int) = cutting(Hidden(cuts.from.without(cut), cuts.to.without(cut)))

    private fun cutting(next: Hidden) = Folding(text, language, from, to, levels, closed, next)
    private fun IntArray.without(i: Int) = IntArray(size - 1) { this[if (it < i) it else it + 1] }

    /** Overlapping parts in one. A cut also joins with what starts on its last line, because that line is hidden too. */
    private fun joined(parts: List<Triple<Int, Int, Boolean>>): Hidden {
        val out = ArrayList<Triple<Int, Int, Boolean>>()
        for (part in parts.sortedWith(compareBy({ it.first }, { it.second }))) {
            val last = out.lastOrNull()
            if (last == null || part.first > last.second || part.first == last.second && !last.third && !part.third) out += part
            else out[out.lastIndex] = Triple(last.first, maxOf(last.second, part.second), last.third || part.third)
        }
        return Hidden(IntArray(out.size) { out[it].first }, IntArray(out.size) { out[it].second })
    }

    /** The same blocks after an edit. A folded one opens when the edit damaged its first or its last line. */
    fun follow(next: String): Folding {
        if (sameObject(next, text)) return this
        if (size == 0 && cuts.isEmpty) return Folding(next, language, from, to, levels, closed)
        val head = commonStart(text, next)
        if (head == text.length && head == next.length) return Folding(next, language, from, to, levels, closed, cuts)
        val tail = text.length - commonEnd(text, next, head)
        val shift = next.length - text.length
        fun start(at: Int) = if (at >= tail) at + shift else minOf(at, head)
        fun end(at: Int) = if (at <= head) at else if (at >= tail) at + shift else head
        val starts = IntArray(size) { start(from[it]) }
        val ends = IntArray(size) { end(to[it]) }
        fun whole(first: Int, last: Int) = first < last && next.endsLineAt(first) && next.endsLineAt(last)
        val left = cuts.from.indices.filter { whole(start(cuts.from[it]), end(cuts.to[it])) }
        return Folding(next, language, starts, ends, levels,
            BooleanArray(size) { i -> closed[i] && whole(starts[i], ends[i]) },
            if (cuts.isEmpty) cuts else Hidden(IntArray(left.size) { start(cuts.from[left[it]]) }, IntArray(left.size) { end(cuts.to[left[it]]) }))
    }

    /** Folds only the blocks chosen by [close]. */
    fun closing(close: (Int) -> Boolean) = Folding(text, language, from, to, levels, BooleanArray(size, close), cuts)

    fun toggle(block: Int) = closing { closed[it] != (it == block) }

    /** Takes over what was folded before the blocks were found again. */
    fun keep(old: Folding) = if (old.hidden.isEmpty) this else
        Folding(text, language, from, to, levels, BooleanArray(size) { i -> old.at(from[i]).let { it >= 0 && old.closed[it] } }, old.cuts)

    /** Opens everything that hides the place. */
    fun reveal(offset: Int): Folding {
        if (hidden.at(offset) < 0) return this
        val opened = closing { closed[it] && !(offset > from[it] && offset <= to[it]) }
        val cut = cuts.at(offset)
        return if (cut < 0) opened else opened.show(cut)
    }

    /** Only the folded blocks and the hidden lines. That is enough to show the same after a new start. */
    fun closedOnly(): Folding {
        val kept = from.indices.filter { closed[it] }
        fun pick(all: IntArray) = IntArray(kept.size) { all[kept[it]] }
        return Folding(text, language, pick(from), pick(to), pick(levels), BooleanArray(kept.size) { true }, cuts)
    }

    /** The innermost block around the line that ends at [lineEnd] for which [wanted] is true, or -1. */
    fun around(lineEnd: Int, wanted: (Int) -> Boolean) =
        (size - 1 downTo 0).firstOrNull { from[it] <= lineEnd && lineEnd <= to[it] && wanted(it) } ?: -1

    companion object {
        val NONE = Folding("", "", IntArray(0), IntArray(0), IntArray(0))

        private fun String.endsLineAt(at: Int) =
            at == length || this[at] == '\r' || this[at] == '\n' && (at == 0 || this[at - 1] != '\r')
    }
}
