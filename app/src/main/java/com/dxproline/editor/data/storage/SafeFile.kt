package com.dxproline.editor.data.storage

import com.dxproline.editor.data.model.RecentFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID

/**
 * Only this makes new names and renames in a folder survive a sudden loss of power. Without it, the deletion
 * of an old file may be kept and the arrival of its replacement lost. False where it is not possible.
 */
internal fun syncFolder(folder: File): Boolean = try {
    FileChannel.open(folder.toPath(), StandardOpenOption.READ).use { it.force(true) }
    true
} catch (_: IOException) {
    false
}

/** Replaces [target] in one step, so an interrupted write leaves its previous content. */
private fun replace(target: File, write: DataOutputStream.() -> Unit) {
    val next = File(target.path + ".new")
    try {
        FileOutputStream(next).use {
            // Straight to the file, a copy of the largest texts may not fit into the memory.
            DataOutputStream(it.buffered()).run { write(); flush() }
            it.fd.sync()
        }
        Files.move(next.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        target.parentFile?.let(::syncFolder)
    } catch (error: IOException) {
        next.delete()
        throw error
    }
}

/** The old content stays until the new one is completely written. */
internal fun replaceFile(target: File, bytes: ByteArray) = replace(target) { write(bytes) }

/**
 * Holds the previous content of files while a new one is being written over them, each in its own file next to [file].
 * When the process or the phone dies in between, the next start finds it here and can put it back.
 * Only a finished save removes an entry. Everything else that is not needed anymore, or cannot be read, is set aside.
 */
class SaveJournal(private val file: File) {
    class Entry(val uri: String, val name: String, val before: ByteArray, val after: ByteArray) {
        /** Anything but the beginning of either content was written by somebody else and must stay. */
        fun isCut(now: ByteArray): Boolean {
            fun startsLike(whole: ByteArray) = now.size < whole.size && now.contentEquals(whole.copyOf(now.size))
            return (startsLike(after) || startsLike(before)) && !now.contentEquals(before) && !now.contentEquals(after)
        }
        fun isSame(other: Entry) = uri == other.uri && before.contentEquals(other.before) && after.contentEquals(other.after)
    }

    private fun of(uri: String) = File(file.path + "-" + UUID.nameUUIDFromBytes(uri.toByteArray()))
    private fun files(name: Regex) = file.absoluteFile.parentFile?.listFiles {
        it.isFile && it.name.startsWith(file.name + "-") && name.matches(it.name.substring(file.name.length + 1)) }.orEmpty().toList()
    /** Up to 0.8.2 there was one entry for all files, in [file] itself. */
    private fun all() = files(ID) + listOf(file).filter(File::isFile)

    @Synchronized fun begin(entry: Entry) {
        val target = of(entry.uri)
        if (target.isFile && read(target) == null) aside(target)
        write(target, entry)
    }

    private fun write(target: File, entry: Entry) = replace(target) {
        writeUTF(entry.uri)
        writeUTF(entry.name)
        for (bytes in listOf(entry.before, entry.after)) {
            writeInt(bytes.size)
            write(bytes)
        }
    }

    /** The saves that did not come to their end. */
    fun entries(): List<Entry> = all().mapNotNull(::read).distinctBy { it.uri }

    /** Null when the last save of [uri] came to its end. */
    fun pending(uri: String): Entry? = read(of(uri)) ?: read(file)?.takeIf { it.uri == uri }

    private fun read(file: File): Entry? {
        if (!file.isFile) return null
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                fun bytes(): ByteArray {
                    val size = input.readInt()
                    if (size < 0 || size > file.length()) throw IOException("Damaged length")
                    return ByteArray(size).also(input::readFully)
                }
                Entry(input.readUTF(), input.readUTF(), bytes(), bytes())
            }
        } catch (_: IOException) {
            null
        }
    }

    /** After a finished save. */
    @Synchronized fun clear(uri: String) {
        of(uri).delete()
        if (read(file)?.uri == uri) file.delete()
    }

    /** Before the first look at the entries. An entry whose writing did not come to its end goes away, its save has not begun. */
    @Synchronized fun tidy() {
        (files(NEW) + File(file.path + ".new")).forEach { it.delete() }
        for (one in all()) if (one.length() == 0L) one.delete() else if (read(one) == null) aside(one)
        // The one of the old version is the older one.
        read(file)?.let { if (of(it.uri).isFile) aside(file) }
    }

    /** Leaves the content of [uri] in the storage of the app, but it is not asked about anymore. When it is not possible, the entry stays. */
    @Synchronized fun setAside(uri: String) {
        val old = read(file)?.uri == uri
        aside(of(uri))
        if (old) aside(file)
    }

    /** Keeps a content that is about to be replaced and that may come from another app. */
    @Synchronized fun keep(entry: Entry) = write(free(of(entry.uri)), entry)

    /** What was set aside, with null for what cannot be read. The name tells them apart. */
    @Synchronized fun kept(): Map<String, Entry?> = setAsideFiles().associate { it.name to read(it) }
    /** After the content is safe somewhere else. */
    @Synchronized fun forget(name: String) { setAsideFiles().firstOrNull { it.name == name }?.delete() }
    private fun setAsideFiles() = file.absoluteFile.parentFile?.listFiles { it.isFile && it.name.startsWith(file.name + "-") && it.name.endsWith(KEPT) }.orEmpty().sortedBy { it.lastModified() }

    /** Nothing that was set aside before is replaced. */
    private fun free(source: File) = generateSequence(1) { it + 1 }.map { File(source.path + "-$it" + KEPT) }.first { !it.exists() }

    private fun aside(source: File) {
        if (!source.isFile) return
        try {
            Files.move(source.toPath(), free(source).toPath())
            file.absoluteFile.parentFile?.let(::syncFolder)
        } catch (_: IOException) {
            // It stays where it is.
        }
    }

    private companion object {
        const val KEPT = ".kept"
        const val UUIDS = "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"
        val ID = Regex(UUIDS)
        val NEW = Regex("$UUIDS(-[0-9]+\\.kept)?\\.new")
    }
}

class RecentStore(private val file: File) {
    fun load(): List<RecentFile> = try {
        if (!file.exists()) emptyList()
        else DataInputStream(file.inputStream().buffered()).use { input ->
            List(input.readInt()) { RecentFile(input.readUTF(), input.readUTF()) }
        }
    } catch (_: IOException) {
        emptyList()
    }

    fun save(files: List<RecentFile>) = replace(file) {
        writeInt(files.size)
        files.forEach {
            writeUTF(it.uri)
            writeUTF(it.name)
        }
    }
}
