package com.dxproline.editor.findinfiles

import com.dxproline.editor.search.*
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class FindInFilesTest {
    private val docs = linkedMapOf("A.TXT" to "Žesť 😀\r\nžesťéd\nžesť\r", "b.log" to "žesť", "c" to "")
    private var race = false
    private var stop = false
    private val tree = object : FileTree {
        override fun children(folder: String) = when (folder) {
            "/" -> sequenceOf(Entry("sub","sub",true), Entry("bad","bad",true), Entry("A.TXT","A.TXT"), Entry("b.log","b.log"))
            "bad" -> sequence { error("denied") }
            else -> sequenceOf(Entry("/","cycle",true), Entry("c","c.txt"), Entry("A.TXT","duplicate.txt"))
        }
        override fun read(id: String, maxChars: Int) = docs.getValue(id)
        override fun replaceIfCurrent(id: String, text: String): Boolean {
            if (race) { docs[id] = "éxtra"; return false }
            docs[id] = text
            return true
        }
    }
    private val query = SearchQuery("žesť", wholeWord = true)
    private fun files() = FindInFiles(tree, FileMasks("*.txt !*.log !\\bad"))

    @Test fun wholeWordAndCycle() {
        val events = mutableListOf<FileEvent>()
        assertEquals(Totals(2,2,1,0,false), files().run("/",query,"Ř",progress = events::add))
        assertEquals("Ř 😀\r\nžesťéd\nŘ\r",docs["A.TXT"])
        assertEquals("žesť",docs["b.log"])
        assertEquals(2, events.first().sample.size)
    }
    @Test fun masks() {
        val f = FileMasks("a?.* *.log !*.log !\\folder")
        assertFalse(f.accepts(Entry("","folder",true)))
        assertTrue(f.accepts(Entry("","A1.txt")))
        assertFalse(f.accepts(Entry("","A1.log")))
        assertFalse(f.accepts(Entry("","a123.txt")))
    }
    @Test fun caseSensitiveAndNoSubfolders() {
        assertEquals(Totals(2,2,0,0,false), FindInFiles(tree,recursive=false).run("/",query.copy(matchCase=true)))
    }
    @Test fun conflict() {
        race = true
        assertEquals(Totals(2,2,0,1,false),files().run("/",query,"x"))
        assertEquals("éxtra",docs["A.TXT"])
    }
    @Test fun failuresDoNotStopTraversal() {
        docs.remove("A.TXT")
        assertEquals(Totals(3,1,1,2,false), FindInFiles(tree).run("/",query,"X"))
        assertEquals("X",docs["b.log"])
    }
    @Test fun stopBeforeWrite() {
        val blocked = object : FileTree by tree {
            override fun read(id: String, maxChars: Int) = tree.read(id,maxChars).also { stop = true }
        }
        assertTrue(FindInFiles(blocked).run("/",query,"X",{stop}).stopped)
        assertTrue(docs.getValue("A.TXT").startsWith("Ž"))
    }
    @Test fun stopDuringASlowExpressionIsNoError() {
        docs["A.TXT"] = "a".repeat(60) + "!"
        val began = System.nanoTime()
        val totals = FindInFiles(tree, FileMasks("*.txt !\\bad")).run("/", SearchQuery("(a|aa)+\\1b", SearchMode.REGEX), cancel = { System.nanoTime() - began > 150_000_000L })
        assertEquals(Totals(1, 0, 0, 0, true), totals)
        assertTrue("${(System.nanoTime() - began) / 1_000_000} ms", System.nanoTime() - began < 900_000_000L)
    }
    @Test fun invalidRegex() {
        assertEquals(Totals(0,0,0,1,true),files().run("/", SearchQuery("(",SearchMode.REGEX),"x"))
    }
    @Test fun zeroWidthEmpty() {
        files().run("/",SearchQuery("\\A\\z",SearchMode.REGEX),"č😀")
        assertEquals("č😀",docs["c"])
    }
    @Test fun largeCaptures() {
        docs["A.TXT"] = "ř😀\r\n".repeat(89999)+"ř😀"
        val events = mutableListOf<FileEvent>()
        val r = files().run("/",SearchQuery("(ř)😀",SearchMode.REGEX),"$1!",progress=events::add)
        assertEquals(90000L,r.matches)
        assertEquals(50,events.first().sample.size)
        assertEquals("ř!\r\n".repeat(89999)+"ř!",docs["A.TXT"])
    }
    @Test fun boundedOutputAndEntries() {
        val original = docs.toMap()
        assertTrue(FindInFiles(tree,limits=SearchLimits(maxChars=25),maxEntries=3)
            .run("/",query,"x".repeat(21)).stopped)
        assertEquals(original,docs)
    }

    @Test fun noExtension() {
        for (spec in listOf("", "   ", "*.*", "*")) {
            assertTrue(FileMasks(spec).accepts(Entry("R","README")))
            assertTrue(FileMasks(spec).accepts(Entry("H",".hidden")))
        }
    }
    @Test fun onlySpacesSeparate() {
        assertFalse(FileMasks("*.txt;*.log").accepts(Entry("a","a.txt")))
        assertFalse(FileMasks("*.txt\t*.log").accepts(Entry("a","a.log")))
        assertTrue(FileMasks("a;b").accepts(Entry("a","a;b")))
        assertTrue(FileMasks("  *.txt   *.log").accepts(Entry("a","a.log")))
    }
    @Test fun exclusionsOnly() {
        val masks = FileMasks("!*.log !+\\temp*")
        assertTrue(masks.accepts(Entry("a","README")))
        assertTrue(masks.accepts(Entry("a","x.txt")))
        assertFalse(masks.accepts(Entry("a","x.log")))
        assertFalse(masks.accepts(Entry("a","temp42",true),false))
    }
    @Test fun rootOrRecursive() {
        val t = object : FileTree by tree {
            override fun children(folder: String) = when (folder) {
                "/" -> sequenceOf(Entry("first","folder",true),Entry("second","other",true))
                "first" -> sequenceOf(Entry("b.log","root.txt"))
                "second" -> sequenceOf(Entry("inner","folder",true))
                else -> sequenceOf(Entry("A.TXT","inner.txt"))
            }
        }
        for (mask in listOf("folder","fol*","*der")) {
            assertEquals(2L,FindInFiles(t,FileMasks("*.txt !\\$mask")).run("/",query).matches)
            assertEquals(0L,FindInFiles(t,FileMasks("*.txt !+\\$mask")).run("/",query).matches)
        }
    }
}
