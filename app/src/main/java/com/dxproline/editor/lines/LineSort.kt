package com.dxproline.editor.lines

import com.dxproline.editor.editor.EditResult
import java.text.Collator

enum class SortMode { LEXICAL, IGNORE_CASE, INTEGER, DECIMAL_DOT, DECIMAL_COMMA, LOCALE, LENGTH }

internal fun LineEdit.sortedRows(mode: SortMode, descending: Boolean): EditResult {
    val span = range(true)
    if (span.last <= span.first) return original
    val keys = Array(span.last - span.first + 1) { n ->
        val row = rows[n + span.first]
        text.substring(row.start, row.end)
    }
    val order = lineOrder(mode)
    val comparator = Comparator<Int> { i, j -> order.compare(keys[i - span.first], keys[j - span.first]) }
    val sorted = span.sortedWith(if (descending) comparator.reversed() else comparator)
    val places = IntArray(rows.size) { it }
    sorted.forEachIndexed { index, source -> places[span.first + index] = source }
    return reorder(places, span.first, true)
}

internal fun lineOrder(mode: SortMode): Comparator<String> {
    val collator = if (mode == SortMode.LOCALE) Collator.getInstance() else null
    return Comparator { a, b ->
        when (mode) {
            SortMode.LEXICAL -> a.compareTo(b)
            SortMode.IGNORE_CASE -> a.compareTo(b, ignoreCase = true)
            SortMode.INTEGER -> numericCompare(a, b, null)
            SortMode.DECIMAL_DOT -> numericCompare(a, b, '.')
            SortMode.DECIMAL_COMMA -> numericCompare(a, b, ',')
            SortMode.LOCALE -> collator!!.compare(a, b)
            SortMode.LENGTH -> a.length.compareTo(b.length)
        }
    }
}

// Compare digit runs without rounding, parsing machine integers, or allocating substrings per comparison.
private fun String.numberAt(i: Int) = this[i] in '0'..'9' ||
    (i == 0 && this[i] in "+-" && length > 1 && this[1] in '0'..'9')

private fun String.afterDigits(start: Int): Int {
    var i = start
    while (i < length && this[i] in '0'..'9') i++
    return i
}

private fun numericCompare(a: String, b: String, separator: Char?): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val x = a.numberAt(i)
        val y = b.numberAt(j)
        if (!x || !y) {
            val diff = (if (x) '0' else a[i]) - (if (y) '0' else b[j])
            if (diff != 0) return diff
            i++
            j++
            continue
        }
        val negA = a[i] == '-'
        val negB = b[j] == '-'
        if (a[i] in "+-") i++
        if (b[j] in "+-") j++
        while (i < a.length && a[i] == '0') i++
        while (j < b.length && b[j] == '0') j++
        val endA = a.afterDigits(i)
        val endB = b.afterDigits(j)
        val fracA = if (separator != null && a.getOrNull(endA) == separator) endA + 1 else endA
        val fracB = if (separator != null && b.getOrNull(endB) == separator) endB + 1 else endB
        val nextA = a.afterDigits(fracA)
        val nextB = b.afterDigits(fracB)
        var nonzeroA = endA > i
        var nonzeroB = endB > j
        var diff = (endA - i) - (endB - j)
        while (diff == 0 && i < endA) diff = a[i++] - b[j++]
        var f = fracA
        var g = fracB
        while (f < nextA || g < nextB) {
            val left = if (f < nextA) a[f++] else '0'
            val right = if (g < nextB) b[g++] else '0'
            if (left != '0') nonzeroA = true
            if (right != '0') nonzeroB = true
            if (diff == 0) diff = left - right
        }
        if (negA != negB && (nonzeroA || nonzeroB || diff != 0)) return if (negA) -1 else 1
        if (diff != 0) return if (negA) -diff else diff
        i = nextA
        j = nextB
    }
    return (a.length - i).compareTo(b.length - j)
}
