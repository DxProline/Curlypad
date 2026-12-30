package com.dxproline.editor

import com.dxproline.editor.utils.put
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.storage.AndroidFileStorage
import com.dxproline.editor.data.storage.FileStorage
import com.dxproline.editor.ui.editor.EditorViewModel
import com.dxproline.editor.ui.editor.NppMenu
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
/** Exact results of commands tapped in the menu of a phone, as they were written down for the desktop. Run it like [EditorUiTest]. */
class ExpectedUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val clipboard = app.getSystemService(ClipboardManager::class.java)

    private class Disk : FileStorage {
        val files = ConcurrentHashMap<String, ByteArray>()
        override fun metadata(uri: String) = (files[uri] ?: throw FileNotFoundException()).let { FileMetadata(uri, uri.substringAfterLast('/'), it.size.toLong(), canWrite = true, lastModified = it.contentHashCode().toLong()) }
        override fun openRead(uri: String) = (files[uri] ?: throw FileNotFoundException()).inputStream()
        override fun write(uri: String, bytes: ByteArray) { files[uri] = bytes }
        override fun retainAccess(file: FileMetadata) {}
        override fun canStillWrite(uri: String) = true
    }
    private val disk = Disk()

    @Before fun start() {
        bePatient()
        listOf("session", "recent-files", "backups", "shortcuts.xml").forEach { File(app.filesDir, it).deleteRecursively() }
        EditorViewModel.openStorage = { disk }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    @After fun stop() {
        scenario.close()
        EditorViewModel.openStorage = ::AndroidFileStorage
        forgetSettings()
    }
    private fun <T> model(block: EditorViewModel.() -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(ViewModelProvider(it)[EditorViewModel::class.java]) } }
        rule.waitForIdle()
        return result!!.getOrThrow()
    }
    private val doc get() = model { documents.current }
    private val text get() = doc.value.text
    private val chosen get() = doc.value.run { text.substring(selection.min, selection.max) }
    private val line get() = doc.value.run { text.replace("\r\n", "\n").let { _ -> text.substring(0, selection.min).split("\r\n", "\n", "\r").size } }
    private fun until(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!condition()) {
            assertTrue("$what did not happen, the text is <$text>", System.currentTimeMillis() < end)
            Thread.sleep(50)
            rule.waitForIdle()
        }
    }
    private fun file(name: String, bytes: ByteArray) {
        val uri = "content://test/$name"
        disk.files[uri] = bytes
        model { documents.tabs.filter { it.file?.uri == uri }.forEach { documents.close(it) }; open(listOf(uri)) }
        until("opening $name") { model { !opening && documents.current.file?.uri == uri } }
    }
    private fun file(name: String, text: String) = file(name, text.toByteArray())
    private fun hex(name: String) = disk.files.getValue("content://test/$name").joinToString(" ") { "%02X".format(it) }
    private fun bytes(hex: String) = hex.split(" ").map { it.toInt(16).toByte() }.toByteArray()
    private fun select(from: Int, to: Int = from) = model { documents.current.edit(documents.current.value.copy(selection = TextRange(from, to))) }
    private fun menu(vararg path: String) {
        rule.onAllNodesWithText(NppMenu.shown(path[0]))[0].performScrollTo().performClick()
        path.drop(1).forEach { rule.onAllNodes(hasText(NppMenu.shown(it)) and hasClickAction()).onLast().performScrollTo().performClick() }
        rule.waitForIdle()
    }
    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasContentDescription(label))
    private fun press(name: String) {
        rule.onNode(hasText(name) and hasClickAction()).performScrollTo().performClick()
        rule.waitUntil(20_000) { !model { documents.search.busy } }
        rule.waitForIdle()
    }
    private fun says(part: String) = until("\"$part\"") { rule.onAllNodesWithText(part, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun save() {
        menu("File", "Save")
        until("saving") { !doc.modified }
    }
    private fun clipLetters() = scenario.onActivity { clipboard.put(ClipData.newPlainText("", "č😀")) }
    private val copied: String get() { var it = ""; scenario.onActivity { _ -> it = clipboard.primaryClip?.getItemAt(0)?.text.toString() }; return it }

    private val a = "čat\r\nČat\nčatfish\rčat😀"
    private val b = "b1\r\nb2\r\nb3\r\nb4"

    @Test fun findingAndReplacing() {
        file("A.txt", a)
        menu("Search", "Find...")
        press("Match case")
        field("Find what:").performTextReplacement("čat")
        press("Count"); says("Count: 3 matches")
        press("Match whole word only")
        press("Count"); says("Count: 2 matches")
        press("Find Next"); assertEquals(1 to "čat", line to chosen)
        press("Find Next"); assertEquals(4 to "čat", line to chosen)
        press("Find Next"); assertEquals(1, line)
        press("Match whole word only")
        // The keys of the escapes, not the characters.
        press("Extended (\\n, \\r, \\t, \\0, \\x...)")
        field("Find what:").performTextReplacement("\\r\\n")
        rule.onAllNodesWithText("Replace").onLast().performClick()
        field("Replace with:").performTextReplacement("\\t")
        press("Replace All")
        assertEquals("čat\tČat\nčatfish\rčat😀", text)
        file("R.txt", "Čat-12\nŽesť-03")
        press("Regular expression")
        field("Find what:").performTextReplacement("^([^-\\r\\n]+)-([0-9]+)$")
        field("Replace with:").performTextReplacement("$2:$1")
        press("Replace All"); says("2 occurrences were replaced")
        assertEquals("12:Čat\n03:Žesť", text)
        field("Find what:").performTextReplacement("(")
        press("Replace All")
        assertEquals("12:Čat\n03:Žesť", text)
        file("E.txt", "a😀a")
        field("Find what:").performTextReplacement("(?=a)")
        field("Replace with:").performTextReplacement("!")
        press("Replace All")
        assertEquals("!a😀!a", text)
        menu("Edit", "Undo")
        assertEquals("a😀a", text)
    }

    @Test fun placesInTheText() {
        file("x.txt", "x{a[č]b}y")
        select(3); menu("Search", "Go to Matching Brace")
        assertEquals(TextRange(5), doc.value.selection)
        file("B.txt", b)
        menu("Search", "Go to...")
        // The system tells a new window about its focus a moment later.
        rule.waitUntil(5_000) { rule.onAllNodes(hasSetTextAction() and isFocused() and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction() and isFocused()).performTextReplacement("3")
        rule.onAllNodes(hasText("Go") and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        assertEquals(TextRange(8), doc.value.selection)
        model { documents.current.edit(TextFieldValue("b1\r\nb2!\r\nb3\r\nb4", TextRange(7))) }
        model { documents.current.edit(TextFieldValue("b1\r\nb2!\r\nb3\r\nb4?", TextRange(0))) }
        menu("Search", "Change History", "Go to Next Change"); assertEquals(2, line)
        menu("Search", "Change History", "Go to Next Change"); assertEquals(4, line)
        menu("Search", "Change History", "Go to Previous Change"); assertEquals(2, line)
        menu("Search", "Change History", "Clear Change History")
        assertTrue(doc.modified)
        assertEquals(b, String(disk.files.getValue("content://test/B.txt")))
    }

    @Test fun stylesAndBookmarks() {
        file("s.txt", "a b c")
        select(2, 3)
        menu("Search", "Style One Token", "Using 3rd Style")
        select(4, 5)
        menu("Search", "Copy Styled Text", "3rd Style")
        assertEquals("b", copied)
        fun marked(vararg lines: Int) { file("B.txt", b); lines.forEach { select((it - 1) * 4); menu("Search", "Bookmark", "Toggle Bookmark") } }
        marked(3, 1)
        select(4); menu("Search", "Bookmark", "Next Bookmark"); assertEquals(3, line)
        select(4); menu("Search", "Bookmark", "Previous Bookmark"); assertEquals(1, line)
        menu("Search", "Bookmark", "Copy Bookmarked Lines")
        assertEquals("b1\r\nb3\r\n", copied); assertEquals(b, text)
        menu("Search", "Bookmark", "Cut Bookmarked Lines")
        assertEquals("b2\r\nb4", text)
        marked(2, 4); clipLetters()
        menu("Search", "Bookmark", "Paste to (Replace) Bookmarked Lines")
        assertEquals("b1\r\nč😀\r\nb3\r\nč😀", text)
        marked(1, 3); menu("Search", "Bookmark", "Remove Bookmarked Lines"); assertEquals("b2\r\nb4", text)
        marked(2, 4); menu("Search", "Bookmark", "Remove Non-Bookmarked Lines"); assertEquals("b2\r\nb4", text)
        marked(1, 3); menu("Search", "Bookmark", "Inverse Bookmarks"); assertEquals(setOf(1, 3), doc.bookmarks)
        menu("Search", "Bookmark", "Clear All Bookmarks"); assertEquals(emptySet<Int>(), doc.bookmarks)
    }

    @Test fun fastTypingInTheSearchLosesNoLetter() {
        file("s.txt", "tea and tea")
        select(1)
        menu("Search", "Find...")
        assertEquals("tea", model { documents.search.needle })
        // All letters come before the next frame, and the text ends as it was at the start.
        rule.mainClock.autoAdvance = false
        for (typed in listOf("t", "te", "tea")) field("Find what:").performTextReplacement(typed)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals("tea", model { documents.search.needle })
        field("Find what:").assert(hasText("tea"))
    }

    @Test fun searchOpenedAgainTakesALongerWord() {
        file("s.txt", "ab\n\nextraordinarylongword\nab")
        for ((page, field) in listOf("Find..." to "Find what:", "Replace..." to "Find what:", "Mark..." to "Find what:", "Find in Files..." to "Find what:", "Incremental Search" to "Find:")) {
            for (short in listOf(1, 3)) {
                select(short)
                menu("Search", page)
                select(10)
                menu("Search", page)
                field(field).assertIsFocused()
                // The same without a frame in between, as with fast taps.
                select(short)
                menu("Search", page)
                rule.mainClock.autoAdvance = false
                scenario.onActivity { ViewModelProvider(it)[EditorViewModel::class.java].documents.run { current.edit(current.value.copy(selection = TextRange(10))) } }
                rule.mainClock.autoAdvance = true
                menu("Search", page)
                field(field).assertIsFocused()
            }
            if (page != "Incremental Search") assertEquals(page, "extraordinarylongword", model { documents.search.needle })
        }
    }

    @Test fun resultsMarksAndHints() {
        file("r.txt", "ab\nx\nab\nab")
        menu("Search", "Find...")
        field("Find what:").performTextReplacement("ab")
        press("Find All in Current Document")
        select(3)
        menu("Search", "Next Search Result"); val first = line
        menu("Search", "Next Search Result"); val second = line
        assertTrue("$first and $second", first != second && setOf(first, second).all { it in setOf(1, 3, 4) })
        menu("Search", "Previous Search Result"); assertEquals(first to "ab", line to chosen)
        menu("Search", "Mark...")
        field("Find what:").performTextReplacement("ab")
        press("Mark All")
        select(3)
        menu("Search", "Jump Down", "Find Mark Style"); assertEquals(3, line)
        menu("Search", "Jump Down", "Find Mark Style"); assertEquals(4, line)
        menu("Search", "Jump Up", "Find Mark Style"); assertEquals(3, line)
        menu("Search", "Copy Styled Text", "Find Mark Style")
        assertEquals(listOf("ab", "ab", "ab"), copied.lines().filter { it.isNotEmpty() })
        file("h.pl", "bless(")
        select(text.length)
        menu("Edit", "Auto-Completion", "Function Parameters Hint"); says("1 of ")
        menu("Edit", "Auto-Completion", "Function Parameters Next Hint"); says("2 of ")
        menu("Edit", "Auto-Completion", "Function Parameters Previous Hint"); says("1 of ")
    }

    @Test fun tabsAreSortedClosedAndLeft() {
        // This storage counts the last change from the content.
        for (name in listOf("a.txt", "b.txt", "c.txt")) file(name, "text of $name")
        fun changed() = model { documents.tabs.map { it.file!!.lastModified!! } }
        menu("Window", "Sort By", "Modified Time Ascending"); assertEquals(changed().sorted(), changed())
        menu("Window", "Sort By", "Modified Time Descending"); assertEquals(changed().sortedDescending(), changed())
        val before = model { documents.current = documents.tabs[0]; documents.current = documents.tabs[2]; documents.tabs[0].name }
        rule.onNodeWithContentDescription("Tabs").performClick()
        rule.onNode(hasText(NppMenu.shown("Recent Window")) and hasClickAction()).performClick()
        rule.waitForIdle()
        assertEquals(before, doc.name)
        model { documents.togglePin(documents.tabs.first { it.name == "b.txt" }) }
        menu("File", "Close Multiple Documents", "Close All but Pinned Documents")
        until("closing") { model { documents.tabs.map { it.name } } == listOf("b.txt") }
        model { documents.current.edit(TextFieldValue("not saved")) }
        menu("File", "Exit")
        val end = System.currentTimeMillis() + 15_000
        while (scenario.state != Lifecycle.State.DESTROYED && System.currentTimeMillis() < end) Thread.sleep(50)
        assertEquals(Lifecycle.State.DESTROYED, scenario.state)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
        until("the text after Exit") { text == "not saved" }
        assertEquals("text of b.txt", String(disk.files.getValue("content://test/b.txt")))
    }

    @Test fun conversionsAreWrittenExactly() {
        val le = "FF FE 41 00 0D 01 0D 00 0A 00 42 00"
        val results = listOf("Convert to UTF-8" to "41 C4 8D 0D 0A 42", "Convert to UTF-8-BOM" to "EF BB BF 41 C4 8D 0D 0A 42",
            "Convert to UTF-16 BE BOM" to "FE FF 00 41 01 0D 00 0D 00 0A 00 42", "Convert to ANSI" to "41 E8 0D 0A 42", "Convert to UTF-16 LE BOM" to le)
        for ((command, result) in results) {
            file("e.txt", bytes(if (command.endsWith("LE BOM")) "41 C4 8D 0D 0A 42" else le))
            assertEquals("Ač\r\nB", text)
            menu("Encoding", command)
            save()
            assertEquals(command, result, hex("e.txt"))
            assertEquals("Ač\r\nB", text)
        }
        file("n.txt", bytes("C3 A9"))
        menu("Encoding", "ANSI")
        until("the other look") { text == "Ă©" }
        menu("Encoding", "UTF-8")
        until("the first look") { text == "é" }
        assertEquals("C3 A9", hex("n.txt"))
        file("q.txt", "č😀😀")
        menu("Encoding", "Convert to ANSI")
        pressBack()
        rule.waitForIdle()
        assertEquals("č😀😀", text)
        disk.files["content://test/half.txt"] = bytes("FF FE 41")
        model { open(listOf("content://test/half.txt")) }
        until("the end of opening") { model { !opening } }
        assertFalse(model { documents.tabs.any { it.name == "half.txt" } })
        rule.onNodeWithText("OK").performClick()
        val big = ("č😀\r\n".repeat(89_999) + "č😀").toByteArray()
        file("big.txt", big)
        menu("Encoding", "Convert to UTF-16 LE BOM"); save()
        assertEquals(899_998, disk.files.getValue("content://test/big.txt").size)
        menu("Encoding", "Convert to UTF-8"); save()
        assertArrayEquals(big, disk.files.getValue("content://test/big.txt"))
    }

    @Test fun tabsAndFiles() {
        fun three() { model { documents.tabs.toList().forEach { documents.close(it) } }; listOf("A.txt", "B.txt", "C.txt").forEach { file(it, it.take(1)) }; model { documents.current = documents.tabs[1] } }
        fun names() = model { documents.tabs.joinToString("") { it.name.take(1) } }
        for ((command, left) in listOf("Close All but Active Document" to "B", "Close All to the Left" to "BC", "Close All to the Right" to "AB")) {
            three(); menu("File", "Close Multiple Documents", command); assertEquals(command, left, names())
        }
        for ((command, order) in listOf("Move to Start" to "BAC", "Move to End" to "ACB", "Move Tab Forward" to "ACB", "Move Tab Backward" to "BAC")) {
            three(); menu("View", "Tab", command); assertEquals(command, order, names()); assertEquals("B.txt", doc.name)
        }
        three(); menu("View", "Tab", "Last Tab"); assertEquals("C.txt", doc.name)
        menu("View", "Tab", "Next Tab"); assertEquals("A.txt", doc.name)
        menu("View", "Tab", "Previous Tab"); assertEquals("C.txt", doc.name)
        model { documents.current.edit(TextFieldValue("C!", TextRange(2))) }
        menu("File", "Close Multiple Documents", "Close All Unchanged"); assertEquals("C", names())
        // A foreign change is not replaced.
        disk.files["content://test/C.txt"] = "foreign".toByteArray()
        menu("File", "Save")
        Thread.sleep(500); rule.waitForIdle()
        assertEquals("foreign", String(disk.files.getValue("content://test/C.txt")))
        assertEquals("C!", text)
    }

    @Test fun foldingAndHiding() {
        val names = "abcdefg"
        val tree = "{\n" + names.map { "\"$it\": {\n" }.joinToString("") + "\"x\": 1\n" + List(8) { "}" }.joinToString("\n")
        file("tree.json", tree)
        fun hidden() = doc.folding.hidden.run { from.indices.flatMap { i -> (from[i] + 2)..to[i] } }.map { at -> text.take(at).count { it == '\n' } + 1 }.distinct()
        for (n in 1..8) {
            menu("View", "Fold Level", "$n")
            until("folding $n") { hidden().isNotEmpty() }
            assertEquals("level $n", n + 1, hidden().min())
            menu("View", "Unfold Level", "$n")
            until("unfolding $n") { hidden().isEmpty() }
        }
        menu("View", "Fold All"); until("folding") { hidden().isNotEmpty() }
        assertEquals(2, hidden().min())
        assertEquals(tree, text)
        menu("View", "Unfold All"); until("unfolding") { hidden().isEmpty() }
        file("B.txt", b)
        select(4, 10)
        menu("View", "Hide Lines")
        assertEquals(listOf(2, 3), hidden())
        assertEquals(b, text)
    }

    @Test fun viewCommandsLeaveTheText() {
        file("B.txt", b)
        select(4, 6)
        for (name in listOf("Show Space and Tab", "Show End of Line", "Show Non-Printing Characters", "Show Control Characters & Unicode EOL", "Show All Characters", "Show Indent Guide", "Show Wrap Symbol"))
            repeat(2) { menu("View", "Show Symbol", name) }
        repeat(2) { menu("View", "Word wrap") }
        menu("View", "Text Direction RTL"); assertTrue(doc.rightToLeft)
        menu("View", "Text Direction LTR"); assertFalse(doc.rightToLeft)
        val usual = model { settings.zoom }
        repeat(2) { menu("View", "Zoom", "Zoom In (Ctrl+Mouse Wheel Up)") }
        menu("View", "Zoom", "Zoom Out (Ctrl+Mouse Wheel Down)")
        assertTrue(model { settings.zoom } > usual)
        menu("View", "Zoom", "Restore Default Zoom"); assertEquals(usual, model { settings.zoom })
        assertEquals("b2", chosen); assertEquals(b, text); assertFalse(doc.modified)
        file("s.txt", "A č\r\nB"); select(2, 3)
        menu("View", "Summary...")
        for (part in listOf("Characters (without line endings): 4", "Words: 3", "Lines: 2")) says(part)
        rule.onNodeWithText("OK").performClick()
    }

    @Test fun macros() {
        fun type(text: String) { rule.onAllNodes(hasSetTextAction()).onLast().performTextInput(text); rule.waitForIdle() }
        file("m.txt", "")
        rule.onAllNodes(hasSetTextAction()).onLast().performClick()
        type("a")
        menu("Macro", "Start Recording"); type("č"); type("!"); menu("Macro", "Stop Recording")
        type("b")
        menu("Macro", "Playback"); until("the macro") { text == "ač!bč!" }
        menu("Macro", "Playback"); until("the macro") { text == "ač!bč!č!" }
        file("n.txt", "A😀B"); select(3)
        menu("Macro", "Run a Macro Multiple Times...")
        rule.onNode(hasSetTextAction() and hasText("times")).performTextReplacement("3")
        rule.onAllNodes(hasText("Run") and hasClickAction()).onLast().performClick()
        until("three times") { text == "A😀č!č!č!B" }
    }

    @Test fun aLetterOfEachCharacterSet() {
        val codec = com.dxproline.editor.data.storage.TextFileCodec
        val utf8 = com.dxproline.editor.data.model.FileEncoding.UTF8
        for (row in LETTERS.trimIndent().lines()) for (times in 1..2) {
            val (path, hex, letter) = row.split("=")
            val format = com.dxproline.editor.data.model.FileEncoding.ofMenu("Character sets/$path")!!
            val source = bytes("41 " + "$hex ".repeat(times) + "42")
            val read = codec.decode(source, exact = format).text
            assertEquals(row, "A" + letter.repeat(times) + "B", read)
            assertArrayEquals(row, source, codec.encode(read, format))
            assertArrayEquals(row, read.toByteArray(), codec.encode(read, utf8))
        }
        // One of them the whole way through the menu.
        file("k.txt", bytes("41 E1 42"))
        menu("Encoding", "Character sets", "Cyrillic", "KOI8-R")
        until("the Russian letter") { text == "A\u0410B" }
        assertEquals("41 E1 42", hex("k.txt"))
        menu("Encoding", "Convert to UTF-8"); save()
        assertEquals("41 D0 90 42", hex("k.txt"))
    }

    @Test fun searchingByTheSelection() {
        file("p.txt", "dog čat dog čat dog")
        select(0, 3)
        menu("Search", "Select and Find Next"); assertEquals(TextRange(8, 11), doc.value.selection)
        menu("Search", "Select and Find Previous"); assertEquals(TextRange(0, 3), doc.value.selection)
        menu("Search", "Find Next"); assertEquals(TextRange(8, 11), doc.value.selection)
        select(4, 7)
        select(7)
        menu("Search", "Find Next"); assertEquals("dog", chosen); assertEquals(TextRange(8, 11), doc.value.selection)
        file("t.txt", "0 aa 1 aa 2")
        select(2, 4)
        menu("Search", "Style All Occurrences of Token", "Using 2nd Style")
        select(5)
        menu("Search", "Jump Down", "2nd Style"); assertEquals(TextRange(7, 9), doc.value.selection)
        menu("Search", "Jump Up", "2nd Style"); assertEquals(TextRange(2, 4), doc.value.selection)
        file("x.txt", "x{a[č]b}y")
        select(4)
        menu("Search", "Select All In-between {} [] or ()"); assertEquals("č", chosen)
        file("r.txt", "x x x")
        menu("Search", "Replace...")
        field("Find what:").performTextReplacement("x")
        field("Replace with:").performTextReplacement("xy")
        press("Find Next")
        // The first one is the name of the page.
        rule.onAllNodes(hasText("Replace") and hasClickAction()).onLast().performScrollTo().performClick()
        until("one replacement") { !model { documents.search.busy } && text != "x x x" }
        assertEquals("xy x x", text); assertEquals(TextRange(3, 4), doc.value.selection)
        file("i.txt", "a a a"); select(2, 3)
        field("Find what:").performTextReplacement("a")
        field("Replace with:").performTextReplacement("aa")
        press("In selection")
        press("Replace All")
        assertEquals("a aa a", text)
    }

    private companion object {
        const val LETTERS = """
            Arabic/ISO 8859-6=C7=ا
            Arabic/Windows-1256=C7=ا
            Arabic/OEM 720=9F=ا
            Baltic/ISO 8859-4=C4=Ä
            Baltic/ISO 8859-13=C4=Ä
            Baltic/Windows-1257=C4=Ä
            Baltic/OEM 775=8E=Ä
            Celtic/ISO 8859-14=E9=é
            Cyrillic/ISO 8859-5=B0=А
            Cyrillic/KOI8-R=E1=А
            Cyrillic/KOI8-U=E1=А
            Cyrillic/Macintosh=80=А
            Cyrillic/OEM 866=80=А
            Cyrillic/OEM 855=A1=А
            Cyrillic/Windows-1251=C0=А
            Central European/OEM 852=9F=č
            Central European/Windows-1250=E8=č
            Chinese/Big5 (Traditional)=A4 A4=中
            Chinese/GB2312 (Simplified)=D6 D0=中
            Eastern European/ISO 8859-2=E8=č
            Greek/ISO 8859-7=C1=Α
            Greek/Windows-1253=C1=Α
            Greek/OEM 737=80=Α
            Greek/OEM 869=A4=Α
            Hebrew/ISO 8859-8=E0=א
            Hebrew/Windows-1255=E0=א
            Hebrew/OEM 862=80=א
            Japanese/Shift-JIS=82 A0=あ
            Korean/Windows 949=B0 A1=가
            Korean/EUC-KR=B0 A1=가
            North European/OEM 861 : Icelandic=82=é
            North European/OEM 865 : Nordic=82=é
            Thai/TIS-620=A1=ก
            Turkish/ISO 8859-3=AB=Ğ
            Turkish/ISO 8859-9=D0=Ğ
            Turkish/Windows-1254=D0=Ğ
            Turkish/OEM 857=A6=Ğ
            Western European/ISO 8859-1=E9=é
            Western European/ISO 8859-15=E9=é
            Western European/Windows-1252=E9=é
            Western European/OEM 850=82=é
            Western European/OEM 858=82=é
            Western European/OEM 860 : Portuguese=82=é
            Western European/OEM 863 : French=82=é
            Western European/OEM-US : CP437=82=é
            Vietnamese/Windows-1258=D0=Đ
        """
    }
}
