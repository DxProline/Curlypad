package com.dxproline.editor.plugins

import org.junit.Assert.assertEquals
import org.junit.Test

class RunnerJobTest {
    @Test fun aProgramAndItsInputGetLineFeedsOnly() {
        for (text in listOf("a\r\nb\r\n\r\nc", "a\rb\r\rc", "a\nb\n\nc", "a\r\nb\n\rc")) assertEquals("a\nb\n\nc", Runner.Job("shell", null, "new 1", text, "bash").code)
        val job = Runner.Job("shell", null, "new 1", "a\r\nb\rc\n\r\n", "bash", "1\r\n2")
        assertEquals("a\nb\nc\n\n", job.code)
        assertEquals("1\n2", job.input)
    }
}
