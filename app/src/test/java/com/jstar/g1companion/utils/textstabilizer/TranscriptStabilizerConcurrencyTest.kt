package com.jstar.g1companion.utils.textstabilizer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Round 2 / R2.12: the stabilizer's debounce coroutine runs on a background dispatcher while
 * `processTranscript` is called from the recogniser callback, so all mutable state is one monitor and
 * `onCommit` fires outside it.
 */
class TranscriptStabilizerConcurrencyTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `a complete sentence commits immediately and outside the lock`() {
        val commits = Collections.synchronizedList(mutableListOf<String>())
        var reentered = false
        val stabilizer = TranscriptStabilizer(debounceDelayMs = 50L) { chunk, _ ->
            commits.add(chunk)
            if (!reentered) {
                reentered = true
                // Re-entering from the callback must not deadlock: the commit runs outside the
                // monitor now, so another processTranscript() call is safe here.
                stabilizerHolder.processTranscript("", "en", scope)
            }
        }
        stabilizerHolder = stabilizer

        stabilizer.processTranscript("Hello there. ", "en", scope)

        assertEquals(listOf("Hello there."), commits.toList())
    }

    @Test
    fun `an emptied transcript cancels a pending debounce commit`() = runBlocking {
        val commits = Collections.synchronizedList(mutableListOf<String>())
        val stabilizer = TranscriptStabilizer(debounceDelayMs = 60L) { chunk, _ -> commits.add(chunk) }

        // No terminator, so this schedules the debounce instead of committing.
        stabilizer.processTranscript("unfinished thought", "en", scope)
        stabilizer.processTranscript("", "en", scope)

        withTimeout(3_000) {
            // Give the (cancelled) debounce more than its delay to fire if it were still alive.
            kotlinx.coroutines.delay(400)
        }
        assertTrue("cancelled debounce must not commit: $commits", commits.isEmpty())
    }

    @Test
    fun `the debounce eventually flushes the tail`() = runBlocking {
        val commits = Collections.synchronizedList(mutableListOf<String>())
        val stabilizer = TranscriptStabilizer(debounceDelayMs = 60L) { chunk, _ -> commits.add(chunk) }

        stabilizer.processTranscript("no terminator here", "en", scope)

        withTimeout(5_000) {
            while (commits.isEmpty()) kotlinx.coroutines.delay(25)
        }
        assertEquals(listOf("no terminator here"), commits.toList())
    }

    @Test
    fun `concurrent processing and clearing never throws`() {
        val commits = AtomicInteger(0)
        val stabilizer = TranscriptStabilizer(debounceDelayMs = 30L) { _, _ -> commits.incrementAndGet() }
        val sharedScope = scope
        val threads = 4
        val iterations = 200
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val failures = AtomicInteger(0)

        repeat(threads) { t ->
            pool.execute {
                try {
                    start.await()
                    for (i in 0 until iterations) {
                        if (i % 5 == 0) {
                            stabilizer.clear()
                        } else {
                            stabilizer.processTranscript("sentence $t-$i. ", "en", sharedScope)
                        }
                    }
                } catch (e: Throwable) {
                    failures.incrementAndGet()
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue("workers did not finish", done.await(30, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals("concurrent access threw", 0, failures.get())
        assertTrue("at least one commit should have happened", commits.get() > 0)
    }

    companion object {
        /** Set by the first test so its callback can re-enter the same instance. */
        @Volatile
        private var stabilizerHolder: TranscriptStabilizer = TranscriptStabilizer { _, _ -> }
    }
}
