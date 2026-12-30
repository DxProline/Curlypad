package com.dxproline.editor

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.IntentCompat
import android.os.Bundle
import android.os.Parcel
import android.view.contentcapture.ContentCaptureManager
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.contentcapture.ContentCaptureManager as ContentCapture
import androidx.compose.runtime.LaunchedEffect
import com.dxproline.editor.ui.editor.EditorScreen
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.theme.dark

class MainActivity : ComponentActivity() {
    private val model by viewModels<EditorViewModel>()

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        // A state that was too large for Android waits here, as long as the process lives.
        val state = if (savedInstanceState?.containsKey(KEPT) == true) kept ?: Bundle() else savedInstanceState
        kept = null
        super.onCreate(state)
        showBars()
        // After a rotation or from the list of recent apps the same request would come again.
        if (savedInstanceState == null) receive(intent)
        // The system must not read the text to look for suggestions. Android 17 ignores its own switch, so Compose is told as well.
        ContentCapture.isEnabled = false
        @Suppress("DEPRECATION") // The advised FLAG_SECURE would forbid screenshots.
        if (Build.VERSION.SDK_INT in 29..36) getSystemService(ContentCaptureManager::class.java)?.isContentCaptureEnabled = false
        setContent {
            LaunchedEffect(dark) { showBars() }
            EditorScreen(model.documents, model, model.opening, model.saving, model.message, model.conflict, model.external)
        }
    }

    /** The icons of Android must be seen in the look of the app, which need not be the one of the phone. */
    private fun showBars() {
        val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val files = when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
        model.receive(files.filter { it.scheme == "content" }.map(Uri::toString), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
    }

    override fun onStart() {
        super.onStart()
        model.visible = true
    }

    override fun onResume() {
        super.onResume()
        // The window came back as it was.
        kept = null
        // The files may have been changed while the user was in another app.
        model.checkFiles()
    }

    /**
     * Android ends an app that hands over too much, for example a window with a very long text. Such a state stays in the
     * process, so a phone that was turned while another app was in front finds it again. Only when Android ended the app
     * is the window not opened again, the tabs are kept elsewhere.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        kept = null
        if (isChangingConfigurations) return
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(outState)
            if (parcel.dataSize() > MOST_STATE) {
                kept = Bundle(outState)
                outState.clear()
                outState.putBoolean(KEPT, true)
            }
        } finally {
            parcel.recycle()
        }
    }

    override fun onStop() {
        model.visible = false
        model.flush()
        super.onStop()
    }

    private companion object {
        /** Bytes. Android has 1 MB for all that is on its way at the same time. */
        const val MOST_STATE = 200_000
        const val KEPT = "kept"
        var kept: Bundle? = null
    }
}
