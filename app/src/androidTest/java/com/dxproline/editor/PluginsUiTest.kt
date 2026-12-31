package com.dxproline.editor

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.viewModelScope
import com.dxproline.editor.columns.Cursor
import com.dxproline.editor.columns.Multiple
import com.dxproline.editor.data.storage.Secret
import com.dxproline.editor.plugins.HttpsDownload
import com.dxproline.editor.plugins.PluginCatalog
import com.dxproline.editor.plugins.PluginStore
import com.dxproline.editor.plugins.Runner
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.wakatime.Coding
import com.dxproline.editor.wakatime.UrlHeartbeatHttp
import com.dxproline.editor.wakatime.WakaTime
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Plugins with their real packages: adb push <the output of plugins/build.py>/. /data/local/tmp/plugins, otherwise most of it is skipped. */
class PluginsUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun start() {
        bePatient(completeMenu = false)
        clean()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    @After fun stop() {
        model { plugins.runner.stop() }
        scenario.close()
        clean()
        forgetSettings()
    }
    private fun clean() {
        File(app.filesDir, "session").deleteRecursively()
        File(app.filesDir, "plugins").deleteRecursively()
    }
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        return result!!.getOrThrow()
    }
    private fun until(what: String, seconds: Int = 60, met: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!met()) { assertTrue("$what: " + model { plugins.runner.state.name + " " + plugins.runner.output.text.take(500) }, System.currentTimeMillis() < end); Thread.sleep(50) }
    }
    private fun menu(entry: String) {
        rule.onNodeWithText("Run").performScrollTo().performClick()
        rule.onNode(hasText(entry) and hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
    }
    /** Opens its window at once, there is no menu. */
    private fun plugins() {
        rule.onNodeWithText("Plugins").performScrollTo().performClick()
        rule.waitForIdle()
    }
    /** Scrolls the list of the Plugins window to it. */
    private fun listed(what: SemanticsMatcher) { rule.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog())).performScrollToNode(what) }
    private fun tool(name: String) {
        rule.onNodeWithContentDescription(name).performScrollTo().performClick()
        rule.waitForIdle()
    }
    private fun install(vararg ids: String) {
        for (id in ids) {
            val file = File("/data/local/tmp/plugins/$id-${PluginCatalog.releases.first { it.id == id }.version}.zip")
            assumeTrue("No packages in the phone", file.canRead())
            model { plugins.installFrom { file.inputStream() } }
            until("install $id") { model { plugins.busy == null } }
            assertEquals("Plugin installed.", model { plugins.note })
        }
    }
    private fun load(language: String, text: String, from: Int = 0, to: Int = from) = model {
        documents.current.chooseLanguage(language)
        documents.current.edit(TextFieldValue(text, TextRange(from, to)))
    }
    /** Whether Run and Stop are in the bar, in the Run menu and in the Output panel. A running program keeps its Stop. */
    private fun offered(run: Boolean, stop: Boolean = run) {
        rule.waitForIdle()
        fun there(what: SemanticsMatcher, wanted: Boolean) = rule.onAllNodes(what).assertCountEquals(if (wanted) 1 else 0)
        there(hasContentDescription("Run Code"), run)
        there(hasContentDescription("Stop Code"), stop)
        rule.onAllNodes(hasText("Run") and hasClickAction()).onFirst().performScrollTo().performClick()
        there(hasText("Run Code") and hasClickAction(), run)
        there(hasText("Stop Code") and hasClickAction(), stop)
        rule.onNode(hasText("Output") and hasClickAction()).assertExists()
        androidx.test.espresso.Espresso.pressBack()
        rule.waitForIdle()
    }
    @Test fun runAndStopFollowTheLanguageOfTheTab() {
        load("normal", "x")
        offered(false)
        for (language in listOf("python", "asm", "c", "cpp", "cs", "vb", "go", "perl", "r", "bash", "tcl", "scheme", "coffeescript", "sql", "lua", "ruby", "javascript.js", "typescript")) {
            load(language, "x")
            offered(true)
        }
        // The panel has the same button as the bar.
        menu("Output")
        rule.onNodeWithContentDescription("Run code").assertExists()
        load("normal", "x")
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Run code").assertDoesNotExist()
        install("js")
        load("javascript.js", "while (true);")
        tool("Run Code")
        until("running") { model { plugins.runner.state == Runner.State.RUNNING } }
        // The language of the tab changes and another tab is opened, but the program can be stopped.
        load("normal", "x")
        offered(run = false, stop = true)
        model { documents.create() }
        offered(run = false, stop = true)
        tool("Stop Code")
        assertEquals(Runner.State.STOPPED, model { plugins.runner.state })
        offered(false)
    }

    /** Runs the text and gives what it wrote. */
    private fun run(language: String, text: String, from: Int = 0, to: Int = from, state: Runner.State = Runner.State.DONE): String {
        load(language, text, from, to)
        tool("Run Code")
        val began = System.currentTimeMillis()
        until(language) { model { plugins.runner.state != Runner.State.IDLE && !plugins.runner.active } }
        println("PLUGIN $language ${System.currentTimeMillis() - began} ms, in it ${model { plugins.runner.time }} ms")
        assertEquals(model { plugins.runner.output.text }, state, model { plugins.runner.state })
        return model { plugins.runner.output.text }
    }

    @Test fun withoutAPluginItIsOffered() {
        load("python", "print(1)")
        tool("Run Code")
        rule.onNodeWithText("To run this code, install its plugin.").assertExists()
        listed(hasText("Python 3.14"))
        rule.onNodeWithText("Close").performClick()
        offered(true)
        for (language in listOf("batch", "normal", "json")) { load(language, "dir"); offered(false) }
    }

    @Test fun phpStaysOnlyWithWhoHasIt() {
        load("php", "<?php echo 1;")
        offered(false)
        plugins()
        listed(hasText("Python 3.14"))
        rule.onNodeWithText("Runner for PHP 8.4").assertDoesNotExist()
        rule.onNodeWithText("Close").performClick()
        install("php")
        assertEquals("1", run("php", "<?php echo 1;"))
        plugins()
        listed(hasContentDescription("Remove Runner for PHP 8.4"))
        rule.onNodeWithContentDescription("Install Runner for PHP 8.4").assertDoesNotExist()
    }

    @Test fun onlyKnownPackagesAreInstalled() {
        model { plugins.installFrom { "not a package".byteInputStream() } }
        until("refused") { model { plugins.busy == null } }
        assertEquals("This file is not a plugin for this version of the app.", model { plugins.note })
        install("lua")
        plugins()
        listed(hasContentDescription("Remove Lua 5.4"))
        rule.onNodeWithContentDescription("Remove Lua 5.4").performClick()
        rule.onNodeWithText("Remove").performClick()
        until("removed") { model { plugins.installed!!.isEmpty() } }
        assertFalse(File(app.filesDir, "plugins/lua").walk().any { it.isFile && it.name.endsWith(".wasm") })
    }

    @Test fun everyLanguageRunsAndTellsItsErrors() {
        install("python", "php", "sql", "js", "lua", "ruby")
        assertEquals("55\nžluť", run("python", "print(sum(range(11)))\nprint('žluť')").trim())
        assertTrue(run("python", "x = 1\nprint(x / 0)", state = Runner.State.FAILED).let { "ZeroDivisionError" in it && "line 2" in it })
        assertEquals("a4b", run("php", "a<?php echo 2+2; ?>b").trim())
        assertTrue(run("sql", "create table t(a);\ninsert into t values(7),(8);\nselect sum(a) as s from t;").let { "s" in it && "15" in it })
        assertEquals("3 true", run("javascript.js", "console.log(1+2, true)").trim())
        assertEquals("5", run("typescript", "const a: number = 5\nconsole.log(a)").trim())
        assertEquals("Lua 5.4", run("lua", "print(_VERSION)").trim())
        assertEquals("[1, 4, 9]", run("ruby", "p [1,2,3].map { |x| x*x }").trim())
        assertFalse(run("ruby", "def (", state = Runner.State.FAILED).let { "\u001b" in it || "full_message" in it })
        assertEquals("yes", run("ruby", "puts 'yes' if __FILE__ == \$0").trim())
        assertEquals("ab", run("lua", "io.stdout:write('a', 'b') os.exit(0)").trim())
        assertEquals("x 1", run("javascript.js", "setTimeout((a, b) => console.log(a, b), 10, 'x', 1)").trim())
        assertTrue(run("typescript", "let a = 1\nlet = = 2", state = Runner.State.FAILED).contains("main.ts:2:"))
        // Only the selected part, and a tap on its error goes to the line of the document.
        val text = "local a = 1\nerror('here')\nlocal b"
        assertTrue(run("lua", text, 12, 25, Runner.State.FAILED).contains("main.lua:1:"))
        rule.waitForIdle()
        rule.onAllNodes(hasText("main.lua:1:", substring = true) and hasClickAction()).onFirst().performClick()
        rule.waitForIdle()
        assertEquals(12, model { documents.current.value.selection.start })
    }

    @Test fun aProgramThatNeverEndsCanBeStopped() {
        install("js", "python", "php")
        for ((language, code) in listOf("javascript.js" to "console.log('on'); while (true);", "python" to "print('on')\nwhile True: pass", "php" to "<?php echo \"on\\n\"; while (true);")) {
            load(language, code)
            tool("Run Code")
            until("running") { model { plugins.runner.state == Runner.State.RUNNING } }
            until("shown at once") { model { "on" in plugins.runner.output.text } }
            scenario.recreate()
            rule.waitForIdle()
            assertTrue("survives a turn of the phone", model { plugins.runner.active })
            rule.onNodeWithText("Stop").performClick()
            assertEquals(Runner.State.STOPPED, model { plugins.runner.state })
        }
        assertEquals("again", run("javascript.js", "console.log('again')").trim())
    }

    @Test fun stopRightAfterRunIsKept() {
        install("js")
        repeat(20) {
            // Both in one go, before the files of the plugin are found.
            model { plugins.run(plugins.installedFor("javascript.js")!!, "loop.js", "console.log('on'); while (true);", "javascript.js", "", 0, documents.current.id); assertTrue(plugins.runner.active); plugins.runner.stop() }
            Thread.sleep(it * 15L)
            assertEquals("round $it", Runner.State.STOPPED, model { plugins.runner.state })
        }
        Thread.sleep(2000)
        assertEquals(Runner.State.STOPPED, model { plugins.runner.state })
        assertFalse("on" in model { plugins.runner.output.text })
        assertEquals("again", run("javascript.js", "console.log('again')").trim())
    }

    @Test fun aHugeOutputIsCutAndTheAppStaysAlive() {
        install("js")
        load("javascript.js", "while (true) console.log('x'.repeat(100));")
        tool("Run Code")
        until("cut") { model { plugins.runner.output.cut } }
        assertTrue(model { plugins.runner.output.lines.size <= 20_000 })
        model { plugins.runner.stop() }
        run("javascript.js", "let a = []; while (true) a.push(new Array(1000).fill(1))", state = Runner.State.FAILED)
    }

    @Test fun aLongInputSurvivesTheWayHome() {
        install("python")
        load("python", "print(len(input()))\nprint(input())")
        menu("Output")
        rule.onNodeWithText("Input").performClick()
        rule.onNodeWithContentDescription("Input of the program").performTextReplacement("typed")
        assertEquals("typed", model { plugins.input })
        val field = rule.onNodeWithContentDescription("Input of the program")
        field.performTextReplacement("0123456789\n".repeat(100_000))
        rule.onNodeWithText("This is too long", substring = true).assertExists()
        assertEquals("typed", model { plugins.input })
        val long = "a".repeat(99) + "\n" + "0123456789\n".repeat(1809)
        val start = System.nanoTime()
        field.performTextReplacement(long)
        rule.waitForIdle()
        android.util.Log.i("InputTime", "${(System.nanoTime() - start) / 1_000_000} ms")
        rule.onNodeWithText("This is too long", substring = true).assertDoesNotExist()
        assertEquals(long, model { plugins.input })
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        Thread.sleep(3000)
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        rule.waitForIdle()
        assertEquals("99\n0123456789", run("python", "print(len(input()))\nprint(input())").trim())
    }

    @Test fun aProgramHasNoWayOut() {
        install("js", "python")
        assertEquals("undefined undefined undefined", run("javascript.js", "console.log(typeof fetch, typeof XMLHttpRequest, typeof postMessage)").trim())
        val out = run("python", "import js\nfrom pyodide.http import pyxhr\ntry:\n  print(pyxhr.get('https://example.com/').status)\nexcept Exception as e:\n  print('refused')\n" +
            "try:\n  r = pyxhr.get('/lua/worker.js')\n  print(r.status_code)\nexcept Exception as e:\n  print('refused')")
        assertFalse(out, "200" in out)
    }

    /** Who had WakaTime turned on in an earlier version loses the key and what waited, and nothing of it is seen. */
    @Test fun wakaTimeIsNowhereWhenItIsNotOffered() {
        assumeTrue("WakaTime is offered", !Coding.OFFERED)
        val secrets = app.getSharedPreferences("secrets", 0)
        val queue = File(app.filesDir, "wakatime.queue")
        assertTrue(Secret(secrets, "wakatime").write("waka_test-key"))
        queue.writeText("waiting")
        model { settings.wakaTime = true; settings.wakaAdded = true; settings.wakaHide = true }
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        until("the key and the records") { !queue.exists() && !Secret(secrets, "wakatime").kept }
        assertFalse(model { settings.wakaTime || settings.wakaAdded || settings.wakaHide || coding != null })
        rule.onAllNodes(hasText("WakaTime", substring = true, ignoreCase = true)).assertCountEquals(0)
        plugins()
        listed(hasText("Plugins that run code work", substring = true))
        rule.onAllNodes(hasText("WakaTime", substring = true, ignoreCase = true)).assertCountEquals(0)
        rule.onNodeWithText("Close").performClick()
        for (file in app.assets.list("legal")!!) assertFalse(file, "wakatime" in app.assets.open("legal/$file").use { it.readBytes().decodeToString() }.lowercase())
    }

    @Test fun wakaTimeSaysWhatItSendsAndStartsOnlyWithAKey() {
        assumeTrue("WakaTime is not offered", Coding.OFFERED)
        rule.onNodeWithText("WakaTime").assertDoesNotExist()
        plugins()
        rule.onNodeWithContentDescription("Remove WakaTime").assertDoesNotExist()
        rule.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog())).performScrollToNode(hasContentDescription("Install WakaTime"))
        rule.onNodeWithContentDescription("Install WakaTime").performClick()
        rule.onNodeWithText("Close").performClick()
        scenario.recreate()
        rule.onNodeWithText("WakaTime").performScrollTo().performClick()
        rule.onNodeWithText("Nothing is sent until you turn it on.", substring = true).assertExists()
        rule.onNodeWithText("Turn on").assertIsNotEnabled()
        rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performScrollTo().performTextInput("not a key")
        rule.onNodeWithText("Turn on").performClick()
        rule.onNodeWithText("This is not a WakaTime API key.", substring = true).assertExists()
        assertFalse(model { settings.wakaTime })
        assertEquals(PluginCatalog.offers.size, PluginCatalog.releases.map { it.sha256 }.toSet().size)
        rule.onNodeWithText("Close").performClick()
        plugins()
        rule.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog())).performScrollToNode(hasContentDescription("Remove WakaTime"))
        rule.onNodeWithContentDescription("Remove WakaTime").performClick()
        rule.onNodeWithText("Remove").performClick()
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("WakaTime").assertDoesNotExist()
    }

    @Test fun whoHadWakaTimeOnKeepsIt() {
        model { settings.wakaTime = true; settings.wakaAdded = false }
        assertTrue(model { Coding(app.filesDir, settings, Secret(app.getSharedPreferences("other", 0), "key"), viewModelScope, { documents.current }, { emptyList() }).installed })
        model { settings.wakaTime = false; settings.wakaAdded = false }
    }

    @Test fun runAndStopAreInTheBarAndInTheRunMenu() {
        install("js")
        load("javascript.js", "while (true);")
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Stop Code").assertIsNotEnabled()
        menu("Run Code")
        until("running") { model { plugins.runner.state == Runner.State.RUNNING } }
        rule.onNodeWithContentDescription("Run Code").assertIsNotEnabled()
        tool("Stop Code")
        assertEquals(Runner.State.STOPPED, model { plugins.runner.state })
        tool("Run Code")
        until("running again") { model { plugins.runner.state == Runner.State.RUNNING } }
        menu("Stop Code")
        assertEquals(Runner.State.STOPPED, model { plugins.runner.state })
    }

    @Test fun aSelectionInMorePiecesIsNotRun() {
        install("js")
        load("javascript.js", "console.log(1)\nconsole.log(2)")
        model { with(documents.current) { edit(value, Multiple(listOf(Cursor(0), Cursor(15)))) } }
        rule.waitForIdle()
        tool("Run Code")
        rule.onNodeWithText("Run Code needs one selection", substring = true).assertExists()
        assertEquals(Runner.State.IDLE, model { plugins.runner.state })
    }

    @Test fun afterTheInstallationTheWindowTellsWhereRunIs() {
        load("lua", "print(6 * 7)")
        tool("Run Code")
        rule.onNodeWithText("To run this code, install its plugin.").assertExists()
        install("lua")
        rule.waitForIdle()
        rule.onNodeWithText("tap Run in the toolbar", substring = true).assertExists()
        rule.onNode(hasText("Run Code") and hasAnyAncestor(isDialog())).assertDoesNotExist()
        rule.onNodeWithText("Close").performClick()
        tool("Run Code")
        until("lua") { model { plugins.runner.state == Runner.State.DONE } }
        assertEquals("42", model { plugins.runner.output.text }.trim())
    }

    /** Answers inside the phone instead of the internet, one request after another. */
    private class Server(val answer: (head: String, body: ByteArray) -> Pair<String, ByteArray>) : AutoCloseable {
        private val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val open = { url: URL -> URL("http://127.0.0.1:${socket.localPort}${url.path}").openConnection() as HttpURLConnection }
        private val thread = thread {
            try {
                while (true) socket.accept().use { one ->
                    val input = one.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) { val c = input.read(); if (c < 0) break; head.append(c.toChar()) }
                    val length = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    val body = ByteArray(length)
                    java.io.DataInputStream(input).readFully(body)
                    val (first, content) = answer(head.toString(), body)
                    one.getOutputStream().apply { write("HTTP/1.1 $first\r\nContent-Length: ${content.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(content); flush() }
                }
            } catch (_: IOException) { }
        }
        override fun close() { socket.close(); thread.join(2000) }
    }

    @Test fun aPluginIsDownloaded() {
        val file = File("/data/local/tmp/plugins/lua-1.0.0.zip")
        assumeTrue("No packages in the phone", file.canRead())
        var content = file.readBytes()
        Server { head, _ -> if ("/moved/" in head) "200 OK" to content else "302 Found\r\nLocation: https://curlypad.invalid/moved/lua.zip" to ByteArray(0) }.use { server ->
            val dir = File(app.filesDir, "plugins")
            fun store() = PluginStore(dir, "2.0.0", PluginCatalog.releases, HttpsDownload(server.open))
            assertEquals(PluginStore.Result.INCOMPATIBLE, PluginStore(dir, "1.0.4", PluginCatalog.releases, HttpsDownload(server.open)).install("lua"))
            content = content.copyOf().also { it[5000] = (it[5000] + 1).toByte() }
            assertEquals(PluginStore.Result.FAILED, store().install("lua"))
            assertNull(store().folder("lua"))
            content = file.readBytes()
            assertEquals(PluginStore.Result.INSTALLED, store().install("lua"))
            assertTrue(File(store().folder("lua"), "licenses/lua-LICENSE.txt").isFile)
        }
    }

    @Test fun wakaTimeGetsOnlyWhatTheWindowSays() {
        val seen = Collections.synchronizedList(ArrayList<Pair<String, String>>())
        val stored = app.getSharedPreferences("wakatest", 0)
        val folder = File(app.filesDir, "wakatest").apply { mkdirs() }
        Server { head, body ->
            seen += head to body.decodeToString()
            "202 Accepted" to JSONArray(body.decodeToString()).let { all -> List(all.length()) { "[{},201]" } }.joinToString(",", "{\"responses\":[", "]}").toByteArray()
        }.use { server ->
            val coding = model {
                Coding(folder, settings, Secret(stored, "key"), viewModelScope, { documents.current }, { emptyList() }) { WakaTime(it, "https://curlypad.invalid/api/v1", UrlHeartbeatHttp(server.open), 1000) }
            }
            load("python", "secret text\nline 2", 13)
            Thread.sleep(500)
            assertEquals(0, seen.size)
            runBlocking { withContext(Dispatchers.Main) { assertTrue(coding.enable("waka_test-key", false)) } }
            assertFalse("not readable", "waka_test" in stored.all.toString())
            assertEquals("waka_test-key", Secret(stored, "key").read())
            Thread.sleep(500)
            assertEquals("nothing for the text that was open", 0, seen.size)
            load("python", "secret text\nline two", 13)
            until("the first record ${coding.state}", 20) { seen.size == 1 }
            val (head, body) = seen[0]
            assertTrue(head, head.startsWith("POST /api/v1/users/current/heartbeats.bulk ") && "Basic d2FrYV90ZXN0LWtleQ==" in head)
            assertFalse(head, "Android" in head)
            assertFalse(body, "secret" in body)
            val one = JSONArray(body).getJSONObject(0)
            assertEquals("Python", one.getString("language")); assertEquals(2, one.getInt("lines")); assertEquals(2, one.getInt("lineno")); assertEquals(2, one.getInt("cursorpos"))
            model { coding.saved(documents.current) }
            until("the save") { seen.size == 2 }
            assertTrue(JSONArray(seen[1].second).getJSONObject(0).getBoolean("is_write"))
            model { coding.disable() }
            load("python", "more", 1)
            model { coding.saved(documents.current) }
            Thread.sleep(1000)
            assertEquals(2, seen.size)
            assertEquals("", Secret(stored, "key").read())
            assertFalse(model { settings.wakaTime })
            model { coding.close() }
        }
        folder.deleteRecursively()
    }

    @Test fun wakaTimeWithABadKeyWithoutInternetAndAfterARestart() {
        val seen = Collections.synchronizedList(ArrayList<String>())
        val stored = app.getSharedPreferences("wakatest", 0)
        val folder = File(app.filesDir, "wakatest").apply { deleteRecursively(); mkdirs() }
        val queue = File(folder, "wakatime.queue")
        var offline = false
        val hold = CountDownLatch(1)
        var holding = false
        Server { head, body ->
            if (holding) hold.await(20, TimeUnit.SECONDS)
            seen += body.decodeToString()
            if ("Basic " + java.util.Base64.getEncoder().encodeToString("good".toByteArray()) !in head) "401 Unauthorized" to ByteArray(0)
            else "202 Accepted" to JSONArray(body.decodeToString()).let { all -> List(all.length()) { "[{},201]" } }.joinToString(",", "{\"responses\":[", "]}").toByteArray()
        }.use { server ->
            fun coding() = model {
                Coding(folder, settings, Secret(stored, "key"), viewModelScope, { documents.current }, { emptyList() }) {
                    WakaTime(it, "https://curlypad.invalid/api/v1", UrlHeartbeatHttp { url -> if (offline) throw IOException("offline") else server.open(url) }, 200)
                }
            }
            fun enable(coding: Coding, key: String) = runBlocking { withContext(Dispatchers.Main) { assertTrue(coding.enable(key, false)) } }
            var coding = coding()
            enable(coding, "bad")
            load("python", "one", 1)
            model { coding.saved(documents.current) }
            until("the refused key ${coding.state}") { coding.state == WakaTime.State.NEED_KEY }
            assertTrue("what was refused with the key waits", queue.length() > 0)
            enable(coding, "good")
            until("the new key ${coding.state}") { !queue.exists() && coding.state == WakaTime.State.READY }

            offline = true
            model { coding.saved(documents.current) }
            until("no internet ${coding.state}") { coding.state == WakaTime.State.RETRY }
            // The app ends and starts again. The key and what waits are still there.
            model { coding.close() }
            val before = seen.size
            coding = coding()
            model { coding.start() }
            until("no internet after a restart ${coding.state}") { coding.state == WakaTime.State.RETRY }
            assertTrue(queue.length() > 0)
            offline = false
            until("sent after a restart ${coding.state}") { !queue.exists() && coding.state == WakaTime.State.READY }
            assertEquals(before + 1, seen.size)

            // Turned off while a record is on its way: nothing follows and nothing stays.
            holding = true
            model { coding.saved(documents.current) }
            Thread.sleep(1000)
            model { repeat(3) { coding.saved(documents.current) }; coding.remove() }
            hold.countDown()
            until("the end of the sending") { seen.size == before + 2 && !queue.exists() }
            Thread.sleep(1500)
            assertEquals(before + 2, seen.size)
            assertFalse(queue.exists())
            assertEquals(WakaTime.State.OFF, coding.state)
            until("the key") { Secret(stored, "key").read() == "" }
            assertFalse(model { settings.wakaTime || settings.wakaAdded })
            model { coding.close() }
        }
        folder.deleteRecursively()
    }
}
