package com.dxproline.editor.data.storage

import com.dxproline.editor.data.model.FileMetadata
import java.io.FileNotFoundException
import java.io.InputStream

/** A file or a folder inside an opened folder. */
data class FolderItem(val uri: String, val name: String, val folder: Boolean = false)

@Suppress("EmptyMethod") // Not every storage has a lasting access.
interface FileStorage {
    fun metadata(uri: String): FileMetadata
    fun openRead(uri: String): InputStream
    /** Replaces the whole content and returns only after it was handed over to the provider. */
    fun write(uri: String, bytes: ByteArray)
    fun retainAccess(file: FileMetadata)
    /** Returns the address of the renamed file, or null when its provider cannot rename. */
    fun rename(uri: String, name: String): String? = null
    /** Access may have been revoked while the app was closed. */
    fun canStillWrite(uri: String): Boolean
    /** Gives up the lasting access to a file that is neither open nor among the recent ones. */
    fun releaseAccess(uri: String) {}
    /** Keeps the access to a folder the user has chosen and returns it as a document. */
    fun openFolder(tree: String): FolderItem = throw FileNotFoundException()
    fun children(folder: String): List<FolderItem> = throw FileNotFoundException()
    /** Gives up the access to opened folders that [needed] refuses. */
    fun releaseFolders(needed: (folder: String) -> Boolean) {}
    /** False when the provider does not allow it. */
    fun delete(uri: String): Boolean = false
}
