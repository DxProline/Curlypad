package com.dxproline.editor.wakatime

/** Bounded JSON for metadata only. Error messages never echo input. */
internal object SmallJson {
    private const val LIMIT = 131072
    private fun invalid(): Nothing = throw IllegalArgumentException("Invalid JSON")

    fun read(text: String): Any? {
        if (text.length > LIMIT) invalid()
        return Reader(text).read()
    }

    private class Reader(val s: String) {
        private var i = 0
        private var remaining = 12000
        private fun peek() = s.getOrNull(i) ?: '\u0000'
        private fun skip() { while (peek() in " \t\r\n") i++ }
        private fun take(c: Char): Boolean {
            if (peek() != c) return false
            i++
            return true
        }
        private fun need(c: Char) { if (!take(c)) invalid() }

        fun read(): Any? {
            val value = value(0)
            skip()
            if (i != s.length) invalid()
            return value
        }

        private fun value(depth: Int): Any? {
            if (depth > 16 || --remaining < 0) invalid()
            skip()
            return when (peek()) {
                '{' -> {
                    i++
                    skip()
                    val map = linkedMapOf<String, Any?>()
                    if (!take('}')) {
                        do {
                            skip()
                            val key = string()
                            if (key in map) invalid()
                            skip()
                            need(':')
                            map[key] = value(depth + 1)
                            skip()
                        } while (take(','))
                        need('}')
                    }
                    map
                }
                '[' -> {
                    i++
                    skip()
                    val list = ArrayList<Any?>()
                    if (!take(']')) {
                        do {
                            list.add(value(depth + 1))
                            skip()
                        } while (take(','))
                        need(']')
                    }
                    list
                }
                '"' -> string()
                't' -> { "true".forEach(::need); true }
                'f' -> { "false".forEach(::need); false }
                'n' -> { "null".forEach(::need); null }
                else -> number()
            }
        }

        private fun number(): Number {
            val start = i
            fun digits() {
                if (peek() !in '0'..'9') invalid()
                while (peek() in '0'..'9') i++
            }
            take('-')
            if (!take('0')) digits()
            if (take('.')) digits()
            if (take('e') || take('E')) {
                if (!take('+')) take('-')
                digits()
            }
            if (i - start > 48) invalid()
            val n = s.substring(start, i)
            return n.toLongOrNull() ?: n.toDoubleOrNull()?.takeIf { it.isFinite() } ?: invalid()
        }

        private fun string(): String {
            need('"')
            val out = StringBuilder()
            while (!take('"')) {
                val c = peek()
                if (c < ' ') invalid()
                i++
                if (c != '\\') out.append(c)
                else {
                    val code = peek()
                    i++
                    out.append(when (code) {
                        '"', '/', '\\' -> code
                        'b' -> '\b'
                        'f' -> '\u000c'
                        'r' -> '\r'
                        'n' -> '\n'
                        't' -> '\t'
                        'u' -> {
                            var n = 0
                            repeat(4) {
                                if (peek() !in "0123456789abcdefABCDEF") invalid()
                                n = n * 16 + s[i++].digitToInt(16)
                            }
                            n.toChar()
                        }
                        else -> invalid()
                    })
                }
            }
            return out.toString().also { it.encodeToByteArray(throwOnInvalidSequence = true) }
        }
    }

    fun write(value: Any?): String = buildString {
        fun appendItem(item: Any?, depth: Int) {
            if (depth > 16 || length > LIMIT) invalid()
            when (item) {
                null, is Boolean, is Long, is Int -> append(item)
                is Double -> if (item.isFinite()) append(item) else invalid()
                is String -> {
                    if (item.length > LIMIT) invalid()
                    item.encodeToByteArray(throwOnInvalidSequence = true)
                    append('"')
                    for (ch in item) when {
                        ch < ' ' -> append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                        ch == '"' || ch == '\\' -> append('\\').append(ch)
                        else -> append(ch)
                    }
                    append('"')
                }
                is List<*> -> {
                    append('[')
                    item.forEachIndexed { index, v ->
                        if (index != 0) append(',')
                        appendItem(v, depth + 1)
                    }
                    append(']')
                }
                is Map<*, *> -> {
                    append('{')
                    item.entries.forEachIndexed { index, (k, v) ->
                        if (index != 0) append(',')
                        appendItem(k as? String ?: invalid(), depth + 1)
                        append(':')
                        appendItem(v, depth + 1)
                    }
                    append('}')
                }
                else -> invalid()
            }
        }
        appendItem(value, 0)
        if (length > LIMIT) invalid()
    }
}
