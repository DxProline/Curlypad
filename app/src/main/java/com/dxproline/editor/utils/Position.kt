package com.dxproline.editor.utils

import com.dxproline.editor.data.model.LineBreaks

fun position(text: String, offset: Int): Pair<Int, Int> {
    val end = offset.coerceIn(0, text.length)
    var line = 1
    var start = 0
    for (i in 0 until end) {
        if (LineBreaks.endsAt(text, i)) {
            line++
            start = i + 1
        }
    }
    return line to (end - start + 1)
}
