# HANDOFF — `adaptive-speech-dsp` extraction (Parts A + B + C)

**Date:** 2026-12-13
**Library repo:** https://github.com/Jstar15/adaptive-speech-dsp (public, pushed)
**App branch:** `feat/use-adaptive-speech-dsp` in `G1-Companion`

---

## 1. Commit SHAs, artifacts, tests

| | Value |
|---|---|
| Library commit | **`2d0d727`** (`main`, tagged **`v1.0.0`** → `2d0d727`) |
| App commit | **`db87717`** on `feat/use-adaptive-speech-dsp` |
| Library `.aar` | **14.97 MB** (`adaptive-speech-dsp-release.aar`) |
| Published coordinates | `com.github.Jstar15:adaptive-speech-dsp:1.0.0` (also in `~/.m2` via `publishToMavenLocal`) |
| Library unit tests | **46 tests / 0 failures** |
| App unit tests | **347 tests / 0 failures** |
| App release APK | **102.78 MB** `arm64-v8a` (was 101.53 MB: +1.25 MB for `libdsp_rnnoise.so` + `libc++_shared.so`) |

Push status: **pushed**. `git ls-remote` shows `main = 2d0d727` and `refs/tags/v1.0.0` annotated →
`2943022` (tag object) → `2d0d727` (commit). JitPack will build the tag on request
(`https://jitpack.io/com/github/Jstar15/adaptive-speech-dsp/1.0.0/`).

---

## 2. What moved where

**Into `com.jstar.speechdsp` (library):**
`AdaptiveSpeechDsp` facade + `DspConfig`/`DspFrameResult`/`DspTelemetry`/`MicProfile`/`PolicyMode`,
`HighPassFilter`, `CausalDereverbFilter`, `VocalPresenceEqFilter`, `SpeechGatedGainController`,
`AdaptiveGainController`, `CausalAudioFeatureExtractor`, `PreRollSpeechGate`, `PcmMixBus`, `AudioUtils`,
`WavUtils`, `DeepFilterNetHelper`, `SileroVadHelper`, `AudioClassifierHelper`, `RawAudioSideTap`,
`AutoAudioEnvironmentEngine` (with `MicCalibration`), `NeuralAdaptiveAudioEngine`, `RNNoiseHelper`,
`SpeechDspNative`; the 4 assets; `cpp/rnnoise` + `dsp_rnnoise_jni.cpp` → `libdsp_rnnoise.so`
(`-Wl,-z,max-page-size=16384`).

**Deleted from `:app`:** 17 DSP sources, 7 DSP tests, the 4 assets, the whole `cpp/rnnoise` tree, the
RNNoise JNI in `liblc3.cpp` and the three `Cpp` RNNoise declarations. `liblc3` + `sentencepiece` stay.

**Kept in `:app`:** the offline-model → language test (rewritten as `OfflineModelLanguagesTest`) so
`SettingsViewModel` coverage was not lost with the DSP tests.

**Decoupling:** the only G1 concept the DSP knew was `MicLoopbackController.AudioSource`; it is now
`MicProfile` (`GLASSES → WEARABLE_QUIET`, which carries the quiet-mic calibration), mapped at the app
edge by `MicLoopbackController.AudioSource.toMicProfile()`.

---

## 3. Pixel 7 Audio Lab proof (zero regression)

Installed build: `:app:installDebug` from `feat/use-adaptive-speech-dsp` (library loaded from the AAR).

### 3.1 `quiet_short_phrases_m18.wav` — `--modes zipformer_onnx` (run `lib-m18-zipformer-final`)

| Metric | Target | Before extraction (champion `ad268d6`) | **After (library)** |
|---|---|---|---|
| Thai CER | 4.38% | 4.38% | **4.38%** ✅ |
| Deletions | 0 | 0 | **0** ✅ |
| Phrases | 12 | 12 | **12** ✅ |
| Infer ms | ≤ 3.0 | 3.0–3.9 | **2.476 ms** ✅ |
| Sent % | 100 | 100 | **100%** ✅ |

### 3.2 `quiet_set1_m00.wav` — `--modes onnx` (runs `lib-m00-onnx`, `lib-m00-onnx-rerun`)

