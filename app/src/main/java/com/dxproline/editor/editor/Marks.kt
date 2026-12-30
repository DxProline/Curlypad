package com.dxproline.editor.editor

import com.dxproline.editor.utils.sameObject
import com.dxproline.editor.utils.commonEnd
import com.dxproline.editor.utils.commonStart

/** Places in a text in growing order, for example found words. They move with the surrounding text. */
class Marks(text: String, starts: IntArray, ends: IntArray) {
    var text = text
        private set
    var starts = starts
        private set
    var ends = ends
        private set
    val size get() = starts.size

    /** Moves the places after an edit. A place whose text was deleted stays as an empty one, so numbers do not change. */
    fun follow(next: String): Marks {
        val old = text
        if (sameObject(old, next)) return this
        text = next
        val head = commonStart(old, next)
        if (head == old.length && head == next.length) return this
        val tail = old.length - commonEnd(old, next, head)
        val shift = next.length - old.length
        starts = IntArray(size) { i -> starts[i].let { if (it >= tail) it + shift else minOf(it, head) } }
        ends = IntArray(size) { i -> ends[i].let { if (it <= head) it else if (it >= tail) it + shift else head } }
        for (i in starts.indices) if (ends[i] < starts[i]) ends[i] = starts[i]
        return this
    }

    /** Index of the first place that ends after [offset]. */
    fun firstAfter(offset: Int): Int {
        var low = 0
        var high = size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (ends[middle] <= offset) low = middle + 1 else high = middle
        }
        return low
    }

    companion object {
        /** Both lists together, overlapping places joined. */
        fun join(a: Marks, b: Marks): Marks {
            val all = (a.starts.indices.map { a.starts[it] to a.ends[it] } + b.starts.indices.map { b.starts[it] to b.ends[it] })
                .filter { it.first < it.second }.sortedBy { it.first }
            val joined = ArrayList<Pair<Int, Int>>()
            for (one in all) {
                val last = joined.lastOrNull()
                if (last != null && one.first < last.second) joined[joined.lastIndex] = last.first to maxOf(last.second, one.second)
                else joined.add(one)
            }
            return Marks(a.text, IntArray(joined.size) { joined[it].first }, IntArray(joined.size) { joined[it].second })
        }
    }
}
