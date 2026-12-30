package com.dxproline.editor.plugins

import com.dxproline.editor.data.storage.syncFolder
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

internal class Limits(
    val entries: Int = 256,
    val total: Long = 128L * 1024 * 1024,
    val single: Long = 64L * 1024 * 1024
)

/** A plugin runs in the browser part of the system, so nothing else than its files belongs in. */
private val native = setOf("so", "dex", "jar", "apk", "aar", "odex", "oat")
private val plain = setOf("wasm", "js", "mjs", "json", "data", "zip")

private fun safePath(name: String): String {
    val path = name.removeSuffix("/")
    require(path.length in 1..220 && '\\' !in path && ':' !in path)
    val parts = path.split('/')
    require(parts.size <= 12)
    for (part in parts) {
        require(part.isNotBlank() && !part.endsWith('.') && part == part.trim())
        require(part.none { it.isISOControl() || it in "<>\"|?*" })
        require(part.substringAfterLast('.', "").lowercase() !in native)
    }
    return path
}

private fun licensePath(path: String): Boolean {
    val leaf = path.substringAfterLast('/').lowercase()
    return leaf.startsWith("license") || leaf.startsWith("licence") || leaf.startsWith("copying") ||
        path.startsWith("licenses/", true)
}

/** A sequential inflate also checks local headers and CRC, independently of the central directory. */
internal fun unpack(
    archive: File, stage: File, limits: Limits, cancel: () -> Boolean, point: (Step) -> Unit
): PluginInfo {
    val central = ZipFile(archive).use { zip ->
        require(zip.size() in 1..limits.entries)
        val seen = HashSet<String>()
        var declared = 0L
        zip.entries().asSequence().associateBy { e ->
            val path = safePath(e.name)
            require(seen.add(path.lowercase()))
            require(e.size in 0..limits.single && e.compressedSize in 0..archive.length())
            declared += e.size
            require(declared <= limits.total)
            e.name
        }
    }
    val seen = HashSet<String>()
    var total = 0L
    var wasm = false
    var license = false
    val buffer = ByteArray(32768)
    ZipInputStream(archive.inputStream().buffered()).use { zip ->
        while (true) {
            checkActive(cancel)
            val item = zip.nextEntry ?: break
            val expected = central.getValue(item.name)
            require(seen.add(item.name) && expected.method == item.method)
            val path = safePath(item.name)
            val dst = File(stage, path)
            require(dst.canonicalFile.toPath().startsWith(stage.canonicalFile.toPath()))
            var count = 0L
            if (item.isDirectory) {
                require(expected.size == 0L && zip.read() == -1)
                require(dst.mkdirs() || dst.isDirectory)
            } else {
                val module = path.endsWith(".wasm")
                val legal = licensePath(path)
                val leaf = path.substringAfterLast('/')
                require(legal || leaf.substringAfterLast('.', "") in plain)
                require(leaf != "plugin.json" && leaf != "worker.js" || leaf == path)
                if (path == "plugin.json") require(expected.size <= 65536)
                val parent = dst.parentFile ?: error("No parent")
                require(parent.mkdirs() || parent.isDirectory)
                require(dst.createNewFile())
                dst.outputStream().use { out ->
                    while (true) {
                        checkActive(cancel)
                        val n = zip.read(buffer)
                        if (n < 0) break
                        count += n
                        total += n
                        require(count <= expected.size && count <= limits.single && total <= limits.total)
                        point(Step.WRITE)
                        out.write(buffer, 0, n)
                    }
                    out.fd.sync()
                }
                require(count > 0)
                if (module) {
                    dst.inputStream().use { input ->
                        for (b in intArrayOf(0, 97, 115, 109, 1, 0, 0, 0)) require(input.read() == b)
                    }
                    wasm = true
                }
                if (path.endsWith(".zip")) ZipFile(dst).use { inner ->
                    // It is only stored, never unpacked.
                    require(inner.entries().asSequence().none {
                        it.name.substringAfterLast('/').substringAfterLast('.', "").lowercase() in native
                    })
                }
                if (legal && !module) license = true
            }
            require(count == expected.size && item.size == count && item.crc == expected.crc &&
                item.compressedSize == expected.compressedSize)
        }
    }
    require(seen == central.keys && "plugin.json" in seen && "worker.js" in seen && wasm && license)
    for (dir in stage.walkBottomUp().filter { it.isDirectory }) syncFolder(dir)
    return PluginInfo.read(stage)
}
