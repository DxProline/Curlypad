package com.dxproline.editor.utils

import java.util.regex.Matcher

/**
 * All matches with a single matcher. Android copies the whole text for every new one and [Regex.findAll] makes one
 * for each match, so a long text with many of them would take minutes.
 */
internal inline fun Regex.eachMatch(text: CharSequence, visit: (Matcher) -> Unit) {
    val matcher = toPattern().matcher(text)
    while (matcher.find()) visit(matcher)
}
