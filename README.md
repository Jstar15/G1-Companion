# G1 Companion (Experimental)

An experimental, open-source Android companion app for the **Even Realities G1** smart glasses (FW `1.6.6`). Built as a fast daily driver for travel — with **100% local on-device transcription**, **live translation for 40+ languages**, a **GTA-style Google Maps mini-map**, a **Realtime AI Assistant**, and a full **G1 BLE protocol map**.

---

## Download & Install (APK)

👉 **[Download G1-Companion-v1.5.apk](https://github.com/Jstar15/G1-Companion/releases/download/v1.5/G1-Companion-v1.5.apk)** *(Android 9+ / API 28+)*

- **Zero API keys required** for **Android Native speech**, **Offline Thai & English Zipformer ONNX**, **Local ONNX / ML Kit translation**, and **Google Maps Navigation Mirror**.
- **Optional OpenAI Cloud Models** (`gpt-4.1-mini` recommended, `gpt-5-mini`, `gpt-4o-mini`, `gpt-realtime-2.1-mini`, Realtime **AI Assistant**): just paste your OpenAI API key directly inside **Settings** — no `.env` or config files needed.
- **Recommended Setup for Thai:** Pair **`Offline Thai (Zipformer ONNX)`** (downloadable in **Models**) with **`gpt-4.1-mini`** for translation and **Auto-Adaptive Audio + Neural Adaptive Audio (ONNX)** enabled (both **ON** by default on fresh installs).
- **Device Note:** Tested on a **Google Pixel 7** (Android 16) + Even Realities G1 (FW `1.6.6`); other Android devices should work, YMMV.

---

## Screenshots

| Live Translation | Speech Engines | Translation Models | 40+ Languages |
| :---: | :---: | :---: | :---: |
| <img src="./docs/screenshots/screen_1.png" width="210" alt="Live Translation" /> | <img src="./docs/screenshots/screen_2.png" width="210" alt="Speech Engine Picker" /> | <img src="./docs/screenshots/screen_3.png" width="210" alt="Translation Model Picker" /> | <img src="./docs/screenshots/screen_4.png" width="210" alt="40+ Supported Languages" /> |

---

## Key Features

### 1. Live Translation (40+ Languages) & Offline ASR
- **Speech Engines:** **Native (Android)** offline speech, downloadable **`Offline Thai (Zipformer ONNX)`** & **`Offline English (Zipformer ONNX)`** (~3.3 ms/frame INT8), or **OpenAI Realtime** (`gpt-realtime-2.1-mini`, `gpt-realtime-1.5`).
- **Translation Models:** **`gpt-4.1-mini`** (recommended — fast ~1.0s & 3× better on colloquial Thai idioms/ASR repair), **`gpt-5-mini`**, `gpt-4o-mini`, `gpt-4o`, plus offline **Local ONNX (NLLB)** and **Google Offline (ML Kit)**.
- **Smart Glasses HUD (`0x0F` / `0x52` / `0x15`):**
  - Smooth top-aligned 3-line appending (zero line jumping) with a configurable **HUD Text Width** slider (`18–50 chars/line`).
  - **Context Speaker-Turn Detection:** GPT infers genuine speaker switches from 8-turn conversation context (`new_speaker`) and starts a fresh HUD page prefixed with `>> ` (plus a `>>` badge in the phone UI).
  - **Clean Font Protection:** Automatically strips stray non-Latin characters when translating to English/Latin languages so native text streaming never drops into BMP backup mode; non-Latin target scripts (e.g. Thai) automatically render via parallel dual-eye 1-bit BMP (`0x15`).

### 2. Neural Adaptive Audio DSP (`v3d` ONNX, `< 3.5 ms`) & Real-Hardware Benchmarks
- Custom-trained **12.1 KB 6-knob causal ONNX policy** fused with **Silero VAD v5** and **YAMNet** (`speech / music / noise`), enabled by default across **G1 Glasses**, **Phone**, and **Bluetooth** mics.
- Coordinates pause-locked **DeepFilterNet3**, **Causal Dereverberation**, **Vocal Presence EQ**, and **Speech-Gated AGC** (with clean-room bypass so quiet rooms stay untouched).
- **Developer Mode** unlocks live OBS-style `RAW`/`OUT` dBFS telemetry, raw WAV capture, and the on-device **Audio Lab** benchmark runner.

#### Verified Pixel 7 Hardware Benchmarks (Offline Thai Zipformer ONNX + `v3d` Neural DSP)
| Benchmark | Result | Evidence / Test Basis |
|---|---|---|
| **Clean & Moderate Noise ASR (Set 4)** | **87.1%** *(95.7% short phrases)* | Zero-bleed Pixel 7 hardware playback vs 83.1% raw |
| **Hard Stress ASR (Music, Street, Reverb)** | **77.1%** *(+26.3% vs raw)* | Pixel 7 hard-stress suite vs 50.8% raw audio |
| **Bluetooth Earbuds (Busy Street)** | **+22.3% vs raw** | Held-out BT noisy street validation on Pixel 7 |
| **End-to-End Thai Drama → English (`gpt-4.1-mini`)** | **80.8% usable** *(88.9% clear dialogue)* | 3 real GMMTV Thai drama scenes (4.5 min, **99 official human EN subtitle cues**) |
| **Latency & Cost** | **3.3 ms/frame ASR · ~1.1s E2E** | 100% local on-device ASR + `gpt-4.1-mini` (~$0.05/hr) |

👉 **[AUDIO_TRANSLATION_PIPELINE.md](./AUDIO_TRANSLATION_PIPELINE.md)** — *Full architecture, training techniques, and detailed Pixel 7 benchmark breakdown.*

### 3. GTA-Style Google Maps Navigation Mirror (`0x0A`)
- **Zero API Keys, Zero Re-Typing:** Piggybacks on Google Maps Android notifications for turn-by-turn cues + a privacy-scoped Accessibility Service (restricted strictly to `com.google.android.apps.maps`) that reads your destination and highlights the **entire multi-road pedestrian/driving route** via free OpenStreetMap/OSRM.
- **Rail-Locked Smoothness:** 30m road-snapping, forward-only anti-bounce, 25m forward look-ahead bearing, stationary frame deduplication (1 redraw when idle + live UI status indicator), and automatic off-route rerouting (`> 45m`).

### 4. Realtime AI Assistant & Voice Tools (`0x56` / `0x54` / `0x55`)
- Low-latency hands-free voice-in → streaming text-out over native Even AI with live GPS street-address & date context.
- Built-in voice tools: **Live Web Fact Search** (`search_web`), nearby places (`find_place`), **Google Maps Navigation** (`walking`/`driving`/`bicycling`), and hands-free switching into **Live Translation** or **Transcribe**.

### 5. Hardware Shortcuts & Reliability
- Map **Left Stem Press & Hold**, **Head-Up Tilt**, and **Right Stem Double-Tap**, plus auto-applying **Default Microphone** routing (**G1 Glasses**, **Phone**, or **Bluetooth**).
- **In-Case Shortcut Guard:** Automatically ignores spurious in-case/not-worn and paired L+R `0xF5-00` firmware idle-exit events so glasses in the charging case never interrupt phone-mic sessions.
- **FW `1.6.6` BLE Reliability:** Closed-loop Silent Mode recovery, strict `L → ACK → R → ACK` control flow, and portrait orientation lock.

---

## Documentation & Deep Dives

- 👉 **[AUDIO_TRANSLATION_PIPELINE.md](./AUDIO_TRANSLATION_PIPELINE.md)** — Neural Adaptive Audio DSP, Offline Zipformer ONNX ASR, and Pixel 7 E2E Translation benchmarks.
- 👉 **[G1_BLE_PROTOCOL_MAP.md](./G1_BLE_PROTOCOL_MAP.md)** — Full FW `1.6.6` BLE packet map sniffed from the official Even Realities app (`0x0F`, `0x52/0x53`, `0x56/0x54/0x55`, `0x0A`, `0x15`, `0x0E`, etc.).

---

## Build from Source

1. Clone the repo:
   ```bash
   git clone https://github.com/Jstar15/G1-Companion.git
   cd G1-Companion
   ```
2. Open in Android Studio (JDK 17/21, Android 9+ / API 28+).
3. Build and install `:app` onto your Android phone (optionally add your OpenAI API key in **Settings** for cloud models).

---

## License

MIT — see `LICENSE` for details.

---

## Lens Dashboard

The lens dashboard is a **firmware-owned surface**. This app configures it and, when needed, draws
over it with the documented image API.

**Settings -> General -> Dashboard** exposes the same controls as the official app:

| Control | Values |
|---|---|
| Display Mode | **Full** (status + widget) · **Dual** (two panels) · **Minimal** (status only) |
| Widget | **QuickNote** · **News** · **Map** (Stocks intentionally not cloned) |

- **Minimal** hides the widget controls entirely and sends no widget traffic - matching the official
  app, where that mode has no widget slot.
- **QuickNote** shows your newest local transcript, **News** pulls a live English headline from BBC
  World News RSS (no key, no account, Hacker News fallback), **Map** uses our Navigate mini-map.
- Head-up tilt is owned by the dashboard: it no longer launches Companion AI or any other shortcut.
- Widget content can be drawn as a **576x136 1-bit image** through `G1DisplayManager`
  (`showDashboardBitmap`), which shares the navigation HUD's mutex, queue and snapshot dedupe. That
  is the safe path - calling `G1.displayBitmap` directly while other frames are queued throws
  `InvalidRequestException` and crashes the app.

See **[G1_BLE_PROTOCOL_MAP.md](./G1_BLE_PROTOCOL_MAP.md)** for the decoded dashboard frames and
**[MIGRATION_STATE.md](./MIGRATION_STATE.md)** for the full audit/parity history.

## Session field notes (things that cost us hours)

- **Two apps, one pair of glasses.** Our app and the official app cannot both hold the BLE link. The
  loser sends nothing at all, which makes captures look "empty". Force-stop the other app first.
- **The official app logs only 28 bytes of each write**, so large frames cannot be reverse-engineered
  from logcat - only headers.
- **Layout frames are not content frames.** Sending the mode/slot frame tells the lens *which* widget
  to show; it does not paint it. Sending the content frame without data leaves "No data selected".
- **Sequence matters.** Configuration blob -> layout frame -> content -> nudge. Firing them at once
  trips the BLE request queue.
- **Never call `G1.displayBitmap` directly** from UI code while other writes are in flight; go through
  `G1DisplayManager` which serialises and de-duplicates.
- **Glasses telemetry is event-based**, not queryable: case battery / lid / wear arrive as `F5`
  events a few seconds after connecting. UI should show "Reading..." rather than "--" meanwhile.
