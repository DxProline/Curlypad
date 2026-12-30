package com.dxproline.editor.ui.editor

import org.junit.Assert.*

abstract class FoldCases105 {
    protected fun checkBlocks(language: String, sample: String, expected: String) {
        for (sep in listOf("\n", "\r\n", "\r")) {
            val text = sample.replace("\n", sep)
            val index = LineIndex(text)
            val folds = requireNotNull(findFolds(index, language)) { language }
            val actual = (0 until folds.size).joinToString(" ") {
                "${index.lineAt(folds.from[it]) + 1}-${index.lineAt(folds.to[it]) + 1}"
            }
            assertEquals(language, expected, actual)
            // Every truncated prefix must be safe, with valid, ordered ranges.
            for (end in text.indices) {
                val partial = findFolds(LineIndex(text.take(end)), language)!!
                for (i in 0 until partial.size) {
                    assertTrue(partial.from[i] in 0 until partial.to[i] && partial.to[i] <= end)
                    if (i > 0) assertTrue(partial.from[i] > partial.from[i - 1])
                }
            }
        }
    }

    protected fun measure(language: String, sample: String) {
        val bytes = 2 * 1024 * 1024
        val unit = sample + "\n"
        val text = unit.repeat(bytes / unit.length).padEnd(bytes)
        assertEquals(bytes, text.toByteArray().size)
        val start = System.nanoTime()
        val found = requireNotNull(findFolds(LineIndex(text), language))
        val ms = (System.nanoTime() - start) / 1_000_000
        println("FOLD105 $language $bytes $ms ${found.size}")
        assertTrue(found.size >= bytes / unit.length)
    }

}
