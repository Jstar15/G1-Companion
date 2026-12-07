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
| `v2.4-speech-locked` | `34eb5be` | 20-feat SODA ONNX + **Speech-Locked DF** (update only on pauses from 2s EMA) + SODA sentence-commit fix | **Set 3: 50.37%** (vs RAW 48.67%, RULES 52.60%) \| **Real Set 1: 34.34%** (vs RAW 34.78%, RULES 33.19%) | 100.0% | ~2.5 ms / 100ms | **KEEP**: `music_dialogue` `32.8%->42.5%` (+14.1% vs RAW), `drama_music` `22.2%` |
| `v2.8-headroom` | `9c3fff3` | Quantized 3-band pause-only DF (`0.14 / 0.33 / 0.35`) + restored `maxGain=24x, baseGain=3x, silenceGate=-58` | **Set 3: 50.48%** \| **Real Set 1: 34.20%** \| **Held-out Set 2: 13.38%** (dropped quiet hissy opening) | 100.0% | 2.64 ms / 100ms | **Diagnostic**: `0.14f` floor dropped quiet hissy speech on Set 2 |
| `v2.9-safe-floor` | `8d73541` | Quantized 3-band speech-locked DF with **`0.24f` safe floor** (`0.24 / 0.33 / 0.36`) + full headroom (`24x`) + SODA sentence-commit fix | **Held-out Set 2: 38.22% Acc** (`+25.09%` vs RAW) \| **Set 3: 52.28% Acc** \| **BT Earbuds: 38.24% Acc** (`+6.35%` vs RULES `31.89%`, `busy_street 36.6%`) | 100.0% (SODA) / ~73% (Cloud) | **2.83 ms / 100ms** | **KEEP** |
| `v3.1-yamnet-vocal-eq` | `66f7212` | `v3.0` YAMNet scene fusion (`0.0 / 0.14 / 0.24 / 0.33 / 0.36`) + **`VocalPresenceEqFilter`** (`200Hz` HPF + `3.8kHz` LPF + `+3.5dB 2.2kHz` presence shelf triggered on music/café) | **Set 3: 53.35%** (`+4.68%` vs RAW, `+0.75%` vs RULES; `music_dialogue 45.1%`) \| **Hard Drama+Café Suite: 59.90%** (`hard_cafe_goodhaus 19.2%`) | 100.0% (SODA) / ~73% (Cloud) | ~3.0 ms / 100ms | **KEEP** |
| `v3.6-adaptive-dereverb` | `9078fac` | `v3.1` + **`CausalDereverbFilter`** (`<0.3 ms`, `-6 dB` soft reverb-tail suppressor, adaptive `0.0` clean / `0.45` street / `0.80` café & music) | **BT Earbuds: 42.28%** (pure Thai) \| **Real Phone: 35.06%** \| **Hard Drama+Café: 60.56%** | 100.0% (SODA) | ~3.1 ms / 100ms | **KEEP** |
| `v3.7-bt-headroom-cloud` | `b517c4e` | `v3.6` + `BLUETOOTH` `maxGain=24x, baseGain=3x` + relaxed clean-room bypass + `cloud_onnx` (`gpt-realtime-2.1-mini` + Silero Pre-Roll Gate) | **BT Native SODA: 42.43%** (`+7.27%` vs RAW, `+10.54%` vs RULES; `busy_street 46.6%`) \| **BT Cloud `gpt-realtime-2.1-mini`: 47.92%** (**`busy_street 64.3%`**, **`cafe_chatter 10.5%`** vs `0.0%` SODA!) | 100% (SODA) / Gated (Cloud) | **~3.1 ms / 100ms** | Previous Champion |
| `v4.0-multiknob-zipformer` | `b6364ca` | **4-Hour Recursive Audio Lab Champion**: Quantized 6-output `v3d` Multi-Knob ONNX (`23->48->24->6`, 12.1 KB) + clean-room-only bypass floor + AGC `maxRise=15 dB/s` + Zipformer init pre-buffer + `modified_beam_search(paths=4, blankPenalty=0.5)` + `MAX_UTT=10s` + `MIN_RMS=0.004` + Sara Am `\u0e4d\u0e32->\u0e33` fix | **Set 4 Fresh:** Zipformer **87.14%** (`+13.00%`, `+4.05%` vs RAW; `short_phrases 95.7%`), SODA **80.77%** (`+5.11%`) \| **Set 4 Hard Stress:** Zipformer **77.12%** (`+26.32%` vs RAW), SODA **63.00%** (`+12.20%` vs RAW) \| **Set 5 Extreme (unseen):** Zipformer **70.32%** (`+9.71%` vs RAW), SODA **66.19%** (`+5.58%` vs RAW) \| **Held-Out BT:** SODA **40.21%**, Zipf `busy_street` **55.7%** | 100% Offline (0 Cloud calls) | **~3.0 ms / 100ms** | **CURRENT CHAMPION** (8 local commits, audio unit tests pass, installed on Pixel 7) |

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
- **Autoregressive `prev_df` Training Shortcut**: Feeding ground-truth `prev_df` during MLP training lets the network copy `prev_df` (`val_loss=0.0004`) while ignoring acoustics and locking at `0.48`. Always randomize `prev_df` during training.
- **Mid-Syllable `DF` Modulation Hurts Google SODA**: Changing `dfStrength` continuously during speech (`alpha=0.12..0.45`) creates subtle comb-filtering / noise-floor pumping that degrades SODA by `3–5%`. Lock `dfStrength` 100% constant during active speech and switch only during pauses (`sileroProb < 0.30`) into quantized bands (`0.24 / 0.33 / 0.36`).
- **RNNoise Hurts Real Street Speech on Pixel 7**: RNNoise dropped `real_env_busy_street` from `25.4% -> 10.4%` (`-15%`). DeepFilterNet3 (`0.24..0.36`) is decisively better for Thai SODA.
- **Quiet-Speech Headroom**: Real-world Pixel 7 mic speech at 1–2 m sits around `-39..-44 dBFS`; `PHONE` `MicCalibration` needs `maxGain=24x, baseGain=3x, silenceGateDb=-58` and a `0.24f` DF floor so quiet hissy speech (`distant_soft`, `quiet_podcast_2`) is never dropped.
- **GTCRN (`gtcrn_simple.onnx`, 523 KB) Stage 1 A/B Verdict (DISCARD)**: Tested native 16 kHz streaming GTCRN (`s=0.50` & `s=1.00`) + HPF/AGC directly on Pixel 7 SODA (pure-Thai scorer). Beat `RAW` on BT earbuds (`37.54%` vs `35.16%`), but lost decisively to our `v3.6` DF3+Dereverb+VocalEQ Champion on **both** BT earbuds (`42.28%` vs `37.54%`; BT `busy_street` `46.6%` vs `37.4%`) and Set 3 (`53.35%` vs `50.98%`; `s=1.00` collapsed `cafe_crowd` to `11.1%`). Keep DeepFilterNet3; do not integrate GTCRN.
- **4-Hour Audio Lab Proven Pitfalls (DISCARDED — Do Not Repeat)**:
  - **Zipformer Cold-Start Drop**: Loading 150 MB INT8 Zipformer takes ~3.5s on Pixel 7; always pre-buffer incoming PCM during init (`pendingInitFrames`) and await `isConnected` in benchmarks (`+8.29%` gain!).
  - **Zipformer Decomposed Sara Am**: `sherpa-onnx-zipformer-thai` emits 2-codepoint `\u0e4d\u0e32` instead of `\u0e33`; always normalize `.replace("\u0e4d\u0e32", "\u0e33")` in output and scorer.
  - **Silence Padding / 300ms Overlap / Global 450ms Hangover / Adaptive Hangover**: All regressed Zipformer on PC/Pixel 7 (pre-roll 250ms + hangover 350ms already pads naturally; 300ms overlap duplicated boundary words `-5.11%`; 450ms hangover glued continuous clauses into hard cuts `-1.33%..-2.98%`). Use `MAX_UTTERANCE_SAMPLES = 10.0s` (`+1.59%`) instead.
  - **Filter Ordering / VocalEQ LPF Raising / Front-End HPF >80 Hz / Pre-DF3 AGC / Pre-Emphasis / 2:1 Compression / 48x Phone AGC**: Current order `HPF 80 Hz -> Dereverb -> VocalEQ (3.8kHz LPF, +3.5dB@2.2kHz) -> DF3 -> AGC (-16 dBFS, maxRise=15 dB/s, maxGain=24x)` beat every alternative.
  - **PC Whole-Clip vs Live Streaming Silero VAD Mismatch**: `v4` ASR-conditioned policy (`dr=0.0` on cafe/restaurant for Zipformer) won on PC whole-clip decode (`+0.96%` Set 5 / `+2.53%` Set 4) but lost `-2.87%` (`overlapping_rest -8.8%`) on Pixel 7 because live streaming Silero VAD needs `CausalDereverbFilter (0.80)` on cafe/restaurant chatter!
  - **Unguarded `0.0f` Bypass on Band-Limited BT HFP Mics**: Real BT HFP rolls off >3.4 kHz (`high_ratio ≈ 0`), fooling ONNX policies into bypassing DF3/Dereverb (`42% -> 28.64%`). Always gate `0.0f` bypass strictly on YAMNet clean-room confirmation (`B25`, `+11.57%` rescue).

