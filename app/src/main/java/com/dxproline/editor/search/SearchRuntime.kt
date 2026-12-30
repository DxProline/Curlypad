package com.dxproline.editor.search

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.regex.PatternSyntaxException

/** One deadline for compiling, matching, replacing and visiting all tabs together. */
internal class SearchGuard(private val timeoutMs: Long?) {
    private val began = System.nanoTime()
    private var reads = 0

    fun check() {
        if (Thread.currentThread().isInterrupted) fail(SearchProblem.CANCELLED, "Search interrupted")
        if (timeoutMs != null && System.nanoTime() - began >= timeoutMs * 1_000_000L)
            fail(SearchProblem.TIMEOUT, "Regular expression exceeded its time limit")
    }

    /** Half of the time is gone, so work that only improves a result should end. */
    val isLate get() = timeoutMs != null && System.nanoTime() - began >= timeoutMs * 500_000L

    fun tick() {
        if (++reads and 1023 == 0) check()
    }

    // On the JVM a backtracking matcher reads via charAt. Some Android implementations
    // copy to a native string instead, hence the separate timed worker below.
    fun input(text: String): CharSequence = object : CharSequence {
        override val length get() = text.length
        override fun get(index: Int): Char {
            tick()
            return text[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int) = text.subSequence(startIndex, endIndex)
        override fun toString() = text
    }
}

internal object SearchRuntime {
    /** One thread and at most one task that waits for it. */
    private class Worker {
        @Volatile var thread: Thread? = null
        val pool = ThreadPoolExecutor(
            0, 1, 15, TimeUnit.SECONDS, ArrayBlockingQueue(1),
        ) { task -> Thread(task, "regex").apply { isDaemon = true; thread = this } }
    }

    private var worker = Worker()
    private val stuck = ArrayList<Thread>()

    /** The worker for the next task. Null when too many old ones still count, each of them takes a whole core. */
    @Synchronized private fun worker(): Worker? {
        stuck.removeAll { !it.isAlive }
        return worker.takeIf { stuck.size < MOST_STUCK }
    }

    /** Android reads the text natively and does not stop when it is asked to. Others then need another thread. */
    @Synchronized private fun leave(old: Worker) {
        old.pool.purge()
        val thread = old.thread
        if (old !== worker || thread == null) return
        thread.join(50)
        if (!thread.isAlive || old.pool.activeCount == 0) return
        thread.priority = Thread.MIN_PRIORITY
        stuck += thread
        old.pool.shutdown()
        worker = Worker()
    }

    private const val MOST_STUCK = 3
    /** How often Stop is looked at, in milliseconds. */
    private const val STEP = 50L

    private fun <T> safely(block: () -> T): SearchResult<T> = try {
        SearchResult.Ok(block())
    } catch (e: SearchFailure) {
        SearchResult.Error(e.problem, e.message.orEmpty())
    } catch (e: PatternSyntaxException) {
        SearchResult.Error(SearchProblem.INVALID_EXPRESSION, e.description + " (" + e.index + ")")
    } catch (_: StackOverflowError) {
        SearchResult.Error(SearchProblem.TOO_COMPLEX, "Expression is too deeply nested")
    } catch (_: IllegalArgumentException) {
        SearchResult.Error(SearchProblem.INVALID_EXPRESSION, "Unsupported expression")
    }

    /** [cancel] is asked while the expression runs, so Stop does not wait for the time limit. */
    fun <T> run(timeoutMs: Long?, cancel: () -> Boolean = { false }, block: (SearchGuard) -> T): SearchResult<T> {
        val guard = SearchGuard(timeoutMs)
        if (timeoutMs == null) return safely { guard.check(); block(guard) }
        val worker = worker() ?: return SearchResult.Error(SearchProblem.BUSY, "Earlier regular expressions are still running")
        val future = try {
            worker.pool.submit(Callable {
                safely {
                    guard.check()
                    block(guard).also { guard.check() }
                }
            })
        } catch (_: RejectedExecutionException) {
            return SearchResult.Error(SearchProblem.BUSY, "Another regex is still running")
        }
        val end = System.nanoTime() + timeoutMs * 1_000_000L
        return try {
            var result: SearchResult<T>? = null
            while (result == null) {
                val left = (end - System.nanoTime()) / 1_000_000L
                result = try {
                    future.get(left.coerceIn(0, STEP), TimeUnit.MILLISECONDS)
                } catch (_: TimeoutException) {
                    val stopped = cancel()
                    if (!stopped && left > STEP) null else {
                        future.cancel(true)
                        leave(worker)
                        if (stopped) SearchResult.Error(SearchProblem.CANCELLED, "Search stopped")
                        else SearchResult.Error(SearchProblem.TIMEOUT, "Regular expression exceeded its time limit")
                    }
                }
            }
            result
        } catch (_: InterruptedException) {
            future.cancel(true)
            leave(worker)
            Thread.currentThread().interrupt()
            SearchResult.Error(SearchProblem.CANCELLED, "Search interrupted")
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is Error) throw cause
            SearchResult.Error(SearchProblem.INVALID_EXPRESSION, "Regex engine could not process this expression")
        }
    }
}
