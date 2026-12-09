> **SUPERSEDED — see [FINAL_PLAN.md](FINAL_PLAN.md).** Kept for history: B4 below has a corrected
> mechanism, and the generation-loop defects found later are not reflected here.

# Neural Endpointing — Flush Delay & Silence Trigger as ONNX Outputs

Plan for giving `adaptive_audio_policy.onnx` control over the two transcript-timing knobs
(`flushDelayMs`, `silenceHangoverMs`), training it locally on CPU with a gain ladder, and
copying the exported model into the app.

**Status:** plan only — no code changes. Branch after the current dirty tree lands.
**Verified against:** working tree `8f60259` + uncommitted AGC fix (`silenceGateDb` -64/-72, `maxGain` 64x).
**Hardware:** CPU only (no CUDA). PC = optimization signal, Pixel 7 = truth.

---

## 1. Goal

One 8-output ONNX policy (`23 → 48 → 24 → 8`) that controls DSP **and** transcript timing:

| Output | Meaning | Range | Default | Cadence |
|---|---|---|---|---|
| `out[0]` | `deepFilterStrength` | 0..`maxDf` | 0.24 | 100 ms, pause-locked |
| `out[1]` | `highPassOn` | 0..1 (≥0.5) | 1.0 | 100 ms |
| `out[2]` | `targetSpeechDb` | -26..-14 dBFS | -16 | **currently discarded — see B2** |
| `out[3]` | clarity (telemetry) | 0..1 | — | unused today |
| `out[4]` | `dereverbStrength` | 0..0.85 | 0.45 | 100 ms, pause-locked |
| `out[5]` | `vocalEqMix` | 0..0.75 | 0.0 | 100 ms, pause-locked |
| **`out[6]`** | **`flushDelayMs`** | 550..1250 ms | 900 | 1–2 s, pause-locked |
| **`out[7]`** | **`silenceHangoverMs`** | 250..700 ms | 350 | 1–2 s, pause-locked |

Default-mapped outputs must reproduce today's behaviour exactly, so the net can be disabled
without any behavioural diff.

---

## 2. Verified blockers (must be fixed before any training value exists)

### B1 — `vadSilenceFrames` is a dead knob
Searched every `.kt` under `app/src/main/java`. It is **declared and assigned, never read**:
`TranscriberEngine.kt:10`, `NativeSpeechTranscriber.kt:44`, `SherpaZipformerThaiTranscriber.kt:65`,
`CloudWhisperTranscriber.kt:49`, `RealtimeAIClient.kt:50`, and written from
`LiveTranslationViewModel.kt:281-282` / `LiveTranscriptionViewModel.kt:204-205`.

The Settings slider "Local Silence Trigger Threshold" moves a number nothing consumes. Zipformer
uses the hard constant `SILENCE_HANGOVER_SAMPLES = 5_600` (350 ms). **The knob must be wired before
the net can own it.**

### B2 — the net's target-level output is discarded
`NeuralAdaptiveAudioEngine.kt:233` hardcodes `val targetDb = -16.0f`; `out[2]` (`tgtNorm`) is only
fed back as the `prevGainNorm` feature (`:236`). `CausalAudioFeatureExtractor.normToTargetDb()` is
never called. So of 6 existing outputs, effectively 4 control anything. "Full control" includes
fixing this — but it changes AGC behaviour, so it needs its own benchmark rung.

### B3 — `out[3]` is reserved
Do not repurpose it for the new knobs. Append at 6/7, keep 3 as the telemetry slot, so existing
parity tests and any older model still load with `out.size == 6 → 8` tolerance.

### B4 — the Python segmenter mirror has no hallucination guard
`pc_sweep_zipformer.py` mirrors the Kotlin segmenter but omits `HALLUCINATION_GUARD_MIN_RMS = 0.025f`
(~-32 dBFS post-AGC, `SherpaZipformerThaiTranscriber.kt:54`, applied at `:295`), and its default
`min_utt_rms` is `0.008` where Kotlin ships `0.004f` (`:48`). Measured on `cafe_crowd`: all four
segments decode at **-36.5 dBFS**, i.e. the device would discard every one of them while the PC
oracle scores them at 50.4% CER. **Any PC label is therefore optimistic relative to the device, and
the bias is largest in the quiet environments this plan targets.** Mirror both guards before
generating labels, or the net learns to move hangover to compensate for a threshold the device
applies after the fact.

### B5 — `cafe_crowd` is not an endpointing problem (do not label `out[7]` on it)
`diag_endpointing.py` on `cafe_crowd` (28.75 s): 4 candidates, **0 dropped short, 0 dropped quiet,
98.3% of the clip delivered to the decoder**, and hangover `250 / 350 / 550 / 700` ms scores
`52.1 / 50.4 / 59.8 / 59.8`% CER — the shipped 350 ms is already the optimum. Coverage is not the
constraint; the decoder under-emits inside heavily overlapped chatter (10 s of audio → 15–18 chars).
Its 142 deletions come from the B4 guard plus decoder loss, not segmentation. Treat it as a Phase 0
gain/ladder rung, not a training target.

---

## 3. Target architecture

