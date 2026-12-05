# Task 04: Wire Auto-Adaptive Engine into `LiveTranscriptionService`

## Goal
Surgically integrate `RawAudioSideTap` + `AutoAudioEnvironmentEngine` + `SpeechGatedGainController` into both `listenFromPhone()` and `listenFromGlasses()` in `LiveTranscriptionService.kt` with zero impact when disabled.

## Integration Rules
1. Add `@Volatile var autoAdaptiveAudioEnabled = false` and `val audioTelemetry: StateFlow<AudioTelemetrySnapshot?>`.
2. When `autoAdaptiveAudioEnabled == false`:
   - Side-tap is NOT started; manual `highPassEnabled`, `deepFilterEnabled`, `deepFilterStrength`, `rnNoiseEnabled`, and `audioGain` run 100% unchanged.
3. When `autoAdaptiveAudioEnabled == true`:
   - Line 1 after reading raw `pcm`: `sideTap?.offer48kPcm(pcm)` (read-only).
   - Read volatile `currentProfile = engine.currentProfile` for HPF / DeepFilterNet / RNNoise.
   - Apply `SpeechGatedGainController` + soft limiter to `noiseFreePcm`.
   - Emit throttled (~4 Hz) `AudioTelemetrySnapshot` for the Developer-Mode OBS visualizer.
4. Expose `audioTelemetry` cleanly through `LiveTranscriptionController` so Translate, Transcribe, and AI Assistant all observe the exact same live stream.
