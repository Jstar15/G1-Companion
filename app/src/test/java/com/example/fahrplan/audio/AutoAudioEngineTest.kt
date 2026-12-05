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
    fun `music mode turns RNNoise OFF and ramps DeepFilter high after 3 hysteresis windows`() {
        val engine = AutoAudioEnvironmentEngine(hysteresisWindows = 3)
        val music = YamnetScores(speechProb = 0.4f, musicProb = 0.75f, noiseProb = 0.1f)

        // Windows 1 & 2 stay in QUIET_CLEAR (hysteresis prevents flip-flop)
        assertEquals(AudioEnvironmentMode.QUIET_CLEAR, engine.update(music, -38f).mode)
        assertEquals(AudioEnvironmentMode.QUIET_CLEAR, engine.update(music, -38f).mode)

        // Window 3 transitions cleanly to MUSIC_CAFE
        val p = engine.update(music, -38f)
        assertEquals(AudioEnvironmentMode.MUSIC_CAFE, p.mode)
        assertFalse("RNNoise must be OFF for music", p.rnNoiseEnabled)
        assertTrue("DeepFilter should be high (>0.70): ${p.deepFilterStrength}", p.deepFilterStrength >= 0.70f)
    }

    @Test
    fun `outdoor non-music noise enables RNNoise with lower DeepFilter`() {
        val engine = AutoAudioEnvironmentEngine(hysteresisWindows = 2)
        val traffic = YamnetScores(speechProb = 0.3f, musicProb = 0.05f, noiseProb = 0.60f)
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

        // Pure silence -> gain must stay completely frozen
        val afterSilence = agc.updateGain(rawRmsDb = -55f, postFilterRmsDb = -58f, noiseFloorDb = -54f, speechProb = 0.05f, dtSeconds = 0.2f)
        assertEquals(startGain, afterSilence, 1e-4f)

        // Soft distant speech -> gain rises smoothly
        val afterSoftSpeech = agc.updateGain(rawRmsDb = -34f, postFilterRmsDb = -36f, noiseFloorDb = -52f, speechProb = 0.80f, dtSeconds = 0.2f)
        assertTrue("Gain should rise for soft speech ($afterSoftSpeech > $startGain)", afterSoftSpeech > startGain)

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
}
