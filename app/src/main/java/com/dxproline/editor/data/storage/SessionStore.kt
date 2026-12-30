package com.dxproline.editor.data.storage

import com.dxproline.editor.data.model.DocumentLook
import com.dxproline.editor.data.model.DocumentState
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.model.ScrollPlace
import com.dxproline.editor.data.model.SessionState
import com.dxproline.editor.data.model.TextLimits
import com.dxproline.editor.data.model.ViewState
import java.io.*
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

/**
 * Keeps all open tabs in the private storage of the app, so that nothing typed is lost when the process ends.
 * Texts go to files that are never overwritten. The index is replaced in one step after them, so an interrupted
 * write leaves the previous session intact. That also holds when the phone or the emulator suddenly goes off.
 */
class SessionStore(private val folder: File, /** How many characters all tabs may have together at the start. */ private val room: Long = TextLimits.atStart) {
    private class Stored(val text: String, val file: String, val sum: Long)
    /** A text in the storage. Up to version 3 there was no [sum], it is then [UNKNOWN]. */
    private class Ref(val file: String, val sum: Long)
    /** A tab without its texts. */
    private class Entry(val tab: DocumentState, val original: Ref, val text: Ref, val color: Int, val pinned: Boolean)

    private val index = File(folder, "session")
    private var last = -1L
    private var counter = 0L
    private var stored = emptyList<Stored>()
    /** Tabs that did not fit into the memory. Every save writes them again, so they come back when there is room. */
    private var waiting = emptyList<Entry>()
    private var restoredOrder = emptyList<String>()

    /** [order] grows with every captured state. A late writer must not replace a newer session. */
    @Synchronized fun save(state: SessionState, order: Long) {
        if (order <= last) return
        folder.mkdirs()
        val used = ArrayList<Stored>()
        fun keep(text: String): Stored {
            // Usually it is the same string object, which compares at once: only the edited tab gets a new file.
            val known = (used + stored).firstOrNull { it.text == text }
            val entry = known ?: "text-${System.currentTimeMillis()}-${counter++}".let { Stored(text, it, writeText(File(folder, it), text)) }
            used.add(entry)
            return entry
        }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(VERSION)
            out.writeInt(0) // Held a tab counter in build 1 and 2.
            out.writeUTF(state.currentId)
            // Keep the v6 layout. Interleave references without loading their texts.
            val open = if (waiting.isEmpty()) emptySet() else state.tabs.mapNotNull { it.file?.uri }.toSet()
            val pending = waiting.filterNot { it.original.file == it.text.file && it.tab.file?.uri in open }
                .associateBy { it.tab.id }
            out.writeStrings((state.pinned + pending.values.filter { it.pinned }.map { it.tab.id }).distinct())
            out.writeInt(state.tabs.size + pending.size)
            fun entry(tab: DocumentState, original: Ref, text: Ref, color: Int) = with(tab) {
                listOf(id, name, language, format.charsetName, defaultNewline).forEach(out::writeUTF)
                out.writeBoolean(format.hasBom)
                out.writeBoolean(file != null)
                file?.let {
                    out.writeUTF(it.uri)
                    out.writeUTF(it.name)
                    out.writeUTF(it.mimeType.orEmpty())
                    out.writeLong(it.sizeBytes ?: -1)
                    out.writeBoolean(it.canWrite)
                }
                listOf(original, text).forEach { out.writeUTF(it.file); out.writeLong(it.sum) }
                out.writeInt(selectionStart)
                out.writeInt(selectionEnd)
                listOf(changes, savedChanges, greenAtSave).forEach { out.writeLines(it) }
                out.writeFloat(place.row)
                out.writeInt(place.left)
                out.writeInt(color)
                out.writeUTF(originalFormat.charsetName)
                out.writeBoolean(originalFormat.hasBom)
                with(look) {
                    out.writeInt(top)
                    out.writeLines(bookmarks)
                    out.writeBoolean(locked)
                    out.writeBoolean(rightToLeft)
                    listOf(foldedFrom, foldedTo, cutFrom, cutTo).forEach { list -> out.writeInt(list.size); list.forEach(out::writeInt) }
                }
            }
            fun writeTab(tab: DocumentState) {
                val (original, text) = listOf(tab.original, tab.text).map { keep(it).let { one -> Ref(one.file, one.sum) } }
                entry(tab, original, text, state.colors[tab.id] ?: 0)
            }
            val visibleTabs = state.tabs.iterator()
            if (pending.isNotEmpty()) {
                // Closed tabs leave no gap. Respect the current order of the visible tabs.
                val visible = state.tabs.mapTo(HashSet()) { it.id }
                for (id in restoredOrder) {
                    val one = pending[id]
                    if (one != null) entry(one.tab, one.original, one.text, one.color)
                    else if (id in visible) writeTab(visibleTabs.next())
                }
            }
            visibleTabs.forEach(::writeTab)
            with(state.views) {
                out.writeInt(active)
                out.writeUTF(otherId)
                out.writeInt(places.size)
                for ((id, place) in places) { out.writeUTF(id); out.writeInt(place) }
            }
            out.writeInt(0) // Older v6 writers put waiting entries here, after the visible ones.
        }
        val next = File(folder, "session.new")
        write(next, bytes.toByteArray())
        Files.move(next.toPath(), index.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        syncFolder(folder)
        last = order
        // The texts of the previous index stay until the next save. If the phone loses the new index, the old one is complete.
        val names = (used + stored).mapTo(HashSet()) { it.file } + waiting.flatMap { listOf(it.original.file, it.text.file) }
        stored = used
        folder.listFiles()?.forEach { if (it.name.startsWith("text-") && it.name !in names) it.delete() }
    }

