package com.dxproline.editor.redact

import com.dxproline.editor.search.EditPlan
import com.dxproline.editor.search.Found
import com.dxproline.editor.search.Selection
import com.dxproline.editor.search.insidePair

/** The selection with the whole of a character that it cuts in half. */
private fun Selection.whole(text: String): Selection {
    require(start >= 0 && end <= text.length)
    val a = if (text.insidePair(start)) start - 1 else start
    val b = if (text.insidePair(end)) end + 1 else end
    return if (anchor > caret) Selection(b,a) else Selection(a,b)
}

object Redaction {
    /** One mask per code point. Preserve line endings and the selection's direction. */
    fun plan(text: String, selection: Selection, shift: Boolean = false): EditPlan {
        val whole = selection.whole(text)
        val a = whole.start
        val b = whole.end
        val mask = if (shift) '●' else '█'
        val first = (a until b).firstOrNull { text[it] != '\r' && text[it] != '\n' && text[it] != mask }
            ?: return EditPlan(text,whole,0)
        val result = StringBuilder(text.length).append(text,0,first)
        var i = first
        while (i < b) {
            val c = text[i]
            result.append(if (c == '\r' || c == '\n') c else mask)
            i += Character.charCount(text.codePointAt(i))
        }
        val end = result.length
        result.append(text,b,text.length)
        val after = if (selection.anchor > selection.caret) Selection(end,a) else Selection(a,end)
        return EditPlan(result.toString(),after,1)
    }
}

object CharacterRange {
    val ASCII = 0..127
    val NON_ASCII = 128..255
    val UNICODE_NON_ASCII = 128..Character.MAX_CODE_POINT

    fun decimal(from: String, through: String): IntRange {
        fun number(s: String): Int {
            val value = s.trim()
            require(value.isNotEmpty() && value.all { it in '0'..'9' })
            return value.toInt().also { require(it in 0..255) }
        }
        val a = number(from)
        val b = number(through)
        require(a <= b)
        return a..b
    }

    /** Default uses decimal character values. UTF8_BYTES returns the entire containing character. */
    enum class UnitMode { CODE_POINT, UTF8_BYTES }

    fun find(text: String, selection: Selection, range: IntRange = NON_ASCII,
             backwards: Boolean = false, wrap: Boolean = true,
             mode: UnitMode = UnitMode.CODE_POINT): Found? {
        val whole = selection.whole(text)
        val max = if (mode == UnitMode.CODE_POINT) Character.MAX_CODE_POINT else 255
        require(!range.isEmpty() && range.first >= 0 && range.last <= max)
        fun scan(a: Int, b: Int, wrapped: Boolean): Found? {
            var p = if (backwards) b else a
            while (if (backwards) p > a else p < b) {
                val code = if (backwards) text.codePointBefore(p) else text.codePointAt(p)
                val width = Character.charCount(code)
                val start = if (backwards) p-width else p
                if (if (mode == UnitMode.CODE_POINT) code in range else matchesByte(code,range))
                    return Found(start,start+width,wrapped)
                p += if (backwards) -width else width
            }
            return null
        }
        val p = if (backwards) whole.start else whole.end
        val hit = if (backwards) scan(0,p,false) else scan(p,text.length,false)
        if (hit != null || !wrap) return hit
        return if (backwards) scan(p,text.length,true) else scan(0,p,true)
    }

    private fun matchesByte(cp: Int, range: IntRange): Boolean {
        require(cp !in 0xD800..0xDFFF)
        if (cp < 128) return cp in range
        val count = if (cp < 2048) 1 else if (cp < 65536) 2 else 3
        val header = if (count == 1) 192 else if (count == 2) 224 else 240
        if ((header or (cp ushr (count*6))) in range) return true
        for (i in 0 until count) if ((128 or ((cp ushr (6*i)) and 63)) in range) return true
        return false
    }
}
