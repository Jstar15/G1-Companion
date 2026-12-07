# Adaptive Audio ML & Self-Recursive Learning Loop Plan

Master plan and TODO checklist for replacing hand-tuned adaptive audio heuristics in `G1-Companion` with a **fast, strictly causal, empirically trained ONNX policy + Silero VAD v5 speech gate**, driven by a **low-token self-recursive improvement loop**.

---

## 1. End-to-End Target Architecture

```text
Raw PCM (48kHz / 16kHz)
  │
  ├──► Silero VAD v5 ONNX (2.2 MB, <0.5 ms/32ms) ──► silero_speech_prob
  ├──► Fast 100ms Causal Features (<0.1 ms)      ──► RMS, noiseFloor, SNR, bands, flatness, ZCR, crest, 1s EMA
  ├──► Closed-Loop Self-Feedback                 ──► postFilterDropDb, limiterHitRate, prev actions
  ├──► YAMNet Side-Tap (~750ms, optional)        ──► musicProb, noiseProb
  └──► Mic Identity One-Hot                      ──► [phone, bluetooth, g1]
          │
          ▼
  AdaptiveAudioPolicyNet (ONNX, ~10 KB, <0.1 ms @ 10 Hz)
          │
          ├──► deepFilterStrength (0..1, slew-rate smoothed)
          ├──► highPassOn (0/1) & rnNoiseOn (0/1, empirically gated)
          ├──► targetGainDb (fed into SpeechGatedGainController + -2 dBFS tanh safety limiter)
          ├──► adaptiveVadThreshold (0.30..0.65) + flushDelayMs (550..1250ms)
          └──► clarityScore (0..1, telemetry & HUD confidence)
                  │
                  ▼
  400ms Pre-Roll Ring Buffer + 500ms Hangover Speech Gate
          │
          └──► Only clean speech chunks forwarded to Native Android / Cloud ASR
               (zero chopped word-starts + major API cost reduction)
```

---

## 2. Master Roadmap & TODO Checklist

### Phase 1 — Datasets & Offline Audio Lab (PC)
- [x] Build real-world multi-environment Thai benchmarks (`baseline_thai_mix.mp4` Set 1 + `baseline_thai_mix_2.mp4` Set 2) across 4 environments: `quiet`, `drama_music`, `busy_street`, `cafe_chatter`.
- [x] VAD-trim long non-speech dead air from Sets 1 & 2 (`144.7s → 117.7s` and `144.7s → 100.3s`) + generate gold Thai transcripts.
- [x] Download official **Silero VAD v5 ONNX** (`audio-lab/models/silero_vad.onnx`, 2.2 MB).
- [x] Collect clean male/female Thai speech corpus (`14` dense utterances) + 3 real background beds (`street`, `cafe`, `music`).
- [x] Build bit-exact Python DSP mirror (`dsp_core.py`), low-token monitor (`monitor.py`), 4-environment diagnostics (`eval_diagnostics.py`), `CLAUDE.md`, and `audio-lab/MEMORY.md`.
- [ ] Complete `v1-silero` baseline run (`train_silero_policy.py`), populate `silero_oracle_cache.npz`, and run `eval_diagnostics.py` to log `v1` baseline metrics in `audio-lab/MEMORY.md`.

