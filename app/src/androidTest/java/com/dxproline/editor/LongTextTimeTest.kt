package com.dxproline.editor

import android.util.Log
import com.dxproline.editor.functionlist.Outline
import com.dxproline.editor.search.*
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.ui.editor.Highlighter
import com.dxproline.editor.ui.editor.LineIndex
import com.dxproline.editor.ui.editor.findFolds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regular expressions of Android copy the whole text for every new search. A computer does not, so its tests cannot find such a slow place. */
class LongTextTimeTest {
    private fun milliseconds(action: () -> Unit) = System.nanoTime().let { action(); (System.nanoTime() - it) / 1_000_000 }

    private val piece = """
        # number
        cat <<EOF
        Some text
        EOF
        x = <<~TEXT
          Some text
        TEXT
        echo <<<END
        END;
        def name?(a, b: :c, d: :[]) { |one| a << :one }
        if [ -d "a" ]; then for f in *.txt; do case "a" in a*) echo ${'$'}{a} ;; esac; done; fi
        call(:<=>, :+, "text", 'text', %w[a b], 12.5) /* text */ // text
        BEGIN IF a > 1 THEN UPDATE b SET c = 1; END IF; END;
        <a href="b">c</a>

    """.trimIndent()

    @Test fun colorsAndBlocksOfEveryLanguage() {
        val index = LineIndex(piece.repeat(1_500_000 / piece.length))
        val slow = ArrayList<String>()
        for (language in Languages.all) {
            val lexer = language.lexer ?: continue
            lateinit var colors: Highlighter
            val color = milliseconds { colors = Highlighter(lexer, index).upTo(index.lines) }
            val fold = milliseconds { findFolds(index, language.id, colors) }
            val list = milliseconds { Outline.of(index.text, language.id) }
            Log.i("DxTiming", "${language.id}: colors=$color blocks=$fold functions=$list ms")
            if (color > 5000 || fold > 5000 || list > 15_000) slow += "${language.id} $color $fold $list"
        }
        assertTrue("$slow", slow.isEmpty())
    }

    @Test fun aCommentWithoutAnEndIsNotSlow() {
        for ((language, mark) in listOf("css" to "/*", "json5" to "/*", "latex" to "$$")) {
            val index = LineIndex(mark + "\n" + "a { color: red; }\n".repeat(60_000))
            val lexer = Languages[language].lexer!!
            val time = milliseconds { Highlighter(lexer, index).upTo(index.lines) }
            Log.i("DxTiming", "$language with an open comment: $time ms")
            assertTrue("$language $time ms", time < 3000)
        }
    }

    @Test fun functionsOfAnotherShape() {
        for ((name, language, text) in listOf(
            Triple("XML with many names", "xml", "<item id=\"name\">a</item>\n".repeat(60_000)),
            Triple("JavaScript on one line", "javascript.js", "function name(a){return a<<1;}".repeat(40_000)),
            Triple("Kotlin on one line", "kotlin", "fun name(a: Int) { } ".repeat(40_000)),
            Triple("Bash with long lines", "bash", ("cat <<EOF1 <<EOF2 ".repeat(2_500) + "\nEOF1\nEOF2\n").repeat(20)),
            Triple("Ruby with long lines", "ruby", ("def name(a) a << :[] end; ".repeat(1_800) + "\n").repeat(20)),
        )) {
            val index = LineIndex(text)
            val time = milliseconds {
                Languages[language].lexer?.let { findFolds(index, language, Highlighter(it, index).upTo(index.lines)) }
                Outline.of(text, language)
            }
            Log.i("DxTiming", "$name: $time ms")
            assertTrue("$name $time ms", time < 15_000)
        }
    }

    @Test fun aBackwardSearchFindsAWholeWord() {
        val text = piece.repeat(1_500_000 / piece.length) + "longest"
        lateinit var found: SearchResult<Found?>
        val time = milliseconds { found = TextSearch(SearchQuery("\\w+", SearchMode.REGEX)).findPrevious(text, Selection(text.length)) }
        Log.i("DxTiming", "backward search: $time ms")
        assertEquals(text.length - 7, found.valueOrFail()?.start)
    }

    private fun <T> SearchResult<T>.valueOrFail(): T = when (this) {
        is SearchResult.Ok -> value
        else -> throw AssertionError("$this")
    }
}
