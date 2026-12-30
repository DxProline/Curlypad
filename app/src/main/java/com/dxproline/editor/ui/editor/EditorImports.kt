package com.dxproline.editor.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dxproline.editor.udl.UserLanguage
import com.dxproline.editor.udl.UserLanguages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Retains the operation and its result, never a dialog callback or an Activity. Called on the UI thread. */
class EditorImports internal constructor(
    private val scope: CoroutineScope,
    private val read: suspend (String) -> Pair<String, String>?,
    private val theme: (String, String) -> String,
    private val picture: suspend (String) -> Boolean
) {
    enum class Kind { THEME, LANGUAGE, PICTURE }
    class Result(val message: String? = null, val languages: List<UserLanguage> = emptyList())

    private var waiting: Kind? = null
    var processing by mutableStateOf(false)
        private set
    var result by mutableStateOf<Result?>(null)
        private set

    fun begin(kind: Kind): Boolean {
        if (waiting != null || processing || result != null) return false
        waiting = kind
        return true
    }

    fun picked(uri: String?) {
        val kind = waiting ?: return
        waiting = null
        if (uri == null) return
        processing = true
        scope.launch {
            try {
                result = when (kind) {
                    Kind.PICTURE -> if (picture(uri)) null else Result("The picture could not be used.")
                    else -> withContext(Dispatchers.IO) {
                        val (name, text) = read(uri) ?: return@withContext Result("The file could not be read.")
                        if (kind == Kind.THEME) Result(theme(name, text))
                        else {
                            val found = UserLanguages.read(text).getOrNull()?.toList().orEmpty()
                            if (found.isEmpty()) Result("\"$name\" is not a Notepad++ language file.")
                            else Result(languages = found)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                result = Result("The import failed.")
            } finally {
                processing = false
            }
        }
    }

    /** Apply to the live draft and acknowledge in the same main-thread turn. */
    fun receive(expected: Result, apply: (Result) -> Unit) {
        if (result !== expected) return
        apply(expected)
        result = null
    }
}
