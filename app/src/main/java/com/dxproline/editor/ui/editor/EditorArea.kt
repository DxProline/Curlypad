package com.dxproline.editor.ui.editor

import com.dxproline.editor.utils.put
import com.dxproline.editor.utils.sameObject
import kotlin.time.Duration.Companion.milliseconds
import androidx.activity.compose.BackHandler
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isAltPressed as isAltHeld
import androidx.compose.ui.input.pointer.isCtrlPressed as isCtrlHeld
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import com.dxproline.editor.columns.ColumnEditor
import com.dxproline.editor.columns.Cursor
import com.dxproline.editor.columns.Move
import com.dxproline.editor.columns.Multiple
import com.dxproline.editor.columns.Rectangle
import com.dxproline.editor.columns.Targets
import com.dxproline.editor.autocomplete.CallTip
import com.dxproline.editor.lines.EditContext
import com.dxproline.editor.macro.MacroText
import com.dxproline.editor.macro.Sci
import com.dxproline.editor.macro.Step
import com.dxproline.editor.editor.Folding
import com.dxproline.editor.editor.Marks
import com.dxproline.editor.editor.SearchState
import android.view.View
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.syntax.Token
import com.dxproline.editor.data.storage.Settings
import com.dxproline.editor.ui.theme.*
import com.dxproline.editor.utils.wordBefore
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Android maps Courier New, the Notepad++ default, to this family. */
internal val EditorFont by lazy {
    FontFamily(android.graphics.Typeface.create("courier new", android.graphics.Typeface.NORMAL))
}

/** Widest line that Compose can lay out, in pixels. Documents with a longer one are wrapped. */
private const val MAX_WIDTH = 200_000

/** The same mapping is used by the text field, margin, caret, selection and suggestions. */
private class TextRows(
    val layout: TextLayoutResult, val slice: TextSlice, val index: LineIndex, val origin: Int, val folding: Folding,
) {
    val text = layout.layoutInput.text.text
    fun caret(offset: Int) = layout.getCursorRect(slice.originalToTransformed(offset))

    /** Position closest to [left] in the row that starts at [start]. */
    fun offsetAt(start: Int, left: Float): Int {
        val row = layout.getLineForOffset(slice.originalToTransformed(start))
        return slice.transformedToOriginal(layout.getOffsetForPosition(Offset(left, (layout.getLineTop(row) + layout.getLineBottom(row)) / 2)))
    }

    inline fun visible(scroll: ScrollState, draw: (line: Int, row: Int, first: Boolean) -> Unit) {
        val top = (scroll.value - origin).toFloat()
        val last = layout.getLineForVerticalPosition(top + scroll.viewportSize)
        for (row in layout.getLineForVerticalPosition(top)..last) {
            val start = slice.transformedToOriginal(layout.getLineStart(row))
            val line = index.lineAt(start)
            draw(line, row, start == index.starts[line])
        }
    }
}

