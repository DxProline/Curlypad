package com.dxproline.editor.utils

import java.lang.ref.WeakReference

/** Length of the beginning that both texts share. Whole blocks are compared at once, which is much faster. */
fun commonStart(a: String, b: String): Int = if (minOf(a.length, b.length) < LONG) startOf(a, b) else TextDiff.of(a, b).start

/** Length of the end that both texts share, without the first [start] characters. */
fun commonEnd(a: String, b: String, start: Int): Int {
    if (minOf(a.length, b.length) >= LONG) TextDiff.of(a, b).let { if (it.start == start) return it.end }
    return endOf(a, b, start)
}

/** True when both texts hold the same [length] characters there. Compares a long text in blocks. */
fun samePart(a: String, from: Int, b: String, other: Int, length: Int): Boolean {
    if (from < 0 || other < 0 || length < 0 || from + length > a.length || other + length > b.length) return false
    var i = 0
    while (i + BLOCK <= length) {
        if (a.substring(from + i, from + i + BLOCK) != b.substring(other + i, other + i + BLOCK)) return false
        i += BLOCK
    }
    return a.regionMatches(from + i, b, other + i, length - i)
}

/** One key changes a text once, but marks, lines, colors, blocks and Undo all ask where. A long text is compared only for the first of them. */
private class TextDiff(a: String, b: String) {
    // The texts are not kept alive by this.
    private val a = WeakReference(a)
    private val b = WeakReference(b)
    val start = startOf(a, b)
    val end = endOf(a, b, start)

    companion object {
        @Volatile private var last: TextDiff? = null
        fun of(a: String, b: String): TextDiff = last?.takeIf { sameObject(it.a.get(), a) && sameObject(it.b.get(), b) } ?: TextDiff(a, b).also { last = it }
    }
}

private fun startOf(a: String, b: String): Int {
    val length = minOf(a.length, b.length)
    var i = 0
    while (i + BLOCK <= length && a.substring(i, i + BLOCK) == b.substring(i, i + BLOCK)) i += BLOCK
    while (i < length && a[i] == b[i]) i++
    return i
}

private fun endOf(a: String, b: String, start: Int): Int {
    val length = minOf(a.length, b.length) - start
    var i = 0
    while (i + BLOCK <= length && a.substring(a.length - i - BLOCK, a.length - i) == b.substring(b.length - i - BLOCK, b.length - i)) i += BLOCK
    while (i < length && a[a.length - 1 - i] == b[b.length - 1 - i]) i++
    return i
}

private const val BLOCK = 16 * 1024
private const val LONG = 64 * 1024
