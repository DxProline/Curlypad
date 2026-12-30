package com.dxproline.editor

import androidx.core.content.edit
import androidx.test.espresso.IdlingPolicies
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.TimeUnit

/**
 * The emulator sometimes needs half a second for a frame, mainly after an hour of tests, and the usual limit then
 * ends a test although the app has nothing to do. An endless animation is still found, only later.
 * With [completeMenu] the menus also have what a phone does not offer.
 */
internal fun bePatient(completeMenu: Boolean = false) {
    forgetSettings()
    com.dxproline.editor.ui.editor.NppMenu.complete = completeMenu
    IdlingPolicies.setMasterPolicyTimeout(4, TimeUnit.MINUTES)
    IdlingPolicies.setIdlingResourceTimeout(3, TimeUnit.MINUTES)
}

/** Every test starts with the usual settings. */
internal fun forgetSettings() = InstrumentationRegistry.getInstrumentation().targetContext
    .getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit(commit = true) { clear() }

/** Espresso waits for the focus of a window and now and then picks the wrong one. */
internal fun pressBack() {
    InstrumentationRegistry.getInstrumentation().run { sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); waitForIdleSync() }
}
