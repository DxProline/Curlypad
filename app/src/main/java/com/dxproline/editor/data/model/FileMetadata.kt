package com.dxproline.editor.data.model

data class FileMetadata(
    val uri: String,
    val name: String,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
    val canWrite: Boolean = false,
    /** Null when the provider does not tell, and for a restored tab until its file is checked again. */
    val lastModified: Long? = null,
)

/** An entry of the list at the end of the File menu. */
data class RecentFile(val uri: String, val name: String)

enum class LineEnding(val label: String) {
    NONE("No EOL"), LF("LF"), CRLF("CRLF"), CR("CR"), MIXED("Mixed");

    companion object {
        fun detect(text: String): LineEnding {
            var result = NONE
            var i = 0
            while (i < text.length) {
                val ending = when (text[i++]) {
                    '\n' -> LF
                    '\r' -> if (text.getOrNull(i) == '\n') {
                        i++
                        CRLF
                    } else CR
                    else -> continue
                }
                if (result != NONE && result != ending) return MIXED
                result = ending
            }
            return result
        }
    }
}

data class DecodedText(
    val text: String,
    val format: FileEncoding = FileEncoding.UTF8,
    val lineEnding: LineEnding = LineEnding.detect(text),
)
