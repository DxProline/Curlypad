package com.dxproline.editor.utils

import java.net.URLDecoder

/** The path of a file as people know it. Other providers than the storage of the phone have only an address. */
fun readablePath(uri: String): String {
    if (uri.startsWith("project:")) return "Project Panel " + uri.last()
    val path = try {
        // The last part of the address is usually the encoded path. A plus is a character of the name there.
        URLDecoder.decode(uri.substringAfterLast('/').replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        return uri
    }
    if (!uri.startsWith("content://com.android.externalstorage.documents/")) return path
    val volume = path.substringBefore(':')
    return (if (volume == "primary") "/storage/emulated/0/" else "/storage/$volume/") + path.substringAfter(':')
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