### Phase 2 — Low-Token Self-Recursive Model Improvement (PC, `<5s` per MLP iteration)
- [ ] **Exp v2 (Fast Acoustic Features)**: Add **Peak Crest Factor** (`peakDb - rmsDb`) + **1s EMA** (`emaRmsDb`, `emaSileroProb`) so transient clinks/door slams never pump filters.
- [ ] **Exp v3 (Adaptive Speech Gate)**: Add `adaptiveVadThreshold (0.30..0.65)` output so quiet rooms catch whispers while loud cafés reject background chatter.
- [ ] **Exp v4 (YAMNet Integration)**: Feed `yamnetMusicProb` & `yamnetNoiseProb` into the policy net to sharpen music vs. street noise decisions.
- [ ] **Exp v5 (Denoiser Ablation)**: Empirically test `DF-only` vs `DF + HPF` vs `RNNoise-only` vs `DF + RNNoise` per environment (especially `drama_music` and `busy_street`) — keep only what lowers Thai CER.
- [ ] **Exp v6 (Slew-Rate & Pre-Roll Sweep)**: Sweep pre-roll (`250ms, 350ms, 450ms`), hangover (`350ms, 500ms, 700ms`), and DF smoothing alpha to minimize `deletions` (word-start clips) and `Audio Sent %` simultaneously.
- [ ] **Exp v7 (Compact GRU vs MLP)**: Test a 1-layer tiny GRU (`hidden=20`, ~15 KB ONNX) vs stateless MLP with previous-action recurrence to see if learned temporal state beats manual EMA on sudden environment transitions.

### Phase 3 — Real Native Android Benchmark on Pixel 7 (Eliminating Whisper Proxy Mismatch)
- [ ] Build a **Developer-Mode-only Visual Audio Benchmark Screen** in `G1-Companion` (hidden completely when Developer Mode is OFF) that injects `trimmed_set1_train.wav` / `trimmed_set2_val.wav` directly into `LiveTranscriptionService` → `NativeSpeechTranscriber` via `EXTRA_AUDIO_SOURCE` (zero speaker/mic echo, 100% repeatable).
- [ ] Wire **ADB Broadcast Control Intents** (active in Developer Mode only) + a reusable **`audio-lab/run_phone_benchmark.py`** CLI script:
  - Agent/user runs one command → phone launches the live visual Benchmark UI so Jordan can watch waveform, Silero VAD gate, live ONNX DF/HPF/Gain telemetry, and real-time Thai transcription vs. expected text!
  - Script pulls back a compact `phone_benchmark_result.json` (Thai CER, per-env CER, `sub/del/ins`, `Audio Sent %`, and utterance-to-first-text latency) — **minimal token usage, zero fragile coordinate tapping**.
- [ ] Measure **real Native Android Thai CER + latency** on Pixel 7 across all 4 environments:
  - Raw unprocessed
  - Current hand-tuned rules
  - Champion ONNX Policy + Silero Pre-Roll Gate
- [ ] Re-calibrate gate thresholds, gain targets, and HPF/DF curves specifically for **Native Android `SpeechRecognizer`** (which is stricter on music/gain than Whisper).

