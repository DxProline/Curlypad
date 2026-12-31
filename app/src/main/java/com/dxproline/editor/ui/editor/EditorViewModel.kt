package com.dxproline.editor.ui.editor

import androidx.core.net.toUri
import com.dxproline.editor.data.storage.Secret
import com.dxproline.editor.ui.theme.Backdrop
import com.dxproline.editor.ui.theme.picture
import com.dxproline.editor.wakatime.Coding
import com.dxproline.editor.plugins.Plugins
import com.dxproline.editor.utils.sameObject
import android.app.Application
import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.DocumentState
import com.dxproline.editor.data.model.FileEncoding
import com.dxproline.editor.data.model.ScrollPlace
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.model.SessionState
import com.dxproline.editor.data.repository.DiskState
import com.dxproline.editor.data.repository.FileOperationResult
import com.dxproline.editor.data.repository.FileRepository
import com.dxproline.editor.data.repository.readBounded
import com.dxproline.editor.data.storage.AndroidFileStorage
import com.dxproline.editor.data.storage.Backup
import com.dxproline.editor.data.storage.BackupMode
import com.dxproline.editor.data.storage.BackupReason
import com.dxproline.editor.data.storage.BackupStore
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.data.storage.RecentStore
import com.dxproline.editor.data.storage.SaveJournal
import com.dxproline.editor.data.storage.SessionStore
import com.dxproline.editor.data.storage.Settings
import com.dxproline.editor.data.storage.TextFileCodec
import com.dxproline.editor.data.storage.UnsupportedText
import com.dxproline.editor.data.storage.FolderItem
import com.dxproline.editor.data.storage.SessionFile
import com.dxproline.editor.editor.DocumentManager
import com.dxproline.editor.hash.Checksums
import com.dxproline.editor.hash.HashAlgorithm
import com.dxproline.editor.lines.wholeOffset
import com.dxproline.editor.editor.FolderSearch
import com.dxproline.editor.editor.ProjectPanel
import com.dxproline.editor.editor.Workspace
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.R
import com.dxproline.editor.data.storage.Look
import android.content.res.Configuration
import com.dxproline.editor.utils.documentPath
import com.dxproline.editor.utils.sameFile
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** What the editor screen can ask for. The preview uses an empty implementation. */
@Suppress("EmptyMethod") // The previews and tests of the screen need only some of them.
interface EditorActions {
    val settings: Settings get() = defaults
    val workspace: Workspace get() = nothing
    val macros: Macros get() = noMacros
    val dictionaries: Dictionaries get() = noDictionaries
    val styles: StyleStore get() = noStyles
    val plugins: Plugins? get() = null
    /** Themes, languages and pictures chosen in the picker of Android. */
    val imports: EditorImports? get() = null
    val coding: Coding? get() = null
    /** The name and the text of a small file, null when it could not be read. */
    suspend fun readText(uri: String): Pair<String, String>? = null
    /** False when the file could not be written. */
    suspend fun writeText(uri: String, text: String): Boolean = false
    /** A line with the hash and the name of a file. */
    suspend fun digest(uri: String, algorithm: HashAlgorithm): String = ""
    val projects: List<ProjectPanel> get() = nothingInPanels
    fun loadProject(panel: ProjectPanel, uri: String) {}
    /** With [copy] the panel stays at its own file. */
    fun saveProject(panel: ProjectPanel, uri: String, copy: Boolean = false) {}
    fun addToProject(panel: ProjectPanel, node: ProjectPanel.Node, uris: List<String>) {}
    fun addTreeToProject(panel: ProjectPanel, node: ProjectPanel.Node, tree: String) {}
    /** Opens the files and then calls [then], also when some could not be opened. */
    fun open(uris: List<String>, then: () -> Unit) {}
    /** Keeps the access to a folder from the system picker and gives it to [use]. */
    fun openFolder(tree: String, use: suspend (FolderItem) -> Unit) {}
    /** Gives up the access to folders that nothing uses anymore. */
    fun tidyFolders() {}
    suspend fun searchFiles(replace: Boolean) {}
    fun saveSession(uri: String) {}
    fun loadSession(uri: String) {}
    fun discard(tab: Document) {}
    fun monitor(tab: Document) {}
    suspend fun backups(): List<Backup> = emptyList()
    /** Opens an older text in a new tab. */
    fun restore(backup: Backup) {}
    fun clearBackups() {}
    fun open(uris: List<String>) {}
    /** Saves to the file of the tab. [overwrite] skips the check for changes made by another app. */
    fun save(tab: Document, closeAfter: Boolean, overwrite: Boolean = false) {}
    fun saveAs(tabId: String, uri: String, closeAfter: Boolean) {}
    /** Writes the text elsewhere. The tab keeps its file and its unsaved changes. */
    fun saveCopy(tabId: String, uri: String) {}
    /** Replaces the text with what the file holds now. */
    fun reload(tab: Document) {}
    /**
     * An entry of the Encoding menu. As in Notepad++, an entry that gives the bytes of the file another meaning
     * reads it again. The others, and all with [convert], keep the text and change how it will be saved.
     */
    fun encode(tab: Document, target: FileEncoding, convert: Boolean) {}
    /** Looks whether another app changed or deleted an open file. */
    fun checkFiles() {}
    /** Answers the question about [change]. Yes reloads a changed file and keeps the text of a deleted one. */
    fun answer(change: ExternalChange, yes: Boolean) {}
    fun forgetRecent() {}
    /** Gives a new tab or its file another name. */
    fun rename(tab: Document, name: String) {}
    /** Time of the last change of a file, or null when its provider does not tell. */
    suspend fun lastModified(uri: String): Long? = null
    fun dismissMessage() {}
    fun dismissConflict() {}

