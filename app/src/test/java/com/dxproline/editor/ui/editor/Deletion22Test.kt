package com.dxproline.editor.ui.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class Deletion22Test {
    private val normalize = Class.forName("com.dxproline.editor.ui.editor.FieldInputKt")
        .getDeclaredMethod("withoutHalfNewline",TextFieldValue::class.java,TextFieldValue::class.java).apply { isAccessible = true }

    @Test fun compareOriginal() {
        val r = Random(22101)
        repeat(5000) {
            val old = List(r.nextInt(1,80)) { "ab\n\rč".random(r) }.joinToString("")
            val i = r.nextInt(old.length)
            val j = r.nextInt(i+1,old.length+1)
            val text = old.removeRange(i,j) + if (r.nextInt(5)==0) "?" else ""
            val at = if (r.nextBoolean()) i else r.nextInt(text.length+1)
            val end = old.length - text.length + at
            val next = TextFieldValue(text,TextRange(at))
            val expected = when {
                text.length >= old.length || old.removeRange(at,end) != text -> next
                at > 0 && text[at-1] == '\r' && old.getOrNull(at) == '\n' && text.getOrNull(at) != '\n' ->
                    TextFieldValue(text.removeRange(at-1,at),TextRange(at-1))
                text.getOrNull(at) == '\n' && old[end-1] == '\r' && (at == 0 || text[at-1] != '\r') ->
                    TextFieldValue(text.removeRange(at,at+1),TextRange(at))
                else -> next
            }
            assertEquals(expected,normalize.invoke(null,TextFieldValue(old),next))
        }
    }
}
