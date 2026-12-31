package com.dxproline.editor.ui.editor

import com.dxproline.editor.utils.utf8Length

/**
 * Cumulative UTF-8 byte counts at sparse UTF-16 boundaries. The last entry is always
 * the end of the document. An edit shifts later checkpoints without reading the suffix.
 */
internal class Utf8Offsets private constructor(private val at: IntArray, private val bytes: IntArray) {
    private fun floor(offset: Int) = at.binarySearch(offset).let { if (it < 0) -it - 2 else it }

    fun count(text: String, offset: Int): Int {
        val i = floor(offset)
        return bytes[i] + distance(text, at[i], offset)
    }

    fun updated(next: String, head: Int, tail: Int): Utf8Offsets {
        // Include some unchanged text so repeated small edits do not create tiny blocks.
        val first = floor(maxOf(0, head - STEP / 2))
        val last = minOf(at.lastIndex, floor(at.last() - tail + STEP / 2) + 1)
        val shift = next.length - at.last()
        val end = at[last] + shift
        val length = end - at[first]
        val blocks = (length + STEP - 1) / STEP
        val stop = first + blocks
        val offsets = IntArray(stop + at.size - last)
        val counts = IntArray(offsets.size)
        at.copyInto(offsets, endIndex = first + 1)
        bytes.copyInto(counts, endIndex = first + 1)
        for (i in first + 1..stop) {
            offsets[i] = at[first] + ((i - first).toLong() * length / blocks).toInt()
            counts[i] = counts[i - 1] + distance(next, offsets[i - 1], offsets[i])
        }
        val byteShift = counts[stop] - bytes[last]
        for (i in last + 1 until at.size) {
            offsets[stop + i - last] = at[i] + shift
            counts[stop + i - last] = bytes[i] + byteShift
        }
        return Utf8Offsets(offsets, counts)
    }

    companion object {
        const val STEP = 4096
        private val empty = Utf8Offsets(intArrayOf(0), intArrayOf(0))
        fun of(text: String) = empty.updated(text, 0, 0)

        // If a checkpoint cuts an emoji in two, its high surrogate already counted
        // as 3 bytes in the prefix. The low one then contributes just one more.
        private fun distance(text: String, from: Int, to: Int): Int {
            val split = from > 0 && from < to && text[from - 1].isHighSurrogate() && text[from].isLowSurrogate()
            return utf8Length(text, from, to) - if (split) 2 else 0
        }
    }
}