    private companion object {
        val defaults = Settings()
        val nothing = Workspace()
        val noMacros = Macros()
        val noDictionaries = Dictionaries(null)
        val noStyles = StyleStore()
        val nothingInPanels = List(3) { ProjectPanel(it + 1) }
    }
}

class Conflict(val tab: Document, val closeAfter: Boolean)

/** Another app changed the file of [tab], or it is not there anymore when [now] is null. */
class ExternalChange(val tab: Document, val now: FileMetadata?)

class EditorViewModel(application: Application) : AndroidViewModel(application), EditorActions {
    private val storage = openStorage(application)
    private val files = FileRepository(storage, journal = SaveJournal(File(application.filesDir, "interrupted-save")))
    private val recentStore = RecentStore(File(application.filesDir, "recent-files"))
    private val older = BackupStore(File(application.filesDir, "backups"))
    override val settings = Settings(application.getSharedPreferences("settings", Context.MODE_PRIVATE))
    private val session = SessionStore(File(application.filesDir, "session"))
    private var order = 0L
    override val macros = Macros(File(application.filesDir, "shortcuts.xml")) { application.resources.openRawResource(R.raw.npp_ids).use { it.readBytes().decodeToString() } }
    /** Documents ask for their language as soon as they are made. */
    override val styles = StyleStore(File(application.filesDir, "styles"), application.assets, settings).apply {
        Languages.inDark = settings.look == Look.DARK || settings.look == Look.PHONE &&
            application.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        load()
    }
    override val dictionaries = Dictionaries(application.assets)
    override val plugins = Plugins(application, viewModelScope)

    var opening by mutableStateOf(false)
        private set
    /** ID of the tab being written. */
    var saving by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var conflict by mutableStateOf<Conflict?>(null)
        private set
    private var warned = false
    private var reloading: Document? = null

    /** Questions about files changed elsewhere, asked one after another. */
    private val changes = mutableStateListOf<ExternalChange>()
    val external get() = changes.firstOrNull()
    /** Tabs where the user kept the text, with the state of the file they were asked about. */
    private val declined = HashMap<String, FileMetadata?>()
    private var checking: Job? = null
    private var checkAgain = false

    val documents = DocumentManager(loadSession())

    override val workspace = Workspace { folder -> withContext(Dispatchers.IO) { storage.children(folder) } }
    override val imports = EditorImports(viewModelScope, ::readText, styles::importTheme) { uri ->
        val taken = Backdrops.take(application, uri.toUri())
        if (taken != null) {
            picture = taken
            settings.backdrop = Backdrop.PICTURE
        }
        taken != null
    }
    override val coding: Coding? = Secret(application.getSharedPreferences("secrets", Context.MODE_PRIVATE), "wakatime").let { secret ->
        if (Coding.OFFERED) Coding(application.filesDir, settings, secret, viewModelScope, { documents.current }, { workspace.roots.map { it.uri } }).apply { start() }
        else null.also { Coding.discard(application.filesDir, settings, secret, viewModelScope) }
    }
    override val projects = List(3) { i -> ProjectPanel(i + 1).apply { restore(settings.texts(PROJECT + number)) } }
    /** Find in Projects sees a panel as a folder with its files. */
    private val searched = object : FileStorage by storage {
        override fun children(folder: String) = projects.firstOrNull { it.address == folder }?.files()?.map { FolderItem(it, ProjectPanel.nameOf(it)) } ?: storage.children(folder)
    }
    private val folderSearch = FolderSearch(searched, files, documents) { uri, name, content, format ->
        decodeOld(content, format)?.let { keep(uri, name, it.text, it.format, BackupReason.SAVED) }
    }
    /** Files of saved sessions. Without the access to them the session could not be loaded again. */
    private var inSessions = settings.texts(SESSIONS)
    /** Monitoring rests while the app is not on the screen. */
    var visible = true

