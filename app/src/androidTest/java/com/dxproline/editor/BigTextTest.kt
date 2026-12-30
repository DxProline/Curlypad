package com.dxproline.editor

import android.content.Context
import android.util.Log
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.data.model.TextLimits
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.repository.FileOperationResult
import com.dxproline.editor.data.repository.FileRepository
import com.dxproline.editor.data.storage.AndroidFileStorage
import com.dxproline.editor.ui.editor.EditorViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.system.measureNanoTime

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
/** Texts close to the limits of the editor. Run on an empty test AVD. */
@OptIn(ExperimentalTestApi::class)
class BigTextTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun work(name: String, text: String, language: String = "normal", around: (EditorViewModel) -> Unit = {}) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: EditorViewModel
            scenario.onActivity {
                model = ViewModelProvider(it)[EditorViewModel::class.java]
                model.documents.create()
            }
            rule.waitForIdle()
            val tab = model.documents.current
            val field = rule.onAllNodes(hasSetTextAction()).onLast()
            val scroller = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and hasAnyDescendant(hasSetTextAction())).onFirst()
            fun sample(what: String, action: () -> Unit) {
                val counts = java.util.concurrent.ConcurrentHashMap<String, Int>()
                val sampler = kotlin.concurrent.thread {
                    try {
                        while (true) {
                            Thread.sleep(10)
                            for ((thread, stack) in Thread.getAllStackTraces()) {
                                if (thread === Thread.currentThread() || stack.none { "dxproline" in it.className }) continue
                                val top = stack.first()
                                val own = stack.filter { "dxproline" in it.className && "Test" !in it.className }.take(3).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }
                                if (own.isNotEmpty()) counts.merge((if (thread.name == "main") "M " else "B ") + top.className.substringAfterLast('.') + "." + top.methodName + " @ " + own, 1, Int::plus)
                            }
                        }
                    } catch (_: InterruptedException) { }
                }
                val all = List(6) { measureNanoTime { action(); rule.waitForIdle() } / 1_000_000 }.drop(1).sorted()
                sampler.interrupt()
                counts.entries.sortedByDescending { it.value }.take(14).forEach { Log.i("DxTiming", "   ${it.value} ${it.key}") }
                Log.i("DxTiming", "$name, ${text.length} characters, $what: ${all[2]} ms, worst ${all.last()} ms")
                // The test build is many times slower than the one for the phone. This only finds what hangs.
                assertTrue("$name $what $all", all[2] < 15_000)
            }
            try {
                val shown = measureNanoTime {
                    scenario.onActivity { tab.chooseLanguage(language); tab.edit(TextFieldValue(text, TextRange(text.length / 2))) }
                    rule.waitForIdle()
                } / 1_000_000
                Log.i("DxTiming", "$name shown in $shown ms")
                sample("letter") { field.performTextInput("7") }
                assertEquals(text.length + 6, tab.value.text.length)
                field.requestFocus()
                sample("Enter") { field.performTextInput("\n") }
                sample("Backspace") { field.performKeyInput { pressKey(Key.Backspace) } }
                sample("Undo") { scenario.onActivity { tab.undo() } }
                sample("scroll") { scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 700f) } }
                repeat(12) { scenario.onActivity { tab.undo() } }
                rule.waitForIdle()
                around(model)
                Runtime.getRuntime().let { Log.i("DxTiming", "$name memory ${(it.totalMemory() - it.freeMemory()) shr 20} of ${it.maxMemory() shr 20} MB") }
            } finally {
                scenario.onActivity { model.documents.close(tab) }
                rule.waitForIdle()
            }
        }
    }

    @Test fun aMillionLines() = work("lines", (1..999_000).joinToString("\n") { "line $it" })

    @Test fun sixteenMillionCharacters() {
        val line = "if (a[1] == \"x\") return b; // one line of a long source code\n"
        work("code", line.repeat(TextLimits.CHARS / line.length - 2), "cpp")
    }

    @Test fun letters() {
        val line = "Ťhě qůíčk břówň fóx júmpéd ověr ťhé lážý ďóg án hóur ágo.\r\n"
        work("letters", line.repeat(TextLimits.CHARS / line.length - 2))
    }

    @Test fun aSingleLine() = work("one line", "0123456789 abcdef ".repeat(TextLimits.CHARS / 18 - 10))

    @Test fun theLargestFileIsSavedAndOpened() = runBlocking {
        val file = java.io.File(app.cacheDir, "big.txt")
        try {
            val text = "Ťhě qůíčk břówň fóx!\n".repeat(TextLimits.CHARS / 21)
            file.writeText("old")
            // There is no provider for a file of the app itself, which would tell its name.
            val storage = AndroidFileStorage(app)
            val files = FileRepository(object : com.dxproline.editor.data.storage.FileStorage by storage {
                override fun metadata(uri: String) = com.dxproline.editor.data.model.FileMetadata(uri, "big.txt", canWrite = true)
            })
            val uri = android.net.Uri.fromFile(file).toString()
            val took = measureNanoTime { files.save(uri, text, FileEncoding.UTF8, null, retain = false).let { assertTrue((it as? FileOperationResult.Failure)?.message ?: "$it", it is FileOperationResult.Saved) } }
            var opened: FileOperationResult? = null
            val read = measureNanoTime { opened = files.open(uri, retain = false) }
            Log.i("DxTiming", "file of ${file.length() shr 20} MB saved in ${took / 1_000_000} ms, opened in ${read / 1_000_000} ms")
            assertTrue((opened as FileOperationResult.Opened).content.text == text)
            file.writeBytes(ByteArray(TextLimits.BYTES + 1) { 'a'.code.toByte() })
            assertTrue((files.open(uri, retain = false) as FileOperationResult.Failure).message.contains("arge"))
        } finally {
            file.delete()
        }
    }
}
