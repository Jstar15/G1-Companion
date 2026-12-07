# Audio Lab Living Memory (`MEMORY.md`)

Persistent knowledge base for the **G1-Companion Adaptive Audio Recursive Improvement Loop**.
Update this file at the end of every KEEP or DISCARD experiment so future agents build on proven evidence and never repeat dead ends.

---

## 1. Current Champion Benchmarks

> *Updated after each kept checkpoint. Set 2 (`baseline_thai_mix_2`) is strictly held-out (never trained on).*

| Version | Git Commit | Model / Change | Pixel 7 Set 1 CER (`Sub/Del/Ins`) | Audio Sent % | On-Device Latency | Status |
|---|---|---|---|---|---|---|
| `v0-raw` | — | Raw unprocessed audio (`EXTRA_AUDIO_SOURCE` -> SODA `th-TH`) | **39.25%** (`151/97/24`) | 100.0% | 0.00 ms | **Current Pixel 7 Champion** |
| `v0-rules` | — | Hand-tuned `HPF` + `DF=0.33` + `SpeechGatedAGC` | 42.28% (`108/154/31`) | 100.0% | 0.00 ms | Baseline App |
| `v1-silero` | *working tree* | Silero VAD v5 + Causal MLP (`17→32→16→4`) + hard-zero PreRoll Gate | 65.08% (`67/370/14`) | 73.2% | 2.53 ms / 100ms | **Diagnostic gold**: Sub `-56%`, Ins `-42%`, Cafe `279%→96%`, but hard-zero gate caused `Del=370` |
| `v1.1-soda-fair` | *working tree* | Studio Set 1 (`-16 dBFS`): No hard-zero gate on SODA, `DF <= 0.35` | **38.96%** (`128/116/26`) vs RAW `38.96%` (`151/95/24`) | 100.0% | 2.50 ms / 100ms | Beats RULES (`42.28%`) by `-3.32%`, ties RAW on studio-loud audio |
| `v1.2-realmic-ablation` | `c3c16e5` | Real Pixel 7 Mic Set 1 (`-39.1 dBFS`): 5-way (`raw` 69.7%, `rules` 73.2%, `agc_only` 74.2%, `rnnoise` 76.6%, `onnx` 78.8%) | `raw` 69.70% (426 Del) vs `onnx` 78.79% (492 Del) | 100.0% | 2.75 ms / 100ms | **Root causes found**: (1) Silero VAD `preGain=1.0` blind on `-43.5 dBFS` speech froze AGC; (2) `maxRiseDbPerSec=2.5` too slow after loud music; (3) RNNoise crashed `busy_street` (`25.4%->10.4%`) |
| `v2.4-speech-locked` | *KEEP checkpoint* | 20-feat SODA ONNX + **Speech-Locked DF** (update only on pauses from 2s EMA) + SODA sentence-commit fix | **Set 3: 50.37%** (vs RAW 48.67%, RULES 52.60%) \| **Real Set 1: 34.34%** (vs RAW 34.78%, RULES 33.19%) | 100.0% | ~2.5 ms / 100ms | **KEEP (New ONNX Champion)**: `music_dialogue` jumped `32.8%->42.5%` (+14.1% vs RAW), `drama_music` `22.2%` (vs RAW/RULES 0%), `cafe_crowd` `37.7%` (beats RULES 36.5%) |

---

## 2. What Works (Proven Findings)

- **Thai CER over WER**: Thai has no word spaces; Character Error Rate (with spaces/punctuation stripped) is the reliable accuracy metric.
- **Silero VAD v5 ONNX (`silero_vad.onnx`, 2.2 MB)**: Battle-tested multilingual speech/music separator (`512`-sample chunks + `64`-sample context at 16 kHz); far more reliable than hand-rolled spectral VAD for rejecting Thai music/singing.
- **400ms Pre-Roll Ring Buffer + 500ms Hangover Tail**: Prevents chopping off the first syllable when the speech gate opens and avoids mid-phrase cutoffs.
- **Synthetic Clean-Speech + Real Noise Mixing**: Mixing clean male/female Thai speakers with real Bangkok street, café chatter, and acoustic/drama BGM beds yields exact ground-truth Thai transcripts and exact SNR labels without leaking real-world Sets 1 & 2.
- **VAD-Trimming Test Benchmarks**: Stripping dead air (>1.8s non-speech) cut Set 1 (`144.7s → 117.7s`) and Set 2 (`144.7s → 100.3s`), saving ~25% eval time per pass.
- **`yt-dlp` on Windows**: Requires `--js-runtimes node` for YouTube extraction; `ffmpeg drawtext` on Windows requires explicit `fontfile='C\:/Windows/Fonts/arial.ttf'`.
- **Oracle Caching**: Caching oracle labels to `audio-lab/logs/silero_oracle_cache.npz` cuts subsequent MLP iterations from ~30 min to `<5s` on CPU.

