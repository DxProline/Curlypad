package com.dxproline.editor.ui.editor

import androidx.compose.runtime.*
import com.dxproline.editor.data.storage.replaceFile
import com.dxproline.editor.macro.*
import com.dxproline.editor.lines.EditMenu
import com.dxproline.editor.lines.canComment
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The numbers that Notepad++ gives to the entries of its menu. A macro in shortcuts.xml knows a command only by its number. */
internal class MenuIds(source: String) {
    private val commands = HashMap<Int, String>()
    private val ids = HashMap<String, Int>()
    /** Commands that Notepad++ writes into a macro. Those that only open a window are not among them. */
    private val recorded = HashSet<String>()
    /** Paths in the menu with their commands. */
    val entries = ArrayList<Pair<String, String>>()

    init {
        for (line in source.lineSequence()) {
            val number = line.substringBefore('\t')
            val id = number.removeSuffix("+").toIntOrNull() ?: continue
            val command = NppMenu.command(line.substringAfter('\t').split('/')) ?: continue
            commands.putIfAbsent(id, command)
            if (ids.putIfAbsent(command, id) == null) entries += line.substringAfter('\t') to command
            if (number.endsWith("+")) recorded += command
        }
    }

    fun commandOf(id: Int) = commands[id]
    fun idOf(command: String) = ids[command]
    fun toRecord(command: String): Int? = if (command in recorded) ids[command] else null
}

/** Macros and the commands of the Run menu. [file] keeps the saved ones. */
class Macros(private val file: File? = null, menu: () -> String? = { null }) {
    internal val ids by lazy { menu()?.let(::MenuIds) }
    /** Changed keys as they stand in the file, by the numbers of commands and of messages. */
    private var keys = KeyChanges()
    /** The file as it stands, with everything that this app does not know. */
    private var source: String? = null
    private var locked = false
    val saved = mutableStateListOf<Macro>()
    val commands = mutableStateListOf<RunCommand>()
    var recording by mutableStateOf(false)
        private set
    /** The last recorded macro, empty before the first one. */
    var current by mutableStateOf(emptyList<Step>())
        private set
    var currentSaved by mutableStateOf(false)
        private set
    /** Something happened that a macro cannot repeat. */
    var skipped = false
        private set
    private val steps = ArrayList<Step>()

    init {
        val xml = file?.takeIf(File::exists)?.let { try { it.readText() } catch (_: IOException) { null } }
        val macros = xml?.let { MacroXml.load(it).getOrNull() }
        val lines = xml?.let { MacroXml.loadCommands(it).getOrNull() }
        // A damaged file is set aside. One that cannot be read or moved now stays as it is, nothing is written over it.
        if (xml == null) locked = file?.exists() == true
        else if (macros == null || lines == null)
            locked = !file.renameTo(generateSequence(1) { it + 1 }.map { File(file.path + "-$it.kept") }.first { !it.exists() })
        else source = xml
        saved += macros?.let { all -> unique(all, Macro::name) { one, name -> one.copy(name = name) } } ?: listOf(Macro("Trim Trailing Space and Save", listOf(Step.Menu(42024), Step.Menu(41006)), 83, alt = true, shift = true))
        commands += lines?.let { all -> unique(all, RunCommand::name) { one, name -> one.copy(name = name) } } ?: listOf(RunCommand("Get PHP help", "https://www.php.net/$(CURRENT_WORD)", 112, alt = true),
            RunCommand("Wikipedia Search", "https://en.wikipedia.org/wiki/Special:Search?search=$(CURRENT_WORD)", 114, alt = true))
        keys = xml?.let { MacroXml.loadKeys(it).getOrNull() } ?: KeyChanges()
        publish()
    }

    /** Two with the same name could not be told apart. */
    private fun <T> unique(all: List<T>, name: (T) -> String, rename: (T, String) -> T): List<T> {
        val used = HashSet<String>()
        return all.map { one -> if (used.add(name(one))) one else rename(one, generateSequence(2) { it + 1 }.map { "${name(one)} ($it)" }.first { it !in all.map(name) && used.add(it) }) }
    }

