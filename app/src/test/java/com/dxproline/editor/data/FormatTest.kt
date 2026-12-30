package com.dxproline.editor.data

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.*
import com.dxproline.editor.data.storage.SessionStore
import com.dxproline.editor.data.storage.TextFileCodec
import com.dxproline.editor.data.storage.UnsupportedText
import com.dxproline.editor.editor.EditorController
import com.dxproline.editor.ui.editor.DisplayRows
import com.dxproline.editor.ui.editor.LineIndex
import com.dxproline.editor.ui.editor.NppMenu
import com.dxproline.editor.ui.editor.withNewlinesOf
import com.dxproline.editor.utils.Summary
import com.dxproline.editor.utils.lineEdit
import com.dxproline.editor.utils.position
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class FormatTest {
    private val accented = "Ťhě qůíčk břówň fóx!\r\njúmpš ověr ťhé ďóg – „yes“ €"
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun refused(block: () -> Unit) = assertThrows(UnsupportedText::class.java) { block() }

    @Test fun everyEncodingReturnsTheSameBytesAndText() {
        assertArrayEquals(bytes(0xEC, 0x9A, 0x8A, 0x80), TextFileCodec.encode("ěšŠ€", FileEncoding.ANSI))
        assertArrayEquals(bytes(0xFE, 0xFF, 0x01, 0x1B), TextFileCodec.encode("ě", FileEncoding.UTF16_BE))
        assertArrayEquals(bytes(0xFF, 0xFE, 0x1B, 0x01), TextFileCodec.encode("ě", FileEncoding.UTF16_LE))
        assertArrayEquals(bytes(0xEF, 0xBB, 0xBF), TextFileCodec.encode("", FileEncoding.UTF8_BOM))
        for (format in FileEncoding.basic) for (text in listOf("", "a", accented, "\r", "a\rb\n")) {
            val read = TextFileCodec.decode(TextFileCodec.encode(text, format), exact = format)
            assertEquals(text, read.text)
            // Without a mark an empty or plain English file cannot tell its encoding.
            if (format.isUnicode) assertSame(format, read.format)
        }
        assertSame(FileEncoding.ANSI, TextFileCodec.decode(TextFileCodec.encode(accented, FileEncoding.ANSI)).format)
        assertEquals(accented, TextFileCodec.decode(TextFileCodec.encode(accented, FileEncoding.ANSI)).text)
    }

    @Test fun allCharacterSetsOfTheMenuWork() {
        val menu = NppMenu.parse(File("src/main/res/raw/npp_menu.txt").readText()).first { it.label == "Encoding" }
        val sets = menu.children!!.first { it.label == "Character sets" }.children!!
            .flatMap { group -> group.children!!.map { "Character sets/${group.label}/${it.label}" } }
        assertEquals(46, sets.size)
        for (path in sets) {
            val format = FileEncoding.ofMenu(path) ?: error(path)
            if (format.charset == null) {
                // Java on the desktop lacks them, Android has them.
                assertTrue(format.label, format.label in setOf("ISO 8859-14", "OEM 720"))
                continue
            }
            val all = ByteArray(224) { (it + 32).toByte() }
            // Bytes without a meaning are refused, all others come back unchanged.
            for (byte in all) {
                val one = byteArrayOf('a'.code.toByte(), byte)
                val text = try { TextFileCodec.decode(one, exact = format).text } catch (_: UnsupportedText) { continue }
                assertArrayEquals("$path $byte", one, TextFileCodec.encode(text, format))
            }
            assertSame(format, FileEncoding.from(format.charsetName, format.hasBom))
        }
        val cyrillic = FileEncoding.ofMenu("Character sets/Cyrillic/Windows-1251")!!
        assertEquals("Привет", TextFileCodec.decode(TextFileCodec.encode("Привет", cyrillic), exact = cyrillic).text)
        val japanese = FileEncoding.ofMenu("Character sets/Japanese/Shift-JIS")!!
        assertEquals("日本語", TextFileCodec.decode(TextFileCodec.encode("日本語", japanese), exact = japanese).text)
    }

    @Test fun chosenEncodingWinsOverThePreviousOne() {
        val cyrillic = FileEncoding.ofMenu("Character sets/Cyrillic/Windows-1251")
        refused { TextFileCodec.decode(bytes(0x61, 0xE9), hint = cyrillic, exact = FileEncoding.UTF8) }
        assertEquals("ř", TextFileCodec.decode("ř".toByteArray(), hint = cyrillic, exact = FileEncoding.UTF8).text)
        assertEquals("aй", TextFileCodec.decode(bytes(0x61, 0xE9), hint = cyrillic).text)
        // Shift-JIS uses bytes that ANSI does not have. The file still opens, then the user can choose.
        val japanese = FileEncoding.ofMenu("Character sets/Japanese/Shift-JIS")!!
        val file = TextFileCodec.encode("ソ表ー", japanese)
        assertEquals("ISO 8859-1", TextFileCodec.decode(file).format.label)
        assertEquals("ソ表ー", TextFileCodec.decode(file, exact = japanese).text)
    }

    @Test fun damagedAndBinaryFilesAreRefused() {
        refused { TextFileCodec.decode(bytes(0xFF, 0xFE, 0x41)) }
        refused { TextFileCodec.decode(bytes(0xFE, 0xFF, 0xD8, 0x00)) }
        refused { TextFileCodec.decode("abcdef".toByteArray(Charsets.UTF_16LE)) }
        // A few control characters are shown as they are, as in Notepad++.
        assertEquals("a\u0000b", TextFileCodec.decode(bytes(0x61, 0x00, 0x62)).text)
        refused { TextFileCodec.decode(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D)) }
        refused { TextFileCodec.decode(bytes(0xEF, 0xBB, 0xBF, 0xFF)) }
        refused { TextFileCodec.decode(bytes(0x61, 0xE9), exact = FileEncoding.UTF8) }
        assertEquals("aé", TextFileCodec.decode(bytes(0x61, 0xE9)).text)
        // The choice of the user wins also for bytes that could be UTF-8.
        assertEquals("Ä›", TextFileCodec.decode("ě".toByteArray(), exact = FileEncoding.ANSI).text)
        assertEquals("Ä›", TextFileCodec.decode("ě".toByteArray(), hint = FileEncoding.ANSI).text)
        assertEquals("ě", TextFileCodec.decode("ě".toByteArray(), hint = FileEncoding.UTF16_LE).text)
    }

    @Test fun missingCharactersStopTheConversion() {
        val doc = Document("a", "normal", "ě 日 😀 日")
        val missing = doc.convertEncoding(FileEncoding.ANSI)
        assertEquals(listOf(MissingCharacter("日".codePointAt(0), 2), MissingCharacter("😀".codePointAt(0), 1)), missing)
        assertSame(FileEncoding.UTF8, doc.format)
        assertFalse(doc.modified)
        assertFalse(doc.canUndo)
        assertTrue(TextFileCodec.warning(FileEncoding.ANSI, missing).contains("日 (2×), 😀 (1×)"))
        refused { TextFileCodec.encode("日", FileEncoding.ANSI) }
        refused { TextFileCodec.encode("a\uD800", FileEncoding.UTF16_LE) }
    }

    @Test fun conversionIsAChangeThatUndoReturns() {
        val doc = Document("a.txt", "normal", accented, FileMetadata("u", "a.txt", canWrite = true))
        assertTrue(doc.convertEncoding(FileEncoding.UTF16_LE).isEmpty())
        assertTrue(doc.modified)
        doc.edit(TextFieldValue(accented + "x"))
        doc.undo()
        assertSame(FileEncoding.UTF16_LE, doc.format)
        doc.undo()
        assertSame(FileEncoding.UTF8, doc.format)
        assertFalse(doc.modified)
        doc.redo()
        assertSame(FileEncoding.UTF16_LE, doc.format)
        doc.markSaved(doc.snapshot(), doc.file!!)
        assertFalse(doc.modified)
        doc.undo()
        assertTrue(doc.modified)
        // An empty new tab only takes the encoding over.
        val blank = Document("new 1", "normal")
        blank.convertEncoding(FileEncoding.ANSI)
        assertTrue(blank.isBlank && !blank.modified && !blank.canUndo)
    }

    @Test fun lineEndingsAreConvertedInOneStep() {
        val doc = Document("a", "normal", "a\r\nb\nc\rd")
        assertEquals(LineEnding.MIXED, doc.lineEnding)
        doc.edit(TextFieldValue(doc.value.text, TextRange(8, 3)))
        assertTrue(doc.convertLineEndings(LineEnding.CR, 100))
        assertEquals("a\rb\rc\rd", doc.value.text)
        assertEquals(TextRange(7, 2), doc.value.selection)
        assertTrue(doc.convertLineEndings(LineEnding.CRLF, 100))
        assertEquals("a\r\nb\r\nc\r\nd", doc.value.text)
        assertEquals(TextRange(10, 3), doc.value.selection)
        doc.undo()
        doc.undo()
        assertEquals("a\r\nb\nc\rd", doc.value.text)
        assertFalse(doc.modified)
        assertFalse(doc.convertLineEndings(LineEnding.CRLF, 9))
        assertFalse(doc.modified)
        // Without any line the choice waits for the first Enter.
        val single = Document("b", "normal", "abc")
        assertTrue(single.convertLineEndings(LineEnding.CR, 100))
        assertFalse(single.modified)
        assertEquals("abc\r", EditorController.enter("abc", 3, 3, single.defaultNewline).text)
        assertEquals("x\ry", single.withNewlinesOf("x\r\ny"))
    }

    @Test fun marksOfChangesStayWhenLineEndingsChange() {
        val doc = Document("a", "normal", "a\nb\nc")
        doc.edit(TextFieldValue("a\nbx\nc", TextRange(4)))
        assertEquals(setOf(1), doc.changes)
        doc.convertLineEndings(LineEnding.CRLF)
        assertEquals(setOf(1), doc.changes)
        doc.markSaved(doc.snapshot(), FileMetadata("u", "a"))
        doc.undo()
        assertEquals("a\nbx\nc", doc.value.text)
        assertEquals(emptySet<Int>(), doc.changes)
        assertEquals(setOf(1), doc.savedChanges)
    }

    @Test fun macintoshLinesAreLines() {
        val text = "one\rtwo\r\nthree\nfour\r"
        val index = LineIndex(text)
        assertEquals(listOf(0, 4, 9, 15, 20), index.starts.toList())
        assertEquals(listOf(3, 7, 14, 19, 20), List(5) { index.end(it) })
        assertEquals(3 to 2, position(text, 10))
        assertEquals(5, Summary(text, 0, 0).lines)
        assertEquals(9, EditorController.goToLine(text, 3))
        assertEquals("one\rone\rtwo", EditorController.duplicate("one\rtwo", 1, 1).text)
        assertEquals("  a\r  \rb", EditorController.enter("  a\rb", 3, 3).text)
        val rows = DisplayRows(index)
        val shown = rows.slice(0..4).transform().filter(androidx.compose.ui.text.AnnotatedString(text)).text.text
        assertEquals("one\ntwo\r\nthree\nfour\n", shown)
        assertEquals(1, lineEdit("a\rb\rc", "a\rxb\rc", 3).first)
    }

    /** The index that follows typing must equal the one made from the whole text. */
    @Test fun fastIndexEqualsTheFullOne() {
        val random = java.util.Random(1)
        var text = "line\r\nnext\rlast\n".repeat(200)
        var index = LineIndex(text)
        repeat(3000) {
            val at = random.nextInt(text.length + 1)
            val piece = listOf("x", "é", "\r", "\n", "xy", "\r\n")[random.nextInt(6)]
            text = text.substring(0, at) + piece + text.substring(at)
            index = index.updated(text)
            val full = LineIndex(text)
            assertArrayEquals(full.starts, index.starts)
            assertEquals(full.bytesTo(text.length), index.bytesTo(text.length))
            if (it % 50 == 0) for (line in 0 until full.lines) assertEquals(full.end(line), index.end(line))
        }
    }

    @Test fun sessionKeepsTheEncodingOfTheTextAndOfTheFile() {
        val folder = Files.createTempDirectory("session").toFile()
        val doc = Document("a.txt", "normal", accented, FileMetadata("u", "a.txt"), FileEncoding.ANSI)
        doc.convertEncoding(FileEncoding.UTF16_BE)
        SessionStore(folder).save(SessionState(listOf(doc.state()), doc.id, emptyList()), 1)
        val back = Document.restore(SessionStore(folder).load()!!.tabs.single())
        assertSame(FileEncoding.UTF16_BE, back.format)
        assertSame(FileEncoding.ANSI, back.originalFormat)
        assertTrue(back.modified)
        folder.deleteRecursively()
    }
}
