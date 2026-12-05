package com.example.fahrplan.audio

import com.example.fahrplan.controller.MicLoopbackController

enum class AudioEnvironmentMode(val label: String) {
    QUIET_CLEAR("Clear Speech"),
    OUTDOOR_NOISE("Outdoor / Noise"),
    MUSIC_CAFE("Music / Café")
}

data class MicCalibration(
    val minGain: Float,
    val maxGain: Float,
    val baseGain: Float
) {
    companion object {
        fun forSource(source: MicLoopbackController.AudioSource): MicCalibration = when (source) {
            MicLoopbackController.AudioSource.GLASSES -> MicCalibration(minGain = 1.0f, maxGain = 12.0f, baseGain = 4.0f)
            MicLoopbackController.AudioSource.PHONE -> MicCalibration(minGain = 0.8f, maxGain = 6.0f, baseGain = 2.0f)
            MicLoopbackController.AudioSource.BLUETOOTH -> MicCalibration(minGain = 0.8f, maxGain = 8.0f, baseGain = 2.5f)
        }
    }
}

data class YamnetScores(
    val speechProb: Float = 0f,
    val musicProb: Float = 0f,
    val noiseProb: Float = 0f,
    val topLabel: String = ""
) {
    companion object {
        private val SPEECH_KEYS = listOf("speech", "narration", "conversation", "monologue", "talk", "voice")
        private val MUSIC_KEYS = listOf("music", "singing", "song", "guitar", "piano", "drum", "pop", "rock", "hip hop", "electronic", "orchestra", "band")
        private val NOISE_KEYS = listOf("traffic", "vehicle", "car", "engine", "wind", "crowd", "chatter", "applause", "machinery", "drill", "siren", "train", "aircraft", "fan", "hum", "static", "noise", "television")

        fun fromLabels(labels: List<Pair<String, Float>>): YamnetScores {
            var speech = 0f
            var music = 0f
            var noise = 0f
            val top = labels.firstOrNull()?.first.orEmpty()
            for ((label, score) in labels) {
                val lower = label.lowercase()
                if (SPEECH_KEYS.any { lower.contains(it) }) speech = maxOf(speech, score)
                if (MUSIC_KEYS.any { lower.contains(it) }) music = maxOf(music, score)
                if (NOISE_KEYS.any { lower.contains(it) }) noise = maxOf(noise, score)
            }
            return YamnetScores(speechProb = speech, musicProb = music, noiseProb = noise, topLabel = top)
        }
    }
}

data class DspTargetProfile(
    val mode: AudioEnvironmentMode,
    val highPassEnabled: Boolean,
    val deepFilterEnabled: Boolean,
    val deepFilterStrength: Float,
    val rnNoiseEnabled: Boolean
)

data class AudioTelemetrySnapshot(
    val isAutoEnabled: Boolean,
    val micSource: MicLoopbackController.AudioSource,
    val mode: AudioEnvironmentMode,
    val rawRmsDb: Float,
    val outRmsDb: Float,
    val noiseFloorDb: Float,
    val yamnet: YamnetScores,
    val activeDsp: DspTargetProfile,
    val activeGain: Float,
    val limiterActive: Boolean,
    val overFilterBackoff: Boolean
)

/**
 * Pure-Kotlin adaptive audio environment state machine with 3-window hysteresis.
 * Empirical rules:
 * - Clear speech: RNNoise OFF, DeepFilterNet LOW (~22%)
 * - Non-music noise: RNNoise ON, DeepFilterNet LOW-MED (25%..50%)
 * - Music / Cafe: RNNoise OFF, DeepFilterNet HIGH (50%..90%)
 */
class AutoAudioEnvironmentEngine(
    private val hysteresisWindows: Int = 3
) {
    @Volatile
    var currentProfile: DspTargetProfile = DspTargetProfile(
        mode = AudioEnvironmentMode.QUIET_CLEAR,
        highPassEnabled = false,
        deepFilterEnabled = true,
        deepFilterStrength = 0.22f,
        rnNoiseEnabled = false
    )
        private set

    private var pendingMode: AudioEnvironmentMode? = null
    private var pendingCount: Int = 0

    fun reset() {
        pendingMode = null
        pendingCount = 0
        currentProfile = DspTargetProfile(
            mode = AudioEnvironmentMode.QUIET_CLEAR,
            highPassEnabled = false,
            deepFilterEnabled = true,
            deepFilterStrength = 0.22f,
            rnNoiseEnabled = false
        )
    }

    fun update(yamnet: YamnetScores, noiseFloorDb: Float, overFilterBackoff: Boolean = false): DspTargetProfile {
        val candidateMode = when {
            yamnet.musicProb >= 0.35f -> AudioEnvironmentMode.MUSIC_CAFE
            yamnet.noiseProb >= 0.30f || noiseFloorDb >= -34f -> AudioEnvironmentMode.OUTDOOR_NOISE
            else -> AudioEnvironmentMode.QUIET_CLEAR
        }

        val activeMode = if (candidateMode == currentProfile.mode) {
            pendingMode = null
            pendingCount = 0
            currentProfile.mode
        } else {
            if (candidateMode == pendingMode) {
                pendingCount++
            } else {
                pendingMode = candidateMode
                pendingCount = 1
            }
            if (pendingCount >= hysteresisWindows) {
                pendingMode = null
                pendingCount = 0
                candidateMode
            } else {
                currentProfile.mode
            }
        }

        var next = when (activeMode) {
            AudioEnvironmentMode.QUIET_CLEAR -> DspTargetProfile(
                mode = AudioEnvironmentMode.QUIET_CLEAR,
                highPassEnabled = false,
                deepFilterEnabled = true,
                deepFilterStrength = 0.22f,
                rnNoiseEnabled = false
            )
            AudioEnvironmentMode.OUTDOOR_NOISE -> {
                val t = ((yamnet.noiseProb - 0.30f) / 0.50f).coerceIn(0f, 1f)
                DspTargetProfile(
                    mode = AudioEnvironmentMode.OUTDOOR_NOISE,
                    highPassEnabled = true,
                    deepFilterEnabled = true,
                    deepFilterStrength = 0.25f + t * 0.25f, // 25%..50% paired with RNNoise
                    rnNoiseEnabled = true
                )
            }
            AudioEnvironmentMode.MUSIC_CAFE -> {
                val t = ((yamnet.musicProb - 0.35f) / 0.55f).coerceIn(0f, 1f)
                DspTargetProfile(
                    mode = AudioEnvironmentMode.MUSIC_CAFE,
                    highPassEnabled = true,
                    deepFilterEnabled = true,
                    deepFilterStrength = 0.50f + t * 0.40f, // 50%..90%, RNNoise strictly OFF
                    rnNoiseEnabled = false
                )
            }
        }

        if (overFilterBackoff) {
            next = next.copy(
                deepFilterStrength = (next.deepFilterStrength - 0.25f).coerceAtLeast(0.15f),
                rnNoiseEnabled = false
            )
        }

        currentProfile = next
        return next
    }
}
