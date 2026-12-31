package com.dxproline.editor.ui.editor

import android.annotation.SuppressLint
import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/** Below this height, measured in the letters of the user, the usual window has no room for its content. */
private const val LOW = 440f

/** The space above the keyboard. On its side a phone has little of it, so there it goes up to the edge of the screen. */
@OptIn(ExperimentalLayoutApi::class)
private fun Modifier.aboveKeyboard() = composed {
    if (WindowInsets.isImeVisible) windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
    else safeDrawingPadding().padding(vertical = 8.dp)
}

/** Before Android 11 the keyboard is no part of the insets, so there the system itself makes room for it. */
private val systemMakesRoom = Build.VERSION.SDK_INT < Build.VERSION_CODES.R

/** What a window holds. When the keyboard leaves only a strip of it, all of it moves in that strip. Lists in it still need an end. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Content(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val typing = WindowInsets.isImeVisible
    val scroll = rememberScrollState()
    val least = 240.dp * LocalConfiguration.current.fontScale
    BoxWithConstraints(modifier) {
        Box(if (typing) Modifier.verticalScroll(scroll).heightIn(max = maxOf(maxHeight, least)) else Modifier) { content() }
    }
}

/**
 * All windows of the editor use this one in place of the one from Material, which stays the look for a phone held upright.
 * A phone on its side gets the title and the buttons in one row, so the rest of the height belongs to the content.
 */
@SuppressLint("ConfigurationScreenWidthHeight") // The size of the window would be the one of a dialog that opens another dialog.
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AlertDialog(onDismissRequest: () -> Unit, title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null,
                         confirmButton: @Composable () -> Unit, dismissButton: (@Composable () -> Unit)? = null) {
    val screen = LocalConfiguration.current
    if (screen.screenHeightDp / screen.fontScale >= LOW) {
        androidx.compose.material3.AlertDialog(onDismissRequest, confirmButton, Modifier.safeDrawingPadding(), dismissButton = dismissButton, title = title, text = text?.let { { Content(content = it) } },
            properties = DialogProperties(decorFitsSystemWindows = systemMakesRoom))
        return
    }
    BasicAlertDialog(onDismissRequest, Modifier.aboveKeyboard().fillMaxWidth(.94f).widthIn(max = 720.dp),
        DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = systemMakesRoom)) {
        Surface(shape = MaterialTheme.shapes.large, color = AlertDialogDefaults.containerColor, tonalElevation = AlertDialogDefaults.TonalElevation) {
            val typing = WindowInsets.isImeVisible
            Column(if (typing) Modifier.padding(start = 16.dp, end = 8.dp) else Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 12.dp)) {
                BoxWithConstraints {
                    val most = maxWidth * .7f
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).heightIn(max = if (typing) 48.dp else 56.dp)) {
                            CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor, LocalTextStyle provides MaterialTheme.typography.titleMedium) { title?.invoke() }
                        }
                        Row(Modifier.widthIn(max = most).horizontalScroll(rememberScrollState())) {
                            dismissButton?.invoke()
                            confirmButton()
                        }
                    }
                }
                Content(Modifier.weight(1f, fill = false).padding(end = 8.dp)) {
                    CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor, LocalTextStyle provides MaterialTheme.typography.bodyMedium) { text?.invoke() }
                }
            }
        }
    }
}

/** A message that may be longer than the screen. */
@Composable
internal fun Message(text: String) = Text(text, Modifier.verticalScroll(rememberScrollState()))
