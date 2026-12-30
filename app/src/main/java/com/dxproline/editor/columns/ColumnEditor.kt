package com.dxproline.editor.columns

import com.dxproline.editor.data.model.TextLimits

/** Immutable input, one new string per command. Use document offsets, never wrapped display rows. */
class ColumnEditor(
    val text: String,
    private val tabSize: Int = 4,
    private val maxChars: Int = TextLimits.CHARS,
    private val maxLines: Int = TextLimits.LINES,
) {
    init { require(tabSize in 1..256 && maxChars >= 0 && maxLines > 0) }
    private val rows by lazy { Rows(text, tabSize) }
    private enum class Delete { LEFT, RIGHT }

    private fun validate(box: Rectangle) {
        require(box.bottom < rows.size)
        if (box.right > maxChars) throw ColumnLimit("Column exceeds editor capacity")
    }

    private fun sites(targets: Targets, delete: Delete? = null): List<Site> = when (targets) {
        is Rectangle -> {
            validate(targets)
            var left = targets.left
            var right = targets.right
            if (left == right) when (delete) {
                Delete.LEFT -> left = maxOf(0, left - 1)
                Delete.RIGHT -> right++
                null -> Unit
            }
            (targets.top..targets.bottom).map { rows.site(it, left, right, it == targets.headLine) }
        }
        is Multiple -> {
            val ordered = mergeSites(targets.cursors.mapIndexed { i, c ->
                require(c.start >= 0 && c.end <= text.length)
                Site(c.start, c.end, i == 0)
            })
            val walker = CellWalker(text)
            val edits = ordered.map { s ->
                require(walker.reach(s.start) == s.start && walker.reach(s.end) == s.end) {
                    "A cursor splits a character or CRLF"
                }
                if (s.start != s.end) s else when (delete) {
                    Delete.LEFT -> s.copy(start = walker.previous)
                    Delete.RIGHT -> s.copy(end = text.nextCell(s.end))
                    null -> s
                }
            }
            if (delete == null) edits else mergeSites(edits)
        }
    }

    val lines get() = rows.size

    /** Line and visual column of an offset. */
    fun place(offset: Int): Pair<Int, Int> = rows.lineAt(offset).let { it to rows.column(it, offset) }

    fun endColumn(line: Int) = rows.column(line, rows.end(line))

    /** The real part of the row where the column was drawn to. */
    fun main(box: Rectangle): Cursor {
        validate(box)
        val site = rows.site(box.headLine, box.left, box.right, true)
        return if (box.headColumn < box.anchorColumn) Cursor(site.end, site.start) else Cursor(site.start, site.end)
    }

    fun cursors(box: Rectangle): List<Cursor> = sites(box).sortedByDescending { it.primary }.map { Cursor(it.start, it.end) }

    internal fun row(line: Int, box: Rectangle) = rows.site(line, box.left, box.right, false)
    internal fun columnAt(line: Int, offset: Int) = rows.column(line, offset)

    /** Another text for every place, in the order of the document. */
    fun each(targets: Targets, piece: (Int) -> String): BatchEdit = edit(targets, sites(targets), piece)

    /** Moves all carets. Those that meet become one. */
    fun move(cursors: List<Cursor>, how: Move, extend: Boolean): Multiple {
        val walker = CellWalker(text)
        val moved = arrayOfNulls<Cursor>(cursors.size)
        for (i in cursors.indices.sortedBy { cursors[it].head }) {
            val one = cursors[i]
            val at = one.head
            val line = rows.lineAt(at)
            val head = when (how) {
                Move.LEFT -> if (!extend && one.start != one.end) one.start else if (at == 0) 0 else { walker.reach(at); walker.previous }
                Move.RIGHT -> if (!extend && one.start != one.end) one.end else text.nextCell(at)
                Move.HOME -> rows.start(line)
                Move.END -> rows.end(line)
                Move.UP, Move.DOWN -> {
                    val target = line + if (how == Move.UP) -1 else 1
                    if (target !in 0 until rows.size) at else rows.site(target, rows.column(line, at), rows.column(line, at), false).start
                }
            }
            moved[i] = Cursor(if (extend) one.anchor else head, head)
        }
        return Multiple(joined(moved.map { it!! }))
    }

    private fun joined(cursors: List<Cursor>): List<Cursor> {
        val order = cursors.indices.sortedWith(compareBy<Int> { cursors[it].start }.thenByDescending { cursors[it].end })
        val kept = ArrayList<Pair<Int, Cursor>>()
        for (i in order) {
            val one = cursors[i]
            val last = kept.lastOrNull()
            if (last == null || one.start > last.second.end || one.start == last.second.end && one.start != one.end && last.second.start != last.second.end) {
                kept += i to one
                continue
            }
            val start = last.second.start
            val end = maxOf(last.second.end, one.end)
            val backwards = last.second.head < last.second.anchor || one.head < one.anchor
            kept[kept.lastIndex] = minOf(last.first, i) to if (backwards) Cursor(end, start) else Cursor(start, end)
        }
        return kept.sortedBy { it.first }.map { it.second }
    }

    private fun checkSize(size: Long) {
        if (size > maxChars) throw ColumnLimit("Text exceeds editor capacity")
    }

    /** Rectangle copies retain width. A plain multi-selection copies the selected substrings in order. */
    fun copy(targets: Targets, separator: String = "\n"): String {
        require(separator == "\n" || separator == "\r" || separator == "\r\n")
        val out = StringBuilder()
        when (targets) {
            is Rectangle -> {
                validate(targets)
                if (targets.right == targets.left) return ""
                val count = targets.bottom - targets.top + 1L
                checkSize(count * (targets.right - targets.left) + (count - 1) * separator.length)
                for (line in targets.top..targets.bottom) {
                    if (line != targets.top) out.append(separator)
                    rows.copyRow(out, line, targets.left, targets.right)
                    checkSize(out.length.toLong())
                }
            }
            is Multiple -> {
                var copied = false
                for ((start, end) in sites(targets)) {
                    if (start == end) continue
                    if (copied) out.append(separator)
                    out.append(text, start, end)
                    copied = true
                    checkSize(out.length.toLong())
                }
            }
        }
        return out.toString()
    }

    /** Insert the same literal, including any newlines, at every normalized target. */
    fun type(targets: Targets, value: String): BatchEdit = edit(targets, sites(targets)) { value }

    fun backspace(targets: Targets): BatchEdit = edit(targets, sites(targets, Delete.LEFT)) { "" }
    fun delete(targets: Targets): BatchEdit = edit(targets, sites(targets, Delete.RIGHT)) { "" }

    fun numbers(targets: Targets, series: NumberSeries = NumberSeries()): BatchEdit =
        edit(targets, sites(targets), series::at)

    /** Split on LF, CRLF or CR, preserving empty fields. One field repeats. Other counts must match. */
    fun paste(targets: Targets, clipboard: String, newline: String = "\n"): BatchEdit {
        require(newline == "\n" || newline == "\r" || newline == "\r\n")
        checkSize(clipboard.length.toLong())
        if ('\r' !in clipboard && '\n' !in clipboard) return type(targets, clipboard)
        val fields = clipboard.lineSequence().take(maxLines + 1).toList()
        if (fields.size > maxLines) throw ColumnLimit("Too many clipboard lines")
        if (targets is Rectangle && targets.top == targets.bottom) {
            validate(targets)
            val bottom = targets.top + fields.lastIndex
            if (bottom >= maxLines) throw ColumnLimit("Too many rows")
            val missing = maxOf(0, bottom + 1 - rows.size)
            val box = targets.copy(headLine = bottom - missing)
            val plan = edit(box, sites(box)) { fields[it] }
            if (missing == 0) return plan.copy(before = targets)
            val out = StringBuilder(plan.text)
            val cursors = plan.after.cursors.sortedBy { it.start }.toMutableList()
            for (i in fields.size - missing until fields.size) {
                val field = fields[i]
                val pad = if (field.isEmpty()) 0 else targets.left
                val eol = if (out.lastOrNull() == '\r' && newline == "\n") "\r\n" else newline
                checkSize(out.length.toLong() + eol.length + pad + field.length)
                out.append(eol)
                repeat(pad) { out.append(' ') }
                out.append(field)
                cursors.add(Cursor(out.length))
            }
            val result = out.toString()
            validateOutput(result)
            cursors.add(0, cursors.removeAt(cursors.lastIndex))
            return BatchEdit(text, targets, result, Multiple(cursors))
        }
        val sites = sites(targets)
        if (sites.size == 1) return edit(targets, sites) { clipboard }
        require(fields.size == sites.size) { "Clipboard line count does not match target count" }
        return edit(targets, sites) { fields[it] }
    }

    private fun validateOutput(result: String) {
        var lineCount = 1
        var p = 0
        while (p < result.length) {
            val c = result[p++]
            if (c == '\r' || c == '\n') {
                if (c == '\r' && result.getOrNull(p) == '\n') p++
                if (++lineCount > maxLines) throw ColumnLimit("Too many lines")
            }
        }
    }

    private fun edit(targets: Targets, sites: List<Site>, value: (Int) -> String): BatchEdit {
        val out = StringBuilder(text.length)
        val positions = IntArray(sites.size)
        var primary = 0
        var copied = 0
        for ((i, site) in sites.withIndex()) {
            val part = value(i)
            if (site.insideTab && part.isEmpty()) {
                // Inserting an empty string at a zero-width rectangle must not expand the tab.
                out.append(text, copied, site.start)
                positions[i] = out.length
                if (site.primary) primary = i
                copied = site.start
                continue
            }
            val padding = if (part.isEmpty() && site.virtual) 0 else site.leftSpaces
            checkSize(out.length.toLong() + (site.start - copied) + padding + part.length + site.rightSpaces)
            out.append(text, copied, site.start)
            repeat(padding) { out.append(' ') }
            out.append(part)
            positions[i] = out.length
            if (site.primary) primary = i
            repeat(site.rightSpaces) { out.append(' ') }
            // An empty row between a standalone CR and an LF must retain both row boundaries.
            if (targets is Rectangle && out.lastOrNull() == '\r' && text.getOrNull(site.end) == '\n') {
                out.append('\r')
            }
            copied = site.end
        }
        checkSize(out.length.toLong() + text.length - copied)
        out.append(text, copied, text.length)
        val result = out.toString()
        validateOutput(result)
        val walker = CellWalker(result)
        for (i in positions.indices) positions[i] = walker.reach(positions[i])
        val after = buildList {
            add(Cursor(positions[primary]))
            for (i in positions.indices) {
                if (positions[i] != positions[primary] && (i == 0 || positions[i] != positions[i - 1]))
                    add(Cursor(positions[i]))
            }
        }
        val before = if (targets is Multiple) Multiple(targets.cursors.toList()) else targets
        return BatchEdit(text, before, result, Multiple(after))
    }
}
