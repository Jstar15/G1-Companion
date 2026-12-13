package com.jstar.g1companion.audio

import com.jstar.g1companion.service.MicLoopbackController

enum class AudioEnvironmentMode(val label: String) {
    QUIET_CLEAR("Clear Speech"),
    OUTDOOR_NOISE("Outdoor / Noise"),
    MUSIC_CAFE("Music / CafÃ©")
}

data class MicCalibration(
    val minGain: Float,
    val maxGain: Float,
    val baseGain: Float,
    val silenceGateDb: Float
) {
    companion object {
        // Ceiling maths: target is -16 dBFS, so maxGain only sets how quiet a source we can still
        // serve. 64x = +36 dB, enough to bring -52 dBFS speech to -16 dBFS. Previously PHONE/BT
        // capped at 24x (+27.6 dB), which made -50 dBFS speech mathematically unreachable
        // (best case -22.4 dBFS) - that was the "too soft on weaker mics" bug.
        // baseGain only matters for the very first frame now; the AGC snaps to the measured level
        // on speech onset (see SpeechGatedGainController), so it must stay safe against transients.
        //
        // silenceGateDb is a HARD FLOOR on the controller: below it the gain freezes completely.
        // Pixel 7 on-device ladder (audio-lab quiet_short_phrases probe) showed a step change in
        // Thai CER from 4.26% -> 13.48% once speech p90 fell to ~-60 dBFS, because -58 froze the
        // AGC. The gate now sits ~6 dB below the quietest usable speech instead of on top of it.
        fun forSource(source: MicLoopbackController.AudioSource): MicCalibration = when (source) {
            MicLoopbackController.AudioSource.MIXED -> MicCalibration(
                minGain = 1.0f,
                maxGain = 48.0f,
                baseGain = 6.0f,
                silenceGateDb = -68f
            )
            // G1 LC3 mic outputs around -55..-62 dBFS raw; 64x (+36 dB) lifts -55 dBFS speech to
            // -19 dBFS while staying clear of audible LC3 noise-floor hiss.
            MicLoopbackController.AudioSource.GLASSES -> MicCalibration(
                minGain = 1.0f,
                maxGain = 64.0f,
                baseGain = 18.0f,
                silenceGateDb = -72f
            )
            MicLoopbackController.AudioSource.PHONE -> MicCalibration(
                minGain = 0.5f,
                maxGain = 64.0f,
                baseGain = 3.0f,
                silenceGateDb = -64f
            )
            MicLoopbackController.AudioSource.BLUETOOTH -> MicCalibration(
                minGain = 0.5f,
                maxGain = 64.0f,
                baseGain = 3.0f,
                silenceGateDb = -64f
            )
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
        private val MUSIC_KEYS = listOf(
            "music", "singing", "song", "guitar", "piano", "drum", "pop", "rock", "hip hop",
            "electronic", "orchestra", "band", "musical instrument", "synthesizer", "keyboard (musical)",
            "plucked string", "bowed string", "brass", "woodwind", "percussion", "violin", "cello",
            "bass", "trumpet", "saxophone", "flute", "accordion", "choir", "vocal", "rapping",
            "humming", "melody", "rhythm", "beat", "jazz", "blues", "classical", "country",
            "reggae", "metal", "punk", "techno", "house", "disco", "funk", "soul", "opera",
            "soundtrack", "jingle", "lullaby", "chant", "acoustic", "harp", "banjo", "ukulele",
            "marimba", "bell", "chime", "radio"
        )
        private val NOISE_KEYS = listOf(
            "traffic", "vehicle", "car", "engine", "wind", "crowd", "chatter", "applause",
            "machinery", "drill", "siren", "train", "aircraft", "fan", "hum", "static",
            "noise", "television", "typing", "computer keyboard", "hubbub", "babble",
            "clapping", "bark", "dog", "dishes", "water", "rain", "thunder", "vacuum",
            "blender", "hair dryer", "air conditioning", "ventilation", "buzz", "hiss",
            "construction", "footsteps", "restaurant", "cafe"
        )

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
    private val hysteresisWindows: Int = 2,
    private val releaseWindows: Int = 5
) {
    @Volatile
    var currentProfile: DspTargetProfile = DspTargetProfile(
        mode = AudioEnvironmentMode.QUIET_CLEAR,
        highPassEnabled = false,
        deepFilterEnabled = true,
        deepFilterStrength = 0.33f,
        rnNoiseEnabled = false
    )
        private set

    private var pendingMode: AudioEnvironmentMode? = null
    private var pendingCount: Int = 0
    private var smoothedMusicProb: Float = 0f
    private var smoothedNoiseProb: Float = 0f

    fun reset() {
        pendingMode = null
        pendingCount = 0
        smoothedMusicProb = 0f
        smoothedNoiseProb = 0f
        currentProfile = DspTargetProfile(
            mode = AudioEnvironmentMode.QUIET_CLEAR,
            highPassEnabled = false,
            deepFilterEnabled = true,
            deepFilterStrength = 0.33f,
            rnNoiseEnabled = false
        )
    }

    fun update(yamnet: YamnetScores, noiseFloorDb: Float, overFilterBackoff: Boolean = false): DspTargetProfile {
        // Fast-attack / slower-decay EMA so talking over background music doesn't wipe out music detection
        val musicAlpha = if (yamnet.musicProb >= smoothedMusicProb) 0.75f else 0.25f
        val noiseAlpha = if (yamnet.noiseProb >= smoothedNoiseProb) 0.70f else 0.30f
        smoothedMusicProb += musicAlpha * (yamnet.musicProb - smoothedMusicProb)
        smoothedNoiseProb += noiseAlpha * (yamnet.noiseProb - smoothedNoiseProb)

        val effectiveMusic = maxOf(yamnet.musicProb, smoothedMusicProb)
        val effectiveNoise = maxOf(yamnet.noiseProb, smoothedNoiseProb)

        val musicTrigger = if (currentProfile.mode == AudioEnvironmentMode.MUSIC_CAFE) 0.12f else 0.20f
        val noiseTrigger = if (currentProfile.mode == AudioEnvironmentMode.OUTDOOR_NOISE) 0.16f else 0.25f

        val candidateMode = when {
            effectiveMusic >= musicTrigger -> AudioEnvironmentMode.MUSIC_CAFE
            effectiveNoise >= noiseTrigger || noiseFloorDb >= -34f -> AudioEnvironmentMode.OUTDOOR_NOISE
            else -> AudioEnvironmentMode.QUIET_CLEAR
        }

        // Fast-attack: strong single hit (>= 0.45) locks in immediately (~0.75s);
        // Slow-release: dropping back to QUIET_CLEAR waits `releaseWindows` (~3.75s) to prevent flicker.
        val isStrongAttack = (candidateMode == AudioEnvironmentMode.MUSIC_CAFE && yamnet.musicProb >= 0.45f) ||
            (candidateMode == AudioEnvironmentMode.OUTDOOR_NOISE && yamnet.noiseProb >= 0.45f)
        val requiredWindows = when {
            isStrongAttack -> 1
            candidateMode == AudioEnvironmentMode.QUIET_CLEAR && currentProfile.mode != AudioEnvironmentMode.QUIET_CLEAR -> releaseWindows
            else -> hysteresisWindows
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
            if (pendingCount >= requiredWindows) {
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
                deepFilterStrength = 0.33f,
                rnNoiseEnabled = false
            )
            AudioEnvironmentMode.OUTDOOR_NOISE -> {
                val t = ((effectiveNoise - 0.25f) / 0.50f).coerceIn(0f, 1f)
                DspTargetProfile(
                    mode = AudioEnvironmentMode.OUTDOOR_NOISE,
                    highPassEnabled = true,
                    deepFilterEnabled = true,
                    deepFilterStrength = 0.25f + t * 0.25f, // 25%..50% paired with RNNoise
                    rnNoiseEnabled = true
                )
            }
            AudioEnvironmentMode.MUSIC_CAFE -> {
                val t = ((effectiveMusic - 0.22f) / 0.55f).coerceIn(0f, 1f)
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
