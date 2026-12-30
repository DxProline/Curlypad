package com.dxproline.editor.udl

import com.dxproline.editor.syntax.*
import com.dxproline.editor.xml.xmlResult
import com.dxproline.editor.utils.eachMatch

/** The numbers in "00// 01 02((EOL))" with the signs behind them, each time the number occurs. The end of a line is an empty sign. */
internal fun udlSlots(value: String): Map<Int, List<List<String>>> {
    val slots = mutableMapOf<Int, MutableList<List<String>>>()
    var i = 0
    while (i < value.length) {
        if (value[i].isWhitespace()) { i++; continue }
        require(i + 2 <= value.length)
        val index = value.substring(i, i + 2).toInt()
        require(index in 0..23)
        i += 2
        val group = if (value.startsWith("((", i)) {
            val end = value.indexOf("))", i + 2)
            require(end >= 0) { "Unclosed UDL group" }
            // "((EOL ))" stands for a closing bracket.
            val last = if (value.startsWith(")))", end) && value.getOrNull(end + 3).let { it == null || it.isWhitespace() }) end + 1 else end
            val list = value.substring(i + 2, last).split(SPACE).filter { it.isNotEmpty() }.map { if (it == "EOL") "" else it }
            i = last + 2
            require(i == value.length || value[i].isWhitespace())
            list
        } else {
            val start = i
            while (i < value.length && !value[i].isWhitespace()) i++
            if (start == i) emptyList() else listOf(value.substring(start, i))
        }
        require(group.size <= 128)
        // Like Notepad++, which does not count an empty place.
        slots.getOrPut(index) { mutableListOf() }.let { if (group.isNotEmpty()) it += group }
    }
    return slots
}

private val SPACE = Regex("\\s+")
private val QUOTED = Regex("\"([^\"]*)\"|'([^']*)'|\\S+")

/** What may stand inside a comment or a delimiter, the numbers of LexUser.cxx in Notepad++. */
object Nesting {
    fun delimiter(number: Int) = 1 shl (number - 1)
    const val COMMENT = 0x100
    const val LINE_COMMENT = 0x200
    fun keywords(number: Int) = 0x400 shl (number - 1)
    const val FOLDER_2_OPEN = 0x40000; const val FOLDER_2_MIDDLE = 0x80000; const val FOLDER_2_CLOSE = 0x100000
    const val OPERATORS_1 = 0x1000000; const val OPERATORS_2 = 0x2000000; const val NUMBERS = 0x4000000
}

/** A sign of a block. A middle one ends a block and starts the next one, as else does. */
enum class FoldSign { OPEN, MIDDLE, CLOSE }

/** Colors a language defined by the user, after LexUser.cxx in Notepad++. */
class UdlLexer private constructor(private val language: UserLanguage) : Lexer {
    companion object {
        fun create(language: UserLanguage): Result<UdlLexer> = xmlResult { UdlLexer(language) }
        /** The state keeps up to five nested parts. */
        private const val BITS = 6
        private const val DEPTH = 5
        private const val MOST = (1 shl BITS) - 1
    }

    /** A comment or a text between delimiters. An empty string in [close] is the end of the line. */
    private class Region(val start: String, val close: List<String>, val escape: List<String>, val style: TokenStyle, val mask: Int, val nesting: Int, val more: List<String> = emptyList())
    /** A word that stands alone between spaces and signs. */
    private class Word(val text: String, val style: TokenStyle, val mask: Int, val fold: FoldSign? = null)
    private class Sign(val text: String, val style: TokenStyle, val fold: FoldSign?)

    private val ignore = language.setting("Global", "caseIgnored") == "yes"
    /** 0 a line comment anywhere, 1 only at the start of a line, 2 also after spaces. */
    private val commentsAt = language.setting("Global", "forcePureLC").toIntOrNull() ?: 0
    private val foldComments = language.setting("Global", "allowFoldOfComments") == "yes"
    private val separators = when (language.setting("Global", "decimalSeparator")) { "1" -> ","; "2" -> ".,"; else -> "." }

    private val styles = HashMap<String, TokenStyle>()
    private fun style(name: String) = styles.getOrPut(name) { language.look(name) }
    private val plain = style("DEFAULT")
    private val operators = style("OPERATORS")
    private val numbers = style("NUMBERS")

    private fun list(name: String) = split(language.keywords(name))
    private fun split(text: String) = text.split(SPACE).filter(String::isNotEmpty)

