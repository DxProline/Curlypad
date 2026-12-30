package com.dxproline.editor.data.repository

import com.dxproline.editor.data.model.TextLimits
import com.dxproline.editor.data.model.DecodedText
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.data.storage.SaveJournal
import com.dxproline.editor.data.storage.TextFileCodec
import com.dxproline.editor.data.storage.UnsupportedText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

sealed interface FileOperationResult {
    data class Opened(val file: FileMetadata, val content: DecodedText) : FileOperationResult
    /** [replaced] is what the file held before. */
    class Saved(val file: FileMetadata, val replaced: ByteArray = ByteArray(0)) : FileOperationResult
    /** The file no longer holds what the editor last read or wrote. */
    data object ChangedElsewhere : FileOperationResult
    /** [gone] is set when the file was not there or access to it was refused. */
    class Failure(val message: String, val gone: Boolean = false, /** The previous content, when it could not be put back. */ val lost: ByteArray? = null) : FileOperationResult
}

/**
 * What was found after an interrupted save. [previous] is the old content of a file that cannot be opened anymore, [cut] what was replaced by it.
 * The journal keeps [previous] until [FileRepository.settled].
 */
class Recovery(val message: String, val uri: String = "", val name: String = "", val previous: ByteArray? = null, val cut: ByteArray? = null,
               internal val entry: SaveJournal.Entry? = null)

/** How a file compares with the text the editor last read from it or wrote to it. */
sealed interface DiskState {
    data class Same(val file: FileMetadata) : DiskState
    /** The file already holds exactly the unsaved text of the editor. */
    data class HoldsText(val file: FileMetadata) : DiskState
    data class Changed(val file: FileMetadata) : DiskState
    data object Missing : DiskState
    /** The provider does not answer now, for example without a connection. */
    data object Unknown : DiskState
}

