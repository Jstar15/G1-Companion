# CLAUDE.md — G1-Companion Agent & Adaptive Audio Loop Guide

This file governs AI agent work in `G1-Companion`, with special focus on the **Autonomous Adaptive Audio Recursive Improvement Loop** (`audio-lab/`).

---

## 1. Project & Build Quick Reference

- **Stack**: Android (Kotlin, Jetpack Compose, Material 3, Gradle 8.10.2, `minSdk 28`, `targetSdk 35`), ONNX Runtime (`1.19.0`), TensorFlow Lite (YAMNet), ML Kit (`language-id`, `translate`), Nordic BLE.
- **Targeted Unit Tests (Windows PowerShell)**:
  ```powershell
  $env:ANDROID_HOME = "C:\Users\Jordan\AppData\Local\Android\Sdk"
  & "C:\Users\Jordan\.gradle\wrapper\dists\gradle-8.10.2-all\7iv73wktx1xtkvlq19urqw1wm\gradle-8.10.2\bin\gradle.bat" :app:testDebugUnitTest --tests "com.jstar.g1companion.<package>.*" --console=plain
  ```
- **Install Debug APK on Connected Phone**:
  ```powershell
  $env:ANDROID_HOME = "C:\Users\Jordan\AppData\Local\Android\Sdk"
  & "C:\Users\Jordan\.gradle\wrapper\dists\gradle-8.10.2-all\7iv73wktx1xtkvlq19urqw1wm\gradle-8.10.2\bin\gradle.bat" :app:installDebug --console=plain
  ```
- **Target Language & Priority**: Thai (`th`) live transcription first, optimizing primarily for **Native Android `SpeechRecognizer`** (via Android 13+ `EXTRA_AUDIO_SOURCE` PCM piping).
- **Mic Priority Order**:
  1. **Phone** (digital baseline via `EXTRA_AUDIO_SOURCE`)
  2. **Bluetooth** (best real-world external mic — primary daily driver)
  3. **G1 Glasses** (weakest LC3 mic, `-58 dBFS` floor — hardest case, tuned third)

---

## 2. Adaptive Audio Lab (`audio-lab/`) Architecture

| File | Purpose |
|---|---|
| `audio-lab/.venv/python.exe` | Isolated Python 3.11 env (`numpy`, `scipy`, `onnx`, `onnxruntime`, `faster-whisper`, CPU `torch`) |
| `audio-lab/build_baseline_dataset.py` | Downloads & stitches multi-environment Thai MP4/WAV benchmarks (`--set 1` and `--set 2`) |
| `audio-lab/prepare_speech_dataset.py` | Runs Whisper VAD-trimming to strip long silences & produce gold Thai transcripts |
| `audio-lab/build_training_corpus.py` | Downloads clean Thai speakers (male/female) + 3 real noise beds (`street`, `cafe`, `music`) |
| `audio-lab/dsp_core.py` | Bit-exact Python mirror of `deepfilter_v3.onnx`, HPF, `SpeechGatedGainController`, `SileroVadOnnx`, causal 100ms feature extractor, and 400ms pre-roll speech gate |
| `audio-lab/train_silero_policy.py` | Synthetic SNR oracle search (cached), PyTorch MLP trainer (`adaptive_audio_policy.onnx`), and closed-loop benchmark on real Sets 1 & 2 |
| `audio-lab/monitor.py` | Low-token (~8 line) progress & status monitor reading `audio-lab/logs/status.json` + `runs.jsonl` |
| `audio-lab/MEMORY.md` | Living ledger of champion metrics, proven wins, dead ends, and untested hypotheses |

### Data & Media Guardrails
- `audio-lab/data/`, `audio-lab/.venv/`, and `audio-lab/__pycache__/` are gitignored — never commit large MP4/WAV media.
- **Never leak Held-Out Set 2 (`baseline_thai_mix_2`) into training.** Set 2 is strictly for out-of-sample evaluation.
- **Hardware Reality**: This PC has an AMD Radeon RX 5600 XT (no CUDA). `faster-whisper` runs on CPU INT8; always reuse `audio-lab/logs/silero_oracle_cache.npz` when iterating on the MLP/features so training takes `<5s` instead of re-running the 30-minute oracle sweep.

---

## 3. Recursive Self-Improvement Loop Protocol

Every autonomous optimization iteration MUST follow this exact cycle:

1. **Orient (Low-Token)**:
   - Read `audio-lab/MEMORY.md`, the last 5 lines of `audio-lab/logs/experiments.jsonl`, and `audio-lab/logs/diagnostics.json`.
   - Never dump full stdout logs when `python audio-lab/monitor.py` or `diagnostics.json` suffices.
2. **Diagnose Before Editing**:
   - Inspect `cer_by_env` (`quiet`, `drama_music`, `busy_street`, `cafe`), error split (`deletions` vs `insertions` vs `substitutions`), `worst_utterances`, and `action_stats`:
     - **High Deletions** → over-filtering (`DeepFilter` too strong) or speech gate clipping (`open_thresh` too high / pre-roll too short).
     - **High Insertions** → speech gate leaking background chatter/music (`open_thresh` too low) or AGC pumping noise.
     - **High Substitutions** → clipping (`limiter_hits > 0`) or denoiser phase distortion.
     - **Low Action Std across envs** → policy mode collapse.
