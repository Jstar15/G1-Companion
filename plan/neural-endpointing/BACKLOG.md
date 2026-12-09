# BACKLOG — ordered by impact, bugs first

Living queue for the neural adaptive audio loop. Order is deliberate: **nothing below line 2 gets
worked on until the measurement layer is trustworthy**, because every experiment's result is only as
good as the scorer that judged it.

---

## 0. The measurement contract (how every cycle is judged)

Each generation produces a report with:

1. **Table** — per suite: clips, anchor %, candidate %, delta, verdict.
2. **Decision line** — `KEEP` / `REVERT` / `SEED`, with the numbers that produced it.
3. **Next action** — one sentence, including the exact revert command when it applies.
4. **Ledger line** — appended to `logs/generations.jsonl`.

**Decision rule**

```
KEEP   if  fast-suite delta > +0.5%  AND  no device rung has Del regression > 3
REVERT otherwise (default)          →  git checkout -- audio-lab/models/ && git reset --hard HEAD
SEED   for gen 0 only (no previous champion to beat)
```

Machine-readable baseline: `logs/suite/suite_<label>.json`.

---

## 1. Bugs first (P0) — each blocks a class of decisions

### BUG-1 · The PC benchmark mirror still runs the *pre-fix* AGC  ⚠️ highest priority
`pc_sweep_hard_stress.py:197` `to_16k_agc()` defaults:

| Param | PC mirror | Device (after `c0ffa49`) |
|---|---|---|
| `gate_db` | **−54** | **−64** |
| `max_g` | **12.0** (+21.6 dB) | **64.0** (+36 dB) |
| `max_rise` | **2.5 dB/s** | **15 dB/s** |

`_eval_env_worker` calls it with no overrides (`train_v3_multiknob_policy.py:380,390`). So **every PC
number we have — including the champion table — was measured against the old gain staging.** In the
exact corridor we're targeting (−52…−64 dBFS) the mirror can't reach −16 dBFS at all and freezes at
the old gate. Absolute numbers are wrong; the quiet-corridor behaviour is wrong.

**Attempted fix, measured, reverted.** Changing the three constants alone made it **worse**:

| Clip | Anchor before → after | Candidate before → after |
|---|---|---|
| `set3/distant_soft` | 67.14 → 66.20 | **67.61 → 62.91** |
| `set5_distant_whisper_reverb` | 78.69 → 78.69 | 81.56 → 81.56 |

### BUG-1b · The mirror has no onset snap, so 64× is unsafe on its own
`apply_agc_configurable` is the *pre-c0ffa49* slow tracker: no `acquiring` state, no
`reacquireAfterSilenceMs`, no speech-prob-gated snap, and no 3.5 dB deadband. On the device, 64× is
only safe because the raise is gated on Silero confidence. In the mirror, 64× just amplifies the noise
floor into the soft-knee limiter — hence the −4.7 point drop.

**Fix (as one unit):** port `SpeechGatedGainController` properly — snap, `SNAP_SPEECH_CONFIDENCE` gate,
deadband, `reacquireAfterSilenceMs` — and pass a per-frame Silero prob stream into `to_16k_agc`.
**Do not** touch the constants before that lands.
**Blocks:** all training labels, all PC gates, the whole corridor plan.

### BUG-2 · set1 / set2 are decoded as one 117 s utterance
`score_audio` calls `transcribe_fn(audio)` on the whole clip (`pc_sweep_hard_stress.py:190`) — no
segmentation. The device segments at ≤ 10 s. Result: `set1` D=**367**, `set2` D=**147** — the row
measures long-decode failure, not the product.
**Fix:** segment with the Silero mirror (250 ms pre-roll, 350 ms hangover, 10 s max) before scoring.

### BUG-3 · Device decode filters — **implemented, and it changed nothing**
`suite_engine` now mirrors all four: `MIN_UTT_RMS` 0.004, `MIN_PEAK_SILERO` 0.60,
`MIN_ACTIVE_SAMPLES` 2880, the six-phrase hallucination guard, and `transcript_is_useful()`.

Measured on the five 0% clips: **0 dropped by peak, 0 by active speech**, 1 quiet, 1 useless. Accuracy
identical (voodoo 0.0%, cafe_chatter 0.0%). The filters are a *hallucination* guard for six known
phrases — they were never a background-chatter filter.