/** Line numbers, change markers and the text itself. */
@Composable
internal fun EditorArea(
    doc: Document, index: LineIndex, vertical: ScrollState, horizontal: ScrollState, fontSize: Int, indentGuides: Boolean,
    overtype: Boolean, reveal: Int, focus: FocusRequester, command: (String) -> Unit, tooLarge: () -> Unit,
    modifier: Modifier = Modifier, styled: List<Pair<Color, Marks>> = emptyList(), settings: Settings = Settings(), completion: Completion = remember { Completion() }, macros: Macros = remember { Macros() },
    /** The caret of a clone while the other view is used. */ aside: TextRange? = null, active: Boolean = true, scroll: PaneScroll? = null, focusChanged: (Boolean) -> Unit = {}, lineTapped: (Int) -> Unit = {},
) {
    val tabSize = settings.tabSize
    val value = if (aside == null) doc.value else TextFieldValue(doc.value.text, aside)
    // Android would send the whole text to the autofill service with every key. That is nobody's business
    // and a text over half a megabyte ends the app, because it does not fit into one message.
    val view = LocalView.current
    SideEffect { view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS }
    val style = TextStyle(fontFamily = EditorFont, fontSize = fontSize.sp, lineHeight = (fontSize + 8).sp, color = CodeInk,
        textDirection = if (doc.rightToLeft) TextDirection.Rtl else TextDirection.Unspecified,
        textAlign = if (doc.rightToLeft) TextAlign.Right else TextAlign.Unspecified,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
    val measurer = rememberTextMeasurer(cacheSize = 128)
    val density = LocalDensity.current
    val charWidth = remember(style, measurer, density) { measurer.measure("0000", style).size.width / 4f }
    // Android rounds the width of a letter to whole pixels, but not that of a stretched one.
    val stretch = remember(style, measurer, density) {
        val wide = measurer.measure("$TAB", style.copy(textGeometricTransform = TextGeometricTransform(scaleX = 8f))).size.width
        if (wide > 0) charWidth * 8 / wide else 1f
    }
    var result by remember { mutableStateOf<TextLayoutResult?>(null) }
    val rowHeight = remember(style, measurer, density) {
        val sample = measurer.measure("0\n0", style)
        (sample.getLineTop(1) - sample.getLineTop(0)).roundToInt().coerceAtLeast(1)
    }
    var focused by remember { mutableStateOf(false) }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    // A known width saves Android from measuring every line of the document just to find the longest one.
    // One more, because the CR of a Windows line ending is as wide as a letter. It would wrap under the longest line.
    val textWidth = (index.widest + 1) * charWidth
    // A text from right to left has to know the right edge, so it is wrapped too.
    val wrap = textWidth > MAX_WIDTH || settings.wordWrap || doc.rightToLeft
    val signs = Signs(settings.showSpaces, settings.showLineEnds, settings.showNonPrinting, settings.showControls, settings.showWrapSymbol)

    val system = LocalTextToolbar.current
    val run by rememberUpdatedState(command)
    // The buttons of Android know only the main selection.
    val toolbar = remember(system, doc.id) {
        object : TextToolbar by system {
            override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
                fun own(name: String, usual: (() -> Unit)?): (() -> Unit)? = usual?.let { { if (doc.targets != null || macros.recording) { run(name); hide() } else it() } }
                system.showMenu(rect, own("Copy", onCopyRequested), own("Paste", onPasteRequested), own("Cut", onCutRequested), onSelectAllRequested)
            }
        }
    }
    val engine = remember(index, tabSize) { ColumnEditor(index.text, tabSize) }
    val nowWidth by rememberUpdatedState(charWidth)
    val nowTab by rememberUpdatedState(tabSize)

    val sync = remember(doc.id) { FieldSync(value) }
    SideEffect { sync.seen = value }
    val dropped = remember(doc.id) { arrayOfNulls<TextFieldValue>(1) }

    DisposableEffect(doc.id) { onDispose(completion::close) }
    // A list left open while the suggestions are switched off would go on with every letter.
    LaunchedEffect(settings.suggestions, completion) { if (!settings.suggestions && completion.asked == Completion.Asked.TYPING) completion.asked = null }
    // The words belong to one caret.
    LaunchedEffect(doc.targets != null, completion) { if (doc.targets != null) completion.close() }
    val words = completion.words
    LaunchedEffect(completion, doc.id, completion.asked, value.text, value.selection, completion.index, completion.strip) {
        val asked = completion.asked
        val found = if (asked == null || !value.selection.collapsed) emptyList()
        else withContext(Dispatchers.Default) {
            offers(value.text, value.selection.end, asked, settings.completion, completion.index).let { if (completion.strip) nearest(it, value.text) else it }
        }
        // Asked for by the command, a single word is written at once.
        if (asked == Completion.Asked.WORD && found.size == 1 && doc.value.text == value.text && doc.value.selection == value.selection) {
            val before = doc.value
            doc.complete(found[0].word, found[0].from)
            macros.typed(before.text, before.selection.min, before.selection.max, doc.value.text, doc.value.selection.end)
        }
        if (found.size <= 1 && asked == Completion.Asked.WORD || found.isEmpty() && asked == Completion.Asked.FUNCTION && completion.index != null) completion.asked = null
        else if (completion.asked != null) completion.words = found
    }
    val tip by produceState<CallTip?>(null, doc.id, completion.hint, value.text, value.selection, completion.index) {
        val index = completion.index
        this.value = if (!completion.hint || index == null) null
        else withContext(Dispatchers.Default) { index.hint(value.text, value.selection.end) }.also { if (it == null) completion.hint = false }
    }
    fun accept(offer: Offer) {
        val before = doc.value
        doc.complete(offer.word, offer.from)
        macros.typed(before.text, before.selection.min, before.selection.max, doc.value.text, doc.value.selection.end)
        completion.asked = null
        completion.taken = if (doc.value.text != before.text) doc.value.text to doc.value.selection.end else null
    }
    SideEffect { completion.take = ::accept }
    /** Backspace right after a taken word: what was typed comes back. */
    fun takeBack(): Boolean {
        val (text, at) = completion.taken ?: return false
        completion.taken = null
        if (macros.recording || doc.targets != null || doc.value.selection != TextRange(at) || doc.value.text != text || !doc.canUndo) return false
        doc.undo()
        completion.asked = null
        return true
    }
    val realKeys = remember { BooleanArray(1) }
    /** The last letter came from a real keyboard. */
    var keys by remember { mutableStateOf(false) }
    @OptIn(ExperimentalLayoutApi::class) val ime = WindowInsets.isImeVisible
    LaunchedEffect(ime, completion) { if (!ime) completion.keyboardGone() }
    LaunchedEffect(ime, keys, completion) { completion.strip = ime && !keys }
    BackHandler(words.isNotEmpty() || tip != null) { completion.close() }
    val moving = remember(doc.id) { arrayOfNulls<MacroText>(1) }
    val context = LocalContext.current
    fun putClip(text: String) = try {
        context.getSystemService(android.content.ClipboardManager::class.java).put(android.content.ClipData.newPlainText("text", text))
    } catch (_: RuntimeException) {
        // More than the clipboard can hold. The text is not lost, Undo brings it back.
    }
    /** While a macro is recorded, the keys do exactly what playing it back will do. */
    fun textKey(event: KeyEvent, down: Boolean, page: Int): Boolean {
        val own = EditorKeys.message(event)
        // A key without its usual meaning does nothing.
        if (own == 0) return true
        val message = own ?: (if (macros.recording) macroKey(event) else null) ?: return false
        if (doc.targets != null) return own != null
        if (own != null && doc.readOnly && !EditorKeys.moves(message)) return true
        if (down) {
            val now = doc.value
            val text = moving[0]?.takeIf { sameObject(it.text, now.text) && it.anchor == now.selection.start && it.caret == now.selection.end }
                ?: MacroText(now.text, now.selection.start, now.selection.end, EditContext(doc.language, doc.defaultNewline, tabSize, settings.indentWithTabs), page = page)
            if (message == Sci.TAB) {
                // A keyboard of a phone also sends it, the text field then takes it as a letter.
                if (!text.severalLines()) return false
                command(NppMenu.EDIT + "Indent/Increase Line Indent")
                return true
            }
            macros.record(Step.Editor(message, 0, 0))
            text.send(message)
            if (text.clipChanged) putClip(text.clip)
            doc.edit(TextFieldValue(text.text, TextRange(text.anchor, text.caret)))
            moving[0] = text
            completion.asked = null
        }
        return true
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val area = maxHeight
        val wide = maxWidth >= WideLayout
        val changed = doc.changes
        val saved = doc.savedChanges
        val lines = index.lines
        val digits = with(density) { (lines.toString().length * charWidth).toDp() } + 8.dp
        val marks = if (wide) 24.dp else 13.dp
        val foldable = foldKind(doc.language) != null
        val folds = if (foldable) 16.dp else 0.dp
        val margin = maxOf(if (wide) 58.dp else 30.dp, digits) + marks + folds
        val room = with(density) { (maxWidth - margin).toPx() }
        val fitting = ((room / charWidth).toInt() - 1).coerceAtLeast(1)
        val columns = if (wrap) fitting else 0
        doc.viewColumns = fitting
        val folding = remember(doc.id, index, value.selection, doc.foldingVersion) { doc.currentFolding() }
        val rowsBefore = remember(doc.id) { arrayOfNulls<DisplayRows>(1) }
        val display = remember(index, columns, folding.hidden, tabSize, signs) { DisplayRows(index, columns, folding.hidden, tabSize, signs, rowsBefore[0]).also { rowsBefore[0] = it } }
        var targetColumn by remember(display) { mutableIntStateOf(-1) }
        var targetLeft by remember(display) { mutableFloatStateOf(0f) }
        var lastTarget by remember(display) { mutableIntStateOf(-1) }
        val height = constraints.maxHeight
        val geometry = remember(display.size, rowHeight, height) { ScrollGeometry(display.size, rowHeight, height) }
        val range by remember(display, vertical, geometry) {
            derivedStateOf { display.window(geometry.logical(vertical.value), height, rowHeight) }
        }
        if (scroll != null) SideEffect { scroll.geometry = geometry; scroll.letter = charWidth }
        val slice = remember(display, range) { display.slice(range) }
        val origin by remember(geometry, range, vertical) {
            derivedStateOf { geometry.origin(range.first, vertical.value) }
        }
        // The thickness Android gives to bold letters of a font without them.
        val stroke = with(density) { style.fontSize.toPx() } / 28
        val (states, tokens) = rememberTokens(doc, index, slice)
        val transformation = remember(slice, tokens, stroke, dark, appearance, tabSize, stretch, signs) {
            // Em is the size of the letters, so it follows also the size set in Android.
            slice.transform(tokens, stroke, tabSize, stretch, signs)
        }
        val painter = remember(slice, signs, style, measurer, dark, appearance) { SignPainter(slice, index, signs, measurer, style) }
        val fills = remember(slice, tokens, dark) {
            Fills(slice, tokens.mapNotNull { t -> (if (dark) t.style.darkBackground else t.style.background)?.let { Fill(t.start, t.end, Color(0xFF000000 or it.toLong())) } })
        }
        // The same word elsewhere on the screen, as Smart Highlighting in Notepad++.
        val word = value.selection.let { s ->
            if (settings.smartHighlighting && s.length in 1..200 && SearchState.isWholeWord(value.text, s.min, s.max)) value.text.substring(s.min, s.max) else null
        }
        val same = remember(slice, word, dark) { Fills(slice, if (word == null) emptyList() else occurrences(index.text, slice.start, slice.end, word)) }
        val marked = styled.map { (color, places) ->
            places.follow(index.text)
            remember(slice, places, color) {
                Fills(slice, buildList {
                    for (i in places.firstAfter(slice.start) until places.size) {
                        if (places.starts[i] >= slice.end) break
                        if (places.starts[i] < places.ends[i]) add(Fill(places.starts[i], places.ends[i], color))
                    }
                })
            }
        }
        // Blocks are looked for again after a pause in typing. Until then the known ones move with the text.
        LaunchedEffect(doc.id, doc.language, index, states?.complete, states?.lexer) {
            if (!foldable) {
                if (doc.folding.size > 0) doc.fold(Folding(index.text, "", IntArray(0), IntArray(0), IntArray(0), cuts = doc.currentFolding().cuts))
            } else if (states?.complete == true) {
                if (doc.folding.size > 0 && doc.folding.language == doc.language) delay(300.milliseconds)
                val found = withContext(Dispatchers.Default) { findFolds(index, doc.language, states) } ?: return@LaunchedEffect
                if (doc.value.text == index.text) doc.fold(found.keep(doc.currentFolding()))
            }
        }
        // The brace at the caret and its partner. Notepad++ makes the signs red, a red place behind them is easier to see on a phone.
        var braces by remember(index, value.selection) { mutableStateOf(emptyList<Int>()) }
        LaunchedEffect(index, value.selection, states) {
            val at = value.selection.takeIf { it.collapsed }?.let { braceAt(index.text, it.end) }
            if (at != null) braces = withContext(Dispatchers.Default) { matchingBrace(index, states, at, BRACE_LIMIT)?.let { listOf(minOf(at, it), maxOf(at, it)) } ?: emptyList() }
        }
        val paired = remember(slice, braces, dark) { Fills(slice, braces.map { Fill(it, it + 1, BraceFill) }) }
        fun matching() = result?.takeIf { it.layoutInput.text.length == slice.length }?.let { TextRows(it, slice, index, origin, folding) }
        val rows = matching()
        // While this function runs after a key press, the layout of the new text does not exist yet and rows is null.
        // The layout comes later in the same frame, so everything that is drawn must ask for it only when drawing.
        // Otherwise, the numbers, the change markers and the current line disappear for one frame with every key.
        val last = remember(doc.id) { arrayOfNulls<TextRows>(1) }
        fun drawn() = matching()?.also { last[0] = it } ?: last[0]

        // Find and Go To can jump outside the current layout. Move the window first, then use
        // the actual glyph position for horizontal scrolling. Manual scrolling never moves the caret.
        val cursor = value.selection.end
        // A tab the user comes back to keeps its place, even when the caret is elsewhere.
        // A search result can open its tab and ask for the caret at once, that is not a mere return.
        val answered = remember { intArrayOf(reveal) }
        val arrival = remember(doc.id, doc.sessionScroll) { arrayOf(if (reveal == answered[0]) Triple(reveal, cursor, index.text) else null) }
        SideEffect { answered[0] = reveal }
        fun arriving(): Boolean {
            val (shown, at, text) = arrival[0] ?: return false
            if (shown == reveal && at == cursor && sameObject(text, index.text)) return true
            arrival[0] = null
            return false
        }
        /** Scrolling goes only as far as the last layout, so a longer document must be laid out first. */
        suspend fun scrollRows(y: Int) {
            withTimeoutOrNull(1.seconds) { snapshotFlow { vertical.maxValue }.first { it == geometry.extent - height } }
            vertical.scrollTo(geometry.physical(y))
        }
        // Folding changes the rows but not the place of the caret, so it must not bring the view back to it.
        val spot = Spot(doc.id, reveal, cursor, columns, index)
        val followed = remember { arrayOfNulls<Spot>(2) }
        LaunchedEffect(doc.id, reveal, cursor, display) {
            if (active && display.virtual && !arriving() && followed[0] != spot) {
                val y = display.rowAt(cursor) * rowHeight
                val top = geometry.logical(vertical.value)
                if (y < top || y + rowHeight > top + height) scrollRows(y - height / 2)
            }
            followed[0] = spot
        }
        // The keyboard must not cover a visible caret, but it must not pull back a view scrolled elsewhere.
        val previous = remember(doc.id) { arrayOf(geometry) }
        val zoomedFrom = remember(doc.id, rowHeight) {
            val old = previous[0]
            if (old.rowHeight == rowHeight) -1 else Snapshot.withoutReadObservation { old.logical(vertical.value) / old.rowHeight }
        }
        LaunchedEffect(doc.id, height) {
            val before = previous[0].viewport
            if (display.virtual && height < before) {
                val y = display.rowAt(cursor) * rowHeight
                val top = geometry.logical(vertical.value)
                if (y >= top && y + rowHeight <= top + before && y + rowHeight > top + height) scrollRows(y - height / 2)
            }
        }
        // The same line stays on top when blocks above it are folded.
        val shown = remember(doc.id) { arrayOf(display) }
        val foldedFrom = remember(doc.id, display) {
            val old = shown[0]
            if (old.index !== index || old.wrapColumns == columns && old.hidden == display.hidden) -1
            else Snapshot.withoutReadObservation { old.start((previous[0].logical(vertical.value) / rowHeight).coerceIn(0, old.size - 1)) }
        }
        LaunchedEffect(doc.id, display) {
            shown[0] = display
            if (foldedFrom >= 0) {
                val row = display.rowAt(foldedFrom)
                if (row != geometry.logical(vertical.value) / rowHeight) scrollRows(row * rowHeight)
            }
        }
        // Wrapped lines have other rows in another width, so the first one is found again by its text.
        val shownNow by rememberUpdatedState(display to geometry)
        LaunchedEffect(doc.id, doc.sessionScroll) {
            if (columns > 0 && doc.top > 0 && doc.top <= index.text.length) scrollRows(display.rowAt(doc.top) * rowHeight)
            snapshotFlow { shownNow.let { (rows, place) -> rows.start((place.logical(vertical.value) / place.rowHeight).coerceIn(0, rows.size - 1)) } }
                .collect { doc.top = it }
        }
        // The same line stays on top when the size of the letters changes.
        LaunchedEffect(doc.id, rowHeight) { if (display.virtual && zoomedFrom >= 0) scrollRows(zoomedFrom * rowHeight) }
        LaunchedEffect(geometry) { previous[0] = geometry }
        // Once for every move of the caret. Another layout alone, for example after scrolling, must not move the view.
        val latest by rememberUpdatedState(rows)
        LaunchedEffect(doc.id, reveal, cursor, display) {
            if (!active || arriving() || followed[1] == spot) {
                followed[1] = spot
                return@LaunchedEffect
            }
            val current = snapshotFlow { latest }.first { it != null && it.index === index && cursor in it.slice.start..it.slice.end }!!
            val origin = current.origin
            val caret = current.caret(cursor).translate(0f, origin.toFloat())
            if (!display.virtual && (caret.top < vertical.value || caret.bottom > vertical.value + height))
                vertical.scrollTo((caret.center.y - height / 2).roundToInt().coerceAtLeast(0))
            val width = horizontal.viewportSize
            if (!wrap && width > 0 && (caret.left < horizontal.value || caret.left > horizontal.value + width))
                horizontal.scrollTo((caret.left - width / 2).roundToInt().coerceAtLeast(0))
            followed[1] = spot
        }
        Row(Modifier.fillMaxSize().onGloballyPositioned { viewport = it.boundsInWindow() }) {
            // The margin stays in place and draws only the visible lines, so its size does not grow with the file.
            Canvas(Modifier.width(margin).fillMaxHeight().clipToBounds()
                .scrollable(vertical, Orientation.Vertical, reverseDirection = true)
                // The whole margin of the header line, a sign alone would be too small for a finger.
                .pointerInput(doc.id, foldable, margin) {
                    detectTapGestures { place ->
                        val current = last[0] ?: return@detectTapGestures
                        val y = place.y + vertical.value - current.origin
                        val row = current.layout.getLineForVerticalPosition(y)
                        // Below the last line is nothing to fold.
                        if (y > current.layout.getLineBottom(row)) return@detectTapGestures
                        val line = current.index.lineAt(current.slice.transformedToOriginal(current.layout.getLineStart(row)))
                        val blocks = doc.currentFolding()
                        if (current.index.text != blocks.text) return@detectTapGestures
                        val block = blocks.at(current.index.end(line))
                        val cut = blocks.cutAt(current.index.end(line))
                        val above = if (line > 0) blocks.cuts.to.indexOf(current.index.end(line - 1)) else -1
                        // The numbers stand for the margin of bookmarks, which would be too narrow for a finger.
                        val beside = place.x > size.width - (marks + folds).toPx()
                        when {
                            beside && cut >= 0 -> doc.fold(blocks.show(cut))
                            beside && above >= 0 && block < 0 -> doc.fold(blocks.show(above))
                            beside && block >= 0 -> doc.fold(blocks.toggle(block))
                            else -> lineTapped(line)
                        }
                    }
                }
                .semantics { contentDescription = "Line numbers" }) {
                val folder = size.width - folds.toPx()
                val numbers = folder - marks.toPx()
                drawRect(NumberMargin)
                drawRect(BookmarkMargin, Offset(numbers, 0f), Size(size.width - numbers, size.height))
                val current = drawn() ?: return@Canvas
                val bar = 3.dp.toPx()
                val cuts = current.folding.cuts
                current.visible(vertical) { line, row, first ->
                    val top = current.layout.getLineTop(row) + (current.origin - vertical.value)
                    val height = current.layout.getLineBottom(row) - current.layout.getLineTop(row)
                    if (first) {
                        val number = measurer.measure((line + 1).toString(), style.copy(color = MarginInk))
                        drawText(number, topLeft = Offset(numbers - 4.dp.toPx() - number.size.width, top))
                    }
                    val color = if (line in changed) ChangedLine else if (line in saved) SavedLine else null
                    if (color != null) drawRect(color, Offset(folder - bar, top), Size(bar, height))
                    val place = (numbers + folder - bar) / 2
                    if (first && line in doc.bookmarks) {
                        val radius = minOf((folder - bar - numbers) / 2, height / 3)
                        drawCircle(BookmarkInk, radius, Offset(place, top + height / 2))
                        drawCircle(Color.White.copy(alpha = .6f), radius / 3, Offset(place - radius / 3, top + height / 2 - radius / 3))
                    }
                    if (!cuts.isEmpty) {
                        val wing = minOf((folder - bar - numbers) / 2, height / 4)
                        // As on the desktop, a triangle above and one below the hidden lines.
                        if (current.folding.cutAt(current.index.end(line)) >= 0) triangle(place, top + height, wing, -1)
                        if (first && line > 0 && current.index.end(line - 1) in cuts.to.asList()) triangle(place, top, wing, 1)
                    }
                }
                if (foldable) drawFolds(current, vertical, folder)
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val width = maxWidth
                BackdropLayer(Modifier.fillMaxSize())
                // What depends on the scroll position lies under the text in a layer of its own. In the text field it
                // would make Android draw the whole document again with every movement.
                Canvas(Modifier.fillMaxSize().graphicsLayer { clip = true }) {
                    val current = drawn() ?: return@Canvas
                    translate(-(if (wrap) 0 else horizontal.value).toFloat(), (current.origin - vertical.value).toFloat()) {
                        drawBackground(current, value.selection, fills, marked + same + paired, vertical, focused, if (indentGuides && !doc.rightToLeft) charWidth else 0f, tabSize)
                        if (signs.any && current.slice === slice) current.visible(vertical) { _, row, _ -> painter.draw(this, current.layout, row) }
                        if (!current.slice.hidden.isEmpty) current.visible(vertical) { line, row, _ ->
                            val block = current.folding.at(current.index.end(line))
                            // Only under the last row of a wrapped header.
                            if (block >= 0 && current.folding.isClosed(block) &&
                                current.slice.transformedToOriginal(current.layout.getLineEnd(row, visibleEnd = true)) == current.folding.from[block]) {
                                val bottom = current.layout.getLineBottom(row) - 0.5.dp.toPx()
                                drawLine(FoldInk, Offset(0f, bottom), Offset(horizontal.value + size.width, bottom), 1.dp.toPx())
                            }
                        }
                        if (active) doc.targets?.let { if (sameObject(current.index.text, doc.value.text) || current.index.text == doc.value.text) drawTargets(current, it, engine, vertical, charWidth, doc.value.selection) }
                        if (overtype && focused && doc.targets == null && doc.value.selection.collapsed && cursor in current.slice.start..current.slice.end) {
                            // Notepad++ shows the overwrite mode by a bar under the character.
                            val caret = current.caret(cursor)
                            val bar = 3.dp.toPx()
                            drawRect(Caret, Offset(caret.left, caret.bottom - bar), Size(charWidth, bar))
                        }
                    }
                }
                Box(Modifier.fillMaxSize().verticalScroll(vertical)) {
                val extent = if (!display.virtual) Modifier else Modifier.layout { measurable, bounds ->
                    val field = measurable.measure(bounds)
                    layout(field.width, geometry.extent) {
                        field.place(0, origin)
                    }
                }
                Box(if (wrap) extent else extent.horizontalScroll(horizontal)) {
                    CompositionLocalProvider(LocalTextToolbar provides toolbar, LocalTextSelectionColors provides TextSelectionColors(Accent, SelectedText)) {
                        BasicTextField(value, { sent ->
                            val before = doc.value
                            val next = sync.rebase(sent, before)
                            if (next.text != before.text) {
                                keys = realKeys[0]
                                realKeys[0] = false
                                val at = before.selection.end
                                // The keyboard of a phone sends Enter and Backspace as changes of the text.
                                if (isEnter(before, next)) completion.forEnter(before.text, at, settings.enterTakesWord)?.let { accept(it); return@BasicTextField }
                                if (at > 0 && before.selection.collapsed && next.selection == TextRange(at - 1) && next.text.length == before.text.length - 1 && takeBack()) return@BasicTextField
                            }
                            val several = doc.targets != null
                            if (!doc.editFromField(next, overtype, settings.typing)) tooLarge()
                            val after = doc.value
                            // Typing over a closing bracket only moves the caret, a tap elsewhere is not recorded.
                            if (macros.recording && (after.text != before.text || next.text != before.text)) {
                                if (several) macros.skip() else macros.typed(before.text, before.selection.min, before.selection.max, after.text, after.selection.end)
                            }
                            if (after.text == before.text && after.selection.collapsed && !before.selection.collapsed) {
                                dropped[0] = before
                                view.post { dropped[0] = null }
                            }
                            val typed = after.selection.end > before.selection.end && (next.composition != null || next.text.length - before.text.length <= 1)
                            val last = after.text.getOrNull(after.selection.end - 1)
                            if (after.text != before.text && typed && settings.parameterHints && (last == completion.index?.open || last == completion.index?.separator)) completion.showHint()
                            val suggesting = completion.asked != null
                            val on = doc.targets == null && when {
                                after.text == before.text -> suggesting && after.selection == before.selection
                                // A paste is no typing. A keyboard sends letters or, while composing, a word.
                                after.selection.end > before.selection.end -> typed
                                else -> suggesting
                            } && wordBefore(after.text, after.selection.end).isNotEmpty() && (settings.suggestions || suggesting)
                            if (!on) completion.asked = null else if (completion.asked != Completion.Asked.FUNCTION) completion.asked = Completion.Asked.TYPING
                        }, Modifier.then(if (wrap) Modifier.fillMaxWidth()
                            else Modifier.width(maxOf(width, with(density) { (textWidth + if (signs.lineEnds) charWidth * 6 else 0f).toDp() } + 8.dp))).heightIn(min = area).focusRequester(focus)
                            .semantics { contentDataType = ContentDataType.None }
                            .pointerInput(doc.id) {
                                // A mouse with Ctrl adds a caret and with Alt selects a column.
                                awaitPointerEventScope {
                                    var from: Pair<Int, Int>? = null
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.first()
                                        val current = last[0]
                                        if (change.type != PointerType.Mouse || current == null || current.index.text != doc.value.text) {
                                            from = null
                                            continue
                                        }
                                        fun place(): Pair<Int, Int> {
                                            val layout = current.layout
                                            val start = layout.getLineStart(layout.getLineForVerticalPosition(change.position.y))
                                            return current.index.lineAt(current.slice.transformedToOriginal(start)) to (change.position.x / nowWidth).roundToInt().coerceAtLeast(0)
                                        }
                                        val pressed = change.pressed && !change.previousPressed
                                        if (pressed && event.keyboardModifiers.isAltHeld) from = place()
                                        else if (pressed && event.keyboardModifiers.isCtrlHeld) {
                                            val at = Cursor(current.slice.transformedToOriginal(current.layout.getOffsetForPosition(change.position)))
                                            doc.select(Multiple(listOf(at) + doc.cursors(nowTab).filter { it.start > at.head || it.end < at.head }), nowTab)
                                            change.consume()
                                            continue
                                        }
                                        val start = from ?: continue
                                        val end = place()
                                        doc.select(Rectangle(start.first, start.second, end.first, end.second), nowTab)
                                        change.consume()
                                        if (!change.pressed) from = null
                                    }
                                }
                            }
                            .onFocusChanged {
                                focused = it.isFocused
                                focusChanged(it.isFocused)
                                if (!it.isFocused) completion.close()
                                // The field cancels its selection just before it loses the focus, for example to the
                                // Find window or when the phone is turned. Notepad++ keeps it.
                                val kept = dropped[0]
                                dropped[0] = null
                                if (!it.isFocused && kept != null && kept.text == doc.value.text) doc.edit(kept.copy(composition = null))
                            }
                            .onPreviewKeyEvent { event ->
                                val down = event.type == KeyEventType.KeyDown
                                val repeated = event.nativeKeyEvent.repeatCount > 0
                                if (down && event.nativeKeyEvent.device?.isVirtual == false && event.utf16CodePoint > 32) realKeys[0] = true
                                if (event.key == Key.Backspace && down && !event.isCtrlPressed && !event.isAltPressed && takeBack()) return@onPreviewKeyEvent true
                                if (columnKey(doc, event, tabSize)) {
                                    completion.close()
                                    if (down) macros.skip()
                                    return@onPreviewKeyEvent true
                                }
                                if (words.isNotEmpty() && !event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed) {
                                    val taken = when (event.key) {
                                        Key.DirectionDown, Key.DirectionUp -> {
                                            if (down) {
                                                val step = if (event.key == Key.DirectionDown) 1 else -1
                                                completion.selected = (completion.selected + step).coerceIn(words.indices)
                                                completion.chosen = true
                                            }
                                            true
                                        }
                                        Key.Tab -> { if (down) words.getOrNull(completion.selected)?.let(::accept); true }
                                        Key.Enter -> completion.forEnter(doc.value.text, doc.value.selection.end, settings.enterTakesWord)?.let { if (down) accept(it); true } ?: false
                                        Key.Escape -> { if (down) completion.close(); true }
                                        else -> false
                                    }
                                    if (taken) return@onPreviewKeyEvent true
                                }
                                if (event.key == Key.Escape && completion.hint) {
                                    if (down) completion.hint = false
                                    return@onPreviewKeyEvent true
                                }
                                if (textKey(event, down, maxOf(1, height / rowHeight - 1))) return@onPreviewKeyEvent true
                                // Compose can return a local offset when moving to a shorter line.
                                // Keep vertical movement in document coordinates, even after a manual scroll.
                                if (display.virtual && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
                                    val page = maxOf(1, height / rowHeight - 1)
                                    val step = when (event.key) {
                                        Key.DirectionUp -> -1
                                        Key.DirectionDown -> 1
                                        Key.PageUp -> -page
                                        Key.PageDown -> page
                                        else -> 0
                                    }
                                    if (step != 0) {
                                        if (down && doc.value.text == index.text) {
                                            val selection = doc.value.selection
                                            val from = selection.end
                                            val visible = rows != null && from in slice.start..slice.end
                                            if (lastTarget != from) {
                                                targetColumn = display.column(from)
                                                targetLeft = if (visible) rows.caret(from).left else -1f
                                            }
                                            val row = display.rowAt(from) + step
                                            // The layout knows how wide tabs and other characters are.
                                            lastTarget = if (visible && targetLeft >= 0 && row in range)
                                                rows.offsetAt(display.start(row), targetLeft).coerceIn(display.start(row), display.end(row))
                                            else display.move(from, step, targetColumn)
                                            val anchor = if (event.isShiftPressed) selection.start else lastTarget
                                            doc.edit(TextFieldValue(index.text, TextRange(anchor, lastTarget)))
                                            completion.close()
                                        }
                                        return@onPreviewKeyEvent true
                                    }
                                }
                                // Before the arrows of the text field, which know nothing about these keys.
                                if (event.key == Key.DirectionUp || event.key == Key.DirectionDown) Shortcuts.command(event)?.let {
                                    if (down) command(it)
                                    return@onPreviewKeyEvent true
                                }
                                if (down) lastTarget = -1
                                // The text field would look for these places only in the visible block.
                                if (!event.isMetaPressed && !event.isAltPressed && doc.value.text == index.text) {
                                    val at = doc.value.selection.end
                                    val beside = when (event.key) {
                                        Key.DirectionRight -> folding.hidden.skip(index.text, at, true)
                                        Key.DirectionLeft -> folding.hidden.skip(index.text, at, false)
                                        else -> null
                                    }?.takeIf { event.isShiftPressed || doc.value.selection.collapsed }
                                    val target = when {
                                        beside != null -> beside
                                        event.isCtrlPressed && event.key == Key.MoveHome -> 0
                                        event.isCtrlPressed && event.key == Key.MoveEnd -> index.text.length
                                        !display.virtual -> null
                                        event.key == Key.MoveHome -> display.start(display.rowAt(at))
                                        event.key == Key.MoveEnd -> display.end(display.rowAt(at))
                                        event.isCtrlPressed && event.key == Key.DirectionLeft -> display.word(at, false)
                                        event.isCtrlPressed && event.key == Key.DirectionRight -> display.word(at, true)
                                        else -> null
                                    }
                                    if (target != null) {
                                        if (down) {
                                            val anchor = if (event.isShiftPressed) doc.value.selection.start else target
                                            doc.edit(TextFieldValue(index.text, TextRange(anchor, target)))
                                            completion.close()
                                        }
                                        return@onPreviewKeyEvent true
                                    }
                                }
                                // A word/line deletion derived from an offscreen layout could delete everything
                                // between the caret and the visible block. Resolve these against the full text.
                                if (display.virtual && (event.isCtrlPressed || event.isAltPressed) &&
                                    (event.key == Key.Backspace || event.key == Key.Delete)) {
                                    if (down) doc.deleteToBoundary(event.key == Key.Delete, event.isCtrlPressed)
                                    return@onPreviewKeyEvent true
                                }
                                val name = (if (event.key == Key.Tab && event.isShiftPressed && !event.isCtrlPressed && !event.isAltPressed)
                                    NppMenu.EDIT + "Indent/Decrease Line Indent" else Shortcuts.command(event))
                                    // Without a command on these keys the text field would undo in its own history.
                                    ?: return@onPreviewKeyEvent event.isCtrlPressed && (event.key == Key.Z || event.key == Key.Y)
                                val repeats = name.startsWith(NppMenu.EDIT + "Line Operations/Move") || name in setOf("Undo", "Redo", "Duplicate", "Find Next", "Find Previous")
                                if (down && (repeats || !repeated)) command(name)
                                true
                            },
                            onTextLayout = { result = it },
                            visualTransformation = transformation,
                            textStyle = style, cursorBrush = SolidColor(if (overtype || doc.targets != null) Color.Transparent else Caret))
                    }
                    // The start of the word does not move while it is typed, so the last layout is good enough for the list.
                    val known = rows ?: last[0]
                    val start = words.firstOrNull()?.from ?: cursor
                    if (words.isNotEmpty() && !completion.strip && known != null && start in known.slice.start..known.slice.end) {
                        SuggestionList(words, completion.selected, settings.enterTakesWord || completion.chosen, style, known.caret(start), viewport, ::accept)
                    }
                    tip?.let { if (known != null && cursor in known.slice.start..known.slice.end) ParameterHint(it, completion, known.caret(cursor), viewport) }
                }
                }
            }
        }
    }
}

