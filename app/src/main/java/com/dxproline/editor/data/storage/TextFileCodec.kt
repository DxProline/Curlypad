package com.dxproline.editor.data.storage

import com.dxproline.editor.data.model.DecodedText
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.MissingCharacter
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

class UnsupportedText(message: String) : IOException(message)

/**
 * Bytes of a file and text of the editor. A file is read only when saving the unchanged text gives the same bytes
 * again, and a text is written only when reading gives the same text. So nothing is ever replaced by a question mark.
 */
object TextFileCodec {
    private const val BINARY = "This looks like a binary file. Only text files can be opened."

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private val signatures = listOf(
        FileEncoding.UTF8_BOM to bytes(0xEF, 0xBB, 0xBF),
        FileEncoding.UTF16_BE to bytes(0xFE, 0xFF),
        FileEncoding.UTF16_LE to bytes(0xFF, 0xFE),
    )

    private fun ByteArray.startsWith(start: ByteArray) = size >= start.size && start.indices.all { this[it] == start[it] }

    private fun charsetOf(format: FileEncoding) = format.charset
        ?: throw UnsupportedText("This device does not support the encoding ${format.label}.")

    private fun read(bytes: ByteArray, from: Int, charset: Charset): String? = try {
        // Unlike String(bytes), a new decoder reports malformed bytes instead of replacing them.
        charset.newDecoder().decode(ByteBuffer.wrap(bytes, from, bytes.size - from)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun write(text: CharSequence, charset: Charset): ByteBuffer? = try {
        charset.newEncoder().encode(CharBuffer.wrap(text))
    } catch (_: CharacterCodingException) {
        null
    }

    private fun ByteBuffer.toArray(start: ByteArray = ByteArray(0)) =
        start.copyOf(start.size + remaining()).also { get(it, start.size, remaining()) }

    /** Characters of [text] that [format] does not have, each one once. */
    fun missing(text: String, format: FileEncoding): List<MissingCharacter> {
        val charset = charsetOf(format)
        val counts = LinkedHashMap<Int, Int>()
        val known = HashMap<Int, Boolean>()
        var i = 0
        while (i < text.length) {
            val code = text.codePointAt(i)
            i += Character.charCount(code)
            if (code < 128 && format.isUnicode) continue
            val fits = if (format.isUnicode) code !in 0xD800..0xDFFF else known.getOrPut(code) {
                // Some encoders quietly take a similar letter or leave a character out.
                val letter = String(Character.toChars(code))
                write(letter, charset)?.let { read(it.toArray(), 0, charset) } == letter
            }
            if (!fits) counts[code] = (counts[code] ?: 0) + 1
        }
        return counts.map { MissingCharacter(it.key, it.value) }
    }

    /** The exact bytes of a file with [text]. Line endings are written as they are. */
    fun encode(text: String, format: FileEncoding): ByteArray {
        val missing = missing(text, format)
        if (missing.isNotEmpty()) throw UnsupportedText(warning(format, missing))
        val start = signatures.firstOrNull { it.first === format }?.second ?: ByteArray(0)
        return write(text, charsetOf(format))?.toArray(start) ?: throw UnsupportedText("The text cannot be saved in ${format.label}.")
    }

    fun warning(format: FileEncoding, missing: List<MissingCharacter>): String {
        if (missing.any { it.codePoint in 0xD800..0xDFFF })
            return "The text contains an incomplete character, so it cannot be saved in ${format.label}."
        val list = missing.joinToString(limit = 8) { String(Character.toChars(it.codePoint)) + " (${it.count}×)" }
        return "${format.label} does not have these characters: $list. Use Encoding > Convert to UTF-8 or remove them."
    }

    /**
     * A file with a byte order mark is what the mark says. Another one is UTF-8, or ANSI when it is not valid UTF-8,
     * as in Notepad++. [hint] is the encoding the file had in the editor before, [exact] the one the user chose.
     */
    fun decode(bytes: ByteArray, hint: FileEncoding? = null, exact: FileEncoding? = null): DecodedText {
        if (exact != null && !exact.isUnicode) return eightBit(bytes, exact)
        for ((format, start) in signatures) if (bytes.startsWith(start)) {
            val text = read(bytes, start.size, charsetOf(format)) ?: throw UnsupportedText("This file is damaged. It is not valid ${format.label}.")
            if (hasControls(text)) throw UnsupportedText(BINARY)
            return DecodedText(text, format)
        }
        if (exact == null && hint != null && !hint.isUnicode) return eightBit(bytes, hint)
        val text = read(bytes, 0, Charsets.UTF_8)
        if (text != null) {
            if (hasControls(text)) throw UnsupportedText(BINARY)
            return DecodedText(text, FileEncoding.UTF8)
        }
        if (exact != null) throw UnsupportedText("This file is not valid UTF-8.")
        return try {
            eightBit(bytes, FileEncoding.ANSI)
        } catch (error: UnsupportedText) {
            // Every byte has a meaning in Latin 1. So the file opens and the user can choose the right encoding.
            if (error.message == BINARY) throw error
            eightBit(bytes, FileEncoding.ofMenu("Character sets/Western European/ISO 8859-1")!!)
        }
    }

    private fun eightBit(bytes: ByteArray, format: FileEncoding): DecodedText {
        val text = read(bytes, 0, charsetOf(format))
        if (text != null && hasControls(text)) throw UnsupportedText(BINARY)
        if (text == null || write(text, charsetOf(format))?.toArray()?.contentEquals(bytes) != true)
            throw UnsupportedText("This file is not a text in ${format.label}.")
        return DecodedText(text, format)
    }

    /** A few control characters, for example colors of a terminal, may be in a text. A program, an archive or a picture is full of them. */
    private fun hasControls(text: String): Boolean {
        val count = text.count { it < ' ' && it != '\t' && it != '\n' && it != '\r' && it != '\u000C' }
        return count > 3 && count > text.length / 20
    }
}
