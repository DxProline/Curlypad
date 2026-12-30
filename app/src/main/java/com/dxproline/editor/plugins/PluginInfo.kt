package com.dxproline.editor.plugins

import com.dxproline.editor.wakatime.SmallJson
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException

private val idPattern = Regex("[a-z][a-z0-9_-]{0,62}")
private val versionPattern = Regex("""(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}""")

internal fun versionCompare(a: String, b: String): Int {
    require(versionPattern.matches(a) && versionPattern.matches(b))
    val left = a.split('.')
    val right = b.split('.')
    for (i in 0..2) {
        val difference = left[i].toInt().compareTo(right[i].toInt())
        if (difference != 0) return difference
    }
    return 0
}

private fun https(value: String): URI = URI(value).also {
    require(it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null && it.fragment == null)
}

/** Constructed only from pinned application data, never from a downloaded manifest. */
class Release(val id: String, val version: String, val url: String, val size: Long, val sha256: String) {
    init {
        require(idPattern.matches(id) && versionPattern.matches(version))
        https(url)
        require(size in 1..64L * 1024 * 1024 && sha256.matches(Regex("[0-9a-fA-F]{64}")))
    }
}

/** A plugin as the list shows it before it is installed. [unpacked] is its size in the phone. */
class Offer(val name: String, val about: String, val languages: List<String>, val license: String, val unpacked: Long, val release: Release)

/**
 * The plugins that this version of the app knows. The sizes and the hashes come from plugins/build.py, a package that
 * differs in a single byte is not installed.
 */
object PluginCatalog {
    /** The folder with the packages, with a slash at its end. Empty as long as they have no public place. */
    const val ADDRESS = ""
    val published = ADDRESS.isNotEmpty()

    private fun offer(id: String, version: String, name: String, about: String, languages: List<String>, license: String, size: Long, unpacked: Long, hash: String) =
        Offer(name, "$about on your phone without internet.", languages, license, unpacked, Release(id, version, ADDRESS.ifEmpty { "https://curlypad.invalid/" } + "$id-$version.zip", size, hash))

    val offers = listOf(
        offer("python", "1.0.0", "Python 3.14", "Runs Python scripts", listOf("python"), "MPL-2.0", 6_361_452, 13_644_474,
            "b40b72ac59594043aa2b88ecc277885b63015913accaabe920e392456278a345"),
        offer("php", "1.0.0", "Runner for PHP 8.4", "Runs PHP code", listOf("php"), "GPL-2.0-or-later", 7_748_972, 20_400_745,
            "5b416d335e54cc82ffba900157f34177ab4ba67895bc5bec3f3b8f5c70417e64"),
        offer("sql", "1.0.0", "SQL (SQLite 3.55)", "Runs SQLite queries", listOf("sql"), "Apache-2.0", 493_608, 1_155_007,
            "7c42ea66358e7879af2b55a4c7e7f3239903709b6565a62c5cbe49c22d159fab"),
        offer("js", "1.0.0", "JavaScript and TypeScript", "Runs JavaScript and TypeScript", listOf("javascript.js", "javascript", "typescript"), "MIT", 307_926, 794_883,
            "6c89a204decdb88da3bd1e492eabc9fdcb6a39db2be213c45df70579d065a431"),
        offer("lua", "1.0.0", "Lua 5.4", "Runs Lua scripts", listOf("lua"), "MIT", 154_344, 398_414,
            "cf30b070d1329893b0ad1698ea668ed82ff19aa27be8b74880a8d368a06a5329"),
        offer("ruby", "1.0.0", "Ruby 3.4", "Runs Ruby scripts", listOf("ruby"), "MIT", 9_034_866, 31_131_593,
            "93e802584ab18af296e71fff8ea1470affd2d70bdd6d193f72d93b4e35f812d2"),
    )
    val releases get() = offers.map { it.release }
}

class PluginInfo private constructor(
    val id: String, val name: String, val version: String, val minCurlypadVersion: String,
    val languages: List<String>, val entry: String, val license: String, val source: String
) {
    internal companion object {
        fun read(dir: File): PluginInfo {
            val file = File(dir, "plugin.json")
            require(file.length() in 1..65536L)
            val root = SmallJson.read(file.readBytes().decodeToString(throwOnInvalidSequence = true)) as? Map<*, *>
                ?: error("Missing manifest")
            fun string(value: Any?): String {
                require(value is String && value.isNotBlank() && value.length <= 512 && value.none(Char::isISOControl))
                return value
            }
            val languages = (root["languages"] as? List<*>)?.map(::string) ?: error("Missing languages")
            require(languages.size in 1..128 && languages.distinct().size == languages.size)
            val info = PluginInfo(string(root["id"]), string(root["name"]), string(root["version"]),
                string(root["minCurlypadVersion"]), languages, string(root["entry"]), string(root["license"]), string(root["source"]))
            require(idPattern.matches(info.id) && info.entry == "worker.js")
            require(versionPattern.matches(info.version) && versionPattern.matches(info.minCurlypadVersion))
            https(info.source)
            return info
        }
    }
}

internal fun interface Download {
    fun fetch(release: Release, consume: (InputStream) -> Unit)
}

/** Hosts of release files answer with a redirect. Every step must be https; size and hash are checked at the end. */
internal class HttpsDownload(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) : Download {
    override fun fetch(release: Release, consume: (InputStream) -> Unit) {
        var address = https(release.url)
        repeat(6) {
            val connection = open(address.toURL())
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 10000
                connection.readTimeout = 15000
                connection.useCaches = false
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", "Curlypad")
                val status = connection.responseCode
                if (status == 200) {
                    val length = connection.contentLengthLong
                    require(length < 0 || length == release.size)
                    connection.inputStream.use(consume)
                    return
                }
                require(status in intArrayOf(301, 302, 303, 307, 308))
                address = https(address.resolve(requireNotNull(connection.getHeaderField("Location"))).toString())
            } finally {
                connection.disconnect()
            }
        }
        error("Too many redirects")
    }
}

internal fun checkActive(cancel: () -> Boolean) {
    if (cancel() || Thread.currentThread().isInterrupted) throw CancellationException()
}

internal fun downloadZip(
    source: Download, release: Release, file: File, cancel: () -> Boolean, progress: (Long, Long) -> Unit
) {
    checkActive(cancel)
    val digest = MessageDigest.getInstance("SHA-256")
    var downloaded = 0L
    source.fetch(release) { input ->
        file.outputStream().use { output ->
            val bytes = ByteArray(32768)
            progress(0, release.size)
            while (true) {
                checkActive(cancel)
                val n = input.read(bytes)
                if (n < 0) break
                downloaded += n
                require(downloaded <= release.size)
                digest.update(bytes, 0, n)
                output.write(bytes, 0, n)
                progress(downloaded, release.size)
            }
        }
    }
    checkActive(cancel)
    require(downloaded == release.size)
    val hash = digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    require(hash.equals(release.sha256, ignoreCase = true))
}
