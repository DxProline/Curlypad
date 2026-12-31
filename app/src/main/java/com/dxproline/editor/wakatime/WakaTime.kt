package com.dxproline.editor.wakatime

import java.io.File
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One instance per private filesDir. Only the worker touches storage and the network. */
class WakaTime internal constructor(
    filesDir: File, address: String, network: HeartbeatHttp, private val delayUnitMs: Long
) : AutoCloseable {
    constructor(filesDir: File, address: String = "https://api.wakatime.com/api/v1") :
        this(filesDir, address, UrlHeartbeatHttp(), 1000)

    /** [UNCHECKED] is on, but the service has not seen the key yet. */
    enum class State { OFF, UNCHECKED, READY, NEED_KEY, RETRY, STORAGE_ERROR }

    private val worker = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "Curlypad-heartbeats") }.apply {
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }
    private val disk = HeartbeatQueue(filesDir)
    private val sender = Sender(address, network)
    private var gate = Gate()
    private val pending = ArrayDeque<Heartbeat>()
    private var queued = false
    private var closed = false
    @Volatile private var generation = 0L
    @Volatile var state = State.OFF
        private set
    private var hide = false

    // Worker-owned fields.
    private var items: List<Heartbeat>? = null
    private var key = ""
    private var scheduled = false
    private var failures = 0
    /** So many records are sent one by one, because one of them was refused with all the others. */
    private var single = 0

    /** Also supplies a replacement key after NEED_KEY. The key is memory-only. */
    @Synchronized fun enable(apiKey: String, hideNames: Boolean = false) {
        if (closed) return
        val id = ++generation
        hide = hideNames
        state = State.UNCHECKED
        worker.execute {
            key = apiKey
            scheduled = false
            failures = 0
            single = 0
            items = null
            flush(id, hideNames)
        }
    }

    /** Called with Unix milliseconds for a switch, edit, or completed save. */
    @Synchronized fun activity(file: Activity, millis: Long, saved: Boolean = false) {
        if (closed || state == State.OFF) return
        val beat = gate.record(file, millis, saved, hide) ?: return
        if (pending.size == 1000) pending.removeFirst()
        pending.addLast(beat)
        if (!queued) {
            queued = true
            val id = generation
            val masked = hide
            worker.execute {
                synchronized(this) { queued = false }
                flush(id, masked)
            }
        }
    }

    private fun active(id: Long) = generation == id

    @Synchronized private fun publish(id: Long, value: State) {
        if (active(id)) state = value
    }

    private fun flush(id: Long, masked: Boolean) {
        if (!active(id)) return
        try {
            // A failed load must leave new events available for the retry.
            val previous = items ?: disk.load()
            val changed = synchronized(this) {
                if (!active(id)) return
                pending.toList().also { pending.clear() }
            }
            val first = items == null
            val all = (previous + changed).takeLast(1000)
            val snapshot = if (masked) all.map { it.hidden() } else all
            items = snapshot
            if (first || changed.isNotEmpty() || state == State.STORAGE_ERROR) {
                if (!active(id)) return
                disk.save(snapshot)
            }
            if (key.isBlank()) publish(id, State.NEED_KEY)
            else if (!scheduled && snapshot.isNotEmpty()) {
                scheduled = true
                worker.execute { deliver(id, masked) }
            }
        } catch (_: Exception) {
            retry(id, masked, State.STORAGE_ERROR)
        }
    }

    private fun deliver(id: Long, masked: Boolean) {
        if (!active(id)) return
        scheduled = false
        val batch = items.orEmpty()
        if (batch.isEmpty()) return
        val limit = if (single > 0) 1 else BATCH
        val result = sender.send(batch, key, limit) { active(id) }
        if (!active(id)) return
        if (result.divide) {
            single = minOf(BATCH, batch.size)
            flush(id, masked)
            return
        }
        if (result.needsKey) key = ""
        val done = result.accepted + result.refused
        if (done.isNotEmpty()) {
            if (single > 0) single--
            items = batch.filterIndexed { i, _ -> i !in done }
            try {
                disk.save(items.orEmpty())
            } catch (_: Exception) {
                retry(id, masked, State.STORAGE_ERROR)
                return
            }
        }
        when {
            result.needsKey -> publish(id, State.NEED_KEY)
            done.size < minOf(limit, batch.size) -> retry(id, masked, State.RETRY)
            else -> {
                failures = 0
                publish(id, State.READY)
                flush(id, masked)
            }
        }
    }

    private fun retry(id: Long, masked: Boolean, reason: State) {
        publish(id, reason)
        if (!active(id) || scheduled) return
        scheduled = true
        val delay = delayUnitMs * (1L shl failures)
        // At most about four minutes, so that records do not wait long after the internet is back.
        failures = minOf(failures + 1, 8)
        worker.schedule({
            if (active(id)) {
                scheduled = false
                flush(id, masked)
            }
        }, delay, TimeUnit.MILLISECONDS)
    }

    /** Suppresses pending requests immediately. Purge completes on the same writer. */
    @Synchronized fun disable() {
        if (closed) return
        val id = ++generation
        state = State.OFF
        pending.clear()
        gate = Gate()
        worker.execute {
            key = ""
            items = null
            try {
                disk.clear()
            } catch (_: Exception) {
                synchronized(this) { if (active(id)) purgeFailed = true }
            }
        }
    }

    @Volatile var purgeFailed = false
        private set

    /** Shut down a session without revoking consent or deleting unsent records. */
    @Synchronized override fun close() {
        if (closed) return
        closed = true
        worker.execute {
            key = ""
            generation++
            worker.shutdown()
        }
    }
}
