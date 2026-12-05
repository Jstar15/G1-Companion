# G1 Companion (Experimental)

An experimental Android companion app for the **Even Realities G1** smart glasses. Built quickly as a practical side project for traveling — straightforward, works well in everyday use, and includes a full BLE protocol map if you want to build your own G1 app.

## Why this exists

The official G1 app only supports a handful of translation languages. The main goal here was to get **live translation working for 40+ languages** (including non-Latin scripts like Thai) using either **cloud services** (OpenAI) or **local on-device models** (Whisper + NLLB ONNX / Android speech).

## How it works in practice

- **Pocket-friendly hands-free use:** Set up your languages, connect the glasses, and leave your phone in your pocket.
  - **Tilt your head up** (or tap Start in the app) to activate listening.
  - **Double-tap the TouchBar** to stop.
- **3 Microphone options:**
  - **Phone mic**
  - **G1 Glasses mic** (via BLE `0x0E` / `0xF1`)
  - **Bluetooth headphones / earbuds** (select your headset in Settings or tap the `BT` chip — handy since the G1 mic isn't the best and your phone is in your pocket).
- **Display handling:**
  - Latin scripts stream natively to the lenses using the FW `1.6.6` Translate (`0x0F`) and Transcribe (`0x52`) protocols.
  - Non-Latin scripts that aren't in the G1 font ROM (like Thai) fall back to 1-bit monochrome BMP rendering (`0x15`) streamed to both eyes in parallel.
- **Cloud or Local:** Works with OpenAI Realtime / GPT models (if you add an API key) or offline local ONNX models (Whisper + NLLB-200) downloadable from inside the app.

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

## Quick Setup

1. Clone the repo:
   ```bash
   git clone https://github.com/Jstar15/G1-Companion.git
   cd G1-Companion
   ```
2. Open in Android Studio (JDK 17/21, Android 9+ / API 28+).
3. *(Optional)* Add your OpenAI key in `local.properties` if you want to use cloud transcription/translation:
   ```properties
   OPENAI_API_KEY=your_api_key_here
   ```
4. Build and install the `:app` module onto your Android phone.

---

## License

MIT — see `LICENSE` for details.
