package com.dxproline.editor.ui.editor

import com.dxproline.editor.styles.StyleRow
import com.dxproline.editor.styles.StyleTable
import com.dxproline.editor.udl.UserLanguage
import com.dxproline.editor.udl.UserLanguages
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class EditorImportsTest {
    private suspend fun EditorImports.finish() = withTimeout(5000) { while (processing) yield() }

    @Test fun resultReturnsToNewPickerOwnerAndNewDialogOnce() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val xml = UserLanguages.write(listOf(UserLanguage.empty("One"), UserLanguage.empty("Two"))).getOrThrow()
        val model = EditorImports(this, {
            entered.complete(Unit)
            resume.await()
            "mine.xml" to xml
        }, { _, _ -> error("wrong target") }, { error("wrong target") })
        assertTrue(model.begin(EditorImports.Kind.LANGUAGE))
        assertFalse(model.begin(EditorImports.Kind.THEME))
        // Recreated picker callback knows only the URI and the retained model.
        model.picked("local")
        withTimeout(5000) { entered.await() }
        assertTrue(model.processing)
        model.picked("duplicate")
        resume.complete(Unit)
        model.finish()
        val received = requireNotNull(model.result)
        val newDraft = mutableListOf("Existing")
        model.receive(received) { item -> newDraft.addAll(item.languages.map { it.name }) }
        model.receive(received) { fail("Applied twice") }
        assertEquals(listOf("Existing", "One", "Two"), newDraft)
        assertNull(model.result)
    }

    @Test fun themeCompletesWithoutObserverAndIsAcknowledgedOnce() = runBlocking {
        val dir = Files.createTempDirectory("imported").toFile()
        try {
            val store = StyleStore(dir)
            val xml = StyleTable(listOf(StyleRow(null, "Default Style", 0, foreground = 1))).write().getOrThrow()
            val caller = Thread.currentThread()
            val model = EditorImports(this, { "One.xml" to xml }, { name, text ->
                assertNotSame(caller, Thread.currentThread())
                store.importTheme(name, text)
            }, { false })
            assertTrue(model.begin(EditorImports.Kind.THEME))
            model.picked("local")
            model.finish()
            assertEquals(1, store.imported)
            assertEquals(1, store.table("One")!!.rows.single().foreground)
            val received = requireNotNull(model.result)
            model.receive(received) { assertTrue(it.message!!.contains("One")) }
            assertNull(model.result)
        } finally {
            dir.deleteRecursively()
        }
        Unit
    }

    @Test fun pictureProcessingSurvivesReattachmentAndCancellation() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var applied = 0
        val model = EditorImports(this, { null }, { _, _ -> "" }, {
            gate.await()
            applied++
            true
        })
        assertTrue(model.begin(EditorImports.Kind.PICTURE))
        model.picked(null)
        assertEquals(0, applied)
        assertTrue(model.begin(EditorImports.Kind.PICTURE))
        model.picked("local")
        yield()
        assertTrue(model.processing)
        assertFalse(model.begin(EditorImports.Kind.PICTURE))
        gate.complete(Unit)
        model.finish()
        assertEquals(1, applied)
        assertNull(model.result)
    }

    @Test fun failuresCanBeReadAfterRecreationAndRetried() = runBlocking {
        val model = EditorImports(this, { if (it == "bad") "bad" to "<bad" else throw SecurityException() },
            { _, _ -> error("unexpected") }, { false })
        for (kind in EditorImports.Kind.entries) {
            assertTrue(model.begin(kind))
            model.picked(if (kind == EditorImports.Kind.LANGUAGE) "bad" else "unavailable")
            model.finish()
            model.receive(requireNotNull(model.result)) { assertFalse(it.message.isNullOrBlank()) }
        }
    }
}
