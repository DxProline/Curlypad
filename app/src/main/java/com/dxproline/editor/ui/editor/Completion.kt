package com.dxproline.editor.ui.editor

import android.content.res.AssetManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.dxproline.editor.autocomplete.CallTip
import com.dxproline.editor.autocomplete.CompletionIndex
import com.dxproline.editor.autocomplete.CompletionXml
import com.dxproline.editor.data.storage.CompletionMode
import com.dxproline.editor.ui.theme.*
import com.dxproline.editor.utils.isWordElsewhere
import com.dxproline.editor.utils.wordBefore
import com.dxproline.editor.utils.wordSuggestions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

/** The functions of languages from the folder autoCompletion of Notepad++. They are read when a language is used for the first time. */
class Dictionaries(private val assets: AssetManager?) {
    private val known = HashMap<String, CompletionIndex?>()
    private val lock = Mutex()

    suspend fun of(language: String): CompletionIndex? = lock.withLock {
        if (language !in known) known[language] = withContext(Dispatchers.IO) {
            try {
                val xml = assets?.open("autocomplete/$language.xml")?.use { it.readBytes().decodeToString() }
                xml?.let { CompletionXml.read(it, language).getOrNull()?.firstOrNull() }?.let(::CompletionIndex)
            } catch (_: IOException) {
                null
            }
        }
        known[language]
    }
}

/** The list of words and the hint with parameters, as AutoCompletion.cpp and FunctionCallTip.cpp in Notepad++. */
@Stable
internal class Completion {
    enum class Asked { TYPING, FUNCTION, WORD }
    private var reason by mutableStateOf<Asked?>(null)
    /** Null while no list is wanted. */
    var asked: Asked?
        get() = reason
        set(value) {
            reason = value
            if (value == null) words = emptyList()
        }
    private var list by mutableStateOf(emptyList<Offer>())
    var words: List<Offer>
        get() = list
        set(value) {
            if (value.isEmpty() && list.isEmpty()) return
            list = value
            selected = 0
            chosen = false
        }
    var selected by mutableIntStateOf(0)
    /** The user moved to the word with the arrows. */
    var chosen by mutableStateOf(false)
    /** The words are in a strip above the keyboard of the phone. A real keyboard gets the list at the caret. */
    var strip by mutableStateOf(false)
    /** Writes an offered word. Set by the editor. */
    var take: (Offer) -> Unit = {}
    /** The text and the caret after the last taken word. Backspace right after it brings back what was typed. */
    var taken: Pair<String, Int>? = null

    /** The word that Enter takes, unless it no longer continues what is before the caret. */
    fun forEnter(text: String, caret: Int, always: Boolean): Offer? =
        words.getOrNull(selected)?.takeIf { (always || chosen) && it.from <= caret && (it.from < caret || reason != Asked.TYPING) && it.word.startsWith(text.substring(it.from, caret), ignoreCase = true) }
    var hint by mutableStateOf(false)
    /** Which of several functions with the same name is shown. */
    var overload by mutableIntStateOf(0)
    var index by mutableStateOf<CompletionIndex?>(null)

    fun close() {
        asked = null
        hint = false
        taken = null
    }
    fun showHint(which: Int = 0, command: Boolean = false) {
        overload = which
        hint = true
        commanded = command
    }
    /** The hint was asked for in the menu. The keyboard, which made room for the menu, may be gone only after that. */
    private var commanded = false
    fun keyboardGone() {
        val keep = hint && commanded
        close()
        hint = keep
    }
}

/** An offered word that replaces the text from [from] to the caret. */
internal class Offer(val word: String, val from: Int)

internal fun offers(text: String, caret: Int, asked: Completion.Asked, mode: CompletionMode, index: CompletionIndex?): List<Offer> {
    // A word that is already complete needs no list, Enter after it is a new line.
    if (asked == Completion.Asked.TYPING && (isWordElsewhere(text, caret) ||
        index != null && index.suggest(text, caret, limit = 100).let { it.from < caret && it.words.any { word -> word.name == text.substring(it.from, caret) } })) return emptyList()
    val words = if (asked == Completion.Asked.FUNCTION || asked == Completion.Asked.TYPING && mode == CompletionMode.FUNCTIONS) emptyList()
        else wordSuggestions(text, caret).map { Offer(it, caret - wordBefore(text, caret).length) }
    if (index == null || asked == Completion.Asked.WORD || asked == Completion.Asked.TYPING && mode == CompletionMode.WORDS) return words
    val found = index.suggest(text, caret, limit = 100)
    // Asked without any letter, Notepad++ offers everything.
    val known = if (found.from == caret && asked == Completion.Asked.FUNCTION) index.prefix("", 1000) else found.words
    val typed = text.substring(found.from, caret)
    return (known.map { Offer(it.name, found.from) }.filter { asked == Completion.Asked.FUNCTION || it.word != typed } + words)
        .distinctBy { it.word }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Offer::word))
}

