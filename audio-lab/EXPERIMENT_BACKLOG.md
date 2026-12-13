# Thai/Offline Experiment Backlog

Research-backed ideas that are **not already disproven** in `MEMORY.md` / `FOUR_HOUR_REPORT.md`.
Screening rule: mobile-friendly first — target **<200 MB extra**, **<5 ms/frame**, **<2 s init**, and a
measurable gain on the same clip set. A PC win is only a hypothesis until the Pixel 7 A/B.

## Already settled (do not repeat)

| Idea | Verdict | Evidence |
|---|---|---|
| OpenThai2.1-ASR-Edge (33M, NeMo TDT) as a Zipformer replacement | **REJECTED** | Mean 19.74% vs Zipformer 18.76% across 10 Set-4/stress clips; wins clean/hard, loses mid-difficulty. `MODEL_COMPARISON.md` |
| GTCRN enhancement | **REJECTED** | Lost to DF3/dereverb on BT and Set 3 |
| Global stronger DF / longer hangover / shorter min utterance | **REJECTED** | B12–B16, v4.1 notes |
| External OfflineLMConfig in the Android AAR | **NOT EXPOSED** | B08; hotwords are exposed |
| Whole-file OpenThai2.0 streaming ONNX | **NOT MOBILE** | 3.6 GB repo; int8 still huge |
| Long `MAX_UTT` to fix drama | **REJECTED** | 15 s/12 s improved one scene but regressed short drama |
| Blind acoustic speaker-change threshold | **REJECTED** | False-flagged on male–male and male–female simulations |

## Ranked ideas

### 1. TEN-VAD instead of / alongside Silero v5 — **TRIED, REJECTED (2026-12-13)**
- Used the sherpa-onnx-compatible `ten-vad.onnx` (the upstream model without metadata fails at init).
- Android AAR already links TEN-VAD; a thin `TenVadHelper` fed the same 16 kHz stream into the
  Zipformer segmenter.
- **Scene 1 (90 s): Silero CER 21.56%, 20 phrases → TEN-VAD CER 29.72%, 13 phrases.** The longer
  min-silence/merge behaviour deleted too much; no short-phrase/cafe run was needed after this.
- **REJECTED**; experiment code and model were removed.
- Sources: https://k2-fsa.github.io/sherpa/onnx/vad/ten-vad.html ·
  https://github.com/TEN-framework/ten-vad

### 2. Zipformer hotwords / contextual biasing — **TRIED, NO GAIN (2026-12-13)**
- Android AAR accepts `hotwordsFile`, `hotwordsScore`, `modelingUnit="bpe"`, and `bpeVocab`.
- The installed Thai bundle only has `tokens.txt` (no `bpe.model` / `bpe.vocab`), so a vocab was
  derived from tokens with zero scores. Hotword list: drama names/terms (`พีพีช`, `พีช`, `พลับ`,
  `นุทช์`, `ตุ้น`, `Collection`, `crush`, `โน๊ต`, `ตะวัน`, ...), score `2.0`.
- **Scene 1 (90 s): baseline CER 22.0%, hotwords CER 22.0%** (same 20 phrases, 945 → 940 chars).
  Names were emitted (`พีช`, `พลับ`) but no net CER change. **REJECTED for now** — a real
  `bpe.model`/`bpe.vocab` and a domain-specific score sweep would be required before retrying.
- The experiment code was reverted; no hotword file is enabled in production.
- Source: https://github.com/k2-fsa/sherpa/blob/66cccb7875e0e4d0f4eecb2110d78656f77ddf48/docs/source/onnx/hotwords/index.rst

### 3. Utterance-level CAM++ / 3D-Speaker embeddings for `>>` — **PC SCREENED (2026-12-13)**
- `3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx` (28 MB) via sherpa-onnx Python.
- Same-speaker cosine: male1 **0.629 mean** (min **0.196**), male2 **0.748** (0.706–0.813),
  female1 **0.899**. Cross-speaker: male1/male2 **0.268** (max **0.475**), male/female **0.078–0.107**.
- **Verdict:** male–female changes are easy; **male–male overlaps** (same-speaker min below
  cross-speaker max), so a single threshold still false-flags. An Android smoke test initialized the
  192-d extractor, but the paired VAD segments scored `0.37–0.78` and did not produce a reliable
  change; the code was reverted. Needs a two-utterance confirmation and a pause gate before any
  Kotlin integration. Do not ship a threshold yet.
- Why: current `>>` is GPT-only and misses fast turn-taking; a wrong marker is worse than none.

### 4. Typhoon ASR Real-Time (Thai FastConformer-Transducer) — **PC ceiling test only**
- NeMo `.nemo`, 925 MB, CPU-focused; claims CER 0.0984 on FLEURS and very high RTFx.
- Not a drop-in for sherpa/ONNX; do **not** put it on the phone until a PC comparison beats Zipformer on
  our 3×90 s drama + Set 4 by a clear margin and quantises below ~200 MB.
- Sources: https://opentyphoon.ai/blog/en/typhoon-asr-realtime-release ·
  https://huggingface.co/typhoon-ai/typhoon-asr-realtime

### 5. Thai LLM/ASR rescoring without cloud — **research screen**
- Use a small Thai text model to re-rank n-best or fix punctuation/loanwords before translation.
- The Android AAR does not expose an external LM; a custom decoder is expensive. Only revisit if a
  <100 MB Thai LM with a proven 5+ point CER gain appears.
- Do not confuse this with cloud GPT translation, which already repairs some ASR errors but does not
  change the raw CER benchmark.

### 6. Longer drama corpus / fine-tune Zipformer — **data project, not a quick loop**
- Current 270 s is enough to expose errors, not to fine-tune. Need 2–3 h of Thai drama with Whisper-1
  gold and a training recipe (icefall/sherpa). Track this as a separate multi-day project.

## Fast loop protocol

1. Pick one idea; write the exact config and expected delta.
2. PC screen on the same 47-clip suite or drama set.
3. Device A/B on the exact affected clips + one short-phrase regression.
4. KEEP only if mean improves >0.5 and no device `Del` regression >3; otherwise revert and append to
   `MEMORY.md`.
5. Update `BUG_LOG.md` / this file with the evidence.
