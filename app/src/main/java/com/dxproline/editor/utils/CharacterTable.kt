package com.dxproline.editor.utils

import com.dxproline.editor.data.model.FileEncoding
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Edit > Character Panel: the 256 characters of an encoding with one byte, as asciiListView.cpp shows them. */
class CharacterRow(val value: Int, val text: String?) {
    val hex = value.toString(16).uppercase().padStart(2, '0')
    private val code = text?.codePointAt(0) ?: 0
    val shown = when {
        text == null -> ""
        value < 32 -> controls[value]
        value == 32 -> "Space"
        value == 127 -> "DEL"
        code == 0xA0 -> "NBSP"
        code == 0xAD -> "SHY"
        else -> text
    }
    private val written = text != null && (value >= 32 && value != 127 || value in listOf(9, 10, 13))
    val htmlName = names[code]?.takeIf { written }?.let { "&$it;" }.orEmpty()
    val decimal = if (written) "&#$code;" else ""
    val hexadecimal = if (written) "&#x${code.toString(16)};" else ""

    companion object {
        private val controls = "NULL SOH STX ETX EOT ENQ ACK BEL BS TAB LF VT FF CR SO SI DLE DC1 DC2 DC3 DC4 NAK SYN ETB CAN EM SUB ESC FS GS RS US".split(' ')
        /** Names of HTML 5 for the characters of the Windows encodings. */
        private val names: Map<Int, String> = buildMap {
            ("9 Tab 10 NewLine 33 excl 34 quot 35 num 36 dollar 37 percnt 38 amp 39 apos 40 lpar 41 rpar 42 ast 43 plus 44 comma 45 minus 46 period 47 sol 58 colon " +
                "59 semi 60 lt 61 equals 62 gt 63 quest 64 commat 91 lbrack 92 bsol 93 rbrack 94 Hat 95 lowbar 96 grave 123 lbrace 124 vert 125 rbrace " +
                "160 nbsp 161 iexcl 162 cent 163 pound 164 curren 165 yen 166 brvbar 167 sect 168 uml 169 copy 170 ordf 171 laquo 172 not 173 shy 174 reg 175 macr " +
                "176 deg 177 plusmn 178 sup2 179 sup3 180 acute 181 micro 182 para 183 middot 184 cedil 185 sup1 186 ordm 187 raquo 188 frac14 189 frac12 190 frac34 191 iquest " +
                "192 Agrave 193 Aacute 194 Acirc 195 Atilde 196 Auml 197 Aring 198 AElig 199 Ccedil 200 Egrave 201 Eacute 202 Ecirc 203 Euml 204 Igrave 205 Iacute 206 Icirc 207 Iuml " +
                "208 ETH 209 Ntilde 210 Ograve 211 Oacute 212 Ocirc 213 Otilde 214 Ouml 215 times 216 Oslash 217 Ugrave 218 Uacute 219 Ucirc 220 Uuml 221 Yacute 222 THORN 223 szlig " +
                "224 agrave 225 aacute 226 acirc 227 atilde 228 auml 229 aring 230 aelig 231 ccedil 232 egrave 233 eacute 234 ecirc 235 euml 236 igrave 237 iacute 238 icirc 239 iuml " +
                "240 eth 241 ntilde 242 ograve 243 oacute 244 ocirc 245 otilde 246 ouml 247 divide 248 oslash 249 ugrave 250 uacute 251 ucirc 252 uuml 253 yacute 254 thorn 255 yuml " +
                "258 Abreve 259 abreve 260 Aogon 261 aogon 262 Cacute 263 cacute 268 Ccaron 269 ccaron 270 Dcaron 271 dcaron 272 Dstrok 273 dstrok 280 Eogon 281 eogon 282 Ecaron 283 ecaron " +
                "313 Lacute 314 lacute 317 Lcaron 318 lcaron 321 Lstrok 322 lstrok 323 Nacute 324 nacute 327 Ncaron 328 ncaron 336 Odblac 337 odblac 338 OElig 339 oelig 340 Racute 341 racute " +
                "344 Rcaron 345 rcaron 346 Sacute 347 sacute 350 Scedil 351 scedil 352 Scaron 353 scaron 354 Tcedil 355 tcedil 356 Tcaron 357 tcaron 366 Uring 367 uring 368 Udblac 369 udblac " +
                "376 Yuml 377 Zacute 378 zacute 379 Zdot 380 zdot 381 Zcaron 382 zcaron 402 fnof 710 circ 711 caron 728 breve 729 dot 731 ogon 732 tilde 733 dblac 8211 ndash 8212 mdash " +
                "8216 lsquo 8217 rsquo 8218 sbquo 8220 ldquo 8221 rdquo 8222 bdquo 8224 dagger 8225 Dagger 8226 bull 8230 hellip 8240 permil 8249 lsaquo 8250 rsaquo 8364 euro 8482 trade")
                .split(' ').chunked(2).forEach { (code, name) -> put(code.toInt(), name) }
        }

        fun table(format: FileEncoding): List<CharacterRow> {
            val single = format.takeIf { !it.isUnicode && it.charset?.newEncoder()?.maxBytesPerChar() == 1f } ?: FileEncoding.ANSI
            return List(256) { value ->
                val text = try {
                    single.charset!!.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(byteArrayOf(value.toByte()))).toString().takeIf { it != "\uFFFD" }
                } catch (_: java.nio.charset.CharacterCodingException) {
                    null
                }
                CharacterRow(value, text)
            }
        }
    }
}
