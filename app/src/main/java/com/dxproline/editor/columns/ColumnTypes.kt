package com.dxproline.editor.columns

import java.math.BigInteger

/** UTF-16 offsets. The first cursor is primary even if it is the last in document order. */
data class Cursor(val anchor: Int, val head: Int = anchor) {
    val start get() = minOf(anchor, head)
    val end get() = maxOf(anchor, head)
}

sealed interface Targets
data class Multiple(val cursors: List<Cursor>) : Targets {
    init { require(cursors.isNotEmpty()) }
}

/** Inclusive rows, half-open visual columns. Both directions may be reversed. */
data class Rectangle(
    val anchorLine: Int, val anchorColumn: Int, val headLine: Int, val headColumn: Int,
) : Targets {
    val top get() = minOf(anchorLine, headLine)
    val bottom get() = maxOf(anchorLine, headLine)
    val left get() = minOf(anchorColumn, headColumn)
    val right get() = maxOf(anchorColumn, headColumn)
    init { require(top >= 0 && left >= 0) }
}

data class NumberSeries(
    val initial: Long = 1, val step: Long = 1, val repeat: Int = 1,
    val digits: Int = 1, val radix: Int = 10,
) {
    init { require(repeat > 0 && digits in 1..1024 && radix in 2..36) }

    fun at(index: Int): String {
        val n = BigInteger.valueOf(initial) +
            BigInteger.valueOf(step) * BigInteger.valueOf((index / repeat).toLong())
        val sign = if (n.signum() < 0) "-" else ""
        return sign + n.abs().toString(radix).uppercase().padStart(digits, '0')
    }
}

/** A single immutable replacement plan. Secondary cursors are not stored by the existing UI. */
data class BatchEdit(
    val source: String, val before: Targets, val text: String, val after: Multiple,
) {
    val primary get() = after.cursors.first()
    val changed get() = text != source
}

class ColumnLimit(message: String) : IllegalArgumentException(message)

internal data class Site(
    val start: Int, val end: Int, val primary: Boolean,
    val leftSpaces: Int = 0, val rightSpaces: Int = 0, val virtual: Boolean = false,
    val insideTab: Boolean = false,
)

internal fun mergeSites(input: List<Site>): List<Site> {
    val output = ArrayList<Site>(input.size)
    for (site in input.sortedWith(compareBy<Site> { it.start }.thenByDescending { it.end })) {
        val prev = output.lastOrNull()
        if (prev != null && (site.start < prev.end || site.start == prev.start ||
                (site.start == prev.end && site.start == site.end))) {
            output[output.lastIndex] = Site(prev.start, maxOf(prev.end, site.end), prev.primary || site.primary)
        } else output.add(site)
    }
    return output
}
