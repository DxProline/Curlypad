package com.dxproline.editor.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class RawPathTest {
    private val downloads = "content://com.android.providers.downloads.documents/document/"

    @Test fun copyCurrentDirectoryFromRawDocument() {
        val uri = downloads + "raw%3A%2Fstorage%2Femulated%2F0%2FA+B%20%C5%99%2Fx.txt"
        assertEquals("/storage/emulated/0/A+B ř", readablePath(uri).substringBeforeLast('/', ""))
        assertEquals("/storage/emulated/0/A+B ř/x.txt", readablePath(uri))
    }

    @Test fun rawPathCanAlsoContainLiteralSeparators() {
        assertEquals("/tmp/x/file", readablePath(downloads + "raw:/tmp/x/file"))
        assertEquals("/tmp/a#b+z/x", readablePath(downloads + "raw%3a/tmp/a%23b+z/x?x=1"))
        assertEquals("/a/raw:/child", readablePath("content://p/tree/t/document/raw:%2Fa%2Fraw:%2Fchild"))
    }

    @Test fun parentHandlesRootAndUnknownPaths() {
        assertEquals("/", readableDirectory(downloads + "raw%3A%2Ff"))
        assertEquals("/a/b", readableDirectory(downloads + "raw%3A%2Fa%2Fb%2Ff"))
        assertEquals(null, readableDirectory(downloads + "100%"))
        assertEquals(null, readableDirectory(downloads + "23"))
    }

    @Test fun noGuessingForNumericIdsOrNonAbsoluteNames() {
        assertEquals("42", readablePath(downloads + "42"))
        assertEquals("raw:note", readablePath(downloads + "raw%3Anote"))
        assertEquals("raw%3A%2Fa", readablePath(downloads + "raw%253A%252Fa"))
        assertEquals("/storage/emulated/0/raw:file", readablePath("content://com.android.externalstorage.documents/document/primary%3Araw%3Afile"))
        assertEquals("content://x/100%", readablePath("content://x/100%"))
    }
}
