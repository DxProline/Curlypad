package com.dxproline.editor.wakatime

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.data.storage.Secret
import com.dxproline.editor.data.storage.Settings
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.utils.documentPath
import java.io.File
import java.io.IOException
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
    /** Turning it off goes before a key that is still being saved. */
    private var turnedOff = 0
    private var lastDocument: Document? = null
    private var lastTime = 0L
    /** In 2.0 it was in the app from the start. Who has it turned on keeps it. */
    init { if (settings.wakaTime) settings.wakaAdded = true }
    val installed get() = settings.wakaAdded
    fun install() { settings.wakaAdded = true }
    /** The key goes too. */
    fun remove() {
        // Also when it is off, a key may still be being saved.
        disable()
        settings.wakaAdded = false
    }

    val on get() = settings.wakaTime
    val hide get() = settings.wakaHide
    val state get() = service?.state ?: WakaTime.State.OFF

    fun start() {
        scope.launch {
            order.withLock {
                if (settings.wakaTime) { if (service == null) open(withContext(Dispatchers.IO) { secret.read() }) }
                // The app may have been ended before everything was thrown away.
                else clear(files, secret)
            }
        }
    }

    private fun open(key: String) {
        if (!settings.wakaTime) return
        (service ?: make(files).also { service = it }).enable(key, settings.wakaHide)
        if (!watching) watch()
    }

    /** Turns it on. An empty [key] keeps the one that is saved. False when the key could not be saved. */
    suspend fun enable(key: String, hide: Boolean): Boolean {
        // Before the wait: turning it off also goes before a key whose turn has not come yet.
        val before = turnedOff
        return order.withLock { enable(key, hide, before) }
    }

    private suspend fun enable(key: String, hide: Boolean, before: Int): Boolean {
        val used = withContext(Dispatchers.IO) { if (key.isBlank()) secret.read() else key.trim().takeIf(secret::write) } ?: return false
        if (before != turnedOff) return true
        settings.wakaHide = hide
        settings.wakaTime = true
        open(used)
        return true
    }

    /** What was not sent yet is thrown away together with the key. */
    fun disable() {
        turnedOff++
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

    fun saved(document: Document, caret: Int = document.value.selection.end) = tell(document, true, caret)

    private fun tell(document: Document, saved: Boolean, caret: Int = 0) {
        val service = service?.takeIf { settings.wakaTime } ?: return
        val now = System.currentTimeMillis()
        if (!saved && document === lastDocument && now - lastTime in 0 until PAUSE) return
        lastDocument = document
        lastTime = now
        val value = if (saved) TextFieldValue(document.original, TextRange(caret.coerceIn(0, document.original.length))) else document.value
        val at = value.selection.end
        val name = clean(document.name)
        val (project, path) = placeOf(document.file?.uri, folders())
        val id = document.id.hashCode().toLong()
        val language = Languages[document.language].menu.filter { it !in ":\\/" }.ifBlank { "Text" }
        // Counting the lines of a long text takes a while, and this comes with every change of the tab.
        val consent = turnedOff
        scope.launch {
            val activity = withContext(Dispatchers.Default) {
                var lines = 1
                var line = 1
                for (i in value.text.indices) if (LineBreaks.endsAt(value.text, i)) {
                    lines++
                    if (i < at) line++
                }
                Activity(id, name, clean(project ?: "Unknown Project"), language, lines, line,
                    at - LineBreaks.start(value.text, at) + 1, path?.takeIf { it.substringAfterLast('/') == name })
            }
            // Back on the editor scope, serialized with disable and remove.
            if (consent == turnedOff) service.activity(activity, now, saved)
        }
    }

    internal companion object {
        /** The only switch of WakaTime. When it is false, the app shows nothing of it and sends nothing. */
        const val OFFERED = false

        /** For who had it in an earlier version: it is turned off, and the key and what was not sent yet are deleted. */
        fun discard(files: File, settings: Settings, secret: Secret, scope: CoroutineScope) {
            settings.wakaTime = false
            settings.wakaAdded = false
            settings.wakaHide = false
            scope.launch { clear(files, secret) }
        }

        private suspend fun clear(files: File, secret: Secret) = withContext(Dispatchers.IO) {
            try { HeartbeatQueue(files).clear() } catch (_: IOException) { }
            if (secret.kept) secret.forget()
        }

        /** WakaTime counts a pause up to here as work. */
        private const val PAUSE = 120_000L
        private val KEY = Regex("(waka_)?[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
        /** The form that WakaTime's own client asks for. Another text is a mistake that would show only much later. */
        fun looksLikeKey(text: String) = KEY.matches(text.trim())
        private fun clean(name: String) = name.filter { !it.isISOControl() && it !in ":\\/" }.trim().let { if (it.length > 120) it.take(if (it[119].isHighSurrogate()) 119 else 120) else it }.let { if (it.isEmpty() || it == "." || it == "..") "Untitled" else it }

        /** The opened folder that a file is in and its path there. Without one the folder right above it, if Android tells. */
        fun placeOf(uri: String?, folders: List<String>): Pair<String?, String?> {
            val (provider, path) = uri?.let(::documentPath) ?: return null to null
            for (folder in folders) {
                val (other, root) = documentPath(folder) ?: continue
                val start = if (root.endsWith(':')) root else "$root/"
                if (other == provider && path.startsWith(start)) return root.trimEnd(':').substringAfterLast('/').substringAfterLast(':') to path.removePrefix(start)
            }
            // The names of other providers are no folders.
            if (provider != "com.android.externalstorage.documents") return null to null
            val above = path.substringBeforeLast('/', "").substringAfterLast('/').substringAfterLast(':')
            return above.ifEmpty { null } to null
        }
    }
}
