# Task 01: Audio Environment Models, Per-Mic Profiles & Hysteresis State Machine

## Goal
Create the 100% pure-Kotlin, JVM-unit-testable decision engine (`AutoAudioEnvironmentEngine.kt`) that maps raw acoustic metrics + YAMNet class probabilities to safe DSP filter targets without touching Android audio APIs.

## Core Types
- `enum class AudioEnvironmentMode { QUIET_CLEAR, OUTDOOR_NOISE, MUSIC_CAFE, DISTANT_SPEECH }`
- `data class MicCalibration(val minGain: Float, val maxGain: Float, val baseGain: Float, val noiseFloorOffsetDb: Float)`
  - `GLASSES`: `min=0.8f, max=3.2f, base=1.5f`
  - `PHONE`: `min=0.5f, max=2.2f, base=1.0f`
  - `BLUETOOTH`: `min=0.6f, max=2.5f, base=1.2f`
- `data class YamnetScores(val speechProb: Float, val musicProb: Float, val noiseProb: Float)`
- `data class DspTargetProfile(val mode: AudioEnvironmentMode, val highPass: Boolean, val deepFilterEnabled: Boolean, val deepFilterStrength: Float, val rnNoiseEnabled: Boolean)`
- `data class AudioTelemetrySnapshot(val isAutoEnabled: Boolean, val mode: AudioEnvironmentMode, val rawRmsDb: Float, val outRmsDb: Float, val noiseFloorDb: Float, val yamnet: YamnetScores, val activeDsp: DspTargetProfile, val activeGain: Float, val limiterActive: Boolean, val overFilterBackoff: Boolean)`

## Mapping Rules (with 3-Window Hysteresis)
1. `musicProb >= 0.35f` → `MUSIC_CAFE`: `HPF=true, RNNoise=false, DF=lerp(0.50f, 0.90f, musicProb)`
2. `noiseProb >= 0.30f && musicProb < 0.35f` → `OUTDOOR_NOISE`: `HPF=true, RNNoise=true, DF=lerp(0.25f, 0.50f, noiseProb)`
3. Otherwise → `QUIET_CLEAR`: `HPF=false, RNNoise=false, DF=0.22f`
4. Require **3 consecutive 1.5s windows (~4.5s)** before switching `AudioEnvironmentMode` to prevent rapid oscillation.

## Unit Tests
- `AutoAudioEnvironmentEngineTest.kt`: Verify all 3 modes, RNNoise OFF on music & clear speech, RNNoise ON + lower DF on non-music noise, and 3-window hysteresis stability.
