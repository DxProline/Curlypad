package com.dxproline.editor

import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.plugins.PluginCatalog
import com.dxproline.editor.plugins.Runner
import com.dxproline.editor.ui.editor.EditorViewModel
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** The programs of assets/languages.json in the plugins that came with 2.1, with the packages as in [PluginsUiTest]. */
class LanguagesUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun start() { clean(); scenario = ActivityScenario.launch(MainActivity::class.java) }
    @After fun stop() { model { plugins.runner.stop() }; scenario.close(); clean() }
    private fun clean() { for (name in listOf("session", "plugins")) File(app.filesDir, name).deleteRecursively() }
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        return result!!.getOrThrow()
    }
    private fun until(seconds: Int, met: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!met()) { if (System.currentTimeMillis() > end) return false; Thread.sleep(50) }
        return true
    }
    /** Megabytes of the processes that run the pages. */
    private fun memory() = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("ps -A -o RSS,NAME")).bufferedReader().use { it.readLines() }
        .filter { "sandboxed" in it }.sumOf { it.trim().substringBefore(' ').toLongOrNull() ?: 0 } / 1024

    private fun check(id: String) {
        val file = File("/data/local/tmp/plugins/$id-${PluginCatalog.releases.first { it.id == id }.version}.zip")
        assumeTrue("No packages in the phone", file.canRead())
        model { plugins.installFrom { file.inputStream() } }
        assertTrue(until(180) { model { plugins.busy == null } })
        assertEquals("Plugin installed.", model { plugins.note })
        val wrong = ArrayList<String>()
        val cases = JSONObject(instrumentation.context.assets.open("languages.json").bufferedReader().use { it.readText() }).getJSONArray(id)
        // A new file has Windows line ends, so every program must run with them too.
        for (end in listOf("\n", "\r\n")) for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val title = case.getString("title") + if (end == "\n") "" else " CR LF"
            val code = case.getString("code").replace("\n", end)
            val language = case.getString("language")
            assertTrue(language, model { language in PluginCatalog.offers.first { it.release.id == id }.languages && plugins.runs(language) })
            val began = System.currentTimeMillis()
            var most = 0L
            model { plugins.run(plugins.installedFor(language)!!, title, code, language, case.optString("input").replace("\n", end), 0, "") }
            assertTrue(until(20) { model { plugins.runner.job?.name == title } })
            fun state() = model { plugins.runner.state }
            val ready = if (until(90) { most = maxOf(most, memory()); state() != Runner.State.STARTING }) System.currentTimeMillis() - began else -1
            val endless = case.optBoolean("endless")
            val ended = until(if (endless) 4 else 90) { most = maxOf(most, memory()); !model { plugins.runner.active } }
            val took = System.currentTimeMillis() - began
            val text = model { plugins.runner.output.text }
            val state = state()
            val want = case.getJSONArray("want")
            val right = if (endless) !ended && state == Runner.State.RUNNING else ended && state == (if (case.optBoolean("fails")) Runner.State.FAILED else Runner.State.DONE) &&
                (0 until want.length()).all { at -> want.optJSONObject(at)?.let { Regex(it.getString("re")).containsMatchIn(text) } ?: (want.getString(at) in text) }
            Log.i("DxLanguages", "$id | $title | ${if (right) "ok" else "WRONG"} | ready $ready ms | all $took ms | $most MB | $state")
            if (!right) wrong += "$title: $state $text".take(700)
            model { plugins.runner.stop() }
        }
        assertTrue(wrong.joinToString("\n\n"), wrong.isEmpty())
    }

    @Test fun assembly() = check("asm")
    @Test fun c() = check("c")
    @Test fun coffeeScript() = check("coffee")
    @Test fun dotnet() = check("dotnet")
    @Test fun go() = check("go")
    @Test fun perl() = check("perl")
    @Test fun r() = check("r")
    @Test fun scheme() = check("scheme")
    @Test fun shell() = check("shell")
    @Test fun tcl() = check("tcl")
}