private const val NEAR = 20_000

/** The words written last come first, a strip has room for three. */
internal fun nearest(words: List<Offer>, text: String): List<Offer> {
    val from = words.firstOrNull()?.from ?: return words
    val before = text.substring(maxOf(0, from - NEAR), from)
    return words.map { it to before.lastIndexOf(it.word) }.sortedByDescending { it.second }.take(3).map { it.first }
}

/** The offered words right above the keyboard, where they cover no text. */
@Composable
internal fun SuggestionStrip(state: Completion, enter: Boolean, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().background(Panel).semantics { contentDescription = "Suggestions" }, verticalAlignment = Alignment.CenterVertically) {
        state.words.take(3).forEachIndexed { i, offer ->
            val selected = i == state.selected
            Row(Modifier.weight(1f).fillMaxHeight().background(if (selected) PressedEdge else Panel).clickable(role = Role.Button) { state.take(offer) }.padding(horizontal = 8.dp),
                Arrangement.Center, Alignment.CenterVertically) {
                Text(offer.word, Modifier.weight(1f, fill = false), color = if (selected) EdgeInk else Ink, fontSize = 15.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                if (selected && (enter || state.chosen)) Text(" ↵", color = EdgeInk, fontSize = 18.sp)
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Border))
        }
        Box(Modifier.width(44.dp).fillMaxHeight().clickable(role = Role.Button) { state.close() }.semantics { contentDescription = "Close suggestions" }, Alignment.Center) {
            Text("×", color = Ink, fontSize = 20.sp)
        }
    }
}

/** Which function the caret is in. The arrows go through functions with the same name. */
@Composable
internal fun ParameterHint(tip: CallTip, state: Completion, caret: Rect, viewport: Rect) {
    val at = Math.floorMod(state.overload, tip.hints.size)
    val hint = tip.hints[at]
    val position = remember(caret, viewport) {
        object : PopupPositionProvider {
            // Compose hands over the direction as well. Studio calls it unused and the note about it needless.
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, @Suppress("unused", "RedundantSuppression") layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val x = (anchorBounds.left + caret.left.roundToInt()).coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width))
                val above = anchorBounds.top + caret.top.roundToInt() - popupContentSize.height
                // The list of words is under the line, so this stays above it as long as there is room.
                return IntOffset(x, if (above >= viewport.top) above else anchorBounds.top + caret.bottom.roundToInt())
            }
        }
    }
    Popup(position, properties = PopupProperties(focusable = false)) {
        Row(Modifier.shadow(3.dp).background(Panel).border(1.dp, Border).widthIn(max = 360.dp).semantics { contentDescription = "Parameters" }, verticalAlignment = Alignment.CenterVertically) {
            if (tip.hints.size > 1) {
                @Composable fun arrow(sign: String, name: String, step: Int) = Box(Modifier.size(34.dp).clickable(role = Role.Button, onClickLabel = name) { state.overload = at + step }
                    .semantics { contentDescription = name }, Alignment.Center) { Text(sign, color = Accent, fontSize = 13.sp) }
                arrow("▲", "Previous hint", -1)
                Text("${at + 1} of ${tip.hints.size}", color = Ink, fontSize = 12.sp)
                arrow("▼", "Next hint", 1)
            }
            Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                Text(buildAnnotatedString {
                    if (hint.signature.returnType.isNotEmpty()) append(hint.signature.returnType + " ")
                    append(tip.function + " (")
                    hint.signature.parameters.forEachIndexed { i, parameter ->
                        if (i > 0) append(", ")
                        if (i == tip.parameter && hint.active != null) withStyle(SpanStyle(Accent, fontWeight = FontWeight.Bold)) { append(parameter) } else append(parameter)
                    }
                    append(")")
                }, color = Ink, fontSize = 13.sp, lineHeight = 17.sp)
                val about = hint.signature.description.trim()
                if (about.isNotEmpty()) Text(about, Modifier.padding(top = 2.dp), color = SoftInk, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 6)
            }
        }
    }
}
internal val StripHeight = 40.dp
