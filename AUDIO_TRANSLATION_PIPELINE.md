# Audio, Offline ASR & Live Translation Pipeline (Experimental)

This document summarizes the on-device speech enhancement, offline transcription, and live translation pipeline built and benchmarked on real **Google Pixel 7 + Even Realities G1 (FW `1.6.6`)** hardware.

---

## 1. End-to-End Architecture

```
G1 Glasses / Phone / Bluetooth Mic
        │
        ▼
┌──────────────────────────────────────────────────────────┐
│  v3d Neural Adaptive Audio DSP (ONNX, < 3.5 ms/frame)   │
│  Silero VAD v5 + YAMNet (speech/music/noise)             │
│  → 12.1 KB 6-knob causal ONNX policy controlling:        │
│    DeepFilterNet3 · High-Pass · Causal Dereverb ·        │
│    Vocal Presence EQ · Speech-Gated AGC · Noise Gate     │
└──────────────────────────────────────────────────────────┘
        │
        ▼
┌──────────────────────────────────────────────────────────┐
│  100% Local On-Device ASR (~3.3 ms/frame)                │
│  • Offline Thai (Zipformer ONNX INT8, beam search)       │
│  • Offline English (Zipformer ONNX INT8, punct + case)   │
│  • Android Native SODA (40+ languages via EXTRA_AUDIO)   │
└──────────────────────────────────────────────────────────┘
        │
        ▼
┌──────────────────────────────────────────────────────────┐
│  Context-Aware Live Translation (gpt-4.1-mini / 5-mini)  │
│  • 8-turn rolling context + [cont]/[pause] timing tags   │
│  • Token-lean (<900 char) ASR-repair & Thai idiom lens   │
│  • Context-based new_speaker detection → G1 '>> ' split  │
└──────────────────────────────────────────────────────────┘
        │
        ▼
Even Realities G1 HUD (Top-aligned 3-line FW 1.6.6 native stream / 1-bit BMP)
```

---

## 2. Neural Adaptive Audio & Offline Thai ASR Benchmarks (Pixel 7)

All numbers below were measured directly on real **Pixel 7 hardware** using the in-app **Audio Lab** zero-bleed benchmark harness across noisy cafés, busy streets, distant reverb, loud music, and Bluetooth/G1 glasses mics:

| Benchmark Suite | Raw Audio | Rule-Based DSP | **v3d Neural ONNX + Zipformer** |
|---|---:|---:|---:|
| **Fresh Clean + Moderate Noise (Set 4)** | 83.1% | 84.8% | **87.1%** *(short phrases: **95.7%**)* |
| **Hard Stress (Loud Music, Street, Reverb)** | 50.8% | 63.0% *(SODA)* | **77.1%** *(+26.3% vs Raw)* |
| **Extreme Noise Held-Out (Set 5)** | 60.6% | 66.2% *(SODA)* | **70.3%** *(+9.7% vs Raw)* |
| **Bluetooth Earbuds (Busy Street)** | — | — | **+22.3% vs Raw** |
| **Even G1 LC3 Temple Mic (`-46 dBFS`)** | — | — | Verified clean Thai decode |

### Key Techniques That Worked
- **12.1 KB Quantized Causal ONNX Policy (`v3d`):** Trained on synthetic + real noise corpora to dynamically dial 6 DSP knobs per frame without distorting clean rooms (clean-room bypass floor).
- **Pre-Init PCM Buffering:** Buffers audio during the ~3s ONNX model cold-start so the first words spoken are never lost (`+8.3%` on Set 4).
- **Fast Speech-Gated AGC (`15 dB/s` rise) + 10s Utterance Cap:** Rescued distant/quiet speech (`+18.5%` on distant reverb) and prevented mid-clause cuts over loud BGM (`+13.1%`).
- **Modified Beam Search (`maxActivePaths=4, blankPenalty=0.5`) & Thai Sara Am Normalization:** Consistent Thai character accuracy gains across all environments.

---

## 3. End-to-End Thai Drama Translation Benchmark (Pixel 7)

Tested end-to-end on real Pixel 7 hardware over **3 broadcast Thai drama scenes** (4.5 minutes, **99 official human English subtitle cues**, with BGM, emotional acting, and rapid banter) through **`v3d` Neural Audio → `Offline Thai (Zipformer ONNX)` → in-app `TranslationEngine`**:

| Metric | Baseline (`gpt-4o-mini` v0) | **Shipped (`gpt-4.1-mini` + v5)** |
|---|---:|---:|
| **Overall Usable Comprehension** *(Full + Gist)* | 79.8% | **80.8%** *(Clear dialogue scene: **88.9%**)* |
| **Full Meaning Preserved** | 58.6% | **60.6%** *(Clear dialogue scene: **74.1%**)* |
| **Hard Idiom / ASR-Repair Probes** | 0 / 14 | **5–7 / 14** *(3× better than `gpt-4o-mini`)* |
| **Leading `...` Clutter on Glasses** | 14 / 81 | **0 / 81** *(-100%)* |
| **Avg End-to-End Latency** | 1,059 ms | **~1,100 ms** *(ASR: 3.3 ms/frame)* |

### What Worked Best for Live Glasses Readability
- **`gpt-4.1-mini` (recommended) & `gpt-5-mini`:** Both dramatically outperformed `gpt-4o-mini` on Thai idioms, kinship prefixes, and 1-phoneme ASR homophone repair at virtually the same latency and low cost (~$0.05/hr).
- **Context-Driven Speaker Turn Detection (`new_speaker`):** Replaced noisy audio-embedding speaker detection (CAM++) with a lightweight boolean in the existing GPT JSON response. Uses 8 turns of conversation context + pause tags to cleanly trigger a fresh `>> ` HUD page only on genuine speaker switches, with zero extra ONNX CPU/RAM overhead.

---

## 4. GTA-Style Smooth Navigation Mini-Map (`0x0A`)

- **Zero API Keys, Zero Re-Typing:** A privacy-scoped Accessibility Service (restricted strictly to `com.google.android.apps.maps`) reads the chosen destination directly from Google Maps, resolves it via Android's built-in Play Services `Geocoder`, and fetches full multi-road pedestrian (`routing.openstreetmap.de/routed-foot`) or driving routes via OpenStreetMap/OSRM.
- **Rail-Locked Smoothness:** 30m road-snapping, forward-only anti-bounce along the route, 25m forward look-ahead bearing, stationary frame deduplication (1 redraw when idle), and automatic off-route rerouting (`> 45m`).
