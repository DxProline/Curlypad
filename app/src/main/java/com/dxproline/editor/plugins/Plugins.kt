package com.dxproline.editor.plugins

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The plugins for the windows of the app. What takes long runs beside the main thread. */
class Plugins internal constructor(private val scope: CoroutineScope, val runner: Runner, private val make: () -> PluginStore) {
    constructor(context: Context, scope: CoroutineScope) : this(scope, Runner(context),
        { PluginStore(context.filesDir, threeNumbers(context.packageManager.getPackageInfo(context.packageName, 0).versionName)) })

    private val store by lazy(make)
    private val mutex = Mutex()
    /** Null until they are read for the first time. */
    var installed by mutableStateOf<List<PluginInfo>?>(null)
        private set
    /** The plugin that is being installed. */
    var busy by mutableStateOf<String?>(null)
        private set
    /** From 0 to 1. */
    var progress by mutableFloatStateOf(0f)
        private set
    /** What to tell the user about the last installation. */
    var note by mutableStateOf<String?>(null)
    /** The lines for input() of Python. Not a part of the saved state of the window, Android refuses a large one and ends the app. */
    var input by mutableStateOf("")
    @Volatile private var cancelled = false
    /** Only the last program that was asked for may start, the folders are looked up beside the main thread. */
    private var asked = 0

    init { scope.launch { refresh() } }

    private suspend fun refresh() { installed = withContext(Dispatchers.IO) { store.installed() } }

    /** Whether there is a plugin for the [language], installed or not. */
    fun runs(language: String) = installedFor(language) != null || PluginCatalog.offers.any { it.public && language in it.languages }
    fun installedFor(language: String): PluginInfo? = installed?.firstOrNull { language in it.languages }
    fun updateOf(id: String): Boolean {
        val now = installed?.firstOrNull { it.id == id } ?: return false
        return PluginCatalog.offers.any { it.release.id == id && versionCompare(it.release.version, now.version) > 0 }
    }

    fun install(id: String) = work(id) { store.install(id, { cancelled }, progress = ::moved) }

    /** From a package that the user already has. Only the exact files that the app knows are taken. */
    fun installFrom(open: () -> InputStream?) = work("") {
        val release = try {
            val digest = MessageDigest.getInstance("SHA-256")
            open()?.use { input ->
                val bytes = ByteArray(65536)
                var length = 0L
                while (true) {
                    val n = input.read(bytes)
                    if (n < 0) break
                    if (cancelled) throw CancellationException()
                    length += n
                    // More than any package has.
                    if (length > 64L * 1024 * 1024) break
                    digest.update(bytes, 0, n)
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            PluginCatalog.releases.firstOrNull { it.sha256.equals(hash, ignoreCase = true) }
        } catch (_: CancellationException) {
            return@work PluginStore.Result.CANCELLED
        } catch (_: Exception) {
            // The app that gives the file can answer with any error.
            return@work PluginStore.Result.FAILED
        } ?: return@work PluginStore.Result.NOT_LISTED
        store.install(release.id, { cancelled }, { _, consume -> (open() ?: throw IOException()).use(consume) }, ::moved)
    }

    private fun moved(now: Long, all: Long) { progress = now.toFloat() / all }

    private fun work(id: String, act: () -> PluginStore.Result) {
        if (busy != null) return
        busy = id
        cancelled = false
        progress = 0f
        note = null
        scope.launch {
            try {
                val result = mutex.withLock { withContext(Dispatchers.IO) { act() } }
                refresh()
                note = when (result) {
                    PluginStore.Result.INSTALLED -> "Plugin installed."
                    PluginStore.Result.CANCELLED -> null
                    PluginStore.Result.FAILED -> if (id.isEmpty()) "The plugin could not be installed. Check the file and the free space." else "The plugin could not be installed. Check the internet connection and the free space."
                    PluginStore.Result.NOT_LISTED -> "This file is not a plugin for this version of the app."
                    PluginStore.Result.INCOMPATIBLE -> "Update the app to use this plugin."
                    PluginStore.Result.NOT_NEWER -> "This plugin is already installed."
                }
            } finally {
                busy = null
            }
        }
    }

    fun cancel() { cancelled = true }

    fun remove(id: String) {
        if (runner.job?.plugin == id) runner.stop()
        note = null
        scope.launch {
            val gone = mutex.withLock { withContext(Dispatchers.IO) { store.remove(id) } }
            refresh()
            if (!gone && installed?.any { it.id == id } == true) note = "The plugin could not be removed. Try it again."
        }
    }

    internal companion object {
        /** 2.0 is the same version as 2.0.0, and a name in another form must not stop the app. */
        fun threeNumbers(name: String?) = List(3) { i -> name.orEmpty().split('.').getOrNull(i)?.takeWhile { it in '0'..'9' }?.toIntOrNull()?.coerceIn(0, 999_999_999) ?: 0 }.joinToString(".")
    }

    fun run(plugin: PluginInfo, name: String, code: String, language: String, input: String, firstLine: Int, document: String) {
        note = null
        val run = ++asked
        scope.launch {
            val folder = withContext(Dispatchers.IO) { store.folder(plugin.id) }
            if (folder == null) refresh()
            if (run == asked) runner.start(Runner.Job(plugin.id, folder, name, code, language, input, firstLine, document))
        }
    }
}