    private val regions = ArrayList<Region>()
    private val words = HashMap<String, Word>()
    /** Beginnings of words. The number is their order, the first one that fits wins. */
    private val prefixes = HashMap<String, MutableList<IndexedValue<Word>>>()
    private val prefixLengths: List<Int>
    /** Words in quotes with spaces between their parts, by their [simple] text and with their order. There may be thousands of them. */
    private val phrases = HashMap<String, MutableList<IndexedValue<Pair<List<String>, Word>>>>()
    /** How long are the phrases that start with a word. */
    private val phraseLengths: Map<String, List<Int>>
    private val longestStart: Int
    private val inComments = HashMap<String, Word>()
    /** Longer signs go first. */
    private val signs: List<Sign>
    private val byStart: Map<Char, List<Any>>
    val lineComment: String?
    val blockComment: Pair<String, String>?
    val folds: Boolean

    private val number1 = list("Numbers, prefix1")
    private val number2 = list("Numbers, prefix2")
    private val extras1 = list("Numbers, extras1")
    private val extras2 = list("Numbers, extras2")
    private val suffixes = (list("Numbers, suffix1") + list("Numbers, suffix2")).distinct().sortedByDescending(String::length)
    private val ranges = list("Numbers, range")

    private fun key(text: String) = if (ignore) text.lowercase() else text
    /**
     * At most [most] characters from a place, with one space for any gap. It is the same for all texts that [String.regionMatches]
     * takes as equal. Some systems compare even letters of two characters there, so those are left to it.
     */
    private fun simple(text: String, from: Int, end: Int, most: Int) = buildString {
        var i = from
        while (i < end && length < most) {
            val c = text[i++]
            append(if (c.isWhitespace()) ' ' else if (c.isSurrogate()) '?' else if (ignore) c.uppercaseChar().lowercaseChar() else c)
            if (c.isWhitespace()) while (i < end && text[i].isWhitespace()) i++
        }
    }

    init {
        fun folders(name: String, style: String, vararg masks: Int, add: (String, TokenStyle, Int, FoldSign) -> Unit) =
            listOf("open", "middle", "close").forEachIndexed { i, part ->
                quoted(language.keywords("Folders in $name, $part")).forEach { add(it, style(style), masks.getOrElse(i) { 0 }, FoldSign.entries[i]) }
            }
        var order = 0
        fun put(text: String, prefix: Boolean, style: TokenStyle, mask: Int, fold: FoldSign? = null) {
            val parts = text.split(' ')
            val word = Word(key(text), style, mask, fold)
            when {
                parts.size > 1 -> phrases.getOrPut(simple(text, 0, text.length, text.length)) { ArrayList() } += IndexedValue(order++, parts to word)
                prefix -> prefixes.getOrPut(word.text) { ArrayList() } += IndexedValue(order++, word)
                else -> words.putIfAbsent(word.text, word)
            }
        }
        list("Operators2").forEach { put(it, false, operators, Nesting.OPERATORS_2) }
        folders("code2", "FOLDER IN CODE2", Nesting.FOLDER_2_OPEN, Nesting.FOLDER_2_MIDDLE, Nesting.FOLDER_2_CLOSE) { text, style, mask, fold -> put(text, false, style, mask, fold) }
        for (n in 1..8) quoted(language.keywords("Keywords$n")).forEach { put(it, language.setting("Prefix", "Keywords$n") == "yes", style("KEYWORDS$n"), Nesting.keywords(n)) }
        prefixLengths = prefixes.keys.map(String::length).distinct()
        phraseLengths = phrases.keys.groupBy({ it.substringBefore(' ') }, String::length).mapValues { it.value.distinct() }
        longestStart = phraseLengths.keys.maxOfOrNull(String::length) ?: 0
        folders("comment", "FOLDER IN COMMENT") { text, style, _, fold -> inComments[key(text)] = Word(key(text), style, 0, fold) }

        val all = ArrayList<Sign>()
        list("Operators1").forEach { all += Sign(it, operators, null) }
        folders("code1", "FOLDER IN CODE1") { text, style, _, fold -> all += Sign(text, style, fold) }
        signs = all.sortedByDescending { it.text.length }

        fun add(slots: Map<Int, List<List<String>>>, start: Int, escape: Int?, close: Int, name: String, mask: Int, more: Int? = null) =
            slots[start].orEmpty().forEachIndexed { i, starts ->
                fun at(slot: Int?) = slot?.let { slots[it]?.getOrNull(i) }.orEmpty().sortedByDescending(String::length)
                val ends = at(close)
                for (one in starts) if (one.isNotEmpty() && regions.size < MOST)
                    regions += Region(one, if (mask == Nesting.LINE_COMMENT) ends + "" else ends, at(escape), style(name), mask, language.nesting(name), at(more))
            }
        val comments = udlSlots(language.keywords("Comments"))
        add(comments, 3, null, 4, "COMMENTS", Nesting.COMMENT)
        add(comments, 0, null, 2, "LINE COMMENTS", Nesting.LINE_COMMENT, 1)
        val delimiters = udlSlots(language.keywords("Delimiters"))
        for (n in 0..7) add(delimiters, 3 * n, 3 * n + 1, 3 * n + 2, "DELIMITERS${n + 1}", Nesting.delimiter(n + 1))
        lineComment = comments[0]?.firstOrNull()?.firstOrNull()
        blockComment = comments[3]?.firstOrNull()?.firstOrNull()?.let { open -> comments[4]?.firstOrNull()?.firstOrNull { it.isNotEmpty() }?.let { open to it } }

        val starts = HashMap<Char, MutableList<Any>>()
        fun remember(text: String, what: Any) = setOf(text[0], text[0].lowercaseChar(), text[0].uppercaseChar()).forEach { starts.getOrPut(it) { ArrayList() } += what }
        // The same order as in Notepad++. Of two delimiters the longer one wins, so ``` is not three times `.
        regions.sortedByDescending { it.start.length }.forEach { remember(it.start, it) }
        signs.forEach { remember(it.text, it) }
        byStart = starts
        folds = foldComments && regions.any { it.mask == Nesting.COMMENT } || signs.any { it.fold != null } || inComments.isNotEmpty() ||
            words.values.any { it.fold != null } || phrases.values.any { same -> same.any { it.value.second.fold != null } }
    }

