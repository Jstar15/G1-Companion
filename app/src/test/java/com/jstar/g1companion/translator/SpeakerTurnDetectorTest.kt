package com.jstar.g1companion.translator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The offline engine cannot report a speaker change itself, so the local turn detector is what makes
 * the ">" marker and the "[new speaker]" prompt tag work with Local ONNX.
 */
class SpeakerTurnDetectorTest {

    private val detector = SpeakerTurnDetector()

    @Test
    fun `the first utterance is never a turn change`() {
        assertFalse(detector.isNewTurn(previousText = null, gapMs = 10_000))
        assertFalse(detector.isNewTurn(previousText = "   ", gapMs = 10_000))
        assertFalse(detector.isNewTurn(previousText = "", gapMs = 10_000))
    }

    @Test
    fun `a short gap is the same turn`() {
        assertFalse(detector.isNewTurn("How much is it", gapMs = 300))
        assertFalse(detector.isNewTurn("How much is it.", gapMs = 1_400))
    }

    @Test
    fun `a long silence is a turn change even mid-sentence`() {
        assertTrue(detector.isNewTurn("I was going to say", gapMs = 3_500))
        assertTrue(detector.isNewTurn("...", gapMs = 8_000))
    }

    @Test
    fun `a medium silence only counts when the previous sentence ended`() {
        assertTrue(detector.isNewTurn("Thank you very much.", gapMs = 1_500))
        assertTrue(detector.isNewTurn("Where is the station?", gapMs = 2_000))
        assertFalse(detector.isNewTurn("I want to go to the", gapMs = 2_000))
    }

    @Test
    fun `thai and cjk terminators count as a finished sentence`() {
        assertTrue(detector.isNewTurn("ขอบคุณมาก\u0E2F", gapMs = 1_600))
        assertTrue(detector.isNewTurn("ราคาเท่าไหร่\uFF1F", gapMs = 1_600))
    }

    @Test
    fun `negative gaps never trigger`() {
        assertFalse(detector.isNewTurn("Hello there.", gapMs = -1))
    }

    @Test
    fun `custom thresholds are honoured`() {
        val strict = SpeakerTurnDetector(strongGapMs = 1_000, sentenceGapMs = 500)
        assertTrue(strict.isNewTurn("Hello", gapMs = 1_000))
        assertFalse(strict.isNewTurn("Hello", gapMs = 400))
    }
}