/** Colors of the lines on the screen. A large document is examined in the background, its text is plain until then. */
@Composable
private fun rememberTokens(doc: Document, index: LineIndex, slice: TextSlice): Pair<Highlighter?, List<Token>> {
    val language = Languages[doc.language]
    val lexer = remember(language) { language.lexer }
    val last = remember(doc.id, lexer) { arrayOfNulls<Highlighter>(1) }
    var completed by remember(doc.id, lexer) { mutableStateOf<Highlighter?>(null) }
    if (lexer == null) return null to emptyList()
    val states = remember(lexer, index, completed) {
        (completed?.takeIf { it.index === index } ?: last[0]?.edited(index, LOOK_NOW) ?: Highlighter(lexer, index)).also { last[0] = it }
    }
    LaunchedEffect(states) {
        if (!states.complete) completed = withContext(Dispatchers.Default) {
            var all = states
            // The next letter ends this, a long text would otherwise be read several times at once.
            while (!all.complete) { ensureActive(); all = all.upTo(all.known + 50_000) }
            all
        }
    }
    return states to remember(states, slice) {
        val enough = states.upTo(index.lineAt(slice.end) + 1, LOOK_NOW)
        if (last[0] === states) last[0] = enough
        // Folded lines need no colors, there may be thousands of them.
        if (slice.hidden.isEmpty) enough.tokens(index.lineAt(slice.start)..index.lineAt(slice.end)) ?: emptyList()
        else buildList { slice.pieces { from, to ->
            // A piece after a hidden part starts at the end of its last line.
            val first = index.lineAt(from).let { if (from > slice.start) it + 1 else it }
            if (first <= index.lineAt(to)) enough.tokens(first..index.lineAt(to))?.let(::addAll)
        } }
    }
}

