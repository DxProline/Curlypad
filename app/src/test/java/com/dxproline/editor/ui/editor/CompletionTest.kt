package com.dxproline.editor.ui.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.storage.CompletionMode
import com.dxproline.editor.utils.isWordElsewhere
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class CompletionTest {
    private fun words(text: String, asked: Completion.Asked = Completion.Asked.TYPING) = offers(text, text.length, asked, CompletionMode.WORDS, null)

    @Test fun aCompleteWordOffersNothing() {
        assertTrue(isWordElsewhere("Jimmy Jimmy", 11))
        assertFalse(isWordElsewhere("Jimmys Jimmy", 12))
        assertFalse(isWordElsewhere("Jimmy", 5))
        assertEquals(listOf("Jimmys"), words("Jimmys Jimmy").map { it.word })
        assertEquals(emptyList<String>(), words("Jimmy Jimmys Jimmy").map { it.word })
        assertEquals(listOf("Jimmys"), words("Jimmy Jimmys Jimmy", Completion.Asked.WORD).map { it.word })
    }

    @Test fun theLastWrittenWordsAreFirstInTheStrip() {
        val text = "sa sb sc sd s"
        assertEquals(listOf("sd", "sc", "sb"), nearest(words(text), text).map { it.word })
    }

    @Test fun onlyASingleLineEndIsEnter() {
        fun at(text: String, caret: Int = text.length, composition: TextRange? = null) = TextFieldValue(text, TextRange(caret), composition)
        assertTrue(isEnter(at("J"), at("J\n")))
        assertTrue(isEnter(at("Jx", 1), at("J\nx", 2)))
        assertTrue(isEnter(at("Ř", 1, TextRange(0, 1)), at("Ř\n")))
        assertFalse(isEnter(at("J"), at("J\nx")))
        assertFalse(isEnter(at("J"), at("K\n")))
        assertFalse(isEnter(at("J"), at("J\n", 2, TextRange(0, 2))))
        assertFalse(isEnter(at("J"), at("Ji")))
    }

    @Test fun enterLeavesAnOldListAlone() {
        val completion = Completion()
        completion.asked = Completion.Asked.TYPING
        completion.words = words("Jimmy J")
        assertEquals("Jimmy", completion.forEnter("Jimmy J", 7, true)?.word)
        assertNull(completion.forEnter("Jimmy J", 7, false))
        assertNull(completion.forEnter("Jimmy Ja", 8, true))
        completion.asked = null
        assertNull(completion.forEnter("Jimmy J", 7, true))
    }

    /** The keyboard, which made room for the menu, may be gone only after the hint was asked for there. */
    @Test fun aHintFromTheMenuStaysWhenTheKeyboardGoes() {
        val completion = Completion()
        completion.asked = Completion.Asked.TYPING
        completion.showHint(command = true)
        completion.keyboardGone()
        assertTrue(completion.hint)
        assertNull(completion.asked)
        completion.close()
        assertFalse(completion.hint)
        completion.showHint()
        completion.keyboardGone()
        assertFalse(completion.hint)
    }
}
