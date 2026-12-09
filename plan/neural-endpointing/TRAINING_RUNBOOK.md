> **SUPERSEDED — see [FINAL_PLAN.md](FINAL_PLAN.md).** Kept for history; the staging here is folded
> into §7 of the final plan.

# Training Runbook — 8-Output Policy on CPU

Executable companion to [PLAN.md](PLAN.md). Order matters: each stage produces the input the next
stage needs, and every stage has a stop condition so a bad run costs minutes, not a night.

**Rules for this runbook**
- No changes under `app/` until Phase 3. Training happens entirely in `audio-lab/`.
- **Never write to `audio-lab/logs/status.json`, `experiments.jsonl`, or `runs.jsonl`.** Another
  agent's run left `status.json` stale (`"state": "running"`, 84/84, 2461 s) — treat it as untrusted.
  Everything from this runbook goes to `audio-lab/logs/endpointing/`.
- One hypothesis per run. Change a regime, a solver value, or the net — not two at once.

---

## Stage A — Oracle bring-up (runtime budget)

The quality of every label depends on scoring with the **deployed** engine. Thai Zipformer INT8 is
the champion path; Whisper is only a fallback because its whole-clip behaviour diverges from live
(`v4`, −2.87%).

```powershell
$py = "G1-Companion\audio-lab\.venv\python.exe"
& $py "G1-Companion\audio-lab\eval_offline_thai_asr.py" --models zipformer-int8 --manifests set3_env_manifest.json
```

First run downloads `sherpa-onnx-zipformer-thai-2024-06-20` (~150 MB) to the script's tmp model dir.
**Stop condition:** it prints a per-clip `RTF` — record it, it sizes every later stage.

Budget rule: `solver_time ≈ clips × |H| × clip_sec × RTF`. With 308 clips, `|H| = 7`, 12 s clips,
RTF 0.3x → ~13 min. At RTF 1.0x → ~43 min. Both fit in one night; only the second needs caching.

---

## Stage B — Dataset (regimes + level ladder)

Add the new regimes **without editing the shared `train_v3_multiknob_policy.py`** — import
`build_dataset`'s helpers into the new `audio-lab/endpointing_dataset.py` and extend there, matching
how Stage D redefines the head rather than editing it. (Earlier wording said "extend the shared
table"; that contradicts Stage D and risks a merge conflict with any other agent working in
`audio-lab/`.)

The current regime table bottoms out at `-49 dBFS`, while the new AGC corridor is roughly
**−52 … −64**.

| Add | `sp_db` | Bed / SNR | Purpose |
|---|---|---|---|
| quiet_corridor_1..5 | −52, −56, −58, −60, −62 | none / room, SNR 10–14 | The corridor opened by `silenceGateDb=-64`, `maxGain=64x` |
| hot_end_1..2 | −20, −18 | none, SNR 30+ | −2 dBFS limiter / clipping behaviour |
| (existing) | −22 … −49 | street / cafe / music | Unchanged, keeps the DSP labels honest |

Two level augments, not interchangeable:

| Augment | Operation | Tests |
|---|---|---|
| **A. Clip attenuation** | −N dB on the fully mixed clip (`build_quiet_ladder.py` semantics) | Absolute level with constant SNR — mirrors the device ladder |
| **B. Level at fixed SNR** | `sp_db` moved, bed moved with it | Level *and* floor together — the realistic quiet-room case |

Augment A is for **validation anchors**. Augment B is for **training rows**. Mixing them silently
produces a model that only works on one of the two.

**Stop condition:** `X.shape[1] == 23`, `Y.shape[1] == 8`, and every cell finite. Print the per-regime
`sp_db` histogram; a missing corridor value means the table edit didn't apply.

---

## Stage C — Solver: optimal hangover per clip

New: `audio-lab/solve_endpointing_labels.py`. Nothing else needs to exist for this to run.

```text
for clip in training_corpus:
    for h in {250, 325, 400, 475, 550, 625, 700} ms:
        seg  = segment(clip, pre_roll=250ms, silero_thr=0.45, min_utt=450ms, hangover=h)
        cer  = thai_cer(decode_zipformer(seg), gold)
    label = top_k_mean(normalize(h)) over h within 1.0 CER point of argmin
```

Four decisions that make or break the labels:

1. **Score with Zipformer, not Whisper** — the solver must optimise the engine you ship.
2. **Mirror the device guards first.** `segment_audio` must apply `min_utt_rms = 0.004`
   and `HALLUCINATION_GUARD_MIN_RMS = 0.025` (see PLAN.md B4). Measured on `cafe_crowd`: all four
   segments decode at −36.5 dBFS, so without the guard the PC oracle scores 50.4% CER on audio the
   device discards entirely.
