package com.jstar.g1companion.transcribe

import com.jstar.g1companion.utils.RealtimeTranscriptDeduper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round 2 / R2.1: the realtime API streams `.delta` events and then repeats the whole utterance in
 * `.completed`. Appending both doubled every phrase, so the completed text is only appended when no
 * delta was seen for that item.
 */
class RealtimeTranscriptDeduperTest {

    @Test
    fun `completed is not appended when deltas already streamed for the item`() {
        val deduper = RealtimeTranscriptDeduper()
        deduper.onDelta("item_1")
        assertFalse(
            "deltas already delivered the text, completed must not append it again",
            deduper.shouldAppendOnCompleted("item_1")
        )
    }

    @Test
    fun `completed is appended when the item never streamed a delta`() {
        val deduper = RealtimeTranscriptDeduper()
        assertTrue(deduper.shouldAppendOnCompleted("item_never_streamed"))
    }

    @Test
    fun `a completed event is deduplicated only once`() {
        val deduper = RealtimeTranscriptDeduper()
        deduper.onDelta("item_1")
        assertFalse(deduper.shouldAppendOnCompleted("item_1"))
        // The item is forgotten, so a duplicate completed event for the same id would be appended
        // (the API never re-sends, and dropping text would be worse than a rare duplicate).
        assertTrue(deduper.shouldAppendOnCompleted("item_1"))
    }

    @Test
    fun `items are tracked independently`() {
        val deduper = RealtimeTranscriptDeduper()
        deduper.onDelta("item_1")
        deduper.onDelta("item_2")
        assertFalse(deduper.shouldAppendOnCompleted("item_1"))
        assertFalse(deduper.shouldAppendOnCompleted("item_2"))
        assertTrue(deduper.shouldAppendOnCompleted("item_3"))
    }

    @Test
    fun `blank item ids never suppress text`() {
        val deduper = RealtimeTranscriptDeduper()
        deduper.onDelta("")
        assertTrue(
            "without an item_id the text cannot be deduplicated, so keep it",
            deduper.shouldAppendOnCompleted("")
        )
    }

    @Test
    fun `tracked items are bounded and evict the oldest`() {
        val deduper = RealtimeTranscriptDeduper(maxTrackedItems = 3)
        deduper.onDelta("a")
        deduper.onDelta("b")
        deduper.onDelta("c")
        deduper.onDelta("d")
        assertEquals("the set must not grow past the bound", 3, deduper.trackedCount())
        // "a" was evicted, so its completed event is appended rather than silently dropped.
        assertTrue(deduper.shouldAppendOnCompleted("a"))
        assertFalse(deduper.shouldAppendOnCompleted("d"))
    }

    @Test
    fun `clear forgets every tracked item`() {
        val deduper = RealtimeTranscriptDeduper()
        deduper.onDelta("item_1")
        deduper.clear()
        assertEquals(0, deduper.trackedCount())
        assertTrue(deduper.shouldAppendOnCompleted("item_1"))
    }
}
