package com.dxproline.editor.wakatime

import android.content.SharedPreferences
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.storage.Secret
import com.dxproline.editor.data.storage.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CodingTest {
    @Test fun turningOffWinsOverAKeyThatIsStillBeingSaved() = runBlocking {
        val dir = Files.createTempDirectory("coding").toFile()
        val reading = CountDownLatch(1)
        val go = CountDownLatch(1)
        val type = SharedPreferences::class.java
        // A slow storage: the first question for the key waits until it is let go.
        val stored = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            if (method.name == "getString") { reading.countDown(); go.await(5, TimeUnit.SECONDS); null }
            else Proxy.newProxyInstance(type.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { editor, call, _ -> if (call.returnType == SharedPreferences.Editor::class.java) editor else null }
        } as SharedPreferences
        val settings = Settings()
        val scope = CoroutineScope(Dispatchers.Default)
        val document = Document("a.txt", "normal")
        val coding = Coding(dir, settings, Secret(stored, "key"), scope, { document }, { emptyList() }, { WakaTime(it, "https://127.0.0.1:9") })
        try {
            val on = async(Dispatchers.Default) { coding.enable("", false) }
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            coding.disable()
            go.countDown()
            assertTrue(on.await())
            assertFalse(coding.on)
            assertEquals(WakaTime.State.OFF, coding.state)
        } finally {
            coding.close()
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test fun turningOffWinsOverEveryKeyThatStillWaits() = runBlocking {
        val dir = Files.createTempDirectory("coding").toFile()
        val reading = CountDownLatch(1)
        val go = CountDownLatch(1)
        val type = SharedPreferences::class.java
        val stored = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            if (method.name == "getString") { reading.countDown(); go.await(5, TimeUnit.SECONDS); null }
            else Proxy.newProxyInstance(type.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { editor, call, _ -> if (call.returnType == SharedPreferences.Editor::class.java) editor else null }
        } as SharedPreferences
        val scope = CoroutineScope(Dispatchers.Default)
        val document = Document("a.txt", "normal")
        val coding = Coding(dir, Settings().apply { wakaTime = true }, Secret(stored, "key"), scope, { document }, { emptyList() }, { WakaTime(it, "https://127.0.0.1:9") })
        try {
            val first = async(Dispatchers.Default) { coding.enable("", false) }
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            // Runs until it waits for the first one.
            val second = async(start = CoroutineStart.UNDISPATCHED) { coding.enable("", true) }
            coding.disable()
            go.countDown()
            assertTrue(first.await() && second.await())
            assertFalse(coding.on)
            assertTrue(coding.enable("", false))
            assertTrue(coding.on)
        } finally {
            coding.close()
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    private fun with(settings: Settings, document: Document, check: suspend (Coding, java.io.File) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("coding").toFile()
        val type = SharedPreferences::class.java
        val stored = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> if (method.name == "contains") false else null } as SharedPreferences
        val scope = CoroutineScope(Dispatchers.Default)
        val coding = Coding(dir, settings, Secret(stored, "key"), scope, { document }, { emptyList() }, { WakaTime(it, "https://127.0.0.1:9") })
        try { check(coding, dir) } finally { coding.close(); scope.cancel(); dir.deleteRecursively() }
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(5000) { while (!what()) delay(10) }

    @Test fun linesAreThoseOfTheEditorAndALongNameStaysWhole() {
        val text = "a\rb\rc"
        val document = Document("a".repeat(119) + "\uD83D\uDE00.py", "python", text)
        document.edit(TextFieldValue(text, TextRange(text.length)))
        with(Settings().apply { wakaTime = true }, document) { coding, dir ->
            coding.start()
            until { coding.state == WakaTime.State.NEED_KEY }
            coding.saved(document)
            until { dir.resolve("wakatime.queue").isFile }
            val beat = SmallJson.read(HeartbeatQueue(dir).load().single().json()) as Map<*, *>
            assertEquals(listOf<Any?>(3L, 3L, 2L), listOf(beat["lines"], beat["lineno"], beat["cursorpos"]))
            assertEquals("a".repeat(119), beat["entity"])
        }
    }

    @Test fun whatWasLeftAfterTurningOffIsDeletedAtTheStart() = with(Settings(), Document("a.txt", "normal")) { coding, dir ->
        val left = dir.resolve("wakatime.queue")
        left.writeText("{}")
        coding.start()
        until { !left.exists() }
        assertEquals(WakaTime.State.OFF, coding.state)
    }

    @Test fun onlyTheStorageOfThePhoneTellsTheFolder() {
        assertEquals("Work" to null, Coding.placeOf("content://com.android.externalstorage.documents/document/primary%3AWork%2Fa.py", emptyList()))
        assertEquals(null to null, Coding.placeOf("content://demo.provider/document/some-id%2Fa.py", emptyList()))
    }
}
