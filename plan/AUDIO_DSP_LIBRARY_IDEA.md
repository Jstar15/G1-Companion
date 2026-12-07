# Idea / Plan: Standalone Neural Adaptive Audio DSP Library (`adaptive-speech-dsp`)

> **Status:** Concept / Future Idea Note  
> **Goal:** Extract the battle-tested `v3d` Neural Adaptive Audio DSP pipeline out of `G1-Companion` into a standalone, drop-in Android library (`.aar` / JitPack / Maven) so any developer can plug in a raw audio stream (Phone mic, Bluetooth headset, or smart glasses) and get clean, ASR-ready speech audio out — completely decoupled from G1 BLE or translation.

---

## 1. Why Package This as a Library?

Most open-source Android ASR projects (Whisper, Sherpa-ONNX / Zipformer, Android SpeechRecognizer, Vosk) feed raw microphone PCM straight into the recognizer and fall apart in noisy cafés, streets, reverb, or quiet Bluetooth/wearable mics.

Our `v3d` pipeline already solved this on real hardware (`< 3.5 ms/frame`, **+26.3% on hard stress**, **+22.3% on BT busy street**, clean-room bypass floor) with zero cloud calls. Packaging it as a clean stream-in → stream-out library lets any Android voice app drop it in with ~5 lines of Kotlin.

---

## 2. Target Public API (Simple Stream-In → Stream-Out)

```kotlin
val dsp = AdaptiveSpeechDsp(
    context = appContext,
    config = DspConfig(
        inputSampleRate = 48_000,           // or 16_000
        outputSampleRate = 16_000,          // ASR-ready PCM16
        micProfile = MicProfile.PHONE,      // PHONE | BLUETOOTH | WEARABLE_QUIET
        policyMode = PolicyMode.NEURAL_ONNX // NEURAL_ONNX (v3d) | RULES
    )
)

dsp.start()

// Feed raw PCM frames from AudioRecord, BLE LC3, or any custom stream:
val out: DspFrameResult = dsp.processFrame(rawPcmBytes)
// out.cleanPcm16k      -> ByteArray / ShortArray ready for Zipformer, Whisper, SODA, etc.
// out.isSpeechActive   -> Boolean (Silero VAD v5 + hangover)
// out.speechProb       -> Float (0f..1f)
// out.telemetry        -> DspTelemetry(rawDb, outDb, noiseFloorDb, yamnetScores, activeKnobs)

dsp.stop()
dsp.release()
```

### Optional Convenience Adapters
- **`AudioRecordStreamAdapter`**: Captures Android mic / Bluetooth SCO and pushes directly into `AdaptiveSpeechDsp` as a Kotlin `Flow<DspFrameResult>`.
- **`ParcelFileDescriptorPipe`**: Streams `cleanPcm16k` straight into Android 13+ `SpeechRecognizer` via `EXTRA_AUDIO_SOURCE`.
- **`UtteranceSegmenter`**: Optional Silero-gated pre-roll + hangover chunker emitting ready-to-decode `FloatArray` utterances (for Zipformer / Whisper offline models).

---

## 3. Clean Module Split (Decoupling from `G1-Companion`)

```
G1-Companion/
├── adaptive-speech-dsp/          # New Android Library module (com.android.library)
│   ├── src/main/
│   │   ├── assets/
│   │   │   ├── silero_vad.onnx
│   │   │   ├── yamnet.tflite
│   │   │   └── adaptive_audio_policy_v3d.onnx   (12.1 KB)
│   │   ├── cpp/                  # DeepFilterNet3 / RNNoise native JNI (arm64-v8a)
│   │   └── java/.../dsp/
│   │       ├── AdaptiveSpeechDsp.kt             # Public facade
│   │       ├── NeuralAdaptiveAudioEngine.kt     # 6-knob v3d ONNX policy
│   │       ├── AutoAudioEnvironmentEngine.kt    # Rule-based fallback
│   │       ├── SpeechGatedGainController.kt     # Fast speech-gated AGC + limiter
│   │       ├── CausalDereverbFilter.kt          # <0.3 ms causal dereverb
│   │       ├── VocalPresenceEqFilter.kt         # Music/café voice isolation EQ
│   │       ├── HighPassFilter.kt
│   │       ├── SileroVadHelper.kt
│   │       └── RawAudioSideTap.kt
│   └── src/test/                 # Pure-Kotlin DSP & policy unit tests
└── app/                          # G1-Companion depends on implementation(project(":adaptive-speech-dsp"))
```

---

## 4. Packaging & Distribution Plan (When Ready)

1. **Extract Module:** Move the pure audio classes + JNI + ONNX/TFLite assets into `:adaptive-speech-dsp` with zero dependencies on Compose, G1 BLE, or translation.
2. **Keep Native Libs Clean:** Support `arm64-v8a` (and optional `armeabi-v7a`) with clear `onnxruntime-android` `compileOnly` / `api` version guidance to avoid duplicate `libonnxruntime.so` conflicts when paired with `sherpa-onnx`.
3. **Publish via JitPack / GitHub Packages:** Tag releases so anyone can add `implementation("com.github.Jstar15:adaptive-speech-dsp:v1.0.0")`.
4. **Ship a Minimal Sample App + Benchmark Script:** Include a 50-line sample connecting `AudioRecord → AdaptiveSpeechDsp → Sherpa-ONNX / Android SpeechRecognizer` + the Audio Lab WAV-in/WAV-out test script so users can tune or verify on their own mics.
