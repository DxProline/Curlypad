package com.dxproline.editor.wakatime

import com.dxproline.editor.data.storage.replaceFile
import java.io.File
import java.nio.file.Files

/** Only display metadata, never a document, URI, absolute path or access token.
 * documentId is an in-memory identity. Both cursor coordinates start at one. */
class Activity(
    internal val documentId: Long,
    internal val fileName: String,
    internal val project: String,
    internal val language: String,
    internal val lines: Int,
    internal val line: Int,
    internal val column: Int,
    internal val relativePath: String? = null
)

private fun safe(value: String, limit: Int) = value.length <= limit &&
    value.none { it.isISOControl() || it in ":\\/" } && value != ".." && value != "." &&
    // Half of an emoji cannot be written down, and one such record would stop all the others.
    value.encodeToByteArray().decodeToString() == value

private fun validEntity(name: String) = name.length in 1..512 &&
    name.split('/').all { it.isNotBlank() && safe(it, 255) }

private fun anonymous(entity: String): String {
    val ext = entity.substringAfterLast('/').substringAfterLast('.', "")
    return if (ext.isNotBlank() && entity.substringAfterLast('/').lastIndexOf('.') > 0) "hidden.$ext" else "hidden"
}

internal class Heartbeat private constructor(
    private val entity: String, private val time: Double, private val project: String,
    private val language: String, private val lines: Int, private val line: Int,
    private val column: Int, private val write: Boolean
) {
    init {
        require(validEntity(entity) && safe(project, 128) && safe(language, 128))
        require(time.isFinite() && time >= 0 && line in 1..lines && column >= 1)
    }

    fun hidden() = Heartbeat(anonymous(entity), time, project, language, lines, line, column, write)
    fun json() = SmallJson.write(mapOf(
        "entity" to entity, "type" to "file", "time" to time, "project" to project,
        "language" to language, "lines" to lines, "lineno" to line, "cursorpos" to column, "is_write" to write
    ))

    companion object {
        fun create(a: Activity, millis: Long, saved: Boolean, hide: Boolean): Heartbeat {
            require(safe(a.fileName, 255))
            // Without a usable path the name alone is enough to count the time.
            val path = a.relativePath?.takeIf { validEntity(it) && it.substringAfterLast('/') == a.fileName } ?: a.fileName
            require(validEntity(path))
            return Heartbeat(if (hide) anonymous(path) else path, millis / 1000.0, a.project,
                a.language, a.lines, a.line, a.column, saved)
        }

        fun parse(json: String): Heartbeat {
            val m = SmallJson.read(json) as Map<*, *>
            require(m.size == 9 && m["type"] == "file")
            fun integer(key: String) = Math.toIntExact(m[key] as Long)
            return Heartbeat(m["entity"] as String, (m["time"] as Number).toDouble(),
                m["project"] as String, m["language"] as String, integer("lines"),
                integer("lineno"), integer("cursorpos"), m["is_write"] as Boolean)
        }
    }
}

internal class Gate {
    private var lastId: Long? = null
    private var lastTime = 0L

    fun record(a: Activity, millis: Long, saved: Boolean, hide: Boolean): Heartbeat? {
        if (!saved && lastId == a.documentId && millis >= lastTime && millis - lastTime < 120000) return null
        val beat = try { Heartbeat.create(a, millis, saved, hide) } catch (_: IllegalArgumentException) { return null }
        lastTime = millis
        lastId = a.documentId
        return beat
    }
}

/** Serialized on the writer thread. Never send bytes read from disk without validating them. */
internal class HeartbeatQueue(filesDir: File) {
    private val file = File(filesDir, "wakatime.queue")
    private val temp = File(filesDir, "wakatime.queue.new")

    fun load(): List<Heartbeat> {
        Files.deleteIfExists(temp.toPath())
        if (!file.exists()) return emptyList()
        if (file.length() > 4096000) return emptyList()
        val result = ArrayDeque<Heartbeat>()
        file.bufferedReader().useLines { lines ->
            for (s in lines) {
                if (s.length !in 2..4096) continue
                val beat = try { Heartbeat.parse(s) } catch (_: Exception) { continue }
                if (result.size == 1000) result.removeFirst()
                result.addLast(beat)
            }
        }
        return result.toList()
    }

    fun save(items: List<Heartbeat>) {
        if (items.isEmpty()) return clear()
        val data = items.takeLast(1000).joinToString("\n") { it.json() }
        replaceFile(file, data.toByteArray())
    }

    fun clear() {
        Files.deleteIfExists(file.toPath())
        Files.deleteIfExists(temp.toPath())
    }
}
