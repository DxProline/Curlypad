package com.dxproline.editor.ui.editor

import androidx.compose.runtime.saveable.listSaver
import com.dxproline.editor.columns.ColumnNumbers
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.core.net.toUri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.editor.EditorController
import com.dxproline.editor.utils.Summary
import com.dxproline.editor.utils.grouped
import com.dxproline.editor.utils.position
import com.dxproline.editor.utils.utf8Length
import java.text.DateFormat
import java.util.Date

/** View > Summary, with the same lines as Notepad++. Android does not tell when a file was created. */
@Composable
internal fun SummaryDialog(doc: Document, actions: EditorActions, dismiss: () -> Unit) {
    val value = doc.value
    val summary = remember(value) { Summary(value.text, value.selection.min, value.selection.max) }
    val file = doc.file
    val modified by produceState<Long?>(null, file?.uri) { this.value = file?.let { actions.lastModified(it.uri) } }
    AlertDialog(dismiss, title = { Text("Summary") }, text = {
        Text(buildString {
            if (file != null) {
                appendLine("Full file path: " + (file.uri.toUri().lastPathSegment ?: file.name))
                modified?.let { appendLine("Modified: " + DateFormat.getDateTimeInstance().format(Date(it))) }
            }
            appendLine("Characters (without line endings): " + grouped(summary.characters))
            appendLine("Words: " + grouped(summary.words))
            appendLine("Lines: " + grouped(summary.lines))
            appendLine("Document length: " + grouped(summary.length))
            append("${grouped(summary.selectedCharacters)} selected characters (${grouped(summary.selectedBytes)} bytes) " +
                "in ${summary.ranges} ${if (summary.ranges == 1) "range" else "ranges"}")
        })
    }, confirmButton = { TextButton(dismiss) { Text("OK") } })
}

