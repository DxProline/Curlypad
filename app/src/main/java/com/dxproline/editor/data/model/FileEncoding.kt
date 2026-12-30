package com.dxproline.editor.data.model

import java.nio.charset.Charset

/**
 * An entry of the Encoding menu of Notepad++. [path] is its place there, [names] are names of the character set
 * in Java and in Android, the first known one is used.
 */
class FileEncoding private constructor(val path: String, private val names: List<String>, val hasBom: Boolean = false) {
    val label = path.substringAfterLast('/')
    /** What the session remembers, together with [hasBom]. */
    val charsetName get() = names.first()
    val isUnicode get() = charsetName.startsWith("UTF")
    /** Null when this phone does not know it. */
    val charset: Charset? by lazy { names.firstOrNull { runCatching { Charset.isSupported(it) }.getOrDefault(false) }?.let(Charset::forName) }
    override fun toString() = label

    companion object {
        /** ANSI is the code page of Czech Windows. A phone has no code page of its own. */
        val ANSI = FileEncoding("ANSI", listOf("windows-1250"))
        val UTF8 = FileEncoding("UTF-8", listOf("UTF-8"))
        val UTF8_BOM = FileEncoding("UTF-8-BOM", listOf("UTF-8"), true)
        val UTF16_BE = FileEncoding("UTF-16 BE BOM", listOf("UTF-16BE"), true)
        val UTF16_LE = FileEncoding("UTF-16 LE BOM", listOf("UTF-16LE"), true)
        val basic = listOf(ANSI, UTF8, UTF8_BOM, UTF16_BE, UTF16_LE)

        private val others = """
            Arabic/ISO 8859-6=ISO-8859-6
            Arabic/OEM 720=IBM720,x-IBM720,cp720,ibm-720_P100-1997
            Arabic/Windows-1256=windows-1256
            Baltic/ISO 8859-4=ISO-8859-4
            Baltic/ISO 8859-13=ISO-8859-13
            Baltic/OEM 775=IBM775
            Baltic/Windows-1257=windows-1257
            Celtic/ISO 8859-14=ISO-8859-14
            Cyrillic/ISO 8859-5=ISO-8859-5
            Cyrillic/KOI8-R=KOI8-R
            Cyrillic/KOI8-U=KOI8-U
            Cyrillic/Macintosh=x-mac-cyrillic,x-MacCyrillic
            Cyrillic/OEM 855=IBM855
            Cyrillic/OEM 866=IBM866
            Cyrillic/Windows-1251=windows-1251
            Central European/OEM 852=IBM852
            Chinese/Big5 (Traditional)=Big5
            Chinese/GB2312 (Simplified)=GBK
            Eastern European/ISO 8859-2=ISO-8859-2
            Greek/ISO 8859-7=ISO-8859-7
            Greek/OEM 737=IBM737,x-IBM737
            Greek/OEM 869=IBM869
            Greek/Windows-1253=windows-1253
            Hebrew/ISO 8859-8=ISO-8859-8
            Hebrew/OEM 862=IBM862
            Hebrew/Windows-1255=windows-1255
            Japanese/Shift-JIS=windows-31j,Shift_JIS
            Korean/Windows 949=x-windows-949,ms949
            Korean/EUC-KR=EUC-KR
            North European/OEM 861 : Icelandic=IBM861
            North European/OEM 865 : Nordic=IBM865
            Thai/TIS-620=TIS-620
            Turkish/ISO 8859-3=ISO-8859-3
            Turkish/ISO 8859-9=ISO-8859-9
            Turkish/OEM 857=IBM857
            Turkish/Windows-1254=windows-1254
            Western European/ISO 8859-1=ISO-8859-1
            Western European/ISO 8859-15=ISO-8859-15
            Western European/OEM 850=IBM850
            Western European/OEM 858=IBM00858
            Western European/OEM 860 : Portuguese=IBM860
            Western European/OEM 863 : French=IBM863
            Western European/OEM-US : CP437=IBM437
            Western European/Windows-1252=windows-1252
            Vietnamese/Windows-1258=windows-1258
        """.trimIndent().lines().map { line ->
            FileEncoding("Character sets/" + line.substringBefore('='), line.substringAfter('=').split(','))
        }
        val entries = basic + others
        private val byPath = entries.associateBy { it.path } + ("Character sets/Central European/Windows-1250" to ANSI)

        fun ofMenu(path: String): FileEncoding? = byPath[path]

        fun from(charsetName: String, hasBom: Boolean): FileEncoding =
            entries.firstOrNull { it.charsetName == charsetName && it.hasBom == hasBom } ?: UTF8
    }
}

/** A character that an encoding does not have. */
data class MissingCharacter(val codePoint: Int, val count: Int)
