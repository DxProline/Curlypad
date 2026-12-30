package com.dxproline.editor.macro

import com.dxproline.editor.xml.add
import com.dxproline.editor.xml.Diagnostics
import com.dxproline.editor.xml.elements
import com.dxproline.editor.xml.required
import com.dxproline.editor.xml.SafeXml
import com.dxproline.editor.xml.XmlItems
import com.dxproline.editor.xml.xmlResult

import org.w3c.dom.Element

sealed interface Step {
    data class Text(val text: String) : Step
    data class Menu(val id: Int) : Step
    data class Search(val needle: String, val replacement: String? = null, val mode: Int = 0,
                      val flags: Int = 0, val command: Int = 1) : Step
    data class Editor(val message: Int, val w: Long, val l: Long) : Step
}
data class Macro(val name: String, val steps: List<Step>, val key: Int = 0,
                 val ctrl: Boolean = false, val alt: Boolean = false, val shift: Boolean = false,
                 val incomplete: Boolean = false)

/** A line of the Run menu. Its [line] is an address of a page or the name of an app and may contain variables such as $(CURRENT_WORD). */
data class RunCommand(val name: String, val line: String, val key: Int = 0,
                      val ctrl: Boolean = false, val alt: Boolean = false, val shift: Boolean = false)

/** Key 0 means that a command has none. */
data class Keys(val key: Int, val ctrl: Boolean, val alt: Boolean, val shift: Boolean)
data class KeyChanges(val menu: Map<Int, Keys> = emptyMap(), val editor: Map<Int, Keys> = emptyMap())

/** Another value than yes and no is an error. A key without its Ctrl would be a plain letter. */
private fun Element.flag(key: String) = when (getAttribute(key)) {
    "", "no" -> false
    "yes" -> true
    else -> error(key)
}
private fun Boolean.yn() = if (this) "yes" else "no"
private fun Element.keys() = Keys(getAttribute("Key").ifEmpty { "0" }.toInt().also { require(it in 0..255) }, flag("Ctrl"), flag("Alt"), flag("Shift"))
private fun Element.set(keys: Keys) {
    setAttribute("Key", keys.key.toString())
    setAttribute("Ctrl", keys.ctrl.yn())
    setAttribute("Alt", keys.alt.yn())
    setAttribute("Shift", keys.shift.yn())
}

/** Saved macros and commands in the format of shortcuts.xml of Notepad++. */
object MacroXml {
    private fun section(xml: String): Element {
        val root = SafeXml.parse(xml).documentElement
        require(root.tagName == "NotepadPlus")
        // A file with keys only has none.
        val all = root.elements("Macros")
        require(all.size < 2)
        return all.firstOrNull() ?: root.add("Macros")
    }

    fun load(xml: String): Result<XmlItems<Macro>> = xmlResult {
        val d = Diagnostics()
        val macros = mutableListOf<Macro>()
        d.children(section(xml),"NotepadPlus/Macros","Macro") { m,at ->
            macros += decode(m,d,at)
        }
        XmlItems(macros.toList(),d.warnings.toList())
    }