```
evaluateFrame()
  ├─ Silero prob ──────────────► features[16]
  ├─ 20 causal features + 3 YAMNet ─► ONNX 23→48→24→8
  │      out[0..5] → lockedDf / hp / targetDb / dr / eq   (100 ms, pause-locked)
  │      out[6..7] → flushDelayMs / silenceHangoverMs     (slow, pause-locked, slew-limited)
  └─ NeuralPolicyDecision { …, flushDelayMs: Int, silenceHangoverMs: Int }

LiveTranscriptionService
  ├─ stabilizer.debounceDelayMs = decision.flushDelayMs
  └─ transcriber.silenceHangoverSamples = (decision.silenceHangoverMs * 16)
```

Rules:
- **Pause-locked + slew-limited.** Reuse the existing `canSwitch` gate (`frameCount >= 20 && sileroProb < 0.35`).
  Change by at most one quantized bucket per switch (4 buckets per knob). A net that wobbles
  `silenceHangoverMs` mid-phrase is the `dfStrength` mid-syllable bug from `MEMORY.md`, one level up.
- **Hard clamps live in Kotlin, not the net.** Per `CLAUDE.md` §4, safety bounds stay outside.
  The new knobs are ranges, not suggestions: `coerceIn(550, 1250)` / `coerceIn(250, 700)`.
- **`silenceGateDb` stays hand-tuned** (-64 PHONE/BT, -72 G1). Making the AGC freeze threshold a net
  output is high-risk/low-reward — a wrong value freezes gain entirely, which is exactly the cliff
  just fixed. Non-goal.

---

## 4. Phases

### Phase 0 — Re-baseline after the gate fix (no model changes)
All existing numbers predate `silenceGateDb` -58 → -64 and `maxGain` 24x → 64x.

```powershell
python audio-lab/build_quiet_ladder.py --levels 0 6 12 18 24 27 30 36
python audio-lab/run_phone_benchmark.py --set set1 --wav quiet_set1_m36.wav --modes onnx --run-id ladder-m36
```

Run the ladder for `raw`, `rules`, `onnx` at m00/m18/m24/m27/m30/m36. Record the flat region and the
new cliff edge. Acceptance for Phase 0: a rung table with no step > 3% CER between adjacent rungs.

### Phase 1 — Wire the knobs (Kotlin, net OFF)
1. `TranscriberEngine.silenceHangoverSamples: Int` default 5600; replace the const read in
   `SherpaZipformerThaiTranscriber` (`:253`, `:268`) and use it in the segment loop.
2. Keep `vadSilenceFrames` for the Settings slider, but make it an *override*: when the user moves it,
   write `silenceHangoverSamples = frames * 160`. Auto mode = net value.
3. Extend `NeuralPolicyDecision` with `flushDelayMs` / `silenceHangoverMs`; apply in
   `LiveTranscriptionService` next to `targetSpeechDbOverride` (`:518`).
4. **No-op guarantee:** with `out[6]=0.5`, `out[7]=0.222` the mapped values are exactly 900 / 350 ms.

**Acceptance:** `NeuralAdaptiveAudioTest` + `SpeechGatedGainStagingTest` green, and a device A/B where
onnx-off is byte-identical to today's transcript on m00/m27.

### Phase 2 — 8-output trainer + gain ladder
- `audio-lab/train_v3_multiknob_policy.py`: `OUTPUT_DIM = 8`, append two sigmoid heads, keep the
  `23→48→24` trunk.
- Targets for 6/7: **solved, not authored** (see §5). Existing 5 DSP targets stay hand-authored.
- Export: `audio-lab/models/adaptive_audio_policy_v3.onnx` (unchanged path).

### Phase 3 — Copy across + parity + device gate
```powershell
Copy-Item audio-lab/models/adaptive_audio_policy_v3.onnx app/src/main/assets/adaptive_audio_policy.onnx -Force
$env:ANDROID_HOME = "C:\Users\Jordan\AppData\Local\Android\Sdk"
& "C:\Users\Jordan\.gradle\wrapper\dists\gradle-8.10.2-all\7iv73wktx1xtkvlq19urqw1wm\gradle-8.10.2\bin\gradle.bat" :app:testDebugUnitTest --tests "com.example.fahrplan.audio.*" --console=plain
& "C:\Users\Jordan\.gradle\wrapper\dists\gradle-8.10.2-all\7iv73wktx1xtkvlq19urqw1wm\gradle-8.10.2\bin\gradle.bat" :app:installDebug --console=plain
```
- Add a golden-vector parity test (Python output vs Kotlin `evaluateFrame`) for all 8 outputs.
- Add `POLICY_VERSION` const logged in `NeuralAdaptiveAudioEngine` so the device never runs a stale asset.
- Re-run the Phase 0 ladder; require no rung regression > 0.5% and latency < 5 ms / 100 ms frame.

### Phase 4 — Later (not this pass)
- **Flush-delay labels**: CER cannot supervise a stabilizer knob. Needs a Python mirror of
  `TranscriptStabilizer` + `ThaiChunkingStrategy` and a flicker metric (partial edit rate) vs
  time-to-final. Until then, label 6 as a language-conditioned constant.
