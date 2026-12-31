package com.dxproline.editor.ui.editor

import com.dxproline.editor.utils.put
import androidx.core.net.toUri
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.utils.wordAt
import com.dxproline.editor.columns.ColumnLimit
import com.dxproline.editor.editor.SearchReport
import com.dxproline.editor.hash.HashAlgorithm
import com.dxproline.editor.macro.Finding
import com.dxproline.editor.macro.MacroText
import com.dxproline.editor.macro.Step
import com.dxproline.editor.redact.CharacterRange
import com.dxproline.editor.redact.Redaction
import com.dxproline.editor.search.SearchMode
import com.dxproline.editor.search.Selection
import androidx.compose.ui.input.pointer.isShiftPressed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import com.dxproline.editor.columns.Multiple
import com.dxproline.editor.columns.Rectangle
import com.dxproline.editor.columns.WordPicker
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.dxproline.editor.data.model.LineBreaks
import com.dxproline.editor.editor.SearchState
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import com.dxproline.editor.R
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.net.Uri
import android.os.Build
import androidx.activity.result.ActivityResultLauncher
import com.dxproline.editor.data.storage.BackupMode
import com.dxproline.editor.data.storage.FolderItem
import com.dxproline.editor.editor.ProjectPanel
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.*
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.storage.Look
import com.dxproline.editor.data.storage.Typing
import com.dxproline.editor.editor.DocumentManager
import com.dxproline.editor.editor.EditResult
import com.dxproline.editor.editor.Folding
import com.dxproline.editor.editor.EditorController
import com.dxproline.editor.lines.EditContext
import com.dxproline.editor.plugins.PluginCatalog
import com.dxproline.editor.lines.BookmarkLines
import com.dxproline.editor.lines.EditMenu
import com.dxproline.editor.lines.splitLines
import com.dxproline.editor.lines.canComment
import com.dxproline.editor.ui.components.*
import com.dxproline.editor.ui.theme.*
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.utils.readableDirectory
import com.dxproline.editor.utils.readablePath
import java.text.DateFormat
import java.util.Date
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun Document.editFromStrip(token: String, typing: Typing = Typing()) {
    val selection = value.selection
    val typed = token.singleOrNull()
    val result = if (typed != null && typing.autoPair && EditorController.isPairCharacter(typed)) {
        EditorController.autoPair(value.text, selection.start, selection.end, typed)
    } else {
        EditorController.symbol(value.text, selection.start, selection.end, token, typing.indent)
    }
    edit(TextFieldValue(result.text, TextRange(result.start, result.end)))
}

private const val NOT_STORED = "Could not save. Check free storage space."
private const val TOO_LARGE = "The text would be too large for the editor. Nothing was changed."

