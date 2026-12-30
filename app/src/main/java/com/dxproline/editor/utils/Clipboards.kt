package com.dxproline.editor.utils

import android.content.ClipData
import android.content.ClipboardManager

/** Kotlin sees a property here that cannot be assigned, because Android returns null for an empty clipboard. */
@Suppress("UsePropertyAccessSyntax")
fun ClipboardManager.put(clip: ClipData) = setPrimaryClip(clip)
