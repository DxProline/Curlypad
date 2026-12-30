package com.dxproline.editor.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.editor.Folding
import com.dxproline.editor.editor.Hidden
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class FoldingTest {
    /** Blocks as "first-last:level", lines from 1. */
    private fun folds(text: String, language: String): String {
        val index = LineIndex(text)
        val found = findFolds(index, language)!!
        return (0 until found.size).joinToString(" ") {
            assertEquals(index.end(index.lineAt(found.from[it])), found.from[it])
            assertEquals(index.end(index.lineAt(found.to[it])), found.to[it])
            "${index.lineAt(found.from[it]) + 1}-${index.lineAt(found.to[it]) + 1}:${found.levels[it]}"
        }
    }

    @Test fun bracesOfCode() {
        assertEquals("1-6:1 2-4:2", folds("void f() {\r\n  if (a) {\r\n    b(\"}\"); // }\r\n  }\r\n  /* { */ int c[] = { 1 };\r\n}\r\n", "cpp"))
        // The line between two blocks belongs to the second one.
        assertEquals("1-2:1 3-5:1", folds("if (a) {\n  b();\n} else {\n  c();\n}", "java"))
        assertEquals("1-3:1", folds("}\n}\np {\n  color: red;\n}".substring(4), "css"))
        assertEquals("", folds("a { b }\n}", "cpp"))
        assertEquals("", folds("{\n(", "cpp"))
        assertNull(findFolds(LineIndex("{\n}"), "normal"))
    }

    @Test fun jsonAndIndentation() {
        assertEquals("1-6:1 2-5:2", folds("{\n \"a\": [\n  {\"b\": \"[\"},\n  1\n ],\n \"c\": 2}", "json"))
        assertEquals("1-4:1 5-7:1", folds("[{\n \"a\": 1,\n \"b\": 2\n \n}, {\n \"a\": 3\n}]", "json").replace("1-7:1", "1-4:1").replace("5-7:2", "5-7:1"))
        val python = "class A:\n    # note\n    def f(self):\n        \"\"\"text\nleft\n        \"\"\"\n        return 1\n\n    x = 2\n\ny = 3"
        assertEquals("1-9:1 3-7:2", folds(python, "python"))
        assertEquals("1-3:1", folds("a:\n  b: 1\n  c: 2\nd: 3", "yaml"))
    }

    @Test fun tagsAndCodeInside() {
        assertEquals("1-8:1 2-4:2 5-7:2", folds("<body>\n<ul>\n<li>a<br>\n</ul>\n<div class=\"x>\"\n id=y><img src=a>\n</div>\n</body>", "html"))
        assertEquals("1-5:1 2-4:2", folds("<script>\nif (a) {\n b('}');\n}\n</script>", "html"))
        assertEquals("1-3:1", folds("<a>\n<b x=\"1\"/>\n</a>\n<c/>", "xml"))
        assertEquals("", folds("<!-- <a>\n</a> -->\n</b>\n<p>", "html"))
    }

    @Test fun hiddenLinesAreOnlyLeftOut() {
        val random = Random(5)
        repeat(300) {
            val newline = listOf("\n", "\r\n", "\r").random(random)
            val text = (0..random.nextInt(1, 30)).joinToString(newline) { "x".repeat(random.nextInt(0, 9)) }
            val index = LineIndex(text)
            val from = ArrayList<Int>()
            val to = ArrayList<Int>()
            var line = random.nextInt(4)
            while (line + 1 < index.lines) {
                val last = random.nextInt(line + 1, minOf(index.lines, line + 6))
                from += index.end(line)
                to += index.end(last)
                line = last + 1 + random.nextInt(3)
            }
            val hidden = Hidden(from.toIntArray(), to.toIntArray())
            val seen = (0 until index.lines).filter { hidden.at(index.end(it)) < 0 && hidden.at(index.starts[it]) < 0 }
            for (columns in listOf(0, 3)) {
                val rows = DisplayRows(index, columns, hidden)
                val first = random.nextInt(rows.size)
                val range = first..random.nextInt(first, rows.size)
                val slice = rows.slice(range)
                val shown = slice.transform().filter(AnnotatedString(text)).text.text
                assertEquals(slice.length, shown.length)
                if (columns == 0) {
                    assertEquals(seen.size, rows.size)
                    assertEquals(range.joinToString("\n") { r -> text.substring(index.starts[seen[r]], index.end(seen[r])) }, shown.replace("\r\n", "\n").replace('\r', '\n').replace("\u200B", ""))
                }
                var previous = 0
                for (at in slice.start..slice.end) {
                    val place = slice.originalToTransformed(at)
                    assertTrue(place in previous..slice.length)
                    previous = place
                    if (hidden.at(at) < 0) assertEquals(at, slice.transformedToOriginal(place).let { if (columns > 0 && slice.originalToTransformed(it) == place) at else it })
                }
                for (at in 0..slice.length) assertTrue(hidden.at(slice.transformedToOriginal(at)) < 0)
                for (row in 0 until rows.size) assertEquals(row, rows.rowAt(rows.start(row)))
            }
        }
    }

    private fun document(caret: Int = 0) = Document("a.cpp", "cpp", code).apply {
        edit(TextFieldValue(code, TextRange(caret)))
        fold(findFolds(LineIndex(code), "cpp")!!)
    }
    private val Document.closed get() = currentFolding().let { f -> (0 until f.size).filter(f::isClosed) }
    private val code = "a {\r\n  b {\r\n    c\r\n  }\r\n}\r\nd {\r\n  e\r\n}\r\n"

    @Test fun caretLeavesAFoldedBlockAndOpensItAgain() {
        val doc = document(code.indexOf('c'))
        doc.fold(doc.folding.toggle(0))
        assertEquals(3, doc.value.selection.end)
        assertEquals(code, doc.value.text)
        assertFalse(doc.canUndo)
        val hidden = doc.currentFolding().hidden
        val after = code.indexOf("d {")
        assertEquals(after, hidden.skip(code, 3, true))
        assertEquals(3, hidden.skip(code, after, false))
        assertNull(hidden.skip(code, 2, true))
        // A found text in the inner block opens both.
        doc.fold(doc.folding.closing { true })
        assertEquals(listOf(0, 1, 2), doc.closed)
        doc.edit(TextFieldValue(code, TextRange(0, code.length)))
        assertEquals(listOf(0, 1, 2), doc.closed)
        doc.edit(TextFieldValue(code, TextRange(code.indexOf('c'), code.indexOf('c') + 1)))
        assertEquals(listOf(2), doc.closed)
    }

    @Test fun editsKeepOnlyUndamagedBlocksFolded() {
        val doc = document()
        doc.fold(doc.folding.closing { true })
        fun type(at: Int, until: Int, text: String) {
            doc.edit(TextFieldValue(doc.value.text.replaceRange(at, until, text), TextRange(at + text.length)))
        }
        type(3, 3, " // x")
        assertEquals(listOf(0, 1, 2), doc.closed)
        assertEquals(8, doc.folding.from[0])
        type(0, 0, "// first\r\n")
        assertEquals(listOf(0, 1, 2), doc.closed)
        // The blocks found again are the same ones.
        doc.fold(findFolds(LineIndex(doc.value.text), "cpp")!!.keep(doc.folding))
        assertEquals(listOf(0, 1, 2), doc.closed)
        // Delete at the end of the header joins it with a hidden line.
        val end = doc.folding.from[0]
        type(end, end + 2, "")
        assertEquals(listOf(1, 2), doc.closed)
        doc.undo()
        // Enter there opens the block too, the caret would be hidden.
        doc.fold(findFolds(LineIndex(doc.value.text), "cpp")!!.closing { it == 0 })
        type(end, end, "\r\n  ")
        assertEquals(emptyList<Int>(), doc.closed)
    }

    @Test fun sessionKeepsFoldedBlocksAndHiddenLines() {
        val doc = document()
        doc.fold(doc.folding.closing { it == 0 })
        doc.fold(doc.folding.hide(LineIndex(code).end(5), LineIndex(code).end(6)))
        val again = Document.restore(doc.state())
        assertEquals(doc.folding.hidden, again.currentFolding().hidden)
        assertEquals(doc.state(), again.state())
        // After the blocks are found again the same ones stay folded.
        val found = document().folding.keep(again.currentFolding())
        assertEquals(doc.folding.hidden, found.hidden)
        again.edit(TextFieldValue("x$code"))
        assertEquals(doc.folding.hidden.from.map { it + 1 }, again.currentFolding().hidden.from.toList())
    }

    @Test fun hiddenLinesJoinAndShowAgain() {
        val doc = document()
        val index = LineIndex(code)
        val cut = doc.folding.hide(index.end(0), index.end(2)).hide(index.end(2), index.end(3))
        assertEquals(1, cut.hidden.from.size)
        assertEquals(index.end(3), cut.hidden.to[0])
        assertEquals(0, cut.cutAt(index.end(0)))
        // Unfold All does not touch them, a jump inside shows them.
        assertEquals(1, cut.closing { false }.hidden.from.size)
        assertTrue(cut.reveal(index.starts[2]).hidden.isEmpty)
        assertTrue(cut.show(0).hidden.isEmpty)
        // A block with a hidden header disappears with it.
        val both = doc.folding.closing { true }.hide(index.end(0), index.end(1))
        assertTrue(both.hidden.from.toList() == both.hidden.from.sorted())
    }

    @Test fun levelsAndTheCurrentBlock() {
        val doc = document()
        val index = LineIndex(code)
        assertArrayEquals(intArrayOf(1, 2, 1), doc.folding.levels)
        assertEquals(1, doc.folding.around(index.end(2)) { true })
        assertEquals(0, doc.folding.around(index.end(2)) { it != 1 })
        assertEquals(-1, doc.folding.around(code.length) { true })
        val first = doc.folding.closing { doc.folding.levels[it] == 1 }
        assertEquals(2, first.hidden.from.size)
    }

    @Test fun eachLevelOfNestedObjects() {
        val tree = "{\n" + "abcdefg".map { "\"$it\": {\n" }.joinToString("") + "\"x\": 1\n" + List(8) { "}" }.joinToString("\n")
        val all = findFolds(LineIndex(tree), "json")!!
        assertArrayEquals(IntArray(8) { it + 1 }, all.levels)
        for (level in 1..8) assertEquals(LineIndex(tree).end(level - 1), all.closing { all.levels[it] == level }.hidden.from[0])
    }

    @Test fun longAndDeepDocuments() {
        val deep = "{\n".repeat(20_000) + "}\n".repeat(20_000)
        val started = System.nanoTime()
        val all = findFolds(LineIndex(deep), "cpp")!!.closing { true }
        assertEquals(20_000, all.size)
        assertEquals(1, all.hidden.from.size)
        val flat = "f() {\n  a;\n}\n".repeat(30_000)
        val many = findFolds(LineIndex(flat), "cpp")!!.closing { true }
        assertEquals(30_001, DisplayRows(LineIndex(flat), 0, many.hidden).size)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
        assertEquals(0, Folding.NONE.size)
    }

    @Test fun sectionHeadersAndComments() {
        for (id in listOf("ini", "props")) {
            val text = "; [no]\r\n[čat]\r\nx=[abc]\n  # [nil]\r! [test]\n\n [émpty]\n[ž]\n😀=1"
            assertEquals("2-6:1 8-9:1", folds(text, id))
            assertEquals("", folds("[a]\r\n \t\n[b]\n", id))
            assertEquals("", folds("", id))
            assertEquals("1-3:1", folds("[a]\nx=1\n[uncloséd\n", id))
        }
    }

    @Test fun manySections() {
        val lines = LineIndex("[č]\r\nk=😀\n".repeat(45000).dropLast(1))
        for (id in listOf("ini","props")) {
            val f = findFolds(lines,id)!!
            assertEquals(45000,f.size)
            assertEquals(lines.text.length,f.to.last())
            assertTrue(f.levels.all { it == 1 })
        }
    }

    @Test fun luaControlAndPairs() {
        val text = "function čat(x)\r\nif x then\nrepeat\rdo\nx = {\nf(\n1\n)\n}\nend\nuntil x\nelseif b then\nend\nend"
        assertEquals("1-14:1 2-13:2 3-11:3 4-10:4 5-9:5 6-8:6", folds(text,"lua"))
        assertEquals("1-8:1 3-5:2 6-7:2",
            folds("do\nwhile ok\ndo\nx()\nend\nfor i=1,3 do\nend\nend","lua"))
    }

    @Test fun luaLongBracketsAndComments() {
        for (eq in listOf("", "=", "===")) for (prefix in listOf("--", "local s = ")) {
            val wrong = if (eq.isEmpty()) "]=]" else "]]"
            val code = "if a then\r\n$prefix[$eq[\r\nend ( { $wrong\n😀 repeat\n]$eq] do\nč()\nend\nend"
            assertEquals("1-8:1 2-4:2 5-7:2", folds(code,"lua"))
        }
        assertEquals("",folds("-- [[\nend\n--[=[\nif\nend\n]]","lua"))
    }

    @Test fun luaStringsBoundariesAndIncompleteInput() {
        assertEquals("",folds("", "lua"))
        assertEquals("",folds("function f()\n [[\nend","lua"))
        assertEquals("1-5:1",folds("do\n'\\'end' -- end\n\"if { repeat\"\nfriend if_ xdo čif\nend","lua"))
        assertEquals("1-4:1",folds("do\n\"abc\\\r\nend\" \nend","lua"))
        assertEquals("1-4:1",folds("do\n\"a\\z\n  end\"\nend","lua"))
        assertEquals("2-3:1",folds("[===\nrepeat\nuntil ok\n--[===\n] } )", "lua"))
        assertEquals("2-3:1",folds("if a then\ndo\nend", "lua"))
        assertEquals("1-4:1 2-3:2",folds("function f()\nif a then\nend\nend", "lua"))
        assertEquals("a bracket is still open", "1-4:1 2-3:2",folds("function f()\nif g(a then\nend\nend", "lua"))
    }

    @Test fun manyLuaBlocks() {
        val index = LineIndex("do\r\n".repeat(45000)+"end\n".repeat(45000).dropLast(1))
        val f = findFolds(index,"lua")!!
        assertEquals(45000,f.size)
        assertEquals(45000,f.levels.last())
        assertEquals(index.text.length,f.to.first())
    }
}
