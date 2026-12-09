# Training Strategy — getting the most out of 55 clips and a CPU

The question this answers: *how do we train these models optimally on all our test data, on the PC?*

Short version: you cannot train on what you score on, but you can use **every clip for both** by
rotating. That, plus augmentation and solver-derived labels, is how 55 clips (~45 min of audio) become
enough supervision for a 12 KB net.

---

## 1. The constraint, stated plainly

| Role | What it may touch |
|---|---|
| **Train** | Anything except the clip currently being scored |
| **Select** (choose thresholds / hyperparameters) | A rotation fold |
| **Report** (headline number) | The same rotation, aggregated |

The dishonest version of "train on all our test data" is a model that has seen every clip and reports a
score from memory. The honest version is **k-fold rotation**: each clip is test exactly once, and the
reported mean is over all 55. Same data, no self-deception.

At 55 clips the fold cost is trivial — training is 60 s; decoding dominates.

---

## 2. What the models are trained on today

| Model | Training data | Labels | Eval |
|---|---|---|---|
| `adaptive_audio_policy.onnx` (6 knobs) | synthetic corpus: 14 clean utterances × 17 regimes × 3 noise beds | **hand-authored** target tuples | real clips |
| `utterance_gate.json` (11 → 7 features) | 543 segments from the 55 real clips | derived (transcript vs reference) | leave-one-clip-out |

The policy has **never** been trained on real speech. Its labels are a human prior ("café → dr 0.80").
That is the biggest single limitation: the labels encode opinion, not measurement.

---

## 3. Four levers, in order of expected value

### L1 — Solver labels from real clips (highest value)

Replace the hand-authored tuples with **measured optima**: for each clip, grid the knob vector, decode
with Zipformer, keep the top-k by CER (ties → less processing).

- Cost: 55 clips × ~24 combos × ~8 s ≈ **3 h CPU**, cached per (clip, knobs).
- Why it wins: supervision comes from real Thai speech in real rooms, and it captures interactions the
  regime table can't express (df × dereverb).
- Guardrail: per-clip CRR is a step function — use top-k mean, never argmax; and never let a clip's
  own labels train the model that is scored on it.

### L2 — Augmentation: 55 clips → thousands

Each transform preserves the transcript, so labels stay exact and free:

| Transform | Range | Teaches |
|---|---|---|
| Level ladder | −0 … −36 dB in 3 dB steps | AGC corridor, quiet speech |
| Noise mixing | SNR −5 … +30 dB, real beds | denoise decisions |
| Time-stretch | 0.85 – 1.15× | speaker pace (language/speaker robustness) |
| RIR convolution | RT60 0.3 – 0.9 s | dereverb |
| Mic simulation | BT HFP 220–3400 Hz, G1 LC3 rolloff | per-mic policies |
| Speed/pitch | ±5 % | voice variety |

- 55 clips × 12 levels × 6 SNRs ≈ **4 000 clips**, before stretching.
- Cache renders by recipe hash; never re-render what hasn't changed.

### L3 — Leave-one-clip-out, or 5-fold

Train on 54, score the held-out one, rotate. 55 × 60 s ≈ **1 h** of pure training, parallelisable.

- The gate already does this (that's why its AUC is trustworthy).
- The policy should too. Today it is trained once on synthetic and never rotated, so its reported
  improvement has no variance estimate.

### L4 — Model shape last, not first

The net is 12 KB with ~1 400 params. With 543 gate segments and ~4 000 augmented clips, capacity is not
the bottleneck — labels and coverage are. Do not add layers until L1–L3 plateau.

---

## 4. The objective, and where error actually comes from

Device CER is what matters. Decompose:

```
device CER = solver error  +  distillation error  +  distribution shift  +  measurement error
```

- **Solver error**: CER is a step function; many knob vectors tie. → top-k mean, integer ties.
- **Distillation error**: the net sees causal features only, the solver sees the whole clip. Labels
  must be the best action *given the features at t*, or the net learns to cheat.
- **Distribution shift**: PC chain ≠ phone chain. Now measured to **0.9 points** on `quiet_set1_m24`
  after BUG-1b — acceptable, but it is a floor on accuracy claims.
- **Measurement error**: the four invariants in `CLAUDE.md` §5. Three separate bugs today each moved a
  headline number by more than any model change has.

---

## 5. Recommended order

| # | Step | Cost | Gate |
|---|---|---|---|
| 1 | L1 solver on 55 clips | ~3 h CPU | ≥3 distinct optima per knob band |
| 2 | L2 augmentation pass | ~2 h CPU | every clip has ≥20 variants |
| 3 | L3 LOOCV training | ~1 h | mean ± std across folds, not a single number |
| 4 | Final fit on all folds | 60 s | only after hyperparameters are frozen |
| 5 | Device spot-check | 2 runs | must land within ~1.5 points of PC |

Steps 1–4 cost **no tokens** — they are local compute. The expensive part is deciding what to run,
which is why the plan is written down here.

---

## 6. What "optimal" should not mean

- **Not** argmax over CER: the decoder is discrete, so argmax teaches noise.
- **Not** one giant model: 12 KB is already shippable; the win is in labels.
- **Not** training on the final scored clips: that reports memorisation as accuracy.
- **Not** a PC number as the headline: the phone remains the verdict (see the gate's +4.05 → −13.5).
