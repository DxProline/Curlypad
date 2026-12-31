package com.dxproline.editor.wakatime

import android.content.SharedPreferences
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.FileMetadata
import com.dxproline.editor.data.storage.Secret
import com.dxproline.editor.data.storage.Settings
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SavedSnapshotTest {
    private suspend fun waitFor(predicate: () -> Boolean) = withTimeout(6000) { while (!predicate()) delay(10) }
    private fun secret(): Secret {
        val type = SharedPreferences::class.java
        val prefs = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _,method,_ ->
            if (method.name == "edit") Proxy.newProxyInstance(type.classLoader,arrayOf(SharedPreferences.Editor::class.java)) { editor, call, _ ->
                if (call.name == "remove") editor else null
            } else null
        }
        return Secret(prefs as SharedPreferences,"dummy")
    }

    @Test fun countsUseCompletedSave() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val dir = Files.createTempDirectory("counts").toFile()
        val file = dir.resolve("wakatime.queue")
        val doc = Document("old.py","python")
        val coding = Coding(dir,Settings().apply { wakaTime = true },secret(),scope,{ doc },{ emptyList() }) {
            WakaTime(it,"https://offline.invalid", HeartbeatHttp { _,_,_,_ -> error("No key") },100)
        }
        try {
            coding.start()
            waitFor { coding.state == WakaTime.State.NEED_KEY }
            val snap = doc.snapshot()
            doc.edit(TextFieldValue("\n",TextRange(1)))
            doc.markSaved(snap,FileMetadata("content://p/document/old.py","old.py"))
            coding.saved(doc)
            waitFor { file.isFile && file.readText().contains("\"is_write\":true") }
            val row = file.readLines().map { SmallJson.read(it) as Map<*,*> }.first { it["is_write"] == true }
            assertEquals(listOf(1L,1L,1L),listOf(row["lines"],row["lineno"],row["cursorpos"]))
        } finally { scope.cancel(); coding.close(); dir.deleteRecursively() }
    }
}