    private fun publish() {
        fun Keys.shortcut() = Shortcut.of(key, ctrl, alt, shift)
        Shortcuts.changed = if (keys.menu.isEmpty()) emptyMap() else keys.menu.entries.mapNotNull { (id, keys) -> ids?.commandOf(id)?.let { it to keys.shortcut() } }.toMap()
        Shortcuts.editor = keys.editor.mapValues { it.value.shortcut() }
        Shortcuts.own = (saved.map { MACRO + it.name to Shortcut.of(it.key, it.ctrl, it.alt, it.shift) } + commands.map { RUN + it.name to Shortcut.of(it.key, it.ctrl, it.alt, it.shift) })
            .mapNotNull { (name, keys) -> keys?.let { name to it } }
    }

    /** False when it could not be written, then nothing has changed. */
    private fun store(macros: List<Macro>, lines: List<RunCommand>, keys: KeyChanges = this.keys): Boolean {
        try {
            if (locked) return false
            file?.let {
                val xml = MacroXml.write(macros, lines, keys, source).getOrThrow()
                replaceFile(it, xml.toByteArray())
                source = xml
            }
        } catch (_: Exception) {
            return false
        }
        if (saved.toList() != macros) { saved.clear(); saved += macros }
        if (commands.toList() != lines) { commands.clear(); commands += lines }
        this.keys = keys
        publish()
        return true
    }

    internal fun keysOf(command: String): Shortcut? = if (command.startsWith(EDITOR)) EditorKeys.all.firstOrNull { EDITOR + it.message == command }?.let(EditorKeys::keysOf) else Shortcuts.keysOf(command)

    /** Gives a command other [keys], or none. */
    internal fun assign(command: String, keys: Shortcut?): Boolean {
        val pressed = Keys(keys?.code ?: 0, keys?.ctrl == true, keys?.alt == true, keys?.shift == true)
        return when {
            command.startsWith(EDITOR) -> store(saved.toList(), commands.toList(), this.keys.copy(editor = this.keys.editor + (command.removePrefix(EDITOR).toInt() to pressed)))
            command.startsWith(MACRO) || command.startsWith(RUN) -> change(command, command.substringAfter(": "), keys)
            else -> ids?.idOf(command)?.let { store(saved.toList(), commands.toList(), this.keys.copy(menu = this.keys.menu + (it to pressed))) } == true
        }
    }
    internal fun restoreKeys(menu: Boolean): Boolean = store(saved.toList(), commands.toList(), if (menu) keys.copy(menu = emptyMap()) else keys.copy(editor = emptyMap()))

    fun start() {
        steps.clear()
        skipped = false
        recording = true
    }

    fun stop() {
        recording = false
        current = steps.toList()
        currentSaved = false
        steps.clear()
    }

    fun record(step: Step) {
        // Hours of typing are no macro. The limit is that of the file.
        if (recording) if (steps.size < 100_000) steps.record(step) else skipped = true
    }
    fun skip() { if (recording) skipped = true }

    /** What the keyboard has done with the text. */
    fun typed(before: String, from: Int, to: Int, after: String, caret: Int) {
        if (recording) typedSteps(before, from, to, after, caret).forEach(::record)
    }

    fun taken(name: String, macro: Boolean) = if (macro) saved.any { it.name == name } else commands.any { it.name == name }

    internal fun saveCurrent(name: String, keys: Shortcut?): Boolean =
        store(saved + Macro(name, current, keys?.code ?: 0, keys?.ctrl == true, keys?.alt == true, keys?.shift == true), commands.toList()).also { if (it) currentSaved = true }

    internal fun saveCommand(name: String, line: String, keys: Shortcut?): Boolean =
        store(saved.toList(), commands + RunCommand(name, line, keys?.code ?: 0, keys?.ctrl == true, keys?.alt == true, keys?.shift == true))

