package com.dxproline.editor.wakatime

import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class WakaTimeTest {
    private val dir = Files.createTempDirectory("waka").toFile()
    private val disk = HeartbeatQueue(dir)
    private val file = dir.resolve("wakatime.queue")
    private val base = "https://offline.invalid/api/v1"
    private val meta = Activity(1, "ž😀.kt", "Example", "Kotlin", 9, 3, 5, "src/ž😀.kt")
    private fun beat(i: Int = 0) = Heartbeat.create(meta, i * 1000L, true, false)
    private fun reply(vararg status: Int) = Reply(202,
        status.joinToString(",", "{\"responses\":[", "]}") { "[{},$it]" })
    private fun await(condition: () -> Boolean) {
        repeat(500) {
            if (condition()) return
            Thread.sleep(10)
        }
        fail("Timeout")
    }

    @After fun clean() { dir.deleteRecursively() }

    @Test fun gateAndExactFields() {
        val gate = Gate()
        val first = gate.record(meta, 1234, false, false)!!
        assertEquals(mapOf("entity" to "src/ž😀.kt", "project" to "Example", "type" to "file", "language" to "Kotlin",
            "lines" to 9L, "lineno" to 3L, "cursorpos" to 5L, "time" to 1.234, "is_write" to false), SmallJson.read(first.json()))
        assertNull(gate.record(meta, 121233, false, false))
        assertNotNull(gate.record(meta, 121234, false, false))
        repeat(3) { assertTrue(gate.record(meta, 121235, true, false)!!.json().contains("\"is_write\":true")) }
        assertNotNull(gate.record(Activity(2, "ž😀.kt", "", "", 1, 1, 1), 121236, false, false))
        assertTrue(gate.record(meta, 121237, false, true)!!.json().contains("\"hidden.kt\""))
    }

    @Test fun noUriOrTraversalOnDisk() {
        for (bad in listOf("content://secret/name", "../name", "C:\\name", "/name", "dir/../name")) {
            val beat = Gate().record(Activity(1, "name", "", "", 1, 1, 1, bad), 0, true, false)!!
            assertEquals("name", (SmallJson.read(beat.json()) as Map<*, *>)["entity"])
            assertNull(Gate().record(Activity(1, bad, "", "", 1, 1, 1), 0, true, false))
        }
        assertNull("half of an emoji", Gate().record(Activity(1, "a\uD83D", "", "", 1, 1, 1), 0, true, false))
        val single = Activity(4, "README", "p", "Text", 1, 1, 1)
        assertTrue(Heartbeat.create(single, 0, false, false).json().contains("\"README\""))
        disk.save(listOf(beat().hidden()))
        assertFalse(file.readText().contains("ž"))
        assertTrue(disk.load().single().json().contains("hidden.kt"))
    }

    @Test fun tailAndInterruptedReplacement() {
        disk.save((0..1002).map(::beat))
        val stale = dir.resolve("wakatime.queue.new")
        stale.writeText("{")
        val kept = disk.load()
        assertEquals(1000, kept.size)
        assertEquals(beat(3).json(), kept.first().json())
        assertFalse(stale.exists())
        assertTrue(stale.mkdir())
        assertThrows(IOException::class.java) { disk.save(listOf(beat())) }
        assertEquals(1000, disk.load().size)
        file.writeText("bad\n" + beat().json() + "\n" + beat().json().replace("src/", "content://") + "\n{")
        assertEquals(1, disk.load().size)
        file.writeText("[".repeat(50000))
        assertTrue(disk.load().isEmpty())
    }

    @Test fun boundedJson() {
        val sample = listOf(null, "Ž😀\u0000\n\"\\", false, 1.25, 4L)
        assertEquals(sample, SmallJson.read(SmallJson.write(sample)))
        for (s in listOf("[01]", "[1,]", "null false", "\"\\uD800\"", "{\"a\":1,\"a\":1}", "1e999",
            "[".repeat(18) + "]".repeat(18), " ".repeat(131073))) {
            assertTrue(runCatching { SmallJson.read(s) }.isFailure)
        }
    }

    @Test fun partialAndBadReplies() {
        var response = reply(202, 429, 201)
        val sender = Sender(base) { _, _, _, _ -> response }
        val group = List(3) { beat() }
        assertEquals(setOf(0, 2), sender.send(group, "fake") { true }.accepted)
        response = reply(401, 202, 500)
        val partial = sender.send(group, "fake") { true }
        assertEquals(setOf(1), partial.accepted)
        assertTrue(partial.needsKey)
        for (r in listOf(reply(202), Reply(202, "{"), Reply(302), Reply(429), Reply(503), Reply(401))) {
            response = r
            assertTrue(sender.send(group, "fake") { true }.accepted.isEmpty())
        }
        val bad = Sender(base) { _, key, _, _ -> throw IOException(key) }
        assertTrue(bad.send(group, "fake") { true }.accepted.isEmpty())
        for (uri in listOf("http://x", "https://user@x", "https://x?secret", "https://x#part")) {
            val error = assertThrows(IllegalArgumentException::class.java) { Sender(uri, UrlHeartbeatHttp()) }
            assertEquals("Invalid HTTPS endpoint", error.message)
        }
    }

    @Test fun localSocketCannotFollowRedirect() {
        val host = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 2, host).use { server ->
            server.soTimeout = 3000
            val port = server.localPort
            val headers = CopyOnWriteArrayList<String>()
            val responder = thread(isDaemon = true) {
                server.accept().use { socket ->
                    socket.soTimeout = 3000
                    val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val h = input.readLine() ?: break
                        if (h.isEmpty()) break
                        headers.add(h)
                    }
                    val n = headers.first { it.startsWith("Content-Length:", true) }.substringAfter(':').trim().toInt()
                    repeat(n) { input.read() }
                    socket.getOutputStream().write(("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port/leak\r\n" +
                        "Content-Length: 0\r\nConnection: close\r\n\r\n").toByteArray())
                }
            }
            // Only this test maps the validated HTTPS URL to an HTTP loopback socket.
            val sender = Sender(base, UrlHeartbeatHttp { URL("http://127.0.0.1:$port" + it.path).openConnection() as HttpURLConnection })
            assertTrue(sender.send(listOf(beat()), "12345") { true }.accepted.isEmpty())
            responder.join(4000)
            assertFalse(responder.isAlive)
            assertEquals("POST /api/v1/users/current/heartbeats.bulk HTTP/1.1", headers.first())
            assertTrue(headers.any { it.equals("Authorization: Basic MTIzNDU=", true) })
            assertTrue(headers.any { it.startsWith("User-Agent: wakatime/", true) && it.endsWith(" Curlypad/unknown curlypad-wakatime/1.0.0") })
            server.soTimeout = 150
            assertThrows(java.net.SocketTimeoutException::class.java) { server.accept().close() }
        }
    }

    @Test fun batchesPartialAckAndNewKey() {
        disk.save((0..26).map(::beat))
        val sizes = CopyOnWriteArrayList<Int>()
        val fake = HeartbeatHttp { _, _, bytes, _ ->
            val count = (SmallJson.read(bytes.decodeToString()) as List<*>).size
            sizes.add(count)
            if (sizes.size == 1) reply(*IntArray(count) { if (it == 2) 401 else 202 })
            else reply(*IntArray(count) { 202 })
        }
        WakaTime(dir, base, fake, 50).use { w ->
            w.enable("fake")
            await { w.state == WakaTime.State.NEED_KEY }
            assertEquals(listOf(2, 25, 26).map { beat(it).json() }, disk.load().map { it.json() })
            w.enable("replacement")
            await { !file.exists() }
            assertEquals(listOf(25, 3), sizes)
        }
    }

    @Test fun recordRefusedForGoodDoesNotBlockTheOthers() {
        disk.save((0..29).map(::beat))
        val sizes = CopyOnWriteArrayList<Int>()
        val fake = HeartbeatHttp { _, _, bytes, _ ->
            val count = (SmallJson.read(bytes.decodeToString()) as List<*>).size
            sizes.add(count)
            reply(*IntArray(count) { if (sizes.size == 1 && it < 2) 400 else if (sizes.size == 1 && it == 2) 429 else 201 })
        }
        WakaTime(dir, base, fake, 20).use { w ->
            w.enable("fake")
            await { !file.exists() }
            assertEquals(listOf(25, 6), sizes)
            await { w.state == WakaTime.State.READY }
        }
    }

    @Test fun answer201IsTakenToo() {
        val sender = Sender(base) { _, _, _, _ -> Reply(201, "{\"responses\":[[{},201],[{},201]]}") }
        assertEquals(setOf(0, 1), sender.send(List(2) { beat() }, "fake") { true }.accepted)
    }

    @Test fun oneBadRecordDoesNotHoldTheWholeRequest() {
        disk.save((0..29).map(::beat))
        val sizes = CopyOnWriteArrayList<Int>()
        val taken = CopyOnWriteArrayList<Any?>()
        val fake = HeartbeatHttp { _, _, bytes, _ ->
            val times = (SmallJson.read(bytes.decodeToString()) as List<*>).map { (it as Map<*, *>)["time"] }
            sizes.add(times.size)
            if (7.0 in times) Reply(400, "{\"error\":\"bad\"}") else reply(*IntArray(times.size) { 201 }).also { taken.addAll(times) }
        }
        WakaTime(dir, base, fake, 20).use { w ->
            w.enable("fake")
            assertEquals(WakaTime.State.UNCHECKED, w.state)
            await { !file.exists() }
            assertEquals(listOf(25) + List(25) { 1 } + 5, sizes)
            assertEquals((0..29).filter { it != 7 }.map { it.toDouble() }, taken)
            await { w.state == WakaTime.State.READY }
        }
    }

    @Test fun formOfTheKey() {
        val made = java.util.UUID.nameUUIDFromBytes(ByteArray(1)).toString()
        for (good in listOf("waka_$made", " $made\n")) assertTrue(Coding.looksLikeKey(good))
        for (bad in listOf("", "waka_", "waka_${made.dropLast(1)}", "api_key = waka_$made", "waka_tok_01234567")) assertFalse(bad, Coding.looksLikeKey(bad))
    }

    @Test fun retryAndDisable() {
        val caller = Thread.currentThread()
        val times = CopyOnWriteArrayList<Long>()
        val fake = HeartbeatHttp { _, _, _, _ ->
            assertNotSame(caller, Thread.currentThread())
            times.add(System.nanoTime())
            when (times.size) {
                1 -> throw IOException("offline")
                2 -> Reply(302)
                3 -> Reply(429)
                4 -> Reply(503)
                else -> Reply(401)
            }
        }
        WakaTime(dir, base, fake, 35).use { w ->
            w.activity(meta, 0)
            assertFalse(file.exists())
            w.enable("test", true)
            w.activity(meta, 10)
            await { w.state == WakaTime.State.NEED_KEY }
            assertEquals(5, times.size)
            for (i in 0..3) assertTrue(times[i + 1] - times[i] >= (30_000_000L shl i))
            assertTrue(file.readText().contains("hidden.kt"))
            w.disable()
            w.activity(meta, 123456, true)
            await { !file.exists() }
            assertEquals(5, times.size)
            assertEquals(WakaTime.State.OFF, w.state)
        }
    }

    @Test fun disableWhileSendingDropsQueuedWork() {
        val gate = CountDownLatch(1)
        val calls = AtomicInteger()
        val fake = HeartbeatHttp { _, _, _, active ->
            calls.incrementAndGet()
            gate.await(3, TimeUnit.SECONDS)
            assertFalse(active())
            Reply(503)
        }
        WakaTime(dir, base, fake, 20).use { w ->
            w.enable("fake")
            w.activity(meta, 1)
            await { calls.get() == 1 }
            repeat(2000) { w.activity(meta, 2, true) }
            w.disable()
            gate.countDown()
            await { !file.exists() }
            assertEquals(1, calls.get())
        }
    }
}
