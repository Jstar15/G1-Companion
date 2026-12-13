package com.jstar.g1companion.translator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Round 2 / R2.8: the local-translation cache must be bounded and safe to touch from several threads.
 * `LinkedHashMap(accessOrder = true)` mutates itself on every `get`, so the unsynchronized version
 * could throw `ConcurrentModificationException` while an IO thread wrote and the UI thread read.
 */
class BoundedLruCacheTest {

    @Test
    fun `stores and returns values`() {
        val cache = BoundedLruCache<String, String>(maxEntries = 4)
        cache["a"] = "1"
        assertEquals("1", cache["a"])
        assertNull(cache["missing"])
        assertEquals(1, cache.size())
        assertTrue(cache.containsKey("a"))
        assertFalse(cache.containsKey("missing"))
    }

    @Test
    fun `evicts the least recently used entry beyond the bound`() {
        val cache = BoundedLruCache<String, String>(maxEntries = 2)
        cache["a"] = "1"
        cache["b"] = "2"
        cache["c"] = "3"
        assertEquals("the oldest key must be evicted", 2, cache.size())
        assertFalse(cache.containsKey("a"))
        assertTrue(cache.containsKey("b"))
        assertTrue(cache.containsKey("c"))
    }

    @Test
    fun `a read refreshes recency`() {
        val cache = BoundedLruCache<String, String>(maxEntries = 2)
        cache["a"] = "1"
        cache["b"] = "2"
        // Touch "a" so "b" becomes the least recently used entry.
        assertEquals("1", cache["a"])
        cache["c"] = "3"
        assertTrue("touched key must survive", cache.containsKey("a"))
        assertFalse("untouched key must be evicted", cache.containsKey("b"))
    }

    @Test
    fun `overwriting an existing key does not grow the cache`() {
        val cache = BoundedLruCache<String, String>(maxEntries = 2)
        cache["a"] = "1"
        cache["a"] = "2"
        assertEquals(1, cache.size())
        assertEquals("2", cache["a"])
    }

    @Test
    fun `clear empties the cache`() {
        val cache = BoundedLruCache<String, String>(maxEntries = 4)
        cache["a"] = "1"
        cache["b"] = "2"
        cache.clear()
        assertEquals(0, cache.size())
        assertNull(cache["a"])
    }

    @Test
    fun `concurrent reads and writes never throw`() {
        // The regression was a ConcurrentModificationException from the shared accessOrder list.
        val cache = BoundedLruCache<Int, String>(maxEntries = 8)
        val threads = 6
        val iterations = 500
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val failures = AtomicInteger(0)
        val done = CountDownLatch(threads)
        repeat(threads) { t ->
            pool.execute {
                try {
                    start.await()
                    for (i in 0 until iterations) {
                        val key = (i * 31 + t) % 16
                        if (i % 3 == 0) cache[key] = "v$t-$i" else cache[key]
                        if (i % 97 == 0) cache.size()
                    }
                } catch (e: Throwable) {
                    failures.incrementAndGet()
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue("workers did not finish", done.await(20, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals("concurrent access threw: see stderr", 0, failures.get())
        assertTrue("the cache must stay bounded", cache.size() <= 8)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects a non-positive bound`() {
        BoundedLruCache<String, String>(maxEntries = 0)
    }
}
