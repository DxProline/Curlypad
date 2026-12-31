package com.dxproline.editor.plugins

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Runs one program at a time in the browser part of Android, without a window and without the internet. The page and the
 * files of the plugin come from here under an address that does not exist, everything else is refused. Every run gets a new
 * page, so nothing of the last one stays and Stop gives all the memory back. All of it is used from the main thread, only
 * the files are asked for from other ones.
 */
class Runner(private val context: Context) {
    enum class State { IDLE, STARTING, RUNNING, DONE, FAILED, STOPPED }

    /** What a program needs to run. [folder] is that of the installed plugin, null when it is not there anymore. */
    class Job(val plugin: String, folder: File?, val name: String, code: String, val language: String, input: String = "", val firstLine: Int = 0, val document: String = "") {
        var folder: File? = folder
            internal set

        // Shell, Scheme, MIPS and others do not take the CR of Windows line ends.
        val code = lineFeeds(code)
        val input = lineFeeds(input)

        private fun lineFeeds(text: String) = if ('\r' in text) text.replace("\r\n", "\n").replace('\r', '\n') else text
    }

    var state by mutableStateOf(State.IDLE)
        private set
    var job: Job? = null
        private set
    val output = Output()
    /** How long the program itself ran, in milliseconds. */
    var time by mutableIntStateOf(0)
        private set
    val active get() = state == State.STARTING || state == State.RUNNING

    private var view: WebView? = null
    private var port: WebMessagePort? = null

    fun start(job: Job) {
        prepare(job)
        start(job, job.folder)
    }

    /** From here on the program counts as started, so Stop works while the files of its plugin are still looked up. */
    internal fun prepare(job: Job) {
        close()
        output.clear()
        time = 0
        this.job = job
        state = State.STARTING
    }

    /** Does nothing when the [job] was stopped or replaced by another one in the meantime. */
    @SuppressLint("SetJavaScriptEnabled") // The only thing it is for. The page is ours and the code has no way out of it.
    internal fun start(job: Job, folder: File?) {
        if (this.job !== job || state != State.STARTING) return
        job.folder = folder
        val problem = if (job.folder == null) "The plugin is damaged. Remove it and install it again." else missing(job.plugin)
        if (problem != null) return fail(problem)
        val view = try { WebView(context) } catch (_: Exception) { return fail(NO_WEBVIEW) }
        this.view = view
        view.settings.apply {
            javaScriptEnabled = true
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = answer(job, request)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun onPageFinished(view: WebView, url: String) { if (view === this@Runner.view && port == null) connect(view, job) }
            // Otherwise Android would end the whole app with it.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (view === this@Runner.view) fail(if (detail.didCrash()) "The plugin crashed." else "The phone did not have enough memory for the program.") else view.destroy()
                return true
            }
        }
        view.loadUrl("$HOST/run.html")
    }

    private fun connect(view: WebView, job: Job) {
        val (ours, theirs) = view.createWebMessageChannel()
        port = ours
        ours.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) { if (port === this@Runner.port) take(message.data.orEmpty()) }
        })
        view.postWebMessage(WebMessage("start", arrayOf(theirs)), HOST.toUri())
        ours.postMessage(WebMessage(JSONObject().put("plugin", job.plugin).put("code", job.code).put("language", job.language).put("input", job.input).toString()))
    }

    /** A program can send anything to the page, so nothing here is taken for granted. */
    private fun take(text: String) {
        val message = try { JSONObject(text) } catch (_: JSONException) { return }
        message.optJSONArray("parts")?.let { parts ->
            for (i in 0 until parts.length()) (parts.opt(i) as? JSONArray)?.let { output.add(it.optString(1), it.optInt(0) == 1) }
        }
        if (message.has("cut")) output.cut = true
        if (message.has("ready") && state == State.STARTING) state = State.RUNNING
        if (message.has("done")) {
            time = message.optInt("ms")
            close()
            state = if (message.optBoolean("failed")) State.FAILED else State.DONE
        }
    }

    fun stop() {
        if (!active) return
        close()
        state = State.STOPPED
    }

    private fun fail(reason: String) {
        close()
        output.add(reason + "\n", true)
        state = State.FAILED
    }

    private fun close() {
        port?.close()
        port = null
        view?.destroy()
        view = null
    }

    /** Null when the browser part of the phone can run the plugin. */
    private fun missing(plugin: String): String? {
        val version = WebView.getCurrentWebViewPackage()?.versionName ?: return NO_WEBVIEW
        val needed = if (plugin == "python") 119 else 95
        return if ((version.substringBefore('.').toIntOrNull() ?: needed) < needed) "Update Android System WebView to use this plugin." else null
    }

    private fun answer(job: Job, request: WebResourceRequest): WebResourceResponse {
        val headers = mapOf("Content-Security-Policy" to POLICY, "Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff")
        val address = request.url
        val path = address.path.orEmpty()
        try {
            if ("${address.scheme}://${address.authority}" == HOST && request.method == "GET") {
                val content = if (path in PAGES) context.assets.open("plugin$path") else if (path.startsWith("/${job.plugin}/")) {
                    val root = job.folder?.canonicalFile
                    if (root == null) null else File(root, path.removePrefix("/${job.plugin}/")).canonicalFile.takeIf { it.path.startsWith(root.path + File.separator) && it.isFile }?.inputStream()
                } else null
                if (content != null) return WebResourceResponse(typeOf(path), null, 200, "OK", headers, content)
            }
        } catch (_: IOException) {
            // The answer below.
        }
        return WebResourceResponse("text/plain", null, 403, "Forbidden", headers, ByteArrayInputStream(ByteArray(0)))
    }

    internal companion object {
        /** No server can have a name with this ending. */
        const val HOST = "https://curlypad.invalid"
        private val PAGES = setOf("/run.html", "/run.js")
        const val POLICY = "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; connect-src 'self'; worker-src 'self'"
        private const val NO_WEBVIEW = "This phone has no Android System WebView, which runs the plugins."
        fun typeOf(path: String) = when (path.substringAfterLast('.')) {
            "html" -> "text/html"
            "js", "mjs" -> "text/javascript"
            "wasm" -> "application/wasm"
            "json" -> "application/json"
            else -> "application/octet-stream"
        }
    }
}