---

## 3. What Didn't Work / Known Pitfalls

- **YouTube Auto-Captions as Ground Truth**: Often missing on Thai drama clips (`0` cues on `NBdSx8mMh3Y`, `PtbVpbjjfyE`) and noisy/duplicated on vlogs. Always generate gold Thai transcripts with `faster-whisper` (`small`, INT8) on clean audio.
- **Blindly Stacking `DeepFilterNet + RNNoise`**: Known to cause consonant smearing / phase distortion on speech ASR; must be empirically tested per environment before enabling together.
- **Speaker-to-Mic Training Loops**: Slow (1× real-time) and contaminated by room echo. Use digital `EXTRA_AUDIO_SOURCE` PCM piping for repeatable Phone benchmarks, and only use PC speaker playback once per device to capture real raw Bluetooth / G1 mic recordings via `rawWavRecorder`.
- **AMD RX 5600 XT + `faster-whisper`**: CTranslate2 requires NVIDIA CUDA; run `faster-whisper` on CPU INT8 (`device="cpu", compute_type="int8"`).
- **Hard-Zeroing `EXTRA_AUDIO_SOURCE` Pipe Breaks Google SODA Endpointing**: Sending digital zeros when Silero VAD closes triggered 15+ premature `onEndOfSpeech`/`onBeginningOfSpeech` resets in 2 minutes, jumping deletions from `97 -> 370` on Pixel 7 even while substitutions dropped `151 -> 67` (`-56%`). For Native Android SODA, keep continuous audio flowing (or soft-attenuate `-12 dB` instead of hard zeros); reserve hard frame-skipping exclusively for Cloud Whisper WebSockets.
- **SODA `AMBIENT_CONTINUOUS` / `DICTATION_MODE` Empty `onResults` & Mid-Session Sentence Overwrites**: Pixel 7 offline `th-TH` SODA streams all text through `onPartialResults` and starts a brand-new partial string after every internal ~0.6s pause without calling `onResults()`, silently overwriting earlier sentences! `NativeSpeechTranscriber` now commits `prev` via `onFinalPhrase` whenever `onPartialResults` jumps to an unrelated utterance, AND flushes `_partialTranscript` on empty `onResults`.

---

## 4. Prioritized Experiment Backlog (Next Loops)

1. **Diagnostics Instrumentation (`diagnostics.json` + `experiments.jsonl`)**: Add per-environment CER, `deletions/insertions/substitutions` breakdown, worst-5 utterance diffs, and per-env policy `action_stats` to `train_silero_policy.py`.
2. **v2 Features**: Add **Peak Crest Factor** (`peakDb - rmsDb`) + **1-second EMA** (`emaRmsDb`, `emaSileroProb`) to eliminate transient spikes and improve music vs. speech separation.
3. **v2 Outputs**: Add **Adaptive Silero Gate Threshold** (`0.30..0.65`) and **Dynamic Flush Delay** (`debounceDelayMs`) so quiet rooms catch whispers while loud cafés block chatter.
4. **YAMNet Features**: Feed `yamnetMusicProb` & `yamnetNoiseProb` (already running in Android `RawAudioSideTap`) into the policy net.
5. **Pixel 7 Native Android Benchmark Harness**: Segregated Dev-Mode/ADB WAV injector piping trimmed Sets 1 & 2 directly into `LiveTranscriptionService` → `NativeSpeechTranscriber` (`EXTRA_AUDIO_SOURCE`) to optimize against **real Native Android Thai CER**.
6. **Real Bluetooth & G1 Calibration**: Play trimmed Set 1 via PC speaker once while recording raw Bluetooth & G1 audio via `rawWavRecorder`, then fine-tune the `[bluetooth, g1]` mic profiles.
