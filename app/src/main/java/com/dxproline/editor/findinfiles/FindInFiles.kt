package com.dxproline.editor.findinfiles

import com.dxproline.editor.search.*
import java.util.ArrayDeque
import java.util.concurrent.CancellationException

data class Entry(val id: String, val name: String, val folder: Boolean = false)
interface FileTree {
    /** Stable canonical IDs. Return a lazy sequence, no open handles between calls. */
    fun children(folder: String): Sequence<Entry>
    /** Reject oversize or lossy decoding, never truncate. */
    fun read(id: String, maxChars: Int): String
    /** Writes only when the file still holds what [read] returned last, and keeps its encoding. False when it holds something else. */
    fun replaceIfCurrent(id: String, text: String): Boolean
}

class FileMasks(spec: String) {
    private val include = mutableListOf<String>()
    private val exclude = mutableListOf<String>()
    private val rootOnly = mutableListOf<String>()
    private val folders = mutableListOf<String>()
    init {
        require(spec.length <= 4096)
        for (part in spec.split(' ')) when {
            part.isEmpty() -> Unit
            part.startsWith("!\\") || part.startsWith("!+\\") -> {
                val deep = part.startsWith("!+")
                val name = part.drop(if (deep) 3 else 2)
                require(name.isNotEmpty() && '/' !in name && '\\' !in name)
                if (deep) folders += name else rootOnly += name
            }
            part.startsWith("!") -> { require(part.length > 1); exclude += part.drop(1) }
            else -> include += part
        }
    }

    private fun matches(mask: String, s: String): Boolean {
        if (mask == "*.*") return true
        var i = 0
        var j = 0
        var star = -1
        var retry = 0
        while (j < s.length) {
            val literal = mask.getOrNull(i)
            val width = Character.charCount(s.codePointAt(j))
            when {
                literal == '*' -> { star = i++; retry = j }
                literal == '?' -> { i++; j += width }
                literal != null && mask.regionMatches(i, s, j, width, ignoreCase = true) -> {
                    i += width
                    j += width
                }
                star >= 0 -> {
                    i = star + 1
                    retry += Character.charCount(s.codePointAt(retry))
                    j = retry
                }
                else -> return false
            }
        }
        while (mask.getOrNull(i) == '*') i++
        return i == mask.length
    }

    fun accepts(e: Entry, atRoot: Boolean = true) = if (e.folder)
        folders.none { matches(it, e.name) } && (!atRoot || rootOnly.none { matches(it, e.name) })
        else (include.isEmpty() || include.any { matches(it, e.name) }) && exclude.none { matches(it, e.name) }
}

data class FileEvent(val id: String, val count: Int = 0, val sample: List<Found> = emptyList(),
                     val saved: Boolean = false, val error: String? = null)
data class Totals(val files: Int, val matches: Long, val saved: Int, val errors: Int, val stopped: Boolean)
internal data class Plan(val count: Int, val sample: List<Found>, val changed: String?)

class FindInFiles(private val tree: FileTree, private val masks: FileMasks = FileMasks("*"),
                  private val recursive: Boolean = true, private val limits: SearchLimits = SearchLimits(),
                  private val maxEntries: Int = 200_000, private val sampleLimit: Int = 50) {
    init { require(maxEntries > 0 && sampleLimit in 0..10000) }

    internal fun plan(pattern: SearchPattern, text: String, replacement: Replacement?,
                      cancel: () -> Boolean): Plan {
        val sample = mutableListOf<Found>()
        val output = replacement?.let { SearchOutput(limits) }
        var count = 0
        var tail = 0
        pattern.scan(text) { a, b, matcher ->
            if (cancel()) fail(SearchProblem.CANCELLED, "Cancelled")
            count++
            if (sample.size < sampleLimit) sample += Found(a, b)
            if (output != null) {
                output.append(text, tail, a)
                replacement.appendTo(output, text, matcher, pattern.guard)
                tail = b
            }
            true
        }
        val changed = if (output != null && count > 0) {
            output.append(text, tail)
            output.finish(pattern.guard).takeUnless { it == text }
        } else null
        return Plan(count, sample, changed)
    }

    fun run(root: String, query: SearchQuery, replace: String? = null,
            cancel: () -> Boolean = { false }, progress: (FileEvent) -> Unit = {}): Totals {
        val seen = hashSetOf(root)
        val pending = ArrayDeque<String>()
        pending.add(root)
        var files = 0
        var hits = 0L
        var saved = 0
        var errors = 0
        var entries = 0
        fun stopped() = cancel() || Thread.currentThread().isInterrupted
        fun result(stop: Boolean) = Totals(files, hits, saved, errors, stop)
        fun report(e: FileEvent) {
            if (e.error != null) errors++
            if (e.saved) saved++
            hits += e.count
            progress(e)
        }
        fun failure(id: String, e: Exception): FileEvent {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            if (e is CancellationException || stopped()) throw CancellationException()
            return FileEvent(id, error = e.message ?: e.javaClass.simpleName)
        }
        val timeout = limits.regexTimeoutMs.takeIf { query.mode == SearchMode.REGEX }
        val initial = SearchRuntime.run(timeout) { guard ->
            SearchPattern(query, guard) to replace?.let {
                require(it.length <= limits.maxChars)
                Replacement(it, query.mode)
            }
        }
        if (initial is SearchResult.Error) {
            report(FileEvent(root, error = initial.problem.name))
            return result(true)
        }
        val (compiled, replacement) = (initial as SearchResult.Ok).value
        fun process(id: String): FileEvent {
            val source = tree.read(id, limits.maxChars)
            if (stopped()) throw CancellationException()
            require(source.length <= limits.maxChars) { "Oversize" }
            val scan = SearchRuntime.run(timeout, ::stopped) { guard ->
                plan(if (timeout == null) compiled else SearchPattern(query, guard), source, replacement, cancel)
            }
            if (scan is SearchResult.Error) {
                if (scan.problem == SearchProblem.CANCELLED) throw CancellationException()
                return FileEvent(id, error = scan.problem.name)
            }
            val p = (scan as SearchResult.Ok).value
            if (stopped()) throw CancellationException()
            val wrote = p.changed != null && tree.replaceIfCurrent(id, p.changed)
            return FileEvent(id, p.count, p.sample, wrote, if (p.changed != null && !wrote) "CONFLICT" else null)
        }
        try {
            while (pending.isNotEmpty()) {
                if (stopped()) return result(true)
                val dir = pending.removeLast()
                val children = try { tree.children(dir).iterator() }
                catch (e: Exception) { report(failure(dir, e)); continue }
                while (true) {
                    if (stopped()) return result(true)
                    val entry = try { if (children.hasNext()) children.next() else break }
                    catch (e: Exception) { report(failure(dir, e)); break }
                    if (++entries > maxEntries) {
                        report(FileEvent(dir, error = "ENTRY_LIMIT"))
                        return result(true)
                    }
                    if (!masks.accepts(entry, dir == root) || !seen.add(entry.id)) continue
                    if (entry.folder) {
                        if (recursive) pending.add(entry.id)
                    } else {
                        if (stopped()) return result(true)
                        files++
                        report(try { process(entry.id) } catch (e: Exception) { failure(entry.id, e) })
                    }
                }
            }
        } catch (_: CancellationException) { return result(true) }
        return result(false)
    }
}