/** What the view follows. */
private data class Spot(val doc: String, val reveal: Int, val cursor: Int, val columns: Int, val index: LineIndex)

/** Keys of several carets and of a column, as in Scintilla. False for all the others. */
private fun columnKey(doc: Document, event: KeyEvent, tabSize: Int): Boolean {
    if (event.isMetaPressed || event.isCtrlPressed) return false
    val down = event.type == KeyEventType.KeyDown
    val move = when (event.key) {
        Key.DirectionLeft -> Move.LEFT
        Key.DirectionRight -> Move.RIGHT
        Key.DirectionUp -> Move.UP
        Key.DirectionDown -> Move.DOWN
        Key.MoveHome -> Move.HOME
        Key.MoveEnd -> Move.END
        else -> null
    }
    if (event.isAltPressed && event.isShiftPressed && move != null) {
        if (down) {
            val engine = ColumnEditor(doc.value.text, tabSize)
            val box = doc.targets as? Rectangle ?: doc.value.selection.let { s ->
                val (first, left) = engine.place(s.start)
                val (last, right) = engine.place(s.end)
                Rectangle(first, left, last, right)
            }
            doc.select(when (move) {
                Move.LEFT -> box.copy(headColumn = maxOf(0, box.headColumn - 1))
                Move.RIGHT -> box.copy(headColumn = box.headColumn + 1)
                Move.UP -> box.copy(headLine = maxOf(0, box.headLine - 1))
                Move.DOWN -> box.copy(headLine = minOf(engine.lines - 1, box.headLine + 1))
                Move.HOME -> box.copy(headColumn = 0)
                Move.END -> box.copy(headColumn = engine.endColumn(box.headLine))
            }, tabSize)
        }
        return true
    }
    if (doc.targets == null || event.isAltPressed) return false
    when {
        event.key == Key.Escape -> if (down) doc.edit(doc.value)
        move != null -> if (down) doc.select(ColumnEditor(doc.value.text, tabSize).move(doc.cursors(tabSize), move, event.isShiftPressed), tabSize)
        // At the start of the text the field would do nothing, but the other carets may have something to delete.
        event.key == Key.Backspace -> if (down) doc.multiDelete(false, tabSize)
        event.key == Key.Delete && !event.isShiftPressed -> if (down) doc.multiDelete(true, tabSize)
        else -> return false
    }
    return true
}

