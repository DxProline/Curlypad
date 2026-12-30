package com.dxproline.editor.data.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import androidx.core.net.toUri
import com.dxproline.editor.data.model.FileMetadata
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.SyncFailedException

class AndroidFileStorage(private val context: Context) : FileStorage {
    private val resolver = context.contentResolver

    override fun metadata(uri: String): FileMetadata {
        val source = uri.toUri()
        require(source.scheme == ContentResolver.SCHEME_CONTENT && !source.authority.isNullOrBlank())
        var name: String? = null
        var size: Long? = null
        var writable: Boolean? = null
        var changed: Long? = null
        // Some providers omit optional columns, even for an openable document.
        resolver.query(source, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                fun column(key: String) = cursor.getColumnIndex(key).takeIf { it >= 0 && !cursor.isNull(it) }
                name = column(OpenableColumns.DISPLAY_NAME)?.let(cursor::getString)
                size = column(OpenableColumns.SIZE)?.let(cursor::getLong)?.takeIf { it >= 0 }
                changed = column(Document.COLUMN_LAST_MODIFIED)?.let(cursor::getLong)?.takeIf { it > 0 }
                writable = column(Document.COLUMN_FLAGS)?.let {
                    cursor.getInt(it) and Document.FLAG_SUPPORTS_WRITE != 0
                }
            }
        }
        val mime = try {
            resolver.getType(source)
        } catch (_: RuntimeException) {
            null
        }
        return FileMetadata(
            uri, name?.takeIf { it.isNotBlank() } ?: "Untitled", size, mime,
            canWrite = writable != false && granted(source, Intent.FLAG_GRANT_WRITE_URI_PERMISSION),
            lastModified = changed
        )
    }

    override fun openRead(uri: String): InputStream =
        resolver.openInputStream(uri.toUri()) ?: throw FileNotFoundException()

    override fun write(uri: String, bytes: ByteArray) {
        val target = resolver.openFileDescriptor(uri.toUri(), "wt") ?: throw FileNotFoundException()
        ParcelFileDescriptor.AutoCloseOutputStream(target).use { output ->
            output.write(bytes)
            output.flush()
            try {
                target.fileDescriptor.sync()
            } catch (_: SyncFailedException) {
                // Cloud providers hand out a pipe, which cannot be synced.
            }
        }
    }

    override fun rename(uri: String, name: String): String? {
        val source = uri.toUri()
        if (!DocumentsContract.isDocumentUri(context, source)) return null
        val flags = resolver.query(source, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {
            if (it.moveToFirst()) it.getInt(0) else 0
        } ?: 0
        if (flags and Document.FLAG_SUPPORTS_RENAME == 0) return null
        // Null means that the address stays the same.
        return (DocumentsContract.renameDocument(resolver, source, name) ?: source).toString()
    }

    override fun canStillWrite(uri: String) = granted(uri.toUri(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

    private fun granted(uri: Uri, mode: Int) =
        context.checkUriPermission(uri, Process.myPid(), Process.myUid(), mode) ==
            PackageManager.PERMISSION_GRANTED

    override fun retainAccess(file: FileMetadata) {
        val uri = file.uri.toUri()
        // Retain read independently so a temporary write grant cannot block it.
        for (mode in listOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) {
            if (mode == Intent.FLAG_GRANT_WRITE_URI_PERMISSION && !file.canWrite) continue
            if (granted(uri, mode)) {
                try {
                    resolver.takePersistableUriPermission(uri, mode)
                } catch (_: SecurityException) {
                    // Temporary access is sufficient for the already loaded document.
                }
            }
        }
    }

    override fun openFolder(tree: String): FolderItem {
        val source = tree.toUri()
        for (mode in listOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) try {
            resolver.takePersistableUriPermission(source, mode)
        } catch (_: SecurityException) {
            // Without a lasting access the folder works until the app ends.
        }
        val folder = DocumentsContract.buildDocumentUriUsingTree(source, DocumentsContract.getTreeDocumentId(source))
        val name = resolver.query(folder, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        return FolderItem(folder.toString(), name?.takeIf { it.isNotBlank() } ?: "Folder", folder = true)
    }

    override fun children(folder: String): List<FolderItem> = try {
        val source = folder.toUri()
        val address = DocumentsContract.buildChildDocumentsUriUsingTree(source, DocumentsContract.getDocumentId(source))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        resolver.query(address, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    add(FolderItem(DocumentsContract.buildDocumentUriUsingTree(source, id).toString(), cursor.getString(1) ?: id,
                        cursor.getString(2) == Document.MIME_TYPE_DIR))
                }
            }
        } ?: throw IOException("The provider did not answer")
    } catch (error: RuntimeException) {
        // The access was taken back or the folder is gone.
        throw IOException(error)
    }

    override fun releaseFolders(needed: (String) -> Boolean) {
        resolver.persistedUriPermissions.filter { DocumentsContract.isTreeUri(it.uri) }.forEach {
            val folder = DocumentsContract.buildDocumentUriUsingTree(it.uri, DocumentsContract.getTreeDocumentId(it.uri))
            if (!needed(folder.toString())) releaseAccess(it.uri.toString())
        }
    }

    override fun delete(uri: String): Boolean {
        val source = uri.toUri()
        if (!DocumentsContract.isDocumentUri(context, source)) return false
        val flags = resolver.query(source, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use { if (it.moveToFirst()) it.getInt(0) else 0 } ?: 0
        return flags and Document.FLAG_SUPPORTS_DELETE != 0 && DocumentsContract.deleteDocument(resolver, source)
    }

    override fun releaseAccess(uri: String) {
        val source = uri.toUri()
        // Android limits how many files an app may keep access to.
        val held = resolver.persistedUriPermissions.firstOrNull { it.uri == source } ?: return
        val modes = (if (held.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (held.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        try {
            resolver.releasePersistableUriPermission(source, modes)
        } catch (_: SecurityException) {
            // It has already been revoked.
        }
    }
}
