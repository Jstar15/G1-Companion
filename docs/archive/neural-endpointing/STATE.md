# STATE — resume here (fresh session handoff)

Paste this file at the start of a new session. It replaces re-reading the transcripts.

## Objective

Make the G1 glasses app transcribe speech accurately in any environment, hands-off. A 12 KB ONNX
policy on the phone chooses DSP (denoise/dereverb/EQ/HPF) and utterance timing (hangover, flush) from
causal features. Trained on CPU; kept only if the phone measurably improves.

**Definition of done:** no environment worse than champion, quiet ladder flat, 0 cloud calls,
< 5 ms/frame, every keep justified in `logs/generations.jsonl`.

## Where we are (2026-12-08 16:20)

| Item | State |
|---|---|
| Scorer | **v3 — device-accurate** (Silero segmentation, quantised knobs, YAMNet priors, decode filters) |
| Baseline | Anchor 59.86% · **with gate 65.23%** (47 clips, transcript-clean set, device-accurate scorer) |
| Gate | `models/utterance_gate.json` — LR, 7 features, threshold 0.65, LOOCV AUC 0.797. **+4.02 pts** |
| Solver | 660 evals / 55 clips, 36 clips show >2 pts knob spread. Per-clip labels gave **no policy gain** (reverted) |
| Champion model | `audio-lab/models/adaptive_audio_policy_v3.onnx` (unchanged, 12 KB) |
| Segment labels | **done** — 543 segments / 55 clips; 384 useful, **159 hallucinated (29%)** in `logs/segments/segments_v1.jsonl` |
| Credit balance | $1.69 — off-peak until 01:00 UTC (peak is 01–04 and 06–10 UTC, 2×) |

Full numbers: **`BACKLOG.md` §4**. Plan: **`FINAL_PLAN.md`**. Do not re-derive them.

## Non-negotiable measurement invariants

The scorer was wrong three times today; each error flipped a verdict. Never score without these:

1. **Segment** like the device (250 ms pre-roll, 350 ms hangover, 450 ms min, 10 000 ms max,
   RMS 0.004). Whole-clip decode is invalid *and* OOMs on 117 s clips.
2. **Quantise knobs** to the device's discrete bands before scoring (`--quantize-df`). A 0.0009
   difference in `dr` changes a clip from 18% to 37%.
3. **YAMNet priors** per environment — zero vectors are out-of-distribution input.
4. **Compare on the same 55 clips**, anchors cached in `logs/suite/anchor_cache.json`.

## Where we are (2026-12-08 overnight)

**Read `MORNING_REPORT.md` first** — it has the full tables, the keep/revert decisions and the next
three actions. Summary: the scorer is now device-accurate (0.9 pts from the phone on the one clip
measured both ways); gate = +4.02 pts on PC; policy = +0.70; solver-labelled retrain = no gain and was
reverted. Nothing shipped to the device.

## Next step — device-blocked

Steps 3 and 4 are **done** (gate trained, integrated, measured at +4.05). The remaining steps need the
phone or the app:

1. **Step 5** — implement `utterance_gate.json` in Kotlin (12-float dot product, <0.05 ms) behind a
   flag, run the Pixel ladder, confirm the +4.05 survives on device.
2. **Step 6** — wire `silenceHangoverSamples` + `flushDelayMs` (currently `vadSilenceFrames` is dead
   code — see BUG-6).
3. **Steps 7–8** — hangover solver + 8-output policy. No score change until the app consumes `out[7]`.
4. **Step 9–10** — device ladder, keep/revert.

PC-side work is complete: **56.81% vs 51.24% anchor**. Do not train an 8th output before the app can
use it.

### What the gate did (detail)

Gate: logistic regression, 11 features, threshold 0.58, LOOCV AUC 0.791 on the segments the device
already admits (silero_peak ≥ 0.60). It wins on *character savings* (+6.8% vs +2.2% for a raw peak
threshold), not on AUC.

Two traps, both measured:
- threshold 0.69 destroys quiet speech (`set5_distant_whisper_reverb` 79.5 → 53.3). Simulate the
  suite metric over thresholds before picking one: `0.58` = +4.5 mean, worst clip −2.4.
- combining the gate with the device decode filters caused 12/12 false drops on `short/m24`
  (95.7 → 0%) because the filters' RMS guard fires while the PC AGC mirror is frozen (BUG-1b).
  Filters are off by default and fix nothing on the hard clips.


## Commands

```powershell
cd G1-Companion\audio-lab
& .\.venv\python.exe full_suite.py --tier full --jobs 4 --quantize-df --trust-gate --abort-below 0 --label gen1
& .\.venv\python.exe full_suite.py --tier full --jobs 4 --quantize-df --abort-below 0 --label gen0   # no gate
& .\.venv\python.exe train_utterance_gate.py --label v1
& .\.venv\python.exe build_segment_labels.py --label v1                              # ~12 min
```

`full_suite` aborts early on a hard regression (`--abort-below -6`), prints the table, and writes
`logs/suite/suite_<label>.json`. Read the JSON, not the stdout.

## Decision rule

```
KEEP   if fast-suite mean delta > +0.5%  AND  no device rung Del regression > 3
REVERT otherwise  →  git checkout -- audio-lab/models/
```

One change per generation. Never commit on PC alone — the phone is the verdict.

## Open bugs (do not "fix" them blind)

- **BUG-1b** — the PC AGC mirror lacks the device's onset snap, so the device's 64× gain is unsafe in
  the mirror. Constants alone made `distant_soft` worse (67.61→62.91). Port snap + prob gate +
  deadband as one unit before touching `to_16k_agc`.
- **BUG-6** — `vadSilenceFrames` and `isCloudVadEnabled` are dead (never read). `out[2]` target is
  discarded. Wire or delete in P1.
- **E2** — hangover labels need the solver; the device quantises hangover in *samples*, so score the
  exact integer.

## File ownership (two agents active — do not edit the other's files)

| Mine | Other session |
|---|---|
| `suite_engine.py`, `full_suite.py`, `build_segment_labels.py` | `generation_loop.py`, `diag_endpointing.py` |
| `plan/neural-endpointing/*.md` | `app/src/main/java/...` (until device phase) |

## Cost discipline

Training costs nothing (local CPU). Conversation is the expense: cost scales with context size, so
report from JSON summaries in ≤20 lines, not by dumping tables.