**Why they don't help:** the offending segments have Silero ≈ **1.00** and normal energy. Chatter and
singing are speech to a VAD; it answers "is there voice", not "is it the person we care about".

### BUG-4 · Digit normalisation creates phantom deletions
Reference `ห้าสิบ`, decoder output `50` → `norm_thai` strips digits → **6 deletions on every short
phrase run**. That is the entire 4.26% floor and it makes the device gate's 0.5% tolerance
meaningless (0.71%/char).
**Fix:** map Thai number words ↔ digits before scoring, or strip both sides.

### BUG-5 · Generation loop defects (other session's file)
L1 gate defaults to `set4` (dev suite) · L2 baseline is last *attempt* not last *keep* · L3 tolerance
below metric granularity · L4 gates on `cer_pct` instead of `dels`.
**Fix:** see `FINAL_PLAN.md` §4.

### BUG-6 · Dead knobs
`vadSilenceFrames` (5 declarations, never read) · `isCloudVadEnabled` (never read) · `out[2]`
target discarded. Delete or wire in P1.

### BUG-7 · PC scored continuous knobs; the device quantises them — **FIXED** ⚠️ changed every number
`NeuralAdaptiveAudioEngine.kt` never applies the raw network output. It locks every knob to a small
discrete set, and only during pauses:

| Knob | Device values |
|---|---|
| `df` | 0.0 / 0.14 / 0.24 / 0.36 |
| `dr` | 0.0 / 0.30 / 0.45 / 0.80 |
| `eq` | 0.0 / 0.45 / 0.55 |
| `tgt` | −16.0 dBFS (fixed) |

The PC eval used the continuous means. Measured on `hard_cafe_voodoo`:

| Variant | df | dr | eq | Acc |
|---|---|---|---|---|
| candidate, raw means | 0.206 | 0.709 | 0.560 | 15.79% |
| candidate, df banded only | 0.24 | 0.709 | 0.560 | 18.42% |
| candidate, **fully quantised (device)** | 0.24 | 0.80 | 0.55 | **36.84%** |
| anchor | 0.33 | 0.45 | 0.55 | 36.84% |

A 0.0009 difference in `dr` flips the transcript. **The −18.42% "regression" was a measurement
artefact, not a model failure** — on-device the policy matches the anchor exactly on that clip.

**Fix:** `suite_engine.kotlin_quantize()` mirrors all five bands; `full_suite.py --quantize-df`.
Sweep of df on the same clip: ≤0.21 → 15.79% (flat), 0.24 → 36.84%, 0.28 → 39.47%, 0.40 → 19.74%.
The decoder is a step function, which is exactly why the loop must score quantised values.

**Consequence:** every suite number before this fix is measuring a signal the phone never produces.
Discard them, including the gen-0 `+0.51%`.

### BUG-1b · Device AGC mirror — **ported, and it made PC worse**

`audio-lab/agc_mirror.py` now reproduces `SpeechGatedGainController.kt`: onset snap (exclusive first
frame), `SNAP_SPEECH_CONFIDENCE = 0.30`, `BLIND_VAD_FALLBACK_FRAMES = 30`, 3.5 dB deadband,
`reacquireAfterSilenceMs = 1200`, `-64` gate / `64×` / `15 dB/s`, tanh soft-knee limiter.

The mechanism works — gain now reaches the target where the old mirror froze:

| Clip | raw | old mirror | new mirror |
|---|---|---|---|
| `ladder/m30` | −46.6 | −25.3 | **−17.5** |
| `set3/distant_soft` | −43.7 | −23.9 | **−16.2** |
| `short/m24` | −63.4 | −57.2 | **−27.3** (64× cap, correct) |
| `bt/quiet_podcast` | −34.6 | −22.0 | **−17.3** |

**But end-to-end it scores worse**, because the same gain that lifts quiet speech also lifts the noise
floor when the policy picks weak denoise:

| Clip | old AGC | device AGC | delta |
|---|---|---|---|
| `ladder/m24` | 36.65% | 30.71% | **−5.9** (insertions 276) |
| `ladder/m30` | 39.32% | 38.58% | −0.7 |
| `set3/distant_soft` | 63.85% | 62.44% | −1.4 |
| `short/m24` | 95.74% | 95.74% | 0.0 |

Conclusion: the AGC was **a** divergence, not **the** divergence. `--device-agc` was initially left off
because it scored lower — but that comparison was against an inflated baseline.

### BUG-1b · resolved — the mirror now agrees with the device