@Preview(name = "Phone", widthDp = 390, heightDp = 820, showBackground = true)
@Preview(name = "Classic wide", widthDp = 1220, heightDp = 674, showBackground = true)
@Composable
fun PhonePreview() = EditorScreen(remember { DocumentManager() })

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(
    manager: DocumentManager,
    actions: EditorActions = object : EditorActions {},
    opening: Boolean = false,
    saving: String? = null,
    message: String? = null,
    conflict: Conflict? = null,
    external: ExternalChange? = null,
) {
    // The picker is another app. These survive even if Android ends this process while it is open.
    var savingAs by rememberSaveable { mutableStateOf<String?>(null) }
    var closeAfterSave by rememberSaveable { mutableStateOf(false) }
    // Close All asks about unsaved tabs one by one. Cancel or a failed save ends it.
    var closeQueue by rememberSaveable { mutableStateOf(emptyList<String>()) }
    /** The tab to return to after such questions. */
    var returnTo by rememberSaveable { mutableStateOf<String?>(null) }
    var savingCopy by rememberSaveable { mutableStateOf(false) }
    // Tabs that Save All still has to write. New ones ask for a place one by one, Cancel ends it.
    var saveQueue by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val creator = rememberLauncherForActivityResult(
        // With a text type some providers would turn main.py into main.py.txt.
        ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val tab = savingAs
        savingAs = null
        if (uri == null || tab == null) {
            closeQueue = emptyList()
            saveQueue = emptyList()
        } else if (savingCopy) actions.saveCopy(tab, uri.toString())
        else actions.saveAs(tab, uri.toString(), closeAfterSave)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        actions.open(uris.map { it.toString() })
    }
    /** What the folder from the system window is for: the workspace or Find in Files. */
    var folderFor by rememberSaveable { mutableStateOf("") }
    /** The panel and the node that the system window was opened for. A process that ends behind it forgets only this. */
    val project = remember { arrayOfNulls<Any>(2) }
    fun forProject(act: (ProjectPanel, ProjectPanel.Node?) -> Unit) {
        val panel = project[0] as? ProjectPanel ?: return
        act(panel, project[1] as? ProjectPanel.Node)
        project.fill(null)
    }
    val projectFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) forProject { panel, node -> node?.let { actions.addToProject(panel, it, uris.map(Uri::toString)) } }
    }
    val projectFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) forProject { panel, node ->
            if (node == null) actions.loadProject(panel, uri.toString()) else {
                panel.point(node, uri.toString())
                actions.addToProject(panel, node, emptyList())
            }
        }
    }
    var projectCopy by remember { mutableStateOf(false) }
    val projectCreator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) forProject { panel, _ -> actions.saveProject(panel, uri.toString(), projectCopy) }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && folderFor == "project") forProject { panel, node -> node?.let { actions.addTreeToProject(panel, it, uri.toString()) } }
        else if (uri != null) actions.openFolder(uri.toString()) { folder ->
            if (folderFor == "search") manager.search.folder = folder
            else if (!actions.workspace.add(folder)) actions.workspace.refresh()
            actions.tidyFolders()
        }
    }
    val sessionCreator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> if (uri != null) actions.saveSession(uri.toString()) }
    val sessionPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) actions.loadSession(uri.toString()) }
    val activity = LocalActivity.current
    val apps = remember(activity) { activity?.let(::OtherApps) }
    /** Open panels in the order of opening and the one that is seen. */
    var panels by rememberSaveable { mutableStateOf(actions.settings.texts("panels")) }
    var panel by rememberSaveable { mutableStateOf(panels.lastOrNull().orEmpty()) }
    LaunchedEffect(panels, panel) { actions.settings.keepTexts("panels", panels.filter { it != panel } + listOf(panel).filter { it in panels }) }
    var confirmFiles by rememberSaveable { mutableStateOf(false) }
    var recyclingId by rememberSaveable { mutableStateOf<String?>(null) }
    val recycling = manager.tabs.firstOrNull { it.id == recyclingId }
    val appName = stringResource(R.string.app_name)
    val defaultSize = with(LocalDensity.current) { if (LocalWindowInfo.current.containerSize.width >= 720.dp.toPx()) 24 else 16 }
    val settings = actions.settings
    val night = settings.look == Look.DARK || settings.look == Look.PHONE && isSystemInDarkTheme()
    // Before anything below asks for a color.
    if (dark != night) dark = night
    settings.appearance.let { if (appearance != it) appearance = it }
    Languages.inDark = night
    // The size of the letters in the theme counts from 10, the usual one of Notepad++.
    val themed = ((if (night) Languages.looks.dark else Languages.looks.light)?.size ?: 10) - 10
    fun sizeOf(view: Int) = (defaultSize + (if (view == 0) settings.zoom else settings.secondZoom) + themed).coerceIn(12, 30)
    val panes = rememberPanes(manager, ::sizeOf)
    val doc = manager.current
    val vertical = panes[manager.view].vertical
    val horizontal = panes[manager.view].horizontal
    val index = panes[manager.view].index
    val value = doc.value
    /** View > Synchronize Vertical and Horizontal Scrolling. */
    var syncVertical by rememberSaveable { mutableStateOf(false) }
    var syncHorizontal by rememberSaveable { mutableStateOf(false) }
    var share by rememberSaveable { mutableFloatStateOf(.5f) }
    val line = index.lineAt(value.selection.end)
    val col = value.selection.end - index.starts[line] + 1
    // Everything the user has set or opened outlives a rotation.
    var closingId by rememberSaveable { mutableStateOf<String?>(null) }
    val closing = manager.tabs.firstOrNull { it.id == closingId }
    var reloadingId by rememberSaveable { mutableStateOf<String?>(null) }
    val reloading = manager.tabs.firstOrNull { it.id == reloadingId }
    var confirmSaveAll by rememberSaveable { mutableStateOf(false) }
    /** The tab and the place where Edit > Begin/End Select was used for the first time. */
    var columnFrom by rememberSaveable { mutableStateOf<Pair<String, Int>?>(null) }
    /** Match Case and Match Whole Word of the last Multi-select, Skip uses them again. */
    var pickBy by rememberSaveable { mutableStateOf(false to false) }
    val numbering = rememberSaveable(saver = ColumnForm.Saver) { ColumnForm() }
    var selectFrom by rememberSaveable { mutableStateOf<Pair<String, Int>?>(null) }
    var info by rememberSaveable { mutableStateOf("") }
    val search = manager.search
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    LaunchedEffect(settings.backdrop) {
        if (settings.backdrop == Backdrop.PICTURE && picture == null) {
            val loaded = Backdrops.load(context)
            if (picture == null && settings.backdrop == Backdrop.PICTURE) picture = loaded
        }
    }
    /** Raised with every request for the Find window, its field then takes the focus. */
    var searchOpened by rememberSaveable { mutableIntStateOf(0) }
    var confirmReplaceAll by rememberSaveable { mutableStateOf(false) }
    var window by rememberSaveable { mutableStateOf<String?>(null) }
    val macros = actions.macros
    val completion = remember { Completion() }
    val idle = remember { Completion() }
    LaunchedEffect(doc.language) {
        completion.index = null
        completion.index = actions.dictionaries.of(doc.language)
    }
    val menuIds = macros.ids
    val imports = actions.imports
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        imports?.picked(uri?.toString())
    }
    val received = imports?.result
    LaunchedEffect(received) {
        if (received != null) {
            if (received.languages.isEmpty()) imports.receive(received) { info = it.message.orEmpty() }
            else window = "User Languages"
        }
    }
    val exported = rememberSaveable { mutableStateOf("") }
    val smallCreator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val text = exported.value
        // Otherwise it would stay in the state of the app until its end.
        exported.value = ""
        if (uri != null) scope.launch { if (!actions.writeText(uri.toString(), text)) info = "The file could not be written." }
    }
    fun chooseImport(kind: EditorImports.Kind) {
        if (imports == null || !imports.begin(kind)) return
        try {
            importPicker.launch(arrayOf(if (kind == EditorImports.Kind.PICTURE) "image/*" else "*/*"))
        } catch (_: ActivityNotFoundException) {
            imports.picked(null)
            info = "No system document picker is available."
        }
    }
    /** The language that Run Code had no plugin for. */
    var wanted by rememberSaveable { mutableStateOf<String?>(null) }
    val packagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) actions.plugins?.installFrom { context.contentResolver.openInputStream(uri) }
    }
    fun importTheme() = chooseImport(EditorImports.Kind.THEME)
    var playing by remember { mutableStateOf<Job?>(null) }
    /** Work that a command has started. A macro waits for it before its next step. */
    val pending = remember { arrayOfNulls<Job>(1) }
    val savingNow = rememberUpdatedState(saving)
    /** The commands of a macro. They come later than the functions that need them. */
    val act = remember { arrayOf<(String) -> Unit>({}) }
    val look = remember { arrayOf<suspend (Step.Search) -> Boolean>({ false }) }
    /** The macro or the command of the Run menu whose name and keys are being changed. */
    var changing by rememberSaveable { mutableStateOf("") }
    var overtype by rememberSaveable { mutableStateOf(false) }
    /** Full screen, Post-It or Distraction Free, by the name of its command. */
    var screen by rememberSaveable { mutableStateOf<String?>(null) }
    var goByOffset by rememberSaveable { mutableStateOf(false) }
    // Raised to bring the caret or a found text into view, for each view apart.
    val reveals = remember { mutableStateListOf(0, 0) }
    fun reveal() { reveals[manager.view]++ }
    // A jump of the search belongs to the view that had the caret then.
    val jumps = remember { intArrayOf(search.jumps, 0, 0) }
    if (jumps[0] != search.jumps) {
        jumps[1 + manager.view] += search.jumps - jumps[0]
        jumps[0] = search.jumps
    }
    val focuses = remember { List(2) { FocusRequester() } }
    /** The text of the view with the caret. */
    val focus = remember(manager) { object { fun requestFocus() = focuses[manager.view].requestFocus() } }
    val typing = remember { arrayOf(false) }
    val findFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val keysHeld by rememberUpdatedState(LocalWindowInfo.current.keyboardModifiers)
    // New results need the place that the keyboard takes.
    val newest = search.reports.firstOrNull()
    val shownReport = remember { arrayOf(newest) }
    LaunchedEffect(newest) {
        if (newest != null && newest !== shownReport[0] && search.showReports) keyboard?.hide()
        shownReport[0] = newest
    }
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val keyboardShown by rememberUpdatedState(WindowInsets.isImeVisible)
    val lastView = remember { intArrayOf(manager.view) }
    // Read while the views change. The field that had the keys may be gone when the effect starts.
    val typed = remember(manager.view) { typing[0] }
    LaunchedEffect(manager.view) {
        if (lastView[0] == manager.view) return@LaunchedEffect
        lastView[0] = manager.view
        // The keys go where the caret is. Scrolling the other view alone must not bring the keyboard up.
        if (typed) {
            val shown = keyboardShown
            // The field of a view that has just opened is made within the next frames.
            for (frame in 1..MOST_FRAMES) {
                withFrameNanos { }
                if (focuses[manager.view].requestFocus(FocusDirection.Enter)) break
            }
            if (!shown) keyboard?.hide()
        }
    }
    fun requestClose(tab: Document) {
        // The document stays open in the other view.
        if (manager.isClone(tab)) return manager.leave(tab, manager.view)
        if (tab.modified) closingId = tab.id else manager.close(tab)
    }
    fun closeAll(tabs: List<Document>) {
        returnTo = manager.current.id
        manager.closeUnmodified(tabs)
        closeQueue = tabs.filter { it.modified }.map { it.id }
    }
    LaunchedEffect(closeQueue, closingId, saving, savingAs, message, conflict) {
        if (closeQueue.isEmpty() || closingId != null || saving != null || savingAs != null) return@LaunchedEffect
        val next = manager.tabs.firstOrNull { it.modified && it.id in closeQueue }
        if (message != null || conflict != null) closeQueue = emptyList()
        else if (next == null) {
            closeQueue = emptyList()
            manager.tabs.firstOrNull { it.id == returnTo }?.let { manager.current = it }
        }
        else {
            manager.current = next
            closingId = next.id
        }
    }

    fun saveAs(tab: Document, closeAfter: Boolean, copy: Boolean = false) {
        savingAs = tab.id
        savingCopy = copy
        closeAfterSave = closeAfter
        try {
            val name = if ('.' in tab.name) tab.name else tab.name + ".txt"
            // With the same name Android would make "a.txt (1)", which is no text file anymore.
            creator.launch(if (copy && !tab.isNew) name.substringBeforeLast('.') + " - Copy." + name.substringAfterLast('.') else name)
        } catch (_: ActivityNotFoundException) {
            savingAs = null
            saveQueue = emptyList()
            info = "No system document picker is available."
        }
    }

    fun save(tab: Document, closeAfter: Boolean = false) {
        if (tab.file?.canWrite == true && !tab.fileMissing) actions.save(tab, closeAfter) else saveAs(tab, closeAfter)
    }

    fun saveAll() {
        saveQueue = manager.tabs.filter { it.modified }.map { it.id }
    }

    LaunchedEffect(saveQueue, saving, savingAs, message, conflict, external, info) {
        if (saveQueue.isEmpty() || saving != null || savingAs != null || message != null || conflict != null ||
            external != null || info.isNotEmpty()) return@LaunchedEffect
        val tab = manager.tabs.firstOrNull { it.id == saveQueue.first() }
        saveQueue = saveQueue.drop(1)
        if (tab == null || !tab.modified) return@LaunchedEffect
        // The picker shows only a name, so the tab it belongs to is opened behind it.
        if (tab.file?.canWrite != true || tab.fileMissing) manager.current = tab
        save(tab)
    }

    // Another tab may have been changed long ago, so its file is checked when the user comes to it.
    LaunchedEffect(doc.id) { actions.checkFiles() }

    /** The last copied column. Pasted at a single caret it makes a column again. */
    val copiedColumn = remember { arrayOfNulls<String>(1) }
    fun paste(doc: Document, clip: String): Boolean = when {
        doc.targets != null -> doc.multiPaste(clip, settings.tabSize)
        clip.replace("\r\n", "\n") == copiedColumn[0] && doc.value.selection.collapsed -> doc.pasteColumn(clip, settings.tabSize)
        else -> {
            val from = doc.value.selection.min
            val piece = doc.withNewlinesOf(clip)
            val text = doc.value.text.replaceRange(from, doc.value.selection.max, piece)
            fitsEditor(text).also { if (it) doc.edit(TextFieldValue(text, TextRange(from + piece.length))) }
        }
    }

    /** False when the clipboard did not take the text. */
    fun put(text: String): Boolean {
        if (text.isEmpty()) return false
        try {
            clipboard.put(ClipData.newPlainText("Text", text))
            if (clipboard.primaryClip?.getItemAt(0)?.text?.toString() == text) return true
        } catch (_: RuntimeException) {
            // Android limits the clipboard to about 1 MB.
        }
        info = "The selected text is too large for the clipboard."
        return false
    }

    /** Without a selection Notepad++ copies or cuts the whole current line. */
    fun copy(cut: Boolean) {
        val doc = manager.current
        val value = doc.value
        val text = value.text
        if (doc.targets != null) {
            val piece = doc.multiCopy(settings.tabSize)
            if (piece == null) info = "The selected text is too large for the clipboard."
            if (piece.isNullOrEmpty() || !put(piece)) return
            copiedColumn[0] = piece.replace("\r\n", "\n").takeIf { doc.targets is Rectangle }
            if (cut) doc.multiType("", settings.tabSize)
            return
        }
        copiedColumn[0] = null
        var from = value.selection.min
        var to = value.selection.max
        if (from == to) {
            from = LineBreaks.start(text, from)
            to = LineBreaks.next(text, to).let { if (it < 0) text.length else it + 1 }
        }
        if (from == to) return
        try {
            val piece = text.substring(from, to)
            clipboard.put(ClipData.newPlainText("Text", piece))
            // Some clipboard services silently refuse large transfers. Never remove the only copy.
            if (cut && clipboard.primaryClip?.getItemAt(0)?.text?.toString() != piece) {
                info = "The selected text is too large for the clipboard."
                return
            }
        } catch (_: RuntimeException) {
            // Android limits the clipboard to about 1 MB. Without a copy nothing may be cut.
            info = "The selected text is too large for the clipboard."
            return
        }
        if (cut) doc.edit(TextFieldValue(text.removeRange(from, to), TextRange(from)))
    }

    fun play(steps: List<Step>, times: Int?) {
        if (playing != null || macros.recording || steps.isEmpty()) return
        var tab = manager.current
        var start = tab.value
        val host = object : MacroHost {
            override fun begin(): MacroText {
                tab = manager.current
                start = tab.value
                val clip = try {
                    clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
                } catch (_: RuntimeException) {
                    ""
                }
                return MacroText(start.text, start.selection.start, start.selection.end,
                    EditContext(tab.language, tab.withNewlinesOf("\n"), settings.tabSize, settings.indentWithTabs), tab.withNewlinesOf(clip), maxLength = MAX_CHARS)
            }
            override fun commit(text: MacroText): Boolean {
                val problem = when {
                    tab !in manager.tabs || tab.value.text != start.text -> "The text was changed meanwhile. The macro was stopped."
                    text.text != start.text && !fitsEditor(text.text) -> TOO_LARGE
                    else -> null
                }
                if (problem != null) {
                    info = problem
                    return false
                }
                if (text.clipChanged && !put(text.clip)) return false
                if (text.text != start.text || TextRange(text.anchor, text.caret) != tab.value.selection || tab.targets != null)
                    tab.edit(TextFieldValue(text.text, TextRange(text.anchor, text.caret)))
                reveal()
                return true
            }
            override suspend fun command(name: String) {
                act[0](name)
                pending[0]?.join()
                withTimeoutOrNull(300.milliseconds) { snapshotFlow { savingNow.value }.first { it != null } }.takeIf { name.startsWith("Save") }
                withTimeoutOrNull(30_000.milliseconds) { snapshotFlow { savingNow.value }.first { it == null } }
            }
            override suspend fun search(step: Step.Search) = look[0](step)
            override fun commandOf(id: Int) = menuIds?.commandOf(id)
        }
        // Started only after it is stored. A short macro could be over before that and would then block the next one.
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            playMacro(steps, times, tab.language, host)?.let { info = it }
        }
        playing = job
        // Also when it was stopped before it could begin.
        job.invokeOnCompletion { playing = null }
        job.start()
    }

    fun runLine(line: String) {
        val doc = manager.current
        val ready = expandVariables(line, doc, doc.file?.let { readablePath(it.uri) } ?: doc.name)
        (if (isAddress(ready)) apps?.web(ready) else apps?.launch(ready))?.let { info = it }
    }

    fun copyMarked(style: Int?) { put(search.marked(style)) }

    fun toggleBookmark(tab: Document, line: Int) { tab.bookmarks = if (line in tab.bookmarks) tab.bookmarks - line else tab.bookmarks + line }

    /** Without the Find window there is no other place for the message. */
    fun tellFailure() {
        val status = search.status
        if (search.page == null && status?.tone == SearchState.Tone.FAILED) info = status.text
    }

    fun closePanel(name: String) {
        panels = panels - name
        if (panel == name) panel = panels.lastOrNull().orEmpty()
    }
    fun showPanel(name: String) {
        if (name !in panels) panels = panels + name
        panel = name
    }
    /** Run > Run Code runs the selected text or the whole document. */
    fun runCode() {
        val plugins = actions.plugins ?: return
        val doc = manager.current
        // The list is read right after the start of the app.
        if (plugins.installed == null) return
        if (!plugins.runs(doc.language)) {
            info = "This text has no language that Curlypad can run. Choose its language in the Language menu. The Plugins window shows what can be run."
            return
        }
        val plugin = plugins.installedFor(doc.language)
        if (plugin == null) {
            wanted = doc.language
            window = "Plugins"
            return
        }
        if (doc.targets != null) {
            info = "Run Code needs one selection in one piece. Without a selection it runs the whole file."
            return
        }
        val value = doc.value
        val part = !value.selection.collapsed
        val code = if (part) value.text.substring(value.selection.min, value.selection.max) else value.text
        val before = if (part) value.text.let { LineBreaks.countLines(it.substring(0, value.selection.min)) - 1 } else 0
        // A piece from the middle of a PHP file is still PHP.
        val whole = if (part && doc.language == "php" && "<?" !in code) "<?php $code" else code
        keyboard?.hide()
        showPanel("Output")
        plugins.run(plugin, doc.name, whole, doc.language, plugins.input, before, doc.id)
    }
    /** Goes to a line that the output tells about, counted from the start of what was run. */
    fun visitCode(number: Int) {
        val job = actions.plugins?.runner?.job ?: return
        val tab = manager.tabs.firstOrNull { it.id == job.document } ?: return
        manager.current = tab
        val lines = LineIndex(tab.value.text)
        tab.edit(tab.value.copy(selection = TextRange(lines.starts[(job.firstLine + number - 1).coerceIn(0, lines.lines - 1)]), composition = null))
        reveal()
    }
    val projectCalls = remember {
        fun <T> choose(panel: ProjectPanel, node: ProjectPanel.Node?, window: ActivityResultLauncher<T>, input: T) {
            project[0] = panel
            project[1] = node
            try {
                window.launch(input)
            } catch (_: ActivityNotFoundException) {
                info = "No system document picker is available."
            }
        }
        val any = arrayOf("*/*")
        ProjectCalls({ actions.open(listOf(it)) }, { panel, node -> choose(panel, node, projectFiles, any) },
            { panel, node -> folderFor = "project"; choose(panel, node, folderPicker, null) }, { panel, node -> choose(panel, node, projectFile, any) },
            { choose(it, null, projectFile, any) }, { panel -> panel.file?.let { actions.loadProject(panel, it.uri) } },
            { panel -> panel.file?.let { actions.saveProject(panel, it.uri) } },
            { panel, copy -> projectCopy = copy; choose(panel, null, projectCreator, panel.file?.name ?: "workspace.xml") }) { panel ->
            search.open(SearchState.Page.FILES)
            search.folder = FolderItem(panel.address, panel.title, folder = true)
            searchOpened++
        }
    }
    if ("Clipboard History" in panels) {
        val focused = LocalWindowInfo.current.isWindowFocused
        // Android shows the clipboard only to the app that is used right now.
        DisposableEffect(focused) {
            fun look() {
                if (!focused) return
                val clip = clipboard.primaryClip ?: return
                // A password manager marks its texts.
                if (Build.VERSION.SDK_INT >= 33 && clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) return
                if (clip.itemCount > 0) clip.getItemAt(0).text?.toString()?.let(manager::keepClip)
            }
            val listener = ClipboardManager.OnPrimaryClipChangedListener(::look)
            look()
            clipboard.addPrimaryClipChangedListener(listener)
            onDispose { clipboard.removePrimaryClipChangedListener(listener) }
        }
    }
    fun chooseFolder(use: String, start: String? = null) {
        folderFor = use
        try {
            folderPicker.launch(start?.toUri())
        } catch (_: ActivityNotFoundException) {
            info = "No system document picker is available."
        }
    }
    /** Opens the file of a found place when it is not in a tab. */
    fun visit(report: SearchReport, file: SearchReport.File, index: Int) {
        if (search.visit(report, file, index)) return
        val uri = file.uri
        if (uri == null) info = "\"${file.name}\" is closed." else actions.open(listOf(uri)) { search.visit(report, file, index) }
    }

    fun runSearch(command: SearchCommand) {
        when (command) {
            SearchCommand.FIND_IN_FILES, SearchCommand.REPLACE_IN_FILES -> {
                if (search.folder == null) chooseFolder("search")
                else if (command == SearchCommand.REPLACE_IN_FILES) confirmFiles = true
                else scope.launch { actions.searchFiles(replace = false) }
                return
            }
            SearchCommand.STOP -> return search.stop()
            SearchCommand.CHOOSE_FOLDER -> return chooseFolder("search", search.folder?.uri)
            SearchCommand.FOLDER_OF_FILE -> {
                val uri = manager.current.file?.uri ?: return
                scope.launch { actions.workspace.folderOf(uri)?.let { search.folder = it } ?: chooseFolder("search", uri) }
                return
            }
            SearchCommand.CLEAR_MARKS -> return search.clear(0)
            SearchCommand.COPY_MARKS -> return copyMarked(0)
            SearchCommand.REPLACE_ALL_OPEN -> { confirmReplaceAll = true; return }
            else -> {}
        }
        val number = when (command) {
            SearchCommand.NEXT -> Finding.NEXT
            SearchCommand.PREVIOUS -> if (search.backwards) Finding.FORWARD else Finding.PREVIOUS
            SearchCommand.COUNT -> Finding.COUNT
            SearchCommand.FIND_ALL -> Finding.FIND_ALL
            SearchCommand.FIND_ALL_OPEN -> Finding.FIND_ALL_OPEN
            SearchCommand.REPLACE -> Finding.REPLACE
            SearchCommand.REPLACE_ALL -> Finding.REPLACE_ALL
            SearchCommand.MARK_ALL -> Finding.MARK_ALL
            else -> 0
        }
        if (macros.recording && number > 0 && search.needle.isNotEmpty()) with(search) {
            fun flag(on: Boolean, value: Int) = if (on) value else 0
            macros.record(Step.Search(needle, replacement.takeIf { number == Finding.REPLACE || number == Finding.REPLACE_ALL }, mode.ordinal,
                flag(wholeWord, Finding.WHOLE_WORD) + flag(matchCase, Finding.MATCH_CASE) + flag(purge, Finding.PURGE) + flag(inSelection, Finding.IN_SELECTION) +
                    flag(wrap, Finding.WRAP) + flag(!backwards, Finding.DOWN) + flag(dotMatchesNewline, Finding.DOT_NEWLINE), number))
        }
        scope.launch {
            when (command) {
                SearchCommand.NEXT -> search.find()
                SearchCommand.PREVIOUS -> search.find(back = !search.backwards)
                SearchCommand.COUNT -> search.count()
                SearchCommand.FIND_ALL -> search.findAll(everywhere = false)
                SearchCommand.FIND_ALL_OPEN -> search.findAll(everywhere = true)
                SearchCommand.REPLACE -> search.replace(::fitsEditor)
                SearchCommand.REPLACE_ALL -> search.replaceAll(::fitsEditor)
                else -> search.markAll()
            }
        }
    }

    look[0] = { step ->
        // The window gets its own texts back then.
        val old = with(search) { listOf(needle, mode, matchCase, wholeWord, wrap, dotMatchesNewline, purge, inSelection, backwards) }
        with(search) {
            needle = step.needle
            mode = SearchMode.entries[step.mode]
            matchCase = step.flags and Finding.MATCH_CASE != 0
            wholeWord = step.flags and Finding.WHOLE_WORD != 0
            wrap = step.flags and Finding.WRAP != 0
            dotMatchesNewline = step.flags and Finding.DOT_NEWLINE != 0
            purge = step.flags and Finding.PURGE != 0
            inSelection = step.flags and Finding.IN_SELECTION != 0
            backwards = step.flags and Finding.DOWN == 0
        }
        try {
            when (step.command) {
                Finding.MARK_ALL -> { search.markAll(); true }
                Finding.FIND_ALL, Finding.FIND_ALL_OPEN -> { search.findAll(everywhere = step.command == Finding.FIND_ALL_OPEN); true }
                else -> {
                    info = "The macro contains a search (${step.command}) that this app does not repeat. It was stopped there."
                    false
                }
            }
        } finally {
            with(search) {
                needle = old[0] as String
                mode = old[1] as SearchMode
                matchCase = old[2] as Boolean
                wholeWord = old[3] as Boolean
                wrap = old[4] as Boolean
                dotMatchesNewline = old[5] as Boolean
                purge = old[6] as Boolean
                inSelection = old[7] as Boolean
                backwards = old[8] as Boolean
            }
        }
    }

    fun closeSearch() {
        search.page = null
        focus.requestFocus()
    }

    // Compose may keep calling an older instance of this function: references to it count as equal, whatever they
    // captured. So it must read the tab and the zoom from state here, or it would act on the previous tab.
    fun runAction(name: String) {
        val doc = manager.current
        val value = doc.value
        fun later(work: suspend CoroutineScope.() -> Unit) { pending[0] = scope.launch(block = work) }
        if (macros.recording) menuIds?.toRecord(name)?.let { if (doc.targets != null) macros.skip() else macros.record(Step.Menu(it)) }
        /** A long text is worked on elsewhere. If the user changes it in the meantime, the result is dropped. */
        fun compute(tab: Document, work: () -> EditResult?) {
            fun use(result: EditResult?) {
                if (result == null || tab.value.text != value.text || tab.value.selection != value.selection) return
                if (!fitsEditor(result.text)) info = TOO_LARGE
                else {
                    tab.edit(TextFieldValue(result.text, TextRange(result.start, result.end)))
                    reveal()
                }
            }
            if (value.text.length < 10_000) use(work()) else later { use(withContext(Dispatchers.Default) { work() }) }
        }
        fun lineEnd() = LineIndex(doc.value.text).let { it.end(it.lineAt(doc.value.selection.end)) }
        /** Finds the blocks first, the last ones may be a moment older than the text. */
        fun fold(change: (Folding) -> Folding) {
            val tab = doc
            val language = tab.language
            if (foldKind(language) == null) {
                info = "The language of this document has no blocks to fold."
                return
            }
            later {
                val text = tab.value.text
                val found = withContext(Dispatchers.Default) { findFolds(LineIndex(text), language) } ?: return@later
                if (tab.value.text == text && tab.language == language) tab.fold(change(found.keep(tab.currentFolding())))
            }
        }
        fun goToLine(line: Int?) {
            if (line == null) return
            val lines = LineIndex(value.text)
            doc.edit(value.copy(selection = TextRange(lines.starts[line.coerceIn(0, lines.lines - 1)]), composition = null))
            reveal()
        }
        /** Bookmarks belong to lines and the result knows where they are now. */
        fun rewrite(result: BookmarkLines.Result) {
            if (!fitsEditor(result.text)) info = TOO_LARGE
            else if (!doc.readOnly) {
                doc.edit(TextFieldValue(result.text, TextRange(result.caret)))
                doc.bookmarks = result.bookmarks
                reveal()
            }
        }
        fun insert(text: String) = compute(doc) {
            EditResult(value.text.replaceRange(value.selection.min, value.selection.max, text), value.selection.min + text.length)
        }
        fun web(address: String) { apps?.web(address)?.let { info = it } }
        fun zoomTo(level: Int) {
            if (manager.view == 0 || settings.syncZoom) settings.zoom = level
            if (manager.view == 1 || settings.syncZoom) settings.secondZoom = level
        }
        fun zoomBy(step: Int) = zoomTo(((if (manager.view == 0) settings.zoom else settings.secondZoom) + defaultSize + themed + step).coerceIn(12, 30) - defaultSize - themed)
        if (name.startsWith(NppMenu.RECENT)) {
            manager.recent.getOrNull(name.removePrefix(NppMenu.RECENT).toInt())?.let { actions.open(listOf(it.uri)) }
            return
        }
        when {
            name.startsWith(Macros.MACRO) -> return macros.saved.firstOrNull { Macros.MACRO + it.name == name }?.let {
                if (it.incomplete) info = "This macro contains actions that this app does not have." else play(it.steps, 1)
            } ?: Unit
            name.startsWith(Macros.RUN) -> return macros.commands.firstOrNull { Macros.RUN + it.name == name }?.let { runLine(it.line) } ?: Unit
            name.startsWith(NppMenu.TOOLS) -> {
                if (!name.endsWith("clipboard")) window = name
                else if (doc.targets == null && !value.selection.collapsed) {
                    val algorithm = HashAlgorithm.entries.first { it.jca == name.split('/')[1] }
                    val text = value.text.substring(value.selection.min, value.selection.max)
                    later {
                        try {
                            put(withContext(Dispatchers.Default) { digests(text, algorithm, lines = false) })
                        } catch (_: java.nio.charset.CharacterCodingException) {
                            info = "This text cannot be written in UTF-8."
                        }
                    }
                }
                return
            }
            name.startsWith(NppMenu.TAB) -> return manager.tabCommand(name.removePrefix(NppMenu.TAB))
            name.startsWith(NppMenu.LANGUAGE) -> return doc.chooseLanguage(Languages.ofMenu(name.removePrefix(NppMenu.LANGUAGE))!!.id)
            name.startsWith(NppMenu.STYLE_ALL) || name.startsWith(NppMenu.STYLE_ONE) -> {
                later { search.style(NppMenu.styleOf(name)!!, name.startsWith(NppMenu.STYLE_ALL)) }
                return
            }
            name.startsWith(NppMenu.CLEAR_STYLE) -> return search.clear(NppMenu.styleOf(name))
            name.startsWith(NppMenu.JUMP_UP) || name.startsWith(NppMenu.JUMP_DOWN) ->
                return search.jumpToMark(NppMenu.styleOf(name)!!, name.startsWith(NppMenu.JUMP_UP))
            name.startsWith(NppMenu.COPY_STYLED) -> return copyMarked(NppMenu.styleOf(name))
            name.startsWith(NppMenu.EOL) -> {
                val target = NppMenu.lineEndings.entries.first { it.value == name.removePrefix(NppMenu.EOL) }.key
                if (doc.convertLineEndings(target, MAX_CHARS)) reveal() else info = TOO_LARGE
                return
            }
            name.startsWith("Encoding/") -> return NppMenu.encodingOf(name)!!.let { (target, convert) -> actions.encode(doc, target, convert) }
            name.startsWith(NppMenu.FOLD_LEVEL) || name.startsWith(NppMenu.UNFOLD_LEVEL) -> {
                val level = name.substringAfterLast('/').toInt()
                val close = name.startsWith(NppMenu.FOLD_LEVEL)
                fold { blocks -> blocks.closing { if (blocks.levels[it] == level) close else blocks.isClosed(it) } }
                return
            }
            name.removePrefix(NppMenu.EDIT) in EditMenu.labels && name.startsWith(NppMenu.EDIT) -> {
                val label = name.removePrefix(NppMenu.EDIT)
                if (label.startsWith("Comment/") && !canComment(label, doc.language)) {
                    info = "This language has no comments of this kind."
                    return
                }
                val context = EditContext(doc.language, doc.defaultNewline, settings.tabSize, settings.indentWithTabs)
                compute(doc) { EditMenu.run(label, value.text, value.selection.start, value.selection.end, context) }
                return
            }
            name.startsWith(NppMenu.BOOKMARK) -> {
                val lines = BookmarkLines(value.text, doc.bookmarks)
                val here = LineIndex(value.text).lineAt(value.selection.end)
                when (name.removePrefix(NppMenu.BOOKMARK)) {
                    "Toggle Bookmark" -> toggleBookmark(doc, here)
                    "Next Bookmark" -> goToLine(BookmarkLines.next(doc.bookmarks, here, back = false))
                    "Previous Bookmark" -> goToLine(BookmarkLines.next(doc.bookmarks, here, back = true))
                    "Clear All Bookmarks" -> doc.bookmarks = emptySet()
                    "Cut Bookmarked Lines" -> if (put(lines.copy())) rewrite(lines.remove(true, value.selection.end))
                    "Copy Bookmarked Lines" -> put(lines.copy())
                    "Paste to (Replace) Bookmarked Lines" -> clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.let {
                        rewrite(lines.replace(doc.withNewlinesOf(it.toString()), value.selection.end))
                    }
                    "Remove Bookmarked Lines" -> rewrite(lines.remove(true, value.selection.end))
                    "Remove Non-Bookmarked Lines" -> rewrite(lines.remove(false, value.selection.end))
                    "Inverse Bookmarks" -> doc.bookmarks = (0 until LineBreaks.countLines(value.text)).toSet() - doc.bookmarks
                }
                return
            }
            name.startsWith(NppMenu.CHANGES) -> {
                if (name.endsWith("Clear Change History")) doc.clearHistory()
                else goToLine(BookmarkLines.nextBlock(doc.changes + doc.savedChanges, LineIndex(value.text).lineAt(value.selection.end), "Previous" in name))
                return
            }
            name.startsWith(NppMenu.READ_ONLY) -> {
                when (name.removePrefix(NppMenu.READ_ONLY)) {
                    "Read-Only on Current Document" -> doc.locked = !doc.locked
                    "Read-Only for All Documents" -> manager.tabs.forEach { it.locked = true }
                    else -> manager.tabs.forEach { it.locked = false }
                }
                return
            }
            name.startsWith(NppMenu.SYMBOLS) -> {
                with(settings) {
                    when (name.removePrefix(NppMenu.SYMBOLS)) {
                        "Show Space and Tab" -> showSpaces = !showSpaces
                        "Show End of Line" -> showLineEnds = !showLineEnds
                        "Show Non-Printing Characters" -> showNonPrinting = !showNonPrinting
                        "Show Control Characters & Unicode EOL" -> showControls = !showControls
                        "Show Wrap Symbol" -> showWrapSymbol = !showWrapSymbol
                        else -> {
                            val all = !(showSpaces && showLineEnds && showNonPrinting && showControls)
                            showSpaces = all
                            showLineEnds = all
                            showNonPrinting = all
                            showControls = all
                        }
                    }
                }
                return
            }
            name.startsWith(NppMenu.SELECT_ALL) || name.startsWith(NppMenu.SELECT_NEXT) -> {
                val label = name.substringAfterLast('/')
                pickBy = (label.startsWith("Match Case")) to (label.startsWith("Match") && label.endsWith("Whole Word") || "Whole Word Only" in label)
                val picker = WordPicker(value.text, pickBy.first, pickBy.second)
                val cursors = doc.cursors(settings.tabSize)
                try {
                    (if (name.startsWith(NppMenu.SELECT_ALL)) picker.all(cursors.first()) else picker.next(cursors))?.let {
                        doc.select(Multiple(it), settings.tabSize)
                        reveal()
                        focus.requestFocus()
                    }
                } catch (_: ColumnLimit) {
                    info = "The text is in too many places."
                }
                return
            }
            name.startsWith(NppMenu.SORT) -> return manager.sort(name.removePrefix(NppMenu.SORT))
            name.startsWith(NppMenu.CLOSE) -> return closeAll(manager.toClose(name.removePrefix(NppMenu.CLOSE)))
        }
        when (name) {
            NppMenu.FULL_SCREEN, NppMenu.POST_IT, NppMenu.DISTRACTION_FREE -> {
                screen = if (screen == name) null else name
                return
            }
            "Word wrap" -> { settings.wordWrap = !settings.wordWrap; return }
            "RTL", "LTR" -> { doc.rightToLeft = name == "RTL"; return }
            "Hide Lines" -> {
                val lines = LineIndex(value.text)
                // As in Notepad++, the first and the last line always stay.
                val from = maxOf(1, lines.lineAt(value.selection.min))
                val to = minOf(lines.lines - 2, lines.lineAt(value.selection.max))
                if (from <= to) doc.fold(doc.currentFolding().hide(lines.end(from - 1), lines.end(to)))
                return
            }
            "Start Recording", "Stop Recording" -> {
                if (macros.recording) {
                    macros.stop()
                    if (macros.skipped) info = "Edits at several places at once cannot be recorded. The macro does not contain them."
                } else if (playing == null) {
                    // A macro knows only one caret.
                    if (doc.targets != null) doc.edit(doc.value)
                    macros.start()
                }
                return
            }
            "Playback" -> return play(macros.current, 1)
            "Import Theme" -> return importTheme()
            "Npp Languages" -> return web("https://github.com/notepad-plus-plus/userDefinedLanguages")
            "Style Configurator", "Shortcut Mapper", "User Languages", "Save Macro", "Multi Macro", "Run", "Debug Info", "Characters in Range", NppMenu.CHANGE_MACRO, NppMenu.CHANGE_COMMAND -> { window = name; return }
            "Function Completion", "Word Completion" -> {
                if (doc.targets != null) return
                if (name == "Function Completion" && completion.index == null) info = "There is no list of functions for the language of this document."
                else {
                    completion.asked = if (name == "Word Completion") Completion.Asked.WORD else Completion.Asked.FUNCTION
                    focus.requestFocus()
                }
                return
            }
            "Parameters Hint", "Previous Hint", "Next Hint" -> {
                if (completion.index == null) info = "There is no list of functions for the language of this document."
                else {
                    // The menu takes the keyboard, which closes the hint. So the other two show it again.
                    completion.showHint(when (name) { "Next Hint" -> completion.overload + 1; "Previous Hint" -> completion.overload - 1; else -> 0 }, command = true)
                    focus.requestFocus()
                }
                return
            }
            "Paste HTML" -> {
                val html = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.htmlText
                if (html.isNullOrEmpty()) info = "The clipboard holds no HTML." else if (!paste(doc, html)) info = TOO_LARGE
                reveal()
                return
            }
            // A text here is exactly what is in the file, so only the line endings must not be converted.
            "Copy Binary", "Cut Binary" -> {
                if (doc.targets == null && !value.selection.collapsed && put(value.text.substring(value.selection.min, value.selection.max)) && name == "Cut Binary")
                    doc.edit(TextFieldValue(value.text.removeRange(value.selection.min, value.selection.max), TextRange(value.selection.min)))
                return
            }
            "Paste Binary" -> {
                clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.let { clip ->
                    val text = value.text.replaceRange(value.selection.min, value.selection.max, clip)
                    if (fitsEditor(text)) doc.edit(TextFieldValue(text, TextRange(value.selection.min + clip.length))) else info = TOO_LARGE
                }
                reveal()
                return
            }
            "Redact", "Redact Shift" -> {
                val shift = name == "Redact Shift" || keysHeld.isShiftPressed
                val places = doc.cursors(settings.tabSize).filter { it.start < it.end }.sortedByDescending { it.start }
                if (places.isEmpty()) return
                val text = places.fold(value.text) { text, one -> Redaction.plan(text, Selection(one.start, one.end), shift).text }
                if (places.size == 1) Redaction.plan(value.text, Selection(places[0].anchor, places[0].head), shift).selection.let { doc.edit(TextFieldValue(text, TextRange(it.anchor, it.caret))) }
                else doc.edit(TextFieldValue(text, TextRange(places.last().start)))
                return
            }
            "Npp Home" -> return web("https://notepad-plus-plus.org/")
            "Npp Project" -> return web("https://github.com/notepad-plus-plus/notepad-plus-plus/")
            "Npp Manual" -> return web("https://npp-user-manual.org/")
            "Npp Forum" -> return web("https://community.notepad-plus-plus.org/")
            "Split Lines" -> return compute(doc) {
                splitLines(value.text, value.selection.start, value.selection.end, doc.viewColumns, settings.tabSize, doc.withNewlinesOf("\n"))
            }
            "Date custom" -> { formatDate(settings.dateFormat, Date())?.let(::insert); return }
        }
        fun path(tab: Document) = tab.file?.let { readablePath(it.uri) } ?: tab.name
        when (name) {
            in PANELS -> if (name in panels && panel == name) closePanel(name) else showPanel(name)
            "Windows" -> window = name
            "Add Folder" -> { showPanel("Folder as Workspace"); chooseFolder("workspace") }
            "Folder as Workspace" -> if (name in panels) closePanel(name) else {
                showPanel(name)
                if (actions.workspace.roots.isEmpty()) chooseFolder("workspace")
            }
            "Folder of File" -> doc.file?.uri?.let { uri ->
                showPanel("Folder as Workspace")
                later { if (actions.workspace.locate(uri) == null) chooseFolder("workspace", uri) }
            }
            "Explorer" -> doc.file?.let { apps?.explore(it.uri) }?.let { info = it }
            "Default Viewer" -> doc.file?.let { apps?.view(it) }?.let { info = it }
            "Firefox", "Chrome", "Edge" -> doc.file?.let { apps?.browse(it, name) }?.let { info = it }
            "Recycle" -> recyclingId = doc.id
            "Load Session", "Save Session" -> try {
                if (name == "Load Session") sessionPicker.launch(arrayOf("*/*"))
                else if (manager.tabs.none { it.file != null }) info = "No open tab has a file. A session keeps only files."
                else sessionCreator.launch("session.xml")
            } catch (_: ActivityNotFoundException) {
                info = "No system document picker is available."
            }
            "Print" -> activity?.let { print(it, doc, settings.tabSize, settings.printNumbers, settings.printColors) }?.let { info = it }
            "Exit" -> activity?.finishAndRemoveTask()
            "Monitoring" -> actions.monitor(doc)
            "Open Selected", "Explore Selected" -> {
                val path = pathAt(value.text, value.selection.min, value.selection.max)
                later {
                    val found = actions.workspace.find(path, doc.file?.uri)
                    if (found == null || name == "Open Selected" && found.folder)
                        info = "The path you're trying to open doesn't exist.\n\nThe app sees only the folders you have added in Folder as Workspace."
                    else if (name == "Open Selected") actions.open(listOf(found.uri))
                    else apps?.explore(found.uri, itself = found.folder)?.let { info = it }
                }
            }
            "Search on Internet" -> (if (value.selection.collapsed) wordAt(value.text, value.selection.end) else value.text.substring(value.selection.min, value.selection.max))
                .trim().take(2000).takeIf { it.isNotEmpty() }?.let { apps?.web(settings.searchFor(it)) }?.let { info = it }
            "Recent Window" -> manager.previous()?.let { manager.current = it }
            "Pin" -> manager.togglePin(doc)
            "Rename" -> window = name
            "Copy path" -> put(path(doc))
            "Copy name" -> put(doc.name)
            "Copy folder" -> doc.file?.let { readableDirectory(it.uri) }.let {
                if (it == null) info = "The folder of this file is not known." else put(it)
            }
            "Copy all names" -> put(manager.tabs.joinToString("\r\n") { it.name })
            "Copy all paths" -> put(manager.tabs.joinToString("\r\n", transform = ::path))
            "Restore Recent Closed File" -> manager.recent.firstOrNull()?.let { actions.open(listOf(it.uri)) }
            "Open All Recent Files" -> actions.open(manager.recent.map { it.uri })
            "Empty Recent Files List" -> actions.forgetRecent()
            "Reload from Disk" -> if (!doc.isNew) {
                if (doc.modified) reloadingId = doc.id else actions.reload(doc)
            }
            "Save All" -> if (saving == null) when (manager.tabs.count { it.modified }) {
                0 -> {}
                1 -> saveAll()
                else -> confirmSaveAll = true
            }
            "Save a Copy As" -> saveAs(doc, closeAfter = false, copy = true)
            "Delete" -> if (doc.targets != null) doc.multiDelete(true, settings.tabSize) else doc.edit(EditorController.delete(value.text, value.selection.min, value.selection.max)
                .let { TextFieldValue(it.text, TextRange(it.start)) })
            "Begin/End Select" -> {
                val from = selectFrom?.takeIf { it.first == doc.id }?.second
                if (from == null) selectFrom = doc.id to value.selection.end
                else {
                    selectFrom = null
                    doc.edit(value.copy(selection = TextRange(minOf(from, value.text.length), value.selection.end)))
                    focus.requestFocus()
                }
            }
            "Select Column" -> {
                val from = columnFrom?.takeIf { it.first == doc.id }?.second
                if (from == null) columnFrom = doc.id to value.selection.end
                else {
                    columnFrom = null
                    doc.selectColumn(minOf(from, value.text.length), value.selection.end, settings.tabSize)
                    focus.requestFocus()
                }
            }
            "Column Mode" -> info = COLUMN_TIP
            "Column Editor" -> window = name
            "Undo Multi-select" -> doc.cursors(settings.tabSize).takeIf { it.size > 1 }?.let { doc.select(Multiple(it.drop(1)), settings.tabSize); reveal() }
            "Skip Multi-select" -> doc.cursors(settings.tabSize).let { all ->
                WordPicker(value.text, pickBy.first, pickBy.second).next(all)?.let { found ->
                    val last = all.first()
                    doc.select(Multiple(if (found.size > 1) found - last else found), settings.tabSize)
                    reveal()
                }
            }
            "Close" -> requestClose(doc)
            "Close All" -> closeAll(manager.tabs.toList())
            "Symbol bar" -> settings.symbolBar = !settings.symbolBar
            "New" -> {
                manager.create()
                focus.requestFocus()
                keyboard?.show()
            }
            "Open" -> if (!opening) {
                try {
                    // Providers also label source files as application/* or octet-stream.
                    picker.launch(arrayOf("*/*"))
                } catch (_: ActivityNotFoundException) {
                    info = "No system document picker is available."
                } catch (_: SecurityException) {
                    info = "Access to the document picker was denied."
                }
            }
            "Fold All" -> fold { it.closing { true } }
            "Unfold All" -> fold { it.closing { false } }
            "Fold Current Level" -> fold { blocks ->
                val block = blocks.around(lineEnd()) { !blocks.isClosed(it) }
                if (block < 0) blocks else blocks.toggle(block)
            }
            "Unfold Current Level" -> fold { blocks ->
                val block = blocks.around(lineEnd()) { blocks.isClosed(it) }
                if (block < 0) blocks else blocks.toggle(block)
            }
            "Date short", "Date long" -> {
                // First the time, then the date, as in Notepad++.
                val style = if (name == "Date short") DateFormat.SHORT else DateFormat.LONG
                val now = Date()
                insert(DateFormat.getTimeInstance(DateFormat.SHORT).format(now) + " " + DateFormat.getDateInstance(style).format(now))
            }
            "Brace", "In braces" -> compute(doc) {
                braceAt(value.text, value.selection.end)?.let { at ->
                    val lines = LineIndex(value.text)
                    val colors = Languages[doc.language].lexer?.let { Highlighter(it, lines).upTo(lines.lines) }
                    matchingBrace(lines, colors, at)?.let { other ->
                        // The caret comes to the same side of the other brace.
                        if (name == "Brace") EditResult(value.text, if (value.selection.end > at) other + 1 else other)
                        else EditResult(value.text, minOf(at, other) + 1, maxOf(at, other))
                    }
                }
            }
            "Duplicate" -> {
                val result = EditorController.duplicate(value.text, value.selection.start, value.selection.end, doc.defaultNewline)
                if (fitsEditor(result.text)) doc.edit(TextFieldValue(result.text, TextRange(result.start, result.end)))
                else info = TOO_LARGE
            }
            "Cut" -> copy(cut = true)
            "Copy" -> copy(cut = false)
            "Paste" -> clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.let { clip -> if (!paste(doc, clip.toString())) info = TOO_LARGE }
            "Indent guide" -> settings.indentGuides = !settings.indentGuides
            "Zoom 0" -> zoomTo(0)
            "Sync Zoom" -> {
                settings.syncZoom = !settings.syncZoom
                if (settings.syncZoom && manager.split) zoomTo(if (manager.view == 0) settings.zoom else settings.secondZoom)
            }
            "Sync Vertical" -> syncVertical = !syncVertical
            "Sync Horizontal" -> syncHorizontal = !syncHorizontal
            "Other View" -> manager.focus(1 - manager.view)
            "Move to Other View", "Clone to Other View" -> manager.toOtherView(clone = name == "Clone to Other View")
            "Undo" -> doc.undo()
            "Redo" -> doc.redo()
            "Find", "Replace", "Mark", "Incremental Search", "Find in Files" -> {
                search.open(when (name) {
                    "Find" -> SearchState.Page.FIND
                    "Replace" -> SearchState.Page.REPLACE
                    "Mark" -> SearchState.Page.MARK
                    "Find in Files" -> SearchState.Page.FILES
                    else -> SearchState.Page.INCREMENTAL
                })
                searchOpened++
            }
            "Find Next", "Find Previous" -> later { search.find(name == "Find Previous"); tellFailure() }
            "Select and Find Next", "Select and Find Previous" -> later { search.selectAndFind(name == "Select and Find Previous"); tellFailure() }
            "Volatile Next", "Volatile Previous" -> later { search.findVolatile(name == "Volatile Previous"); tellFailure() }
            "Search Results" -> search.showReports = !search.showReports
            "Next Result", "Previous Result" -> search.step(name == "Previous Result", ::visit)
            "Go to", "Summary", "Preferences", "Appearance", "Search Engine", "About" -> window = name
            "Plugins", "WakaTime" -> { wanted = null; window = name }
            "Run Code" -> runCode()
            "Stop Code" -> actions.plugins?.runner?.let { if (it.active) it.stop() else info = "No program is running." }
            "Overtype" -> overtype = !overtype
            "Zoom +" -> zoomBy(2)
            "Zoom -" -> zoomBy(-2)
            "Select all" -> doc.edit(value.copy(selection = TextRange(0, value.text.length)))
            "Save" -> if (doc.modified) save(doc)
            "Save As" -> saveAs(doc, closeAfter = false)
        }
        if (name in setOf("Undo", "Redo", "Paste", "Duplicate", "Cut", "Delete")) reveal()
    }
    act[0] = ::runAction

    LaunchedEffect(searchOpened) { if (searchOpened > 0 && search.page != null) findFocus.requestWhenDrawn() }
    LaunchedEffect(manager.tabs.size) { search.forgetClosed() }
    BackHandler(search.page != null || search.showReports || screen != null) {
        if (search.page != null) closeSearch() else if (search.showReports) search.showReports = false else screen = null
    }
    val host = LocalActivity.current?.window
    val bare = screen == NppMenu.FULL_SCREEN || screen == NppMenu.DISTRACTION_FREE
    LaunchedEffect(bare) {
        host ?: return@LaunchedEffect
        val bars = WindowCompat.getInsetsController(host, host.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (bare) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
    }
    /** An entry of a menu or a button without a command. */
    fun unavailable(path: List<String>) { info = NppMenu.reason(path) ?: "\"${path.last()}\" is not available yet." }
    val checked = buildSet {
        fun mark(on: Boolean, entry: String) { if (on) add(entry) }
        with(settings) {
            mark(syncZoom, "View/Zoom/Synchronize Across Views")
            mark(indentGuides, NppMenu.SYMBOLS + "Show Indent Guide")
            mark(symbolBar, "View/Symbol bar")
            mark(wordWrap, "View/Word wrap")
            mark(showSpaces, NppMenu.SYMBOLS + "Show Space and Tab")
            mark(showLineEnds, NppMenu.SYMBOLS + "Show End of Line")
            mark(showNonPrinting, NppMenu.SYMBOLS + "Show Non-Printing Characters")
            mark(showControls, NppMenu.SYMBOLS + "Show Control Characters & Unicode EOL")
            mark(showSpaces && showLineEnds && showNonPrinting && showControls, NppMenu.SYMBOLS + "Show All Characters")
            mark(showWrapSymbol, NppMenu.SYMBOLS + "Show Wrap Symbol")
        }
        mark(selectFrom?.first == doc.id, "Edit/Begin/End Select")
        mark(columnFrom?.first == doc.id, "Edit/Begin/End Select in Column Mode")
        mark(syncVertical, "View/Synchronize Vertical Scrolling")
        mark(syncHorizontal, "View/Synchronize Horizontal Scrolling")
        mark("Folder as Workspace" in panels, "View/Folder as Workspace")
        for (name in PANELS) mark(name in panels, (if (name == "Output") "Run/" else if (name.startsWith("C")) "Edit/" else if (name.startsWith("P")) "View/Project Panels/" else "View/") + name)
        mark(doc.monitoring, "View/Monitoring (tail -f)")
        mark(doc.locked, NppMenu.READ_ONLY + "Read-Only on Current Document")
        mark(doc.rightToLeft, "View/Text Direction RTL")
        mark(!doc.rightToLeft, "View/Text Direction LTR")
    }

    MaterialTheme(colorScheme = (if (dark) darkColorScheme(primary = Accent, onPrimary = Panel, surface = Panel, onSurface = Ink, surfaceContainerHigh = Paper, surfaceContainer = Paper)
        else lightColorScheme(primary = Accent, surface = Panel, surfaceContainerHigh = Panel, surfaceContainer = Panel)).let { scheme ->
        // Classic keeps the colors it always had. The other looks give theirs to the windows as well.
        if (appearance.skin == Skin.CLASSIC) scheme else scheme.copy(onPrimary = EdgeInk, onSurface = Ink, onSurfaceVariant = SoftInk, onBackground = Ink, background = Panel, surfaceContainerHigh = Paper,
            surfaceContainer = Paper, surfaceContainerHighest = Panel, surfaceVariant = Panel, outline = NumberColor, outlineVariant = Border, secondaryContainer = PressedFill, onSecondaryContainer = Ink)
    }) {
        Box {
        Column(Modifier.fillMaxSize().background(CanvasColor).safeDrawingPadding().imePadding()) {
            // Without this a hardware keyboard would start with File highlighted instead of the text.
            if (screen == null) Column(Modifier.focusProperties { onEnter = { cancelFocusChange() } }.focusGroup()) {
                ClassicBars(manager, macros, opening, saving != null, actions.plugins?.runs(doc.language) == true, actions.plugins?.runner?.active == true, actions.coding?.installed == true, checked, ::runAction, ::unavailable, ::requestClose)
            }
            if (search.page != SearchState.Page.INCREMENTAL) SearchPanel(search, findFocus, ::runSearch, ::closeSearch)
            @Composable fun dock(modifier: Modifier) = PanelDock(panels, panel, { panel = it }, ::closePanel, modifier) { name ->
                when (name) {
                    "Folder as Workspace" -> FolderPanel(actions.workspace, doc.file?.uri, { chooseFolder("workspace") }, { actions.open(listOf(it.uri)) },
                        { search.open(SearchState.Page.FILES); search.folder = it; searchOpened++ }, { put(it) }, { readablePath(it.uri) },
                        { apps?.view(FileMetadata(it.uri, it.name))?.let { text -> info = text } }, { apps?.explore(it.uri, it.folder)?.let { text -> info = text } }, actions::tidyFolders) { info = it }
                    "Document List" -> DocumentList(manager, ::runAction)
                    "Output" -> actions.plugins?.let { plugins ->
                        OutputPanel(plugins.runner, plugins.runs(doc.language), doc.language in PluginCatalog.reading, plugins.input, { plugins.input = it }, ::runCode, { put(it) }, { manager.create(); manager.current.edit(TextFieldValue(it)) }, ::visitCode)
                    }
                    "Function List" -> FunctionList(doc, settings.sortFunctions, { settings.sortFunctions = it }) { from, to ->
                        doc.edit(doc.value.copy(selection = TextRange(from, to), composition = null))
                        reveal()
                        focus.requestFocus()
                        // The keyboard would take the place of the list and of the function.
                        keyboard?.hide()
                    }
                    "Document Map" -> DocumentMap(doc, index, vertical)
                    "Clipboard History" -> ClipboardHistory(manager.clips, manager.clips::clear) { if (!paste(manager.current, it)) info = TOO_LARGE; reveal() }
                    "Character Panel" -> CharacterPanel(doc) { if (!paste(manager.current, it)) info = TOO_LARGE; reveal() }
                    else -> ProjectList(actions.projects[name.last().digitToInt() - 1], projectCalls)
                }
            }
            val beside = panels.isNotEmpty() && screen == null && with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 640.dp
            Row(Modifier.weight(1f)) {
                if (beside) {
                    dock(Modifier.width(280.dp).fillMaxHeight())
                    VerticalDivider(color = Border)
                }
                if (panes.size == 2) FollowScrolling(manager, panes[0], panes[1], syncVertical, syncHorizontal)
                @Composable fun part(view: Int) {
                    val pane = panes.getOrNull(view) ?: return
                    val active = view == manager.view
                    // The first touch of a view, wherever it is, gives it the caret before anything else sees the touch.
                    Column(Modifier.fillMaxSize().pointerInput(view) {
                        awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) manager.focus(view) }
                    }.semantics { if (manager.split) contentDescription = if (view == 0) "Main view" else "Other view" }) {
                        if (manager.split && screen == null) TabStrip(manager, view, { enabled(it, manager, macros, opening, saving != null) }, { manager.focus(view); runAction(it) }) { manager.focus(view); requestClose(it) }
                        EditorArea(pane.doc, pane.index, pane.vertical, pane.horizontal, pane.size, settings.indentGuides, overtype, reveals[view] + jumps[1 + view] + pane.doc.tail, focuses[view], ::runAction,
                            { info = TOO_LARGE }, Modifier.weight(1f).padding(horizontal = if (screen == NppMenu.DISTRACTION_FREE) 24.dp else 0.dp),
                            (5 downTo 0).mapNotNull { style -> search.marks[pane.doc.id to style]?.let { MarkColors[style] to it } }, settings, if (active) completion else idle, macros,
                            if (active) null else manager.caretOf(pane.doc, view), active, pane.scroll, { typing[0] = it }) { toggleBookmark(pane.doc, it) }
                    }
                }
                val wideEnough = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 640.dp
                SplitArea(wideEnough, share, { share = it }, Modifier.weight(1f).fillMaxHeight(), { part(0) }, if (panes.size == 2) ({ part(1) }) else null)
            }
            // On a phone there is no room for a panel, the Find window and its results at once.
            if (panels.isNotEmpty() && screen == null && !beside && !(search.page != null && (search.showReports || WindowInsets.isImeVisible))) dock(Modifier.weight(.8f))
            if (screen == null && !(settings.wordWrap || doc.rightToLeft)) EditorScrollBar(horizontal)
            if (search.page == SearchState.Page.INCREMENTAL) IncrementalBar(search, findFocus, { scope.launch { search.findWhileTyping() } },
                { back -> scope.launch { search.findIncremental(back) } }, ::closeSearch)
            if (search.showReports) SearchResults(search, TextStyle(fontFamily = EditorFont), ::visit, Modifier.weight(if (search.page != null && !beside) 1.8f else .6f))
            if (settings.symbolBar) {
                HorizontalDivider(color = Border)
                Strip {
                    listOf("TAB", "{", "}", "(", ")", "[", "]", "\"", "'", "<", ">", "←", "→").forEach { token ->
                        Action(token, Ink) {
                            if (token == "TAB") completion.words.getOrNull(completion.selected)?.let { completion.take(it); return@Action }
                            val before = doc.value
                            doc.editFromStrip(token, settings.typing)
                            macros.typed(before.text, before.selection.min, before.selection.max, doc.value.text, doc.value.selection.end)
                        }
                    }
                }
            }
            // The status bar makes room for the words. With the keyboard shown it is as high as they are, so nothing jumps.
            val strip = completion.strip && settings.suggestions
            if (completion.strip && completion.words.isNotEmpty()) SuggestionStrip(completion, settings.enterTakesWord, Modifier.height(StripHeight))
            else if (screen == null) Box(if (strip) Modifier.height(StripHeight).background(Panel) else Modifier, Alignment.Center) {
                ClassicStatus(doc, index, line + 1, col, overtype, settings.tabSize, ::runAction, ::unavailable)
            }
        }
        // As the small button that Notepad++ leaves in the corner in these modes.
        if (screen != null) Box(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(6.dp).size(40.dp)
            .background(Panel.copy(alpha = .8f)).border(1.dp, Border).clickable(onClickLabel = "Restore the window") { screen = null }
            .semantics { contentDescription = "Restore the window" }, contentAlignment = Alignment.Center) { Text("+", color = Ink, fontSize = 20.sp) }
        }
        closing?.let { tab ->
            AlertDialog(onDismissRequest = { closingId = null; closeQueue = emptyList() }, title = { Text("Save") },
                text = { Text("Save file \"${tab.name}\"?") },
                confirmButton = { TextButton({ closingId = null; save(tab, closeAfter = true) }) { Text("Yes") } },
                dismissButton = { Row {
                    TextButton({ closingId = null; manager.close(tab) }) { Text("No") }
                    TextButton({ closingId = null; closeQueue = emptyList() }) { Text("Cancel") }
                } })
        }
        reloading?.let { tab ->
            Question("Reload", "Are you sure you want to reload \"${tab.name}\" and lose the changes made in $appName?",
                no = { reloadingId = null }) { reloadingId = null; actions.reload(tab) }
        }
        if (confirmSaveAll) Question("Save All Confirmation", "Are you sure you want to save all modified documents?",
            no = { confirmSaveAll = false }) { confirmSaveAll = false; saveAll() }
        if (confirmFiles) Question("Are you sure?", "Are you sure you want to replace all occurrences in:\n${search.folder?.let { readablePath(it.uri) }}\n\nFor file type: ${search.filters.ifBlank { "*.*" }}\n\n" +
            "Files that are open are changed only in the editor. " + (if (settings.backup == BackupMode.NONE) "The others are overwritten and their previous content is not kept, because backups are turned off." else "The previous content of the others goes to Preferences > Backup."),
            no = { confirmFiles = false }) { confirmFiles = false; scope.launch { actions.searchFiles(replace = true) } }
        recycling?.let { tab ->
            Question("Delete file", "The file \"${tab.name}\" will be deleted from the phone and its tab will be closed.\n\nThe text stays in Settings > Preferences > Backup, where you can open it again.\n\nDelete the file?",
                no = { recyclingId = null }) { recyclingId = null; actions.discard(tab) }
        }
        if (confirmReplaceAll) Question("Are you sure?", "Are you sure you want to replace all occurrences in all open documents?",
            no = { confirmReplaceAll = false }) { confirmReplaceAll = false; scope.launch { search.replaceInAll(::fitsEditor) } }
        when (window) {
            "Windows" -> WindowsDialog(manager, { tabs -> saveQueue = tabs.filter { it.modified }.map { it.id } }, ::closeAll, { put(it) }) { window = null }
            "Summary" -> SummaryDialog(doc, actions) { window = null }
            "Preferences" -> PreferencesDialog(actions.settings, { window = "Backups" }) { window = null }
            "Plugins" -> actions.plugins?.let { PluginsDialog(it, actions.coding, wanted, { try { packagePicker.launch(arrayOf("*/*")) } catch (_: ActivityNotFoundException) { info = "No system document picker is available." } }) { it.note = null; window = null } }
            "WakaTime" -> actions.coding?.let { WakaTimeDialog(it) { window = null } }
            "Search Engine" -> PreferencesDialog(actions.settings, { window = "Backups" }, Page.SEARCH) { window = null }
            "Backups" -> BackupsDialog(actions) { window = null }
            "Column Editor" -> ColumnEditorDialog(numbering, { piece ->
                window = null
                if (!doc.insertColumn(settings.tabSize, piece)) info = TOO_LARGE
                reveal()
                focus.requestFocus()
            }) { window = null }
            "Tools/MD5/Generate...", "Tools/SHA-1/Generate...", "Tools/SHA-256/Generate...", "Tools/SHA-512/Generate..." ->
                HashTextDialog(HashAlgorithm.entries.first { it.jca == window!!.split('/')[1] }, { put(it) }) { window = null }
            "Tools/MD5/Generate from files...", "Tools/SHA-1/Generate from files...", "Tools/SHA-256/Generate from files...", "Tools/SHA-512/Generate from files..." ->
                HashFilesDialog(HashAlgorithm.entries.first { it.jca == window!!.split('/')[1] }, actions::digest, { put(it) }) { window = null }
            "Characters in Range" -> CharacterRangeDialog({ range, backwards, wrap ->
                val now = manager.current.value
                val found = CharacterRange.find(now.text, Selection(now.selection.start, now.selection.end), range, backwards, wrap)
                if (found == null) "No such character was found." else {
                    manager.current.edit(TextFieldValue(now.text, TextRange(found.start, found.end)))
                    reveal()
                    val at = LineIndex(now.text).lineAt(found.start)
                    "U+%04X on line ${at + 1}".format(now.text.codePointAt(found.start)) + if (found.wrapped) ", found from the other end" else ""
                }
            }) { window = null }
            "Multi Macro" -> MultiMacroDialog(macros, { name, times ->
                window = null
                play(if (name.isEmpty()) macros.current else macros.saved.firstOrNull { it.name == name && !it.incomplete }?.steps.orEmpty(), times)
            }) { window = null }
            "Save Macro" -> ShortcutDialog(if (NppMenu.complete) "Shortcut" else "Save", "", null, null, true, { macros.taken(it, macro = true) }, { name, keys ->
                if (macros.saveCurrent(name, keys)) { window = null; null } else NOT_STORED
            }) { window = null }
            "Run" -> RunDialog({ withContext(Dispatchers.IO) { apps?.installed().orEmpty() } }, { window = null; runLine(it) }, { changing = it; window = "Save Command" }) { window = null }
            "Save Command" -> ShortcutDialog(if (NppMenu.complete) "Shortcut" else "Save", "", null, null, true, { macros.taken(it, macro = false) }, { name, keys ->
                if (macros.saveCommand(name, changing, keys)) { window = null; null } else NOT_STORED
            }) { window = null }
            NppMenu.CHANGE_MACRO, NppMenu.CHANGE_COMMAND -> SavedDialog(NppMenu.shown(window!!), if (window == NppMenu.CHANGE_MACRO) macros.saved.map { Macros.MACRO + it.name } else macros.commands.map { Macros.RUN + it.name },
                { changing = it; window = "Change Saved" }, { if (!macros.delete(it)) info = NOT_STORED }) { window = null }
            "Appearance" -> AppearanceDialog(settings, actions.styles, {
                chooseImport(EditorImports.Kind.PICTURE)
            }, { window = "Style Configurator" }) { window = null }
            "Style Configurator" -> StyleConfigurator(actions.styles, dark, ::importTheme) { window = null }
            "Shortcut Mapper" -> ShortcutMapperDialog(macros, { changing = it; window = "Change Keys" }) { window = null }
            "Change Keys" -> changing.let { command ->
                val saved = command.startsWith(Macros.MACRO) || command.startsWith(Macros.RUN)
                val label = if (command.startsWith(Macros.EDITOR)) EditorKeys.all.firstOrNull { Macros.EDITOR + it.message == command }?.name.orEmpty()
                    else if (saved) command.substringAfter(": ") else menuIds?.entries?.firstOrNull { it.second == command }?.first?.replace("/", " > ").orEmpty()
                ShortcutDialog("Shortcut", label, macros.keysOf(command), command, named = saved, { macros.taken(it, command.startsWith(Macros.MACRO)) }, { name, keys ->
                    if (if (saved) macros.change(command, name, keys) else macros.assign(command, keys)) { window = "Shortcut Mapper"; null } else NOT_STORED
                }) { window = "Shortcut Mapper" }
            }
            "User Languages" -> UserLanguageDialog(actions.styles, Languages[doc.language].user?.name?.takeIf { it != Languages.UNDEFINED }, imports, { chooseImport(EditorImports.Kind.LANGUAGE) }, { name, xml ->
                exported.value = xml
                try { smallCreator.launch("$name.xml") } catch (_: ActivityNotFoundException) { exported.value = ""; info = "No system document picker is available." }
            }) { window = null }
            "Change Saved" -> changing.substringAfter(": ").let { old ->
                val macro = changing.startsWith(Macros.MACRO)
                ShortcutDialog(if (NppMenu.complete) "Shortcut" else "Rename", old, Shortcuts.own.firstOrNull { it.first == changing }?.second, changing, true, { macros.taken(it, macro) }, { name, keys ->
                    if (macros.change(changing, name, keys)) { window = if (macro) NppMenu.CHANGE_MACRO else NppMenu.CHANGE_COMMAND; null } else NOT_STORED
                }) { window = null }
            }
            "About" -> AboutDialog { window = null }
            "Debug Info" -> DebugInfoDialog(manager, settings, { put(it) }) { window = null }
            "Rename" -> RenameDialog(doc, { window = null; actions.rename(doc, it) }) { window = null }
            "Go to" -> GoToDialog(doc, goByOffset, { goByOffset = it }, go = { at ->
                window = null
                doc.edit(doc.value.copy(selection = TextRange(at)))
                reveal()
                focus.requestFocus()
            }) { window = null }
        }
        playing?.let { job -> PlayingDialog { job.cancel() } }
        if (conflict != null) AlertDialog(onDismissRequest = actions::dismissConflict,
            title = { Text("File changed") },
            text = { Message("\"${conflict.tab.name}\" was changed by another app since it was opened. " +
                "Saving replaces its content with the text in the editor.") },
            confirmButton = { TextButton({ actions.save(conflict.tab, conflict.closeAfter, overwrite = true) }) { Text("Overwrite") } },
            dismissButton = { Row {
                TextButton({ actions.dismissConflict(); saveAs(conflict.tab, conflict.closeAfter) }) { Text("Save As") }
                TextButton(actions::dismissConflict) { Text("Cancel") }
            } })
        else if (external != null) {
            // The tab in question is shown behind the window.
            LaunchedEffect(external) { manager.current = external.tab }
            val name = external.tab.name
            if (external.now == null) Question("File not found",
                "The file \"$name\" doesn't exist anymore or cannot be accessed.\nKeep it open in the editor?",
                no = { actions.answer(external, false) }, dismiss = { actions.answer(external, true) }) { actions.answer(external, true) }
            else Question("Reload", "\"$name\"\n\nThis file has been modified by another app.\n" +
                if (external.tab.modified) "Do you want to reload it and lose the changes made in $appName?" else "Do you want to reload it?",
                no = { actions.answer(external, false) }) { actions.answer(external, true) }
        }
        else if (message != null) AlertDialog(onDismissRequest = actions::dismissMessage,
            text = { Message(message) },
            confirmButton = { TextButton(actions::dismissMessage) { Text("OK") } })
        else if (info.isNotEmpty()) AlertDialog(onDismissRequest = { info = "" },
            text = { Message(info) }, confirmButton = { TextButton({ info = "" }) { Text("OK") } })
    }
}

/** The other panels need no more than to be shown. */
private val PANELS = listOf("Document List", "Function List", "Document Map", "Clipboard History", "Character Panel", "Project Panel 1", "Project Panel 2", "Project Panel 3", "Output")

/** How long a new view may take to get its field. */
private const val MOST_FRAMES = 30

private const val COLUMN_TIP = "To select a column:\n\n1. Put the caret at one corner of the block and choose Begin/End Select in Column Mode in the Edit menu.\n" +
    "2. Put the caret at the opposite corner and choose the same command again.\n\n" +
    "More carets: use Multi-select in the Edit menu. A tap returns to one caret."
