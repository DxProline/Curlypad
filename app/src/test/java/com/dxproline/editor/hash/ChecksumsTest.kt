package com.dxproline.editor.hash

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.CancellationException

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class ChecksumsTest {
    private fun vector(a: HashAlgorithm, empty: String, abc: String) {
        assertEquals(empty,Checksums.text("",a))
        assertEquals(abc,Checksums.text("abc",a))
        assertEquals(empty,Checksums.file("".byteInputStream(),a))
        assertEquals(abc,Checksums.file("abc".byteInputStream(),a))
        val lines = mutableListOf<String>()
        Checksums.textLines("abc\r\n",a) { _,s -> lines.add(s) }
        assertEquals(listOf(abc,empty),lines)
    }
    @Test fun md5() = vector(HashAlgorithm.MD5,
        "d41d8cd98f00b204e9800998ecf8427e","900150983cd24fb0d6963f7d28e17f72")
    @Test fun sha1() = vector(HashAlgorithm.SHA1,
        "da39a3ee5e6b4b0d3255bfef95601890afd80709","a9993e364706816aba3e25717850c26c9cd0d89d")
    @Test fun sha256() = vector(HashAlgorithm.SHA256,
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    @Test fun sha512() = vector(HashAlgorithm.SHA512,
        "cf83e1357eefb8bdf1542850d66d8007d620e4050b5715dc83f4a921d36ce9ce"+
        "47d0d13c5d85f2b0ff8318d2877eec2f63b931bd47417a81a538327af927da3e",
        "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a"+
        "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f")
    private val a = HashAlgorithm.SHA256
    @Test fun splitAcrossReads() {
        val s = "ř😀\r\n\nč\ra\n\r"
        val stream = object : ByteArrayInputStream(s.toByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b,off,minOf(len,1))
        }
        val expected = listOf("ř😀","","č","a","","").map { Checksums.text(it,a) }
        val hashes = mutableListOf<String>()
        Checksums.fileLines(stream,a) { n,h -> assertEquals(hashes.size.toLong(),n); hashes += h }
        assertEquals(expected,hashes)
    }
    @Test fun unicodeAndBinary() {
        val text = "a".repeat(16383)+"😀čř\n"
        for (algo in HashAlgorithm.entries) {
            assertEquals(Checksums.text(text,algo),Checksums.file(text.byteInputStream(),algo))
            assertNotEquals(Checksums.text(text,algo),Checksums.file(("\uFEFF"+text).byteInputStream(),algo))
        }
        assertEquals("6e340b9cffb37a989ca544e6bb780a2c78901d3fb33738768511a30617afa01d",
            Checksums.file(byteArrayOf(0).inputStream(),a))
        assertTrue(runCatching { Checksums.text("\uD800",a) }.isFailure)
    }
    @Test fun millionAs() {
        assertEquals("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0",
            Checksums.file("a".repeat(1000000).byteInputStream(),a))
    }
    @Test fun large() {
        val value = "ř😀\r\n".repeat(89999)+"ř😀"
        val expected = Checksums.text("ř😀",a)
        var count = 0
        Checksums.textLines(value,a) { _,h -> assertEquals(expected,h); count++ }
        assertEquals(90000,count)
        val empty = mutableListOf<String>()
        Checksums.fileLines("".byteInputStream(),a) { _,s -> empty.add(s) }
        assertEquals(listOf(Checksums.text("",a)),empty)
    }
    @Test fun cancellationAndReadError() {
        val r = runCatching { Checksums.file("text".byteInputStream(),a) { true } }
        assertTrue(r.exceptionOrNull() is CancellationException)
        val broken = object : java.io.InputStream() { override fun read(): Int = throw IOException("bad") }
        assertTrue(runCatching { Checksums.file(broken,a) }.exceptionOrNull() is IOException)
    }
}
