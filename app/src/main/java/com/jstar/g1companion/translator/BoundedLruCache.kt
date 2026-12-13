package com.jstar.g1companion.translator

/**
 * Thread-safe, size-bounded LRU cache.
 *
 * A plain `LinkedHashMap(accessOrder = true)` mutates its internal doubly-linked list on **every
 * `get`**, so an unsynchronized read on one thread racing a `put`/`clear` on another could throw
 * `ConcurrentModificationException` (or corrupt the list). All access goes through one monitor here,
 * which also makes the entry bound deterministic.
 *
 * Pure Kotlin so the behaviour is unit-testable on the JVM.
 */
internal class BoundedLruCache<K, V>(private val maxEntries: Int) {

    init {
        require(maxEntries > 0) { "maxEntries must be positive, was $maxEntries" }
    }

    private val map = object : LinkedHashMap<K, V>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
            size > maxEntries
    }

    private val lock = Any()

    operator fun get(key: K): V? = synchronized(lock) { map[key] }

    operator fun set(key: K, value: V) {
        synchronized(lock) { map[key] = value }
    }

    fun clear() {
        synchronized(lock) { map.clear() }
    }

    fun size(): Int = synchronized(lock) { map.size }

    fun containsKey(key: K): Boolean = synchronized(lock) { map.containsKey(key) }
}