/** File > Rename. [rename] is called only with a changed and usable name. */
@Composable
internal fun RenameDialog(doc: Document, rename: (String) -> Unit, dismiss: () -> Unit) {
    val dot = doc.name.lastIndexOf('.')
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(doc.name, TextRange(0, if (dot > 0) dot else doc.name.length)))
    }
    val focus = remember { FocusRequester() }
    val wanted = name.text.trim()
    // The same characters are forbidden in names of files on the desktop.
    val problem = if (wanted.any { it in "\\/:*?\"<>|" || it < ' ' }) "A name cannot contain \\ / : * ? \" < > |" else null
    fun finish() {
        if (wanted.isEmpty() || problem != null) return
        if (wanted == doc.name) dismiss() else rename(wanted)
    }
    AlertDialog(dismiss, title = { Text("Rename") }, text = {
        val active = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(active) { if (active) focus.requestWhenDrawn() }
        OutlinedTextField(name, { name = it }, Modifier.focusRequester(focus), singleLine = true, label = { Text("New name:") },
            isError = problem != null, supportingText = problem?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { finish() }))
    }, confirmButton = { TextButton(::finish, enabled = wanted.isNotEmpty() && problem == null) { Text("OK") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

/** A Yes and No question. Tapping beside the window answers with [dismiss], which must be the harmless choice. */
@Composable
internal fun Question(title: String, text: String, no: () -> Unit, dismiss: () -> Unit = no, yes: () -> Unit) {
    AlertDialog(dismiss, title = { Text(title) }, text = { Message(text) },
        confirmButton = { TextButton(yes) { Text("Yes") } }, dismissButton = { TextButton(no) { Text("No") } })
}

/** Search > Go to, as GoToLineDlg.cpp in Notepad++. [go] gets the new position of the caret. */
@Composable
internal fun GoToDialog(doc: Document, byOffset: Boolean, choose: (Boolean) -> Unit, go: (Int) -> Unit, dismiss: () -> Unit) {
    var target by rememberSaveable { mutableStateOf("") }
    val value = doc.value
    val focus = remember { FocusRequester() }
    val here = remember(value, byOffset) {
        if (byOffset) utf8Length(value.text, 0, value.selection.end) else position(value.text, value.selection.end).first
    }
    val last = remember(value.text, byOffset) {
        if (byOffset) (utf8Length(value.text) - 1).coerceAtLeast(0) else LineBreaks.countLines(value.text)
    }
    fun jump() {
        // Without a number the window stays open, like on the desktop.
        if (target.isEmpty()) return
        val number = target.toLongOrNull() ?: Long.MAX_VALUE
        go(if (byOffset) EditorController.goToOffset(value.text, number) else EditorController.goToLine(value.text, number))
    }
    AlertDialog(dismiss, title = { Text("Go To...") }, text = {
        // Earlier than its window gets the focus, the field would lose it again to the first button.
        val active = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(active) { if (active) focus.requestWhenDrawn() }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row {
                listOf("Line" to false, "Offset" to true).forEach { (label, mode) ->
                    Row(Modifier.selectable(byOffset == mode) { choose(mode) }.padding(end = 20.dp).heightIn(min = 40.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioButton(byOffset == mode, null)
                        Text(label)
                    }
                }
            }
            Text("You are here: $here")
            OutlinedTextField(target, { target = it.filter { c -> c in '0'..'9' } }, Modifier.focusRequester(focus),
                singleLine = true, label = { Text("You want to go to:") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { jump() }))
            Text("You can't go further than: $last")
        }
    }, confirmButton = { TextButton(::jump) { Text("Go") } },
        dismissButton = { TextButton(dismiss) { Text("I'm going nowhere") } })
}

/** What the Column Editor remembers until the app ends, as Notepad++ does. Numbers are kept as they were typed. */
internal class ColumnForm {
    enum class Base(val label: String, val radix: Int) { DEC("Dec", 10), HEX("Hex", 16), OCT("Oct", 8), BIN("Bin", 2) }
    var numbers by mutableStateOf(false)
    var text by mutableStateOf("")
    var initial by mutableStateOf("1")
    var step by mutableStateOf("1")
    var repeat by mutableStateOf("1")
    var leading by mutableStateOf(ColumnNumbers.Leading.NONE)
    var base by mutableStateOf(Base.DEC)
    var upper by mutableStateOf(false)

    fun value(typed: String) = typed.trim().toLongOrNull(base.radix)?.takeIf { it in 0..Int.MAX_VALUE }
    val ready get() = if (numbers) value(initial) != null && value(step) != null && value(repeat) != null else text.isNotEmpty()

    /** The typed numbers are shown in the new base, as on the desktop. */
    fun change(to: Base, capital: Boolean = upper) {
        val now = listOf(initial, step, repeat).map { value(it) }
        base = to
        upper = capital
        fun show(number: Long?, old: String) = number?.toString(to.radix)?.let { if (capital) it.uppercase() else it } ?: old
        initial = show(now[0], initial)
        step = show(now[1], step)
        repeat = show(now[2], repeat)
    }

    fun piece(): (Int, Int) -> String {
        if (!numbers) return { _, _ -> text }
        var series: ColumnNumbers? = null
        return { i, count -> (series ?: ColumnNumbers(value(initial)!!, value(step)!!, value(repeat)!!, base.radix, upper, leading, count).also { series = it }).at(i) }
    }

    companion object {
        val Saver = listSaver<ColumnForm, String>({ with(it) { listOf(numbers.toString(), text, initial, step, repeat, leading.name, base.name, upper.toString()) } }) { all ->
            ColumnForm().apply {
                numbers = all[0].toBoolean()
                text = all[1]
                initial = all[2]
                step = all[3]
                repeat = all[4]
                leading = ColumnNumbers.Leading.valueOf(all[5])
                base = Base.valueOf(all[6])
                upper = all[7].toBoolean()
            }
        }
    }
}

@Composable
internal fun ColumnEditorDialog(form: ColumnForm, insert: ((Int, Int) -> String) -> Unit, dismiss: () -> Unit) {
    @Composable fun choice(label: String, on: Boolean, enabled: Boolean = true, choose: () -> Unit) =
        Row(Modifier.selectable(on, enabled) { choose() }.heightIn(min = 40.dp).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RadioButton(on, null, enabled = enabled)
            Text(label)
        }
    @Composable fun number(label: String, value: String, change: (String) -> Unit) = OutlinedTextField(value, change, Modifier.fillMaxWidth(), form.numbers,
        singleLine = true, label = { Text(label) }, isError = form.value(value) == null,
        keyboardOptions = KeyboardOptions(keyboardType = if (form.base == ColumnForm.Base.HEX) KeyboardType.Ascii else KeyboardType.Number))
    AlertDialog(dismiss, title = { Text("Column Editor") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            choice("Text to Insert", !form.numbers) { form.numbers = false }
            OutlinedTextField(form.text, { form.text = it.replace("\n", "") }, Modifier.fillMaxWidth(), !form.numbers, singleLine = true, label = { Text("Text") })
            choice("Number to Insert", form.numbers) { form.numbers = true }
            number("Initial number:", form.initial) { form.initial = it }
            number("Increase by:", form.step) { form.step = it }
            number("Repeat:", form.repeat) { form.repeat = it }
            Text("Leading:", Modifier.padding(top = 8.dp))
            FlowRow { ColumnNumbers.Leading.entries.forEach { choice(it.label, form.leading == it, form.numbers) { form.leading = it } } }
            Text("Format")
            FlowRow { ColumnForm.Base.entries.forEach { choice(it.label, form.base == it, form.numbers) { form.change(it) } } }
            if (form.base == ColumnForm.Base.HEX) FlowRow {
                choice("a-f", !form.upper, form.numbers) { form.change(form.base, false) }
                choice("A-F", form.upper, form.numbers) { form.change(form.base, true) }
            }
        }
    }, confirmButton = { TextButton({ insert(form.piece()) }, enabled = form.ready) { Text("OK") } }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}
