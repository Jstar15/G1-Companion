# FINAL PLAN — Neural Adaptive Audio

**Supersedes:** `PLAN.md` and `TRAINING_RUNBOOK.md` (kept for history; this file is the single source
of truth). Every claim below was verified against the code or a run on 2026-12-08.

---

## 1. What we are trying to achieve

**The product goal, in plain terms:**

> Make the G1 glasses app transcribe what a person actually says, in any environment, without the
> user touching a setting. One tiny neural network on the phone (12 KB) watches the audio 10 times a
> second and decides two things: how to clean the sound (denoise, de-reverb, EQ, high-pass) and when
> to decide that a sentence has ended (how much silence before we flush the text). It learns those
> decisions on the PC, from data it generates itself, and only keeps a change if the phone gets
> measurably better.

**Why it exists:** hand-tuned constants can't cover quiet rooms, cafés, streets, music, and a soft
speaker 2 m away. Every one of those needs different processing. A net that reads the signal and
picks the settings beats any fixed rule — but only if we can prove it, per environment, with numbers.

**Success looks like (all measurable):**

| # | Success criterion | Measured by |
|---|---|---|
| 1 | No environment gets worse; mean Thai transcription improves | Held-out Set 5 (select) + Set 2 (report) |
| 2 | Quiet speech stops falling off a cliff | Pixel ladder m00 → m36, Del ≤ 6 at every rung |
| 3 | Timing adapts instead of being a fixed 350 ms | Predicted hangover beats fixed 350 ms on held-out |
| 4 | It's cheap and offline | 0 cloud calls, < 5 ms/frame on device, < 1 ms on PC |
| 5 | Every change is justified by data | `logs/generations.jsonl`: one line per generation, keep or revert |

**The loop that gets us there:** generate training scenarios → solve for the best settings per
scenario → distil into the net → gate on PC → confirm on the phone → commit or revert. Repeat. The
PC does the expensive thinking; the phone is only asked to confirm what already moved.

---

## 2. What we are explicitly NOT doing

| Not doing | Because |
|---|---|
| Replacing Silero VAD | 2.2 MB, battle-tested, multilingual; our 12 KB net cannot compete on detection |
| Letting the net own AGC **gain** | `SpeechGatedGainController` is the safety layer; a bad inference would blow out the stream. Target stays −16 dBFS, hand-tuned |
| Making `silenceGateDb` a net output | It's a hard floor. Setting it wrong freezes gain entirely — exactly the cliff just fixed |
| English in v1 | Zero English clips exist; adding a language input changes `FEATURE_DIM` and invalidates every label |
| `app/` changes before a generation wins | The phone build is the acceptance gate, not the development surface |
| Gating on a set we report as held-out | Any set used for selection stops being held-out. Roles are fixed in §6 |

---

## 3. Where we actually are (verified)

| Item | State |
|---|---|
| Commits | `c0ffa49` gain fix · `11bef2c` plan docs · `4217413` B4/B5 corrections |
| Champion policy | `audio-lab/models/adaptive_audio_policy_v3.onnx` — 23→48→24→**6**, 12 349 B |
| Bundled in app | `app/src/main/assets/adaptive_audio_policy.onnx` — same 12 349 B |
| Oracle | Thai Zipformer INT8, 149.8 MB, **RTF 0.033x** (12 s clip ≈ 0.4 s) |
| Set 3 baseline | 53.82% overall · cafe_crowd 30.3% (D=142) · distant_soft 67.1% |
| AGC fix on device | m27: CER 13.48% → **4.26%**, Del 19 → 6. Cliff gone |
| Generation ledger | 1 line: gen 0 baseline, PC 77.09% vs anchor 77.48% |
| Loop script | `audio-lab/generation_loop.py` (untracked, 265 lines) — has 4 defects, §5 |

---

## 4. Double review — what survived and what changed

Reviewing both sessions' claims against code and runs. This is the honest scorecard.

### Corrections to the other session