    /** A file damaged by an interrupted save is repaired before anything else reads it. */
    private val repair = viewModelScope.launch {
        files.recover().forEach { found ->
            val old = found.previous?.let(::decodeOld)
            // Two things may be wrong after a sudden loss of power.
            message = listOfNotNull(message, found.message + when {
                found.previous == null -> ""
                old == null -> " Its previous content is not text and was kept in the app storage."
                else -> " Its previous content was opened in a new tab."
            }).joinToString("\n\n")
            if (old != null) documents.openBackup(found.name, old.text, old.format)
            if (found.previous != null) {
                // The journal is the only copy until the new tab is stored.
                val state = documents.state()
                val number = ++order
                if (old == null || withContext(Dispatchers.IO) { store(state, number) } == null) files.settled(found, safe = old != null)
            }
            found.cut?.let(::decodeOld)?.let { keep(found.uri, found.name, it.text, it.format, BackupReason.SAVED) }
        }
        // The user finds them in Preferences > Backup. What is no text stays where it is.
        if (settings.backup != BackupMode.NONE) files.releaseKept { id, _, name, content ->
            val old = decodeOld(content) ?: return@releaseKept false
            try {
                older.add(id, name, old.text, old.format, BackupReason.INTERRUPTED)
                true
            } catch (_: IOException) {
                false
            }
        }
    }

    private fun decodeOld(bytes: ByteArray, hint: FileEncoding? = null) = try {
        TextFileCodec.decode(bytes, hint)
    } catch (_: UnsupportedText) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** Files that something besides the tabs and the recent files needs. */
    private fun needed(uri: String) = uri in inSessions || projects.any { panel -> panel.file?.uri == uri || uri in panel.files() }

    init {
        projects.forEach { panel -> viewModelScope.launch { snapshotFlow { panel.state() }.collect { settings.keepTexts(PROJECT + panel.number, it) } } }
        documents.recent.addAll(recentStore.load())
        documents.newFormat = { settings.newFormat }
        documents.newEnding = { settings.newEnding }
        val search = documents.search
        if (settings.keepSearches) {
            search.history.addAll(settings.texts(FOUND))
            search.replacements.addAll(settings.texts(REPLACED))
        }
        viewModelScope.launch {
            snapshotFlow { if (settings.keepSearches) search.history.toList() to search.replacements.toList() else emptyList<String>() to emptyList() }
                .collect { (found, replaced) ->
                    settings.keepTexts(FOUND, found)
                    settings.keepTexts(REPLACED, replaced)
                }
        }
        workspace.roots.addAll(settings.texts(FOLDERS).chunked(2).filter { it.size == 2 }.map { (uri, name) -> FolderItem(uri, name, folder = true) })
        search.earlierFilters.addAll(settings.texts(FILTERS))
        settings.texts(DIRECTORY).takeIf { it.size == 2 }?.let { (uri, name) -> search.folder = FolderItem(uri, name, folder = true) }
        viewModelScope.launch { snapshotFlow { workspace.roots.toList() }.collect { all -> settings.keepTexts(FOLDERS, all.flatMap { listOf(it.uri, it.name) }) } }
        viewModelScope.launch { snapshotFlow { search.folder }.collect { settings.keepTexts(DIRECTORY, listOfNotNull(it?.uri, it?.name)) } }
        viewModelScope.launch { snapshotFlow { search.earlierFilters.toList() }.collect { settings.keepTexts(FILTERS, it) } }
        viewModelScope.launch {
            while (true) {
                delay(MONITOR_PAUSE)
                if (visible) documents.tabs.filter { it.monitoring }.forEach { follow(it) }
            }
        }
        documents.discarded = { backUp(it, BackupReason.CLOSED) }
        viewModelScope.launch {
            // Undo ends with the process and has its limits. An hour of work on one text must not depend on it alone.
            val seen = HashMap<String, String>()
            while (true) {
                delay(BACKUP_PAUSE)
                val tabs = documents.tabs.filter { it.modified }
                seen.keys.retainAll(tabs.map { it.id }.toSet())
                tabs.forEach { if (!sameObject(seen.put(it.id, it.value.text), it.value.text)) backUp(it, BackupReason.EDITED) }
            }
        }
        viewModelScope.launch {
            var before = documents.recent.toList()
            snapshotFlow { documents.recent.toList() }.collect { recent ->
                val dropped = before.map { it.uri } - recent.map { it.uri }.toSet() - documents.tabs.mapNotNull { it.file?.uri }.toSet()
                before = recent
                withContext(Dispatchers.IO) {
                    dropped.filterNot(::needed).forEach(files::release)
                    try {
                        recentStore.save(recent)
                    } catch (_: IOException) {
                        // Without free space only this list stays old. The texts have their own warning.
                    }
                }
            }
        }
        viewModelScope.launch {
            // Writes the first change at once and further ones in short steps while the user keeps typing.
            snapshotFlow { documents.state() }.conflate().collect { state ->
                val number = ++order
                val started = System.nanoTime()
                withContext(Dispatchers.IO) { store(state, number) }?.let(::warn)
                // A large document takes longer to write, so leave the storage some rest.
                delay((200 + (System.nanoTime() - started) / 250_000).milliseconds)
            }
        }
    }

