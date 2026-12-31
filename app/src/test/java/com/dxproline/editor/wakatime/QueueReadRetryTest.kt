package com.dxproline.editor.wakatime

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class QueueReadRetryTest {
    @Test fun temporaryReadErrorKeepsPending() {
        val dir = Files.createTempDirectory("read").toFile()
        val obstacle = dir.resolve("wakatime.queue.new")
        fun waitFor(ok: () -> Boolean) {
            repeat(400) { if (ok()) return; Thread.sleep(10) }
            fail("worker timeout")
        }
        try {
            obstacle.mkdir()
            obstacle.resolve("busy").writeText("x")
            WakaTime(dir,"https://offline.invalid",HeartbeatHttp { _,_,_,_ -> error("No key") },100).use { w ->
                synchronized(w) {
                    w.enable("")
                    w.activity(Activity(1,"a","p","Text",1,1,1),1000,true)
                }
                waitFor { w.state == WakaTime.State.STORAGE_ERROR }
                obstacle.deleteRecursively()
                waitFor { w.state == WakaTime.State.NEED_KEY }
                assertEquals(1,HeartbeatQueue(dir).load().size)
            }
        } finally { dir.deleteRecursively() }
    }
}