    /**
     * Null when there is no earlier session. Throws when its index cannot be read, [setAside] then keeps its files.
     * A tab with a damaged text is left out and named in the result, the others are not lost with it.
     * So is a tab that does not fit into the memory. Its texts stay in the storage for a later start.
     */
    @Synchronized fun load(): SessionState? {
        if (!index.exists()) return null
        val (found, tabs) = try { readIndex() } catch (error: OutOfMemoryError) { throw IOException("The list of tabs is damaged", error) }
        val texts = HashMap<String, Stored>()
        val ready = HashMap<String, DocumentState>()
        val damaged = HashSet<String>()
        var taken = 0L
        /** A text that is shorter than when it was written, or not the same, counts as lost. */
        fun text(ref: Ref, fresh: MutableMap<String, Stored>): String? {
            val one = texts[ref.file] ?: fresh[ref.file] ?: readText(File(folder, ref.file))?.also { fresh[ref.file] = it } ?: return null
            return one.text.takeIf { ref.sum == UNKNOWN || ref.sum == one.sum }
        }
        // The tab the user was in comes first, then unsaved work. Files can be opened again.
        for (one in tabs.sortedBy { if (it.tab.id == found.currentId) 0 else if (it.tab.file == null || it.original.file != it.text.file) 1 else 2 }) {
            val size = setOf(one.original.file, one.text.file).filter { it !in texts }.sumOf { File(folder, it).length() / 2 }
            if (taken + size > room && taken > 0) continue
            try {
                val fresh = HashMap<String, Stored>()
                val original = text(one.original, fresh)
                val content = text(one.text, fresh)
                if (original == null || content == null) damaged.add(one.tab.id)
                else {
                    ready[one.tab.id] = one.tab.copy(original = original, text = content)
                    texts.putAll(fresh)
                    taken += size
                }
            } catch (_: OutOfMemoryError) {
                // It waits as well.
            }
        }
        stored = texts.values.toList()
        waiting = tabs.filter { it.tab.id !in ready && it.tab.id !in damaged }
        restoredOrder = if (waiting.isEmpty()) emptyList() else tabs.map { it.tab.id }
        return found.copy(tabs = tabs.mapNotNull { ready[it.tab.id] }, damaged = tabs.filter { it.tab.id in damaged }.map { it.tab.name },
            waiting = waiting.map { it.tab.name })
    }

    private fun readIndex(): Pair<SessionState, List<Entry>> = DataInputStream(ByteArrayInputStream(index.readBytes())).use { input ->
        val version = input.readInt()
        if (version !in 1..VERSION) throw IOException("Unknown session version")
        input.readInt()
        val current = input.readUTF()
        val pinned = input.readStrings()
        fun ref() = Ref(input.readUTF(), if (version < 4) UNKNOWN else input.readLong())
        fun entry(last: Boolean): Entry {
            val (id, name, language, encoding, newline) = List(5) { input.readUTF() }
            val format = FileEncoding.from(encoding, input.readBoolean())
            val file = if (!input.readBoolean()) null else {
                val uri = input.readUTF()
                val fileName = input.readUTF()
                val mime = input.readUTF().ifEmpty { null }
                val size = input.readLong().takeIf { it >= 0 }
                FileMetadata(uri, fileName, size, mime, canWrite = input.readBoolean())
            }
            val original = ref()
            val content = ref()
            val state = DocumentState(id, name, language, file, format, format, newline, "", "", input.readInt(), input.readInt(),
                input.readLines(), input.readLines(), input.readLines(),
                if (version < 2) ScrollPlace() else ScrollPlace(input.readFloat(), input.readInt()))
            val color = if (version < 2) 0 else input.readInt()
            val saved = if (version < 3) format else FileEncoding.from(input.readUTF(), input.readBoolean())
            fun places() = List(input.readInt()) { input.readInt() }
            val look = if (version < 4) DocumentLook() else DocumentLook(input.readInt(), input.readLines(), input.readBoolean(), input.readBoolean(),
                places(), places(), places(), places())
            return Entry(state.copy(originalFormat = saved, look = look), original, content, color, if (last) input.readBoolean() else id in pinned)
        }
        val tabs = List(input.readInt()) { entry(false) }
        val views = if (version < 5) ViewState() else {
            val active = input.readInt()
            val other = input.readUTF()
            ViewState(List(input.readInt()) { input.readUTF() to input.readInt() }.toMap(), other, active)
        }
        // The user may have opened the same file again meanwhile.
        val open = tabs.mapNotNull { it.tab.file?.uri }.toSet()
        val later = if (version < 6) emptyList() else List(input.readInt()) { entry(true) }
            .filterNot { it.original.file == it.text.file && it.tab.file?.uri in open }
        val all = tabs + later
        SessionState(emptyList(), current, pinned + later.filter { it.pinned }.map { it.tab.id },
            all.filter { it.color in 1..5 }.associate { it.tab.id to it.color }, views = views) to all
    }

