package com.jstar.g1companion.transcribe

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The segment acceptance rule used to be `rms < 0.004f -> drop`, an absolute -48 dBFS floor applied
 * before decoding. Quiet speech below it was discarded silently and surfaced as deletions. The rule
 * is now a soft floor: a quiet segment still decodes when Silero saw real speech activity in it.
 */
class SherpaSegmentGateTest {

    @Test
    fun `quiet speech with real Silero activity still decodes`() {
        assertTrue(
            "A -54 dBFS segment with 300 ms of speech must reach the decoder",
            SherpaZipformerThaiTranscriber.shouldDecodeSegment(rms = 0.002f, activeSpeechSamples = 4_800)
        )
    }

    @Test
    fun `loud segment always decodes regardless of activity`() {
        assertTrue(
            SherpaZipformerThaiTranscriber.shouldDecodeSegment(rms = 0.05f, activeSpeechSamples = 0)
        )
    }

    @Test
    fun `digital silence without speech evidence is dropped`() {
        assertFalse(
            SherpaZipformerThaiTranscriber.shouldDecodeSegment(rms = 0.0002f, activeSpeechSamples = 0)
        )
    }

    @Test
    fun `quiet hiss with only a blip of speech is dropped`() {
        assertFalse(
            "62 ms of activity is not enough evidence to decode -52 dBFS hiss",
            SherpaZipformerThaiTranscriber.shouldDecodeSegment(rms = 0.001f, activeSpeechSamples = 1_000)
        )
    }

    @Test
    fun `thresholds are honoured exactly at the boundary`() {
        assertTrue(SherpaZipformerThaiTranscriber.shouldDecodeSegment(rms = 0.0015f, activeSpeechSamples = 0))
        assertFalse(SherpaZipformerThaiTranscriber.shouldDecodeSegment(rms = 0.0014f, activeSpeechSamples = 2_879))
        assertTrue(SherpaZipformerThaiTranscriber.shouldDecodeSegment(rms = 0.0014f, activeSpeechSamples = 2_880))
    }
}
