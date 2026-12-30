package com.dxproline.editor.plugins

import com.dxproline.editor.wakatime.SmallJson
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import com.dxproline.editor.plugins.PluginStore.Result

class PluginStoreTest {
    private val dir = Files.createTempDirectory("plugin-case").toFile()
    private val root = dir.resolve("plugins")
    private val url = "https://offline.invalid/plugin.zip"
    private val old = "1.0.0"
    private val next = "1.1.0"
    private val key = "pretty"
    private fun files(version: String = old, change: Map<String, Any> = emptyMap()): Map<String, ByteArray> {
        val metadata = mapOf("id" to key, "name" to "Žluťoučký", "version" to version,
            "minCurlypadVersion" to "1.0.4", "languages" to listOf("cpp", "c"), "entry" to "worker.js",
            "license" to "MIT", "source" to url) + change
        return mapOf("plugin.json" to SmallJson.write(metadata).toByteArray(),
            "worker.js" to "// $version".toByteArray(),
            "bin/main.wasm" to byteArrayOf(0, 97, 115, 109, 1, 0, 0, 0), "licenses/MIT.txt" to byteArrayOf(1))
    }

    private fun zip(content: Map<String, ByteArray> = files()): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { output ->
            for ((name, data) in content) {
                output.putNextEntry(ZipEntry(name))
                output.write(data)
                output.closeEntry()
            }
        }
        return buffer.toByteArray()
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
    private fun store(
        bytes: ByteArray = zip(), version: String = old, size: Long = bytes.size.toLong(),
        sha: String = hash(bytes), limits: Limits = Limits(), hook: (Step) -> Unit = {}
    ): PluginStore {
        val release = Release(key, version, url, size, sha)
        return PluginStore(dir, "1.0.5", listOf(release),
            Download { _, consume -> bytes.inputStream().use(consume) }, limits, hook)
    }
    private fun installed() = PluginStore(dir, "1.0.5").installed()
    private fun installOld() = assertEquals(Result.INSTALLED, store().install(key))
    private fun upgrade(hook: (Step) -> Unit = {}) = store(zip(files(next)), next, hook = hook)

    @After fun clean() { dir.deleteRecursively() }

    @Test fun lifecycleAndProgress() {
        val data = zip()
        val p = store(data)
        assertEquals(Result.NOT_LISTED, p.install("absent"))
        val seen = mutableListOf<Long>()
        assertEquals(Result.INSTALLED, p.install(key) { done, total ->
            assertEquals(data.size.toLong(), total)
            seen.add(done)
        })
        assertEquals(0L, seen.first())
        assertEquals(data.size.toLong(), seen.last())
        assertEquals(seen.sorted(), seen)
        val info = installed().single()
        assertEquals("Žluťoučký", info.name)
        assertEquals(listOf("cpp", "c"), info.languages)
        assertEquals(old, info.version)
        assertEquals(Result.NOT_NEWER, p.install(key))
        val update = upgrade()
        assertEquals(next, update.updates().single().version)
        assertEquals(Result.INSTALLED, update.install(key))
        assertEquals(next, installed().single().version)
        assertTrue(update.updates().isEmpty())
        assertEquals(Result.NOT_NEWER, p.install(key))
        assertFalse(p.remove("../pretty"))
        assertTrue(p.remove(key))
        assertTrue(installed().isEmpty())
        assertTrue(root.list().orEmpty().isEmpty())
    }

    @Test fun strictCatalogAndIntegrityBeforeExtraction() {
        val bytes = zip()
        for (u in listOf("http://x", "https://a@b", "file:///x"))
            assertThrows(IllegalArgumentException::class.java) { Release(key, old, u, 1, hash(bytes)) }
        assertThrows(IllegalArgumentException::class.java) { Release("../x", old, url, 1, hash(bytes)) }
        assertThrows(IllegalArgumentException::class.java) { Release(key, old, url, 1, "bad") }
        val unexpected: (Step) -> Unit = { fail("Reached $it") }
        for (delta in listOf(-1L, 1L))
            assertEquals(Result.FAILED, store(bytes, size = bytes.size + delta, hook = unexpected).install(key))
        assertEquals(Result.FAILED, store(bytes, sha = "0".repeat(64), hook = unexpected).install(key))
        assertEquals(Result.FAILED, store(bytes.copyOf(bytes.size - 12)).install(key))
        assertTrue(installed().isEmpty())
    }