/** The text field shows only the main caret and selection, the others lie under the text. */
private fun DrawScope.drawTargets(rows: TextRows, targets: Targets, engine: ColumnEditor, scroll: ScrollState, charWidth: Float, main: TextRange) {
    val layout = rows.layout
    val slice = rows.slice
    val thick = 2.dp.toPx()
    fun place(offset: Int) = slice.originalToTransformed(offset)
    fun caret(offset: Int, shift: Float = 0f) {
        val at = layout.getCursorRect(place(offset))
        drawRect(Caret, Offset(at.left + shift, at.top), Size(thick, at.height))
    }
    fun selected(from: Int, to: Int) {
        // The field draws its own part while it has the focus and the background draws it otherwise.
        if (from < to && !(from == main.min && to == main.max)) drawPath(layout.getPathForRange(place(from), place(to)), SelectedText)
    }
    when (targets) {
        is Rectangle -> {
            rows.visible(scroll) { line, row, first ->
                if (!first || line !in targets.top..targets.bottom) return@visible
                val site = engine.row(line, targets)
                val before = (targets.left - engine.columnAt(line, site.start)) * charWidth
                val behind = (targets.right - engine.columnAt(line, site.end)) * charWidth
                selected(site.start, site.end)
                val end = layout.getCursorRect(place(site.end))
                // Beside the text the column goes on, also where a line is too short.
                val from = if (site.start == site.end) end.left + before else end.left
                if (end.left + behind > from) drawRect(SelectedText, Offset(from, layout.getLineTop(row)), Size(end.left + behind - from, layout.getLineBottom(row) - layout.getLineTop(row)))
                if (targets.headColumn < targets.anchorColumn) caret(site.start, before) else caret(site.end, behind)
            }
        }
        is Multiple -> for (one in targets.cursors) {
            if (one.end < slice.start || one.start > slice.end) continue
            selected(maxOf(one.start, slice.start), minOf(one.end, slice.end))
            if (one.head in slice.start..slice.end) caret(one.head)
        }
    }
}

