package com.dxproline.editor

import android.util.Log
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import com.dxproline.editor.ui.editor.EditorViewModel
import org.junit.Rule
import org.junit.Test
import kotlin.system.measureNanoTime

/** Run on an empty test AVD. End-to-end latencies include the Compose test synchronization. */
class EditorTimingTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun typingAndScrolling() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: EditorViewModel
            scenario.onActivity {
                model = ViewModelProvider(it)[EditorViewModel::class.java]
                model.documents.create()
            }
            rule.waitForIdle()
            val tab = model.documents.current
            val field = rule.onAllNodes(hasSetTextAction()).onLast()
            val scroller = rule.onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
                    and hasAnyDescendant(hasSetTextAction())
            ).onFirst()
            fun sample(action: () -> Unit): Long {
                action()
                rule.waitForIdle()
                return List(7) { measureNanoTime { action(); rule.waitForIdle() } / 1000 }.sorted()[3]
            }
            // Plain text and the same lengths of a source code with colors.
            for ((lines, code) in listOf(1000, 5000, 20000, 90000).flatMap { listOf(it to false, it to true) }) {
                if (code && lines == 90000) continue // Over 2 MiB.
                val text = (1..lines).joinToString("\n") { if (code) "if (a[$it] == \"x\") return b; // line $it" else "line $it" }
                scenario.onActivity {
                    tab.chooseLanguage(if (code) "cpp" else "normal")
                    tab.edit(TextFieldValue(text))
                }
                rule.waitForIdle()
                val typing = sample { field.performTextInput("7") }
                val changed = "77777777$text"
                check(tab.value.text == changed)
                val scrolling = sample { scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 160f) } }
                check(scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > 0)
                Log.i("DxTiming", "$lines lines, code=$code, median us: key=$typing scroll=$scrolling")
                // Exercise a far jump and edit after the scrolling sample, outside the timed section.
                val at = changed.lastIndexOf("line $lines")
                scenario.onActivity { tab.edit(TextFieldValue(changed, TextRange(at))) }
                rule.waitForIdle()
                val layouts = mutableListOf<TextLayoutResult>()
                field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                check(layouts.first().layoutInput.text.text.endsWith("line $lines"))
                field.performTextInput("X")
                rule.waitForIdle()
                check(tab.value.text == changed.replaceRange(at, at, "X"))
                scenario.onActivity { tab.undo() }
                rule.waitForIdle()
                check(tab.value.text == changed)
            }
            scenario.onActivity { model.documents.close(tab) }
        }
    }

    /** Long texts with accents: typing at their end, moving the caret and going from one tab to another. */
    @Test fun accentsAndTabs() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: EditorViewModel
            scenario.onActivity { model = ViewModelProvider(it)[EditorViewModel::class.java] }
            for (lines in listOf(10_000, 60_000)) {
                val tabs = List(2) { n ->
                    scenario.onActivity { model.documents.create() }
                    model.documents.current.also { tab ->
                        val text = (1..lines).joinToString("\n") { "Příliš žluťoučký kůň $n $it" }
                        scenario.onActivity { tab.edit(TextFieldValue(text, TextRange(text.length))) }
                        rule.waitForIdle()
                    }
                }
                fun sample(action: (Int) -> Unit): Long = List(24) { n -> measureNanoTime { scenario.onActivity { action(n) }; rule.waitForIdle() } / 1000 }.drop(4).sorted()[10]
                val tab = tabs[1]
                val text = tab.value.text
                val typing = sample { tab.edit(TextFieldValue(tab.value.text + "ž", TextRange(tab.value.text.length + 1))) }
                check(tab.value.text == text + "ž".repeat(24))
                val moving = sample { n -> tab.edit(TextFieldValue(tab.value.text, TextRange(tab.value.text.length - n % 2))) }
                val switching = sample { n -> model.documents.current = tabs[n % 2] }
                Log.i("DxTiming", "$lines lines with accents, median us: key=$typing caret=$moving tab=$switching")
                scenario.onActivity { tabs.forEach(model.documents::close) }
                rule.waitForIdle()
            }
        }
    }
}
