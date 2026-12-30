package com.dxproline.editor.utils

import java.net.URLDecoder

/** The path of a file as people know it. Other providers than the storage of the phone have only an address. */
fun readablePath(uri: String): String {
    if (uri.startsWith("project:")) return "Project Panel " + uri.last()
    val clean = if (uri.startsWith("content://")) uri.substringBefore('?').substringBefore('#') else uri
    val id = clean.substringAfter("/document/", "")
    val encoded = if (id.startsWith("raw:") || id.startsWith("raw%3A", ignoreCase = true)) id else clean.substringAfterLast('/')
    val path = try {
        // The last part of the address is usually the encoded path. A plus is a character of the name there.
        URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        return uri
    }
    if (uri.startsWith("content://") && path.startsWith("raw:/")) return path.removePrefix("raw:")
    if (!uri.startsWith("content://com.android.externalstorage.documents/")) return path
    val volume = path.substringBefore(':')
    return (if (volume == "primary") "/storage/emulated/0/" else "/storage/$volume/") + path.substringAfter(':')
}

/** A provider may expose only an opaque ID. Never copy a portion of its content URI. */
internal fun readableDirectory(uri: String): String? {
    val path = readablePath(uri)
    if (path.startsWith("content://")) return null
    val slash = path.lastIndexOf('/')
    return when (slash) {
        -1 -> null
        0 -> "/"
        else -> path.substring(0, slash)
    }
}

/** The provider and its own name of the document, which is a path on the storage of the phone. Null for other addresses. */
fun documentPath(uri: String): Pair<String, String>? {
    val parts = uri.removePrefix("content://").split('/')
    if (parts.size < 3 || parts[parts.size - 2] != "document" || !uri.startsWith("content://")) return null
    return try {
        parts[0] to URLDecoder.decode(parts.last().replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** A file has one address from the picker and another one from an opened folder. */
fun sameFile(a: String?, b: String?): Boolean = a == b || a != null && b != null && documentPath(a).let { it != null && it == documentPath(b) }