/** Points up with [side] 1 and down with -1, its base lies away from the hidden lines. */
private fun DrawScope.triangle(x: Float, tip: Float, wing: Float, side: Int) = drawPath(Path().apply {
    moveTo(x, tip)
    lineTo(x - wing, tip + side * wing * 1.2f)
    lineTo(x + wing, tip + side * wing * 1.2f)
    close()
}, HiddenInk)

/** The tree of blocks as the box style of Notepad++: a box with a sign at a header, a line along the block and a tick at its end. */
private fun DrawScope.drawFolds(rows: TextRows, scroll: ScrollState, left: Float) {
    val folding = rows.folding
    val layout = rows.layout
    val near = (0 until folding.size).filter { folding.from[it] <= rows.slice.end && folding.to[it] >= rows.slice.start }
    if (near.isEmpty()) return
    val thin = 1.dp.toPx()
    val half = 4.5.dp.toPx()
    val x = (left + size.width) / 2
    fun line(from: Offset, to: Offset) = drawLine(FoldInk, from, to, thin)
    rows.visible(scroll) { line, row, first ->
        val at = rows.index.end(line)
        val top = layout.getLineTop(row) + (rows.origin - scroll.value)
        val bottom = layout.getLineBottom(row) + (rows.origin - scroll.value)
        val middle = (top + bottom) / 2
        val block = folding.at(at)
        val inside = near.any { folding.from[it] < at && at <= folding.to[it] }
        val further = near.any { folding.from[it] < at && at < folding.to[it] }
        // A folded block ends on the line of its header.
        val goesOn = further && (block < 0 || !folding.isClosed(block) || near.any { folding.from[it] < at && folding.to[block] < folding.to[it] })
        if (block >= 0 && first) {
            val closed = folding.isClosed(block)
            if (inside) line(Offset(x, top), Offset(x, middle - half))
            if (!closed || goesOn) line(Offset(x, middle + half), Offset(x, bottom))
            drawRect(FoldPaper, Offset(x - half, middle - half), Size(half * 2, half * 2))
            drawRect(FoldInk, Offset(x - half, middle - half), Size(half * 2, half * 2), style = Stroke(thin))
            line(Offset(x - half / 2, middle), Offset(x + half / 2, middle))
            if (closed) line(Offset(x, middle - half / 2), Offset(x, middle + half / 2))
        } else if (inside || block >= 0) {
            val ends = near.any { folding.to[it] == at }
            line(Offset(x, top), Offset(x, if (further || block >= 0) bottom else middle))
            if (ends) line(Offset(x, middle), Offset(x + half, middle))
        }
    }
}

