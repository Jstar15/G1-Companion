package com.example.fahrplan.audio

import com.example.fahrplan.controller.MicLoopbackController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class AutoAudioEngineTest {

    @Test
    fun `clear speech keeps RNNoise OFF and DeepFilter low 22 percent`() {
        val engine = AutoAudioEnvironmentEngine(hysteresisWindows = 3)
        val profile = engine.update(YamnetScores(speechProb = 0.85f, musicProb = 0.05f, noiseProb = 0.05f), noiseFloorDb = -52f)
        assertEquals(AudioEnvironmentMode.QUIET_CLEAR, profile.mode)
        assertFalse(profile.rnNoiseEnabled)
        assertTrue(profile.deepFilterEnabled)
        assertEquals(0.22f, profile.deepFilterStrength, 0.01f)
    }

    @Test
    fun `music mode turns RNNoise OFF and ramps DeepFilter high with fast strong attack and hysteresis on moderate music`() {
        val engine = AutoAudioEnvironmentEngine(hysteresisWindows = 2)
        val moderateMusic = YamnetScores(speechProb = 0.4f, musicProb = 0.28f, noiseProb = 0.1f)

        // Moderate music waits 2 windows
        assertEquals(AudioEnvironmentMode.QUIET_CLEAR, engine.update(moderateMusic, -38f).mode)
        val p = engine.update(moderateMusic, -38f)
        assertEquals(AudioEnvironmentMode.MUSIC_CAFE, p.mode)
        assertFalse("RNNoise must be OFF for music", p.rnNoiseEnabled)
        assertTrue("DeepFilter should be >= 0.50: ${p.deepFilterStrength}", p.deepFilterStrength >= 0.50f)

        // Strong music (>= 0.45) locks in on the very first window
        engine.reset()
        val strongMusic = YamnetScores(speechProb = 0.3f, musicProb = 0.75f, noiseProb = 0.05f)
        val fast = engine.update(strongMusic, -38f)
        assertEquals(AudioEnvironmentMode.MUSIC_CAFE, fast.mode)
        assertFalse("RNNoise must be OFF for music", fast.rnNoiseEnabled)
        assertTrue("DeepFilter should be high (>0.70): ${fast.deepFilterStrength}", fast.deepFilterStrength >= 0.70f)
    }

    @Test
    fun `outdoor non-music noise enables RNNoise with lower DeepFilter`() {
        val engine = AutoAudioEnvironmentEngine(hysteresisWindows = 2)
        val traffic = YamnetScores(speechProb = 0.3f, musicProb = 0.05f, noiseProb = 0.35f)
        engine.update(traffic, -30f)
        val p = engine.update(traffic, -30f)
        assertEquals(AudioEnvironmentMode.OUTDOOR_NOISE, p.mode)
        assertTrue("RNNoise should be ON for non-music noise", p.rnNoiseEnabled)
        assertTrue("DeepFilter should stay moderate (0.25..0.50): ${p.deepFilterStrength}", p.deepFilterStrength in 0.25f..0.50f)
    }

    @Test
    fun `speech gated AGC freezes during silence and adapts cleanly during speech`() {
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.GLASSES)
        val startGain = agc.currentGain

        // True G1 silence (below -70 dB) -> gain must stay completely frozen
        val afterSilence = agc.updateGain(rawRmsDb = -74f, postFilterRmsDb = -76f, noiseFloorDb = -72f, speechProb = 0.05f, dtSeconds = 0.2f)
        assertEquals(startGain, afterSilence, 1e-4f)

        // Quiet G1 speech (-57 dB raw, just like real G1 LC3 mic) -> gain rises smoothly above 25x
        val afterSoftSpeech = agc.updateGain(rawRmsDb = -57f, postFilterRmsDb = -57f, noiseFloorDb = -62f, speechProb = 0.85f, dtSeconds = 0.2f)
        assertTrue("Gain should rise for quiet G1 speech ($afterSoftSpeech > $startGain)", afterSoftSpeech > startGain)

        // Over-filter dead-audio guard: raw speech strong (-22dB) but post-filter crushed (-48dB)
        agc.updateGain(rawRmsDb = -22f, postFilterRmsDb = -48f, noiseFloorDb = -50f, speechProb = 0.75f, dtSeconds = 0.1f)
        assertTrue("Over-filter backoff should trigger", agc.lastOverFilterBackoff)
    }

    @Test
    fun `soft limiter prevents hard clipping on boosted PCM`() {
        val agc = SpeechGatedGainController()
        agc.reset(MicLoopbackController.AudioSource.GLASSES)
        val pcm = ByteArray(400)
        for (i in 0 until 200) {
            val s = (sin(i * 0.2) * 28000.0).toInt().coerceIn(-32768, 32767)
            pcm[i * 2] = (s and 0xFF).toByte()
            pcm[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        val boosted = agc.applyGainAndSoftLimit(pcm, gain = 3.0f)
        assertTrue("Limiter should activate on 3x hot signal", agc.lastLimiterActive)
        assertEquals(pcm.size, boosted.size)
    }

    @Test
    fun `ring buffer decimates 48kHz to 16kHz cleanly`() {
        val rb = RawAudioRingBuffer(capacitySamples16k = 1000)
        // 3000 48kHz samples = 6000 bytes -> 1000 16kHz samples
        val pcm = ByteArray(6000)
        rb.offer48kPcm16Le(pcm)
        val snap = rb.snapshotLatest(1000)
        assertNotNull(snap)
        assertEquals(1000, snap!!.size)
    }

    @Test
    fun `expanded music and noise labels map cleanly`() {
        val scores = YamnetScores.fromLabels(
            listOf(
                "Synthesizer" to 0.42f,
                "Computer keyboard" to 0.65f,
                "Speech" to 0.30f
            )
        )
        assertEquals(0.42f, scores.musicProb, 0.001f)
        assertEquals(0.65f, scores.noiseProb, 0.001f)
        assertEquals(0.30f, scores.speechProb, 0.001f)
        assertEquals("Synthesizer", scores.topLabel)
    }

    @Test
    fun `music mode stays locked during brief speech window`() {
        val engine = AutoAudioEnvironmentEngine(hysteresisWindows = 2)
        val music = YamnetScores(speechProb = 0.3f, musicProb = 0.40f, noiseProb = 0.05f)
        val speechDip = YamnetScores(speechProb = 0.90f, musicProb = 0.05f, noiseProb = 0.05f)

        engine.update(music, -42f)
        val entered = engine.update(music, -42f)
        assertEquals(AudioEnvironmentMode.MUSIC_CAFE, entered.mode)

        // A single speech-heavy window shouldn't kick out of MUSIC_CAFE
        val duringSpeech = engine.update(speechDip, -42f)
        assertEquals(AudioEnvironmentMode.MUSIC_CAFE, duringSpeech.mode)
        assertFalse(duringSpeech.rnNoiseEnabled)
    }

    @Test
    fun `normalizeForYamnet boosts quiet signal but leaves silence untouched`() {
        val quiet = FloatArray(1000) { i -> (sin(i * 0.1) * 0.01).toFloat() } // ~-43 dBFS
        val boosted = RawAudioRingBuffer.normalizeForYamnet(quiet)
        assertTrue("Quiet audio should be boosted for YAMNet", boosted.maxOf { kotlin.math.abs(it) } > 0.05f)

        val silence = FloatArray(1000) { 0.0001f } // -80 dBFS
        val unchanged = RawAudioRingBuffer.normalizeForYamnet(silence)
        assertTrue("True silence should remain untouched", unchanged.maxOf { kotlin.math.abs(it) } < 0.001f)
    }
}