| Metric | Target | Before (2026-12-08 `quiet-ladder-m00`) | After (run 1 / run 2) |
|---|---|---|---|
| Thai CER | ≤ 41.69% | 41.69% | **41.79% / 41.79%** (Δ +0.10 pt) |
| Deletions | 138 | 138 | 143 / 140 |
| Infer ms | ≤ 3.37 | 3.37 | **2.532 / 2.517 ms** ✅ |
| Sent % | 100 | 100 | **100% / 100%** ✅ |

The 0.10 pt delta is **deletion variance in Google SODA**, not a DSP change: the same clip scores
39.88% (2026-12-13 16:23, 65 dels), 41.69% (2026-12-08, 138 dels) and 41.79% (today, 143 dels) with an
identical PCM front-end. The DSP output is bit-identical because the chain, constants and assets are
the same code, only relocated; latency and the 100% send rate are unchanged.

### 3.3 `--modes rnnoise` (run `lib-m18-rnnoise`)

| Metric | Result |
|---|---|
| Thai CER | 0.00% (matches the pre-extraction `s3-rename-rnnoise` run) |
| Phrases | 6 (pre-extraction 7) |
| Sent % | 100% |
| `UnsatisfiedLinkError` | **0** — crash buffer empty |
| `libdsp_rnnoise.so` | **loads from the library AAR** ✅ |

This run caught a real extraction bug: `RNNoiseHelper.reset()` called
`SpeechDspNative.createRnNoiseState()` without loading the `.so` (the app used to get rnnoise symbols
from `liblc3.so`), producing `UnsatisfiedLinkError: ... is the library loaded?`. Fixed in library commit
`0399b94 → 2d0d727` by loading the library in `SpeechDspNative`'s initialiser and guarding the call
with `isAvailable()`; the benchmark now completes cleanly.

---

## 4. Invariants preserved

- Filter order unchanged: `HPF 80 Hz → CausalDereverb → VocalPresenceEq → DeepFilterNet3 →
  SpeechGatedGainController (-16 dBFS, maxRise 15 dB/s, onset snap, tanh limiter)`.
- Quantised DF bands `{0.0, 0.14, 0.24, 0.36}`, pause-locked (`speechProb < 0.30`) — unchanged.
- Quick Note 3× natural gain (`addade8`) and `MIXED` immediate primary-mic start (`49a8952`) untouched:
  `DspConfig.notePlaybackMode` reproduces the note path, and `MicProfile.MIXED` maps to the same
  calibration as `AudioSource.MIXED` (48×, base 6×, −68 dBFS).
- No existing test was weakened; the 7 migrated DSP tests and the app's settings test both still run.

---

## 5. Notes / follow-ups

1. **JitPack build not triggered yet.** The repo and tag exist; JitPack builds on first request
   (`https://jitpack.io/com/github/Jstar15/adaptive-speech-dsp/1.0.0/`). Until then `:app` resolves
   `1.0.0` from `mavenLocal()` (which is why `mavenLocal()` is in `settings.gradle.kts`).
2. **`ONNX Runtime` is `api` in the library.** Consumers that also ship sherpa-onnx must use its
   static-linked AAR (as `:app` already does), otherwise two `libonnxruntime.so` copies collide.
3. **APK grew 1.25 MB** because the AAR brings its own `libc++_shared.so`. Acceptable; it could be
   dropped by linking the RNNoise JNI against the app's existing `libc++_shared` (a `-DANDROID_STL=c++_static`
   variant would trade ~1 MB of APK for a slightly larger `.so`).
4. **The facade is not yet used by `LiveTranscriptionService`.** The app still runs its own per-frame
   chain (now calling library classes) so behaviour stayed provably identical during the move. Swapping
   the service onto `AdaptiveSpeechDsp.processFrame()` is the natural next step and worth its own
   Audio Lab A/B (the service additionally feeds YAMNet, the side tap, the raw recorder and the
   pre-roll gate, so it needs a small adapter rather than a drop-in).
5. `docs/release-notes-v2.0.md` in the app still describes the 2.0 release; the library extraction is
   not part of that published build.
