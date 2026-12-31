package com.dxproline.editor.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.ScrollPlace
import com.dxproline.editor.editor.DocumentManager
import com.dxproline.editor.ui.theme.NumberColor
import com.dxproline.editor.ui.theme.Panel
import com.dxproline.editor.utils.sameObject
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/** Rows and columns of one view, so that the other one can follow them. [EditorArea] fills it in. */
@Stable
internal class PaneScroll {
    var geometry by mutableStateOf<ScrollGeometry?>(null)
    var letter by mutableFloatStateOf(0f)
    lateinit var vertical: ScrollState
    lateinit var horizontal: ScrollState
    /** The first row on the screen, with the part of it that is scrolled away. */
    val row get() = geometry?.let { it.logical(vertical.value).toFloat() / it.rowHeight }
    val column get() = if (letter > 0f) horizontal.value / letter else null
    suspend fun toRow(row: Float) { geometry?.let { vertical.scrollTo(it.physical((row * it.rowHeight).roundToInt().coerceAtLeast(0))) } }
    suspend fun toColumn(column: Float) { if (letter > 0f) horizontal.scrollTo((column * letter).roundToInt().coerceAtLeast(0)) }
}

/** What one of the two views shows and where it is scrolled. */
internal class Pane(val doc: Document, val vertical: ScrollState, val horizontal: ScrollState, val index: LineIndex, val size: Int, val scroll: PaneScroll)

/** Keep the two most recent inactive indices only while their source texts are still open. */
internal class PaneIndices(private val spareLines: Int = 500_000) {
    private val recent = LinkedHashMap<Document, LineIndex>()
    private var current: Document? = null

    fun indexFor(doc: Document): LineIndex {
        val text = doc.value.text
        val saved = recent[doc] ?: return LineIndex(text)
        if (sameObject(saved.text, text)) return saved
        return if (doc === current) saved.updated(text) else LineIndex(text)
    }

    /** Called after a successful composition. Never cache an abandoned frame. */
    fun keep(doc: Document, index: LineIndex, open: List<Document>) {
        current = doc
        recent.remove(doc)
        recent.entries.removeAll { (tab, old) -> tab !in open || !sameObject(old.text, tab.value.text) }
        while (recent.size > 2 || recent.values.sumOf { it.lines } > spareLines) recent.remove(recent.keys.first())
        recent[doc] = index
    }
}

/** One or two views. Each keeps what it remembers, whatever the other one does. */
@Composable
internal fun rememberPanes(manager: DocumentManager, size: (Int) -> Int): List<Pane> {
    val first = key("main") { rememberPane(manager, 0, manager.shownIn(0)!!, size(0)) }
    if (!manager.split) return listOf(first)
    return listOf(first, key("other") { rememberPane(manager, 1, manager.shownIn(1)!!, size(1)) })
}

@Composable
private fun rememberPane(manager: DocumentManager, view: Int, doc: Document, size: Int): Pane {
    // Android rounds the height of a row up. A fraction of a pixel would be many rows at the end of a long file.
    val rowHeight = with(LocalDensity.current) { ceil((size + 8).sp.toPx()) }
    val scrolls = remember(manager) { mutableMapOf<Pair<String, Int>, Pair<ScrollState, ScrollState>>() }
    val scrollKey = doc.id to doc.sessionScroll
    val (vertical, horizontal) = remember(scrollKey) {
        scrolls.keys.retainAll(manager.tabsOf(view).map { it.id to it.sessionScroll }.toSet())
        scrolls.getOrPut(scrollKey) { ScrollState((doc.place.row * rowHeight).roundToInt()) to ScrollState(doc.place.left) }
    }
    // The other tabs get their place back in the new size of the letters.
    remember(rowHeight) { scrolls.keys.retainAll(setOf(scrollKey)) }
    // Kept for the next start of the app and for a rotation.
    val currentHeight by rememberUpdatedState(rowHeight)
    LaunchedEffect(scrollKey) {
        val wanted = (doc.place.row * rowHeight).roundToInt()
        // At the start the editor is higher for a moment, because the system bars are not known yet. That cuts the
        // position of a short text, so it is set once more.
        var restoring = true
        launch {
            withTimeoutOrNull(500.milliseconds) {
                snapshotFlow { vertical.maxValue }.collect {
                    if (restoring && it != Int.MAX_VALUE && it >= wanted && vertical.value < wanted) vertical.scrollTo(wanted)
                }
            }
            restoring = false
        }
        snapshotFlow { vertical.isScrollInProgress to ScrollPlace(vertical.value / currentHeight, horizontal.value) }
            .collect { (moving, place) ->
                if (moving) restoring = false
                // A clone keeps the place of the view that has the caret.
                if ((!restoring || vertical.value >= wanted - 1) && (view == manager.view || !manager.isClone(doc))) doc.place = place
            }
    }
    val indices = remember(manager) { PaneIndices() }
    val index = remember(doc, doc.value.text) { indices.indexFor(doc) }
    val open = manager.tabs.toList()
    SideEffect { indices.keep(doc, index, open) }
    val scroll = remember { PaneScroll() }
    scroll.vertical = vertical
    scroll.horizontal = horizontal
    return Pane(doc, vertical, horizontal, index, size, scroll)
}