3. **Exclude `cafe_crowd` from hangover labels** (PLAN.md B5): 98.3% coverage, zero drops, and
   350 ms is already the optimum (52.1 / **50.4** / 59.8 / 59.8% CER at 250 / 350 / 550 / 700 ms).
   It cannot teach `out[7]` anything.
4. **Top-k mean, not argmax.** Thai CER is a step function of decoder decisions; dozens of settings
   tie at the same integer error count. Distilling the argmax teaches label noise.
5. **Assign labels only at pause frames** (`sileroProb < 0.35`). Outside a pause the hangover choice
   changes nothing, so training on those frames is 90% noise. Mask the loss there.
6. **Ties break toward the shorter hangover** — never pay latency for an equal CER.

Labels for `out[6]` (flush delay) are **pinned to the current rule** this pass: normalise 900 ms →
`0.5`. There is no cheap way to supervise a transcript stabiliser from CER; see Phase 4. Pinning it
means the exported net reproduces today's timing exactly while the contract is already 8-wide.

**Stop condition:** the CER-vs-hangover curve is monotone-ish per clip and at least 3 distinct optima
appear across clips. If every clip picks 350 ms, the labels carry no signal — the level ladder did
not actually move the speech.

---

## Stage D — Train + export

New: `audio-lab/train_endpointing_policy.py` (imports the helpers from `train_v3_multiknob_policy.py`,
redefines the head at 8 outputs rather than editing the shared file).

- trunk unchanged: `23 → 48 (LayerNorm, ReLU) → 24 (ReLU) → 8 (Sigmoid)`
- loss: Huber on 0..5 (as today) + Huber on 7, **masked to pause frames** + 0 loss on 6 (pinned)
- expose `FEATURE_DIM` and verify `23` against `CausalAudioFeatureExtractor.FEATURE_DIM + 3`
- export `audio-lab/models/adaptive_audio_policy_v3.onnx`, then `onnx.checker`
- write `logs/endpointing/{run_id}.json`: val loss, per-knob MAE, predicted-hangover histogram

**Stop condition:** predicted-hangover histogram has ≥ 4 populated values and per-knob MAE on
`out[7]` < 0.15 (≈ 67 ms). A single spike means the net learned the dataset mean — check the mask.

---

## Stage E — Evaluation (gates before any device work)

Score the same held-out sets with **fixed 350 ms** (today) vs **predicted hangover**:

```powershell
& $py "G1-Companion\audio-lab\eval_offline_thai_asr.py" --models zipformer-int8 --manifests set2_val_manifest.json,set3_env_manifest.json,set5_extreme_manifest.json
```

| Gate | Threshold |
|---|---|
| Held-out CER, predicted vs fixed 350 ms | no regression > 0.5% on any single environment |
| Mean held-out CER | strictly better, or equal with shorter mean hangover |
| Mean flush latency | must not increase more than 40 ms |
| `out[0..5]` behaviour | unchanged within 0.05 MAE vs champion (this run only touches 7) |
| ONNX latency (PC) | < 1 ms / frame (device budget is 5 ms) |

**Stop:** if `out[7]` wins on training regimes but loses `set5_extreme`, the corridor labels are
overfit to synthetic level — widen Augment B, do not tune thresholds by hand.

---

## Stage F — Handoff (deferred until `app/` is free)

Copy + parity + device ladder live in `PLAN.md` Phase 3. Do not start until the other agent's
`AutoAudioEnvironmentEngine.kt` / `SpeechGatedGainController.kt` / `run_phone_benchmark.py` changes
are committed.

---

## Cleanup list found while preparing this (do during Phase 1, not now)

These are dead today and would silently produce a net with no effect:

| Item | Evidence |
|---|---|
| `vadSilenceFrames` | Declared in 5 classes, assigned from 2 ViewModels, **never read** |
| `isCloudVadEnabled` | Declared + settings toggle, **never read** — the Cloud VAD switch does nothing |
| `out[2] targetDb` | Net output discarded; `targetDb` hardcoded `-16f` in the engine |
| `out[3]` | Unused, reserved for telemetry — do not repurpose |
| `audio-lab/logs/status.json` | Stale `"running"` from an abandoned run; misleading for any monitor |

---

## Time budget (fill after Stage A)

| Stage | CPU time | Notes |
|---|---|---|
| A | ~5–10 min | 150 MB download, one-shot |
| B | ~5 min | synthesis, cached by recipe hash |
| C | 13–45 min | scales with measured RTF × 7 hangovers |
| D | < 60 s | 12 KB MLP, CPU torch |
| E | ~10 min | 3 held-out manifests |

Total: **under 1.5 h** wall-clock for a full loop, cacheable thereafter.
