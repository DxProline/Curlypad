package com.dxproline.editor.syntax

import com.dxproline.editor.functionlist.Outline
import java.io.File
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

/** Coloring and the Function List have to come to an end with any text in any language. */
class DamagedTextTest {
    private fun color(language: Language, text: String) {
        val lexer = language.lexer ?: return
        var state = 0
        var start = 0
        while (start <= text.length) {
            val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            state = lexer.line(text, start, end, state, Tokens())
            start = end + 1
        }
    }

    @Test(timeout = 10_000) fun aCommentWordInsideOfAnInstruction() {
        for (line in listOf("#If PREMIUM Then", "#PREMIUM", "#If x ' note", "#If x REM note", "#REM")) color(Languages["vb"], line)
        val tokens = Tokens()
        Languages["vb"].lexer!!.line("#If PREMIUM Then", 0, 16, 0, tokens)
        assertEquals(16, tokens.list.last().end)
        assertEquals(1, tokens.list.size)
    }

    @Test(timeout = 180_000) fun damagedSamplesInAllLanguages() {
        val random = Random(87)
        val samples = File("src/test/resources/samples").listFiles()!!.sortedBy { it.name }.map { it.readText() }
        val odd = listOf("REM", "#", "'", "\"", "/*", "*/", "<!--", "<?php", "?>", "{-", "=begin", "\\", "$", $$"${", "@", "%", "`", "\"\"\"", "<<EOF", "[[", "]]", "\uD83D", "\u0000", "\t", "::", "0x", "1e+", "--[[", "'''")
        for (language in Languages.all) for (sample in samples) repeat(4) {
            val text = StringBuilder(sample)
            repeat(random.nextInt(1, 12)) {
                val at = random.nextInt(text.length + 1)
                when (random.nextInt(3)) {
                    0 -> text.delete(at, minOf(text.length, at + random.nextInt(1, 20)))
                    1 -> text.insert(at, odd.random(random))
                    else -> if (at < text.length) text.setCharAt(at, random.nextInt(1, 400).toChar())
                }
            }
            try {
                color(language, text.toString())
                if (it == 0) Outline.of(text.toString(), language.id)
            } catch (problem: Exception) {
                throw AssertionError("${language.id}: ${text.toString().take(300)}", problem)
            }
        }
    }
}
