package com.dxproline.editor.wakatime

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Base64

internal class Reply(val status: Int, val body: String = "")

internal fun interface HeartbeatHttp {
    fun post(url: URL, authorization: String, body: ByteArray, active: () -> Boolean): Reply
}

internal class UrlHeartbeatHttp(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) : HeartbeatHttp {
    override fun post(url: URL, authorization: String, body: ByteArray, active: () -> Boolean): Reply {
        require(url.protocol == "https")
        val c = open(url)
        try {
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.connectTimeout = 8000
            c.readTimeout = 10000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setFixedLengthStreamingMode(body.size)
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Authorization", authorization)
            // The system's own value would tell the phone model and the Android build. WakaTime finds the name of the
            // editor and the system only in the form that its own client has, so the unknown parts have to be there.
            c.setRequestProperty("User-Agent", "wakatime/unset (android-unknown-unknown) kotlin Curlypad/unknown curlypad-wakatime/1.0.0")
            if (!active()) return Reply(0)
            c.outputStream.use {
                if (!active()) return Reply(0)
                it.write(body)
            }
            val status = c.responseCode
            if (status !in TAKEN) return Reply(status)
            val result = StringBuilder()
            c.inputStream.bufferedReader().use {
                val buffer = CharArray(4096)
                while (active()) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    if (result.length + n > 131072) return Reply(0)
                    result.append(buffer, 0, n)
                }
            }
            return Reply(status, result.toString())
        } finally {
            c.disconnect()
        }
    }
}

/** [refused] are records which the service will never take, so sending them again makes no sense.
 * [divide] says that one of several records spoils the whole request. */
internal class Delivery(
    val accepted: Set<Int> = emptySet(), val needsKey: Boolean = false, val refused: Set<Int> = emptySet(), val divide: Boolean = false
)

/** Both mean that the answer has a result for every record. */
private val TAKEN = 201..202
internal const val BATCH = 25

private val worthRetrying = setOf(401L, 403L, 408L, 425L, 429L)

internal class Sender(base: String, private val network: HeartbeatHttp) {
    private val url = try {
        val uri = URI(base.trimEnd('/'))
        require(uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.userInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null)
        URI("$uri/users/current/heartbeats.bulk").toURL()
    } catch (_: Exception) {
        throw IllegalArgumentException("Invalid HTTPS endpoint")
    }

    fun send(items: List<Heartbeat>, key: String, limit: Int = BATCH, active: () -> Boolean): Delivery {
        if (key.isBlank()) return Delivery(needsKey = true)
        val batch = items.take(limit)
        if (batch.isEmpty() || !active()) return Delivery()
        return try {
            val auth = "Basic " + Base64.getEncoder().encodeToString(key.toByteArray())
            val body = batch.joinToString(",", "[", "]") { it.json() }.toByteArray()
            val reply = network.post(url, auth, body, active)
            if (reply.status == 400) return if (batch.size == 1) Delivery(refused = setOf(0)) else Delivery(divide = true)
            if (reply.status !in TAKEN) return Delivery(needsKey = reply.status == 401)
            val root = SmallJson.read(reply.body) as? Map<*, *> ?: return Delivery()
            val rows = root["responses"] as? List<*> ?: return Delivery()
            if (rows.size != batch.size) return Delivery()
            val codes = rows.map { (it as? List<*>)?.takeIf { pair -> pair.size == 2 }?.get(1) as? Long }
            Delivery(codes.indices.filterTo(HashSet()) { codes[it] in 200L..299L }, 401L in codes,
                codes.indices.filterTo(HashSet()) { codes[it] in 400L..499L && codes[it] !in worthRetrying })
        } catch (_: Exception) {
            // Neither upstream messages nor request headers may reach the caller.
            Delivery()
        }
    }
}
