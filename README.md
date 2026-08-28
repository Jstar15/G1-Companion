# G1 Companion

**G1 Companion** is a high-performance Android application and real-time translation hub built for the **Even Realities G1 Smart Glasses**. Engineered for ultra-low latency, real-time speech translation, and power efficiency, it combines local on-device AI inference, advanced audio DSP, and custom heads-up display (HUD) rendering engines.

---

## ✨ Key Features

### 🎙️ Real-Time Subtitles & Translation
* **Ultra-Low Latency Streaming:** Captures microphone audio (from phone or G1 glasses) and translates continuous speech in real-time.
* **On-Device Local AI & Cloud Fallback:** Powered by local **Whisper** (ONNX Runtime / C++) and translation models for fast, cheap, and privacy-focused operation, with cloud API support when enabled.
* **Multi-Language Support:** Supports translation across scores of global languages.

### 🧩 Real-Time Transcript Stabilization
* **Smart Speech Chunking:** Employs strategy-based chunkers (`StandardChunkingStrategy`, `ThaiChunkingStrategy`) to stabilize streaming speech output and eliminate visual flickering on the glasses HUD.

### 👓 Dual-Engine G1 Display Manager
* **Native HUD Text Page (0x4E):** Renders Latin scripts (English, German, French, Spanish, etc.) using native HUD teleprompter line-by-line scrolling.
* **1-Bit Bitmap Canvas Engine (`G1BitmapRenderer`):** Renders complex or non-Latin scripts (Thai, Chinese, Japanese, Korean, Arabic, etc.) into sharp 1-bit monochrome graphics on the fly for maximum readability.
* **Smart Keep-Alive & Battery Management:** Sends heartbeat pings and intelligently clears/dims the HUD during silence to conserve glasses battery.

### 🎛️ Advanced Audio DSP Pipeline
* **Neural Noise Suppression:** Integrates C++ JNI bindings for **RNNoise** and **DeepFilterNet** to isolate speech in noisy environments.
* **Voice Activity Detection (VAD):** Uses WebRTC VAD and Cloud Silence Suppressor to filter background noise and prevent unnecessary AI invocations.
* **Dual Mic Source Switcher:** Toggle seamlessly between Phone Mic and G1 Glasses Mic.

### 🛠️ Built-in Tools & Utilities
* **Model Downloader:** Manage and download local ONNX and Whisper model files directly inside the app with real-time progress tracking.
* **Voice Notes Recorder:** Record, save, and playback audio notes with live amplitude waveform visualization.
* **Event Monitor & BLE Telemetry:** Track TouchBar gestures, BLE connection state, heartbeats, and battery levels in real-time.

---

## 🛠️ Tech Stack

* **Language & Architecture:** Kotlin, Coroutines, StateFlow, Android Jetpack Compose (Material 3), Clean MVVM + Service pattern.
* **On-Device AI Inference:** Microsoft ONNX Runtime Android (`onnxruntime-android`), TFLite, ML Kit Language ID.
* **Audio & DSP:** C++ JNI (CMake), RNNoise, WebRTC VAD (`android-vad`), DeepFilterNet.
* **Bluetooth Low Energy:** Nordic Semiconductor Android BLE Library (`nordic.ble.ktx`, `nordic.scanner`).
* **Networking:** OkHttp, REST / Streaming API endpoints.

---

## 🚀 Getting Started

### Prerequisites
1. **Android Studio:** Ladybug (2024.2) or newer.
2. **Android Device:** Running Android 9.0 (API level 28) or higher with Bluetooth enabled.
3. **Hardware:** Even Realities G1 Smart Glasses.

### Setup
1. Clone the repository:
   ```bash
   git clone https://github.com/your-username/g1-android.git
   cd g1-android
   ```
2. Open the project in Android Studio.
3. (Optional) Configure `OPENAI_API_KEY` in `local.properties` if using cloud API fallbacks:
   ```properties
   OPENAI_API_KEY=your_api_key_here
   ```
4. Build and deploy the `:app` module to your Android device.

---

## 📱 App Navigation & Usage

* **Home Screen:** Quick BLE status, device connection, and launcher tiles.
* **Live Translation Screen:** Select source and target languages, view live waveforms, and stream translated subtitles straight to the G1 glasses.
* **Text Translation Screen:** Manual text translation for fast lookups.
* **Model Downloader:** Download required Whisper/ONNX models for fully offline operation.
* **Voice Notes:** Save speech clips and transcripts locally.
* **Settings:** Fine-tune audio gain, toggle RNNoise / DeepFilterNet noise suppression, set force-bitmap mode, and choose model preferences.

---

## 📄 License

This project is licensed under the MIT License - see the LICENSE file for details.