/** So many characters can be examined while a frame waits. */
private const val LOOK_NOW = 100_000

/** So far from the caret the other brace is looked for while typing. Go to Matching Brace has no limit. */
private const val BRACE_LIMIT = 100_000

/** Whole words equal to [word], letters of both sizes. */
private fun occurrences(text: String, from: Int, to: Int, word: String): List<Fill> = buildList {
    val part = text.substring(from, to)
    var at = part.indexOf(word, ignoreCase = true)
    while (at >= 0) {
        if (SearchState.isWholeWord(text, from + at, from + at + word.length)) add(Fill(from + at, from + at + word.length, SmartHighlight))
        at = part.indexOf(word, at + word.length, ignoreCase = true)
    }
}

private class Fill(val start: Int, val end: Int, val color: Color)

/** Backgrounds of parts of the text. Their places are measured once for a layout and only for the rows on the screen. */
private class Fills(private val slice: TextSlice, private val tokens: List<Fill>) {
    private class Bar(val left: Float, val right: Float, val color: Color)
    private var measured: TextLayoutResult? = null
    private val rows = HashMap<Int, List<Bar>>()

    fun draw(scope: DrawScope, current: TextRows, scroll: ScrollState) {
        // For one frame after a key press the drawn layout may still belong to the previous text.
        if (tokens.isEmpty() || current.slice !== slice) return
        val layout = current.layout
        if (measured !== layout) {
            measured = layout
            rows.clear()
        }
        current.visible(scroll) { _, row, _ ->
            val top = layout.getLineTop(row)
            for (fill in rows.getOrPut(row) { measure(layout, row) })
                scope.drawRect(fill.color, Offset(fill.left, top), Size(fill.right - fill.left, layout.getLineBottom(row) - top))
        }
    }