    /** Readable texts, for the case that the index is lost and nobody knows which tab they belong to. The newest ones, when not all of them fit. */
    @Synchronized fun rescue(): List<String> {
        val known = (stored.map { it.file } + waiting.flatMap { listOf(it.original.file, it.text.file) }).toSet()
        var left = room - stored.sumOf { it.text.length.toLong() }
        val texts = folder.listFiles().orEmpty().filter { it.name.startsWith("text-") && it.name !in known }
            // Files written at once can have the same time, then the number at the end of the name decides.
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name.substringAfterLast('-').toLongOrNull() ?: 0 })
            .mapNotNull { file ->
                if (file.length() / 2 > left) null else try {
                    readText(file)?.text?.also { left -= it.length }
                } catch (_: OutOfMemoryError) {
                    null
                }
            }
        return texts.reversed().filter { it.isNotEmpty() }.distinct()
    }

    /** Every character takes two bytes. Large texts go in parts, a whole copy may not fit into the memory. Returns the checksum. */
    private fun writeText(target: File, text: String): Long {
        val sum = CRC32()
        val bytes = ByteArray(BLOCK)
        FileOutputStream(target).use { out ->
            for (start in text.indices step BLOCK / 2) {
                val end = minOf(start + BLOCK / 2, text.length)
                ByteBuffer.wrap(bytes).asCharBuffer().put(text, start, end)
                sum.update(bytes, 0, (end - start) * 2)
                out.write(bytes, 0, (end - start) * 2)
            }
            out.fd.sync()
        }
        return sum.value
    }

    private fun readText(file: File): Stored? = try {
        DataInputStream(FileInputStream(file)).use { input ->
            val size = file.length()
            if (size % 2 != 0L || size / 2 > Int.MAX_VALUE) return null
            val chars = CharArray((size / 2).toInt())
            val sum = CRC32()
            val bytes = ByteArray(BLOCK)
            for (start in chars.indices step BLOCK / 2) {
                val count = minOf(BLOCK / 2, chars.size - start)
                input.readFully(bytes, 0, count * 2)
                sum.update(bytes, 0, count * 2)
                ByteBuffer.wrap(bytes).asCharBuffer().get(chars, start, count)
            }
            Stored(String(chars), file.name, sum.value)
        }
    } catch (_: IOException) {
        null
    }

    /** The tabs that wait for more memory are not damaged, so they stay in the session. */
    @Synchronized fun setAside() {
        val aside = File(folder.parentFile, folder.name + "-unreadable-" + System.currentTimeMillis())
        folder.renameTo(aside)
        stored = emptyList()
        waiting = waiting.filter { one ->
            try {
                folder.mkdirs()
                for (name in setOf(one.original.file, one.text.file)) File(aside, name).copyTo(File(folder, name), overwrite = true)
                true
            } catch (_: IOException) {
                false
            }
        }
    }

    private fun write(target: File, bytes: ByteArray) = FileOutputStream(target).use {
        it.write(bytes)
        it.fd.sync()
    }

    private fun DataOutputStream.writeStrings(items: List<String>) {
        writeInt(items.size)
        items.forEach(::writeUTF)
    }
    private fun DataInputStream.readStrings() = List(readInt()) { readUTF() }
    private fun DataOutputStream.writeLines(lines: Set<Int>) {
        writeInt(lines.size)
        lines.forEach(::writeInt)
    }
    private fun DataInputStream.readLines(): Set<Int> = List(readInt()) { readInt() }.toSet()

    private companion object {
        const val VERSION = 6
        const val UNKNOWN = -1L
        const val BLOCK = 32 * 1024
    }
}
