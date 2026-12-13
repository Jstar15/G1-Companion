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

### 1. TEN-VAD instead of / alongside Silero v5 (fast, small) — **NOT TRIED**
- 2025 streaming VAD; sherpa-onnx has support work and the model is tiny compared with the ASR.
- Why: our biggest wins/losses are segmentation/endpointing (short phrases, drama gaps, cafe deletions).
- Test: PC suite with TEN-VAD segmentation vs Silero v5 on set4/set5/drama; then Pixel 7 short-phrase
  ladder. KEEP only if mean CER improves and `Del` does not regress >3.
- Sources: https://pypi.org/project/ten-vad/ · https://github.com/k2-fsa/sherpa-onnx/pull/2377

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

### 3. Utterance-level CAM++ / 3D-Speaker embeddings for `>>` — **NOT TRIED**
- `LogMelFbankExtractor` already mirrors CAM++ fbank preprocessing; a small speaker-embedding ONNX
  (~25–40 MB) with a pause-gated utterance profile would be far safer than the sliding-window detector
  that was rejected.
- Test male–male and male–female scripts on PC; require **zero false changes** on same-speaker turns.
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
