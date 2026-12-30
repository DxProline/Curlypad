package com.dxproline.editor.data.model

import com.dxproline.editor.utils.sameObject
import com.dxproline.editor.utils.commonStart
import com.dxproline.editor.utils.commonEnd
import androidx.compose.runtime.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.columns.Multiple
import com.dxproline.editor.columns.Targets
import com.dxproline.editor.data.storage.TextFileCodec
import com.dxproline.editor.editor.Folding
import com.dxproline.editor.editor.Hidden
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.utils.lineEdit

class Document(
    name: String,
    language: String,
    original: String = "",
    file: FileMetadata? = null,
    format: FileEncoding = FileEncoding.UTF8,
    originalEnding: LineEnding = LineEnding.detect(original),
    /** Used by Enter while the text has no line ending of its own. */
    defaultNewline: String = "\n",
    val id: String = java.util.UUID.randomUUID().toString(),
) {
    var name by mutableStateOf(name)
        private set
    /** Name of a language from [Languages]. */
    var language by mutableStateOf(Languages[language].id)
        private set
    /** Taken from the Language menu. Another name of the file then does not change it. */
    private var languageChosen = false

    fun chooseLanguage(id: String) {
        language = id
        languageChosen = true
    }

    private fun detectLanguage(name: String, text: String = "") {
        if (!languageChosen) language = Languages.detect(name, text).id
    }
    var file by mutableStateOf(file)
        private set
    /** The encoding of the next save. */
    var format by mutableStateOf(format)
        private set
    /** The encoding of the file as it is now. */
    var originalFormat by mutableStateOf(format)
        private set
    var defaultNewline by mutableStateOf(defaultNewline)
        private set

    /** True when the file was deleted or changed by another app and the user kept the text of the editor. */
    var differsFromDisk by mutableStateOf(false)
        private set
    /** Then Save has to ask for a new place. */
    var fileMissing by mutableStateOf(false)
        private set

    fun setDisk(differs: Boolean, missing: Boolean = false) {
        differsFromDisk = differs
        fileMissing = missing
    }

    /** Text of the last save, or of the file when it was opened. Empty for a tab that was never saved. */
    var original by mutableStateOf(original)
        private set
    private var originalEnding by mutableStateOf(originalEnding)
    val isNew get() = file == null
    /** The first visible row and the sideways shift. Only the session reads it, so scrolling redraws nothing. */
    var place = ScrollPlace()
    // Loading a session also replaces the scroll states of already open tabs.
    internal var sessionScroll by mutableIntStateOf(0)
    /** Start of the first row on the screen. With wrapped lines it says more than [place], their number changes with the width. */
    var top = 0
    /** How many characters fit beside each other on the screen. Split Lines uses it. */
    var viewColumns = 80
    /** Zero-based lines with a bookmark. */
    var bookmarks by mutableStateOf(emptySet<Int>())
    /** Read-Only in Notepad++. The file itself may allow writing. */
    var locked by mutableStateOf(false)
    var rightToLeft by mutableStateOf(false)
    /** No change of the text gets through, wherever it comes from. */
    val readOnly get() = locked || monitoring
    /** View > Monitoring. The text follows the file and shows its end. */
    var monitoring by mutableStateOf(false)
    /** Raised when the file has grown, the end of the text then comes into view. */
    var tail by mutableIntStateOf(0)
        private set

    /** The newest content of a monitored file. It is no edit, so there is nothing to undo. */
    fun follow(content: DecodedText, target: FileMetadata) {
        reload(content, target)
        clearHistory()
        value = TextFieldValue(content.text, TextRange(content.text.length))
        tail++
    }
    /** Folded blocks and hidden lines belong to the view only and are not in the history. */
    var folding = Folding.NONE
        private set
    /** Raised when [folding] changes for another reason than an edit of the text. */
    var foldingVersion by mutableIntStateOf(0)
        private set

    /** Brings the blocks up to date with the text and opens those that would hide the caret. Safe to call while composing. */
    fun currentFolding(): Folding {
        folding = folding.follow(value.text)
        // Select All alone opens nothing, as in Notepad++.
        if (value.selection.length < value.text.length || value.text.isEmpty()) folding = folding.reveal(value.selection.end)
        return folding
    }

    /** Shows other blocks folded. A caret that would be hidden moves to the end of the header. */
    fun fold(next: Folding) {
        if (next.text != value.text) return
        folding = next
        foldingVersion++
        val hidden = next.hidden
        val i = hidden.at(value.selection.end)
        if (i >= 0 && value.selection.length < value.text.length) {
            value = TextFieldValue(value.text, TextRange(hidden.from[i]))
            targets = null
        }
    }
    /** Never saved and without any text. */
    val isBlank get() = isNew && value.text.isEmpty() && original.isEmpty()
    var value by mutableStateOf(TextFieldValue(original))
        private set
    /** Several carets or a column. The selection of [value] is then the main one of them. */
    var targets by mutableStateOf<Targets?>(null)
        private set
    val lineEnding by derivedStateOf {
        val text = value.text
        // Reading the whole text for one letter would take long.
        val known = endingOf?.takeIf { sameObject(it.first, text) || sameEnding(it.first, text) }?.second
        (known ?: if (text == this.original) this.originalEnding else LineEnding.detect(text)).also { endingOf = text to it }
    }
    private var endingOf: Pair<String, LineEnding>? = null
    /** True when the edit touched no end of a line. */
    private fun sameEnding(old: String, new: String): Boolean {
        val head = commonStart(old, new)
        if (head > 0 && new[head - 1] == '\r') return false
        val tail = commonEnd(old, new, head)
        fun clean(text: String) = text.length - tail - head < 1000 && (head until text.length - tail).none { text[it] == '\n' || text[it] == '\r' }
        return clean(old) && clean(new)
    }
    val modified get() = differsFromDisk || value.text != original || format !== originalFormat && !isBlank

    /** Zero-based lines changed since the last save (orange) and changed earlier but saved (green). */
    var changes by mutableStateOf(emptySet<Int>())
        private set
    var savedChanges by mutableStateOf(emptySet<Int>())
        private set
    private var greenAtSave = emptySet<Int>()

    /** Counts saves. Marks stored in the history are only valid until the next one. */
    private var saves = 0

    /** One change of the history. Holds only the text that differs, a whole copy of a long file would fill the memory. */
    private class Step(target: Document, next: String) {
        private var start = 0
        private var end = 0
        private var piece = ""
        var composing = false
        private val selection = target.value.selection
        val targets = target.targets
        // The sets never change, an edit makes new ones. So most steps share them.
        val changedLines = target.changes
        val savedLines = target.savedChanges
        private val ownLines = target.past.lastOrNull().let { (if (it?.changedLines === changedLines) 0 else changedLines.size) + (if (it?.savedLines === savedLines) 0 else savedLines.size) }
        val saves = target.saves
        val format = target.format
        val newline = target.defaultNewline
        val cost get() = piece.length + 16L * ownLines + ((targets as? Multiple)?.cursors?.size ?: 0) * 16L

        init { update(target.value.text, next) }

        fun update(text: String, next: String) {
            val same = commonStart(text, next)
            val tail = commonEnd(text, next, same)
            start = same
            end = next.length - tail
            piece = text.substring(same, text.length - tail)
        }

        /** The remembered state, made from the text that followed it. */
        fun value(next: String) = TextFieldValue(next.replaceRange(start, end, piece), selection)
    }
    private val past = ArrayDeque<Step>()
    private val future = ArrayDeque<Step>()
    val canUndo get() = historyCleared >= 0 && !readOnly && past.isNotEmpty()
    val canRedo get() = historyCleared >= 0 && !readOnly && future.isNotEmpty()
    private var pastCost = 0L

    private fun rememberPrevious(next: String, joinComposition: Boolean = false) {
        val step = past.lastOrNull()
        if (joinComposition && value.composition != null && step?.composing == true && step.saves == saves) {
            // Keep the original cursors and marks, but undo the final spelling in one step.
            pastCost -= step.cost
            step.update(step.value(value.text).text, next)
            pastCost += step.cost
        } else past.addLast(Step(this, next).also { pastCost += it.cost })
        // At most 100 edits, with a second bound for large ones.
        while (past.size > 100 || (past.size > 1 && pastCost > TextLimits.CHARS)) pastCost -= past.removeFirst().cost
    }

    private fun moveMarks(next: TextFieldValue) {
        if (next.text == original && bookmarks.isEmpty()) {
            changes = emptySet()
            savedChanges = greenAtSave
            return
        }
        val edit = lineEdit(value.text, next.text, minOf(value.selection.min, next.selection.min))
        bookmarks = edit.follow(bookmarks)
        if (next.text == original) {
            changes = emptySet()
            savedChanges = greenAtSave
            return
        }
        changes = edit.mark(changes)
        savedChanges = edit.carry(savedChanges).let { saved -> if (saved.isEmpty() || saved.none { it in changes }) saved else saved - changes }
    }

    fun edit(next: TextFieldValue, targets: Targets? = null, joinComposition: Boolean = false) {
        if (next.text != value.text) {
            if (readOnly) return
            rememberPrevious(next.text, joinComposition)
            past.last().composing = targets != null && next.composition != null
            future.clear()
            moveMarks(next)
        } else if (next.composition == null && value.composition != null) {
            past.lastOrNull()?.composing = false
        }
        value = next
        this.targets = targets
    }

    /** Search > Change History > Clear. As in Notepad++, the history of Undo goes with it. */
    fun clearHistory() {
        past.clear()
        future.clear()
        pastCost = 0
        greenAtSave = emptySet()
        changes = emptySet()
        savedChanges = emptySet()
        saves++
        historyCleared++
    }
    /** The steps are no state of Compose, so the buttons need this to turn gray. */
    private var historyCleared by mutableIntStateOf(0)

    /**
     * Changes how the text is saved, not the text itself. Returns the characters the encoding does not have,
     * then nothing has changed.
     */
    fun convertEncoding(target: FileEncoding): List<MissingCharacter> {
        val missing = TextFileCodec.missing(value.text, target)
        if (missing.isNotEmpty() || target === format || readOnly) return missing
        if (!isBlank || past.isNotEmpty()) rememberPrevious(value.text)
        if (isBlank) originalFormat = target
        future.clear()
        format = target
        return missing
    }

    /** One step of Undo. False when the text would get longer than [maxChars]. */
    fun convertLineEndings(target: LineEnding, maxChars: Int = Int.MAX_VALUE): Boolean {
        val selection = value.selection
        if (readOnly) return true
        val result = LineBreaks.convert(value.text, target, selection.start, selection.end)
        if (result.text.length > maxChars) return false
        if (result.text != value.text) {
            rememberPrevious(result.text)
            future.clear()
            // The lines and their marks stay where they are.
            if (result.text == original) {
                changes = emptySet()
                savedChanges = greenAtSave
            }
            value = TextFieldValue(result.text, TextRange(result.anchor, result.caret))
            targets = null
        }
        defaultNewline = LineBreaks.separator(target)
        return true
    }

    private fun restore(step: Step, target: TextFieldValue) {
        format = step.format
        defaultNewline = step.newline
        if (step.saves == saves) {
            changes = step.changedLines
            savedChanges = step.savedLines
            if (bookmarks.isNotEmpty()) bookmarks = lineEdit(value.text, target.text, minOf(value.selection.min, target.selection.min)).follow(bookmarks)
        } else moveMarks(target)
        value = target
        targets = step.targets
    }
    fun undo() {
        if (canUndo) {
            val step = past.removeLast()
            pastCost -= step.cost
            val target = step.value(value.text)
            future.addLast(Step(this, target.text))
            restore(step, target)
        }
    }
    fun redo() {
        if (canRedo) {
            val step = future.removeLast()
            val target = step.value(value.text)
            rememberPrevious(target.text)
            restore(step, target)
        }
    }

    /** What is being written. Typing may continue meanwhile. */
    class Snapshot internal constructor(val text: String, internal val marks: Set<Int>, val format: FileEncoding)
    fun snapshot() = Snapshot(value.text, changes + savedChanges, format)

    /** True while nothing has been changed since [snapshot]. */
    fun shows(snapshot: Snapshot) = value.text == snapshot.text && format === snapshot.format

    /** Call only after [snapshot] is safely in [target]. */
    fun markSaved(snapshot: Snapshot, target: FileMetadata) {
        file = target
        if (name != target.name) detectLanguage(target.name, snapshot.text)
        name = target.name
        setDisk(differs = false)
        original = snapshot.text
        originalFormat = snapshot.format
        originalEnding = LineEnding.detect(snapshot.text)
        greenAtSave = snapshot.marks
        saves++
        if (value.text == snapshot.text) {
            changes = emptySet()
            savedChanges = greenAtSave
        } else {
            val edit = lineEdit(snapshot.text, value.text, value.selection.min)
            changes = edit.mark(emptySet())
            savedChanges = edit.carry(greenAtSave)
        }
    }

    /** The user gave the tab or its file another name. */
    fun rename(newName: String, target: FileMetadata? = file) {
        file = target
        name = newName
        if (target != null || '.' in newName) detectLanguage(newName, value.text)
    }

    /** Takes newer details of the same file, for example that it became read-only. */
    fun refresh(target: FileMetadata) {
        file = target.copy(name = name)
    }

    /** Replaces the text with the current content of the file. Undo brings the previous text back. */
    fun reload(content: DecodedText, target: FileMetadata) {
        val text = value.text
        val caret = value.selection.end
        val start = LineBreaks.start(text, caret)
        // The caret stays on its line, as far as the new text goes.
        var from = 0
        run lines@{ repeat(LineBreaks.countLines(text.substring(0, start)) - 1) {
            val next = LineBreaks.next(content.text, from)
            if (next >= 0) from = next + 1 else return@lines
        } }
        val end = LineBreaks.next(content.text, from).let { if (it < 0) content.text.length else LineBreaks.separatorStart(content.text, it) }
        val at = minOf(from + caret - start, end).let { if (it in 1 until end && content.text[it].isLowSurrogate()) it - 1 else it }
        if (content.text != text || content.format !== format) {
            rememberPrevious(content.text)
            future.clear()
        }
        if (bookmarks.isNotEmpty() && content.text != text) bookmarks = lineEdit(text, content.text, 0).follow(bookmarks)
        file = target
        name = target.name
        detectLanguage(target.name, content.text)
        format = content.format
        originalFormat = content.format
        setDisk(differs = false)
        original = content.text
        originalEnding = content.lineEnding
        defaultNewline = firstNewline(content.text, defaultNewline)
        greenAtSave = emptySet()
        changes = emptySet()
        savedChanges = emptySet()
        saves++
        value = TextFieldValue(content.text, TextRange(at))
        targets = null
    }

    /** Everything needed to bring the tab back after the process ends. The undo history is not kept. */
    fun state() = DocumentState(id, name, language, file, format, originalFormat, firstNewline(value.text, defaultNewline), original, value.text,
        value.selection.start, value.selection.end, changes, savedChanges, greenAtSave, place, look())

    private fun look(): DocumentLook {
        foldingVersion
        val kept = if (folding.hidden.isEmpty) null else folding.follow(value.text).closedOnly()
        return DocumentLook(top, bookmarks, locked, rightToLeft, kept?.from?.asList().orEmpty(), kept?.to?.asList().orEmpty(),
            kept?.cuts?.from?.asList().orEmpty(), kept?.cuts?.to?.asList().orEmpty())
    }
    companion object {
        fun firstNewline(text: String, fallback: String) = LineBreaks.separatorAt(text, LineBreaks.next(text, 0), fallback)

        fun restore(state: DocumentState) = Document(state.name, state.language, state.original, state.file,
            state.format, // Up to 0.8.7 it was wrong for the files of Windows.
            defaultNewline = firstNewline(state.text, state.defaultNewline), id = state.id).apply {
            originalFormat = state.originalFormat
            val length = state.text.length
            value = TextFieldValue(state.text,
                TextRange(state.selectionStart.coerceIn(0, length), state.selectionEnd.coerceIn(0, length)))
            changes = state.changes
            savedChanges = state.savedChanges
            greenAtSave = state.greenAtSave
            place = state.place
            with(state.look) {
                this@apply.top = top.coerceIn(0, length)
                this@apply.bookmarks = bookmarks
                this@apply.locked = locked
                this@apply.rightToLeft = rightToLeft
                val valid = (foldedFrom + foldedTo + cutFrom + cutTo).all { it in 0..length } && foldedFrom.size == foldedTo.size && cutFrom.size == cutTo.size
                if (valid && (foldedFrom.isNotEmpty() || cutFrom.isNotEmpty())) folding = Folding(state.text, state.language, foldedFrom.toIntArray(),
                    foldedTo.toIntArray(), IntArray(foldedFrom.size) { 1 }, BooleanArray(foldedFrom.size) { true }, Hidden(cutFrom.toIntArray(), cutTo.toIntArray()))
            }
            val detected = Languages.detect(state.name, state.original).id
            // Up to 0.3.1 there were only four languages and all others were stored as Text.
            if (state.language in listOf("Text", "HTML", "Python", "JSON")) language = detected
            else languageChosen = language != detected && language != "normal"
        }
    }
}