    private fun measure(layout: TextLayoutResult, row: Int): List<Bar> {
        val start = layout.getLineStart(row)
        val end = layout.getLineEnd(row, visibleEnd = true)
        val first = tokens.binarySearch { if (slice.originalToTransformed(it.end) <= start) -1 else 1 }.let { -it - 1 }
        return buildList {
            for (i in first until tokens.size) {
                val from = slice.originalToTransformed(tokens[i].start)
                if (from >= end) break
                val left = layout.getHorizontalPosition(maxOf(from, start), true)
                val right = layout.getHorizontalPosition(minOf(slice.originalToTransformed(tokens[i].end), end), true)
                if (right > left) add(Bar(left, right, tokens[i].color))
            }
        }
    }
}

private fun DrawScope.drawBackground(rows: TextRows, global: TextRange, fills: Fills, marks: List<Fills>, scroll: ScrollState, focused: Boolean, indent: Float, tabSize: Int) {
    val layout = rows.layout
    val selection = TextRange(rows.slice.originalToTransformed(global.start), rows.slice.originalToTransformed(global.end))
    val length = rows.text.length
    val row = layout.getLineForOffset(selection.end.coerceAtMost(length))
    val top = layout.getLineTop(row)
    fills.draw(this, rows, scroll)
    if (global.end in rows.slice.start..rows.slice.end) drawRect(if (appearance.backdrop == Backdrop.PLAIN) CurrentLine else CurrentLine.copy(alpha = .6f), Offset(0f, top), Size(maxOf(size.width, layout.size.width.toFloat()) + size.width, layout.getLineBottom(row) - top))
    marks.forEach { it.draw(this, rows, scroll) }
    // The text field draws the selection only while it has the focus, but a found text must stay visible.
    if (!focused && !selection.collapsed && selection.max <= length) {
        val from = layout.getLineStart(layout.getLineForVerticalPosition((scroll.value - rows.origin).toFloat()))
        val to = layout.getLineEnd(layout.getLineForVerticalPosition((scroll.value - rows.origin + scroll.viewportSize).toFloat()))
        if (selection.min < to && selection.max > from)
            drawPath(layout.getPathForRange(maxOf(selection.min, from), minOf(selection.max, to)), SelectedText)
    }
    if (indent > 0f) {
        val dots = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 1.dp.toPx()))
        rows.visible(scroll) { _, visible, first ->
            if (first) {
                var at = layout.getLineStart(visible)
                var columns = 0
                while (at < length && (rows.text[at] == ' ' || rows.text[at] == TAB)) {
                    // A no-break space of the document looks the same, but it is no indentation.
                    val tab = rows.index.text[rows.slice.transformedToOriginal(at)] == '\t'
                    if (rows.text[at] == TAB && !tab) break
                    columns += if (tab) tabSize - columns % tabSize else 1
                    at++
                }
                for (level in 1..(columns - 1) / tabSize) drawLine(IndentGuide, Offset(indent * tabSize * level, layout.getLineTop(visible)),
                    Offset(indent * tabSize * level, layout.getLineBottom(visible)), 1.dp.toPx(), pathEffect = dots)
            }
        }
    }
}

/** The message of Scintilla for a key that moves the caret or deletes a word. */
private fun macroKey(event: KeyEvent): Int? {
    if (event.isAltPressed || event.isMetaPressed) return null
    val ctrl = event.isCtrlPressed
    val move = when (event.key) {
        Key.DirectionUp -> if (ctrl) null else Sci.LINE_UP
        Key.DirectionDown -> if (ctrl) null else Sci.LINE_DOWN
        Key.DirectionLeft -> if (ctrl) Sci.WORD_LEFT else Sci.CHAR_LEFT
        Key.DirectionRight -> if (ctrl) Sci.WORD_RIGHT else Sci.CHAR_RIGHT
        Key.MoveHome -> if (ctrl) Sci.DOCUMENT_START else Sci.HOME
        Key.MoveEnd -> if (ctrl) Sci.DOCUMENT_END else Sci.LINE_END
        Key.PageUp -> if (ctrl) null else Sci.PAGE_UP
        Key.PageDown -> if (ctrl) null else Sci.PAGE_DOWN
        else -> null
    }
    if (move != null) return if (event.isShiftPressed) move + 1 else move
    return when {
        event.isShiftPressed -> null
        event.key == Key.Tab && !ctrl -> Sci.TAB
        event.key == Key.Backspace && ctrl -> Sci.DELETE_WORD_LEFT
        event.key == Key.Delete && ctrl -> Sci.DELETE_WORD_RIGHT
        else -> null
    }
}

/** Words offered while typing. The window takes no focus, so the keyboard stays as it is. */
@Composable
private fun SuggestionList(
    words: List<Offer>, selected: Int, enter: Boolean, style: TextStyle, caret: Rect, viewport: Rect, accept: (Offer) -> Unit
) {
    val position = remember(caret, viewport) {
        object : PopupPositionProvider {
            // Compose hands over the direction as well. Studio calls it unused and the note about it needless.
            override fun calculatePosition(
                anchorBounds: IntRect, windowSize: IntSize, @Suppress("unused", "RedundantSuppression") layoutDirection: LayoutDirection, popupContentSize: IntSize
            ): IntOffset {
                val x = (anchorBounds.left + caret.left.roundToInt())
                    .coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width))
                val below = anchorBounds.top + caret.bottom.roundToInt()
                val above = anchorBounds.top + caret.top.roundToInt() - popupContentSize.height
                // Above the line when the keyboard leaves no room below it.
                return IntOffset(x, if (below + popupContentSize.height <= viewport.bottom || above < 0) below else above)
            }
        }
    }
    Popup(position, properties = PopupProperties(focusable = false)) {
        val scroll = rememberScrollState()
        val rowHeight = 36.dp
        val rowPixels = with(LocalDensity.current) { rowHeight.roundToPx() }
        LaunchedEffect(selected) {
            if (selected * rowPixels < scroll.value) scroll.scrollTo(selected * rowPixels)
            else if ((selected + 1) * rowPixels > scroll.value + scroll.viewportSize)
                scroll.scrollTo((selected + 1) * rowPixels - scroll.viewportSize)
        }
        Column(Modifier.shadow(4.dp).background(Paper).border(1.dp, Border)
            .widthIn(min = 140.dp, max = 300.dp).width(IntrinsicSize.Max).heightIn(max = rowHeight * 4.5f)
            .verticalScroll(scroll).semantics { contentDescription = "Suggestions" }) {
            words.forEachIndexed { i, word ->
                Row(Modifier.fillMaxWidth().height(rowHeight).background(if (i == selected) PressedEdge else Paper)
                    .clickable { accept(word) }.padding(horizontal = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(word.word, style = style.copy(color = if (i == selected) EdgeInk else Ink, fontSize = 16.sp),
                        maxLines = 1, softWrap = false)
                    if (i == selected && enter) Text(" ↵", color = EdgeInk, fontSize = 18.sp)
                }
            }
        }
    }
}
