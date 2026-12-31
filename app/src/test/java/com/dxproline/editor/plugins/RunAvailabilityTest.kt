package com.dxproline.editor.plugins

import android.content.ContextWrapper
import java.nio.file.Files
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RunAvailabilityTest {
    @Test fun noRunUntilChoicesAreReady() = runBlocking {
        val dir = Files.createTempDirectory("choices").toFile()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val p = Plugins(scope,Runner(ContextWrapper(null))) { PluginStore(dir,"2.1.1",emptyList()) }
            assertNull(p.installed)
            assertFalse(p.runs("python"))
            withTimeout(5000) { while (p.installed == null) delay(5) }
            assertTrue(p.runs("python"))
            assertNull(p.installedFor("python"))
            assertFalse(p.runs("normal"))
            assertFalse(p.runs("php"))
        } finally { scope.cancel();dir.deleteRecursively() }
    }
}
