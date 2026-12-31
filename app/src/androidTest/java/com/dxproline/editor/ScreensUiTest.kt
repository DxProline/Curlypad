package com.dxproline.editor

import android.content.pm.ActivityInfo
import android.util.Log
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.editor.NppMenu
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Every window with the largest letters of the phone and with the phone on its side. Run it like [EditorUiTest]. */
class ScreensUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun start() {
        bePatient(completeMenu = true)
        File(app.filesDir, "session").deleteRecursively()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
        scenario.onActivity { ViewModelProvider(it)[EditorViewModel::class.java].documents.current.edit(TextFieldValue("one two\nthree", TextRange(0, 3))) }
    }
    @After fun stop() {
        fontScale("1.0")
        scenario.close()
        forgetSettings()
    }
    /** The window is made anew. Until it is drawn, Compose has nothing to look into. */
    private fun waitForWindow() {
        rule.waitUntil(30_000) { runCatching { rule.onAllNodes(isRoot()).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false) }
        rule.waitForIdle()
    }
    private fun fontScale(scale: String) {
        instrumentation.uiAutomation.executeShellCommand("settings put system font_scale $scale").close()
        rule.waitUntil(10_000) { kotlin.math.abs(app.resources.configuration.fontScale - scale.toFloat()) < .01f }
        waitForWindow()
    }
    private fun turnAside() {
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        rule.waitUntil(10_000) {
            var done = false
            scenario.onActivity { done = it.resources.configuration.screenWidthDp > it.resources.configuration.screenHeightDp }
            done
        }
        waitForWindow()
    }

    /** Entries that open a window of the editor, not one of the system. */
    private val windows by lazy {
        val found = mutableListOf<List<String>>()
        fun walk(path: List<String>, items: List<NppMenu>): Unit = items.filterNot { it.separator }.forEach { item ->
            val here = path + item.label
            if (item.children != null) walk(here, item.children)
            else if (item.label.endsWith("...") && NppMenu.command(here) != null && item.label !in SYSTEM) found += here
        }
        walk(emptyList(), NppMenu.parse(app.resources.openRawResource(R.raw.npp_menu).bufferedReader().use { it.readText() }))
        found
    }

    private fun shown(what: SemanticsMatcher) = rule.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()

    /** Closes the window, the search or the menu. A Back that comes too early or too late would leave the app. */
    private fun closeAll() = repeat(5) {
        if (!shown(window or isPopup())) return
        // The search stays beside the text and leaves the focus where it is.
        if (shown(isDialog() or isPopup())) rule.waitUntil(10_000) {
            var behind = false
            scenario.onActivity { behind = !it.hasWindowFocus() }
            behind
        }
        pressBack()
        // The first one may only put the keyboard away.
        runCatching { rule.waitUntil(1000) { !shown(window or isPopup()) } }
        rule.waitForIdle()
    }

    /** All that can be tapped in the window must come into view, at least by scrolling. */
    private fun checkWindows(name: String) {
        val problems = mutableListOf<String>()
        for (path in windows) {
            rule.onNodeWithText(path[0]).performScrollTo().performClick()
            path.drop(1).dropLast(1).forEach { rule.onAllNodes(hasText(it) and hasClickAction()).onLast().performScrollTo().performClick() }
            val entry = rule.onAllNodes(hasText(path.last()) and hasClickAction()).onLast().performScrollTo()
            // There is no macro to save yet.
            if (SemanticsProperties.Disabled in entry.fetchSemanticsNode().config) { closeAll(); continue }
            entry.performClick()
            rule.waitForIdle()
            // Some windows count something aside before they open.
            runCatching { rule.waitUntil(10_000) { shown(window) } }
            val label = path.takeLast(2).joinToString("/")
            val inside = if (rule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()) null else hasAnyAncestor(isDialog())
            if (inside == null) {
                if (!shown(window)) problems += "$label opened nothing"
            } else {
                val all = rule.onAllNodes(inside and hasClickAction())
                for (i in all.fetchSemanticsNodes().indices) {
                    val node = all[i]
                    fun look(): SemanticsNode? {
                        runCatching { node.performScrollTo() }
                        return runCatching { node.fetchSemanticsNode() }.getOrNull()
                    }
                    fun hidden(it: SemanticsNode) = it.boundsInRoot.run { width < minOf(it.size.width, 24) || height < minOf(it.size.height, 24) * .9f }
                    // Scrolling a long list may have taken it away.
                    var seen = look() ?: continue
                    // A keyboard that is just coming moves the content to the caret.
                    repeat(4) { if (hidden(seen)) { Thread.sleep(700); rule.waitForIdle(); seen = look() ?: seen } }
                    val bounds = seen.boundsInRoot
                    if (hidden(seen))
                        problems += "$label: ${seen.config.getOrNull(SemanticsProperties.Text) ?: seen.config.getOrNull(SemanticsProperties.ContentDescription) ?: "part $i"} $bounds of ${seen.size}"
                }
            }
            closeAll()
        }
        problems.forEach { Log.w("DxScreens", "$name: $it") }
        assertTrue("$name\n" + problems.joinToString("\n"), problems.isEmpty())
        var text = ""
        scenario.onActivity { text = ViewModelProvider(it)[EditorViewModel::class.java].documents.current.value.text }
        assertEquals("one two\nthree", text)
    }

    @Test fun windowsFitThePhone() = checkWindows("portrait")
    @Test fun windowsFitWithTheLargestLetters() { fontScale("2.0"); checkWindows("largest letters") }
    @Test fun windowsFitThePhoneOnItsSide() { turnAside(); checkWindows("landscape") }
    @Test fun windowsFitOnItsSideWithTheLargestLetters() { fontScale("2.0"); turnAside(); checkWindows("landscape, largest letters") }

    private companion object {
        val window = isDialog() or hasContentDescription("Close search")
        val SYSTEM = setOf("Open...", "Open Folder as Workspace...", "Save As...", "Save a Copy As...", "Load Session...", "Save Session...", "Print...",
            "Import style theme(s)...", "Generate from files...")
    }
}
