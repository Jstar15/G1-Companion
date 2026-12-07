# G1 Companion (Experimental)

An experimental Android companion app for the **Even Realities G1** smart glasses. Built quickly as a practical side project for traveling — straightforward, works well in everyday use, and includes a full BLE protocol map if you want to build your own G1 app.

## Download & Install (APK)

You don't need to build from source to try it out:

👉 **[Download G1-Companion-v1.5.apk](https://github.com/Jstar15/G1-Companion/releases/download/v1.5/G1-Companion-v1.5.apk)** *(Android 9+ / API 28+)*

- Works out of the box with **Android Native speech**, **Local ONNX models** (downloadable inside the app), and **Google Maps Navigation Mirror** (zero API keys required).
- If you want to use **OpenAI cloud models** (`gpt-4.1-mini` recommended, `gpt-5-mini`, `gpt-4o-mini`, `gpt-realtime-2.1-mini`, Realtime **AI Assistant**, etc.), just paste your **OpenAI API key directly in Settings** inside the app — no `.env` or config files needed.
- **Device Note:** Currently only tested on a **Google Pixel 7** (Android 16) paired with Even Realities G1 (FW `1.6.6`) — other Android devices should work, but YMMV.

---

## Screenshots

| Live Translation | Speech Engines | Translation Models | 40+ Languages |
| :---: | :---: | :---: | :---: |
| <img src="./docs/screenshots/screen_1.png" width="210" alt="Live Translation" /> | <img src="./docs/screenshots/screen_2.png" width="210" alt="Speech Engine Picker" /> | <img src="./docs/screenshots/screen_3.png" width="210" alt="Translation Model Picker" /> | <img src="./docs/screenshots/screen_4.png" width="210" alt="40+ Supported Languages" /> |

---

## Why this exists

The official G1 app only supports a handful of translation languages and locks you into its built-in AI and maps. The goal here is a fast, open-source daily driver for the Even Realities G1 — starting with **live translation for 40+ languages** (including non-Latin scripts like Thai), and expanding into a **Realtime AI Assistant**, **Google Maps navigation mirroring**, and **customizable hardware shortcuts**.

## Key Features

- **Live Translation (40+ Languages) & Live Captions:**
  - Choose between **Native (Android)** offline speech, downloadable **`Offline Thai (Zipformer ONNX)`** & **`Offline English (Zipformer ONNX)`** (INT8 via the **Models** screen), or **OpenAI cloud models** (`gpt-realtime-2.1-mini`, `gpt-realtime-1.5`).
  - Cloud translation supports **`gpt-4.1-mini`** (recommended — fast ~1.0s & 3× better on colloquial Thai idioms/ASR repair), **`gpt-5-mini`**, `gpt-4o-mini`, and `gpt-4o`, plus offline **Local ONNX** & **Google Offline (ML Kit)**.
  - Latin scripts stream natively to the lenses over FW `1.6.6` Translate (`0x0F`) and Transcribe (`0x52`/`0x53`).
  - Non-Latin scripts not in the G1 font ROM (like Thai) automatically fall back to 1-bit monochrome BMP rendering (`0x15`) streamed to both eyes in parallel.
- **Realtime AI Assistant (`0x56` / `0x54` / `0x55`) & Voice Tool Calling (New in v1.4):**
  - Low-latency voice-in → streaming text-out powered by OpenAI Realtime with automatic live GPS street-address and date context.
  - Built-in voice tools: **Live Web Fact Search** (`search_web` via OpenAI `web_search_preview` with DuckDuckGo Instant Answer fallback for real-time news, weather, scores, prices, and facts), nearby businesses/places (`find_place`), **Google Maps turn-by-turn navigation** (`walking`/`driving`/`bicycling`), and hands-free switching into **Live Translation** (with target languages) or **Transcribe**.
  - Works hands-free in the background from your pocket.
- **Smarter Live Translation, Top-Aligned HUD & Context Speaker-Turn Detection:**
  - ASR-aware context prompt (`<900` chars) with parallel FIFO cloud calls (up to 3 simultaneous requests), `[cont]`/`[pause]`/`[new speaker]` context tags, and explicit missing/invalid API key prompts.
  - Smooth top-aligned 3-line HUD appending (zero line jumping) with a unified **HUD Text Width** slider (`18–50 chars/line`) in Settings.
  - **Context-driven speaker-turn detection:** GPT infers genuine speaker changes from 8-turn conversation context (`new_speaker`) and automatically opens a fresh HUD page prefixed with `>> ` (plus a `>>` badge in the phone UI) with zero extra audio-model overhead.
  - Hardware shortcuts automatically ignore spurious in-case / not-worn and paired L+R `0xF5-00` firmware idle-exit events so glasses in the charging case never interrupt phone-mic recording.
- **Google Maps Mirror & Live Mini-Map (`0x0A`):**
  - Piggybacks on official Google Maps Android notifications (zero API keys) for turn-by-turn directions, UK yards/imperial/metric, and ETA.
  - Renders a heading-up **136×136 street mini-map** with instant thick-route overlay priority on startup, cached zero-network compass rotation, closed-loop FW `1.6.6` wake/session recovery, and a **488×136 2-plane Head-Up Cockpit Card** when you tilt your head up.
- **Neural Adaptive Audio Pipeline (ONNX, `<3.5 ms`) & Developer Audio Lab:**
  - Toggle **Neural Adaptive Audio (ONNX)** under **Settings → Auto-Adaptive Audio** (with safe fallback to the rule-based engine) to run a custom-trained causal ONNX policy fused with **Silero VAD v5** (`silero_vad.onnx`) and **YAMNet** (`speech / music / noise`) in real time.
  - Dynamically coordinates pause-locked **DeepFilterNet3**, **Causal Dereverberation** (`<0.3 ms`), **Vocal Presence EQ** (music/café voice isolation), Silero pre-roll gating for Cloud credit savings, and a **speech-gated AGC + soft-knee limiter** across **G1 Glasses**, **Phone**, and **Bluetooth** mics.
  - Verified on real Pixel 7 hardware: **+7.1% vs Raw / +10.8% vs Rules** on Bluetooth earbuds (**+22.3% on BT busy street**) and **+25.1%** on held-out noisy validation suites.
  - On **Android 13+**, **Native (Android)** speech streams directly through the processed DSP pipeline via `EXTRA_AUDIO_SOURCE` across all 3 mics.
  - Enable **Developer Mode** in Settings to unlock live OBS-style `RAW`/`OUT` dBFS telemetry, one-tap **Raw WAV** capture, and the visual **Audio Lab** benchmark runner for on-device A/B testing.
- **Quick Shortcuts & Default Microphone Settings:**
  - Open **Shortcuts** from the dashboard to map **Left Stem Press & Hold** (default **AI Assistant**), **Head-Up Tilt** (default **Live Translate**), and **Right Stem Double-Tap** (**Cancel All** / **Disabled**).
  - Pick your **Default Microphone** right in the same screen (**G1 Glasses mic** via `0x0E`/`0xF1`, **Phone mic**, or **Bluetooth headphones/earbuds**) — auto-applies as soon as your glasses connect.

---

## On-Device Audio, Offline ASR & Translation Benchmarks

Achieved **100% local on-device transcription** (primarily trained and tuned for **Thai** via `Offline Thai Zipformer ONNX`, plus **English** Zipformer and 40+ languages via Android Native SODA), paired with a custom-trained **12.1 KB `v3d` Neural Adaptive Audio ONNX** DSP policy (`< 3.5 ms/frame`). Experimental Pixel 7 hardware benchmarks hit **87.1%** on fresh noisy speech (**95.7%** short phrases), **77.1%** on hard stress (**+26.3% vs raw**), and **~81–89% usable end-to-end comprehension** on real Thai broadcast drama audio.

> **Best Results for Thai:** Pair **`Offline Thai (Zipformer ONNX)`** (downloadable in the **Models** screen) with **`gpt-4.1-mini`** for translation and **Auto-Adaptive Audio + Neural Adaptive Audio (ONNX)** enabled in Settings (both ON by default).

👉 **[AUDIO_TRANSLATION_PIPELINE.md](./AUDIO_TRANSLATION_PIPELINE.md)** *(architecture, training techniques, and full Pixel 7 benchmark numbers)*

---

## G1 BLE Protocol Map (FW `1.6.6`)

If you're looking to build your own G1 app, the most useful file in this repo is probably the protocol map:

👉 **[G1_BLE_PROTOCOL_MAP.md](./G1_BLE_PROTOCOL_MAP.md)**

It documents packets sniffed directly from the official Even Realities Android app on **firmware `1.6.6`** (including newer commands that aren't in older community docs):
- Native **Translate** (`0x39`, `0x50`, `0x1C`, `0x0F`, `0x0D`)
- Native **Transcribe** (`0x52`, `0x53` 5s heartbeat)
- Native **Even AI** (`0x56`, `0x54`, `0x55` 5s heartbeat — replaces legacy `0x4E`)
- **Teleprompter** (`0x09`, `0x24`, `0x25`), **Navigate** (`0x0A`), **Dashboard** (`0x06`, `0x22`), **QuickNote** (`0x1E`), and device settings (`0x03`, `0x08`, `0x26`, `0x2C`, etc.)
- Hardware-verified notes on `L → ACK → R → ACK` flow control and `0x0E` mic activation ordering.

Feel free to use it as a starting point for your own projects.

---

## Build from Source

1. Clone the repo:
   ```bash
   git clone https://github.com/Jstar15/G1-Companion.git
   cd G1-Companion
   ```
2. Open in Android Studio (JDK 17/21, Android 9+ / API 28+).
3. Build and install the `:app` module onto your Android phone (configure your OpenAI API key in **Settings** if using cloud models).

---

## Full Feature List

- **Live Translation (40+ Languages)** — OpenAI cloud (`gpt-4o-mini` / Realtime), Android Native speech, downloadable **`Offline Thai (Zipformer ONNX)`** (with automatic Thai source-language lock), and offline NLLB ONNX / ML Kit translation; parallel FIFO cloud calls; `[cont]`/`[pause]`/`[new speaker]` context tags; automatic 1-bit BMP rendering for non-Latin scripts.
- **Top-Aligned 3-Line HUD & Text Width Control** — Smooth top-aligned appending with trailing ghost lines (no line jumping) and a unified **HUD Text Width** slider (`18–50 chars/line`).
- **Context Speaker-Turn Detection** — GPT infers speaker switches from 8-turn conversation context (`new_speaker`) to start a fresh HUD page prefixed with `>> ` and show a `>>` badge in the phone UI.
- **Live Transcribe (Captions)** — Low-latency native FW `1.6.6` streaming captions (`0x52` / `0x53`).
- **Realtime AI Assistant** — Hands-free voice-in → streaming text-out over native Even AI (`0x56`/`0x54`/`0x55`) with live GPS street-address & date context.
- **AI Voice Tools** — `search_web` (live web facts via OpenAI `web_search_preview` + DuckDuckGo fallback), `find_place` (nearby businesses & ETA), `start_navigation` (launch Google Maps walking/driving/bicycling), `open_live_translation`, and `open_transcribe`.
- **Google Maps Navigation Mirror** — Turn-by-turn cues from Android notifications (zero API keys), live heading-up **136×136 street mini-map** with thick-route priority, compass rotation, and **488×136 Head-Up Cockpit Card**.
- **Neural Adaptive Audio DSP & Audio Lab** — Custom-trained causal ONNX policy fused with **Silero VAD v5** & **YAMNet** driving pause-locked **DeepFilterNet3**, **Causal Dereverb**, **Vocal Presence EQ**, and **Speech-Gated AGC** across G1 Glasses, Phone, and Bluetooth mics, plus Developer Mode OBS-style `RAW`/`OUT` telemetry, WAV capture, and the on-device **Audio Lab** benchmark runner.
- **Hardware Shortcuts & Mic Routing** — Map **Left Stem Press & Hold**, **Head-Up Tilt**, and **Right Stem Double-Tap**, plus auto-applying **Default Microphone** selection.
- **FW `1.6.6` BLE Reliability** — Closed-loop `WAKE_SYNC` (`0x39`) / `SESSION_INIT` (`0x50`) Silent Mode recovery, strict `L → ACK → R → ACK` control flow, and parallel dual-eye BMP streaming.

---

## What's New in v1.5

- **Offline Thai & English Zipformer ONNX ASR:** Downloadable on-device INT8 models (`~3.3 ms/frame`) with `v3d` **Neural Adaptive Audio (ONNX)** now enabled by default on fresh installs.
- **Upgraded Cloud Translation (`gpt-4.1-mini` & `gpt-5-mini`):** Added `gpt-4.1-mini` (recommended) and `gpt-5-mini` with a token-lean Thai spoken-ASR prompt lens and zero leading `...` clutter.
- **GTA-Style Smooth Mini-Map (`0x0A`):** Auto-reads your Google Maps destination via a scoped Accessibility Service (zero API keys), highlights the full multi-road pedestrian/driving route via free OpenStreetMap/OSRM, locks smoothly onto the route rails (30m snap, forward-only anti-bounce, zero stationary jitter), and auto-reroutes if you go off-path.
- **Reliability Polish:** Calibrated `>>` speaker-change indicator (HUD + phone UI badge), in-case G1 shortcut guard (glasses in charging case never interrupt phone-mic sessions), and portrait orientation lock.

---

## License

MIT — see `LICENSE` for details.