/** One view follows the other. The distance between them stays as it was when this was switched on. */
@Composable
internal fun FollowScrolling(manager: DocumentManager, first: Pane, second: Pane, vertical: Boolean, horizontal: Boolean) {
    @Composable fun follow(on: Boolean, now: PaneScroll.() -> Float?, move: suspend PaneScroll.(Float) -> Unit) = LaunchedEffect(on, first.doc.id, second.doc.id) {
        if (!on) return@LaunchedEffect
        val panes = listOf(first.scroll, second.scroll)
        var gap: Float? = null
        var driver = manager.view
        snapshotFlow { Triple(manager.view, panes[0].now(), panes[1].now()) }.collect { (view, a, b) ->
            if (a == null || b == null) return@collect
            val known = gap ?: (b - a).also { gap = it }
            // Only a movement counts, not the change of the view alone.
            if (view != driver) driver = view
            else if (view == 0) panes[1].move(a + known) else panes[0].move(b - known)
        }
    }
    follow(vertical, { row }) { toRow(it) }
    follow(horizontal, { column }) { toColumn(it) }
}

/**
 * One text, or two with a border between them that can be dragged. The texts stay the same parts of the screen when
 * the second one comes or goes, so nothing about them is lost.
 */
@Composable
internal fun SplitArea(beside: Boolean, share: Float, resize: (Float) -> Unit, modifier: Modifier, first: @Composable () -> Unit, second: (@Composable () -> Unit)?) {
    var whole by remember { mutableIntStateOf(1) }
    val now by rememberUpdatedState(share)
    val drag = rememberDraggableState { resize((now + it / whole).coerceIn(.15f, .85f)) }
    Layout({
        Box { first() }
        if (second != null) {
            Box(Modifier.background(Panel).draggable(drag, if (beside) Orientation.Horizontal else Orientation.Vertical).semantics { contentDescription = "Border of the views" },
                contentAlignment = Alignment.Center) {
                Box((if (beside) Modifier.size(3.dp, 44.dp) else Modifier.size(44.dp, 3.dp)).background(NumberColor)) }
            Box { second() }
        }
    }, modifier) { parts, bounds ->
        val width = bounds.maxWidth
        val height = bounds.maxHeight
        if (parts.size == 1) {
            val only = parts[0].measure(Constraints.fixed(width, height))
            return@Layout layout(width, height) { only.place(0, 0) }
        }
        val border = 14.dp.roundToPx()
        val all = ((if (beside) width else height) - border).coerceAtLeast(2)
        whole = all
        val one = (all * share).roundToInt()
        fun size(length: Int) = if (beside) Constraints.fixed(length, height) else Constraints.fixed(width, length)
        val placed = listOf(parts[0].measure(size(one)), parts[1].measure(size(border)), parts[2].measure(size(all - one)))
        layout(width, height) {
            var at = 0
            for (part in placed) {
                part.place(if (beside) at else 0, if (beside) 0 else at)
                at += if (beside) part.width else part.height
            }
        }
    }
}
