# Model comparison — OpenThai2.1-ASR-Edge vs shipped Thai Zipformer

Same raw 16 kHz Set-4 audio, same Thai normaliser, PC only, no device DSP. The only variable is the
acoustic model.

**OpenThai2.1-ASR-Edge**: 33.1M params, NeMo FastConformer-TDT, ONNX (encoder 115 MB, ctc 117 MB,
decoder-joint 26 MB fp32), Apache-ish community licence, built for CPU/edge.
**Zipformer-Thai 2024-06-20**: the shipped model, INT8 ~150 MB, offline, sherpa-onnx.

| Clip | OpenThai Edge | Zipformer | Winner |
|---|---|---|---|
| `set4_short_phrases` | 2.19% | **0.00%** | Zipformer |
| `set4_quiet_convo` | **8.59%** | 12.74% | OpenThai |
| `set4_busy_street` | **8.99%** | 9.52% | OpenThai |
| `set4_cafe_music` | 31.18% | **18.82%** | Zipformer |
| `set4_reverb_drama` | 15.67% | **15.30%** | Zipformer |
| `stress_noisy_short_phrases` | **2.19%** | 5.84% | OpenThai |
| `stress_heavy_street` | 15.34% | **11.11%** | Zipformer |
| `stress_loud_cafe_chatter` | **49.46%** | 52.69% | OpenThai |
| `stress_distant_reverb` | **47.37%** | 48.48% | OpenThai |
| `stress_loud_music_bar` | 16.42% | **13.06%** | Zipformer |
| **MEAN** | **19.74%** | **18.76%** | Zipformer by 1.0 |

## Latency

OpenThai TDT decode: **4.57 s for 255.9 s of audio = 56× real-time** on this CPU with 4 threads
(fp32, no quantisation), median 0.45 s per clip. The shipped Zipformer is slower per clip here but is
already real-time on device (2.6–3.5 ms/frame).

## Verdict: not worth integrating

- Accuracy is **within 1 point** and *worse overall*. It wins 5 of 10 clips, notably clean
  conversation (8.59 vs 12.74) and the two hardest clips, but loses the mid-difficulty ones.
- The footprint advantage is real only after int8 quantisation (~35–40 MB with encoder + joint,
  dropping the CTC head) versus ~150 MB today.
- Integration is **days, not hours**: NeMo log-mel frontend + greedy TDT decoding have to be
  reimplemented in Kotlin, or a second inference runtime shipped. That is not justified by a 1-point
  loss on the mean.

**Conclusion: keep the Zipformer.** OpenThai Edge is the closest competitor found and the only one
that beats it on the hardest clips, so it is the model to revisit *if* clean-conversation accuracy ever
matters more than noisy-scene accuracy, or if download size becomes the binding constraint.

Superseded question: no streaming Thai model exists in the sherpa-onnx zoo, so "smaller + streaming +
drop-in" has no candidate. OpenThai is offline like ours.
