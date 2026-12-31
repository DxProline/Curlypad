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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ConsentBoundaryTest {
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

    @Test fun delayedSaveDoesNotSurviveOffAndOn() = runBlocking {
        val entered = CountDownLatch(1)
        val go = CountDownLatch(1)
        val armed = AtomicBoolean()
        val owner = Thread.currentThread()
        val barrier = object : ThreadLocal<Boolean>() {
            override fun set(value: Boolean?) {
                super.set(value)
                if (value == true && Thread.currentThread() !== owner && armed.compareAndSet(true,false)) {
                    entered.countDown()
                    go.await(10,TimeUnit.SECONDS)
                }
            }
        }
        val parent = SupervisorJob()
        val scope = CoroutineScope(coroutineContext + parent + barrier.asContextElement(true))
        val dir = Files.createTempDirectory("counts").toFile()
        val file = dir.resolve("wakatime.queue")
        val doc = Document("old.py","python")
        val coding = Coding(dir,Settings().apply { wakaTime = true },secret(),scope,{ doc },{ emptyList() }) {
            WakaTime(it,"https://offline.invalid", HeartbeatHttp { _,_,_,_ -> error("No key") },100)
        }
        try {
            coding.start()
            waitFor { coding.state == WakaTime.State.NEED_KEY }
            armed.set(true)
            coding.saved(doc)
            waitFor { entered.count == 0L }
            val blocked = parent.children.toList()
            coding.disable()
            assertTrue(coding.enable("",false))
            waitFor { coding.state == WakaTime.State.NEED_KEY }
            go.countDown()
            waitFor { blocked.count { it.isActive } <= 1 }
            coding.saved(Document("new.py","python"))
            waitFor { file.isFile && "new.py" in file.readText() }
            assertFalse("pre-disable activity returned", "old.py" in file.readText())
        } finally { go.countDown(); scope.cancel(); coding.close(); dir.deleteRecursively() }
    }
}