    @Test fun namesDuplicatesAndForbiddenPayloads() {
        for (bad in listOf("../fork", "licenses/../../fork", "/LICENSE", "C:/LICENSE", "licenses\\x",
            "licenses//x", "licenses/./x", "licenses/x.DEX", "licenses/x.so", "licenses/x.Jar",
            "licenses/x.ApK", "licenses/x.apk ", "LICENSES/mit.TXT", "nested/worker.js")) {
            assertEquals(bad, Result.FAILED, store(zip(files() + (bad to byteArrayOf(1)))).install(key))
        }
        val bytes = zip(files() + ("licenses/XYZ.txt" to byteArrayOf(2)))
        val name = "licenses/XYZ.txt".toByteArray()
        for (i in 0..bytes.size - name.size) if (name.indices.all { name[it] == bytes[i + it] })
            "licenses/MIT.txt".toByteArray().copyInto(bytes, i)
        assertEquals(Result.FAILED, store(bytes).install(key))
        assertFalse(dir.resolve("fork").exists())
        assertTrue(installed().isEmpty())
    }

    @Test fun wholeLanguagePackageIsAccepted() {
        val inner = zip(mapOf("os.py" to byteArrayOf(1)))
        val extra = mapOf("pyodide.mjs" to byteArrayOf(1), "lock.json" to byteArrayOf(1), "lib/a.data" to byteArrayOf(1),
            "lib/b.js" to byteArrayOf(1), "stdlib.zip" to inner)
        assertEquals(Result.INSTALLED, store(zip(files() + extra)).install(key))
        for (bad in listOf("a.py", "a.html", "noending", "a.exe", "lib/plugin.json", "lib/worker.js"))
            assertEquals(bad, Result.FAILED, upgradeWith(mapOf(bad to byteArrayOf(1))))
        for (bad in listOf("x.so", "lib/X.DEX", "a.jar"))
            assertEquals(bad, Result.FAILED, upgradeWith(mapOf("in.zip" to zip(mapOf(bad to byteArrayOf(1))))))
        assertEquals(Result.FAILED, upgradeWith(mapOf("in.zip" to byteArrayOf(1, 2, 3))))
        assertEquals(old, installed().single().version)
    }

    private fun upgradeWith(extra: Map<String, ByteArray>) = store(zip(files(next) + extra), next).install(key)

