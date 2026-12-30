package com.dxproline.editor.ui.editor

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.core.net.toUri
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.utils.documentPath

/** Commands that hand something to another app. They return what to tell the user when there is none for it. */
internal class OtherApps(private val context: Context) {
    private fun start(intent: Intent, failure: String): String? = try {
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        failure
    } catch (_: RuntimeException) {
        // The access to the file may have been lost, or the provider does not let it be passed on.
        "The file could not be shared with another app."
    }

    private fun typeOf(file: FileMetadata) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.name.substringAfterLast('.', "").lowercase())
        ?: file.mimeType?.takeIf { it != "application/octet-stream" } ?: "text/plain"

    private fun viewing(file: FileMetadata, type: String) = Intent(Intent.ACTION_VIEW).setDataAndType(file.uri.toUri(), type)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The list of apps is always shown, this editor may be the default one itself. */
    fun view(file: FileMetadata) = start(Intent.createChooser(viewing(file, typeOf(file)), file.name), "No app can open this file.")

    fun browse(file: FileMetadata, browser: String) = start(viewing(file, "text/html").setPackage(browsers.getValue(browser)), "$browser is not installed.")

    fun web(address: String) = start(Intent(Intent.ACTION_VIEW, address.toUri()).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        "No browser is installed.")

    /** Names of the apps that stand among the icons of the phone. */
    fun installed(): List<String> = launchers().map { it.loadLabel(context.packageManager).toString() }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
    private fun launchers() = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)

    /** Starts an app by its name or package. */
    fun launch(name: String): String? {
        val found = launchers().let { all -> all.firstOrNull { it.activityInfo.packageName == name } ?: all.firstOrNull { it.loadLabel(context.packageManager).toString().equals(name, ignoreCase = true) } }
            ?: return "There is no app \"$name\". Write its name as it stands under its icon, or an address that starts with https://."
        return start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(found.activityInfo.packageName, found.activityInfo.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "The app could not be started.")
    }

    /** Shows the folder in the Files app of Android, which has the access to it by itself. [uri] is a file or, with [itself], the folder. */
    fun explore(uri: String, itself: Boolean = false): String? {
        val (provider, path) = documentPath(uri) ?: return NO_FOLDER
        val folder = if (itself) path else if ('/' in path) path.substringBeforeLast('/') else path.substringBefore(':', "").takeIf { it.isNotEmpty() }?.plus(":")
        if (folder == null || provider != STORAGE) return NO_FOLDER
        return start(Intent(Intent.ACTION_VIEW).setDataAndType(DocumentsContract.buildDocumentUri(provider, folder), DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "No file manager is installed.")
    }

    private companion object {
        const val STORAGE = "com.android.externalstorage.documents"
        const val NO_FOLDER = "Android does not tell in which folder this file is."
        val browsers = mapOf("Firefox" to "org.mozilla.firefox", "Chrome" to "com.android.chrome", "Edge" to "com.microsoft.emmx")
    }
}

/** The path at the caret, or the selected text. */
internal fun pathAt(text: String, from: Int, to: Int): String {
    if (from != to) return text.substring(from, to)
    fun part(c: Char) = !c.isWhitespace() && c !in "\"'<>|*?()[]{};,"
    var start = from
    var end = from
    while (start > 0 && part(text[start - 1])) start--
    while (end < text.length && part(text[end])) end++
    return text.substring(start, end).trimEnd('.', ':')
}
