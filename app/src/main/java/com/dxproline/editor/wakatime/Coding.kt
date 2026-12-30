package com.dxproline.editor.wakatime

import androidx.compose.runtime.snapshotFlow
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.storage.Secret
import com.dxproline.editor.data.storage.Settings
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.utils.documentPath
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Tells WakaTime about the work in the editor, once the user has turned it on. Until then nothing of it even starts. */
class Coding(private val files: File, private val settings: Settings, private val secret: Secret, private val scope: CoroutineScope,
             private val current: () -> Document, private val folders: () -> List<String>, private val make: (File) -> WakaTime = { WakaTime(it) }) {
    private var service: WakaTime? = null
    private var watching = false
    /** Turning it on and off reads, writes and deletes the key one after another. */
    private val order = Mutex()
    private var lastDocument: Document? = null
    private var lastTime = 0L
    val on get() = settings.wakaTime
    val hide get() = settings.wakaHide
    val state get() = service?.state ?: WakaTime.State.OFF

    fun start() { if (settings.wakaTime) scope.launch { order.withLock { if (service == null) open(withContext(Dispatchers.IO) { secret.read() }) } } }

    private fun open(key: String) {
        if (!settings.wakaTime) return
        (service ?: make(files).also { service = it }).enable(key, settings.wakaHide)
        if (!watching) watch()
    }

    /** Turns it on. An empty [key] keeps the one that is saved. False when the key could not be saved. */
    suspend fun enable(key: String, hide: Boolean): Boolean = order.withLock {
        val used = withContext(Dispatchers.IO) { if (key.isBlank()) secret.read() else key.trim().takeIf(secret::write) } ?: return@withLock false
        settings.wakaHide = hide
        settings.wakaTime = true
        open(used)
        true
    }

    /** What was not sent yet is thrown away together with the key. */
    fun disable() {
        settings.wakaTime = false
        // Something of an earlier run may wait even when nothing has been started now.
        (service ?: make(files).also { service = it }).disable()
        lastDocument = null
        scope.launch { order.withLock { if (!settings.wakaTime) withContext(Dispatchers.IO) { secret.forget() } } }
    }

    private fun watch() {
        watching = true
        scope.launch {
            // What is open at the start is no work yet.
            snapshotFlow { current().let { it to it.value.text } }.drop(1).collect { tell(it.first, false) }
        }
    }

    fun close() { service?.close() }

    fun saved(document: Document) = tell(document, true)

    private fun tell(document: Document, saved: Boolean) {
        val service = service?.takeIf { settings.wakaTime } ?: return
        val now = System.currentTimeMillis()
        if (!saved && document === lastDocument && now - lastTime in 0 until PAUSE) return
        lastDocument = document
        lastTime = now
        val value = document.value
        val at = value.selection.end
        val name = clean(document.name)
        val (project, path) = placeOf(document.file?.uri, folders())
        val id = document.id.hashCode().toLong()
        val language = Languages[document.language].menu.filter { it !in ":\\/" }.ifBlank { "Text" }
        // Counting the lines of a long text takes a while, and this comes with every change of the tab.
        scope.launch(Dispatchers.Default) {
            var lines = 1
            var line = 1
            for (i in value.text.indices) if (value.text[i] == '\n') {
                lines++
                if (i < at) line++
            }
            service.activity(Activity(id, name, clean(project ?: "Unknown Project"), language, lines, line, at - (value.text.lastIndexOf('\n', at - 1)),
                path?.takeIf { it.substringAfterLast('/') == name }), now, saved)
        }
    }

    internal companion object {
        /** WakaTime counts a pause up to here as work. */
        private const val PAUSE = 120_000L
        private fun clean(name: String) = name.filter { !it.isISOControl() && it !in ":\\/" }.trim().take(120).let { if (it.isEmpty() || it == "." || it == "..") "Untitled" else it }

        /** The opened folder that a file is in and its path there. Without one the folder right above it, if Android tells. */
        fun placeOf(uri: String?, folders: List<String>): Pair<String?, String?> {
            val (provider, path) = uri?.let(::documentPath) ?: return null to null
            for (folder in folders) {
                val (other, root) = documentPath(folder) ?: continue
                val start = if (root.endsWith(':')) root else "$root/"
                if (other == provider && path.startsWith(start)) return root.trimEnd(':').substringAfterLast('/').substringAfterLast(':') to path.removePrefix(start)
            }
            val above = path.substringBeforeLast('/', "").substringAfterLast('/').substringAfterLast(':')
            return above.ifEmpty { null } to null
        }
    }
}