data class DocumentState(
    val id: String, val name: String, val language: String, val file: FileMetadata?, val format: FileEncoding,
    val originalFormat: FileEncoding, val defaultNewline: String, val original: String, val text: String,
    val selectionStart: Int, val selectionEnd: Int, val changes: Set<Int>, val savedChanges: Set<Int>,
    val greenAtSave: Set<Int>, val place: ScrollPlace = ScrollPlace(),
    val look: DocumentLook = DocumentLook(),
)

/** How a tab was shown. Folded blocks and hidden lines are places in the text, see [Folding]. */
data class DocumentLook(
    val top: Int = 0, val bookmarks: Set<Int> = emptySet(), val locked: Boolean = false, val rightToLeft: Boolean = false,
    val foldedFrom: List<Int> = emptyList(), val foldedTo: List<Int> = emptyList(), val cutFrom: List<Int> = emptyList(), val cutTo: List<Int> = emptyList(),
)

data class ScrollPlace(val row: Float = 0f, val left: Int = 0)

data class SessionState(
    val tabs: List<DocumentState>, val currentId: String, val pinned: List<String>, val colors: Map<String, Int> = emptyMap(),
    /** Names of tabs whose text could not be read. */
    val damaged: List<String> = emptyList(),
    /** Names of tabs that did not fit into the memory. Their texts stay in the storage. */
    val waiting: List<String> = emptyList(),
    val views: ViewState = ViewState(),
)

/** Two views. [places] says for a tab 1 the main one, 2 the other one, 3 both. Without the other one it is empty. */
data class ViewState(val places: Map<String, Int> = emptyMap(), /** The tab seen in the view without the caret. */ val otherId: String = "", val active: Int = 0)