3. **One Surgical Hypothesis Per Run**:
   - Change **one** clear thing (a feature, loss weight, gate threshold, pre-roll length, or DSP knob) so attribution is unambiguous.
4. **Train & Benchmark Closed-Loop**:
   - Run the trainer + closed-loop eval (where the model's outputs at `t` feed back into audio at `t+1` — **strictly causal, zero future peeking**).
   - Measure **Thai CER (%)** (character error rate — Thai has no spaces), **Audio Sent to ASR (%)** (cost savings), and **ONNX Latency (ms/frame)**.
5. **Version-Control Checkpoint & Keep/Discard Gate**:
   - **KEEP** ONLY if held-out Set 2 Thai CER improves (or stays within `±0.5%` while cutting `Audio Sent %` by `≥5%`), AND latency stays `<0.5 ms/frame`.
     - Commit the code + exported `adaptive_audio_policy.onnx` with exact benchmark deltas in the commit message (e.g. `exp(audio-lab): v2 crest+ema | Set2 CER 21.4%->18.2% | sent 64%`).
     - Update the Champion table & **What Works** in `audio-lab/MEMORY.md`.
   - **DISCARD** if held-out Set 2 CER regresses or shows no real gain:
     - Revert code changes (`git checkout -- ...`) so the repo stays at the last proven champion.
     - Append the failed run to `audio-lab/logs/experiments.jsonl` AND log the lesson in **What Didn't Work** in `audio-lab/MEMORY.md` so no future loop repeats it.

---

## 4. Real-Time & Safety Constraints (Non-Negotiable)

- **Strictly Causal**: Features at time `t` may only use audio `<= t`.
- **Latency Budget**: Policy ONNX inference must stay `<0.5 ms` per 100ms frame (`<0.5%` CPU on Pixel 7).
- **Zero Chopped Word-Starts**: Any speech gate MUST use a lookback pre-roll ring buffer (`300–400 ms`) + hangover tail (`400–600 ms`).
- **Hard Safety Bounds**: `SpeechGatedGainController`'s tanh soft-knee limiter (`-2 dBFS`) and `MicCalibration` min/max gain caps remain enforced outside the neural net.

---

## 5. Benchmark Modes & Measurement Traps (learned the hard way)

### `--modes` selects the ENGINE, not just the DSP

| `--modes` value | Engine under test |
|---|---|
| `onnx` | **Native Android SODA** (`SpeechRecognizer`) with the neural DSP front-end |
| `zipformer_onnx` | **Offline Zipformer** (`SherpaZipformerThaiTranscriber`) |
| `cloud_onnx` | Cloud Whisper |
| `raw` / `rules` / `agc_only` / `rnnoise` | Same engine, different front-end |

**Rule: A/B a change only on the engine that implements it.** A feature inside
`SherpaZipformerThaiTranscriber` is invisible to `--modes onnx` — the benchmark will report identical
rows and look like "no effect" when in fact nothing was exercised. This bit us on 2026-12-08: the
utterance trust gate A/B was run with `--modes onnx` and produced byte-identical results, which was
the tell. The gate only exists on the Zipformer path (`--modes zipformer_onnx`).

Rule of thumb: if two configurations produce *exactly* identical numbers, the change was not loaded.

### Device A/B protocol

1. Build one APK where the only difference is the knob under test (e.g. gate threshold `0.0` vs live
   value), nothing else.
2. Run both on the same clip with distinct `--run-id`s.
3. Compare `S/D/I` from `logs/phone_experiments.jsonl`, not just CER — insertions and deletions move
   in opposite directions and CER alone hides which happened.
4. Zipformer runs are ~35 s/clip; budget for it.

### The PC mirror is not the device (BUG-1b)

`pc_sweep_hard_stress.to_16k_agc()` still encodes **pre-`c0ffa49`** gain staging — `gate_db=-54`,
`max_g=12`, `max_rise=2.5 dB/s`, and **no onset snap** — while the device runs `-64` / `64×` /
`15 dB/s` with a speech-gated snap. Consequences:

- Absolute PC accuracy is wrong in the quiet corridor (−52…−64 dBFS), and quiet clips can freeze.
- **Features differ**: `silero_mean`, `crest_db`, `rms_db` computed on mirrored audio do not match
  what the phone sees, so a model trained on PC features does not transfer.
  Evidence: trust gate scored **+4.05 points** on the PC suite and **−13.5** on device; it also never
  fired on the clip it was built for. Do not "fix" the constants alone — 64× without the snap
  amplifies the noise floor into the limiter (measured: `distant_soft` 67.61 → 62.91). Port the whole
  controller (snap + `SNAP_SPEECH_CONFIDENCE` gate + 3.5 dB deadband) as one unit.

**Therefore: a PC-only win is a hypothesis, not a result.** The phone is the verdict.

### Scoring invariants for the PC suite

Never compare generations without all four:

1. **Segment like the device** — 250 ms pre-roll, 350 ms hangover, 450 ms min, 10 000 ms max, RMS 0.004.
2. **Quantise knobs** to the device's discrete bands (df `0/0.14/0.24/0.36`, dr `0/0.30/0.45/0.80`,
   eq `0/0.45/0.55`, tgt `−16`). Scoring raw continuous means is invalid — a 0.0009 difference in `dr`
   flips a clip from 18% to 37%.
3. **YAMNet priors per environment** — a zero vector is out-of-distribution input.
4. **Same clip set** every time; anchors are cached in `logs/suite/anchor_cache.json`.
