package com.example.fahrplan.audio

import com.example.fahrplan.controller.MicLoopbackController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10
import kotlin.math.pow

/**
 * Gain-staging regression tests for [SpeechGatedGainController].
 *
 * Real-world motivating failure (Pixel 7 / BT / G1): a quiet speaker at ~1-2 m lands at
 * -45..-58 dBFS. The controller resets to [MicCalibration.baseGain] (3x = +9.5 dB for
 * PHONE/BT) and climbs at maxRiseDbPerSec, so a short utterance is already over before the
 * gain arrives, and [MicCalibration.maxGain] (24x = +27.6 dB) cannot reach the -16 dBFS target
 * from -50 dBFS at all. The ASR receives a whisper while Silero (which gets its own
 * inference-only pre-gain) hears speech fine.
 *
 * These tests assert the *desired* behaviour: measured level must be corrected on speech
 * onset, not tens of frames later, and loud speech must not start hot and clip.
 */
class SpeechGatedGainStagingTest {

    private val dt = 0.1f

    /** Applies the theoretical output level the AGC would deliver for a steady input. */
    private fun outDb(inputDb: Float, gain: Float): Float = inputDb + 20f * log10(gain.coerceAtLeast(0.001f))

    private fun feed(
        agc: SpeechGatedGainController,
        inputDb: Float,
        frames: Int,
        speechProb: Float = 0.9f
    ): Float {
        var gain = agc.currentGain
        repeat(frames) {
            gain = agc.updateGain(
                rawRmsDb = inputDb,
                postFilterRmsDb = inputDb,
                noiseFloorDb = inputDb - 12f,
                speechProb = speechProb,
                dtSeconds = dt,
                targetSpeechDbOverride = -16f,
                requireSpeechProbGate = false,
                maxRiseDbPerSecOverride = 15.0f
            )
        }
        return gain
    }

    @Test
    fun `quiet phone speech at minus 50 dBFS is audible within 400 ms`() {
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.PHONE)

        val gain = feed(agc, -50f, frames = 4)
        val delivered = outDb(-50f, gain)

        assertTrue(
            "After 400 ms of -50 dBFS speech the ASR must receive >= -24 dBFS, got %.1f dBFS (gain %.1fx)"
                .format(delivered, gain),
            delivered >= -24f
        )
    }

    @Test
    fun `one second quiet utterance reaches usable level before it ends`() {
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.PHONE)

        val gain = feed(agc, -50f, frames = 10)
        val delivered = outDb(-50f, gain)

        assertTrue(
            "A 1 s utterance at -50 dBFS must land within 6 dB of target, got %.1f dBFS (gain %.1fx)"
                .format(delivered, gain),
            delivered >= -22f
        )
    }

    @Test
    fun `weak G1 mic speech is lifted to a usable level`() {
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.GLASSES)

        // Real G1 LC3 speech reads ~-55 dBFS once decoded.
        val gain = feed(agc, -55f, frames = 6)
        val delivered = outDb(-55f, gain)

        assertTrue(
            "G1 speech at -55 dBFS must reach >= -22 dBFS, got %.1f dBFS (gain %.1fx)"
                .format(delivered, gain),
            delivered >= -22f
        )
    }

    @Test
    fun `loud speech does not start hot and clip at utterance onset`() {
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.PHONE)

        // -12 dBFS is a close/loud talker. Base gain of 3x would put the first syllables at
        // -2.5 dBFS and slam the limiter; the gain must duck immediately instead.
        val gain = feed(agc, -12f, frames = 3)
        val delivered = outDb(-12f, gain)

        assertTrue(
            "Loud speech onset must stay below -3 dBFS, got %.1f dBFS (gain %.2fx)".format(delivered, gain),
            delivered <= -3f
        )
        assertEquals(
            "Loud speech must be attenuated, not boosted (gain was %.2fx)".format(gain),
            true,
            gain < 1.1f
        )
    }

    @Test
    fun `sustained loud speech settles in the deadband`() {
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.PHONE)

        val gain = feed(agc, -20f, frames = 40)
        val delivered = outDb(-20f, gain)

        assertTrue(
            "Sustained -20 dBFS speech must settle within the +-3.5 dB deadband of -16, got %.1f dBFS"
                .format(delivered),
            delivered in -19.5f..-12.5f
        )
    }

    @Test
    fun `speech below the old -58 dBFS gate is still lifted instead of frozen`() {
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.PHONE)

        // On-device ladder: -59.9 dBFS speech p90 tripled Thai CER because the -58 silence gate
        // froze the gain. Anything the mic can actually hear must still be lifted.
        val gain = feed(agc, -60f, frames = 4)
        val delivered = outDb(-60f, gain)

        assertTrue(
            "Speech at -60 dBFS must not be treated as silence, delivered %.1f dBFS (gain %.1fx)"
                .format(delivered, gain),
            delivered >= -26f
        )
    }

    @Test
    fun `true silence never pumps the gain`() {
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.PHONE)
        val start = agc.currentGain

        val gain = feed(agc, -70f, frames = 20, speechProb = 0.02f)

        assertEquals("Gain must stay frozen below the silence gate", start, gain, 1e-4f)
    }

    @Test
    fun `gain stays inside calibration bounds`() {
        val cal = MicCalibration.forSource(MicLoopbackController.AudioSource.PHONE)
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.PHONE)

        val roar = feed(agc, -3f, frames = 50)
        assertTrue("Gain must never fall below ${cal.minGain}x, was $roar", roar >= cal.minGain)

        agc.reset(MicLoopbackController.AudioSource.PHONE)
        val whisper = feed(agc, -55f, frames = 100)
        assertTrue(
            "Gain must never exceed ${cal.maxGain}x for PHONE, was $whisper",
            whisper <= cal.maxGain + 0.01f
        )
    }

    @Test
    fun `noise burst without speech confidence cannot crank the gain up`() {
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.PHONE)
        val start = agc.currentGain

        // Loud street burst at -30 dBFS with Silero saying "not speech" must not be amplified.
        val gain = feed(agc, -30f, frames = 20, speechProb = 0.05f)

        assertTrue(
            "Gain must not rise on a noise-only burst (started %.2fx, ended %.2fx)".format(start, gain),
            gain <= start + 0.01f
        )
    }
}
