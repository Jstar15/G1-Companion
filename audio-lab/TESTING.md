# TESTING — how to score the G1 audio pipeline (replication guide)

Everything another agent needs to reproduce a number in this repo. Read this before trusting any
accuracy figure, and re-read §4 before comparing two runs.

---

## 1. Prerequisites

```powershell
cd G1-Companion\audio-lab
& .\.venv\python.exe -c "import numpy, scipy, onnxruntime, sherpa_onnx, faster_whisper, torch"
```

- Python venv at `audio-lab/.venv/python.exe` (Python 3.11). Not `Scripts/python.exe`.
- The Thai Zipformer checkpoint downloads itself on first use (~150 MB, cached by
  `eval_offline_thai_asr.ensure_zipformer`).
- Device runs need `adb` at `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe` and the app installed.
- `audio-lab/data/` is gitignored — benchmark WAVs are **not** in the repo. If `build_clips` reports
  missing files, the clip set has to be rebuilt (`build_*_suite.py` scripts) before anything else.

---

## 2. Quick start

```powershell
# PC suite, full 47-clip benchmark (~5 min warm, ~25 min cold)
& .\.venv\python.exe full_suite.py --tier full --jobs 4 --quantize-df --trust-gate --abort-below 0 --label myrun

# Fast tier only (~30 s warm)
& .\.venv\python.exe full_suite.py --tier fast --jobs 4 --quantize-df --label quick

# Scorer regression tests (must pass before/after touching the scorer)
& .\.venv\python.exe test_norm_thai.py

# Device benchmark, one clip, both engines
& .\.venv\python.exe run_phone_benchmark.py --set set1 --wav quiet_short_phrases_m27.wav `
    --meta quiet_short_phrases_m27.json --modes onnx zipformer_onnx --run-id my-run
```

Results land in `audio-lab/logs/suite/suite_<label>.json` (rows + per-suite rollup) and device rows in
`audio-lab/logs/phone_experiments.jsonl`.

---

## 3. The scorer's rules (do not change casually)

`suite_engine.SuiteEngine` mirrors the phone:

1. **Segmentation** — 250 ms pre-roll, 350 ms hangover, 450 ms min, 10 000 ms max, Silero threshold
   0.45, min RMS 0.004. Whole-clip decoding is invalid *and* OOMs on 117 s clips.
2. **AGC** — `agc_mirror.py`: onset snap, `SNAP_SPEECH_CONFIDENCE` 0.30, blind fallback 30 frames,
   3.5 dB deadband, 1200 ms reacquire, −64 dBFS gate, 64×, 15 dB/s.
3. **Knob quantisation** — the device never applies continuous network output:
   df ∈ {0.0, 0.14, 0.24, 0.36, 0.60, 1.0}, dr ∈ {0.0, 0.30, 0.45, 0.80}, eq ∈ {0.0, 0.45, 0.55},
   tgt = −16 dBFS. Scoring raw means is a real error: a 0.0009 difference in `dr` flips
   `hard_cafe_voodoo` from 18% to 37%.
4. **YAMNet priors** — per environment; a zero vector is out-of-distribution input and changes the
   policy's own choices.
5. **Text normalisation** (`run_phone_benchmark.norm_thai`) — Thai letters/vowels/tones plus Arabic
   digits. Thai numeral words are converted to digits first (see §5), Thai digits ๐-๙ fold to 0-9,
   and decomposed Sara Am (ํ + า) folds to ำ.
6. **Decode gates** (`--device-filters`, off by default) — mirrors the transcriber's guards: a segment
   decodes if `rms >= 0.0015` (−56 dBFS) **or** Silero saw ≥180 ms of speech, then also requires
   `peak silero >= 0.60` and a lone hallucination prior to be loud/confident. The old 0.004 absolute
   floor silently dropped quiet-but-real speech and was fixed on device in `923cb4d`; keep these in
   sync with `SherpaZipformerThaiTranscriber.shouldDecodeSegment`.

**Caching:** anchor accuracies are cached in `logs/suite/anchor_cache.json` keyed by
`CACHE_VERSION|wav|text-hash`. **Bump `CACHE_VERSION` in `suite_engine.py` whenever the scoring path
changes** or you will silently mix old and new scores in one table.

---

## 4. Comparing two runs

- Compare **on the same clip set**. 55-clip, 50-clip and 47-clip means are not comparable; five clips
  with corrupt references were retired and then deleted.
- Report **S/D/I**, not just CER. Insertions and deletions move in opposite directions and the total
  hides which happened.
- The decision gate used in this project:

```
KEEP   if fast-suite mean delta > +0.5%  AND  no device rung Del regression > 3
REVERT otherwise
```

- A PC win is a hypothesis. Three PC "wins" lost on the device in one session. Always device-check
  before shipping.

---

## 5. Known scorer bugs already fixed (don't reintroduce)

| Bug | Symptom | Fix |
|---|---|---|
| Thai numerals stripped | `ห้าสิบ` (6 chars) vs `50` (→ empty) = 6 phantom deletions on every short-phrase run; a 4.26% CER floor no model could beat | `thai_numbers_to_digits()` before stripping. **Device proof: 4.26% → 0.00%** |
| Continuous knobs scored | unquantised values the phone never applies | `kotlin_quantize()` + `--quantize-df` |
| Whole-clip decode | invalid segment boundaries, OOM at 117 s | device-style segmentation |
| Stale AGC mirror | 7 dB hot; features didn't transfer to the phone | `agc_mirror.py` (`--device-agc`, default on) |
| Zero YAMNet priors | 11 clips scored on a scene the phone never sees | `prior_for()` |

Regression tests for the normaliser: `test_norm_thai.py` (10 cases, must be all-pass).

---

## 6. Device-specific gotchas

| Gotcha | Detail |
|---|---|
| `--modes onnx` is **SODA**, not Zipformer | A feature inside `SherpaZipformerThaiTranscriber` is invisible to it. If two configs give byte-identical numbers, nothing was exercised |
| `--modes zipformer_onnx` | The offline Zipformer path — use this to test transcriber changes |
| Device capture | `adb shell touch /sdcard/Android/data/com.jstar.g1companion/files/audio_lab/DUMP`, run a benchmark, then pull `zipformer_in_16k.raw` + `zipformer_probs.csv`. Writes the exact PCM the recognizer sees. Remove the marker afterwards |
| Reference alignment | `bt_env`/`real_env` manifests carry `delay_sec` — it is applied at **build** time, not scoring time. Do not apply it again |
| ~35 s per zipformer clip | Budget accordingly; SODA runs are faster |

---

## 7. Adding or retiring a clip

- **Add:** put the WAV in `audio-lab/data/`, add an entry under `envs` in the relevant manifest with
  `wav`, `text`, `duration_sec`, `rms_db`, and (for device runs) a meta JSON with
  `utterances: [{text, start, end}]`.
- **Retire:** set `"retired": true` plus `"retired_reason"` on the env entry. `build_clips` skips it
  and prints why. Prefer this to deleting — `data/` is gitignored and deletion is unrecoverable.
- **Retire a whole suite:** add it to `RETIRED_SUITES` in `full_suite.py` (that is how `e2e` was
  excluded from ASR scoring while staying available to the translation scripts).

**Reference quality is the most common source of fake failures.** Before blaming the model, check the
reference: character density (Thai speech is ~10–15 chars/sec; > 18 means the text covers more than the
clip), Latin characters inside Thai, duplicated phrases, or `&gt;&gt;`-style markup. Six clips in this
repo's history had auto-caption text as their "reference".
