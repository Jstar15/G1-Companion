# G1 Companion (Experimental)

An experimental Android companion app for the **Even Realities G1** smart glasses. Built quickly as a practical side project for traveling — straightforward, works well in everyday use, and includes a full BLE protocol map if you want to build your own G1 app.

## Download & Install (APK)

You don't need to build from source to try it out:

👉 **[Download G1-Companion-v1.3.apk](https://github.com/Jstar15/G1-Companion/releases/download/v1.3/G1-Companion-v1.3.apk)** *(Android 9+ / API 28+)*

- Works out of the box with **Android Native speech**, **Local ONNX models** (downloadable inside the app), and **Google Maps Navigation Mirror** (zero API keys required).
- If you want to use **OpenAI cloud models** (`gpt-realtime-2.1-mini`, `gpt-4o-mini`, Realtime **AI Assistant**, etc.), just paste your **OpenAI API key directly in Settings** inside the app — no `.env` or config files needed.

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
  - Supports **OpenAI cloud models** or **offline on-device models** (Whisper + NLLB ONNX / Android Native speech).
  - Latin scripts stream natively to the lenses over FW `1.6.6` Translate (`0x0F`) and Transcribe (`0x52`/`0x53`).
  - Non-Latin scripts not in the G1 font ROM (like Thai) automatically fall back to 1-bit monochrome BMP rendering (`0x15`) streamed to both eyes in parallel.
- **Realtime AI Assistant (`0x56` / `0x54` / `0x55`):**
  - Low-latency voice-in → streaming text-out powered by OpenAI Realtime, rendered natively on the G1 lenses with smooth 1-line-at-a-time teleprompter rolling and configurable HUD reading pace.
  - Works hands-free in the background from your pocket.
- **Google Maps Mirror & Live Mini-Map (`0x0A`):**
  - Piggybacks on official Google Maps Android notifications (zero API keys) for turn-by-turn directions, UK yards/imperial/metric, and ETA.
  - Renders a heading-up **136×136 street mini-map** with cached zero-network compass rotation and a **488×136 2-plane Head-Up Cockpit Card** when you tilt your head up.
- **Auto-Adaptive Audio Engine & OBS-Style Dev Telemetry (New in v1.3):**
  - Toggle **Auto-Adaptive Audio (Beta)** in Settings to automatically monitor raw mic audio via on-device **YAMNet** and tune **DeepFilterNet** (33% Clear Speech baseline, 50–90% Music/Café, 25–50% Outdoor), **RNNoise**, **HPF**, and a **steady deadband Auto-Gain + soft-knee limiter** across **G1 Glasses**, **Phone**, and **Bluetooth** mics.
  - On **Android 13+**, **Native (Android)** speech streams directly through the processed DSP pipeline via `EXTRA_AUDIO_SOURCE` across all 3 mics.
  - Enable **Developer Mode** in Settings to display a live OBS-style `RAW`/`OUT` dBFS meter, YAMNet class readout, active filter pills, and one-tap **Raw WAV** benchmark capture.
- **Quick Shortcuts & Default Microphone Settings:**
  - Open **Shortcuts** from the dashboard to map **Head-Up Tilt** to **Live Translate**, **AI Assistant**, **Transcribe**, **Cancel All**, or **Disabled**, and configure **Right Stem Double-Tap** (**Cancel All** / **Disabled**).
  - Pick your **Default Microphone** right in the same screen (**G1 Glasses mic** via `0x0E`/`0xF1`, **Phone mic**, or **Bluetooth headphones/earbuds**) — auto-applies as soon as your glasses connect.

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

## License

MIT — see `LICENSE` for details.