    private fun loadSession(): SessionState? = try {
        session.load()?.let { state ->
            var tabs = state.tabs
            if (state.damaged.isNotEmpty()) {
                // A text without a tab may be the newer or older version of the damaged one.
                val found = session.rescue().filter { text -> tabs.none { it.text == text || it.original == text } }
                session.setAside()
                message = "The text of these tabs was damaged and could not be restored: " + state.damaged.joinToString() + ". " +
                    (if (found.isEmpty()) "" else "Texts without a tab were opened as new tabs. ") + "The data was kept in the app storage."
                tabs = tabs + newTabs(found, tabs.map { it.name })
            }
            if (state.waiting.isNotEmpty()) message = listOfNotNull(message, "There is not enough memory for all open tabs. These wait in the storage of the app with their unsaved text: " +
                state.waiting.joinToString() + ". Close some large tabs, the others come back when the app starts again.").joinToString("\n\n")
            state.copy(tabs = tabs.map { tab ->
                tab.copy(file = tab.file?.let { it.copy(canWrite = it.canWrite && storage.canStillWrite(it.uri)) })
            })
        }
    } catch (_: Exception) {
        val texts = session.rescue()
        session.setAside()
        message = "The list of open tabs was damaged. " + (if (texts.isEmpty()) "No text could be restored. "
            else "Texts that could be found were opened as new tabs. ") + "The data was kept in the app storage."
        if (texts.isEmpty()) null else SessionState(newTabs(texts, emptyList()), "", emptyList())
    }

    private fun newTabs(texts: List<String>, taken: List<String>): List<DocumentState> {
        val names = generateSequence(1) { it + 1 }.map { "new $it" }.filter { it !in taken }.iterator()
        return texts.map { Document(names.next(), "Text", defaultNewline = "\r\n").apply { edit(TextFieldValue(it)) }.state() }
    }

    private fun store(state: SessionState, number: Long): Throwable? = try {
        session.save(state, number)
        null
    } catch (error: Exception) {
        error
    } catch (error: OutOfMemoryError) {
        error
    }

    private fun warn(error: Throwable) {
        if (warned) return
        warned = true
        message = "Unsaved work cannot be backed up (${error.javaClass.simpleName}). Check the free space and save your files."
    }

    /** Called when the app leaves the screen. Android may end the process any time after that. */
    fun flush() {
        store(documents.state(), ++order)?.let(::warn)
    }

    private fun backUp(tab: Document, reason: BackupReason) {
        val snapshot = tab.snapshot()
        val source = tab.file?.uri ?: tab.id
        val name = tab.name
        viewModelScope.launch { keep(source, name, snapshot.text, snapshot.format, reason) }
    }

    /** A failure stays silent: the user has the text in the editor or has thrown it away. */
    private suspend fun keep(source: String, name: String, text: String, format: FileEncoding, reason: BackupReason) {
        val versions = settings.backup.versions
        if (settings.backup != BackupMode.NONE) withContext(Dispatchers.IO + NonCancellable) {
            try {
                older.add(source, name, text, format, reason, versions = versions)
            } catch (_: IOException) {
            } catch (_: OutOfMemoryError) {
            }
        }
    }

    private suspend fun keepReplaced(uri: String, result: FileOperationResult.Saved, format: FileEncoding? = null) {
        if (result.replaced.isNotEmpty()) withContext(Dispatchers.Default) { decodeOld(result.replaced, format) }?.let { keep(uri, result.file.name, it.text, it.format, BackupReason.SAVED) }
    }

    override suspend fun backups() = withContext(Dispatchers.IO) { older.list() }