class FileRepository(
    private val storage: FileStorage,
    private val maxBytes: Int = TextLimits.BYTES,
    private val maxLines: Int = TextLimits.LINES,
    private val maxChars: Int = TextLimits.CHARS,
    private val journal: SaveJournal? = null,
) {
    init {
        require(maxBytes > 0)
    }

    /**
     * Saves and repairs go one after another. A save must not take another one that is still running for an interrupted one.
     * What has begun runs to its end, the caller may be gone meanwhile.
     */
    private suspend fun <T> alone(work: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.IO + NonCancellable) { saving.withLock { work() } }

    /** For [hint] and [exact] see [TextFileCodec.decode]. */
    suspend fun open(uri: String, hint: FileEncoding? = null, exact: FileEncoding? = null, retain: Boolean = true): FileOperationResult = withContext(Dispatchers.IO) {
        try {
            val file = storage.metadata(uri)
            if ((file.sizeBytes ?: 0) > maxBytes) return@withContext tooLarge()
            val bytes = storage.openRead(uri).use { readBounded(it, maxBytes) } ?: return@withContext tooLarge()
            val content = TextFileCodec.decode(bytes, hint, exact)
            // The text layout of Android would crash, and again on every start with the restored tab.
            if (content.text.length > maxChars) return@withContext FileOperationResult.Failure("Too many characters. The current limit is $maxChars characters.")
            if (LineBreaks.countLines(content.text) > maxLines) return@withContext FileOperationResult.Failure(
                "Too many lines. The current limit is $maxLines lines.")
            if (retain) storage.retainAccess(file)
            FileOperationResult.Opened(file.copy(sizeBytes = bytes.size.toLong()), content)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: UnsupportedText) {
            FileOperationResult.Failure(error.message.orEmpty())
        } catch (_: SecurityException) {
            FileOperationResult.Failure("Access denied. Select the file again to grant read access.", gone = true)
        } catch (_: FileNotFoundException) {
            FileOperationResult.Failure("File not found or no longer available.", gone = true)
        } catch (_: IOException) {
            FileOperationResult.Failure("Could not read the file. Check its availability and try again.")
        } catch (_: RuntimeException) {
            FileOperationResult.Failure("The file provider could not open this document.")
        } catch (_: OutOfMemoryError) {
            FileOperationResult.Failure("There is not enough memory to open a file this large.")
        }
    }

    /**
     * Writes [text] to [uri] and reads it back. When that fails, the previous content is put back.
     * With [expected] the file is written only if it still holds that text in [expectedFormat].
     * A copy does not become the file of a tab, so without [retain] the access to it ends with the app.
     */
    suspend fun save(uri: String, text: String, format: FileEncoding, expected: String?,
                     expectedFormat: FileEncoding = format, retain: Boolean = true): FileOperationResult =
        // An interrupted write would damage the file, so it always runs to the end.
        alone {
            var before = ByteArray(0)
            var writing = false
            try {
                val bytes = TextFileCodec.encode(text, format)
                // What could not be opened again must not replace anything.
                TextFileCodec.decode(bytes, format)
                // An earlier save may have failed so badly that not even the previous content could be put back.
                journal?.pending(uri)?.let { repair(it, starting = false) }
                val broken = journal?.pending(uri)
                before = storage.openRead(uri).use { readBounded(it, MAX_REPLACED) } ?: return@alone if (expected != null)
                    FileOperationResult.ChangedElsewhere
                else FileOperationResult.Failure("The file to be replaced is too large to be replaced safely. Choose another one. $KEPT")
                val now = before
                val about = try { storage.metadata(uri) } catch (_: Exception) { null }
                val cut = broken != null && broken.isCut(before)
                if (cut) before = broken.before
                if (expected != null && !before.contentEquals(TextFileCodec.encode(expected, expectedFormat))) {
                    return@alone FileOperationResult.ChangedElsewhere
                }
                // An empty file has nothing to lose, so a new one can be saved even without space for the journal.
                if (journal != null && before.isNotEmpty() && !before.contentEquals(bytes)) try {
                    journal.begin(SaveJournal.Entry(uri, about?.name ?: "the file", before, bytes))
                } catch (_: IOException) {
                    return@alone FileOperationResult.Failure(
                        "There is not enough free space to save safely. The file was not changed. $KEPT")
                }
                // Another app may have written meanwhile. The moment that is left cannot be closed, Android has no lock for files.
                if (!storage.openRead(uri).use { matches(it, now) }) {
                    // The content before the interrupted save is nowhere else.
                    if (cut) journal.setAside(uri) else journal?.clear(uri)
                    return@alone FileOperationResult.ChangedElsewhere
                }
                // The file already holds the text. Writing it again could only damage it.
                if (!cut && before.contentEquals(bytes)) {
                    journal?.clear(uri)
                    val file = storage.metadata(uri).copy(sizeBytes = bytes.size.toLong())
                    if (retain) storage.retainAccess(file)
                    return@alone FileOperationResult.Saved(file, ByteArray(0))
                }
                writing = true
                storage.write(uri, bytes)
                if (!holds(uri, bytes)) throw IOException("The provider stored something else")
                writing = false
                journal?.clear(uri)
                // The text is in the file now. A provider that does not answer this question changes nothing about it.
                val file = (try { storage.metadata(uri) } catch (error: Exception) { about ?: throw error }).copy(sizeBytes = bytes.size.toLong(), canWrite = true)
                if (retain) storage.retainAccess(file)
                FileOperationResult.Saved(file, if (before.contentEquals(bytes)) ByteArray(0) else before)
            } catch (error: Exception) {
                var seen: ByteArray? = null
                // Null when the file cannot be read. It may hold the text of another app, so the journal waits until it can.
                var found: Boolean? = false
                if (writing) try {
                    val after = TextFileCodec.encode(text, format)
                    seen = storage.openRead(uri).use { readBounded(it, maxOf(before.size, after.size)) }
                    found = isForeign(seen, before, after)
                } catch (_: Exception) {
                    found = null
                }
                if (found == false && seen != null) {
                    // What looks like our own unfinished text could also be a short one of another app.
                    if (seen.isNotEmpty() && !seen.contentEquals(before)) try {
                        journal?.keep(SaveJournal.Entry(uri, nameOf(uri), seen, ByteArray(0)))
                    } catch (_: Exception) {
                        // The previous content matters more.
                    }
                    // Another app may have written since the file was read, its text must stay.
                    try {
                        if (!storage.openRead(uri).use { matches(it, seen) }) found = true
                    } catch (_: Exception) {
                        found = null
                    }
                }
                val foreign = found == true
                if (foreign) journal?.setAside(uri)
                FileOperationResult.Failure(when {
                    foreign -> "Another app wrote to the file at the same moment, so it was left as it is now. Its previous content is in Preferences > Backup. $KEPT"
                    writing && found == false && putBack(uri, before) ->
                        "Could not save the file. " + (if (isFull(error)) "There is not enough free space. " else "") +
                            "Its previous content was put back. $KEPT"
                    writing -> "Could not save the file and it may be incomplete. $KEPT"
                    error is UnsupportedText -> error.message + " " + KEPT
                    error is SecurityException -> "Access denied. Use Save As to choose where to save. $KEPT"
                    error is FileNotFoundException ->
                        "The file no longer exists. Use Save As to save it again. $KEPT"
                    else -> "Could not save the file. $KEPT"
                }, lost = before.takeIf { foreign })
            } catch (_: OutOfMemoryError) {
                // The entry in the journal stays, the next save or start looks at the file again.
                FileOperationResult.Failure("There is not enough memory to save a text this long. " +
                    (if (writing) "The file may be incomplete, its previous content is kept in the storage of the app. " else "The file was not changed. ") + KEPT)
            }
        }

    /** Finds out whether another app changed or deleted [file]. [text] in [format] is what the editor has now. */
    suspend fun check(file: FileMetadata, originalFormat: FileEncoding, original: String, format: FileEncoding, text: String): DiskState =
        withContext(Dispatchers.IO) {
            try {
                val now = storage.metadata(file.uri)
                val told = now.lastModified != null || now.sizeBytes != null
                // Without a time a change of the same length would stay hidden, so a short file is read.
                val certain = now.lastModified != null || (now.sizeBytes ?: 0) > CHEAP_TO_READ
                if (told && certain && now.lastModified == file.lastModified && now.sizeBytes == file.sizeBytes)
                    return@withContext DiskState.Same(now)
                val limit = maxOf(maxBytes, (text.length + 1) * 3, (original.length + 1) * 3)
                // Without a time and a size the whole file would have to be read each time, possibly from the network.
                val bytes = storage.openRead(file.uri).use { if (told) readBounded(it, limit) else null }
                when {
                    !told -> DiskState.Unknown
                    bytes == null -> DiskState.Changed(now)
                    bytes.contentEquals(TextFileCodec.encode(original, originalFormat)) -> DiskState.Same(now)
                    (text != original || format !== originalFormat) && bytes.contentEquals(encodeOrNull(text, format)) -> DiskState.HoldsText(now)
                    else -> DiskState.Changed(now)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isGone(file.uri)) DiskState.Missing else DiskState.Unknown
            }
        }

    /** Providers report a deleted file in different ways, so only a failed attempt to open it counts. */
    private fun isGone(uri: String) = try {
        storage.openRead(uri).close()
        false
    } catch (error: Exception) {
        error is FileNotFoundException || error is SecurityException || error is IllegalArgumentException
    }

    /** Repairs files whose saving was cut off by the end of the process. Returns what to tell the user. */
    suspend fun recover(): List<Recovery> = alone {
        journal?.tidy()
        journal?.entries().orEmpty().mapNotNull { repair(it, starting = true) }
    }

    /** Hands over what was set aside earlier. An entry goes away once [store] says that it is safe elsewhere. */
    suspend fun releaseKept(store: suspend (id: String, uri: String, name: String, content: ByteArray) -> Boolean) = alone {
        for ((id, entry) in journal?.kept().orEmpty()) if (entry != null && (entry.before.isEmpty() || store(id, entry.uri, entry.name, entry.before))) journal?.forget(id)
    }

    /** [Recovery.previous] is safe elsewhere, or it is no text and only stays in the storage of the app. */
    suspend fun settled(recovery: Recovery, safe: Boolean) = alone {
        // A later save may have its own entry by now.
        val asked = recovery.entry
        if (asked == null || journal?.pending(recovery.uri)?.isSame(asked) != true) return@alone
        if (safe) journal.clear(recovery.uri) else journal.setAside(recovery.uri)
    }

    private fun repair(entry: SaveJournal.Entry, starting: Boolean): Recovery? {
        val journal = journal ?: return null
        val now = try {
            storage.openRead(entry.uri).use { readBounded(it, maxOf(entry.before.size, entry.after.size)) }
        } catch (_: Exception) {
            val message = "Saving \"${entry.name}\" was interrupted and the file cannot be opened now."
            // A storage that is only unreachable may answer next time. Otherwise, the journal is the last place with the old content.
            if (!isGone(entry.uri)) return Recovery("$message $STILL")
            if (!starting) return null
            return Recovery(message, entry.uri, entry.name, previous = entry.before, entry = entry)
        }
        if (now == null || !entry.isCut(now)) {
            // After two interrupted saves the file may hold a part of an even older one. Then only the journal has the previous content.
            if (now != null && (now.contentEquals(entry.before) || now.contentEquals(entry.after))) journal.clear(entry.uri)
            else return somethingElse(entry)
            return null
        }
        // It looks like the beginning of what was being written. It could also be a short text of another app.
        if (now.isNotEmpty()) try {
            journal.keep(SaveJournal.Entry(entry.uri, entry.name, now, ByteArray(0)))
        } catch (_: IOException) {
            return Recovery("Saving \"${entry.name}\" was interrupted and there is not enough free space to repair the file. $STILL")
        }
        // Another device may have written the file meanwhile, its version must stay.
        try {
            if (!storage.openRead(entry.uri).use { matches(it, now) }) return somethingElse(entry)
        } catch (_: Exception) {
            return Recovery("Saving \"${entry.name}\" was interrupted and the file cannot be read now. $STILL")
        }
        return if (putBack(entry.uri, entry.before)) {
            Recovery("Saving \"${entry.name}\" was interrupted. Its previous content was put back. $STILL", entry.uri, entry.name, cut = now.takeIf { it.isNotEmpty() })
        } else Recovery("Saving \"${entry.name}\" was interrupted and the file is incomplete. $STILL")
    }

    /** Somebody else has written the file since. It stays as it is and the content from before the save goes to the backups. */
    private fun somethingElse(entry: SaveJournal.Entry): Recovery? {
        journal?.setAside(entry.uri)
        return if (entry.before.isEmpty()) null else Recovery("Saving \"${entry.name}\" was interrupted and the file now holds something else. " +
            "Its content from before that save was kept, see Preferences > Backup.", entry.uri, entry.name)
    }

    /** The provider may choose a slightly different name, for example when the wanted one is taken. */
    suspend fun rename(uri: String, name: String): FileOperationResult = withContext(Dispatchers.IO + NonCancellable) {
        try {
            val target = storage.rename(uri, name)
                ?: return@withContext FileOperationResult.Failure("The place where this file is stored does not support renaming.")
            // The file has its new address already, so a provider that does not answer now must not leave the tab with the old one.
            val file = try { storage.metadata(target) } catch (_: Exception) { FileMetadata(target, name, canWrite = true) }
            try { storage.retainAccess(file) } catch (_: Exception) { }
            FileOperationResult.Saved(file)
        } catch (_: Exception) {
            FileOperationResult.Failure("The file could not be renamed. It may have been moved or deleted, or the name is not allowed.")
        }
    }

    /** False when the place where the file is stored does not allow it. */
    suspend fun delete(uri: String): Boolean = withContext(Dispatchers.IO + NonCancellable) {
        try {
            storage.delete(uri)
        } catch (_: Exception) {
            false
        }
    }

    fun release(uri: String) = storage.releaseAccess(uri)

    /** Android wraps the reason given by the system into other exceptions. */
    private fun isFull(error: Throwable) = generateSequence(error) { it.cause }.any { "ENOSPC" in it.message.orEmpty() }

    private fun nameOf(uri: String) = try {
        storage.metadata(uri).name
    } catch (_: Exception) {
        "the file"
    }

    private fun encodeOrNull(text: String, format: FileEncoding) = try {
        TextFileCodec.encode(text, format)
    } catch (_: UnsupportedText) {
        null
    }

    /** A cloud provider may need a moment before it returns what it was given. */
    private fun holds(uri: String, bytes: ByteArray): Boolean {
        repeat(3) { attempt ->
            if (attempt > 0) Thread.sleep(300)
            if (storage.openRead(uri).use { matches(it, bytes) }) return true
        }
        return false
    }

    /** True when the file holds neither a part of the new text nor of the old one, so somebody else has written it. */
    private fun isForeign(now: ByteArray?, before: ByteArray, after: ByteArray) =
        now == null || !now.contentEquals(before) && !now.contentEquals(after) && !SaveJournal.Entry("", "", before, after).isCut(now)

    private fun putBack(uri: String, bytes: ByteArray) = try {
        storage.write(uri, bytes)
        if (holds(uri, bytes)) {
            journal?.clear(uri)
            true
        } else false
    } catch (_: Exception) {
        false
    }

    private fun tooLarge() = FileOperationResult.Failure(
        "File too large. The current limit is " +
            (if (maxBytes % 1048576 == 0) "${maxBytes / 1048576} MiB" else "$maxBytes bytes") + "."
    )

    private companion object {
        val saving = Mutex()
        const val KEPT = "Your text is still open in the editor."
        const val STILL = "Check the text in the editor and save it again."
        const val CHEAP_TO_READ = 64 * 1024
        const val MAX_REPLACED = TextLimits.BYTES
    }

    /** Whether there is exactly [expected]. It needs no second copy of a large file. */
    private fun matches(input: InputStream, expected: ByteArray): Boolean {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var at = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return at == expected.size
            if (count == 0) throw IOException("Stream returned no data")
            if (count > expected.size - at) return false
            for (i in 0 until count) if (buffer[i] != expected[at + i]) return false
            at += count
        }
    }
}

/** Null when there is more than [limit] bytes. */
internal fun readBounded(input: InputStream, limit: Int): ByteArray? {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (output.size() < limit) {
        val count = input.read(buffer, 0, minOf(buffer.size, limit - output.size()))
        if (count < 0) return output.toByteArray()
        if (count == 0) throw IOException("Stream returned no data")
        output.write(buffer, 0, count)
    }
    // Probe one more byte, even when the reported length was exactly the limit.
    return if (input.read() == -1) output.toByteArray() else null
}
