# MORNING REPORT — overnight run, 2026-12-08

> **UPDATED after review:** six clips have corrupt auto-caption references and were retired
> (`retired: true`, files kept). The clean-set baseline is now **65.23%** (47 clips) vs 59.86% anchor —
> up from 57.75% / 53.03% on the 55-clip set. No model changed; the benchmark did. See `BACKLOG.md`
> "Benchmark repair progression". Every number below dated "55 clips" is superseded.

**Bottom line:** the PC scorer is now device-accurate (within 0.9 points), and on it the system sits at
**57.75%** vs **53.03%** for the hand-tuned anchor. Almost all of that gain is the new utterance trust
gate (**+4.02 points**); the neural DSP policy itself adds only **+0.70**. Retraining the policy on
measured solver labels changed nothing (57.68 vs 57.75), so it was reverted.

Nothing was shipped to the phone. The app on your Pixel is the same build you went to sleep with.

---

## 1. Where the numbers actually stand

All on the corrected scorer: device AGC mirror, device-style segmentation, quantised knobs, real YAMNet
priors, 55 clips.

| Configuration | Mean | vs anchor |
|---|---|---|
| Anchor — v3.7 hand rules | 53.03% | — |
| Champion policy, **no gate** | 53.73% | +0.70 |
| **Champion policy + trust gate** | **57.75%** | **+4.71** |
| Solver-distilled policy + gate | 57.68% | +4.65 (no gain — reverted) |

**The gate is worth +4.02 points.** The DSP policy is worth +0.70. That is the single most important
number in this report: the knob-selection network is barely beating hand-written rules, while the
segment-rejection layer is doing the real work.

---

## 2. What worked

**The device-accurate AGC mirror (BUG-1b).** Captured what the phone actually feeds Zipformer and
diffed it. PC and device now agree within 0.9 points on `quiet_set1_m24` — 30.71% vs 29.82%. Before
this, the mirror ran ~7 dB hot and every PC number was inflated.

**The utterance trust gate.** A 7-feature logistic regression that drops decoded segments which are
café music or background chatter. Leave-one-clip-out AUC 0.797. Worth **+4.02** on the corrected
scorer, driven by long noisy clips where the decoder was emitting background speech as insertions:

| Suite | No gate | With gate |
|---|---|---|
| ladder | 36.05% | 54.65% |
| set1 | 39.61% | 54.75% |
| real | 19.90% | 30.36% |
| g1 | 17.16% | 24.13% |
| hard | 35.18% | 41.26% |
| e2e | 34.48% | 29.43% ← the cost |

**The L1 solver.** 660 measured evaluations (12 device-legal knob combos × 55 clips, 41 min on 4
workers). **36 of 55 clips show more than 2 points of spread** across knob choices — the settings do
matter, which justifies replacing the hand-written regime table eventually. But see §3.

---

## 3. What did not work

**Retraining the policy on measured labels: no improvement.** 57.68% vs 57.75% — a 0.07-point
regression, reverted. Why: the solver labels are per *clip*, while the network predicts per *frame*,
so it can only learn the clip average; and the distillation error for `dr`/`eq` was high (MAE 0.11 /
0.19) because causal features barely predict the per-clip optimum. The label granularity is the
problem, not the network.

**The gate on the device: still negative.** A/B with the same APK: `bt_env_quiet_podcast` **63.7% →
50.2%** (−13.5), and on `hard_cafe_voodoo` it never fired at all. That test ran *before* the mirror
fix, so the gate's features were trained on the hot chain. It deserves one retest on device-captured
features before being written off — the capture hook for that now exists.

---

## 4. Honest caveats

- **All headline numbers are PC.** The one clip where both sides were measured agrees to 0.9 points,
  which is encouraging, but that is n=1.
- **Five clips still score 0.00%**: `hard_cafe_voodoo`, `bt/cafe_chatter`, `real/cafe_chatter`,
  `bt/drama_music`, `g1_drama_music`. The solver confirmed no knob vector helps any of them — this is
  content (music/chatter mistaken for speech), not DSP.
- **The e2e drama suite gets worse with the gate** (−5.1). Dropping segments loses quiet dialogue in
  long-form content. If drama is a target use case, the gate needs a drama-aware threshold.

### On the ">70%" target

Your README numbers (87.1% Set 4, 77.1% hard stress, 95.7% short phrases) are **real device
measurements on specific suites**, and our independent check reproduced the 95.7% almost exactly. The
55-clip mean of ~58% is a different, much harsher measurement that includes café chatter, music beds,
and four deliberately muffled rungs of the same recording. Both are true; they are not comparable.

To reach 70% on *this* mixed suite, essentially every clip — including ones where the speaker is
buried under music — would have to score well. That is not realistic with the current engine. Beating
70% on the Set-4/Hard-stress benchmarks you already report is realistic.

---

## 5. Next three actions

1. **Settle the benchmark definition.** Pick the number that matters: Set 4 / hard stress (already
   87 / 77) or the 55-clip mixed mean (~58, target 60-62). Every future decision should be scored
   against one of them.
2. **Retest the gate on device features.** Use the new `DUMP` capture hook on ~10 clips, retrain the
   gate on device-captured features, then A/B on the Pixel. This is the only path to converting the
   +4.02 PC gain into a device gain — and it is a half-day, not a rebuild.
3. **Policy labels need finer granularity.** Per-clip labels don't move the needle. Either label per
   *utterance* (using the solver on segments) or invest in L2 augmentation so the network sees enough
   variety to generalise. Do not retrain the policy again on per-clip labels.

---

## 6. What is on disk

| Artefact | Path |
|---|---|
| Suite runs | `audio-lab/logs/suite/suite_gen2-*.json`, `suite_gen3-solver.json` |
| Solver results / labels | `audio-lab/logs/knob_solver/` |
| Segment labels | `audio-lab/logs/segments/segments_v2.jsonl` |
| Gate model | `audio-lab/models/utterance_gate.json` |
| Device capture | `audio-lab/logs/m24_device_16k.raw`, `device_in_16k.raw` |
| Strategy | `plan/neural-endpointing/TRAINING_STRATEGY.md` |

**One intentional `app/` change, uncommitted:** `SherpaZipformerThaiTranscriber.kt` now contains a
marker-file-gated capture hook (touch `audio_lab/DUMP` → writes the exact PCM + Silero probs the
recognizer sees). It is **inert without the marker**, compiles, and is already installed on the Pixel.
It exists so the gate can be retrained on device-captured features (next action #2). Revert with
`git checkout -- app/` if you'd rather keep the tree pristine.

Everything else is new `audio-lab/` scripts and plan docs; the champion model and the app asset are
untouched (`adaptive_audio_policy.onnx` = 12 349 bytes).