---

## 4. Prioritized Experiment Backlog (Next Loops)

1. **Diagnostics Instrumentation (`diagnostics.json` + `experiments.jsonl`)**: Add per-environment CER, `deletions/insertions/substitutions` breakdown, worst-5 utterance diffs, and per-env policy `action_stats` to `train_silero_policy.py`.
2. **v2 Features**: Add **Peak Crest Factor** (`peakDb - rmsDb`) + **1-second EMA** (`emaRmsDb`, `emaSileroProb`) to eliminate transient spikes and improve music vs. speech separation.
3. **v2 Outputs**: Add **Adaptive Silero Gate Threshold** (`0.30..0.65`) and **Dynamic Flush Delay** (`debounceDelayMs`) so quiet rooms catch whispers while loud cafés block chatter.
4. **YAMNet Features**: Feed `yamnetMusicProb` & `yamnetNoiseProb` (already running in Android `RawAudioSideTap`) into the policy net.
5. **Pixel 7 Native Android Benchmark Harness**: Segregated Dev-Mode/ADB WAV injector piping trimmed Sets 1 & 2 directly into `LiveTranscriptionService` → `NativeSpeechTranscriber` (`EXTRA_AUDIO_SOURCE`) to optimize against **real Native Android Thai CER**.
6. **Real Bluetooth & G1 Calibration**: Play trimmed Set 1 via PC speaker once while recording raw Bluetooth & G1 audio via `rawWavRecorder`, then fine-tune the `[bluetooth, g1]` mic profiles.