| # | Claim | Verdict |
|---|---|---|
| F1 | "Device drops all café segments below −32 dBFS, so PC labels are optimistic by ~50 CER points" | **Mechanism wrong.** The guard is scoped to six phrases (`text in THAI_HALLUCINATION_PRIORS`, `SherpaZipformerThaiTranscriber.kt:294`). Café chatter is not among them. Device RMS is also **post-AGC** (`LiveTranscriptionService.kt:522`), ~−16 dBFS, not the −36.5 raw measured by `diag_endpointing.py` |
| F2 | "cafe_crowd is not a training target" | **Agreed — and it's measured, not opinion.** Hangover sweep 250/350/550/700 → 52.1/50.4/59.8/59.8% CER. Timing is already optimal; the loss is decoder under-emission inside overlapped chatter |
| F3 | "a no-op candidate validates the gate" | **Insufficient.** It proves rejection, not that the candidate is read. Needs a degraded-policy negative control |

### Correction to my own earlier claim

| # | Claim | Verdict |
|---|---|---|
| F4 | I said the PC/device parity gap was "narrow — six phrases only" | **I was too generous to the PC side.** `preprocess_utt` (`pc_sweep_zipformer.py:235`) applies only `min_utt_samples` and `min_utt_rms`. It does **not** model `MIN_PEAK_SILERO_PROB = 0.60`, `MIN_ACTIVE_SPEECH_SAMPLES = 2880`, the hallucination guard, or `WhisperTranscriptFilter`. Those first two are **unconditional and apply to every segment** — so the parity gap is real and broader than the phrase guard |

**Net result: B4 survives as a concern, but with a different and bigger mechanism than stated.** The
fix is not "assume PC is 50 points optimistic" — it's build a parity harness (§7 P0) that mirrors all
four device filters and measure the actual delta once.

### Defects in `generation_loop.py` (would bite on generation 1)

| # | Defect | Effect |
|---|---|---|
| L1 | Gate defaults to `set4_hard_stress_manifest.json` | Scores on the v4.0 **development** suite — selection on seen data |
| L2 | `prev` = latest ledger record, including reverted ones (line 210) | After a revert, the next candidate only has to beat the *failed* attempt; a candidate worse than the champion gets kept |
| L3 | `DEVICE_KEEP_TOL = 0.5%` vs a metric whose granularity is 0.71%/char | 4.26% = **6 characters out of 141**. The tolerance is below one character — it cannot detect what the scorer cannot express |
| L4 | Device gate reads `cer_pct` | Should gate on `dels` (integer, 6 vs 19). CER% is context, not the decision |

### Confirmed blockers (unchanged)

| # | Item | Evidence |
|---|---|---|
| B1 | `vadSilenceFrames` is dead — declared in 5 classes, assigned, **never read** | grep across all `.kt` |
| B2 | Net's `out[2]` target is discarded; `targetDb` hardcoded `-16f` | `NeuralAdaptiveAudioEngine.kt:233` |
| B3 | `out[3]` reserved (telemetry) — do not repurpose | engine |
| B5 | cafe_crowd deletions are a decoder issue, not timing | hangover sweep above |

---

## 5. The model contract

Keep the existing trunk `23 → 48 → 24 → N`. Inputs: 20 causal features + 3 YAMNet = 23.

| Output | Knob | v1 treatment |
|---|---|---|
| 0 | `deepFilterStrength` | **trained** |
| 1 | `highPassOn` | **trained** |
| 2 | `targetSpeechDb` | **pinned −16** (gain is the safety layer) |
| 3 | clarity | **pinned** (telemetry) |
| 4 | `dereverbStrength` | **trained** |
| 5 | `vocalEqMix` | **trained** |
| 6 | `flushDelayMs` | **pinned 900 ms** (no supervision possible without a stabiliser mirror) |
| 7 | `silenceHangoverMs` | **trained** (solved labels, 250–700 ms) |

**5 of 8 trained.** Every pinned output maps to today's behaviour exactly, so the net can be disabled
without a behavioural diff. This is deliberate: it fixes the contract once so `app/` is touched once.

---

## 6. The generation loop (final)

```
corpus × noise beds × level ladder (−52…−64 corridor, +6/+12 hot)
        │
        ▼
solver: per clip, grid knob vector → decode with Zipformer → Thai CER
        │  top-k mean, ties → shorter hangover, labels only on pause frames
        ▼
train 23→48→24→8  (< 60 s, CPU)  →  models/adaptive_audio_policy_v3.onnx
        │
        ▼
PC GATE  : Set 5, must beat champion by > 0.5% mean
        │
        ▼
DEVICE   : only the rungs the PC says moved. Gate on Del (tolerance ≥ 3 chars)
        │
        ▼
KEEP → git commit + MEMORY.md   |   REVERT → git checkout/reset, log the lesson
```