    override fun restore(backup: Backup) {
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) { older.read(backup.id) }
            if (found == null) message = "This backup is damaged or it has already been deleted."
            else documents.openBackup(backup.name, found.text, found.format)
        }
    }

    override fun clearBackups() {
        viewModelScope.launch(Dispatchers.IO) { older.clear() }
    }

    override fun open(uris: List<String>) = open(uris) {}

    /** Files asked for while others are being opened, for example from another app. */
    private val waiting = ArrayDeque<() -> Unit>()
    private fun opened() {
        opening = false
        waiting.removeFirstOrNull()?.invoke()
    }

    override fun open(uris: List<String>, then: () -> Unit) {
        if (uris.isEmpty()) return
        if (opening) {
            waiting += { start(uris, then) }
            return
        }
        message = null
        start(uris, then)
    }

    private fun start(uris: List<String>, then: () -> Unit) {
        opening = true
        viewModelScope.launch {
            try {
                repair.join()
                message = documents.open(uris, files) ?: message
                then()
            } finally {
                opened()
            }
        }
    }

    override fun save(tab: Document, closeAfter: Boolean, overwrite: Boolean) {
        val file = tab.file ?: return
        conflict = null
        write(tab, file.uri, if (overwrite) null else tab.original, closeAfter)
    }

    override fun saveAs(tabId: String, uri: String, closeAfter: Boolean) {
        val tab = documents.tabs.firstOrNull { it.id == tabId } ?: return
        if (documents.tabs.any { it !== tab && it.file != null && sameFile(it.file?.uri, uri) }) {
            message = "This file is open in another tab. Close that tab first or choose another name."
            return
        }
        write(tab, uri, null, closeAfter)
    }

    override fun saveCopy(tabId: String, uri: String) {
        val tab = documents.tabs.firstOrNull { it.id == tabId } ?: return
        if (documents.byFile(uri) != null) {
            message = "This file is open in the editor. Choose another name for the copy."
            return
        }
        write(tab, uri, null, closeAfter = false, copy = true)
    }

    override fun encode(tab: Document, target: FileEncoding, convert: Boolean) {
        val otherMeaning = !target.isUnicode || !tab.format.isUnicode && target.charsetName == "UTF-8"
        if (convert || tab.isNew || !otherMeaning) return change(tab, target)
        when {
            tab.format === target -> {}
            tab.modified -> message = "Save \"${tab.name}\" first. Its file will then be read again as ${target.label}."
            else -> read(tab, target)
        }
    }

    private fun change(tab: Document, target: FileEncoding) {
        val missing = try {
            tab.convertEncoding(target)
        } catch (error: UnsupportedText) {
            message = error.message
            return
        }
        if (missing.isNotEmpty()) message = TextFileCodec.warning(target, missing)
    }

    override fun reload(tab: Document) = read(tab, null)

    private fun read(tab: Document, exact: FileEncoding?) {
        val file = tab.file ?: return
        if (opening || saving == tab.id) return
        opening = true
        reloading = tab
        val before = tab.snapshot()
        viewModelScope.launch {
            try {
                when (val result = files.open(file.uri, tab.originalFormat, exact)) {
                    is FileOperationResult.Opened -> if (tab.file !== file || !tab.shows(before)) {
                        if (tab in documents.tabs) message = "\"${tab.name}\" was edited while it was being read, so it was not reloaded."
                    } else {
                        if (tab.value.text != tab.original) backUp(tab, BackupReason.RELOADED)
                        tab.reload(result.content, result.file)
                        // UTF-8 with and without the mark is the same text.
                        if (exact != null) change(tab, exact)
                        declined.remove(tab.id)
                    }
                    is FileOperationResult.Failure -> message = result.message
                    else -> error("Unexpected result of opening")
                }
            } finally {
                opened()
                reloading = null
            }
        }
    }

    override fun checkFiles() {
        checkAgain = true
        if (checking?.isActive == true) return
        checking = viewModelScope.launch {
            repair.join()
            while (checkAgain) {
                checkAgain = false
                documents.tabs.toList().forEach { check(it) }
            }
        }
    }

    private suspend fun check(tab: Document) {
        val file = tab.file ?: return
        // Monitoring looks by itself and does not ask.
        if (tab.monitoring) return
        fun busy() = saving == tab.id || changes.any { it.tab === tab } || conflict?.tab === tab
        if (busy()) return
        val snapshot = tab.snapshot()
        val state = files.check(file, tab.originalFormat, tab.original, snapshot.format, snapshot.text)
        // The tab may have been saved, reloaded or closed meanwhile.
        if (tab !in documents.tabs || tab.file !== file || busy()) return
        when (state) {
            is DiskState.Same -> {
                tab.refresh(state.file)
                tab.setDisk(differs = false)
                declined.remove(tab.id)
            }
            is DiskState.HoldsText -> if (tab.shows(snapshot)) {
                tab.markSaved(snapshot, state.file.copy(name = tab.name))
                declined.remove(tab.id)
            }
            is DiskState.Changed -> if (declined[tab.id] != state.file) changes.add(ExternalChange(tab, state.file))
            DiskState.Missing -> if (tab.id !in declined || declined[tab.id] != null) changes.add(ExternalChange(tab, null))
            DiskState.Unknown -> {}
        }
    }

    override fun answer(change: ExternalChange, yes: Boolean) {
        changes.remove(change)
        val tab = change.tab
        when {
            change.now != null && yes -> reload(tab)
            change.now == null && !yes -> {
                // The file is gone, so this is the last copy.
                if (!tab.modified) backUp(tab, BackupReason.CLOSED)
                documents.close(tab)
            }
            else -> {
                // The text stays and counts as unsaved. Saving asks again before it replaces the other content.
                declined[tab.id] = change.now
                tab.setDisk(differs = true, missing = change.now == null)
            }
        }
    }

    override fun forgetRecent() = documents.recent.clear()

    override fun rename(tab: Document, name: String) {
        val file = tab.file
        if (file == null) {
            if (documents.tabs.any { it !== tab && it.isNew && it.name == name }) message = "This name is already used by another tab."
            else tab.rename(name)
            return
        }
        if (name == file.name) return
        if (saving != null || reloading === tab) {
            message = "The file is being used now. Try again in a moment."
            return
        }
        saving = tab.id
        viewModelScope.launch {
            try {
                repair.join()
                when (val result = files.rename(file.uri, name)) {
                    is FileOperationResult.Saved -> {
                        tab.rename(result.file.name, result.file)
                        declined.remove(tab.id)
                    }
                    is FileOperationResult.Failure -> message = result.message
                    else -> error("Unexpected result of renaming")
                }
            } finally {
                saving = null
            }
        }
    }

    private fun write(tab: Document, uri: String, expected: String?, closeAfter: Boolean, copy: Boolean = false) {
        if (saving != null) {
            message = "Another file is still being saved. Try again in a moment."
            return
        }
        // The old content, read before the save, would replace the new one in the editor.
        if (reloading === tab) {
            message = "\"${tab.name}\" is just being reloaded. Try again in a moment."
            return
        }
        saving = tab.id
        val expectedFormat = tab.originalFormat
        viewModelScope.launch {
            try {
                repair.join()
                // The new text is in the private storage before the file is touched.
                val state = documents.state()
                val number = ++order
                withContext(Dispatchers.IO) { store(state, number) }?.let(::warn)
                val snapshot = tab.snapshot()
                val savedCaret = tab.value.selection.end
                when (val result = files.save(uri, snapshot.text, snapshot.format, expected, expectedFormat, retain = !copy)) {
                    is FileOperationResult.Saved -> {
                        if (!copy) {
                            tab.markSaved(snapshot, result.file)
                            coding?.saved(tab, savedCaret)
                            declined.remove(tab.id)
                            documents.forget(uri)
                            if (closeAfter && !tab.modified) documents.close(tab)
                        }
                        keepReplaced(uri, result, expectedFormat)
                    }
                    is FileOperationResult.ChangedElsewhere -> conflict = Conflict(tab, closeAfter)
                    is FileOperationResult.Failure -> {
                        message = result.message
                        result.lost?.let { decodeOld(it, expectedFormat) }?.let { keep(uri, tab.name, it.text, it.format, BackupReason.SAVED) }
                    }
                    is FileOperationResult.Opened -> error("Unexpected result of saving")
                }
            } finally {
                saving = null
            }
        }
    }

    override fun openFolder(tree: String, use: suspend (FolderItem) -> Unit) {
        viewModelScope.launch {
            try {
                use(withContext(Dispatchers.IO) { storage.openFolder(tree) })
            } catch (_: Exception) {
                message = "The folder could not be opened."
            }
        }
    }

    override fun tidyFolders() {
        val used = workspace.roots.map { it.uri } + listOfNotNull(documents.search.folder?.uri) +
            documents.tabs.mapNotNull { it.file?.uri } + documents.recent.map { it.uri } + inSessions + projects.flatMap { it.files() }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                storage.releaseFolders { folder ->
                    val (provider, path) = documentPath(folder) ?: return@releaseFolders true
                    used.any { one -> documentPath(one).let { it == null || it.first == provider && (it.second == path || it.second.startsWith(path.removeSuffix("/") + if (path.endsWith(":")) "" else "/")) } }
                }
            } catch (_: RuntimeException) {
                // Only the list of allowed folders in the settings of the phone stays longer.
            }
        }
    }

    override fun loadProject(panel: ProjectPanel, uri: String) {
        val before = panel.write()
        viewModelScope.launch {
            when (val result = files.open(uri)) {
                is FileOperationResult.Opened ->
                    if (panel.write() != before) message = "The project was changed meanwhile, so the other one was not opened."
                    else if (panel.read(result.content.text)) panel.file = FolderItem(uri, result.file.name)
                    else message = "The workspace could not be opened.\nIt seems the file to open is not a valid project file."
                is FileOperationResult.Failure -> message = result.message
                else -> {}
            }
        }
    }

    override fun saveProject(panel: ProjectPanel, uri: String, copy: Boolean) {
        if (documents.byFile(uri)?.modified == true) {
            message = "This file is open in the editor with unsaved changes. Save or close it first."
            return
        }
        val text = panel.write()
        viewModelScope.launch {
            when (val result = files.save(uri, text, FileEncoding.UTF8, null, retain = !copy)) {
                is FileOperationResult.Saved -> {
                    if (!copy) {
                        panel.file = FolderItem(uri, result.file.name)
                        if (panel.write() == text) panel.modified = false
                    }
                    keepReplaced(uri, result)
                }
                is FileOperationResult.Failure -> message = result.message
                else -> message = MEANWHILE
            }
        }
    }

    override fun addToProject(panel: ProjectPanel, node: ProjectPanel.Node, uris: List<String>) {
        panel.addFiles(node, uris)
        viewModelScope.launch(Dispatchers.IO) {
            for (uri in uris) try {
                storage.retainAccess(storage.metadata(uri))
            } catch (_: Exception) {
                // The file opens now and may be refused after a restart. Opening it then says so.
            }
        }
    }

    override fun addTreeToProject(panel: ProjectPanel, node: ProjectPanel.Node, tree: String) = openFolder(tree) { folder ->
        try {
            if (!panel.addTree(node, folder) { withContext(Dispatchers.IO) { storage.children(it) } }) message = "Only part of the folder was added. The limit is ${ProjectPanel.MOST_FILES} files and ${ProjectPanel.MOST_DEPTH} levels of folders."
        } catch (_: IOException) {
            message = "Part of the folder could not be read."
        }
    }

    override suspend fun searchFiles(replace: Boolean) = documents.search.inFiles(folderSearch, replace)

    override fun saveSession(uri: String) {
        if (documents.byFile(uri) != null) {
            message = "This file is open in the editor. Choose another name for the session."
            return
        }
        val tabs = documents.tabs.filter { it.file != null }
        val lists = List(2) { view -> if (view == 1 && !documents.split) emptyList() else documents.tabsOf(view).filter { it.file != null } }
        fun entries(view: Int) = lists[view].map { tab ->
            val index = LineIndex(tab.value.text)
            val folding = tab.currentFolding()
            val caret = (if (view == documents.view) null else documents.caretOf(tab, view)) ?: tab.value.selection
            SessionFile.Tab(tab.file!!.uri, Languages[tab.language].menu, caret.start, caret.end, index.lineAt(tab.top.coerceIn(0, tab.value.text.length)), tab.place.left,
                tab.bookmarks.toList(), folding.from.indices.filter(folding::isClosed).map { index.lineAt(folding.from[it]) }, tab.locked, tab.rightToLeft,
                tab.id in documents.pinned, documents.colors[tab.id] ?: 0)
        }
        fun active(view: Int) = maxOf(0, lists[view].indexOf(documents.shownIn(view)))
        val text = SessionFile.write(SessionFile.Content(entries(0), active(0), entries(1), active(1), documents.view))
        viewModelScope.launch {
            when (val result = files.save(uri, text, FileEncoding.UTF8, null, retain = false)) {
                is FileOperationResult.Failure -> message = result.message
                !is FileOperationResult.Saved -> message = MEANWHILE
                else -> {
                    inSessions = (tabs.map { it.file!!.uri } + inSessions).distinct().take(MOST_IN_SESSIONS)
                    settings.keepTexts(SESSIONS, inSessions)
                    keepReplaced(uri, result)
                }
            }
        }
    }

    override fun loadSession(uri: String) {
        if (opening) return
        opening = true
        viewModelScope.launch {
            try {
                repair.join()
                val content = when (val result = files.open(uri, retain = false)) {
                    is FileOperationResult.Opened -> withContext(Dispatchers.Default) { SessionFile.read(result.content.text) }
                    is FileOperationResult.Failure -> return@launch run { message = result.message }
                    else -> null
                } ?: return@launch run { message = "Session file is either corrupted or not valid." }
                val all = content.tabs + content.second
                message = documents.open(all.map { it.uri }, files)
                for (one in all.distinctBy { it.uri }) {
                    val tab = documents.byFile(one.uri) ?: continue
                    // The file may have changed since, so the ends could now be in the middle of a character.
                    val text = tab.value.text
                    Languages.ofMenu(one.language)?.let { if (it.id != tab.language) tab.chooseLanguage(it.id) }
                    tab.edit(tab.value.copy(selection = TextRange(text.wholeOffset(one.start), text.wholeOffset(one.end))))
                    val index = LineIndex(tab.value.text)
                    tab.restoreSessionScroll(index, one)
                    tab.bookmarks = one.marks.filter { it < index.lines }.toSet()
                    tab.rightToLeft = one.rightToLeft
                    if (one.folds.isNotEmpty()) withContext(Dispatchers.Default) { findFolds(index, tab.language) }?.let { found ->
                        if (tab.value.text == found.text) tab.fold(found.closing { index.lineAt(found.from[it]) in one.folds })
                    }
                    tab.locked = one.readOnly
                    if (one.pinned != (tab.id in documents.pinned)) documents.togglePin(tab)
                    if (one.color == 0) documents.colors.remove(tab.id) else documents.colors[tab.id] = one.color
                }
                fun shown(tabs: List<SessionFile.Tab>, at: Int) = tabs.getOrNull(at)?.let { documents.byFile(it.uri) }
                val first = shown(content.tabs, content.active)
                if (content.second.isEmpty()) first?.let { documents.current = it }
                else {
                    fun ids(tabs: List<SessionFile.Tab>) = tabs.mapNotNull { documents.byFile(it.uri)?.id }.toSet()
                    val main = ids(content.tabs)
                    documents.arrange(ids(content.second).associateWith { if (it in main) 3 else 2 }, listOf(first, shown(content.second, content.secondActive)), content.view)
                }
            } finally {
                opened()
            }
        }
    }

    /** Android has no Recycle Bin for files, so the text goes to the backups first. */
    override fun discard(tab: Document) {
        val file = tab.file ?: return
        if (saving != null || opening) return
        saving = tab.id
        viewModelScope.launch {
            try {
                repair.join()
                when (val now = files.open(file.uri, tab.originalFormat, retain = false)) {
                    is FileOperationResult.Opened -> try {
                        withContext(Dispatchers.IO) { older.add(file.uri, tab.name, now.content.text, now.content.format, BackupReason.DELETED) }
                    } catch (_: IOException) {
                        message = "The text could not be put into the backups, so the file was not deleted."
                        return@launch
                    }
                    is FileOperationResult.Failure -> {
                        message = "The file was not deleted. " + now.message
                        return@launch
                    }
                    else -> return@launch
                }
                if (!files.delete(file.uri)) {
                    message = "The place where this file is stored does not allow deleting it."
                    return@launch
                }
                documents.close(tab)
                documents.forget(file.uri)
            } finally {
                saving = null
            }
        }
    }

    override fun monitor(tab: Document) {
        when {
            tab.monitoring -> tab.monitoring = false
            tab.isNew || tab.fileMissing -> message = "The file should exist to be monitored."
            tab.modified -> message = "The document has unsaved changes. Save it before you turn monitoring on."
            else -> tab.monitoring = true
        }
    }

    private suspend fun follow(tab: Document) {
        val file = tab.file
        if (file == null || saving == tab.id || opening) return
        val state = files.check(file, tab.originalFormat, tab.original, tab.format, tab.value.text)
        if (!tab.monitoring || tab.file !== file) return
        if (state is DiskState.Same) return tab.refresh(state.file)
        if (state !is DiskState.Changed) return
        when (val result = files.open(file.uri, tab.originalFormat, retain = false)) {
            is FileOperationResult.Opened -> if (tab.monitoring && tab.file === file) tab.follow(result.content, result.file)
            is FileOperationResult.Failure -> {
                tab.monitoring = false
                message = "Monitoring of \"${tab.name}\" has ended. " + result.message
            }
            else -> {}
        }
    }

    /** A file or a text that another app sent here. */
    fun receive(uris: List<String>, text: String?) {
        if (uris.isNotEmpty()) open(uris) {} else if (!text.isNullOrEmpty()) {
            if (!fitsEditor(text)) message = "The text would be too large for the editor. Nothing was changed."
            else {
                if (!documents.current.isBlank) documents.create()
                documents.current.let { it.edit(TextFieldValue(it.withNewlinesOf(text), TextRange(0))) }
            }
        }
    }

    override suspend fun readText(uri: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        try {
            val file = storage.metadata(uri)
            if ((file.sizeBytes ?: 0) > SMALL_FILE) null
            else storage.openRead(uri).use { readBounded(it, SMALL_FILE) }?.let { file.name to it.decodeToString(throwOnInvalidSequence = true) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    override suspend fun writeText(uri: String, text: String): Boolean = withContext(Dispatchers.IO) {
        try {
            storage.write(uri, text.toByteArray())
            true
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    override suspend fun digest(uri: String, algorithm: HashAlgorithm): String = withContext(Dispatchers.IO) {
        try {
            val name = storage.metadata(uri).name
            try {
                storage.openRead(uri).use { Checksums.file(it, algorithm) { !isActive } } + "  " + name
            } catch (_: IOException) {
                "$name: The file could not be read."
            }
        } catch (_: IOException) {
            "The file could not be read."
        } catch (_: SecurityException) {
            "Access to the file was lost."
        }
    }

    override suspend fun lastModified(uri: String) = withContext(Dispatchers.IO) {
        try {
            storage.metadata(uri).lastModified
        } catch (_: Exception) {
            null
        }
    }

    override fun dismissMessage() {
        message = null
    }

    override fun dismissConflict() {
        conflict = null
    }

    override fun onCleared() {
        plugins.runner.stop()
        coding?.close()
    }

    internal companion object {
        private const val MEANWHILE = "Another app changed the file at the same moment, so it was not saved. Save it again or choose another name."
        private const val SMALL_FILE = 4 * 1024 * 1024
        private const val FOUND = "find"
        private const val FOLDERS = "folders"
        private const val DIRECTORY = "directory"
        private const val FILTERS = "filters"
        private const val PROJECT = "project"
        private const val SESSIONS = "sessions"
        /** Android limits how many files an app may keep access to. */
        private const val MOST_IN_SESSIONS = 200
        private val MONITOR_PAUSE = 1000.milliseconds
        private const val REPLACED = "replace"
        private val BACKUP_PAUSE = 10.minutes
        /** The UI tests put a storage in memory here. */
        var openStorage: (Application) -> FileStorage = ::AndroidFileStorage
    }
}

internal fun Document.restoreSessionScroll(index: LineIndex, one: SessionFile.Tab) {
    val row = one.firstLine.takeIf { it in 0 until index.lines } ?: 0
    top = index.starts[row]
    place = ScrollPlace(row.toFloat(), one.xOffset)
    sessionScroll++
}
