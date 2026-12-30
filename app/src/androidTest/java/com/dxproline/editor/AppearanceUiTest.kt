package com.dxproline.editor

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.data.storage.Look
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.theme.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Settings > Appearance. Run it like [EditorUiTest]. */
@OptIn(ExperimentalTestApi::class)
class AppearanceUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>

    private fun clean() {
        listOf("session", "styles").forEach { File(app.filesDir, it).deleteRecursively() }
        forgetSettings()
    }
    @Before fun start() { bePatient(); clean(); launch() }
    @After fun stop() { scenario.close(); clean(); picture = null }
    private fun launch() { scenario = ActivityScenario.launch(MainActivity::class.java); rule.waitForIdle() }
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        rule.waitForIdle()
        return result!!.getOrThrow()
    }
    private fun open() {
        rule.onNodeWithText("Settings").performScrollTo().performClick()
        rule.onNodeWithText("Appearance...").performClick()
        rule.waitForIdle()
    }
    private fun choose(text: String) { rule.onNode(hasText(text) and isSelectable()).performScrollTo().performClick(); rule.waitForIdle() }
    private fun dot(name: String) { rule.onNodeWithContentDescription(name).performScrollTo().performClick(); rule.waitForIdle() }

    @Test fun aLookChangesAtOnceAndStays() {
        val before = Panel
        open()
        choose("Ocean")
        assertNotEquals(before, Panel)
        assertEquals(IconSet.LINES, appearance.icons)
        dot("Accent color: Red")
        dot("Background: Cream")
        choose("Grid")
        val chosen = appearance
        assertEquals(Appearance(Skin.OCEAN, IconSet.LINES, 0xC62828, 0xFFF9E8, null, Backdrop.GRID, 25), chosen)
        rule.onNodeWithText("Close").performClick()
        scenario.close()
        launch()
        assertEquals(chosen, appearance)
        open()
        rule.onNodeWithText("Back to the classic look").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(Appearance(), appearance)
        assertEquals(before, Panel)
    }

    @Test fun everyLookIsDrawnInBothModes() {
        model { documents.current.chooseLanguage("cpp"); documents.current.edit(documents.current.value.copy(text = "int main() {\n\treturn 0; // end\n}\n")) }
        for (mode in listOf(Look.LIGHT, Look.DARK)) for (one in Skin.entries) for (set in IconSet.entries) {
            model { settings.look = mode; settings.skin = one; settings.icons = set }
            assertEquals(one, appearance.skin)
            rule.onNodeWithContentDescription("Save All").assertExists()
        }
        open()
        for (one in Skin.entries) choose(one.label.takeIf { it != "Classic" } ?: continue)
    }

    @Test fun aThemeOfTheTextIsChosenInTheGallery() {
        open()
        rule.waitUntil(20_000) { rule.onAllNodes(hasText("Monokai") and isSelectable()).fetchSemanticsNodes().isNotEmpty() }
        val before = CanvasColor
        choose("Monokai")
        assertEquals("Monokai", model { settings.lightTheme })
        assertNotEquals(before, CanvasColor)
        // An own background goes before the one of the theme.
        dot("Background: Mint")
        assertEquals(0xEDF8F1, CanvasColor.toArgb() and 0xFFFFFF)
        // The light letters of the theme became dark enough for it.
        assertTrue(contrast(CodeInk.toArgb() and 0xFFFFFF, 0xEDF8F1) >= 4.5)
    }
}