    private fun decode(m: Element, d: Diagnostics = Diagnostics(), at: String = "Macro"): Macro {
        val warningsBefore = d.warnings.size
        fun flag(key: String) = m.flag(key)
        val steps = mutableListOf<Step>()
        var searching = false
        var term: String? = null
        var replacement: String? = null
        var mode = 0
        var flags = 0
        fun action(a: Element) {
            require(a.tagName == "Action") { "Unsupported macro element" }
            val type = a.required("type").toInt()
            val msg = a.required("message").toInt()
            val w = a.getAttribute("wParam").ifEmpty { "0" }.toLong()
            val l = a.getAttribute("lParam").ifEmpty { "0" }.toLong()
            val s = a.getAttribute("sParam")
            require(!searching || type == 3)
            when (type) {
                0 -> steps += Step.Editor(msg,w,l)
                1 -> { require(msg == 2170); steps += Step.Text(s) }
                2 -> { require(w in 1..Int.MAX_VALUE.toLong()); steps += Step.Menu(w.toInt()) }
                3 -> {
                    require(l in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
                    require(searching == (msg != 1700))
                    when (msg) {
                        1700 -> { searching = true; term = null; replacement = null; mode = 0; flags = 0 }
                        1601 -> term = s
                        1602 -> replacement = s
                        1625 -> mode = l.toInt().also { require(it in 0..2) }
                        1702 -> flags = l.toInt()
                        1701 -> {
                            steps += Step.Search(requireNotNull(term), replacement,mode,flags,l.toInt())
                            searching = false
                        }
                        else -> error("Unsupported search action $msg")
                    }
                }
                else -> error("Unsupported action $type")
            }
        }
        m.elements().forEachIndexed { index,a ->
            val path = "$at/"+a.tagName+"["+(index+1)+"]"
            if (searching && (a.getAttribute("type") != "3" || a.getAttribute("message") == "1700")) {
                d.warn(path,"Unfinished preceding search")
                searching = false
            }
            if (d.item(path) { action(a) } == null) searching = false
        }
        if (searching) d.warn(at,"Incomplete search")
        require(steps.isNotEmpty()) { "No usable actions" }
        return Macro(m.required("name"),steps,m.getAttribute("Key").ifEmpty { "0" }.toInt(),
            flag("Ctrl"),flag("Alt"),flag("Shift"), d.warnings.size != warningsBefore).also {
                require(it.key in 0..255 && it.name.isNotBlank())
            }
    }

    /** Insert by name. Explicit replace is required to overwrite an existing macro. */
    fun save(macro: Macro, xml: String = "<NotepadPlus><Macros/></NotepadPlus>",
             replace: Boolean = false): Result<String> = xmlResult {
        require(!macro.incomplete && macro.name.isNotBlank() && macro.key in 0..255 && macro.steps.size <= 100000)
        val parent = section(xml)
        val old = parent.elements("Macro").filter { it.getAttribute("name") == macro.name }
        require(old.isEmpty() || (replace && old.size == 1))
        old.firstOrNull()?.let { parent.removeChild(it) }
        add(parent, macro)
        SafeXml.render(parent.ownerDocument).also {
            check(decode(section(it).elements("Macro").last()) == macro)
        }
    }

    private fun add(parent: Element, macro: Macro) {
        require(!macro.incomplete)
        val m = parent.add("Macro","name" to macro.name,"Key" to macro.key,"Ctrl" to macro.ctrl.yn(),
            "Shift" to macro.shift.yn(),"Alt" to macro.alt.yn())
        var size = 0L
        fun action(type: Int, msg: Int, w: Long = 0, l: Long = 0, s: String = "") {
            size += 80L + s.length
            require(size <= 8 * 1024 * 1024)
            m.add("Action", "type" to type, "message" to msg, "wParam" to w, "lParam" to l, "sParam" to s)
        }
        for (step in macro.steps) when (step) {
            is Step.Text -> action(1,2170,s = step.text)
            is Step.Editor -> action(0,step.message,step.w,step.l)
            is Step.Menu -> action(2,0,step.id.toLong())
            is Step.Search -> {
                action(3,1700)
                action(3,1601,s = step.needle)
                step.replacement?.let { action(3,1602,s = it) }
                action(3,1625,l = step.mode.toLong())
                action(3,1702,l = step.flags.toLong())
                action(3,1701,l = step.command.toLong())
            }
        }
    }

    fun loadCommands(xml: String): Result<XmlItems<RunCommand>> = xmlResult {
        val d = Diagnostics()
        val commands = mutableListOf<RunCommand>()
        SafeXml.parse(xml).documentElement.elements("UserDefinedCommands").firstOrNull()?.let { all ->
            d.children(all, "NotepadPlus/UserDefinedCommands", "Command") { e, _ ->
                commands += command(e)
            }
        }
        XmlItems(commands.toList(), d.warnings.toList())
    }

    private fun command(e: Element): RunCommand {
        val line = e.textContent.trim().also { require(it.isNotEmpty()) }
        return e.keys().let { RunCommand(e.required("name"), line, it.key, it.ctrl, it.alt, it.shift) }
    }

    fun loadKeys(xml: String): Result<KeyChanges> = xmlResult {
        val d = Diagnostics()
        val root = SafeXml.parse(xml).documentElement
        fun read(section: String, item: String, id: String) = buildMap {
            root.elements(section).firstOrNull()?.let { all ->
                d.children(all, section, item) { e, _ ->
                    put(e.required(id).toInt(), e.keys())
                }
            }
        }
        KeyChanges(read("InternalCommands", "Shortcut", "id"), read("ScintillaKeys", "ScintKey", "ScintID"))
    }

    /** Changes [base], so what this app does not know stays in it, also macros and keys that it could not read. */
    fun write(macros: List<Macro>, commands: List<RunCommand>, keys: KeyChanges = KeyChanges(), base: String? = null): Result<String> = xmlResult {
        val root = SafeXml.parse(base ?: "<NotepadPlus><Macros/><UserDefinedCommands/></NotepadPlus>").documentElement
        require(root.tagName == "NotepadPlus")
        fun one(tag: String) = root.elements(tag).firstOrNull() ?: root.add(tag)
        /** Takes out all elements that can be read. */
        fun <T : Any> take(parent: Element, tag: String, read: (Element) -> T): MutableList<Pair<T, Element>> =
            parent.elements(tag).mapNotNull { e -> xmlResult { read(e) }.getOrNull()?.let { it to e } }.onEach { parent.removeChild(it.second) }.toMutableList()

        val all = one("Macros")
        val known = take(all, "Macro") { decode(it) }
        for (macro in macros) {
            val at = known.indexOfFirst { it.first == macro }.takeIf { it >= 0 }
                ?: known.indexOfFirst { it.first.steps == macro.steps && it.first.incomplete == macro.incomplete && it.first !in macros }
            if (at < 0) add(all, macro) else known.removeAt(at).second.let {
                it.setAttribute("name", macro.name)
                it.set(Keys(macro.key, macro.ctrl, macro.alt, macro.shift))
                all.appendChild(it)
            }
        }
        val run = one("UserDefinedCommands")
        take(run, "Command", ::command)
        for ((name, line, key, ctrl, alt, shift) in commands) run.add("Command", "name" to name).apply { set(Keys(key, ctrl, alt, shift)) }
            .appendChild(root.ownerDocument.createTextNode(line))

        fun put(section: String, item: String, id: String, changes: Map<Int, Keys>, vararg more: Pair<String, Any>) {
            if (changes.isEmpty() && root.elements(section).isEmpty()) return
            val parent = one(section)
            val left = LinkedHashMap(changes)
            for (e in parent.elements(item)) {
                val number = xmlResult { e.required(id).toInt() }.getOrNull() ?: continue
                val new = left.remove(number)
                // A key that could not be read stays, unless it has a new one.
                if (new != null) e.set(new) else if (xmlResult { e.keys() }.isSuccess) parent.removeChild(e)
            }
            for ((number, key) in left) parent.add(item, id to number, *more).set(key)
        }
        put("InternalCommands", "Shortcut", "id", keys.menu)
        put("ScintillaKeys", "ScintKey", "ScintID", keys.editor, "menuCmdID" to 0)
        SafeXml.render(root.ownerDocument).also {
            check(load(it).getOrThrow().toList() == macros && loadCommands(it).getOrThrow().toList() == commands && loadKeys(it).getOrThrow() == keys)
        }
    }
}