### Phase 4 — Real Bluetooth & G1 Hardware Calibration
- [ ] **Bluetooth (Priority #2 — primary external mic)**: Play `trimmed_set1_train.wav` from PC speaker at controlled volume once while recording raw BT mic input via `rawWavRecorder`; fine-tune `[bluetooth]` profile & verify CER drop.
- [ ] **G1 Glasses (Priority #3 — weakest LC3 mic)**: Repeat one-shot PC speaker capture through G1 glasses via `rawWavRecorder`; fine-tune `[g1]` profile (`-58 dBFS` floor + LC3 artifacts).

### Phase 5 — Production App Integration (`G1-Companion`)
- [ ] Add a clean **ON/OFF toggle** in Settings (e.g. `Neural Adaptive Audio (ONNX)` under Auto-Adaptive Audio) with instant fallback to the existing `AutoAudioEnvironmentEngine` rules if toggled OFF or if ONNX throws / emits `NaN`.
- [ ] Bundle `silero_vad.onnx` + champion `adaptive_audio_policy.onnx` in `app/src/main/assets/`.
- [ ] Implement Kotlin `CausalAudioFeatureExtractor.kt` (100ms frame features matching `dsp_core.py` bit-for-bit, unit-tested against Python reference vectors).
- [ ] Implement `PreRollSpeechGate.kt` (400ms ring buffer + 500ms hangover) wired ahead of `NativeSpeechTranscriber` and `CloudWhisperTranscriber`.
- [ ] Coordinate `hardwareNSEnabled` / `hardwareAGCEnabled` automatically when Auto-Adapt is ON so Android OS DSP doesn't double-process against DeepFilterNet + `SpeechGatedGainController`.
- [ ] Wire dynamic `debounceDelayMs` into `TranscriptProcessor` and expose `clarityScore` + `speechGateActive` on `AutoAudioTelemetryCard`.

---

## 4. Real-World Android & Audio Guardrails (Trip-Up Prevention)

1. **Silero VAD Input Level Ordering**: Silero VAD v5 expects normal speech loudness (`-30` to `-10 dBFS`). Apply per-mic base calibration gain (e.g. `18x` on G1 `-58 dBFS` raw audio) *before* Silero VAD so quiet G1 speech is never missed.
2. **`EXTRA_AUDIO_SOURCE` Pipe Silence Behavior**: Never stall writes to `NativeSpeechTranscriber`'s `ParcelFileDescriptor` pipe when the speech gate closes (Android's `SpeechRecognizer` will hang or error). Feed **clean digital zeros (silence)** during closed-gate frames to keep the recognizer alive while eliminating music/noise hallucinations; for **Cloud Whisper**, skip sending WebSocket frames entirely to save API costs.
3. **Android `SpeechRecognizer` Auto-Restart & Wake-Lock**: During multi-minute automated benchmarks, handle `SpeechRecognizer`'s natural silence/60s restarts cleanly (concatenating all emitted Thai segments) and keep the device awake (`FLAG_KEEP_SCREEN_ON` in Benchmark UI) so Android Doze never throttles CPU/audio mid-run.
4. **End-to-End Subtitle Latency Tracking**: Track **utterance-to-first-text latency (ms)** alongside Thai CER and `Audio Sent %` so we never trade away snappy G1 HUD responsiveness for marginal CER gains.
5. **Safe Rollout & NaN Guard**: Clamp all ONNX outputs to valid ranges, reject `NaN`/infinite values, keep `SpeechGatedGainController`'s `-2 dBFS` tanh soft-limiter active, and automatically fall back to rule-based `AutoAudioEnvironmentEngine` on any error.

---

## 3. How to Run the Self-Recursive Learning Loop Without Wasting Tokens

Long training/tuning loops burn tokens if an agent reads verbose stdout, re-runs slow steps, or forgets past failures. Enforce these **6 token-economy rules** on every loop:

1. **Never Read Full Training Logs**:
   - Always check `python audio-lab/monitor.py` (~6–8 lines) for progress, and read ONLY `audio-lab/logs/diagnostics.json` (~30 lines) when finished.
2. **Cache Expensive Steps Forever**:
   - Whisper oracle results live in `audio-lab/logs/silero_oracle_cache.npz`. Feature/MLP/threshold experiments reuse cached arrays and run in **seconds**, not 30 minutes.
3. **One Hypothesis, One Metric Gate**:
   - Every iteration tests **one** change against **held-out Set 2** (`baseline_thai_mix_2`). Never tune directly on Set 2.
   - **KEEP** if `set2_cer` improves (or stays within `±0.5%` while cutting `Audio Sent %` by `≥5%`) and `infer_ms < 0.5 ms`.
   - **DISCARD** otherwise — revert immediately with `git checkout -- ...`.
4. **Git Checkpoints as Versioned Memory**:
   - Every **KEEP** gets a clean git commit containing the exact numbers:
     `exp(audio-lab): v2 crest+ema | Set2 CER 21.4%->18.2% | sent 64%`
   - Any future agent can `git log --grep="exp(audio-lab)" --oneline` to inspect the entire evolution in 10 lines.
5. **Compact Structured Ledger (`experiments.jsonl` + `audio-lab/MEMORY.md`)**:
   - Every run (KEEP *or* DISCARD) appends 1 JSON line to `audio-lab/logs/experiments.jsonl` and updates **What Works / What Didn't Work** in `audio-lab/MEMORY.md` so no loop ever repeats a failed idea.
6. **Zero-Polling Background Execution + `/goal` + `/compact`**:
   - Launch long runs asynchronously and wait for completion notifications instead of polling loops.
   - Use `/compact` between phases (all state lives on disk in `CLAUDE.md`, `audio-lab/MEMORY.md`, and this `PLAN.md`) and `/goal` for unattended multi-iteration optimization runs.


---

## 8. Phase 6 — 8-Hour Autonomous Overnight Loop & Expanded Multi-Environment Test Suite

### Expanded Test Data (`Set 3` + Clean Per-Environment Clips)
- **Split `real_pixel7_mic_set1.wav` into 4 isolated per-environment clips** (`quiet_podcast`, `drama_music`, `busy_street`, `cafe_chatter`) so each environment is scored cleanly on Pixel 7 SODA with **zero 30s phrase-boundary bleed**.
- **Build `Set 3` (`baseline_thai_mix_3` — brand-new held-out multi-environment test clip)** adding realistic environments not covered by Sets 1 & 2:
  1. **Crowded Thai Market / Street Vendor** (competing voices + traffic + clatter)
  2. **Transit / Car / BTS Rumble** (heavy low-frequency <300 Hz engine/AC vibration)
  3. **Distant / Soft-Spoken Speaker** (low-amplitude speech requiring fast Silero-gated AGC rise)
  4. **Restaurant / Bar with Music & Cutlery** (overlapping laughter, dishes, and BGM)
- Generate gold Thai transcripts (`faster-whisper` `small` INT8) and `-23 dB` real-mic-matched versions (calibrated to `real_pixel7_mic_set1.wav`: `-39.1 dBFS` RMS, `-55.0 dBFS` noise floor) so **all overnight benchmarks run 100% silently** via `EXTRA_AUDIO_SOURCE`.

### Per-Environment Accuracy % & Hard-Scene Reporting
- Report **Character Accuracy % (`max(0, 100 - CER%)`)** and `Sub / Del / Ins` for **every individual environment** across `RAW`, `RULES`, and `Champion ONNX`.
- Explicitly list **any specific scene/clip where accuracy remains low**, with side-by-side Gold Thai vs. Pixel 7 SODA Thai output and root cause (e.g., loud music masking dialogue, overlapping speaker chatter, or soft consonants).

### Overnight Experiment Ladder & Safeguards
- Keep Pixel 7 awake via `adb shell svc power stayon usb` during the session and always reset `adb shell svc power stayon false` before finishing.
- Strictly follow KEEP/DISCARD git checkpoints and log every run in `audio-lab/MEMORY.md` and `audio-lab/logs/phone_experiments.jsonl`:
  1. Analyze 5-way real-mic ablation (`raw` vs `agc_only` vs `rnnoise` vs `rules` vs `onnx`).
  2. Run zero-bleed per-environment baseline on isolated clips.
  3. Sweep AGC dynamics (`maxRiseDbPerSec` 2.5→12 dB/s, `targetSpeechDb`, `sileroProb` AGC gate threshold).
  4. Add `v2` causal features (`peakCrestDb`, 1s EMA `emaRmsDb` & `emaSileroProb`) + SODA-calibrated policy retraining.
  5. Test per-environment denoiser routing (`DF` vs `RNNoise` vs bypass) + optional YAMNet / tiny causal GRU.
  6. Final validation on strictly held-out **Set 2** + **Set 3** (and all isolated environments), targeted unit tests, install Champion APK on Pixel 7, and write `audio-lab/OVERNIGHT_REPORT.md`.

### Overnight STOP Criteria
- **Success Stop:** Champion beats both `RAW` and `RULES` by `>= 3.0%` Thai CER on `real_pixel7_mic_set1.wav`, improves or holds within `0.5%` on all individual environments, beats `RAW` & `RULES` on held-out **Set 2** and **Set 3**, runs `< 5 ms` per 100 ms frame on Pixel 7, and passes all targeted unit tests.
- **Plateau / Time Cap:** 3 consecutive discarded hypotheses (`< 0.5%` gain) OR **7.5 hours elapsed** (leaving 30 min for final Set 2/Set 3 verification, APK install, `stayon false`, and `audio-lab/OVERNIGHT_REPORT.md`).
