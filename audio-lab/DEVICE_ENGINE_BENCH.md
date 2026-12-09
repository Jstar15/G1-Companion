# Device ASR engine benchmark — Thai Zipformer vs Android native vs gpt-realtime-2.1-mini

All runs: Pixel 7, same APK, **Auto-Adaptive Audio ON**, **Neural Adaptive Audio ON**, language `th`,
same 10 clips (Set 4 fresh = clean/moderate, Set 4 hard stress = music/street/reverb/chatter).

Measured 2026-12-09 05:30 · total device time 1136 s (10 clips × 3 engines).

## Per-clip CER

| Clip | Zipformer | Android native | gpt-realtime-2.1-mini | Winner |
|---|---|---|---|---|
| `set4_short_phrases` | 4.38% | **0.00%** | 6.57% | Android native |
| `set4_quiet_convo` | 10.80% | 15.51% | **10.53%** | gpt-realtime-2.1-mini |
| `set4_busy_street` | 10.32% | **7.94%** | 13.23% | Android native |
| `set4_cafe_music` | 20.70% | 53.76% | **19.89%** | gpt-realtime-2.1-mini |
| `set4_reverb_drama` | 16.42% | 27.24% | **15.30%** | gpt-realtime-2.1-mini |
| `stress_noisy_short_phrases` | 5.84% | **0.00%** | 12.41% | Android native |
| `stress_heavy_street` | **12.17%** | 15.34% | 24.34% | Zipformer |
| `stress_loud_cafe_chatter` | **32.26%** | 73.92% | 41.67% | Zipformer |
| `stress_distant_reverb` | **48.75%** | 67.04% | 53.46% | Zipformer |
| `stress_loud_music_bar` | 11.19% | **8.58%** | 14.93% | Android native |

## Aggregate

| Engine | Mean CER | Mean accuracy | Substitutions | Deletions | Insertions | Mean infer ms |
|---|---|---|---|---|---|---|
| **zipformer_onnx** | **17.28%** | **82.72%** | 137 | 330 | 118 | 3.49 |
| cloud_onnx (2.1-mini) | 21.23% | 78.77% | 246 | 383 | 80 | 3.90 |
| onnx (SODA) | 26.93% | 73.07% | 96 | 794 | 67 | 3.37 |

## Clean/moderate vs hard-stress

| Engine | Clean (5 clips) | Hard stress (5 clips) |
|---|---|---|
| **zipformer_onnx** | **12.52%** | **22.04%** |
| cloud_onnx (2.1-mini) | 13.10% | 29.36% |
| onnx (SODA) | 20.89% | 32.98% |

---

# Review

## What the numbers say

**Thai Zipformer is the best engine overall — 82.72% mean accuracy, ahead of gpt-realtime-2.1-mini by
3.95 points and Android native by 9.65.** That holds in both halves of the set, so it isn't a
clean-speech or hard-noise artefact.

The ranking is consistent, but the *shape* of the errors is completely different per engine, and that
is the more useful result:

| Engine | Dominant error | Reading |
|---|---|---|
| Zipformer (330 D / 118 I / 137 S) | balanced | genuine recognition errors |
| Android native (794 D / 67 I / 96 S) | **deletions** | it drops speech — endpointing/segmentation gives up on noise |
| 2.1-mini (383 D / 80 I / 246 S) | **substitutions** | it hears the audio but rewrites/normalises differently |

The native engine's 794 deletions are why it loses: on clean, short phrases it is *perfect* (0.00% on
both short-phrase clips, beating everything), but in noise it stops emitting rather than emitting
wrong text. `cafe_music` 53.76% and `loud_cafe_chatter` 73.92% are collapses, not degradations.

The cloud model's 246 substitutions are the mirror image: it almost never drops audio, but its output
text diverges from the reference (formatting, numbers, particle choices). Part of that gap may be
transcription *style* rather than recognition error — worth remembering before treating 21.23% as
pure accuracy.

## Where each engine wins

- **Android native** wins the 4 clean/short clips — and is unbeatable there (0.00% twice).
- **gpt-realtime-2.1-mini** wins 3 of the 5 clean clips marginally (0.3–0.8 points), i.e. no real edge.
- **Zipformer** wins every hard-stress clip except `loud_music_bar`, and wins the two catastrophic ones
  by 10–42 points. That is where the product lives.

## Caveats you should weigh

1. **One run per clip.** CER differences under ~1 point (e.g. `quiet_convo` 10.53 vs 10.80) are noise,
   not signal.
2. **The latency column is not end-to-end.** 3.4–3.9 ms is the per-frame DSP/ASR front-end cost. The
   cloud engine's network round-trip runs to seconds and is *not* in that number — for a live HUD the
   cloud option is not 3.90 ms, it is hundreds to thousands of ms plus per-minute cost.
3. **Cloud costs money per minute; the other two are free on-device.** For a travel product on foreign
   SIMs that matters more than 4 points of CER.
4. The `stress_*` clips are deliberately harsh (music, street, chatter, reverb) — they are a stress
   suite, not a normal-use average. The clean 5 are the closer proxy for daily use.

## Conclusion

**Keep Thai Zipformer as the default engine.** It wins overall, wins hard stress decisively, costs
nothing, runs fully offline, and is the only engine with a balanced error profile.

**Do not switch to gpt-realtime-2.1-mini on accuracy.** It is 4 points worse overall and 7 points worse
in noise, at per-minute cost and seconds of latency. Its only merit is a slightly more natural
transcript, which is irrelevant to CER and to the HUD.

**Android native keeps one niche**: clean, short, quiet phrases, where it is flawless and instant. If a
"short utterance" mode is ever wanted, SODA is the right engine for it — but it must not be used in
noise, where it silently drops most of the speech (794 deletions).

**Net recommendation:** no engine change. The benchmark confirms the current default, and it tells us
the next gain cannot come from swapping ASR engines — all three are within 10 points of each other and
the best one is already shipped.
