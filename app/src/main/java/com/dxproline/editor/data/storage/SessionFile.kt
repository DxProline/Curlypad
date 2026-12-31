package com.dxproline.editor.data.storage

import com.dxproline.editor.xml.SafeXml
import com.dxproline.editor.xml.elements

/** The file of File > Save Session, in the format of Notepad++. The names of files are their addresses in Android. */
object SessionFile {
    class Tab(
        val uri: String, val language: String = "", val start: Int = 0, val end: Int = 0, val firstLine: Int = 0, val xOffset: Int = 0,
        val marks: List<Int> = emptyList(), val folds: List<Int> = emptyList(), val readOnly: Boolean = false, val rightToLeft: Boolean = false,
        val pinned: Boolean = false, /** 1 to 5, 0 without a color. */ val color: Int = 0,
    )
    /** [second] are the tabs of the other view. A file in both lists is a clone. */
    class Content(val tabs: List<Tab>, val active: Int, val second: List<Tab> = emptyList(), val secondActive: Int = 0, val view: Int = 0)

    private fun escape(text: String) = buildString {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            // As plain characters they would come back as spaces.
            '\t', '\n', '\r' -> append("&#${c.code};")
            else -> append(c)
        }
    }
    private fun yes(on: Boolean) = if (on) "yes" else "no"

    fun write(content: Content): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" ?>\r\n<NotepadPlus>\r\n    <Session activeView=\"${content.view}\">\r\n")
        fun list(name: String, tabs: List<Tab>, active: Int) {
        append("        <$name activeIndex=\"$active\">\r\n")
        for (tab in tabs) with(tab) {
            append("            <File firstVisibleLine=\"$firstLine\" xOffset=\"$xOffset\" startPos=\"$start\" endPos=\"$end\" lang=\"${escape(language)}\" ")
            append("encoding=\"-1\" userReadOnly=\"${yes(readOnly)}\" filename=\"${escape(uri)}\" tabColourId=\"${color - 1}\" RTL=\"${yes(rightToLeft)}\" ")
            append("tabPinned=\"${yes(pinned)}\">\r\n")
            marks.sorted().forEach { append("                <Mark line=\"$it\" />\r\n") }
            folds.sorted().forEach { append("                <Fold line=\"$it\" />\r\n") }
            append("            </File>\r\n")
        }
        append("        </$name>\r\n")
        }
        list("mainView", content.tabs, content.active)
        list("subView", content.second, content.secondActive)
        append("    </Session>\r\n</NotepadPlus>\r\n")
    }

    /** Null when the text is no session. Values that make no sense count as missing. */
    fun read(text: String): Content? = try {
        val session = SafeXml.parse(text).documentElement.takeIf { it.tagName == "NotepadPlus" }?.elements("Session")?.firstOrNull()
        session?.let {
            fun view(name: String) = session.elements(name).firstOrNull()
            fun active(name: String, tabs: List<Tab>) = view(name)?.getAttribute("activeIndex")?.toIntOrNull()?.coerceIn(0, maxOf(0, tabs.lastIndex)) ?: 0
            fun tabs(name: String) = view(name)?.elements("File").orEmpty().map { file ->
                fun number(name: String) = file.getAttribute(name).toIntOrNull()?.coerceAtLeast(0) ?: 0
                fun lines(tag: String) = file.elements(tag).mapNotNull { it.getAttribute("line").toIntOrNull()?.takeIf { line -> line >= 0 } }
                fun flag(name: String) = file.getAttribute(name) == "yes"
                Tab(file.getAttribute("filename"), file.getAttribute("lang"), number("startPos"), number("endPos"), number("firstVisibleLine"), number("xOffset"),
                    lines("Mark"), lines("Fold"), flag("userReadOnly"), flag("RTL"), flag("tabPinned"),
                    (file.getAttribute("tabColourId").toIntOrNull() ?: -1).let { if (it in 0..4) it + 1 else 0 })
            }.filter { it.uri.isNotEmpty() }
            val main = tabs("mainView")
            val second = tabs("subView")
            // A session with everything in the other view is one with a single view.
            if (main.isEmpty()) Content(second, active("subView", second))
            else Content(main, active("mainView", main), second, active("subView", second), if (second.isNotEmpty() && session.getAttribute("activeView") == "1") 1 else 0)
        }
    } catch (_: Exception) {
        null
    }
}
