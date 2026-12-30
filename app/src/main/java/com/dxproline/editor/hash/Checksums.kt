package com.dxproline.editor.hash

import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.util.concurrent.CancellationException

enum class HashAlgorithm(val jca: String) {
    MD5("MD5"), SHA1("SHA-1"), SHA256("SHA-256"), SHA512("SHA-512")
}

/** One digest instance per operation. Callers own their input streams. */
object Checksums {
    private const val BUFFER = 16384
    private const val HEX = "0123456789abcdef"

    fun text(value: String, algorithm: HashAlgorithm, cancel: () -> Boolean = { false }): String =
        Sink(algorithm,cancel,null).apply { encode(value) }.finish()

    fun file(stream: InputStream, algorithm: HashAlgorithm, cancel: () -> Boolean = { false }): String =
        Sink(algorithm,cancel,null).apply { read(stream) }.finish()

    /** Zero-based logical lines, including a final empty line after an EOL. */
    fun textLines(value: String, algorithm: HashAlgorithm, cancel: () -> Boolean = { false },
                  emit: (Long,String) -> Unit) {
        Sink(algorithm,cancel,emit).apply { encode(value) }.finish()
    }

    /** Split the original bytes at 0D, 0A or 0D 0A. No BOM stripping or decoding. */
    fun fileLines(stream: InputStream, algorithm: HashAlgorithm, cancel: () -> Boolean = { false },
                  emit: (Long,String) -> Unit) {
        Sink(algorithm,cancel,emit).apply { read(stream) }.finish()
    }

    private class Sink(algorithm: HashAlgorithm, val cancel: () -> Boolean,
                       val emit: ((Long,String) -> Unit)?) : OutputStream() {
        private val digest = MessageDigest.getInstance(algorithm.jca)
        private var line = 0L
        private var previousCR = false

        private fun checkCancelled() {
            if (Thread.currentThread().isInterrupted || cancel()) throw CancellationException()
        }
        fun encode(text: String) {
            OutputStreamWriter(this,Charsets.UTF_8.newEncoder()).use { writer ->
                var start = 0
                while (start < text.length) {
                    checkCancelled()
                    val n = minOf(BUFFER,text.length-start)
                    writer.write(text,start,n)
                    start += n
                }
            }
        }
        fun read(input: InputStream) {
            val buffer = ByteArray(BUFFER)
            while (true) {
                checkCancelled()
                val n = input.read(buffer)
                if (n < 0) return
                if (n == 0) {
                    val one = input.read()
                    if (one < 0) return
                    write(one)
                } else write(buffer,0,n)
            }
        }
        override fun write(b: Int) = write(byteArrayOf(b.toByte()),0,1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (emit == null) {
                digest.update(b,off,len)
                return
            }
            var start = off
            val end = off+len
            for (p in off until end) {
                val value = b[p].toInt()
                if (value == 13 || value == 10) {
                    if (p > start) digest.update(b,start,p-start)
                    if (!(previousCR && value == 10)) {
                        checkCancelled()
                        emit(line++,hex())
                    }
                    start = p+1
                }
                previousCR = value == 13
            }
            if (end > start) digest.update(b,start,end-start)
        }

        fun finish(): String {
            checkCancelled()
            val result = hex()
            emit?.invoke(line,result)
            return result
        }
        private fun hex(): String {
            val bytes = digest.digest()
            return buildString(bytes.size*2) {
                for (b in bytes) {
                    append(HEX[(b.toInt() ushr 4) and 15])
                    append(HEX[b.toInt() and 15])
                }
            }
        }
    }
}
