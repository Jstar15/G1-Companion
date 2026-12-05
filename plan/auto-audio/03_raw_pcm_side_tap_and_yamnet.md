# Task 03: Zero-Impact Read-Only Raw PCM Side-Tap & Background YAMNet

## Goal
Build `RawAudioSideTap.kt` so YAMNet and raw noise-floor estimation **never** block, mutate, or destabilize the live 48kHz audio capture loop.

## Design
- Fixed-size lock-free / single-producer ring buffer (`FloatArray`, ~2 seconds at 16kHz).
- Hot thread API: `offer48kPcm(rawPcm: ByteArray)` — fast 3:1 decimation into the ring buffer (`<0.05ms`), immediately returns without allocating or waiting.
- Background `Dispatchers.Default` coroutine wakes every `1500ms`:
  - Snapshots the latest `15,600` samples (0.975s at 16kHz — YAMNet's exact native window!).
  - Computes raw RMS dBFS + rolling 10th-percentile noise floor dBFS.
  - Runs TFLite `AudioClassifier` (YAMNet, already in `app/build.gradle.kts`) and aggregates `speechProb`, `musicProb`, `noiseProb`.
  - Feeds `AutoAudioEnvironmentEngine` and emits updated `DspTargetProfile`.
- Clean `release()` on service stop; never instantiated when `autoAdaptiveAudio == false`.

## Unit Tests
- `RawAudioSideTapTest.kt`: Verify 48kHz→16kHz decimation length & accuracy, ring buffer wraparound safety, and 10th-percentile noise floor calculation.
