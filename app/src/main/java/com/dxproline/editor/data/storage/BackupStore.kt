package com.dxproline.editor.data.storage

import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.TextLimits
import java.io.*
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Why a text was put aside. The number is stored. */
enum class BackupReason(val label: String) {
    SAVED("before saving"), CLOSED("closed without saving"), EDITED("while editing"), RELOADED("before reloading"), DELETED("before deleting"), INTERRUPTED("from an interrupted save")
}

/** One older text. [source] tells versions of the same file or tab from the others. */
data class Backup(val id: String, val source: String, val name: String, val time: Long, val reason: BackupReason, val length: Int)

class BackupText(val text: String, val format: FileEncoding)

/**
 * Older versions of texts in the private storage of the app, compressed. The current texts are in the session,
 * this is for the ones the user has already overwritten or thrown away. All calls belong off the main thread.
 */
class BackupStore(
    private val folder: File, private val maxBytes: Long = 32L * 1024 * 1024,
) {
    /** Keeps the newest [versions] of [source]. Nothing is stored twice: false when the newest version of [source] already has this text. */
    @Synchronized fun add(source: String, name: String, text: String, format: FileEncoding, reason: BackupReason,
                          time: Long = System.currentTimeMillis(), versions: Int = 10): Boolean {
        if (text.isEmpty()) return false
        val all = list()
        val last = all.firstOrNull { it.source == source }
        if (last != null && last.length == text.length && read(last.id)?.text == text) return false
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create the backup folder")
        // Sort by insertion even after a restart or clock change. Keep the actual time in the header.
        val latest = all.firstOrNull()?.id?.substringBefore('-')?.toLongOrNull() ?: -1L
        var order = maxOf(time, latest + 1)
        var id: String
        do id = "%015d-000".format(java.util.Locale.ROOT, order++) while (File(folder, id + READY).exists())
        val part = File(folder, "$id.part")
        try {
            FileOutputStream(part).use { file ->
                val packed = GZIPOutputStream(file.buffered())
                DataOutputStream(packed).apply {
                    writeInt(VERSION)
                    writeLong(time)
                    writeByte(reason.ordinal)
                    writeUTF(source)
                    writeUTF(name)
                    writeUTF(format.charsetName)
                    writeBoolean(format.hasBom)
                    writeInt(text.length)
                    // UTF-16 also keeps half of an emoji, which UTF-8 would not.
                    val bytes = ByteArray(8192)
                    var at = 0
                    while (at < text.length) {
                        val count = minOf(4096, text.length - at)
                        for (i in 0 until count) {
                            val c = text[at + i].code
                            bytes[2 * i] = (c shr 8).toByte()
                            bytes[2 * i + 1] = c.toByte()
                        }
                        write(bytes, 0, count * 2)
                        at += count
                    }
                    flush()
                }
                packed.finish()
                packed.flush()
                file.fd.sync()
            }
            if (!part.renameTo(File(folder, id + READY))) throw IOException("Cannot finish the backup")
            syncFolder(folder)
        } finally {
            part.delete()
        }
        prune(source, versions)
        return true
    }

    /** The newest first. Only the beginning of every file is read, a damaged one is left out. */
    @Synchronized fun list(): List<Backup> = files().mapNotNull { file ->
        try {
            open(file) { header(file) }
        } catch (_: IOException) {
            null
        }
    }.sortedByDescending { it.id }

    /** Null when the version is damaged or already gone. */
    @Synchronized fun read(id: String): BackupText? {
        val file = File(folder, id + READY)
        if (file !in files()) return null
        return try {
            open(file) {
                readInt()
                readLong()
                readByte()
                readUTF()
                readUTF()
                val format = FileEncoding.from(readUTF(), readBoolean())
                val bytes = ByteArray(textLength() * 2)
                readFully(bytes)
                // The checksum of the archive is compared only at its very end.
                if (read() != -1) throw IOException("Unexpected data")
                BackupText(java.nio.ByteBuffer.wrap(bytes).asCharBuffer().toString(), format)
            }
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized fun clear() = files().forEach { it.delete() }

    private fun files() = folder.listFiles { file: File -> file.name.endsWith(READY) }.orEmpty().toList()

    private fun <T> open(file: File, block: DataInputStream.() -> T): T =
        FileInputStream(file).use { block(DataInputStream(GZIPInputStream(it.buffered()))) }

    private fun DataInputStream.header(file: File): Backup {
        if (readInt() != VERSION) throw IOException("Unknown version")
        val time = readLong()
        val reason = BackupReason.entries.getOrNull(readByte().toInt()) ?: throw IOException("Unknown reason")
        val source = readUTF()
        val name = readUTF()
        readUTF()
        readBoolean()
        return Backup(file.name.removeSuffix(READY), source, name, time, reason, textLength())
    }

    /** More than the editor takes, so that no real text is ever refused, but no nonsense that would need all the memory. */
    private fun DataInputStream.textLength(): Int {
        val length = readInt()
        if (length !in 0..4 * TextLimits.CHARS) throw IOException("Invalid backup length")
        return length
    }

    /** The oldest go first, the newest version of every file only when nothing else is left. */
    private fun prune(source: String, versions: Int) {
        val seen = HashMap<String, Int>()
        val extra = ArrayList<Backup>()
        val last = ArrayList<Backup>()
        for (one in list()) {
            val count = seen.merge(one.source, 1, Int::plus)!!
            if (one.source == source && count > versions) File(folder, one.id + READY).delete()
            else if (count > 1) extra.add(one) else last.add(one)
        }
        var size = files().sumOf { it.length() }
        for ((id) in extra.asReversed() + last.asReversed().dropLast(1)) {
            if (size <= maxBytes) return
            val file = File(folder, id + READY)
            size -= file.length()
            file.delete()
        }
    }

    private companion object {
        const val VERSION = 1
        const val READY = ".bak.gz"
    }
}
