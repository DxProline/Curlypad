package com.dxproline.editor

import com.dxproline.editor.utils.put
import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.storage.AndroidFileStorage
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.editor.NppMenu
import java.io.File
import java.io.FileNotFoundException
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Taps every entry of the menu in the running app. Something must be different then: the text, the caret, a tab,
 * a setting, the clipboard, the screen or a request to another app. Whether it is the right thing is up to the other tests.
 * Runs about ten minutes. Run it like [EditorUiTest].
 */
class FunctionsUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private val clipboard = app.getSystemService(ClipboardManager::class.java)

    private object Disk : FileStorage {
        val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        override fun metadata(uri: String) = (files[uri] ?: throw FileNotFoundException()).let {
            FileMetadata(uri, uri.substringAfterLast('/'), it.size.toLong(), canWrite = true, lastModified = it.size.toLong())
        }
        override fun openRead(uri: String) = (files[uri] ?: throw FileNotFoundException()).inputStream()
        override fun write(uri: String, bytes: ByteArray) { files[uri] = bytes }
        override fun retainAccess(file: FileMetadata) {}
        override fun canStillWrite(uri: String) = true
    }

    /** Other apps are not started, their requests are only written down. */
    private val requests = mutableListOf<String>()
    private val monitor = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
            if (intent.component?.className == MainActivity::class.java.name) return null
            synchronized(requests) { requests += "${intent.action} ${intent.data}" }
            return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
        }
    }

    /** "-e turned true" lays the phone on its side, "-e complete true" also taps what a phone does not offer. */
    private val turned = InstrumentationRegistry.getArguments().getString("turned") == "true"
    private val complete = InstrumentationRegistry.getArguments().getString("complete") == "true"

    @Before fun start() {
        bePatient(complete)
        EditorViewModel.openStorage = { Disk }
        instrumentation.addMonitor(monitor)
        launch()
    }
    @After fun stop() {
        instrumentation.removeMonitor(monitor)
        scenario?.close()
        EditorViewModel.openStorage = ::AndroidFileStorage
        File(app.filesDir, "session").deleteRecursively()
        File(app.filesDir, "shortcuts.xml").delete()
        forgetSettings()
    }
    private fun launch() {
        scenario?.close()
        forgetSettings()
        listOf("session", "shortcuts.xml", "recent-files").forEach { File(app.filesDir, it).deleteRecursively() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
        if (turned) {
            scenario!!.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            rule.waitUntil(10_000) {
                var done = false
                scenario!!.onActivity { done = it.resources.configuration.run { screenWidthDp > screenHeightDp } }
                done
            }
            rule.waitForIdle()
        }
    }
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario!!.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        rule.waitForIdle()
        return result!!.getOrThrow()
    }

    private val code = "int main() {\n\tint b = 3;  \n\n\n  if (b) { // note\n\t\tb = 1;\n    \tb = 2;\n\t}\n}\nb\nb\na 10,5\nalpha alpha Alpha alphabet\n"

    /** Different places to start from. An entry must do something in at least one of them. */
    private val states: List<EditorViewModel.() -> Unit> = listOf(
        { place(code.indexOf("alpha"), code.indexOf("alpha") + 5) },
        { place(code.indexOf("int b") + 2) },
        { place(0, code.length) },
        { place(code.indexOf("b = 1") + 5) ; documents.toOtherView(clone = false) },
        { place(code.indexOf("alphabet") + 8); documents.tabs.forEach { it.locked = true } },
        { place(code.indexOf("// note"), code.indexOf("// note") + 7) },
        { place(code.length); documents.current.rightToLeft = true },
        { place(3); encode(documents.current, com.dxproline.editor.data.model.FileEncoding.ANSI, true) },
        { documents.current = documents.tabs.first(); documents.current.edit(documents.current.value.copy(selection = TextRange(3))) },
        // The caret is at a brace, with a change above it and one below it.
        {
            place(0)
            val below = code.replace("alphabet", "alphabets")
            documents.current.edit(TextFieldValue(below, TextRange(0)))
            val both = below.replace("int b", "int c")
            documents.current.edit(TextFieldValue(both, TextRange(both.indexOf("{ // note"))))
        },
    )
    private fun EditorViewModel.place(from: Int, to: Int = from) {
        val doc = documents.current
        doc.edit(TextFieldValue("$code ", TextRange(3)))
        doc.edit(TextFieldValue("${code}x", TextRange(3)))
        doc.undo()
        doc.undo()
        doc.edit(TextFieldValue(code.replaceFirst("10,5", "10,50"), TextRange(3)))
        doc.undo()
        doc.edit(TextFieldValue(code, TextRange(from, to)))
    }

    private fun reset(state: Int) {
        rule.waitForIdle()
        if (scenario!!.state != androidx.lifecycle.Lifecycle.State.RESUMED || rule.onAllNodesWithText("Encoding").fetchSemanticsNodes().isEmpty()) launch()
        model {
            macros.run { if (recording) stop() }
            documents.tabs.forEach { if (it.id in documents.pinned) documents.pinned.remove(it.id) }
            val old = documents.tabs.toList()
            Disk.files["content://test/z.txt"] = "zeta\nalpha two".toByteArray()
            Disk.files["content://test/m.cpp"] = code.toByteArray()
            Disk.files["content://test/a.html"] = "<b>alpha</b>".toByteArray()
            old.forEach { documents.close(it) }
            // Neither order is a sorted one for every command.
            open((if (state % 2 == 0) listOf("z.txt", "m.cpp", "a.html") else listOf("m.cpp", "z.txt", "a.html")).map { "content://test/$it" })
        }
        rule.waitUntil(10_000) { model { documents.byFile("content://test/a.html") != null && documents.byFile("content://test/m.cpp") != null && !opening } }
        model {
            documents.current = documents.byFile("content://test/m.cpp")!!
            val doc = documents.current
            doc.bookmarks = setOf(1, 9)
            settings.zoom = 1
            clipboard.put(ClipData.newHtmlText("x", "clip\nboard", "<i>clip</i>"))
        }
        model { states[state]() }
        rule.waitForIdle()
    }

    /** All that can be seen or saved. */
    private fun everything(): String {
        val state = if (scenario!!.state != androidx.lifecycle.Lifecycle.State.RESUMED) "closed" else model {
            documents.tabs.joinToString("\n") { tab ->
                listOf(tab.name, tab.value.text.hashCode(), tab.value.text.length, tab.value.selection, tab.targets, tab.language, tab.format, tab.lineEnding, tab.readOnly, tab.bookmarks, tab.changes, tab.savedChanges,
                    tab.folding.hidden.from.toList(), tab.folding.cuts.from.toList(), tab.id in documents.pinned, documents.colors[tab.id], tab.canUndo, tab.canRedo, tab.rightToLeft, tab.monitoring).joinToString("|")
            } + "\n" + documents.current.id + documents.view + documents.split + macros.recording
        }
        val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE).all.toSortedMap().toString()
        val clip = clipboard.primaryClip?.let { "${it.description.label} ${it.getItemAt(0).text}" }
        val screen = if (state == "closed") "" else rule.onAllNodes(SemanticsMatcher("any") { true }).fetchSemanticsNodes().joinToString("|") { node ->
            listOfNotNull(node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }, node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
                node.config.getOrNull(SemanticsProperties.StateDescription), node.config.getOrNull(SemanticsProperties.ToggleableState), node.config.getOrNull(SemanticsProperties.Selected)).joinToString(" ")
        }
        return "$state\n$settings\n$clip\n${synchronized(requests) { requests.toList() }}\n$screen"
    }

    /** Colors of larger areas, for marks that are only painted. The blinking caret is not among them. */
    private fun colors(): Set<Int> {
        // A busy system sometimes gives no picture.
        val image = (1..10).firstNotNullOf { instrumentation.uiAutomation.takeScreenshot() ?: null.also { Thread.sleep(500) } }
        val soft = image.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        val counts = HashMap<Int, Int>()
        val row = IntArray(soft.width)
        for (y in soft.height / 10 until soft.height * 9 / 10 step 3) {
            soft.getPixels(row, 0, soft.width, 0, y, soft.width, 1)
            for (color in row) counts[color] = (counts[color] ?: 0) + 1
        }
        return counts.filterValues { it > 150 }.keys
    }

    private fun tap(path: List<String>) {
        rule.onAllNodesWithText(NppMenu.shown(path[0]))[0].performScrollTo().performClick()
        path.drop(1).forEach { rule.onAllNodes(hasText(NppMenu.shown(it)) and hasClickAction()).onLast().performScrollTo().performClick() }
        rule.waitForIdle()
    }

    private fun check(vararg menus: String) {
        val nothing = mutableListOf<String>()
        var count = 0
        fun one(path: List<String>) {
            count++
            for (state in states.indices) {
                reset(state)
                if (path[1] in listOf("Clear Style", "Jump Up", "Jump Down", "Copy Styled Text")) {
                    for (style in listOf("1st", "2nd", "3rd", "4th", "5th")) if (style in path.last()) tap(listOf("Search", "Style All Occurrences of Token", "Using $style Style"))
                    if ("all" in path.last().lowercase()) tap(listOf("Search", "Style All Occurrences of Token", "Using 1st Style"))
                }
                // The first tap only remembers the place, with a mark in the menu.
                if (path.last().startsWith("Begin/End Select")) { tap(path); model { documents.current.edit(documents.current.value.copy(selection = TextRange(3))) } }
                val before = everything()
                val painted = if ("Style" in path.joinToString()) colors() else null
                val done = runCatching {
                    tap(path)
                    var after = everything()
                    // Some work runs aside, for example the folding.
                    for (i in 1..6) { if (after != before) break; Thread.sleep(150); after = everything() }
                    after != before || painted != null && painted != colors()
                }
                done.exceptionOrNull()?.let { Log.w("DxFunctions", "${path.joinToString("/")} in state $state: ${it.message?.take(200)}") }
                fun resumed() = scenario!!.state == androidx.lifecycle.Lifecycle.State.RESUMED
                val shown = resumed() && rule.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()
                repeat(3) {
                    if (resumed() && rule.onAllNodes(isDialog() or isPopup()).fetchSemanticsNodes().isNotEmpty()) {
                        pressBack()
                        rule.waitForIdle()
                    }
                }
                if (done.getOrDefault(false)) { Log.i("DxFunctions", "${path.joinToString("/")}: state $state${if (shown) ", window" else ""}"); return }
            }
            nothing += path.joinToString("/")
        }
        fun walk(path: List<String>, items: List<NppMenu>): Unit = items.filterNot { it.separator }.forEach { item ->
            val here = path + item.label
            if (item.children != null) walk(here, item.children) else one(here)
        }
        val all = NppMenu.parse(app.resources.openRawResource(R.raw.npp_menu).bufferedReader().use { it.readText() })
        var wide = false
        scenario!!.onActivity { wide = it.resources.configuration.screenWidthDp >= WIDE }
        val tree = NppMenu.withPlugins(NppMenu.fitting(all, wide))
        for (menu in menus) tree.firstOrNull { it.label == menu }?.children?.let { walk(listOf(menu), it) }
        Log.i("DxFunctions", "${menus.joinToString()}: $count entries, ${nothing.size} without an effect")
        // Not there in a text without a language that can be run, see PluginsUiTest.
        nothing -= listOf("Run/Run Code", "Run/Stop Code")
        assertTrue("nothing happened:\n" + nothing.joinToString("\n"), nothing.isEmpty())
    }

    @Test fun file() = check("File")
    @Test fun edit() = check("Edit")
    @Test fun search() = check("Search")
    @Test fun view() = check("View")
    @Test fun encoding() = check("Encoding")
    @Test fun language() = check("Language")
    @Test fun others() = check("Settings", "Tools", "Macro", "Run", "Window", "?")

    private companion object {
        /** As in the editor. */
        const val WIDE = 800
    }
}
