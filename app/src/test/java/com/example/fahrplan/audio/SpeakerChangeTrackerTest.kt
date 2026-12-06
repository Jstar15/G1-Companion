package com.example.fahrplan.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpeakerChangeTrackerTest {

    @Test
    fun `LogMelFbankExtractor produces finite 80-bin CMVN features for 16kHz audio`() {
        val pcm = FloatArray(19_200) { i ->
            (0.25 * sin(2.0 * PI * 220.0 * i / 16_000.0) + 0.15 * sin(2.0 * PI * 880.0 * i / 16_000.0)).toFloat()
        }
        val result = LogMelFbankExtractor.extract(pcm)
        assertNotNull(result)
        val (numFrames, feats) = result!!
        assertEquals(118, numFrames)
        assertEquals(numFrames * LogMelFbankExtractor.NUM_MELS, feats.size)
        assertTrue(feats.all { it.isFinite() })
    }

    @Test
    fun `SpeakerChangeTracker detects strong switch, returning speaker, and stays stable on same speaker`() {
        val tracker = SpeakerChangeTracker(maxSpeakers = 4)
        val voiceA = FloatArray(64) { if (it < 32) 1f else 0f }
        val voiceB = FloatArray(64) { if (it >= 32) 1f else 0f }

        // First voiced frame initializes Speaker 1 (no change)
        val d1 = tracker.evaluate(voiceA, nowMs = 1_000L)
        assertFalse(d1.speakerChanged)
        assertEquals(1, d1.activeSpeakerSlot)

        // Same speaker stays stable
        val d2 = tracker.evaluate(voiceA, nowMs = 2_000L)
        assertFalse(d2.speakerChanged)
        assertEquals(1, d2.activeSpeakerSlot)

        // Orthogonal Speaker B triggers immediate speaker change
        val d3 = tracker.evaluate(voiceB, nowMs = 3_000L)
        assertTrue(d3.speakerChanged)
        assertEquals(2, d3.activeSpeakerSlot)

        // Returning Speaker A after cooldown matches slot 1 and triggers speaker change
        val d4 = tracker.evaluate(voiceA, nowMs = 6_000L)
        assertTrue(d4.speakerChanged)
        assertEquals(1, d4.activeSpeakerSlot)
    }

    @Test
    fun `SpeakerChangeTracker evicts oldest slot cleanly beyond maxSpeakers in long sessions`() {
        val tracker = SpeakerChangeTracker(maxSpeakers = 3)
        fun basis(group: Int) = FloatArray(64) { if (it / 16 == group) 1f else 0f }

        assertFalse(tracker.evaluate(basis(0), nowMs = 1_000L).speakerChanged)
        assertTrue(tracker.evaluate(basis(1), nowMs = 4_000L).speakerChanged)
        assertTrue(tracker.evaluate(basis(2), nowMs = 7_000L).speakerChanged)
        // 4th distinct speaker evicts oldest (speaker 0) without crashing
        val d4 = tracker.evaluate(basis(3), nowMs = 10_000L)
        assertTrue(d4.speakerChanged)
        assertEquals(4, d4.activeSpeakerSlot)
    }
}
