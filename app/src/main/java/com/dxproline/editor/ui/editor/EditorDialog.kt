package com.dxproline.editor.ui.editor

import android.annotation.SuppressLint
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/** Below this height, measured in the letters of the user, the usual window has no room for its content. */
private const val LOW = 440f

/**
 * All windows of the editor use this one in place of the one from Material, which stays the look for a phone held upright.
 * A phone on its side gets the title and the buttons in one row, so the rest of the height belongs to the content.
 */
@SuppressLint("ConfigurationScreenWidthHeight") // The size of the window would be the one of a dialog that opens another dialog.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlertDialog(onDismissRequest: () -> Unit, title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null,
                         confirmButton: @Composable () -> Unit, dismissButton: (@Composable () -> Unit)? = null) {
    val screen = LocalConfiguration.current
    if (screen.screenHeightDp / screen.fontScale >= LOW) {
        androidx.compose.material3.AlertDialog(onDismissRequest, confirmButton, dismissButton = dismissButton, title = title, text = text)
        return
    }
    BasicAlertDialog(onDismissRequest, Modifier.fillMaxWidth(.94f).widthIn(max = 720.dp).padding(vertical = 8.dp), DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = MaterialTheme.shapes.large, color = AlertDialogDefaults.containerColor, tonalElevation = AlertDialogDefaults.TonalElevation) {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 12.dp)) {
                BoxWithConstraints {
                    val most = maxWidth * .7f
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).heightIn(max = 56.dp)) {
                            CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor, LocalTextStyle provides MaterialTheme.typography.titleMedium) { title?.invoke() }
                        }
                        Row(Modifier.widthIn(max = most).horizontalScroll(rememberScrollState())) {
                            dismissButton?.invoke()
                            confirmButton()
                        }
                    }
                }
                Box(Modifier.weight(1f, fill = false).padding(end = 8.dp)) {
                    CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor, LocalTextStyle provides MaterialTheme.typography.bodyMedium) { text?.invoke() }
                }
            }
        }
    }
}

/** A message that may be longer than the screen. */
@Composable
internal fun Message(text: String) = Text(text, Modifier.verticalScroll(rememberScrollState()))