    private class Answer(url: URL, private val status: Int, private val to: String?, private val data: ByteArray) :
        HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderField(name: String?) = if (name == "Location") to else null
        override fun getContentLengthLong() = data.size.toLong()
        override fun getInputStream() = data.inputStream()
    }

    @Test fun downloadFollowsOnlySafeRedirects() {
        val data = byteArrayOf(5, 6)
        val release = Release(key, old, url, 2, hash(data))
        fun visited(vararg to: String): Pair<List<String>, Boolean> {
            val seen = ArrayList<String>()
            var received = false
            try {
                HttpsDownload { u ->
                    seen.add(u.toString())
                    val next = to.getOrNull(seen.size - 1)
                    Answer(u, if (next == null) 200 else 302, next, data)
                }.fetch(release) { received = it.readBytes().contentEquals(data) }
            } catch (_: Exception) {
                assertFalse(received)
            }
            return seen to received
        }
        assertEquals(listOf(url, "https://cdn.invalid/a?x=%2F1", "https://cdn.invalid/b") to true,
            visited("https://cdn.invalid/a?x=%2F1", "/b"))
        assertEquals(6 to true, visited(*Array(5) { "/n$it" }).let { it.first.size to it.second })
        assertEquals(6 to false, visited(*Array(6) { "/n$it" }).let { it.first.size to it.second })
        for (bad in listOf("http://cdn.invalid/a", "file:///etc/hosts", "https://a@cdn.invalid/", "//", ""))
            assertEquals(bad, if (bad.isEmpty()) 6 else 1, visited(*Array(6) { bad }).first.size)
    }

    @Test fun invalidManifestAndMissingParts() {
        for (k in files().keys - "bin/main.wasm") assertEquals(k, Result.FAILED, store(zip(files() - k)).install(key))
        for ((keyName, value) in mapOf("id" to "other", "entry" to "../worker.js", "version" to next,
            "license" to "", "languages" to "python", "source" to "http://x", "minCurlypadVersion" to "bad")) {
            assertEquals(keyName, Result.FAILED, store(zip(files(change = mapOf(keyName to value)))).install(key))
        }
        assertEquals(Result.INCOMPATIBLE, store(zip(files(change = mapOf("minCurlypadVersion" to "1.0.10")))).install(key))
        for (m in listOf("{}", "{", "a".repeat(65537)))
            assertEquals(Result.FAILED, store(zip(files() + ("plugin.json" to m.toByteArray()))).install(key))
        assertEquals(Result.FAILED, store(zip(files() + ("bin/main.wasm" to ByteArray(9)))).install(key))
    }

    @Test fun countTotalIndividualAndLyingSize() {
        val data = files() + ("licenses/huge" to ByteArray(100000))
        for (limits in listOf(Limits(entries = 4), Limits(total = 100010), Limits(single = 99999)))
            assertEquals(Result.FAILED, store(zip(data), limits = limits).install(key))
        val forged = zip(data)
        val signature = byteArrayOf(80, 75, 1, 2)
        val last = (0..forged.size - 46).last { i -> signature.indices.all { forged[i + it] == signature[it] } }
        byteArrayOf(1, 0, 0, 0).copyInto(forged, last + 24)
        assertEquals(Result.FAILED, store(forged, limits = Limits(total = 10000)).install(key))
        assertTrue(installed().isEmpty())
    }

    @Test fun cancellationDuringDownloadExtractionAndActivation() {
        installOld()
        var stop = false
        assertEquals(Result.CANCELLED, upgrade().install(key, { stop }) { done, _ -> stop = done > 0 })
        for (step in listOf(Step.DOWNLOADED, Step.WRITE, Step.RENAMED)) {
            stop = false
            val p = upgrade { if (it == step) stop = true }
            assertEquals(Result.CANCELLED, p.install(key, { stop }))
            assertEquals(old, installed().single().version)
        }
    }

    @Test fun storageFullAtWriteOrActivationPreservesOld() {
        installOld()
        for (at in listOf(Step.WRITE, Step.STAGED, Step.RENAMED)) {
            val p = upgrade { if (it == at) throw IOException("No space left") }
            assertEquals(Result.FAILED, p.install(key))
            assertEquals(old, installed().single().version)
        }
    }

    private class PowerLoss : Error()

    @Test fun interruptionsBeforeAndAfterSwitch() {
        installOld()
        for (at in listOf(Step.DOWNLOADED, Step.WRITE, Step.STAGED, Step.RENAMED, Step.ACTIVATED)) {
            val p = upgrade { if (it == at) throw PowerLoss() }
            assertThrows(PowerLoss::class.java) { p.install(key) }
            val expected = if (at == Step.ACTIVATED) next else old
            assertEquals(expected, installed().single().version)
            val actual = root.listFiles()!!.single { it.isDirectory }
            assertEquals("// $expected", actual.resolve("worker.js").readText())
            assertEquals(2, root.listFiles()!!.size)
        }
        val removing = upgrade { if (it == Step.REMOVED) throw PowerLoss() }
        assertThrows(PowerLoss::class.java) { removing.remove(key) }
        assertTrue(installed().isEmpty())
        assertTrue(root.listFiles()!!.isEmpty())
    }

    @Test fun startupCleansOrphansWithoutTouchingActiveVersion() {
        installOld()
        root.resolve(".stage-x").mkdir()
        root.resolve(".stage-x/broken").writeText("x")
        root.resolve(".zip-x").writeText("x")
        root.resolve("pretty.active.new").writeText("bad")
        assertEquals(old, installed().single().version)
        assertEquals(2, root.listFiles()!!.size)
    }
}