- **Language/speaker conditioning**: add `paceNorm` (Silero rising edges / 3 s) and `langThai` to the
  feature vector (`FEATURE_DIM` 23 → 25) so one net serves fast/slow speakers and both languages.
- **Generative loop** from `plan/adaptive-audio-ml/`: solver-based data generation replaces the
  hand-authored regime table.

---

## 5. Training data: the gain ladder

Two different augments — they are not interchangeable:

| Augment | What it does | What it tests |
|---|---|---|
| **A. Clip attenuation** (`build_quiet_ladder.py`) | −N dB on the fully mixed clip | Absolute level + AGC headroom. SNR is constant. Mirrors the device ladder exactly. |
| **B. Speech-level sweep at fixed SNR** | `sp_db` −20 → −62 dBFS, bed moved with it | Level *and* floor together. The realistic "quiet room, quiet speaker" case. |

The old regime table bottoms out at `-49 dBFS`. The AGC corridor is now roughly **-52 … -64 dBFS**
(`maxGain` 64x = +36 dB reaches -52 → -16; below -64 the gate still freezes). That corridor needs
dense coverage: add `-52, -56, -58, -60, -62` speech regimes and a `+6 / +12 dB` hot-end regime to
exercise the −2 dBFS limiter.

Labels for the two new knobs come from a **solver**, not from a human table:
1. For each generated clip × hangover ∈ {250, 325, 400, 475, 550, 625, 700} ms, segment with the
   Python Zipformer mirror and score Thai CER.
2. Optimum = argmin CER with a latency tiebreak; take the **top-k mean, not argmax** — CER is a step
   function and many settings tie.
3. Assign that label to the frames the net can actually see at decision time (causal only).

Cost (measured, not estimated): `eval_offline_thai_asr.py` reports **RTF 0.033x** on this CPU box
(`set3`, INT8 Zipformer), so 308 clips × 7 hangovers ≈ 2 150 decodes ≈ **4 min of decode plus
~14 min wall-clock** including feature work — not the 45–60 min originally assumed. Caching by
recipe hash still pays, but a full label sweep is cheap enough to re-run per generation.
Overnight and cached by recipe hash is comfortably enough.

---

## 6. Benchmark protocol

- **Rungs:** m00, m06, m12, m18, m24, m27, m30, m36 (+ p06/p12 hot end).
- **Optimization signal:** PC Zipformer (`eval_offline_thai_asr.py`) — the deployed champion path.
  Never Whisper as the proxy; that mismatch already cost a live regression (`v4`, −2.87%).
- **Truth:** Pixel 7 ladder via `run_phone_benchmark.py` on held-out Set 3/5 + real BT.
- **Report per rung:** Thai CER, sub/del/ins, transcript flush latency, `Audio Sent %`.
- **Scorer caveat:** `norm_thai` strips digits, so "50" vs "ห้าสิบ" scores as 6 deletions. Fix the
  normalizer before trusting small deltas near the noise floor.

### Keep / Discard gate
KEEP only if **all** hold:
1. No device ladder rung regresses > 0.5% CER.
2. Mean CER over m00..m36 improves, or holds while median flush latency drops ≥ 100 ms.
3. PC Zipformer anchor does not regress > 1%.
4. Latency < 5 ms / 100 ms frame; targeted unit tests green.
5. `audio-lab/MEMORY.md` + `experiments.jsonl` updated in the same commit.

---

## 7. Sequencing & risk

- **Start after the current dirty tree commits.** `AutoAudioEnvironmentEngine.kt`,
  `SpeechGatedGainController.kt`, `run_phone_benchmark.py` are mid-edit by another agent. Branch
  `feat/neural-endpointing` from that commit, never from a half-applied tree.
- **Biggest risk:** the two new outputs are the first that change *timing* rather than timbre —
  a bad value shows up as sentence fragmentation, which the CER scorer under-penalises. Watch
  utterance count per minute as a sanity metric, not just CER.
- **Second risk:** B2 (target level) is an AGC change disguised as a model change. Land it as its own
  rung before mixing with 6/7.
- **Non-goals:** replacing Silero, neural `silenceGateDb`, per-language model files.

---

## 8. Checklist

- [ ] Phase 0: re-baseline ladder after gate fix; record flat region + new cliff edge
- [ ] Phase 1: `silenceHangoverSamples` wired into Zipformer segmenter (B1)
- [ ] Phase 1: `NeuralPolicyDecision.flushDelayMs` / `silenceHangoverMs` plumbed to service
- [ ] Phase 1: no-op guarantee test (900 / 350 ms at default norms)
- [ ] Phase 1: unit tests green on device-equivalent path
- [ ] Phase 2: `OUTPUT_DIM = 8`, solver labels for hangover, ladder regimes added
- [ ] Phase 2: train + export, PC anchor recorded
- [ ] Phase 3: asset copy, golden-vector parity test, `POLICY_VERSION` log
- [ ] Phase 3: device ladder + keep/discard gate
- [ ] Phase 3: `MEMORY.md` / `experiments.jsonl` updated
- [ ] Phase 4: stabilizer mirror + flush-delay labels; pace/language features