    /** Gives a saved macro or command another name and keys. */
    internal fun change(command: String, name: String, keys: Shortcut?): Boolean = store(
        saved.map { if (MACRO + it.name == command) it.copy(name = name, key = keys?.code ?: 0, ctrl = keys?.ctrl == true, alt = keys?.alt == true, shift = keys?.shift == true) else it },
        commands.map { if (RUN + it.name == command) it.copy(name = name, key = keys?.code ?: 0, ctrl = keys?.ctrl == true, alt = keys?.alt == true, shift = keys?.shift == true) else it })

    fun delete(command: String): Boolean = store(saved.filter { MACRO + it.name != command }, commands.filter { RUN + it.name != command })

    companion object {
        /** Commands of this app for the saved ones. */
        const val MACRO = "Macro: "
        const val RUN = "Run: "
        /** A key of the text with the number of its message. */
        const val EDITOR = "Key: "
    }
}

/** What a macro needs from the editor. All of it is called on the main thread. */
internal interface MacroHost {
    fun begin(): MacroText
    /** Puts the text into the document as one step of Undo. False when it cannot, the reason is then already on the screen. */
    fun commit(text: MacroText): Boolean
    /** A command that needs the editor itself, for example Save. Returns after it has finished. */
    suspend fun command(name: String)
    suspend fun search(step: Step.Search): Boolean
    fun commandOf(id: Int): String?
}

/** Commands that need nothing but the text. The others return false. */
private fun MacroText.perform(command: String, language: String): Boolean {
    val label = command.removePrefix(NppMenu.EDIT)
    when {
        command.startsWith(NppMenu.EDIT) && label in EditMenu.labels -> if (!label.startsWith("Comment/") || canComment(label, language)) run(label)
        command == "Duplicate" -> duplicate()
        command == "Select all" -> send(Sci.SELECT_ALL)
        command == "Delete" -> send(Sci.CLEAR)
        command == "Cut" -> send(Sci.CUT)
        command == "Copy" -> send(Sci.COPY)
        command == "Paste" -> send(Sci.PASTE)
        else -> return false
    }
    return true
}

/** Plays [steps] so many [times], or to the end of the text when null. Returns what to tell the user when it had to stop. */
internal suspend fun playMacro(steps: List<Step>, times: Int?, language: String, host: MacroHost): String? {
    if (steps.isEmpty()) return null
    var text = host.begin()
    return try {
        withContext(Dispatchers.Default) {
            var done = 0
            while (times == null || done < times) {
                val left = text.length - text.caret
                if (times == null && done > 0 && left == 0) break
                for (step in steps) {
                    ensureActive()
                    val name = (step as? Step.Menu)?.let { host.commandOf(it.id) ?: return@withContext "The macro contains a command (${it.id}) that this app does not have. It was stopped there." }
                    val ready = when (step) {
                        is Step.Text -> { text.type(step.text); true }
                        is Step.Editor -> text.send(step.message, step.w).also {
                            if (!it) return@withContext "The macro contains an action (${step.message}) that this app does not have. It was stopped there."
                        }
                        is Step.Menu -> text.perform(name!!, language)
                        is Step.Search -> text.search(step).let { if (it == false) return@withContext "The search text in the macro is not valid. It was stopped there." else it == true }
                    }
                    if (!ready) {
                        val going = withContext(Dispatchers.Main.immediate) {
                            host.commit(text) && (if (step is Step.Search) host.search(step) else { host.command(name!!); true }).also { if (it) text = host.begin() }
                        }
                        if (!going) return@withContext ""
                    }
                }
                done++
                if (times == null && text.length - text.caret >= left) break
            }
            null
        }.also { if (it != "") host.commit(text) }?.ifEmpty { null }
    } catch (_: MacroTooLarge) {
        "The text would be too large for the editor. The macro was stopped."
    }
}
