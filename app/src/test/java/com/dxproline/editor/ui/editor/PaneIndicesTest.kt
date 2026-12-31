package com.dxproline.editor.ui.editor

import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import org.junit.Assert.*
import org.junit.Test

class PaneIndicesTest {
    @Test fun inactiveEditsClosingAndBudget() {
        val a = Document("a","normal","a\n".repeat(500))
        val b = Document("b","normal","b")
        val indices = PaneIndices()
        fun show(doc: Document, open: List<Document> = listOf(a,b)) =
            indices.indexFor(doc).also { indices.keep(doc, it, open) }
        val first = show(a)
        show(b)
        assertSame(first,show(a))
        show(b)
        a.edit(TextFieldValue("x\n" + a.value.text))
        val edited = show(a)
        assertArrayEquals(LineIndex(a.value.text).starts,edited.starts)
        show(b,listOf(b))
        assertNotSame(edited,show(a))
        val small = PaneIndices(5)
        small.keep(a,edited,listOf(a,b))
        small.keep(b,show(b),listOf(a,b))
        assertNotSame(edited,small.indexFor(a))
    }
}
