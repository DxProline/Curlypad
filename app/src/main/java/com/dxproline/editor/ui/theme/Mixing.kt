package com.dxproline.editor.ui.theme

import kotlin.math.pow

// In a file of its own: the looks need it while the values of Appearance.kt are only being made.

/** [part] of the second color in the first one. */
internal fun mix(color: Int, other: Int, part: Float): Int {
    fun one(shift: Int) = ((color shr shift and 255) * (1 - part) + (other shr shift and 255) * part + .5f).toInt() shl shift
    return one(16) or one(8) or one(0)
}

private fun luminance(color: Int): Double {
    fun one(shift: Int) = ((color shr shift and 255) / 255.0).let { if (it <= .04045) it / 12.92 else ((it + .055) / 1.055).pow(2.4) }
    return .2126 * one(16) + .7152 * one(8) + .0722 * one(0)
}

/** From 1 for the same colors to 21 for black and white, as WCAG counts it. */
internal fun contrast(one: Int, other: Int): Double {
    val a = luminance(one)
    val b = luminance(other)
    return (maxOf(a, b) + .05) / (minOf(a, b) + .05)
}

/** [color], made darker or lighter until it can be read on [back]. */
internal fun readable(color: Int, back: Int, least: Float = 4.5f): Int {
    val end = if (contrast(0, back) > contrast(0xFFFFFF, back)) 0 else 0xFFFFFF
    return (0..20).firstNotNullOfOrNull { step -> mix(color, end, step / 20f).takeIf { contrast(it, back) >= least } } ?: end
}