**Dataset roles — fixed, never reinterpreted:**

| Role | Set | Rule |
|---|---|---|
| Train | corpus + generated regimes | Free to use |
| Select (gate) | Set 5 | Becomes progressively dev; acceptable |
| Report (never select) | Set 2 | Only touched at release boundaries, per `CLAUDE.md` |
| Device truth | Pixel ladder + short phrases | Confirmation only |

**Baseline rule (fixes L2):** the number to beat is the **last kept generation**, not the last attempt.

```
prev = latest(ledger, decision in ("baseline", "keep"))
keep if  pc_delta > +0.5%  AND  no device rung Del regression > 3
```

---

## 7. Phases to the first trusted win

### P0 — Parity harness (new, ~1 h)
Build `audio-lab/parity_check.py`: score set3/set5 twice — once as today, once with the four device
filters mirrored (`min_peak_silero 0.60`, `min_active_speech 2880`, phrase guard, transcript filter).
**Deliverable:** one number, "PC overstates device accuracy by X points on this environment."
**Stop:** if X < 1 point, parity is fine and labels are trustworthy as-is.

### P1 — Wire the knobs (Kotlin, net OFF)
- `silenceHangoverSamples` mutable, used by the Zipformer segmenter
- `NeuralPolicyDecision.flushDelayMs` / `silenceHangoverMs` → `LiveTranscriptionService`
- Delete or wire `vadSilenceFrames` and `isCloudVadEnabled` (both dead)
- **No-op test:** default norms must reproduce 900 / 350 ms exactly

### P2 — Solver + trainer
`solve_endpointing_labels.py` → labels for `out[7]`; `train_endpointing_policy.py` → 8-wide export.
Stops: ≥ 3 distinct optima across clips; ≥ 4 populated values in the predicted-hangover histogram.

### P3 — Device confirmation
Pixel ladder m00/m18/m27/m36 + short phrases. Gate on Del. Commit only if no rung regresses.

### P4 — Keep / revert
One git commit per kept generation with the delta in the message; MEMORY.md updated in the same commit.

---

## 8. Decisions locked

1. **Gain stays hand-tuned.** `out[2]` pinned at −16. The AGC is the safety layer.
2. **5 of 8 outputs trained.** Contract is fixed at 8 now so `app/` changes once.
3. **Set 5 selects, Set 2 reports.** Selection bias is acknowledged, not hidden.
4. **Device gates on deletions, not CER%.** 0.71%/char granularity makes 0.5% meaningless.
5. **Thai only in v1.** English requires a collected set and a `FEATURE_DIM` bump — separate generation.
6. **PC is the optimisation signal; the phone is the verdict.** No commit on PC alone.

---

## 9. Risk register

| Risk | Likelihood | Mitigation |
|---|---|---|
| PC/device divergence (F4) | **High** | P0 harness before any training; re-measure every 10 generations |
| Labels fit the solver's quirks, not reality | Medium | Top-k mean, not argmax; held-out gate |
| Two agents editing the same files | **High** | Ownership map below; no shared file touched without a note |
| Selection overfit to Set 5 | Medium | Set 2 reserved; rotate a fresh set every ~10 generations |
| The net learns nothing (constant output) | Medium | Histogram stop conditions in P2; pause-frame masking |
| Stale app asset mistaken for new model | Low | `POLICY_VERSION` logged + sha256 in the ledger |

**Ownership (avoid races):** `generation_loop.py` → the other session. `parity_check.py`,
`solve_endpointing_labels.py`, `train_endpointing_policy.py` → this session. Docs → single writer
(this file). No one edits another's file without stating it.

---

## 10. Definition of done

The work is finished when, on the shipped device build with the offline Zipformer path:

1. Every environment in Set 5 is **≥ champion**, mean is better.
2. The Pixel ladder m00→m36 is **flat**, Del ≤ 6 at every rung.
3. Predicted hangover beats fixed 350 ms on held-out Set 5.
4. Latency < 5 ms/frame on device, 0 cloud calls.
5. `logs/generations.jsonl` shows the winning generation and every revert that preceded it.
6. Targeted unit tests green; `MEMORY.md` updated in the same commit as the model.
