package com.dxproline.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dxproline.editor.plugins.Output
import com.dxproline.editor.plugins.Runner
import com.dxproline.editor.ui.components.Strip
import com.dxproline.editor.ui.theme.*

/** What the program of Run > Run Code writes. A tap on an error goes to its line. */
@Composable
internal fun OutputPanel(runner: Runner, canRun: Boolean, asks: Boolean, input: String, change: (String) -> Unit, run: () -> Unit, copy: (String) -> Unit, open: (String) -> Unit, visit: (Int) -> Unit) {
    val output = runner.output
    var asking by remember { mutableStateOf(input.isNotEmpty()) }
    var tooLong by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Strip {
            if (runner.active) PanelButton("Stop") { runner.stop() } else if (canRun) PanelButton("Run", "Run code", click = run)
            if (asks) PanelButton("Input") { asking = !asking }
            PanelButton("Copy", "Copy output", output.lines.isNotEmpty()) { copy(output.text) }
            PanelButton("New tab", "Output to a new tab", output.lines.isNotEmpty()) { open(output.text) }
            PanelButton("Clear", "Clear output", output.lines.isNotEmpty() && !runner.active) { output.clear() }
        }
        if (runner.active) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        if (asks && asking) Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(if (tooLong) "This is too long, the input holds at most 20,000 characters." else "What the program reads, line by line:", fontSize = 12.sp, color = if (tooLong) FailureInk else SoftInk)
            // The field lays out the whole text at once, a very long one would stop the app.
            BasicTextField(input, { if (it != input) { tooLong = it.length > 20_000; if (!tooLong) change(it) } }, Modifier.fillMaxWidth().heightIn(max = 90.dp).background(Paper).border(1.dp, Border).padding(6.dp).semantics { contentDescription = "Input of the program" },
                textStyle = TextStyle(fontFamily = EditorFont, fontSize = 14.sp, color = Ink), cursorBrush = SolidColor(Ink))
        }
        val name = runner.job?.name.orEmpty()
        val status = when (runner.state) {
            Runner.State.IDLE -> "Run Code shows here what a program writes."
            Runner.State.STARTING -> if (runner.job?.plugin in setOf("c", "dotnet")) "Compiling $name, a large program can take a while..." else "Starting $name..."
            Runner.State.RUNNING -> "$name is running..."
            Runner.State.DONE -> "$name finished in ${duration(runner.time)}."
            Runner.State.FAILED -> "$name ended with an error."
            Runner.State.STOPPED -> "$name was stopped."
        }
        Text(status, Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 12.sp, color = if (runner.state == Runner.State.FAILED) FailureInk else SoftInk)
        val list = rememberLazyListState()
        // Follows the output as long as its end is seen.
        val follow by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull().let { it == null || it.index >= list.layoutInfo.totalItemsCount - 2 } } }
        LaunchedEffect(output.lines.size) { if (runner.active && follow && output.lines.isNotEmpty()) list.scrollToItem(output.lines.size) }
        val style = TextStyle(fontFamily = EditorFont, fontSize = 13.sp, lineHeight = 18.sp)
        LazyColumn(Modifier.fillMaxSize().background(CanvasColor), list) {
            items(output.lines.size) { at ->
                val line = output.lines.getOrNull(at) ?: return@items
                val place = if (runner.state == Runner.State.FAILED || line.error) Output.lineIn(line.text) else null
                Text(line.text, Modifier.fillMaxWidth().then(if (place == null) Modifier else Modifier.clickable(onClickLabel = "Go to line $place") { visit(place) }).padding(horizontal = 8.dp),
                    color = if (line.error) FailureInk else CodeInk, style = style, textDecoration = if (place == null) null else TextDecoration.Underline)
            }
            item { if (output.cut) Text("The output was too long, the rest is missing.", Modifier.padding(8.dp), fontSize = 12.sp, color = FailureInk) }
        }
    }
}

private fun duration(ms: Int) = if (ms < 1000) "$ms ms" else "%.1f s".format(java.util.Locale.ROOT, ms / 1000f)
