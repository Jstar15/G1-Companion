package com.example.fahrplan.audio

import com.example.fahrplan.controller.MicLoopbackController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class NeuralAdaptiveAudioTest {

    @Test
    fun `causal feature extractor produces 20 finite features and correct mic one-hot`() {
        val extractor = CausalAudioFeatureExtractor(MicLoopbackController.AudioSource.PHONE)
        val sine1k = FloatArray(1600) { i -> (0.25 * sin(2.0 * PI * 1000.0 * i / 16000.0)).toFloat() }

        val feat = extractor.extractFrame(
            rawFrame16k = sine1k,
            postFilterRmsDb = -18f,
            limiterHitRate = 0.0f,
            sileroSpeechProb = 0.82f
        )

        assertEquals(CausalAudioFeatureExtractor.FEATURE_DIM, feat.size)
        assertTrue("All 20 features must be finite", feat.all { it.isFinite() })
        assertTrue("1kHz tone should dominate 300-3400Hz speech band", feat[4] > 0.85f)
        assertEquals(1f, feat[13], 1e-4f) // PHONE
        assertEquals(0f, feat[14], 1e-4f) // BLUETOOTH
        assertEquals(0f, feat[15], 1e-4f) // GLASSES
        assertEquals(0.82f, feat[16], 1e-4f) // Silero prob
        assertTrue("Crest factor norm should be in [0, 1]", feat[17] in 0f..1f)
        assertTrue("EMA RMS norm should be in [0, 1]", feat[18] in 0f..1f)
        assertTrue("EMA Silero prob should be > 0", feat[19] > 0f)
    }

    @Test
    fun `downsample 48k PCM16 to 16k float preserves sample count and amplitude`() {
        // 300 samples @ 48kHz -> 100 samples @ 16kHz
        val pcm48k = ByteArray(300 * 2)
        val value: Short = 16384 // 0.5f
        for (i in 0 until 300) {
            pcm48k[i * 2] = (value.toInt() and 0xFF).toByte()
            pcm48k[i * 2 + 1] = ((value.toInt() shr 8) and 0xFF).toByte()
        }
        val out16k = CausalAudioFeatureExtractor.downsample48kPcm16To16kFloat(pcm48k)
        assertEquals(100, out16k.size)
        assertEquals(0.5f, out16k[50], 0.01f)
    }

    @Test
    fun `pre-roll speech gate flushes buffered frames on open and emits silence for native pipe when closed`() {
        val gate = PreRollSpeechGate(
            openThresh = 0.45f,
            closeThresh = 0.25f,
            preRollFrames = 2,
            hangoverFrames = 1
        )
        val f1 = ByteArray(16) { 1 }
        val f2 = ByteArray(16) { 2 }
        val f3 = ByteArray(16) { 3 }
        val f4 = ByteArray(16) { 4 }
        val f5 = ByteArray(16) { 5 }

        // Closed: emits digital zeros for EXTRA_AUDIO_SOURCE
        val r1 = gate.process(f1, speechProb = 0.1f, emitSilenceWhenClosed = true)
        assertEquals(1, r1.size)
        assertTrue(r1[0].all { it == 0.toByte() })
        assertFalse(gate.isOpen)

        val r2 = gate.process(f2, speechProb = 0.2f, emitSilenceWhenClosed = true)
        assertEquals(1, r2.size)
        assertTrue(r2[0].all { it == 0.toByte() })

        // Opens: flushes 2 pre-roll frames (f1, f2) + current frame (f3)
        val r3 = gate.process(f3, speechProb = 0.8f, emitSilenceWhenClosed = true)
        assertTrue(gate.isOpen)
        assertEquals(3, r3.size)
        assertEquals(1.toByte(), r3[0][0])
        assertEquals(2.toByte(), r3[1][0])
        assertEquals(3.toByte(), r3[2][0])

        // Hangover keeps gate open for 1 quiet frame
        val r4 = gate.process(f4, speechProb = 0.1f, emitSilenceWhenClosed = false)
        assertTrue(gate.isOpen)
        assertEquals(1, r4.size)
        assertEquals(4.toByte(), r4[0][0])

        // Next quiet frame closes gate; Cloud Whisper mode skips emitting
        val r5 = gate.process(f5, speechProb = 0.1f, emitSilenceWhenClosed = false)
        assertFalse(gate.isOpen)
        assertTrue(r5.isEmpty())
    }

    @Test
    fun `vocal presence eq attenuates 80Hz bass rumble while preserving 2kHz speech band`() {
        val eq = VocalPresenceEqFilter(sampleRate = 48_000.0, presenceGainDb = 3.5)

        fun makeSinePcm(freqHz: Double): ByteArray {
            val samples = 4800 // 100ms @ 48kHz
            val pcm = ByteArray(samples * 2)
            for (i in 0 until samples) {
                val s = (0.3 * sin(2.0 * PI * freqHz * i / 48_000.0) * 32767.0).toInt().coerceIn(-32768, 32767)
                pcm[i * 2] = (s and 0xFF).toByte()
                pcm[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
            }
            return pcm
        }

        val bassIn = makeSinePcm(80.0)
        eq.reset()
        val bassOut = eq.process(bassIn, mix = 1.0f)
        assertTrue(
            "80Hz bass should be strongly attenuated by 200Hz HPF",
            SpeechGatedGainController.computeRmsDb(bassOut) < SpeechGatedGainController.computeRmsDb(bassIn) - 10f
        )

        val voiceIn = makeSinePcm(2000.0)
        eq.reset()
        val voiceOut = eq.process(voiceIn, mix = 1.0f)
        assertTrue(
            "2kHz Thai consonant band should be lifted by presence shelf",
            SpeechGatedGainController.computeRmsDb(voiceOut) > SpeechGatedGainController.computeRmsDb(voiceIn) + 1.5f
        )
    }

    @Test
    fun `causal dereverb preserves direct syllable onset while softly attenuating decaying reverb tail`() {
        val dereverb = CausalDereverbFilter(minTailGain = 0.50f)
        fun makeTone(amp: Double): ByteArray {
            val samples = 4800 // 100 ms @ 48 kHz
            val pcm = ByteArray(samples * 2)
            for (i in 0 until samples) {
                val s = (amp * sin(2.0 * PI * 1000.0 * i / 48_000.0) * 32767.0).toInt().coerceIn(-32768, 32767)
                pcm[i * 2] = (s and 0xFF).toByte()
                pcm[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
            }
            return pcm
        }

        // Direct loud syllable burst (300 ms) should stay near 0 dB change
        val burst = makeTone(0.40)
        var burstOut = burst
        repeat(3) { burstOut = dereverb.process(burst, strength = 1.0f) }
        val burstDiffDb = SpeechGatedGainController.computeRmsDb(burstOut) - SpeechGatedGainController.computeRmsDb(burst)
        assertTrue("Direct syllable should not be attenuated (diff=$burstDiffDb dB)", burstDiffDb > -1.0f)

        // Immediately following quiet decaying tail (0.04 amp) should be softly attenuated (-2..-6.5 dB, never zeroed!)
        val tail = makeTone(0.04)
        val tailOut = dereverb.process(tail, strength = 1.0f)
        val tailDiffDb = SpeechGatedGainController.computeRmsDb(tailOut) - SpeechGatedGainController.computeRmsDb(tail)
        assertTrue("Reverb tail should be softly attenuated (diff=$tailDiffDb dB)", tailDiffDb in -6.5f..-2.0f)
    }

    @Test
    fun `hybrid escalation controller escalates on sustained noise and de-escalates on quiet`() {
        val ctrl = com.example.fahrplan.transcribe.HybridEscalationController(
            escalateTicksRequired = 3,
            deescalateTicksRequired = 4
        )
        assertEquals(com.example.fahrplan.transcribe.HybridBackend.NATIVE, ctrl.activeBackend)

        // Short 2-tick noise spike must NOT escalate
        assertEquals(null, ctrl.update(isHeavyNoiseOrMusic = true, hasCloudKey = true))
        assertEquals(null, ctrl.update(isHeavyNoiseOrMusic = true, hasCloudKey = true))
        assertEquals(null, ctrl.update(isHeavyNoiseOrMusic = false, hasCloudKey = true))
        assertEquals(com.example.fahrplan.transcribe.HybridBackend.NATIVE, ctrl.activeBackend)

        // 3 consecutive noisy ticks escalate to CLOUD
        assertEquals(null, ctrl.update(isHeavyNoiseOrMusic = true, hasCloudKey = true))
        assertEquals(null, ctrl.update(isHeavyNoiseOrMusic = true, hasCloudKey = true))
        assertEquals(
            com.example.fahrplan.transcribe.HybridBackend.CLOUD,
            ctrl.update(isHeavyNoiseOrMusic = true, hasCloudKey = true)
        )
        assertEquals(com.example.fahrplan.transcribe.HybridBackend.CLOUD, ctrl.activeBackend)

        // 4 consecutive quiet ticks de-escalate back to free NATIVE
        repeat(3) { assertEquals(null, ctrl.update(isHeavyNoiseOrMusic = false, hasCloudKey = true)) }
        assertEquals(
            com.example.fahrplan.transcribe.HybridBackend.NATIVE,
            ctrl.update(isHeavyNoiseOrMusic = false, hasCloudKey = true)
        )
    }

    @Test
    fun `offline thai zipformer locks source language strictly to thai`() {
        val zipformer = com.example.fahrplan.viewmodel.SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER
        assertTrue(com.example.fahrplan.viewmodel.SettingsViewModel.isSourceLanguageLockedForModel(zipformer))
        assertEquals("th", com.example.fahrplan.viewmodel.SettingsViewModel.lockedSourceLanguageForModel(zipformer))

        assertFalse(com.example.fahrplan.viewmodel.SettingsViewModel.isSourceLanguageLockedForModel("Native (Android)"))
        assertFalse(com.example.fahrplan.viewmodel.SettingsViewModel.isSourceLanguageLockedForModel("Hybrid (Native + Cloud)"))
        assertEquals(null, com.example.fahrplan.viewmodel.SettingsViewModel.lockedSourceLanguageForModel("gpt-realtime-2.1-mini"))
    }
}