Device capture (`quiet_set1_m24.wav`, `zipformer_onnx`, dump hook) vs the PC path:

| | Thai CER | Accuracy |
|---|---|---|
| **Device** | 70.18% | **29.82%** |
| PC, device-accurate AGC | 71.29% | **30.71%** |
| PC, old AGC (inflation) | 63.35% | 36.65% |

**PC and device now agree within 0.9 points** — the first time in this project. The old mirror was
optimistic by 6.8 points; the new one is lower but *correct*.

Capture detail (123.8 s, 1177 frames): envelope correlation 0.863; device applies a median **+24.1 dB**
gain (p90 +28.7), lifting the file from p50 −44.3 to −19.8 dBFS. Speech peaks land around −12 dBFS,
consistent with an envelope tracker targeting −16 on peaks rather than on frame RMS.

**Therefore `--device-agc` should become the default scorer path**, and every number produced before it
(including the gate's +4.05 and the 52.76/56.81 split) is measured on a mirror that ran ~7 dB hot.


### BUG-8 · Missing YAMNet priors → 11 of 49 clips scored with a zero scene vector — **FIXED**
`PRIORS` had no entry for `hard_*`, `g1_*`, `e2e_*` and fell back to `(0,0,0)`. The device always has
real YAMNet scores; a zero vector is out-of-distribution and changes the policy's own output.
**Fix:** `prior_for()` — explicit table, then substring inference (music/drama, cafe, street/transit,
quiet/podcast, reverb/distant/whisper).

---

## 2. Experiments, ordered by expected impact

| # | Experiment | Hypothesis | Cost | Expected |
|---|---|---|---|---|
| **E10** | **Utterance trust gate** (segment-level, learned) | 5/49 clips score 0% because segments decode to plausible-but-wrong Thai; the choice is *content*, not signal quality | 2 h | **~+4 points overall** if fixed |
| E1 | Regenerate baseline after BUG-1/2/3 | The current baseline is mis-measured; a fixed mirror changes conclusions | 30 min | **Unblocks everything** |
| E2 | `out[7]` hangover labels (250–700 ms) | Fixed 350 ms over-flushes slow speakers, under-flushes fast ones | ~20 min | +0.5–2% on held-out |
| E3 | Level corridor regimes (−52…−64) in training | The net has never seen the corridor the AGC fix opened | ~20 min | Removes the quiet cliff |
| E4 | AGC `reacquireAfterSilenceMs` sweep (800/1200/1600) | Snap re-arms too early in cafés, too late after pauses | 1 h device | +0.3–1% |
| E5 | `out[6]` flush labels via stabiliser mirror | Latency without accuracy cost | 1 h | Latency only |
| E6 | Cafe/overlap: insertion control | D=142 at cafe is decoder under-emission, not timing | 2 h | Unknown — investigate |
| E7 | English set (30–60 clips) + `langThai` feature | Unlocks the second language | 2–3 h | New capability |
| E8 | `out[2]` adaptive target dB | Per-environment AGC target | 1 h | Risky — after E4 |
| E9 | Per-env YAMNet priors from live telemetry | Synthetic priors may be optimistic | 1 h | Small |

**Rule:** one experiment per generation. E1 must land before E2–E9, because they are all judged on
the same broken ruler.

---

## 3. Parking lot (ideas, unscheduled)

- Tiny causal GRU (hidden 20) vs stateless MLP — does learned state beat manual EMA?
- Beat/tempo detection to decide dereverb strength in music scenes
- Speaker pace estimate (Silero rising edges / 3 s) as a feature for hangover adaptation
- Utterance-level speaker-energy dominance gate to stop background-vlog insertions
- BT HFP band-limit augmentation (220–3400 Hz) during training
- Distil the per-clip solver into a lookup keyed on (mic, noise floor, SNR) — no net at all

---

## 4. Generation 0 baseline (measured 2026-12-08)

Policy `adaptive_audio_policy_v3.onnx` · anchor = v3.7 hand rules.
Scorer v3 mirrors the device: Silero segmentation (250 / 350 / 10 000 ms), quantised knobs, YAMNet priors.

### Corrected baseline — scorer v3 (segmented + quantised + priors), 49 clips, 313 s

This is the **real generation 0**. Candidate `adaptive_audio_policy_v3.onnx` vs v3.7 hand rules.

| Suite | Clips | Anchor | Candidate | Delta | Verdict |
|---|---|---|---|---|---|
| set5 | 4 | 72.45% | 75.53% | +3.07% | better |
| set4-hard | 5 | 66.74% | 71.29% | +4.55% | better |
| bt | 4 | 14.77% | 16.87% | +2.10% | better |
| set3 | 4 | 52.59% | 52.82% | +0.23% | flat |
| hard | 6 | 32.59% | 33.91% | +1.32% | better |
| g1 | 2 | 15.43% | 14.93% | −0.50% | flat |
| e2e | 3 | 34.14% | 34.33% | +0.19% | flat |
| ladder | 6 | 32.59% | 36.40% | +3.81% | better |
| real | 4 | 23.57% | 24.81% | +1.25% | better |
| set4-fresh | 5 | 83.74% | 83.39% | −0.34% | flat |
| set2 | 1 | 35.98% | 36.88% | +0.90% | better |
| set1 | 1 | 40.95% | 37.54% | −3.41% | worse |
| short | 4 | 93.61% | 94.68% | +1.06% | better |
| **ALL** | **49** | **48.60%** | **50.23%** | **+1.63%** | |

**The number to beat from now on: 50.23%.**

### E10 utterance trust gate — RESULT (2026-12-08)

Trained on 543 segments / 55 clips (`train_utterance_gate.py`), LOOCV by clip, threshold 0.58.
Ablation on **identical 55 clips, identical scorer**:

| | Mean | vs anchor |
|---|---|---|
| Anchor (v3.7 rules) | 51.24% | — |
| Candidate, no gate | 52.76% | +1.52% |
| **Candidate + trust gate** | **56.81%** | **+5.57%** |
| **Gate contribution** | **+4.05 pts** | |

Per suite (gate on vs off): ladder **+17.3** · set1 **+18.5** · g1 **+9.0** · real **+6.7** · bt **+6.0** ·
hard **+5.6** · set2 +3.9 · set5/set3/set4/heavy/short unchanged · **e2e −1.7**.

Gate stats: OOF AUC 0.791 on admitted segments (silero_peak alone 0.802 — the model earns its place
on *character savings*, not AUC: +6.8% vs +2.2% for a pure peak threshold).

**Two traps found while shipping it:**
1. At threshold 0.69 the gate destroys quiet speech (`set5_distant_whisper_reverb` 79.5 → 53.3).
   Simulating the suite metric over thresholds picked 0.58 (+4.5, worst clip −2.4).
2. Pairing the gate with the **device decode filters** produced 12/12 false drops on `short/m24`
   (95.7 → 0%): the filters' RMS guard fires because the PC AGC mirror is frozen by BUG-1b. Filters
   are therefore **off by default**; they fix nothing on the hard clips (0 peak/0 active drops) and
   only interact badly with the stale AGC.

**Caveat:** gate labels come from anchor-DSP audio but it is applied to candidate-DSP audio. It holds
at the current policy; retrain if the policy's knobs move materially.

#### DEVICE RESULT — NEGATIVE, gate not shipped (Pixel 7, Zipformer path)

A/B on the same APK, threshold 0.0 (no-drop) vs 0.63:

| Clip | No gate | With gate | Delta |
|---|---|---|---|
| `bt_env_quiet_podcast` | **63.7%** (I=82) | **50.2%** (I=51) | **−13.5** |
| `hard_cafe_voodoo` | 188.2% CER (I=150) | 188.2% CER (I=150) | 0.0 (never fired) |

The +4.05 PC win **did not transfer**. On device the gate drops quiet real speech and never fires on
the chatter it was built for.

Likely cause: the gate was trained on features from the *PC mirror* of the audio chain, while the
device computes `silero_mean`/`crest_db` on audio processed by the real `SpeechGatedGainController`
(onset snap + 64× gain), which the mirror still lacks (BUG-1b). Same audio, different feature values.

**Decision: reverted** — `SegmentTrustGate.kt` removed, `SherpaZipformerThaiTranscriber.kt` restored,
asset deleted, app rebuilt and reinstalled (pre-gate behaviour).

**Next attempt must train on device-captured features**, not mirrored ones: log the 7 features per
segment on device (Dev-Mode telemetry), export, retrain, then A/B again.

Also note: `--modes onnx` is **SODA**, not Zipformer. The gate only exists on the Zipformer path
(`--modes zipformer_onnx`); an A/B with `onnx` silently measures nothing.

### L1 solver + solver-distilled policy — RESULT (overnight)

`solve_knob_labels.py`: 660 evals (12 device-legal combos × 55 clips, 41 min / 4 workers).
**36 of 55 clips show >2 points of spread** across knob choices — settings matter, per-clip optima vary
(df ranges from 0.0 for 16 clips to 0.36 for 8; eq is bimodal at 0.0 and 0.55).

`train_policy_from_solver.py` distilled those labels into the same `23→48→24→6` contract:

| Policy | Suite mean (with gate) |
|---|---|
| Champion (hand-authored labels) | **57.75%** |
| Solver-labelled | 57.68% |

**No gain → reverted.** Cause: labels are per *clip*, the net predicts per *frame*, so it can only learn
the clip average; distillation MAE for `dr`/`eq` was 0.11 / 0.19 because causal features barely predict
the per-clip optimum. Fix is finer label granularity (per utterance) or L2 augmentation — not more
training on the same labels.

Isolation on the device-accurate scorer: anchor 53.03 → no gate 53.73 (+0.70) → with gate **57.75**
(**+4.02**). The gate is doing the work; the knob network is barely beating hand rules.

### Retired clips — the answer key was wrong (2026-12-08)

The five 0% clips were scored against **auto-caption text, not ground truth**. Two independent engines
(Zipformer and Whisper) both failed them, and Whisper — a stronger ASR — did *worse*: zero output on
both `cafe_chatter` clips. Levels were healthy (−28…−36 dBFS, 52–78% speech frames), so this was never
an audibility problem.

The reference text is visibly corrupt. `bt_env_cafe_chatter` / `real_env_cafe_chatter`:

> เพาครับ อดไว่เขาไป**emos**หน้า ปุ่มร้ายไม่มาก ก็ก็ต่อต่อเด็กๆ ก็จะเป็นการิคลิ้มชีม …

Latin `emos` inside Thai, and `การิคลิ้มชีม` is not meaningful Thai. `drama_music` has an 18-character
reference for 24 s of music-led audio (14% speech frames).

**Action: retired, not deleted.** `retired: true` + `retired_reason` on the env entry; `build_clips`
skips them and prints why. Files stay on disk because `audio-lab/data/` is gitignored — deleting would
be unrecoverable.

- `bt_env_manifest.json`: `cafe_chatter`, `drama_music`
- `real_env_manifest.json`: `cafe_chatter`, `drama_music`
- `g1_env_manifest.json`: `g1_drama_music`

`hard_cafe_voodoo` was **kept**: 52% speech frames and Whisper partially matched its reference (0.26
overlap), so it is hard rather than broken.

**Consequence:** every historical mean was computed with 5 corrupt references in it. Re-baseline before
comparing anything to the old numbers.

### Benchmark repair progression (same model, only the answer key changed)

| Clip set | Anchor | Candidate | Δ |
|---|---|---|---|
| 55 clips (5 corrupt refs) | 53.03% | 57.75% | +4.71 |
| 50 clips (retired 5 auto-caption clips) | 58.34% | 63.08% | +4.74 |
| **47 clips (also retired e2e auto-captions)** | **59.86%** | **65.23%** | **+5.37** |

**+7.5 points of "accuracy" recovered without touching the model.** That is a larger gain than every
modelling change in this document combined, and it says the benchmark was measuring the answer key.

`e2e` was retired because the reference runs at 20–34 chars/sec (impossible for Thai speech), contains
`&gt;&gt;`, mixed Latin (`for`, `คอction`, `sequนงาน`) and duplicated sentences. The manifest is
untouched — `RETIRED_SUITES` in `full_suite.py` skips it for ASR scoring; the e2e translation scripts
still read the manifest directly.

Remaining worst rows on the clean set: `heavy_thai_news_report` −7.50, `set4-fresh/cafe_music` −3.23,
`set5_overlapping_restaurant` −2.95. No catastrophic rows left.

### Can the failing clips be recovered? — RESULT

**Oracle first.** Whisper *medium* (a far stronger ASR than Zipformer) on the same audio:

| Clip | Whisper CER | Ref overlap | Interpretation |
|---|---|---|---|
| `hard_cafe_voodoo` | 103.9% | **0.24** | partially present — the reference describes some of it |
| `hard_cafe_afterrain` | 83.0% | **0.07** | **not the referenced speech** (heard: "เตอร์, บอส, ..." TV-style dialogue) |

**Full-strength denoise sweep** (Zipformer, scored against the reference):

| Clip | df 0.4 | df 0.7 | **df 1.0** |
|---|---|---|---|
| `hard_cafe_voodoo` | 0.0% | 0.0% | **21.1%** (insertions 159 → 11) |
| `hard_cafe_afterrain` | 10.2% | 11.4% | 6.2% |

**Verdict:**
- `hard_cafe_voodoo` is **recoverable** — but only at `df = 1.0`, which the policy cannot emit (bands cap at 0.36).
- `hard_cafe_afterrain` is **not recoverable** — even Whisper finds only 7% of the reference. Retire it.

### The real finding: `df = 1.0` is missing from the action space

Same comparison across the noisy clips:

| Clip | df 0.24 | df 1.0 | Δ |
|---|---|---|---|
| `heavy_thai_street_khaosan` | 32.8% | **60.4%** | **+27.7** |
| `hard_cafe_voodoo` | 0.0% | **21.1%** | **+21.1** |
| `set4-fresh/cafe_music` | 81.5% | 59.7% | −21.8 |
| `set4-hard/stress_loud_cafe_chatter` | 65.1% | 50.5% | −14.5 |
| `set5_overlapping_restaurant` | 44.6% | 30.2% | −14.4 |
| `bt/busy_street` | 69.4% | 57.4% | −12.0 |
| `set3/cafe_crowd` | 47.4% | 46.2% | −1.3 |

Full suppression is worth **+28 on one clip and −22 on another** — a genuinely per-clip decision, i.e.
exactly what a learned policy is for. But the device's df bands top out at 0.36, so the network can
never choose it, no matter what it learns.

**Next experiment:** add `0.6` and `1.0` to the df bands in `kotlin_quantize`, extend the solver grid to
match, re-solve and retrain. The action space currently excludes the setting that rescues the worst
clips.

#### RESULT — wider action space tried, failed (61.50% vs 65.23%), reverted

Bands extended (`0.14 / 0.24 / 0.36 / 0.60 / 1.0`), solver re-run with 20 combos/clip (940 evals,
62 min), policy retrained (df MAE 0.038), evaluated:

| | Suite mean |
|---|---|
| Champion (df capped at 0.36) | **65.23%** |
| Wider bands + retrained policy | 61.50% |

Ladder collapsed (`m30` −33.4, 667 deletions): the new policy over-applied full denoise to quiet
speech. Champion re-verified at 65.23% with the wider bands in place — its raw df never exceeds 0.45,
so the added bands are inert for it.

**Why it failed — the deeper finding.** With 20 combos measured, the optimal df per clip is bimodal and
**not predictable from the signals we have**:

```
best df:  0.0 ×17   0.24 ×6   0.36 ×6   0.60 ×4   1.0 ×14
```

Identical YAMNet priors produce opposite decisions:

| Clip | prior (sp/music/noise) | best df |
|---|---|---|
| `set5_thai_drama_bgm` | 0.45 / **0.55** / 0.18 | **0.60** |
| `set3/music_dialogue` | 0.45 / **0.55** / 0.18 | **0.00** |
| `set3/transit_rumble` | 0.45 / 0.05 / **0.55** | **1.00** |
| `set5/overlapping_restaurant` | 0.60 / 0.12 / 0.38 | **0.00** |

So the blocker was never the action space — it is the **input features**. Summary acoustics cannot tell
"foreground speech" from "background chatter over music", and that is the distinction the decision
depends on. Widening the bands made the choice available but not learnable.

Anything that fixes this needs a representation of *which voice is foreground* — a spectrogram-level
classifier, a speaker-dominance measure, or decoder-side evidence — not more scalar features.

### Three more nulls: decoder, segmentation, confidence selection (2026-12-09)

**Decoder sweep** — `max_active_paths` × `blank_penalty`, 9 combos on the fast tier:

| paths | blank | mean |
|---|---|---|
| 4 | 0.0 | 60.19% |
| 4 | 0.5 *(current)* | 60.14% |
| 2 | 0.5 | 59.69% |
| 8 | 0.5 | 59.40% |
| 8 | 1.0 | 58.04% |

Best case **+0.05** — noise. The decoder was already tuned correctly. Higher blank penalty trades
deletions for insertions almost 1:1 (D 558→602, I 559→628).

**Segmentation sweep** — hangover × VAD threshold, 9 combos:

| hangover | threshold | mean |
|---|---|---|
| 550 ms | 0.35 | 60.40% |
| 350 ms | 0.45 *(current)* | 60.14% |
| 250 ms | 0.35 | 59.71% |

Best case **+0.26** — noise. Longer hangover buys fewer insertions (574→527) and pays in deletions
(334→395). The 350 ms / 0.45 setting is already on the plateau.

**Confidence selection between dry and fully-denoised decode** — decode both, keep the higher mean
log-prob per clip:

| clip | dry | full-denoise | picked |
|---|---|---|---|
| `hard_cafe_voodoo` | 0.0 | **21.1** | 0.0 ❌ |
| `set3/music_dialogue` | 58.1 | 59.6 | 58.1 ❌ |
| `set5_thai_drama_bgm` | 87.6 | 85.8 | 85.8 ✅ |

Mean gain **−0.15**. Log-probability measures fluency, not correctness — the decoder is *more*
confident about its wrong dry transcript. This also explains why the earlier logprob gate feature
failed.

**Conclusion:** the segmentation, decoder and confidence layers are saturated. Remaining headroom is
in the acoustic model or in fusion (ROVER), not in these knobs.

### Target-Speaker Extraction (VoxLock) — tested, REVERTED (2026-12-09)

**Model:** VoxLock (Apache-2.0, [arbazsiddiqui/voxlock](https://github.com/arbazsiddiqui/voxlock)) via
sherpa-onnx 2.0.3 — `enroll.onnx` 12.5 MB + `chunk_int8.onnx` 66.6 MB = **79 MB**, 16 kHz, streaming,
LSTM state across chunks. Auto-enrolment: with no voice sample it isolates the loudest 3 s within the
first 15 s. **Latency on this PC: RTF 0.44×** (2 threads), i.e. faster than real-time here.

Tested as a front-end before the DSP chain, dry/wet blend at 0.0 / 0.5 / 1.0, nine clips:

| clip | dry | blend 0.5 | full wet | Δ at wet |
|---|---|---|---|---|
| `heavy_thai_street_khaosan` | 34.4 | 39.0 | **57.9** | **+23.5** |
| `stress_loud_cafe_chatter` | 65.1 | **67.7** | 56.7 | −8.4 (−1.6 at 0.5) |
| `set5_thai_drama_bgm` | 87.1 | 87.1 | 88.0 | +0.9 |
| `heavy_thai_podcast_solo` | 93.1 | 93.1 | 93.1 | 0.0 |
| `set3/cafe_crowd` | 48.9 | 37.4 | 44.3 | **−4.6** |
| `set5_overlapping_restaurant` | 46.4 | 44.8 | 45.4 | −1.0 |
| `set4-fresh/quiet_convo` | 89.5 | 87.8 | **85.9** | **−3.6** (clean speech hurt) |
| `bt/busy_street` | 70.3 | 56.0 | **54.0** | **−16.3** |
| `hard_cafe_voodoo` | 0.0 | 0.0 | 0.0 | 0.0 |

Mean over the nine: dry 59.4 → wet 58.4 → blend 57.0.

**Failed all three keep criteria:**
1. No net improvement on the suite (mean −1.0 at full wet, −2.4 at 0.5).
2. Subsets regress far beyond 0.5 points — `busy_street` −16.3, `cafe_crowd` −4.6, clean `quiet_convo`
   −3.6. Clean speech is the thing we must not break.
3. 79 MB and 0.44× RTF on a desktop CPU. A Pixel 7 would be several times slower; that is not a live
   HUD budget on top of a 150 MB ASR model.

**Why it fails — and what it proves.** TSE clearly *can* work: `khaosan` gained +23.5, the largest
single-clip gain measured in this project. The failure mode is enrolment: with no voice sample VoxLock
locks onto the loudest speaker in the first 15 s, which is the target on `khaosan` but a bystander on
`busy_street` (hence −16). That is the same "which voice is the foreground" problem that sank the
scalar-feature policy, now with a much better tool attached.

**Free next step if this is ever revisited:** TSE + an explicit 3 s enrolment phrase spoken by the
user (one-time, per conversation) instead of loudest-speaker auto-enrolment. VoxLock already accepts a
`voice_sample`; what is missing is a UX for capturing one. That is a product decision, not a research
question.

**Reverted:** `tse_stage.py` and `audio-lab/models/voxlock/` (79 MB) removed. No app changes were made.





### `heavy_thai_news_report` −7.50 — the gate, not the policy (and the bypass failed)
Without the gate the clip scores **80.9%**; the policy is fine. The gate drops **2 of 6 segments**
(80.9 → 71.7), all of them long valid news segments.

Attempted fix: a clean-scene bypass (`speech ≥ 0.60, music < 0.15, noise < 0.20` → don't gate),
mirroring the DSP's clean-room bypass. Result: **64.62% vs 65.23% — worse, reverted.** It also switched
the gate off on `g1_quiet_podcast` (prior 0.70/0.04/0.10), which was gaining +13.9 from it. The prior
vector cannot separate "clean and helped by the gate" from "clean and hurt by it".

Decision: accept the −9.2 on this one clip as the price of +13.9 on g1 and +18.5 on the ladder. If it
matters later, the fix is a segment-level confidence feature (e.g. decoder logprob), not a scene gate.





#### Five clips score 0.00% for *both* anchor and candidate

`hard_cafe_voodoo` (I=160) · `bt/cafe_chatter` (I=96) · `real/cafe_chatter` (I=87) ·
`bt/drama_music` (I=13) · `g1_drama_music` (I=60).

Zero deletions, large insertions — the decoder transcribes background chatter/music and misses the
actual speaker. **This is not a policy-knob problem**: the anchor and the net fail identically, so no
df/dr/eq/hangover setting can fix it. It is the known background-emission issue (`MEMORY.md` B26) and
it costs 5 of 49 clips = 10% of the corpus. Highest-value non-policy fix available.


### Superseded — legacy scorer (whole-clip decode, continuous knobs), 2178 s

Kept only to show how far the numbers moved once the scorer matched the device. Do not compare
these against the v3 table above.

| Suite | Clips | Anchor | Candidate | Delta | Verdict |
|---|---|---|---|---|---|
| set5 | 4 | 74.58% | 76.20% | +1.62% | better |
| set3 | 4 | 51.85% | 52.08% | +0.23% | flat |
| set4-hard | 5 | 77.48% | 77.09% | −0.38% | flat |
| set4-fresh | 5 | 89.40% | 89.72% | +0.32% | flat |
| **hard** | 6 | 38.25% | 36.05% | **−2.21%** | **worse** |
| bt | 4 | 39.33% | 39.84% | +0.50% | better |
| g1 | 2 | 30.10% | 30.10% | +0.00% | flat |
| real | 4 | 37.04% | 37.11% | +0.07% | flat |
| e2e | 3 | 23.30% | 27.21% | +3.91% | better |
| set1 | 1 | 33.83% | 35.91% | +2.08% | invalid (BUG-2) |
| set2 | 1 | 25.19% | 37.18% | +11.99% | invalid (BUG-2) |
| ladder | 6 | 25.05% | 25.57% | +0.52% | invalid (BUG-2) |
| short | 4 | 100.00% | 100.00% | +0.00% | flat |
| **ALL** | **49** | **53.36%** | **53.87%** | **+0.51%** | |

Worst rows: `hard_cafe_voodoo` **−18.42%** (D=45) · `ladder/et1_m30` −12.31% (D=528) ·
`stress_distant_reverb` −3.88% (S=67).

### Cycle cost — before / after the fast engine

| Path | Wall clock | Notes |
|---|---|---|
| Legacy, fast tier (10 clips) | 414 s | 3 DSP chains, models reloaded per clip |
| Legacy, full (49 clips) | 2178 s | 36 min |
| **New engine, fast tier cold** | **77 s** | includes 7 anchor computations |
| **New engine, fast tier warm** | **~25–30 s** | anchors cached |
| **New engine, full warm** | **313 s** | 49 clips × 4 workers (measured) |
| Early abort on a hard regression | **23 s** | stopped at clip 3 of 49 |

Equivalence proof: the new engine reproduced the legacy numbers **row for row** on all 10 fast-tier
clips (cafe −0.43, whisper +2.87, distant +0.47, set1 +2.08, set2 +11.99, overall +2.14).

Speedup sources, all legitimate: anchor cached (deterministic), models loaded once (stateless),
`v3_zero` diagnostic chain dropped, clips in parallel, canary order + abort (a −18% clip cannot be
rescued by the remaining 46).

**Decision: SEED.**
**Next action:** `hard_cafe_voodoo` −18.42% is a real model failure, not a measurement artefact —
investigate before training anything new.