    /** Words divided by spaces, with quotes around those that contain a space. */
    private fun quoted(text: String): List<String> = buildList {
        QUOTED.eachMatch(text) { found ->
            val inside = found.group(1).orEmpty().ifEmpty { found.group(2).orEmpty() }
            val word = if (inside.isEmpty()) found.group() else split(inside).joinToString(" ")
            if (word.isNotEmpty()) add(word)
        }
    }

    override fun line(text: String, start: Int, end: Int, state: Int, out: Tokens): Int = scan(text, start, end, state, out, null)

    /** Tells also about the signs of blocks, when [fold] is given. */
    fun scan(text: String, start: Int, end: Int, state: Int, out: Tokens, fold: ((Int, FoldSign) -> Unit)?): Int {
        var stack = state
        var p = start
        var painted = start
        /** Where the word that is being read has started. */
        var word = -1
        var visible = false

        fun top(): Region? = (stack and MOST).let { if (it == 0) null else regions.getOrNull(it - 1) }
        fun at(p: Int, sign: String) = sign.isNotEmpty() && sign.length <= end - p && text.regionMatches(p, sign, 0, sign.length, ignore)
        fun paint(style: TokenStyle, from: Int, to: Int) {
            out.add(top()?.style ?: plain, painted, from)
            out.add(style, from, to)
            painted = to
        }
        fun allowed(region: Region, inside: Region?, p: Int): Boolean =
            (inside == null || inside.nesting and region.mask != 0) && stack ushr (BITS * (DEPTH - 1)) == 0 &&
                (region.mask != Nesting.LINE_COMMENT || when (commentsAt) { 1 -> p == start; 2 -> !visible; else -> true })
        /** A sign that ends a word also without a space. */
        fun boundary(p: Int): Boolean {
            if (p >= end || text[p].isWhitespace()) return true
            val inside = top()
            return inside != null && inside.close.any { at(p, it) } || byStart[text[p]].orEmpty().any {
                if (it is Region) (inside == null || inside.nesting and it.mask != 0) && at(p, it.start)
                else it is Sign && (inside == null || inside.nesting and Nesting.OPERATORS_1 != 0 && it.fold == null) && at(p, it.text)
            }
        }
        fun finish(to: Int) {
            val from = word
            word = -1
            if (from !in 0..<to) return
            val inside = top()
            fun ok(word: Word) = inside == null || inside.nesting and word.mask != 0
            val key = key(text.substring(from, to))
            val found = (if (inside?.mask == Nesting.COMMENT || inside?.mask == Nesting.LINE_COMMENT) inComments[key] else null)
                ?: words[key]?.takeIf(::ok).let { exact ->
                    // The groups go one after another and the first one with the word wins.
                    val prefix = prefixLengths.mapNotNull { length ->
                        if (length > key.length) null else prefixes[key.substring(0, length)]?.firstOrNull { ok(it.value) }
                    }.minByOrNull { it.index }?.value
                    if (exact == null || prefix != null && prefix.mask < exact.mask && exact.fold == null && exact.mask < Nesting.OPERATORS_1) prefix else exact
                } ?: return
            paint(found.style, from, to)
            found.fold?.let { fold?.invoke(from, it) }
        }
        /** Phrases that may be at this place, in their order. */
        fun phrasesAt(from: Int): List<Pair<List<String>, Word>> {
            if (longestStart == 0) return emptyList()
            var to = from
            while (to < end && !text[to].isWhitespace()) if (++to - from > longestStart) return emptyList()
            val lengths = phraseLengths[simple(text, from, to, longestStart)] ?: return emptyList()
            val here = simple(text, from, end, lengths.max())
            return lengths.flatMap { if (it > here.length) emptyList() else phrases[here.substring(0, it)].orEmpty() }.sortedBy { it.index }.map { it.value }
        }
        fun phrase(from: Int, parts: List<String>): Int {
            var i = from
            for ((n, part) in parts.withIndex()) {
                if (n > 0) {
                    val gap = i
                    while (i < end && text[i].isWhitespace()) i++
                    if (i == gap) return -1
                }
                if (!at(i, part)) return -1
                i += part.length
            }
            return if (boundary(i)) i else -1
        }
        fun number(from: Int): Int {
            fun any(list: List<String>, at: Int) = list.firstOrNull { at(at, it) }?.length ?: 0
            var i = from
            while (true) {
                val first = any(number1, i)
                val second = if (first > 0) 0 else any(number2, i)
                var digits = 0
                var point = false
                var power = false
                i += first + second
                while (i < end) {
                    val c = text[i]
                    val extra = if (first > 0) any(extras1, i) else if (second > 0) any(extras2, i) else 0
                    if (c in '0'..'9') { digits++; i++ }
                    else if (extra > 0) { digits++; i += extra }
                    else if (c in separators && !point && i + 1 < end && text[i + 1] in '0'..'9') { point = true; i++ }
                    else if (c in "eE" && !power && digits > 0 && i + 1 < end && (text[i + 1] in '0'..'9' || text[i + 1] in "+-" && i + 2 < end && text[i + 2] in '0'..'9')) { power = true; i += 2 }
                    else break
                }
                if (digits == 0) return -1
                if (boundary(i)) return i
                val range = any(ranges, i)
                if (range > 0) { i += range; continue }
                val suffix = any(suffixes, i)
                return if (suffix > 0 && boundary(i + suffix)) i + suffix else -1
            }
        }
        fun open(region: Region, from: Int) {
            finish(from)
            out.add(top()?.style ?: plain, painted, from)
            painted = from
            stack = (stack shl BITS) or (regions.indexOf(region) + 1)
            p = from + region.start.length
            visible = true
            if (region.mask == Nesting.COMMENT && foldComments) fold?.invoke(from, FoldSign.OPEN)
        }
        fun close(to: Int) {
            val region = top() ?: return
            out.add(region.style, painted, to)
            painted = to
            stack = stack ushr BITS
            if (region.mask == Nesting.COMMENT && foldComments) fold?.invoke(to - 1, FoldSign.CLOSE)
        }

        loop@ while (p < end) {
            val inside = top()
            if (inside != null) {
                val escape = inside.escape.firstOrNull { at(p, it) }
                if (escape != null) {
                    if (word < 0) word = p
                    p = minOf(end, p + escape.length + 1)
                    continue
                }
                val ends = inside.close.firstOrNull { at(p, it) }
                if (ends != null) {
                    finish(p)
                    p += ends.length
                    close(p)
                    continue
                }
            }
            if (text[p].isWhitespace()) { finish(p); p++; continue }
            for (one in byStart[text[p]].orEmpty()) {
                if (one is Region) {
                    if (at(p, one.start) && allowed(one, inside, p)) { open(one, p); continue@loop }
                } else if (one is Sign && at(p, one.text) && (inside == null || one.fold == null && inside.nesting and Nesting.OPERATORS_1 != 0)) {
                    finish(p)
                    paint(one.style, p, p + one.text.length)
                    one.fold?.let { fold?.invoke(p, it) }
                    p += one.text.length
                    visible = true
                    continue@loop
                }
            }
            visible = true
            if (word < 0) {
                val match = phrasesAt(p).firstNotNullOfOrNull { (parts, word) -> if (inside == null || inside.nesting and word.mask != 0) phrase(p, parts).takeIf { it > p }?.let { it to word } else null }
                if (match != null) {
                    paint(match.second.style, p, match.first)
                    match.second.fold?.let { fold?.invoke(p, it) }
                    p = match.first
                    continue
                }
                if (inside == null || inside.nesting and Nesting.NUMBERS != 0) {
                    val to = number(p)
                    if (to > p) { paint(numbers, p, to); p = to; continue }
                }
                word = p
            }
            p++
        }
        finish(end)
        while (true) {
            val region = top() ?: break
            if ("" !in region.close || region.more.any { it.isNotEmpty() && end - it.length >= start && text.regionMatches(end - it.length, it, 0, it.length, ignore) }) break
            close(end)
        }
        out.add(top()?.style ?: plain, painted, end)
        return stack
    }
}
