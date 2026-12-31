package com.dxproline.editor.plugins

import android.content.ContextWrapper
import java.nio.file.Files
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class StopBeforeLookupTest {
    @Test fun rapidStartsAndStopBeforeLookup() = runBlocking {
        val dir = Files.createTempDirectory("run").toFile()
        val r = Runner(ContextWrapper(null))
        val supervisor = SupervisorJob()
        val scope = CoroutineScope(coroutineContext + supervisor)
        try {
            val p = Plugins(scope,r) { PluginStore(dir,"2.1.1", emptyList()) }
            dir.resolve("plugin.json").writeText("""{"id":"local","name":"local","version":"1.0.0","minCurlypadVersion":"2.1.0","languages":["c"],"entry":"worker.js","license":"test","source":"https://offline.invalid"}""")
            val plugin = PluginInfo.read(dir)
            fun run(name: String) = p.run(plugin,name,"x","c","",0,name)
            suspend fun idle() = withTimeout(6000) { while (supervisor.children.any()) delay(5) }
            idle()
            run("a")
            run("b")
            val activeAtTap = r.active
            r.stop()
            idle()
            assertEquals(Runner.State.STOPPED,r.state)
            assertTrue(activeAtTap)
            assertEquals("b",r.job?.document)
            repeat(10) { run("tab$it") }
            idle()
            assertEquals("tab9",r.job?.document)
            assertEquals(Runner.State.FAILED,r.state)
            r.stop()
            assertEquals(Runner.State.FAILED,r.state)
        } finally { scope.cancel(); dir.deleteRecursively() }
    }
}
