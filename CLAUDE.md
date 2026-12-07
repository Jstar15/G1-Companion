# CLAUDE.md — G1-Companion Agent & Adaptive Audio Loop Guide

This file governs AI agent work in `G1-Companion`, with special focus on the **Autonomous Adaptive Audio Recursive Improvement Loop** (`audio-lab/`).

---

## 1. Project & Build Quick Reference

- **Stack**: Android (Kotlin, Jetpack Compose, Material 3, Gradle 8.10.2, `minSdk 28`, `targetSdk 35`), ONNX Runtime (`1.19.0`), TensorFlow Lite (YAMNet), ML Kit (`language-id`, `translate`), Nordic BLE.
- **Targeted Unit Tests (Windows PowerShell)**:
  ```powershell
  $env:ANDROID_HOME = "C:\Users\Jordan\AppData\Local\Android\Sdk"
  & "C:\Users\Jordan\.gradle\wrapper\dists\gradle-8.10.2-all\7iv73wktx1xtkvlq19urqw1wm\gradle-8.10.2\bin\gradle.bat" :app:testDebugUnitTest --tests "com.example.fahrplan.<package>.*" --console=plain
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
